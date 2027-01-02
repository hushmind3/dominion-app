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

pub(crate) fn append(
    state: &AppState, session: &str, agent: Option<&str>, path: &str,
    entry: &str, source: Option<&str>, checkpoint: Option<&crate::db::MemoryCheckpoint>,
) -> Result<(), String> {
    let id = scope(None, agent);
    match state.store.mutate_record_if_pending(BOOK, &id, json!({"id":id,"docs":{}}), checkpoint, |book| {
        let old=book["docs"][path]["text"].as_str().unwrap_or("");
        let next=crate::addons::continuity::merge(old,entry).ok_or("unchanged")?;
        let mut revisions = update(book, path, "set", &next, None)?;
        for (_, row) in &mut revisions {
            row["sourceMessageId"] = json!(source);
            row["sessionId"] = json!(session);
            row["source"] = json!("automatic_checkpoint");
        }
        Ok(revisions)
    }) {
        Ok(_) => Ok(()),
        Err(e) if e == "unchanged" || e == "checkpoint_superseded" => Ok(()),
        Err(e) => Err(e),
    }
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
    let read = || {
        state
            .store
            .get(BOOK, &id)
            .unwrap_or_else(|| json!({"id":id,"docs":{}}))
    };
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
fn select(book: &Value, query: &str, project: Option<&str>) -> Vec<(String, String)> {
    let query = query.to_lowercase();
    let terms: Vec<_> = query
        .split(|c: char| !c.is_alphanumeric())
        .filter(|s| s.chars().count() >= 2)
        .take(32)
        .collect();
    let mut ranked = Vec::new();
    for (path, item) in book["docs"].as_object().into_iter().flatten() {
        let body = item["text"].as_str().unwrap_or("");
        if body.is_empty() {
            continue;
        }
        let is_project = path.starts_with("projects/");
        if is_project && path.split('/').nth(1) != project {
            continue;
        }
        let core = CORE.contains(&path.as_str());
        let label = path.split('/').nth(1).unwrap_or(path).to_lowercase();
        let topic = matches!(path.as_str(), "MEMORY.md" | "GOALS.md")
            && crate::addons::continuity::topic_offset(body, &query).is_some();
        let score = if topic {
            900
        } else if core {
            1000
        } else if is_project {
            200
        } else if query.contains(&label) {
            100
        } else {
            let lower = body.to_lowercase();
            terms.iter().filter(|t| lower.contains(**t)).count()
        };
        if score > 0 || matches!(path.as_str(), "MEMORY.md" | "GOALS.md") {
            ranked.push((std::cmp::Reverse(score), path, body, core));
        }
    }
    ranked.sort();
    let mut left: usize = 4200;
    let mut out = Vec::new();
    for (_, path, body, core) in ranked {
        if left == 0 || out.len() >= 12 {
            break;
        }
        let limit = left.min(if core { 600 } else { 800 });
        // A match near the start of a long note must not disappear behind
        // newer, unrelated entries. Prefer the most recent matching line.
        let count = body.chars().count();
        let mut start = count.saturating_sub(limit);
        let named = matches!(path.as_str(), "MEMORY.md" | "GOALS.md")
            .then(|| crate::addons::continuity::topic_offset(body, &query)).flatten();
        if let Some(offset) = named {
            start = start.min(offset);
        } else if !core && start > 0 {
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
