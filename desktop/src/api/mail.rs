//! Email (IMAP/SMTP) integration for Gmail, Naver and Outlook.
//!
//! The app password is sealed with the existing vault key and never returned
//! by an API or included in tool output/logs. Tools: mail_search and mail_read
//! (read-only), mail_draft (local draft) and mail_send (SMTP; approval-gated).
use crate::state::AppState;
use axum::{
    extract::State,
    http::StatusCode,
    response::{IntoResponse, Response},
    Json,
};
use base64::{engine::general_purpose::STANDARD, Engine as _};
use serde_json::{json, Value};
use std::sync::Arc;
use std::time::Duration;
use tokio::io::{AsyncRead, AsyncReadExt, AsyncWrite, AsyncWriteExt};
use tokio::net::TcpStream;
use tokio_rustls::client::TlsStream;
use tokio_rustls::rustls::pki_types::ServerName;
use tokio_rustls::rustls::{ClientConfig, RootCertStore};
use tokio_rustls::TlsConnector;

const NET_TIMEOUT: Duration = Duration::from_secs(15);
const ACCOUNT_ID: &str = "default";
const MAX_BODY_CHARS: usize = 20_000;

#[derive(Clone, Copy, Debug)]
struct Preset {
    imap_host: &'static str,
    imap_port: u16,
    smtp_host: &'static str,
    smtp_port: u16,
    smtp_starttls: bool,
}

fn preset(provider: &str) -> Result<Preset, String> {
    match provider {
        "gmail" => Ok(Preset {
            imap_host: "imap.gmail.com",
            imap_port: 993,
            smtp_host: "smtp.gmail.com",
            smtp_port: 465,
            smtp_starttls: false,
        }),
        "naver" => Ok(Preset {
            imap_host: "imap.naver.com",
            imap_port: 993,
            smtp_host: "smtp.naver.com",
            smtp_port: 465,
            smtp_starttls: false,
        }),
        "outlook" => Ok(Preset {
            imap_host: "imap-mail.outlook.com",
            imap_port: 993,
            smtp_host: "smtp-mail.outlook.com",
            smtp_port: 587,
            smtp_starttls: true,
        }),
        _ => Err("지원하지 않는 이메일 제공자입니다.".into()),
    }
}

fn provider_label(provider: &str) -> &'static str {
    match provider {
        "gmail" => "Gmail",
        "naver" => "네이버 메일",
        "outlook" => "Outlook",
        _ => "이메일",
    }
}

fn valid_email(raw: &str) -> bool {
    let email = raw.trim();
    !email.is_empty()
        && email.len() <= 254
        && email.is_ascii()
        && !email.chars().any(|ch| ch.is_control() || ch.is_whitespace())
        && email.matches('@').count() == 1
        && email
            .split_once('@')
            .is_some_and(|(local, domain)| !local.is_empty() && domain.contains('.') && !domain.starts_with('.') && !domain.ends_with('.'))
}

fn parse_recipients(raw: &str) -> Result<Vec<String>, String> {
    let recipients: Vec<String> = raw
        .split([',', ';'])
        .map(str::trim)
        .filter(|value| !value.is_empty())
        .map(str::to_string)
        .collect();
    if recipients.is_empty() || recipients.len() > 20 || recipients.iter().any(|value| !valid_email(value)) {
        return Err("받는 사람 이메일 주소를 확인하세요.".into());
    }
    Ok(recipients)
}

fn friendly_mail_error(error: &str) -> String {
    if let Some(message) = error.strip_prefix("invalid:") {
        return message.to_string();
    }
    if error == "auth" {
        return "이메일 또는 앱 비밀번호가 올바르지 않습니다. 앱 비밀번호를 사용했는지 확인하세요.".into();
    }
    if error.starts_with("connect:") {
        return "메일 서버에 연결하지 못했습니다. 인터넷 연결과 서버 주소를 확인하세요.".into();
    }
    if error.starts_with("tls:") {
        return "보안 연결(SSL/TLS)에 실패했습니다. 네트워크 환경을 확인하세요.".into();
    }
    if error == "timeout" {
        return "메일 서버 응답이 없습니다. 잠시 후 다시 시도하세요.".into();
    }
    "메일 서버 응답을 처리하지 못했습니다. 잠시 후 다시 시도하세요.".into()
}

fn failure(status: StatusCode, message: &str) -> Response {
    (status, Json(json!({"error": message}))).into_response()
}

// ------------------------------------------------------------------- network

struct LineReader<S> {
    stream: S,
    buffer: Vec<u8>,
}

impl<S: AsyncRead + AsyncWrite + Unpin> LineReader<S> {
    fn new(stream: S) -> Self {
        Self { stream, buffer: Vec::new() }
    }
    fn into_inner(self) -> S {
        self.stream
    }
    async fn write_raw(&mut self, bytes: &[u8]) -> Result<(), String> {
        tokio::time::timeout(NET_TIMEOUT, async {
            self.stream.write_all(bytes).await.map_err(|error| format!("connect:{error}"))?;
            self.stream.flush().await.map_err(|error| format!("connect:{error}"))
        })
        .await
        .map_err(|_| "timeout".to_string())?
    }
    async fn write_line(&mut self, line: &str) -> Result<(), String> {
        self.write_raw(format!("{line}\r\n").as_bytes()).await
    }
    async fn read_line(&mut self) -> Result<String, String> {
        loop {
            if let Some(position) = self.buffer.iter().position(|byte| *byte == b'\n') {
                let mut line: Vec<u8> = self.buffer.drain(..=position).collect();
                while line.last().is_some_and(|byte| *byte == b'\n' || *byte == b'\r') {
                    line.pop();
                }
                return Ok(String::from_utf8_lossy(&line).into_owned());
            }
            let mut chunk = [0u8; 8192];
            let read = tokio::time::timeout(NET_TIMEOUT, self.stream.read(&mut chunk))
                .await
                .map_err(|_| "timeout".to_string())?
                .map_err(|error| format!("connect:{error}"))?;
            if read == 0 {
                return Err("connect:closed".into());
            }
            self.buffer.extend_from_slice(&chunk[..read]);
        }
    }
    async fn read_exact_bytes(&mut self, length: usize) -> Result<Vec<u8>, String> {
        let mut out = Vec::with_capacity(length.min(1024 * 1024));
        if !self.buffer.is_empty() {
            let take = length.min(self.buffer.len());
            out.extend(self.buffer.drain(..take));
        }
        while out.len() < length {
            let mut chunk = vec![0u8; (length - out.len()).min(65536)];
            let read = tokio::time::timeout(NET_TIMEOUT, self.stream.read(&mut chunk))
                .await
                .map_err(|_| "timeout".to_string())?
                .map_err(|error| format!("connect:{error}"))?;
            if read == 0 {
                return Err("connect:closed".into());
            }
            out.extend_from_slice(&chunk[..read]);
        }
        Ok(out)
    }
}

fn tls_config() -> Result<Arc<ClientConfig>, String> {
    let _ = rustls::crypto::ring::default_provider().install_default();
    let mut roots = RootCertStore::empty();
    roots.extend(webpki_roots::TLS_SERVER_ROOTS.iter().cloned());
    Ok(Arc::new(
        ClientConfig::builder()
            .with_root_certificates(roots)
            .with_no_client_auth(),
    ))
}

async fn tls_stream(host: &str, port: u16) -> Result<TlsStream<TcpStream>, String> {
    let tcp = tokio::time::timeout(NET_TIMEOUT, TcpStream::connect((host, port)))
        .await
        .map_err(|_| "timeout".to_string())?
        .map_err(|error| format!("connect:{error}"))?;
    let server_name = ServerName::try_from(host.to_string()).map_err(|_| "tls:server_name".to_string())?;
    let connector = TlsConnector::from(tls_config()?);
    tokio::time::timeout(NET_TIMEOUT, connector.connect(server_name, tcp))
        .await
        .map_err(|_| "timeout".to_string())?
        .map_err(|error| format!("tls:{error}"))
}

// ---------------------------------------------------------------------- IMAP

fn imap_quote(value: &str) -> Result<String, String> {
    if value.chars().any(|ch| ch.is_control() || ch == '\r' || ch == '\n') {
        return Err("invalid:아이디나 앱 비밀번호에 사용할 수 없는 문자가 있습니다.".into());
    }
    Ok(format!("\"{}\"", value.replace('\\', "\\\\").replace('"', "\\\"")))
}

fn trailing_literal_len(line: &str) -> Option<usize> {
    let trimmed = line.trim_end();
    if !trimmed.ends_with('}') {
        return None;
    }
    let start = trimmed.rfind('{')?;
    let inside = &trimmed[start + 1..trimmed.len() - 1];
    let inside = inside.strip_suffix('+').unwrap_or(inside);
    if inside.is_empty() || !inside.bytes().all(|byte| byte.is_ascii_digit()) {
        return None;
    }
    inside.parse().ok()
}

struct ImapReply {
    lines: Vec<String>,
    literals: Vec<Vec<u8>>,
    status: String,
}

async fn imap_command<S: AsyncRead + AsyncWrite + Unpin>(
    conn: &mut LineReader<S>,
    tag: &str,
    command: &str,
) -> Result<ImapReply, String> {
    conn.write_line(&format!("{tag} {command}")).await?;
    let prefix = format!("{tag} ");
    let mut lines = Vec::new();
    let mut literals = Vec::new();
    loop {
        let line = conn.read_line().await?;
        if let Some(length) = trailing_literal_len(&line) {
            lines.push(line);
            literals.push(conn.read_exact_bytes(length).await?);
            continue;
        }
        let status = if line.starts_with(&prefix) {
            Some(
                line[prefix.len()..]
                    .split_whitespace()
                    .next()
                    .unwrap_or("")
                    .to_ascii_uppercase(),
            )
        } else {
            None
        };
        lines.push(line);
        if let Some(status) = status {
            return Ok(ImapReply { lines, literals, status });
        }
    }
}

async fn imap_open(preset: Preset, email: &str, password: &str) -> Result<LineReader<TlsStream<TcpStream>>, String> {
    let tls = tls_stream(preset.imap_host, preset.imap_port).await?;
    let mut conn = LineReader::new(tls);
    let greeting = conn.read_line().await?;
    if !(greeting.starts_with("* OK") || greeting.starts_with("* PREAUTH")) {
        return Err("protocol:imap_greeting".into());
    }
    let login = imap_command(
        &mut conn,
        "A1",
        &format!("LOGIN {} {}", imap_quote(email)?, imap_quote(password)?),
    )
    .await?;
    if login.status != "OK" {
        let _ = imap_command(&mut conn, "A9", "LOGOUT").await;
        return Err(if login.status == "NO" { "auth".into() } else { "protocol:imap_login".into() });
    }
    Ok(conn)
}

async fn imap_close<S: AsyncRead + AsyncWrite + Unpin>(conn: &mut LineReader<S>) {
    let _ = imap_command(conn, "A99", "LOGOUT").await;
}

async fn imap_examine_inbox<S: AsyncRead + AsyncWrite + Unpin>(conn: &mut LineReader<S>) -> Result<(), String> {
    let reply = imap_command(conn, "A2", "EXAMINE INBOX").await?;
    if reply.status != "OK" {
        return Err("protocol:imap_examine".into());
    }
    Ok(())
}

fn parse_uids(reply: &ImapReply) -> Vec<u32> {
    let mut uids = Vec::new();
    for line in &reply.lines {
        if let Some(rest) = line.strip_prefix("* SEARCH") {
            for token in rest.split_whitespace() {
                if let Ok(uid) = token.parse::<u32>() {
                    uids.push(uid);
                }
            }
        }
    }
    uids
}

async fn imap_fetch_literal<S: AsyncRead + AsyncWrite + Unpin>(
    conn: &mut LineReader<S>,
    tag: &str,
    uid: u32,
    section: &str,
) -> Result<Vec<u8>, String> {
    let reply = imap_command(conn, tag, &format!("UID FETCH {uid} (BODY.PEEK[{section}])")).await?;
    if reply.status != "OK" {
        return Err("protocol:imap_fetch".into());
    }
    reply
        .literals
        .into_iter()
        .next()
        .ok_or_else(|| "protocol:imap_fetch_literal".to_string())
}

// ------------------------------------------------------------- email parsing

fn split_headers_body(raw: &[u8]) -> (&[u8], &[u8]) {
    if let Some(index) = raw.windows(4).position(|window| window == b"\r\n\r\n") {
        return (&raw[..index], &raw[index + 4..]);
    }
    if let Some(index) = raw.windows(2).position(|window| window == b"\n\n") {
        return (&raw[..index], &raw[index + 2..]);
    }
    (raw, &[])
}

fn parse_headers(raw: &[u8]) -> Vec<(String, String)> {
    let text = String::from_utf8_lossy(raw);
    let mut headers: Vec<(String, String)> = Vec::new();
    for line in text.split('\n') {
        let line = line.trim_end_matches('\r');
        if line.starts_with(' ') || line.starts_with('\t') {
            if let Some((_, value)) = headers.last_mut() {
                value.push(' ');
                value.push_str(line.trim());
            }
            continue;
        }
        if let Some((name, value)) = line.split_once(':') {
            headers.push((name.trim().to_ascii_lowercase(), value.trim().to_string()));
        }
    }
    headers
}

fn header_value<'a>(headers: &'a [(String, String)], name: &str) -> Option<&'a str> {
    headers
        .iter()
        .find(|(key, _)| key.eq_ignore_ascii_case(name))
        .map(|(_, value)| value.as_str())
}

fn decode_quoted_printable(value: &str) -> String {
    let bytes = value.as_bytes();
    let mut output = Vec::new();
    let mut index = 0;
    while index < bytes.len() {
        if bytes[index] == b'=' {
            if index + 1 < bytes.len() && (bytes[index + 1] == b'\r' || bytes[index + 1] == b'\n') {
                index += 1;
                if index < bytes.len() && bytes[index] == b'\r' {
                    index += 1;
                }
                if index < bytes.len() && bytes[index] == b'\n' {
                    index += 1;
                }
                continue;
            }
            if index + 2 < bytes.len() {
                let hex = std::str::from_utf8(&bytes[index + 1..index + 3]).ok();
                if let Some(byte) = hex.and_then(|hex| u8::from_str_radix(hex, 16).ok()) {
                    output.push(byte);
                    index += 3;
                    continue;
                }
            }
        }
        output.push(bytes[index]);
        index += 1;
    }
    String::from_utf8_lossy(&output).into_owned()
}

fn decode_rfc2047(input: &str) -> String {
    let mut output = String::new();
    let mut rest = input;
    while let Some(start) = rest.find("=?") {
        output.push_str(&rest[..start]);
        let candidate = &rest[start + 2..];
        let Some(q1) = candidate.find('?') else {
            output.push_str(&rest[start..]);
            return output;
        };
        let Some(q2_rel) = candidate[q1 + 1..].find('?') else {
            output.push_str(&rest[start..]);
            return output;
        };
        let q2 = q1 + 1 + q2_rel;
        let encoding = &candidate[q1 + 1..q2];
        let encoded_rest = &candidate[q2 + 1..];
        let Some(end) = encoded_rest.find("?=") else {
            output.push_str(&rest[start..]);
            return output;
        };
        let encoded = &encoded_rest[..end];
        let decoded = match encoding.to_ascii_uppercase().as_str() {
            "B" => STANDARD
                .decode(encoded)
                .ok()
                .map(|bytes| String::from_utf8_lossy(&bytes).into_owned()),
            "Q" => Some(decode_quoted_printable(&encoded.replace('_', " "))),
            _ => None,
        };
        if let Some(text) = decoded {
            output.push_str(&text);
        } else {
            output.push_str(&rest[start..start + 2 + q2 + 1 + end + 2]);
        }
        rest = &encoded_rest[end + 2..];
    }
    output.push_str(rest);
    output
}

fn header_param(value: &str, key: &str) -> Option<String> {
    for part in value.split(';').skip(1) {
        if let Some((name, raw)) = part.split_once('=') {
            if name.trim().eq_ignore_ascii_case(key) {
                return Some(raw.trim().trim_matches('"').to_string());
            }
        }
    }
    None
}

fn decode_bytes(bytes: &[u8], content_type: Option<&str>) -> String {
    let charset = content_type
        .and_then(|value| header_param(value, "charset"))
        .unwrap_or_else(|| "utf-8".to_string());
    if let Some(encoding) = encoding_rs::Encoding::for_label(charset.trim().as_bytes()) {
        let (text, _, _) = encoding.decode(bytes);
        return text.into_owned();
    }
    String::from_utf8_lossy(bytes).into_owned()
}

fn transfer_decode(body: &[u8], encoding: Option<&str>) -> Vec<u8> {
    match encoding.unwrap_or("").trim().to_ascii_lowercase().as_str() {
        "base64" => {
            let cleaned: String = String::from_utf8_lossy(body)
                .chars()
                .filter(|ch| !ch.is_whitespace())
                .collect();
            STANDARD.decode(cleaned).unwrap_or_else(|_| body.to_vec())
        }
        "quoted-printable" => {
            let decoded = decode_quoted_printable(&String::from_utf8_lossy(body));
            decoded.into_bytes()
        }
        _ => body.to_vec(),
    }
}

fn html_to_text(html: &str) -> String {
    let mut output = String::new();
    let mut in_tag = false;
    for ch in html.chars() {
        match ch {
            '<' => in_tag = true,
            '>' => {
                in_tag = false;
                output.push(' ');
            }
            _ if !in_tag => output.push(ch),
            _ => {}
        }
    }
    output
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ")
}

fn extract_text_part(headers: &[(String, String)], body: &[u8]) -> Option<String> {
    let content_type = header_value(headers, "content-type").unwrap_or("text/plain");
    let lower = content_type.to_ascii_lowercase();
    if lower.starts_with("multipart/") {
        let boundary = header_param(content_type, "boundary")?;
        let needle = format!("--{boundary}");
        let raw = String::from_utf8_lossy(body);
        let mut html_fallback: Option<String> = None;
        for segment in raw.split(&needle).skip(1) {
            let segment = segment.strip_prefix("--").map(|_| "").unwrap_or(segment);
            if segment.trim().is_empty() {
                continue;
            }
            let segment = segment.trim_start_matches(['\r', '\n']);
            let (part_headers_raw, part_body) = split_headers_body(segment.as_bytes());
            let part_headers = parse_headers(part_headers_raw);
            let part_type = header_value(&part_headers, "content-type").unwrap_or("text/plain").to_ascii_lowercase();
            let decoded = transfer_decode(part_body, header_value(&part_headers, "content-transfer-encoding"));
            let text = decode_bytes(&decoded, header_value(&part_headers, "content-type"));
            if part_type.starts_with("multipart/") {
                if let Some(nested) = extract_text_part(&part_headers, &decoded) {
                    return Some(nested);
                }
            } else if part_type.starts_with("text/plain") {
                return Some(text);
            } else if part_type.starts_with("text/html") && html_fallback.is_none() {
                html_fallback = Some(html_to_text(&text));
            }
        }
        return html_fallback;
    }
    let decoded = transfer_decode(body, header_value(headers, "content-transfer-encoding"));
    let text = decode_bytes(&decoded, header_value(headers, "content-type"));
    if lower.starts_with("text/html") {
        Some(html_to_text(&text))
    } else if lower.starts_with("text/plain") || lower.is_empty() {
        Some(text)
    } else {
        None
    }
}

fn summarize_header(raw: &[u8]) -> Value {
    let headers = parse_headers(raw);
    let value = |name: &str| {
        header_value(&headers, name)
            .map(decode_rfc2047)
            .unwrap_or_default()
    };
    json!({
        "from": value("from"),
        "to": value("to"),
        "subject": value("subject"),
        "date": value("date"),
    })
}

// ------------------------------------------------------------------- SMTP

async fn smtp_response<S: AsyncRead + AsyncWrite + Unpin>(conn: &mut LineReader<S>) -> Result<(u16, String), String> {
    let mut full = String::new();
    loop {
        let line = conn.read_line().await?;
        full.push_str(&line);
        full.push('\n');
        let bytes = line.as_bytes();
        if bytes.len() < 3 || !bytes[..3].iter().all(|byte| byte.is_ascii_digit()) {
            return Err("protocol:smtp_response".into());
        }
        let code: u16 = line[..3].parse().map_err(|_| "protocol:smtp_code".to_string())?;
        if bytes.len() == 3 || bytes[3] == b' ' {
            return Ok((code, full));
        }
    }
}

fn smtp_auth_error(code: u16) -> String {
    if matches!(code, 530 | 534 | 535 | 501 | 503) {
        "auth".into()
    } else {
        "protocol:smtp_auth".into()
    }
}

async fn smtp_ehlo_auth<S: AsyncRead + AsyncWrite + Unpin>(
    conn: &mut LineReader<S>,
    email: &str,
    password: &str,
) -> Result<(), String> {
    conn.write_line("EHLO dominion.local").await?;
    let (code, _) = smtp_response(conn).await?;
    if code != 250 {
        return Err("protocol:smtp_ehlo".into());
    }
    conn.write_line("AUTH LOGIN").await?;
    let (code, _) = smtp_response(conn).await?;
    if code != 334 {
        return Err(smtp_auth_error(code));
    }
    conn.write_line(&STANDARD.encode(email.as_bytes())).await?;
    let (code, _) = smtp_response(conn).await?;
    if code != 334 {
        return Err(smtp_auth_error(code));
    }
    conn.write_line(&STANDARD.encode(password.as_bytes())).await?;
    let (code, _) = smtp_response(conn).await?;
    if code != 235 {
        return Err(smtp_auth_error(code));
    }
    Ok(())
}

async fn smtp_connect(preset: Preset) -> Result<LineReader<TlsStream<TcpStream>>, String> {
    if !preset.smtp_starttls {
        let tls = tls_stream(preset.smtp_host, preset.smtp_port).await?;
        let mut conn = LineReader::new(tls);
        let (code, _) = smtp_response(&mut conn).await?;
        if code != 220 {
            return Err("protocol:smtp_greeting".into());
        }
        return Ok(conn);
    }
    let tcp = tokio::time::timeout(NET_TIMEOUT, TcpStream::connect((preset.smtp_host, preset.smtp_port)))
        .await
        .map_err(|_| "timeout".to_string())?
        .map_err(|error| format!("connect:{error}"))?;
    let mut plain = LineReader::new(tcp);
    let (code, _) = smtp_response(&mut plain).await?;
    if code != 220 {
        return Err("protocol:smtp_greeting".into());
    }
    plain.write_line("EHLO dominion.local").await?;
    let (code, _) = smtp_response(&mut plain).await?;
    if code != 250 {
        return Err("protocol:smtp_ehlo".into());
    }
    plain.write_line("STARTTLS").await?;
    let (code, _) = smtp_response(&mut plain).await?;
    if code != 220 {
        return Err("tls:starttls_refused".into());
    }
    let tcp = plain.into_inner();
    let server_name = ServerName::try_from(preset.smtp_host.to_string()).map_err(|_| "tls:server_name".to_string())?;
    let connector = TlsConnector::from(tls_config()?);
    let tls = tokio::time::timeout(NET_TIMEOUT, connector.connect(server_name, tcp))
        .await
        .map_err(|_| "timeout".to_string())?
        .map_err(|error| format!("tls:{error}"))?;
    Ok(LineReader::new(tls))
}

fn encode_header_text(text: &str) -> String {
    if text.is_ascii() && !text.chars().any(|ch| ch.is_control()) {
        return text.to_string();
    }
    let mut words = Vec::new();
    let mut chunk = String::new();
    let mut bytes = 0usize;
    for ch in text.chars() {
        let size = ch.len_utf8();
        if bytes + size > 42 && !chunk.is_empty() {
            words.push(format!("=?UTF-8?B?{}?=", STANDARD.encode(chunk.as_bytes())));
            chunk.clear();
            bytes = 0;
        }
        chunk.push(ch);
        bytes += size;
    }
    if !chunk.is_empty() {
        words.push(format!("=?UTF-8?B?{}?=", STANDARD.encode(chunk.as_bytes())));
    }
    words.join("\r\n ")
}

fn wrap_base64(bytes: &[u8]) -> String {
    let encoded = STANDARD.encode(bytes);
    let mut output = String::new();
    for chunk in encoded.as_bytes().chunks(76) {
        output.push_str(&String::from_utf8_lossy(chunk));
        output.push_str("\r\n");
    }
    output
}

fn build_message(from: &str, recipients: &[String], subject: &str, body: &str) -> Result<String, String> {
    if subject.chars().count() > 300 || subject.chars().any(|ch| ch.is_control()) {
        return Err("invalid:제목을 확인하세요.".into());
    }
    if body.trim().is_empty() || body.chars().count() > MAX_BODY_CHARS {
        return Err(format!("invalid:본문은 1~{MAX_BODY_CHARS}자로 입력하세요."));
    }
    let normalized = body.replace("\r\n", "\n").replace('\r', "\n").replace('\n', "\r\n");
    Ok(format!(
        "From: {from}\r\nTo: {}\r\nSubject: {}\r\nDate: {}\r\nMessage-ID: <{}@dominion.local>\r\nMIME-Version: 1.0\r\nContent-Type: text/plain; charset=UTF-8\r\nContent-Transfer-Encoding: base64\r\n\r\n{}",
        recipients.join(", "),
        encode_header_text(subject.trim()),
        chrono::Utc::now().format("%a, %d %b %Y %H:%M:%S +0000"),
        uuid::Uuid::new_v4(),
        wrap_base64(normalized.as_bytes()),
    ))
}

async fn smtp_send(
    preset: Preset,
    email: &str,
    password: &str,
    recipients: &[String],
    message: &str,
) -> Result<(), String> {
    let mut conn = smtp_connect(preset).await?;
    smtp_ehlo_auth(&mut conn, email, password).await?;
    conn.write_line(&format!("MAIL FROM:<{email}>")).await?;
    let (code, _) = smtp_response(&mut conn).await?;
    if code != 250 {
        return Err(if code == 550 { "invalid:보내는 주소가 거부되었습니다.".into() } else { "protocol:smtp_mail_from".into() });
    }
    for recipient in recipients {
        conn.write_line(&format!("RCPT TO:<{recipient}>")).await?;
        let (code, _) = smtp_response(&mut conn).await?;
        if code != 250 && code != 251 {
            return Err("invalid:받는 사람 주소를 확인하세요.".into());
        }
    }
    conn.write_line("DATA").await?;
    let (code, _) = smtp_response(&mut conn).await?;
    if code != 354 {
        return Err("protocol:smtp_data".into());
    }
    let normalized = message.replace("\r\n", "\n").replace('\r', "\n");
    let mut payload = String::new();
    for line in normalized.trim_end_matches('\n').split('\n') {
        if line.starts_with('.') {
            payload.push('.');
        }
        payload.push_str(line);
        payload.push_str("\r\n");
    }
    payload.push_str(".\r\n");
    conn.write_raw(payload.as_bytes()).await?;
    let (code, _) = smtp_response(&mut conn).await?;
    if code != 250 {
        return Err("protocol:smtp_send".into());
    }
    let _ = conn.write_line("QUIT").await;
    Ok(())
}

async fn test_connection(provider: &str, email: &str, password: &str) -> Result<(), String> {
    let preset = preset(provider)?;
    // IMAP login proves receiving access; SMTP auth proves sending access.
    let mut imap = imap_open(preset, email, password).await?;
    imap_close(&mut imap).await;
    let mut smtp = smtp_connect(preset).await?;
    smtp_ehlo_auth(&mut smtp, email, password).await?;
    let _ = smtp.write_line("QUIT").await;
    Ok(())
}

// ------------------------------------------------------------- account store

fn account_record(state: &AppState) -> Option<Value> {
    state.store.get(crate::kinds::personal::MAIL_ACCOUNT, ACCOUNT_ID)
}

fn account_projection(record: &Value) -> Value {
    let provider = record["provider"].as_str().unwrap_or("");
    json!({
        "provider": provider,
        "providerLabel": provider_label(provider),
        "email": record["email"],
        "connected": true,
        "updatedAt": record["updatedAt"],
    })
}

fn connected_account(state: &AppState) -> Result<(Preset, String, String), String> {
    let record = account_record(state)
        .ok_or_else(|| "이메일 계정이 연결되어 있지 않습니다. 설정에서 이메일을 연결하세요.".to_string())?;
    let provider = record["provider"].as_str().unwrap_or("");
    let email = record["email"].as_str().unwrap_or("").to_string();
    let password = record["passwordSealed"]
        .as_str()
        .and_then(|sealed| state.vault.open_secret(sealed))
        .ok_or_else(|| "저장된 이메일 앱 비밀번호를 읽을 수 없습니다. 다시 연결해 주세요.".to_string())?;
    Ok((preset(provider)?, email, password))
}

pub async fn account(State(state): State<AppState>) -> Json<Value> {
    Json(json!({"data": account_record(&state).as_ref().map(account_projection)}))
}

pub async fn save_account(State(state): State<AppState>, Json(body): Json<Value>) -> Response {
    let provider = body["provider"].as_str().unwrap_or("").trim().to_ascii_lowercase();
    if let Err(message) = preset(&provider) {
        return failure(StatusCode::BAD_REQUEST, &message);
    }
    let email = body["email"].as_str().unwrap_or("").trim().to_string();
    if !valid_email(&email) {
        return failure(StatusCode::BAD_REQUEST, "이메일 주소를 확인하세요.");
    }
    let password = body["password"].as_str().unwrap_or("");
    if password.trim().is_empty() || password.chars().count() > 512 {
        return failure(StatusCode::BAD_REQUEST, "앱 비밀번호를 입력하세요.");
    }
    if let Err(error) = test_connection(&provider, &email, password).await {
        return failure(StatusCode::BAD_REQUEST, &friendly_mail_error(&error));
    }
    let sealed = state.vault.seal(password);
    if sealed.is_empty() {
        return failure(StatusCode::INTERNAL_SERVER_ERROR, "앱 비밀번호를 암호화하지 못했습니다.");
    }
    let record = json!({
        "id": ACCOUNT_ID,
        "provider": provider,
        "email": email,
        "passwordSealed": sealed,
    });
    let Some(saved) = state.store.put(crate::kinds::personal::MAIL_ACCOUNT, &record) else {
        return failure(StatusCode::INTERNAL_SERVER_ERROR, "이메일 연결을 저장하지 못했습니다.");
    };
    let projected = account_projection(&saved);
    state.bus.record(crate::kinds::personal::MAIL_ACCOUNT, &projected);
    Json(json!({"data": projected})).into_response()
}

pub async fn test(State(state): State<AppState>, Json(body): Json<Value>) -> Response {
    let provider = body["provider"].as_str().unwrap_or("").trim().to_ascii_lowercase();
    if let Err(message) = preset(&provider) {
        return failure(StatusCode::BAD_REQUEST, &message);
    }
    let email = body["email"].as_str().unwrap_or("").trim().to_string();
    if !valid_email(&email) {
        return failure(StatusCode::BAD_REQUEST, "이메일 주소를 확인하세요.");
    }
    let password = match body["password"].as_str().map(str::trim).filter(|value| !value.is_empty()) {
        Some(password) => password.to_string(),
        None => {
            let Some(record) = account_record(&state) else {
                return failure(StatusCode::BAD_REQUEST, "먼저 이메일 계정을 연결하세요.");
            };
            if record["provider"].as_str() != Some(provider.as_str()) || record["email"].as_str() != Some(email.as_str()) {
                return failure(StatusCode::BAD_REQUEST, "저장된 계정 정보와 일치하지 않습니다. 앱 비밀번호를 입력해 테스트하세요.");
            }
            match record["passwordSealed"].as_str().and_then(|sealed| state.vault.open_secret(sealed)) {
                Some(password) => password,
                None => return failure(StatusCode::BAD_REQUEST, "저장된 앱 비밀번호를 읽을 수 없습니다. 다시 연결해 주세요."),
            }
        }
    };
    match test_connection(&provider, &email, &password).await {
        Ok(()) => Json(json!({"ok": true, "providerLabel": provider_label(&provider), "email": email})).into_response(),
        Err(error) => failure(StatusCode::BAD_REQUEST, &friendly_mail_error(&error)),
    }
}

pub async fn disconnect(State(state): State<AppState>) -> Json<Value> {
    state.store.remove(crate::kinds::personal::MAIL_ACCOUNT, ACCOUNT_ID);
    Json(json!({"status": "disconnected"}))
}

// -------------------------------------------------------------------- tools

pub async fn mail_search_tool(state: &AppState, args: &Value) -> Result<Value, String> {
    let (preset, email, password) = connected_account(state)?;
    let query = args["query"].as_str().map(str::trim).filter(|value| !value.is_empty()).map(str::to_string);
    let unread = args["unread"].as_bool() == Some(true);
    let limit = args["limit"].as_u64().unwrap_or(10).clamp(1, 20) as usize;
    let mut conn = imap_open(preset, &email, &password).await.map_err(|error| friendly_mail_error(&error))?;
    let result = async {
        imap_examine_inbox(&mut conn).await?;
        let search = imap_command(&mut conn, "A3", if unread { "UID SEARCH UNSEEN" } else { "UID SEARCH ALL" }).await?;
        if search.status != "OK" {
            return Err("protocol:imap_search".to_string());
        }
        let mut uids = parse_uids(&search);
        uids.reverse();
        let scan_limit = if query.is_some() { 60 } else { limit };
        let mut emails = Vec::new();
        for uid in uids.into_iter().take(scan_limit) {
            let header = imap_fetch_literal(&mut conn, &format!("F{uid}"), uid, "HEADER.FIELDS (FROM TO SUBJECT DATE)").await?;
            let summary = summarize_header(&header);
            if let Some(query) = query.as_ref() {
                let haystack = format!(
                    "{} {}",
                    summary["from"].as_str().unwrap_or(""),
                    summary["subject"].as_str().unwrap_or("")
                )
                .to_lowercase();
                if !haystack.contains(&query.to_lowercase()) {
                    continue;
                }
            }
            let mut item = summary;
            item["uid"] = json!(uid);
            emails.push(item);
            if emails.len() >= limit {
                break;
            }
        }
        Ok::<Value, String>(json!({"emails": emails, "count": emails.len(), "account": email}))
    }
    .await;
    imap_close(&mut conn).await;
    result.map_err(|error| friendly_mail_error(&error))
}

fn parse_uid_arg(args: &Value) -> Result<u32, String> {
    if let Some(uid) = args["uid"].as_u64() {
        return u32::try_from(uid).map_err(|_| "메일 uid가 올바르지 않습니다.".to_string());
    }
    args["uid"]
        .as_str()
        .and_then(|value| value.trim().parse::<u32>().ok())
        .ok_or_else(|| "메일 uid가 필요합니다.".to_string())
}

pub async fn mail_read_tool(state: &AppState, args: &Value) -> Result<Value, String> {
    let (preset, email, password) = connected_account(state)?;
    let uid = parse_uid_arg(args)?;
    let mut conn = imap_open(preset, &email, &password).await.map_err(|error| friendly_mail_error(&error))?;
    let result = async {
        imap_examine_inbox(&mut conn).await?;
        let raw = imap_fetch_literal(&mut conn, "F1", uid, "").await?;
        let (headers_raw, body_raw) = split_headers_body(&raw);
        let headers = parse_headers(headers_raw);
        let header_text = |name: &str| {
            header_value(&headers, name)
                .map(decode_rfc2047)
                .unwrap_or_default()
        };
        let text = extract_text_part(&headers, body_raw).unwrap_or_default();
        let mut body: String = text.trim().chars().take(MAX_BODY_CHARS).collect();
        if text.chars().count() > MAX_BODY_CHARS {
            body.push_str("\n… (본문이 길어 일부만 표시)");
        }
        Ok::<Value, String>(json!({
            "uid": uid,
            "account": email,
            "from": header_text("from"),
            "to": header_text("to"),
            "subject": header_text("subject"),
            "date": header_text("date"),
            "body": body,
        }))
    }
    .await;
    imap_close(&mut conn).await;
    result.map_err(|error| friendly_mail_error(&error))
}

fn validated_mail_fields(args: &Value) -> Result<(Vec<String>, String, String), String> {
    let recipients = parse_recipients(args["to"].as_str().ok_or("받는 사람을 입력하세요.")?)?;
    let subject = args["subject"].as_str().unwrap_or("").trim().to_string();
    if subject.chars().count() > 300 || subject.chars().any(|ch| ch.is_control()) {
        return Err("제목을 확인하세요.".into());
    }
    let body = args["body"].as_str().unwrap_or("").to_string();
    if body.trim().is_empty() || body.chars().count() > MAX_BODY_CHARS {
        return Err(format!("본문은 1~{MAX_BODY_CHARS}자로 입력하세요."));
    }
    Ok((recipients, subject, body))
}

pub async fn mail_draft_tool(state: &AppState, args: &Value) -> Result<Value, String> {
    let (recipients, subject, body) = validated_mail_fields(args)?;
    let record = json!({
        "id": uuid::Uuid::new_v4().to_string(),
        "to": recipients.join(", "),
        "subject": subject,
        "body": body,
    });
    let saved = state
        .store
        .put(crate::kinds::personal::MAIL_DRAFT, &record)
        .ok_or_else(|| "메일 초안을 저장하지 못했습니다.".to_string())?;
    Ok(json!({
        "draft_id": saved["id"],
        "to": recipients,
        "subject": saved["subject"],
        "status": "draft",
        "sent": false,
    }))
}

pub async fn mail_send_tool(state: &AppState, args: &Value) -> Result<Value, String> {
    let (preset, email, password) = connected_account(state)?;
    let draft = args["draft_id"].as_str().filter(|id| !id.is_empty()).map(|id| {
        state
            .store
            .get(crate::kinds::personal::MAIL_DRAFT, id)
            .ok_or_else(|| "저장된 초안을 찾을 수 없습니다.".to_string())
    }).transpose()?;
    let fields = match draft.as_ref() {
        Some(record) => {
            let mut value = json!({"to": record["to"], "subject": record["subject"], "body": record["body"]});
            if let Some(to) = args["to"].as_str() { value["to"] = json!(to); }
            if let Some(subject) = args["subject"].as_str() { value["subject"] = json!(subject); }
            if let Some(body) = args["body"].as_str() { value["body"] = json!(body); }
            value
        }
        None => args.clone(),
    };
    let (recipients, subject, body) = validated_mail_fields(&fields)?;
    let message = build_message(&email, &recipients, &subject, &body).map_err(|error| friendly_mail_error(&error))?;
    smtp_send(preset, &email, &password, &recipients, &message)
        .await
        .map_err(|error| friendly_mail_error(&error))?;
    if let Some(record) = draft.as_ref() {
        if let Some(id) = record["id"].as_str() {
            state.store.remove(crate::kinds::personal::MAIL_DRAFT, id);
        }
    }
    Ok(json!({
        "sent": true,
        "to": recipients,
        "subject": subject,
        "account": email,
    }))
}
