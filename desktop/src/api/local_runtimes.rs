//! Consumer-friendly discovery of local OpenAI-compatible inference servers.
//!
//! Splash (default port 8000), Strata (8080), Ollama (11434) and LM Studio
//! (1234) all expose `GET /v1/models` on loopback. The desktop UI offers any
//! detected runtime as a one-click local provider instead of asking the user
//! to type base URLs and model ids.
use crate::state::AppState;
use axum::{
    extract::State,
    http::{header, StatusCode},
    response::{IntoResponse, Response},
    Json,
};
use futures_util::future::join_all;
use serde_json::{json, Value};
use std::time::Duration;

/// Default loopback ports. Splash and oMLX/vLLM commonly use 8000;
/// Strata and llama.cpp use 8080. A response is only accepted when it lists
/// at least one model, so an unrelated service on the port is ignored.
const CANDIDATES: &[(&str, u16)] = &[
    ("Splash", 8000),
    ("Strata", 8080),
    ("Ollama", 11434),
    ("LM Studio", 1234),
];
const PROBE_TIMEOUT: Duration = Duration::from_millis(900);
const MAX_MODELS: usize = 24;

fn extract_models(value: &Value) -> Vec<String> {
    let list = value
        .get("data")
        .and_then(Value::as_array)
        .or_else(|| value.get("models").and_then(Value::as_array));
    let Some(list) = list else {
        return Vec::new();
    };
    let mut models: Vec<String> = Vec::new();
    for item in list {
        let id = item
            .get("id")
            .and_then(Value::as_str)
            .or_else(|| item.get("name").and_then(Value::as_str))
            .or_else(|| item.get("model").and_then(Value::as_str));
        let Some(id) = id else { continue };
        let id = id.trim();
        if id.is_empty()
            || id.len() > 200
            || id.chars().any(char::is_control)
            || models.iter().any(|existing| existing == id)
        {
            continue;
        }
        models.push(id.to_string());
        if models.len() >= MAX_MODELS {
            break;
        }
    }
    models
}

async fn probe_candidate(client: &reqwest::Client, name: &str, port: u16) -> Option<Value> {
    let response = client
        .get(format!("http://127.0.0.1:{port}/v1/models"))
        .header(header::ACCEPT, "application/json")
        .timeout(PROBE_TIMEOUT)
        .send()
        .await
        .ok()?;
    if !response.status().is_success() {
        return None;
    }
    let bytes = response.bytes().await.ok()?;
    if bytes.len() > 256 * 1024 {
        return None;
    }
    let value: Value = serde_json::from_slice(&bytes).ok()?;
    let models = extract_models(&value);
    if models.is_empty() {
        return None;
    }
    Some(json!({
        "name": name,
        "base_url": format!("http://127.0.0.1:{port}/v1"),
        "models": models,
    }))
}

async fn probe(client: &reqwest::Client, candidates: &[(&str, u16)]) -> Vec<Value> {
    join_all(
        candidates
            .iter()
            .map(|(name, port)| probe_candidate(client, name, *port)),
    )
    .await
    .into_iter()
    .flatten()
    .collect()
}

/// `GET /api/local-runtimes` — detected local inference engines and models.
pub async fn list_local_runtimes(State(state): State<AppState>) -> Response {
    let Ok(client) = state.provider_http_client(3) else {
        return (
            StatusCode::INTERNAL_SERVER_ERROR,
            Json(json!({"error": "probe_unavailable"})),
        )
            .into_response();
    };
    let runtimes = probe(&client, CANDIDATES).await;
    Json(json!({"runtimes": runtimes})).into_response()
}

#[cfg(test)]
mod tests {
    use super::*;
    use axum::{routing::get, Router};

    #[test]
    fn model_lists_accept_openai_and_ollama_shapes() {
        let openai = json!({"object":"list","data":[{"id":"mock/model-a"},{"id":"mock/model-b"},{"id":"mock/model-a"}]});
        assert_eq!(extract_models(&openai), vec!["mock/model-a", "mock/model-b"]);
        let ollama = json!({"models":[{"name":"qwen3:latest"},{"model":"llama3:8b"}]});
        assert_eq!(extract_models(&ollama), vec!["qwen3:latest", "llama3:8b"]);
        assert!(extract_models(&json!({"data":[{"id":""},{"id":"bad\nname"}]})).is_empty());
        assert!(extract_models(&json!({"unrelated":true})).is_empty());
    }

    #[tokio::test]
    async fn probe_reports_only_live_openai_compatible_runtimes() {
        let listener = tokio::net::TcpListener::bind(("127.0.0.1", 0)).await.unwrap();
        let port = listener.local_addr().unwrap().port();
        let app = Router::new().route(
            "/v1/models",
            get(|| async { Json(json!({"data":[{"id":"local/model-a"}]})) }),
        );
        tokio::spawn(async move {
            let _ = axum::serve(listener, app).await;
        });
        let dead_listener = std::net::TcpListener::bind(("127.0.0.1", 0)).unwrap();
        let dead_port = dead_listener.local_addr().unwrap().port();
        drop(dead_listener);
        let client = reqwest::Client::new();
        let runtimes = probe(
            &client,
            &[("Mock", port), ("Closed", dead_port)],
        )
        .await;
        assert_eq!(runtimes.len(), 1);
        assert_eq!(runtimes[0]["name"], "Mock");
        assert_eq!(
            runtimes[0]["base_url"],
            format!("http://127.0.0.1:{port}/v1")
        );
        assert_eq!(runtimes[0]["models"][0], "local/model-a");
    }
}
