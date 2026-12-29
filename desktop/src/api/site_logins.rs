//! Site login vault + safe password/TOTP field injection.
//!
//! Metadata lives in the local record store; password and TOTP secret are
//! sealed with the existing ChaCha20-Poly1305 vault key (OS Keychain / Windows
//! Credential Manager). No API ever returns plaintext, and the `fill_secret`
//! tool only injects into a page whose hostname exactly matches the saved site.
use crate::state::AppState;
use axum::{
    extract::{Path, State},
    http::StatusCode,
    response::{IntoResponse, Response},
    Json,
};
use hmac::{Hmac, Mac};
use serde_json::{json, Value};
use sha1::Sha1;

type HmacSha1 = Hmac<Sha1>;

const MAX_PASSWORD_CHARS: usize = 1024;
const MAX_USERNAME_CHARS: usize = 200;
const MAX_SELECTOR_CHARS: usize = 512;

pub fn normalize_site_host(raw: &str) -> Result<String, String> {
    let host = raw.trim().trim_end_matches('.').to_ascii_lowercase();
    if host.is_empty() || host.len() > 253 {
        return Err("사이트 주소 형식이 올바르지 않습니다. 예: example.com".into());
    }
    if host.chars().any(|ch| {
        ch.is_control()
            || ch.is_whitespace()
            || matches!(ch, '/' | '\\' | '@' | '?' | '#' | ':' | '%')
    }) {
        return Err("사이트 주소는 호스트만 입력하세요. 예: example.com".into());
    }
    for label in host.split('.') {
        if label.is_empty()
            || label.len() > 63
            || !label.bytes().all(|byte| byte.is_ascii_alphanumeric() || byte == b'-')
            || label.starts_with('-')
            || label.ends_with('-')
        {
            return Err("사이트 주소 형식이 올바르지 않습니다. 예: example.com".into());
        }
    }
    Ok(host)
}

pub fn decode_base32_totp(secret: &str) -> Result<Vec<u8>, String> {
    let cleaned: String = secret
        .chars()
        .filter(|ch| !ch.is_whitespace() && *ch != '-' && *ch != '=')
        .collect();
    if cleaned.is_empty() {
        return Err("TOTP 비밀키가 비어 있습니다.".into());
    }
    let mut output = Vec::new();
    let mut buffer: u32 = 0;
    let mut bits: u8 = 0;
    for ch in cleaned.chars() {
        let upper = ch.to_ascii_uppercase();
        let value = match upper {
            'A'..='Z' => upper as u32 - 'A' as u32,
            '2'..='7' => upper as u32 - '2' as u32 + 26,
            _ => return Err("TOTP 비밀키는 Base32 형식이어야 합니다.".into()),
        };
        buffer = (buffer << 5) | value;
        bits += 5;
        if bits >= 8 {
            bits -= 8;
            output.push(((buffer >> bits) & 0xff) as u8);
        }
    }
    if output.len() < 10 {
        return Err("TOTP 비밀키가 너무 짧습니다.".into());
    }
    Ok(output)
}

/// RFC 6238 TOTP (HMAC-SHA1, 30-second step, 6 digits).
pub fn totp_code(secret: &str, unix_secs: i64) -> Result<String, String> {
    let key = decode_base32_totp(secret)?;
    let counter = (unix_secs.max(0) as u64) / 30;
    let mut mac = HmacSha1::new_from_slice(&key).map_err(|_| "TOTP 비밀키 오류".to_string())?;
    mac.update(&counter.to_be_bytes());
    let digest = mac.finalize().into_bytes();
    let offset = (digest[digest.len() - 1] & 0x0f) as usize;
    let binary = (((digest[offset] & 0x7f) as u32) << 24)
        | ((digest[offset + 1] as u32) << 16)
        | ((digest[offset + 2] as u32) << 8)
        | (digest[offset + 3] as u32);
    Ok(format!("{:06}", binary % 1_000_000))
}

fn projection(record: &Value) -> Value {
    let sealed = |field: &str| {
        record[field]
            .as_str()
            .is_some_and(|value| !value.is_empty())
    };
    json!({
        "id": record["id"],
        "site": record["site"],
        "username": record["username"],
        "hasPassword": sealed("passwordSealed"),
        "hasTotp": sealed("totpSealed"),
        "updatedAt": record["updatedAt"],
    })
}

fn failure(status: StatusCode, message: &str) -> Response {
    (status, Json(json!({"error": message}))).into_response()
}

pub async fn list(State(state): State<AppState>) -> Json<Value> {
    let mut records = state.store.all(crate::kinds::personal::SITE_LOGIN);
    records.sort_by(|left, right| {
        left["site"]
            .as_str()
            .unwrap_or("")
            .cmp(right["site"].as_str().unwrap_or(""))
    });
    let data: Vec<Value> = records.iter().map(projection).collect();
    Json(json!({"data": data}))
}

pub async fn save(State(state): State<AppState>, Json(body): Json<Value>) -> Response {
    let Some(site_raw) = body["site"].as_str() else {
        return failure(StatusCode::BAD_REQUEST, "사이트 주소를 입력하세요.");
    };
    let site = match normalize_site_host(site_raw) {
        Ok(site) => site,
        Err(message) => return failure(StatusCode::BAD_REQUEST, &message),
    };
    let Some(username_raw) = body["username"].as_str() else {
        return failure(StatusCode::BAD_REQUEST, "아이디를 입력하세요.");
    };
    let username: String = username_raw
        .chars()
        .filter(|ch| !ch.is_control())
        .collect::<String>()
        .trim()
        .to_string();
    if username.is_empty() || username.chars().count() > MAX_USERNAME_CHARS {
        return failure(StatusCode::BAD_REQUEST, "아이디를 확인하세요.");
    }
    let existing = match body["id"].as_str().filter(|id| !id.is_empty()) {
        Some(id) => match state.store.get(crate::kinds::personal::SITE_LOGIN, id) {
            Some(record) => Some(record),
            None => return failure(StatusCode::NOT_FOUND, "저장된 사이트 로그인을 찾을 수 없습니다."),
        },
        None => state
            .store
            .all(crate::kinds::personal::SITE_LOGIN)
            .into_iter()
            .find(|record| record["site"].as_str() == Some(site.as_str())),
    };
    if existing.is_none()
        && body["id"].as_str().filter(|id| !id.is_empty()).is_none()
        && state
            .store
            .all(crate::kinds::personal::SITE_LOGIN)
            .iter()
            .any(|record| record["site"].as_str() == Some(site.as_str()))
    {
        return failure(StatusCode::CONFLICT, "이미 등록된 사이트입니다.");
    }
    if let Some(id) = body["id"].as_str().filter(|id| !id.is_empty()) {
        if existing.is_none() {
            return failure(StatusCode::NOT_FOUND, "저장된 사이트 로그인을 찾을 수 없습니다.");
        }
        let _ = id;
    }
    let id = existing
        .as_ref()
        .and_then(|record| record["id"].as_str().map(str::to_string))
        .unwrap_or_else(|| uuid::Uuid::new_v4().to_string());

    let password = body["password"].as_str().unwrap_or("");
    let password_sealed = if password.is_empty() {
        existing
            .as_ref()
            .and_then(|record| record["passwordSealed"].as_str())
            .map(str::to_string)
    } else {
        if password.chars().count() > MAX_PASSWORD_CHARS {
            return failure(StatusCode::BAD_REQUEST, "비밀번호가 너무 깁니다.");
        }
        let sealed = state.vault.seal(password);
        if sealed.is_empty() {
            return failure(StatusCode::INTERNAL_SERVER_ERROR, "비밀번호를 암호화하지 못했습니다.");
        }
        Some(sealed)
    };
    let Some(password_sealed) = password_sealed else {
        return failure(StatusCode::BAD_REQUEST, "비밀번호를 입력하세요.");
    };

    let remove_totp = body["removeTotp"].as_bool() == Some(true);
    let totp_input = body["totp_secret"]
        .as_str()
        .or_else(|| body["totp"].as_str())
        .unwrap_or("");
    let totp_sealed = if remove_totp {
        None
    } else if !totp_input.trim().is_empty() {
        if let Err(message) = decode_base32_totp(totp_input) {
            return failure(StatusCode::BAD_REQUEST, &message);
        }
        let sealed = state.vault.seal(totp_input.trim());
        if sealed.is_empty() {
            return failure(StatusCode::INTERNAL_SERVER_ERROR, "TOTP 비밀키를 암호화하지 못했습니다.");
        }
        Some(sealed)
    } else {
        existing
            .as_ref()
            .and_then(|record| record["totpSealed"].as_str())
            .map(str::to_string)
    };

    let mut record = json!({
        "id": id,
        "site": site,
        "username": username,
        "passwordSealed": password_sealed,
        "totpSealed": totp_sealed,
    });
    if totp_sealed.is_none() {
        record["totpSealed"] = Value::Null;
    }
    let Some(saved) = state.store.put(crate::kinds::personal::SITE_LOGIN, &record) else {
        return failure(StatusCode::INTERNAL_SERVER_ERROR, "사이트 로그인을 저장하지 못했습니다.");
    };
    let projected = projection(&saved);
    // Emit only the redacted projection on the event bus.
    state.bus.record(crate::kinds::personal::SITE_LOGIN, &projected);
    Json(projected).into_response()
}

pub async fn remove(State(state): State<AppState>, Path(id): Path<String>) -> Response {
    if state.store.remove(crate::kinds::personal::SITE_LOGIN, &id) {
        Json(json!({"status": "deleted"})).into_response()
    } else {
        failure(StatusCode::NOT_FOUND, "저장된 사이트 로그인을 찾을 수 없습니다.")
    }
}

fn decrypt_field(state: &AppState, record: &Value, field: &str, missing: &str) -> Result<String, String> {
    record[field]
        .as_str()
        .and_then(|sealed| state.vault.open_secret(sealed))
        .ok_or_else(|| missing.to_string())
}

/// Tool `fill_secret(site, field, selector)`.
///
/// The current page host is checked before decryption. The decrypted value is
/// passed only to the page-side field setter; it is never included in the
/// returned JSON, error text, audit log or model context.
pub async fn fill_secret_tool(
    state: &AppState,
    owner_id: &str,
    args: &Value,
) -> Result<Value, String> {
    let site = normalize_site_host(args["site"].as_str().ok_or("site 인자가 필요합니다.")?)?;
    let field = args["field"].as_str().ok_or("field 인자가 필요합니다.")?;
    if !matches!(field, "password" | "totp") {
        return Err("field는 password 또는 totp만 지정할 수 있습니다.".into());
    }
    let selector = args["selector"]
        .as_str()
        .map(str::trim)
        .filter(|selector| !selector.is_empty() && selector.chars().count() <= MAX_SELECTOR_CHARS)
        .ok_or("selector 인자가 필요합니다.")?;
    let record = state
        .store
        .all(crate::kinds::personal::SITE_LOGIN)
        .into_iter()
        .find(|record| {
            record["site"]
                .as_str()
                .is_some_and(|saved| saved.eq_ignore_ascii_case(&site))
        })
        .ok_or("저장된 사이트 로그인이 없습니다.")?;
    let host = crate::engine::browser::current_page_host(owner_id).await?;
    let host = normalize_site_host(&host)
        .map_err(|_| "현재 페이지 호스트를 확인하지 못했습니다.".to_string())?;
    if host != site {
        return Err(format!(
            "현재 페이지({host})가 저장된 사이트({site})와 일치하지 않아 입력하지 않았습니다."
        ));
    }
    let value = if field == "password" {
        decrypt_field(state, &record, "passwordSealed", "저장된 비밀번호가 없습니다.")?
    } else {
        let secret = decrypt_field(state, &record, "totpSealed", "저장된 TOTP 비밀키가 없습니다.")?;
        totp_code(&secret, chrono::Utc::now().timestamp())?
    };
    crate::engine::browser::fill_on_matching_host(owner_id, &site, selector, &value).await?;
    Ok(json!({
        "filled": true,
        "site": site,
        "field": field,
        "submitted": false,
    }))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn site_host_normalization_rejects_urls_and_paths() {
        assert_eq!(normalize_site_host(" Example.COM. ").unwrap(), "example.com");
        assert_eq!(normalize_site_host("localhost").unwrap(), "localhost");
        for bad in ["https://example.com", "example.com/login", "user@example.com", "example.com:443", "exa mple.com"] {
            assert!(normalize_site_host(bad).is_err(), "{bad}");
        }
    }

    #[test]
    fn totp_matches_rfc_6238_vector() {
        let secret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";
        assert_eq!(totp_code(secret, 59).unwrap(), "287082");
        assert_eq!(totp_code(secret, 1111111109).unwrap(), "081804");
    }
}
