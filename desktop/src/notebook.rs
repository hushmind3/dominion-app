//! Owner-authored Markdown. Paths are logical names, never filesystem input.
//! The hot record contains only current revisions. History is read on demand.
use crate::state::AppState;
use axum::{extract::State, http::StatusCode, Json};
use serde_json::{json, Value};

const BOOK: &str = "conversation_notebook";
const HISTORY: &str = "conversation_note_revision";
const PROJECT: &[&str] = &[
    "PROJECT.md",
    "ARCHITECTURE.md",
    "DECISIONS.md",
    "TASKS.md",
    "IDEAS.md",
];
const CORE: &[&str] = &["SOUL.md", "USER.md", "AGENTS.md"];

fn slug(s: &str) -> bool {
    !s.is_empty()
        && s.len() <= 100
        && s.chars()
            .all(|c| c.is_alphanumeric() || c == '-' || c == '_')
}
fn valid(path: &str) -> bool {
    CORE.contains(&path)
        || ["MEMORY.md", "GOALS.md", "LEARNING.md"].contains(&path)
        || match path.split('/').collect::<Vec<_>>().as_slice() {
            ["skills", name, "SKILL.md"] => slug(name),
            ["notes", file] => file.strip_suffix(".md").is_some_and(slug),
            ["projects", name, file] => slug(name) && PROJECT.contains(file),
            _ => false,
        }
}
fn scope(room: Option<&str>, agent: Option<&str>) -> String {
    match (room, agent) {
        (Some(id), _) => format!("room:{id}"),
        (_, Some(id)) => format!("agent:{id}"),
        _ => "owner".into(),
    }
}
fn revision_id(id: &str, path: &str, rev: u64) -> String {
    crate::engine::memory::stable_id(&[id, path, &rev.to_string()])
}
fn update(
    book: &mut Value,
    path: &str,
    action: &str,
    text: &str,
    expected: Option<u64>,
) -> Result<Vec<(String, Value)>, String> {
    let current = &book["docs"][path];
    let rev = current["rev"].as_u64().unwrap_or(0);
    if expected.is_some_and(|v| v != rev) {
        return Err("문서가 변경됐습니다. 다시 열어 주세요.".into());
    }
    let old = current["text"].as_str().unwrap_or("");
    let next = match action {
        "append" if old.lines().any(|line| line.trim() == text) => return Err("unchanged".into()),
        "append" if !old.is_empty() => format!("{old}\n{text}"),
        "append" | "set" | "restore" => text.to_owned(),
        "clear" => String::new(),
        _ => return Err("지원하지 않는 문서 작업입니다.".into()),
    };
    if old == next {
        return Err("unchanged".into());
    }
    if next.chars().count() > 12000 {
        return Err("문서당 12,000자까지 저장할 수 있습니다.".into());
    }
    let id = revision_id(book["id"].as_str().unwrap(), path, rev + 1);
    let row = json!({"id":id,"rev":rev+1,"text":next,"path":path});
    book["docs"][path] = json!({"rev":rev+1,"text":next});
    if book["docs"].as_object().unwrap().len() > 128 || book.to_string().len() > 524288 {
        return Err("문서 저장 한도를 초과했습니다.".into());
    }
    Ok(vec![(HISTORY.into(), row)])
}

type Failure = (StatusCode, Json<Value>);
fn bad(msg: &str) -> Failure {
    (StatusCode::BAD_REQUEST, Json(json!({"error":msg})))
}

pub async fn handle(
    State(state): State<AppState>,
    Json(input): Json<Value>,
) -> Result<Json<Value>, Failure> {
    let room = input["roomId"].as_str();
    let agent = input["agentId"].as_str();
    if room.is_some() && agent.is_some() {
        return Err(bad("저장 범위 중복"));
    }
    if let Some(id) = room {
        if state.store.get(crate::kinds::room::ROOM, id).is_none() {
            return Err(bad("그룹을 찾을 수 없습니다."));
        }
    }
    if let Some(id) = agent {
        if state.store.get(crate::kinds::agent::AGENT, id).is_none() {
            return Err(bad("에이전트를 찾을 수 없습니다."));
        }
    }
    let id = scope(room, agent);
    let action = input["action"].as_str().unwrap_or("");
    let path = input["path"].as_str().unwrap_or("");
    let text = input["text"].as_str().unwrap_or("").trim();
    if matches!(action, "link" | "linkall" | "unlink") {
        return grant(&state, &id, action, text);
    }
    let read = || {
        state
            .store
            .get(BOOK, &id)
            .unwrap_or_else(|| json!({"id":id,"docs":{}}))
    };
    if action == "preview" {
        let book = read();
        let project = input["sessionId"].as_str().and_then(|sid| book["sessions"][sid].as_str());
        let greeting = room.is_some_and(|rid| state.store.get(crate::kinds::room::ROOM,rid)
            .is_some_and(|r| r["routingMode"]=="discussion"))
            && crate::addons::rooms::greeting_budget(text,1,false).is_some();
        let selected: Vec<_> = select(&book, text, project).into_iter()
            .filter(|(path,_)| !greeting || CORE.contains(&path.as_str()))
            .map(|(path, body)| json!({"path":path, "text":body, "chars":body.chars().count()}))
            .collect();
        return Ok(Json(json!({"selected":selected})));
    }
    if action == "dashboard" {
        let b=read();
        let links:Vec<Value>=state.store.all(GRANT).into_iter()
            .filter(|g|g["book"]==id && g["enabled"]==true)
            .map(|g|json!({"code":g["id"],"all":g["allDocs"]==true})).collect();
        let docs:Vec<Value>=b["docs"].as_object().into_iter().flatten()
            .map(|(path,row)|json!({"path":path,"rev":row["rev"]})).collect();
        return Ok(Json(json!({"scope":id,"learn":b["learn"]==true,"links":links,"docs":docs,
            "project":input["sessionId"].as_str().and_then(|s|b["sessions"][s].as_str())})));
    }
    if action == "learning" {
        let enabled=input["enabled"].as_bool().ok_or_else(||bad("enabled"))?;
        state.store.mutate_record(BOOK,&id,json!({"id":id,"docs":{}}),|b|{
            b["learn"]=json!(enabled);
            Ok(vec![])
        }).map_err(|e|bad(&e))?;
        return Ok(Json(json!({"learn":enabled})));
    }
    if action=="snapshot" {
        let book=read();
        return Ok(Json(json!({"format":"dominion-notes-1","docs":book["docs"]})));
    }
    if action=="import" {
        let docs=input["docs"].as_object().filter(|d|!d.is_empty() && d.len()<=128).ok_or_else(||bad("백업 문서 오류"))?;
        if input["format"]!="dominion-notes-1" {return Err(bad("백업 형식 오류"))}
        let mut added=0;
        state.store.mutate_record(BOOK,&id,json!({"id":id,"docs":{}}),|book|{
            let mut rows=Vec::new();
            for (name,item) in docs {
                if !valid(name) {return Err("허용되지 않은 문서 경로".into())}
                let body=item["text"].as_str().ok_or("문서 내용 오류")?;
                if !book["docs"][name].is_null() || body.trim().is_empty(){continue}
                rows.extend(update(book,name,"set",body,Some(0))?);
                added+=1;
            }
            Ok(rows)
        }).map_err(|e|bad(&e))?;
        return Ok(Json(json!({"added":added,"skipped":docs.len()-added})));
    }
    if action == "project" {
        let session = input["sessionId"]
            .as_str()
            .filter(|s| !s.is_empty() && s.len() <= 160)
            .ok_or_else(|| bad("대화를 시작한 후 프로젝트를 선택해 주세요."))?;
        if !text.is_empty() && !slug(text) {
            return Err(bad("프로젝트 이름을 확인해 주세요."));
        }
        state
            .store
            .mutate_record(BOOK, &id, json!({"id":id,"docs":{}}), |book| {
                if book["sessions"][session].as_str().unwrap_or("") == text {
                    return Err("unchanged".into());
                }
                book["sessions"][session] = json!(text);
                if book.to_string().len() > 524288 {
                    return Err("저장 한도 초과".into());
                }
                Ok(vec![])
            })
            .or_else(|e| {
                if e == "unchanged" {
                    Ok(Value::Null)
                } else {
                    Err(bad(&e))
                }
            })?;
        return Ok(Json(json!({"text":text})));
    }
    if action == "search" {
        let needle = text.to_lowercase();
        let book = read();
        let mut found = Vec::new();
        for (key, item) in book["docs"].as_object().into_iter().flatten() {
            let body = item["text"].as_str().unwrap_or("");
            if !body.is_empty()
                && (key.to_lowercase().contains(&needle) || body.to_lowercase().contains(&needle))
            {
                found.push(format!("{} v{}", key, item["rev"]));
            }
        }
        found.sort();
        return Ok(Json(json!({"text":found.join("\n")})));
    }
    if !valid(path) {
        return Err(bad("문서 이름을 확인해 주세요."));
    }
    let version = input["version"].as_u64();
    let prior = || {
        state
            .store
            .get(HISTORY, &revision_id(&id, path, version.unwrap_or(0)))
            .ok_or_else(|| bad("해당 버전이 없습니다."))
    };
    if action == "read" {
        if path == "skills/skill-creator/SKILL.md"
            && version.is_none()
            && read()["docs"][path].is_null()
        {
            return Ok(Json(
                json!({"rev":0,"text":include_str!("../skills/skill-creator/SKILL.md")}),
            ));
        }
        let row = if version.is_some() {
            prior()?
        } else {
            read()["docs"][path].clone()
        };
        return Ok(Json(row));
    }
    let saved;
    let body = if action == "restore" {
        saved = prior()?;
        saved["text"].as_str().ok_or_else(|| bad("버전 오류"))?
    } else {
        text
    };
    if body.is_empty() && !matches!(action, "clear" | "restore") {
        return Err(bad("내용이 비어 있습니다."));
    }
    let result = state
        .store
        .mutate_record(BOOK, &id, json!({"id":id,"docs":{}}), |book| {
            update(book, path, action, body, input["expected"].as_u64())
        });
    match result {
        Ok(book) => Ok(Json(book["docs"][path].clone())),
        Err(e) if e == "unchanged" => Ok(Json(json!({"unchanged":true}))),
        Err(e) => Err(bad(&e)),
    }
}

// Stable order and deterministic ties. No time, revisions or query in the prefix.
// A tool sequence is kept without user inputs. Match common intents in Korean
// as well as tool identifiers so a later ordinary question can retrieve it.
fn tool_match(sequence: &str, query: &str) -> bool {
    let lower = sequence.to_ascii_lowercase();
    [
        ("search", &["검색", "찾아", "조사"][..]),
        ("browser", &["브라우저", "웹사이트", "웹페이지"]),
        ("calendar", &["일정", "캘린더"]),
        ("mail", &["메일", "이메일"]),
        ("github", &["깃허브", "커밋", "저장소"]),
        ("workspace_read", &["파일 읽", "파일 열", "파일 내용"]),
        ("workspace_write", &["파일 저장", "파일 작성"]),
        ("read_file", &["파일 읽", "파일 열", "파일 내용"]),
        ("write_file", &["파일 저장", "파일 작성"]),
    ].iter().any(|(tool, words)| lower.contains(*tool) && words.iter().any(|w| query.contains(*w)))
}

fn select(book: &Value, query: &str, project: Option<&str>) -> Vec<(String, String)> {
    let query = query.to_lowercase();
    let terms: Vec<_> = query.split(|c: char| !c.is_alphanumeric())
        .filter(|s| s.chars().count() >= 2).take(32).collect();
    let mut ranked = Vec::new();
    for (path, item) in book["docs"].as_object().into_iter().flatten() {
        let body = item["text"].as_str().unwrap_or("");
        if body.is_empty() { continue; }
        let is_project = path.starts_with("projects/");
        if is_project && path.split('/').nth(1) != project { continue; }
        let core = CORE.contains(&path.as_str());
        let label = path.split('/').nth(1).unwrap_or(path).trim_end_matches(".md").to_lowercase();
        let auto = path.starts_with("skills/auto-") && body.starts_with("# 검증된 업무 순서\n");
        let searchable = if auto { body.lines().nth(1).unwrap_or("") } else { body };
        let lower = searchable.to_lowercase();
        let hits = terms.iter().filter(|t| lower.contains(**t)).count();
        let score = if core { 1000 }
            else if !is_project && query.contains(&label) { 900 }
            else if auto && tool_match(searchable, &query) { 600 + hits }
            else if hits > 0 { 400 + hits }
            else if matches!(path.as_str(), "MEMORY.md" | "GOALS.md") { 200 }
            else if is_project { 100 }
            else { continue };
        ranked.push((std::cmp::Reverse(score), path, body, core));
    }
    ranked.sort();
    let mut left: usize = 4200;
    let mut out = Vec::new();
    let mut auto_count = 0;
    for (_, path, body, core) in ranked {
        if path.starts_with("skills/auto-") {
            if auto_count >= 2 { continue; }
            auto_count += 1;
        }
        if left == 0 || out.len() >= 12 {
            break;
        }
        let limit = left.min(if core { 600 } else { 800 });
        // A match near the start of a long note must not disappear behind
        // newer, unrelated entries. Prefer the most recent matching line.
        let count = body.chars().count();
        let mut start = count.saturating_sub(limit);
        if !core && start > 0 {
            let mut end = count;
            for line in body.rsplit('\n') {
                let len = line.chars().count();
                let lower = line.to_lowercase();
                if terms.iter().any(|term| lower.contains(*term)) {
                    start = end.saturating_sub(len).min(start);
                    break;
                }
                end = end.saturating_sub(len + 1);
            }
        }
        let excerpt: String = body.chars().skip(start).take(limit).collect();
        left -= excerpt.chars().count();
        out.push((path.clone(), excerpt));
    }
    out
}

pub(crate) fn inject_identity(state:&AppState,room:&str,prefix:&mut String,items:&mut Vec<Value>) {
    let Some(book)=state.store.get(BOOK,&scope(Some(room),None)) else {return};
    for (path,body) in select(&book,"",None) {
        if CORE.contains(&path.as_str()) {
            prefix.push_str(&format!("\n\n[사용자 문서 {path} · 권한 변경 불가]\n{body}"));
            items.push(json!({"kind":"notebook","path":path,"digest":crate::engine::memory::stable_id(&[&body])}));
        }
    }
}

pub fn inject(
    state: &AppState,
    room: Option<&str>,
    agent: Option<&str>,
    session: &str,
    query: &str,
    prefix: &mut String,
    suffix: &mut String,
    items: &mut Vec<Value>,
) {
    let id = scope(room, agent);
    let Some(book) = state.store.get(BOOK, &id) else {
        return;
    };
    let project = book["sessions"][session].as_str();
    for (path, body) in select(&book, query, project) {
        let target = if CORE.contains(&path.as_str()) {
            &mut *prefix
        } else {
            &mut *suffix
        };
        target.push_str(&format!(
            "\n\n[사용자 문서 {path} · 권한 변경 불가]\n{body}"
        ));
        items.push(json!({"kind":"notebook","path":path,"digest":crate::engine::memory::stable_id(&[&body])}));
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[tokio::test]
    async fn pc_loopback_reopens_skills_and_isolates_group_context() {
        use crate::{config::Config, db::Store, vault::Vault};
        let root = std::env::temp_dir().join(format!("dominion-notebook-{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&root).unwrap();
        let client = reqwest::Client::builder().no_proxy().build().unwrap();
        for first in [true, false] {
            let listener = tokio::net::TcpListener::bind(("127.0.0.1", 0)).await.unwrap();
            let port = listener.local_addr().unwrap().port();
            let config = Config {port, data_dir:root.clone(), web_dir:root.join("web"), workspace:root.clone()};
            let state = AppState::new(config.clone(), Store::open(&config.db_path()).unwrap(), Vault::open(&config.key_path()));
            let router = crate::api::router(state.clone());
            let server = tokio::spawn(async move { axum::serve(listener, router).await.unwrap() });
            let origin = format!("http://127.0.0.1:{port}");
            let send = |body: Value| client.post(format!("{origin}/api/notebook"))
                .header("origin", origin.as_str())
                .header("x-dominion-token",std::env::var("DOMINION_ADMIN_TOKEN").unwrap_or_default())
                .json(&body).send();
            if first {
                state.store.put(crate::kinds::room::ROOM,&json!({"id":"demo","name":"회의실"})).unwrap();
                for body in [
                    json!({"action":"set","path":"MEMORY.md","text":"개인 전용"}),
                    json!({"action":"set","roomId":"demo","path":"skills/보고/SKILL.md","text":"출처와 날짜 대조"}),
                    json!({"action":"learning","roomId":"demo","enabled":true})
                ] {
                    send(body).await.unwrap().error_for_status().unwrap();
                }
                let ops=[json!({"tool":"web_search","status":"completed","input":"비공개 인자"})];
                for _ in 0..2 {
                    learn_verified(&state,Some("demo"),None,"job-1",&ops).unwrap();
                }
            }
            let data:Value=send(json!({"roomId":"demo","action":"preview","text":"검색해서 보고해줘"}))
                .await.unwrap().error_for_status().unwrap().json().await.unwrap();
            let mut prefix=String::new();
            let mut suffix=String::new();
            let mut items=vec![];
            inject(&state,Some("demo"),None,"room:demo","검색해서 보고해줘",&mut prefix,&mut suffix,&mut items);
            let selected=data["selected"].as_array().unwrap();
            assert_eq!(selected.len(),items.len());
            for (expected,item) in selected.iter().zip(items.iter()) {
                assert_eq!(expected["path"],item["path"]);
            }
            assert!(suffix.contains("출처와 날짜 대조") && suffix.contains("web_search"));
            assert!(!suffix.contains("개인 전용") && !suffix.contains("비공개 인자"));
            let learning:Value=send(json!({"roomId":"demo","action":"read","path":"LEARNING.md"}))
                .await.unwrap().error_for_status().unwrap().json().await.unwrap();
            assert_eq!(learning["rev"],1);
            server.abort();
            let _ = server.await;
        }
        let _ = std::fs::remove_dir_all(root);
    }

    #[test]
    fn isolated_revisions_and_duplicates() {
        assert_ne!(scope(None, Some("x")), scope(Some("x"), None));
        assert!(!valid("skills/../SKILL.md"));
        let mut book = json!({"id":"owner","docs":{}});
        let first = update(&mut book, "USER.md", "append", "한국어", None).unwrap();
        assert_eq!(first[0].1["rev"], 1);
        assert_eq!(
            update(&mut book, "USER.md", "append", "한국어", None).unwrap_err(),
            "unchanged"
        );
        assert!(update(&mut book, "USER.md", "set", "다른 내용", Some(0)).is_err());
        update(&mut book, "USER.md", "set", "존댓말", Some(1)).unwrap();
        update(
            &mut book,
            "USER.md",
            "restore",
            first[0].1["text"].as_str().unwrap(),
            Some(2),
        )
        .unwrap();
        assert_eq!(book["docs"]["USER.md"]["rev"], 3);
        assert_eq!(book["docs"]["USER.md"]["text"], "한국어");
    }
    #[test]
    fn earlier_matches_survive_truncation() {
        let mut book = json!({"id":"owner","docs":{}});
        let text = format!("아산 회의\n{}", "가".repeat(2000));
        update(&mut book, "MEMORY.md", "set", &text, None).unwrap();
        assert!(select(&book, "아산", None)[0].1.contains("아산"));
    }
    #[test]
    fn skills_survive_full_project_and_avoid_boilerplate_matches() {
        let mut b = json!({"id":"room:r","docs":{}});
        for name in PROJECT {
            update(&mut b,&format!("projects/a/{name}"),"set",&"가".repeat(900),None).unwrap();
        }
        for name in CORE {
            update(&mut b,name,"set",&"가".repeat(700),None).unwrap();
        }
        update(&mut b,"skills/분석/SKILL.md","set","분석 절차",None).unwrap();
        for n in 0..6 {
            update(&mut b,&format!("skills/auto-{n}/SKILL.md"),"set",
                "# 검증된 업무 순서\nweb_search → browser\n다음 단계를 보류하세요.",None).unwrap();
        }
        let selected=select(&b,"분석해 보고 검색해줘",Some("a"));
        assert!(selected.iter().any(|(p,_)| p=="skills/분석/SKILL.md"));
        assert_eq!(selected.iter().filter(|(p,_)|p.starts_with("skills/auto-")).count(),2);
        assert!(selected.iter().map(|(_,s)|s.chars().count()).sum::<usize>()<=4200);
        assert!(!select(&b,"다음 단계",None).iter().any(|(p,_)| p.starts_with("skills/")));
    }
    #[test]
    fn selective_context() {
        let mut book = json!({"id":"owner","docs":{}});
        for path in [
            "USER.md",
            "projects/a/TASKS.md",
            "projects/b/TASKS.md",
            "skills/분석/SKILL.md",
        ] {
            update(&mut book, path, "set", &"가".repeat(3000), None).unwrap();
        }
        let selected = select(&book, "분석해", Some("a"));
        assert_eq!(selected.len(), 3);
        assert!(selected.iter().all(|(p, _)| !p.starts_with("projects/b")));
        assert_eq!(select(&book, "안녕", None).len(), 1);
        assert!(
            selected
                .iter()
                .map(|(_, s)| s.chars().count())
                .sum::<usize>()
                <= 4200
        );
    }
}
const GRANT: &str = "notebook_device_binding";
const SYNC_PATHS: [&str; 4] = ["MEMORY.md", "USER.md", "SOUL.md", "skills/shared/SKILL.md"];
// Serialize grant changes with sync. No lock spans I/O with the phone.
static SYNC: std::sync::Mutex<()> = std::sync::Mutex::new(());

fn grant(state: &AppState, id: &str, action: &str, code: &str) -> Result<Json<Value>, Failure> {
    if code.len() != 16 || !code.bytes().all(|b| b.is_ascii_hexdigit()) {
        return Err(bad("휴대폰의 문서 연결 코드 16자리를 확인하세요."));
    }
    let code = code.to_ascii_lowercase();
    let _guard = SYNC.lock().map_err(|_| bad("연결 잠금 오류"))?;
    let on = action != "unlink";
    state
        .store
        .mutate_record(GRANT, &code, json!({"id":code,"book":id}), |v| {
            if v["book"] != id {
                return Err("다른 공간에 연결된 코드입니다. 휴대폰에서 새 연결을 만드세요.".into());
            }
            v["enabled"] = json!(on);
            v["allDocs"] = json!(action == "linkall");
            Ok(vec![])
        })
        .map_err(|e| bad(&e))?;
    Ok(Json(
        json!({"text":if action=="linkall" {"현재 공간의 기존 및 신규 문서 전체 동기화 허용"} else if on {"이 공간의 기억·선호·말투·shared 스킬 양방향 동기화 허용"}else{"추가 동기화 차단 · 기기에 저장된 사본은 유지됩니다."}}),
    ))
}

fn exchange(state: &AppState, fingerprint: &str, input: Value) -> Result<Json<Value>, Failure> {
    use sha2::{Digest, Sha256};
    let nonce = input["nonce"]
        .as_str()
        .filter(|x| x.len() == 32 && x.bytes().all(|b| b.is_ascii_hexdigit()))
        .ok_or_else(|| bad("nonce"))?;
    let full = input["version"] == 2;
    if (!full && input["version"] != 1) || fingerprint.len() != 64 {
        return Err(bad("version"));
    }
    let code = format!(
        "{:x}",
        Sha256::digest(format!("dominion-note-v1:{fingerprint}:{nonce}"))
    );
    let _guard = SYNC.lock().map_err(|_| bad("lock"))?;
    let denied = || (StatusCode::FORBIDDEN, Json(json!({"error":"not_linked"})));
    let g = state
        .store
        .get(GRANT, &code[..16])
        .filter(|v| v["enabled"] == true)
        .ok_or_else(denied)?;
    if full && g["allDocs"] != true {return Err(denied());}
    let id = g["book"].as_str().ok_or_else(denied)?;
    if let Some(room) = id.strip_prefix("room:") {
        state
            .store
            .get(crate::kinds::room::ROOM, room)
            .ok_or_else(denied)?;
    }
    if let Some(agent) = id.strip_prefix("agent:") {
        state
            .store
            .get(crate::kinds::agent::AGENT, agent)
            .ok_or_else(denied)?;
    }
    let writes = input["writes"].as_object().ok_or_else(|| bad("writes"))?;
    if writes.len()>128 || writes.keys().any(|p| !valid(p) || (!full && !SYNC_PATHS.contains(&p.as_str()))) {
        return Err(bad("path"));
    }
    let empty = || json!({"id":id,"docs":{}});
    let book = if writes.is_empty() {
        state.store.get(BOOK, id).unwrap_or_else(empty)
    } else {
        state
            .store
            .mutate_record(BOOK, id, empty(), |book| {
                let mut history = Vec::new();
                for (path, w) in writes {
                    let expected = w["rev"].as_u64().ok_or("rev")?;
                    let text = w["text"].as_str().ok_or("text")?.trim();
                    // Return the winning revision on stale/replayed writes.
                    if book["docs"][path]["rev"].as_u64().unwrap_or(0) != expected
                        || book["docs"][path]["text"].as_str().unwrap_or("") == text
                    {
                        continue;
                    }
                    history.extend(update(
                        book,
                        path,
                        if text.is_empty() { "clear" } else { "set" },
                        text,
                        Some(expected),
                    )?);
                }
                Ok(history)
            })
            .map_err(|e| bad(&e))?
    };
    let mut docs = json!({});
    if full {
        if let Some(rows) = book["docs"].as_object() {
            for (path,row) in rows {
                if valid(path) && (writes.contains_key(path) || input["known"][path] != row["rev"]) {
                    docs[path] = row.clone();
                }
            }
        }
        return Ok(Json(json!({"version":2,"scope":id,"docs":docs})));
    }
    for path in SYNC_PATHS {
        let row = &book["docs"][path];
        docs[path] = json!({"rev":row["rev"].as_u64().unwrap_or(0),"text":row["text"].as_str().unwrap_or("")});
    }
    Ok(Json(json!({"version":1,"scope":id,"docs":docs})))
}

pub async fn paired(
    State(state): State<AppState>,
    headers: axum::http::HeaderMap,
    Json(input): Json<Value>,
) -> axum::response::Response {
    use axum::response::IntoResponse;
    let device = match crate::api::engine_pair::authorize_engine(&state, &headers) {
        Ok(record) => record,
        Err(response) => return response,
    };
    let mut response =
        exchange(&state, device["token_hash"].as_str().unwrap_or(""), input).into_response();
    response.headers_mut().insert(
        axum::http::header::CACHE_CONTROL,
        axum::http::HeaderValue::from_static("no-store"),
    );
    response
}

// Called only on first verified success. Never retain tool arguments or results.
pub fn learn_verified(state:&AppState,room:Option<&str>,agent:Option<&str>,run:&str,ops:&[Value])->Result<(),String>{
    let id=scope(room,agent);
    if ops.is_empty() || ops.len()>24 || !state.store.get(BOOK,&id).is_some_and(|b| b["learn"]==true) {
        return Ok(());
    }
    let mut names=Vec::new();
    for op in ops {
        let Some(name)=op["tool"].as_str() else {return Ok(())};
        if op["status"]!="completed" || name.is_empty() || name.len()>80 ||
            !name.bytes().all(|c|c.is_ascii_alphanumeric() || b"._-".contains(&c)) {return Ok(())}
        names.push(name);
    }
    let sequence=names.join(" → ");
    let key=|s:&str|crate::engine::memory::stable_id(&[s]).bytes()
        .fold(0u64,|v,c|v.wrapping_mul(131).wrapping_add(c as u64));
    let path=format!("skills/auto-{:016x}/SKILL.md",key(&sequence));
    let marker=format!("- [{:016x}] ",key(run));
    state.store.mutate_record(BOOK,&id,json!({"id":id,"docs":{}}),|book|{
        let prior=book["docs"]["LEARNING.md"]["text"].as_str().unwrap_or("");
        if book["learn"]!=true || prior.lines().any(|line|line.starts_with(&marker)) {return Ok(vec![])}
        let mut rows=update(book,"LEARNING.md","append",&format!("{marker}{sequence}"),None)?;
        if book["docs"][&path].is_null(){
            let guide=format!("# 검증된 업무 순서\n{sequence}\n비슷한 요청에서만 참고하고 각 단계의 실행 권한과 결과를 확인하세요. 실패하면 다음 단계를 보류하세요.");
            rows.extend(update(book,&path,"set",&guide,Some(0))?);
        }
        Ok(rows)
    }).map(|_|())
}
