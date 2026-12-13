//! 通用 HTTP 消息入口。不解释 command、search 等客户端私有字段。
use crate::{
    device::{Credentials, DeviceInput, Store, key_digest},
    push::{Delivery, Message},
    tasks::Tasks,
};
use axum::{
    Json, Router,
    body::Bytes,
    extract::{DefaultBodyLimit, Path, Query, State},
    http::{HeaderMap, StatusCode, header},
    response::{IntoResponse, Response},
    routing::{get, post},
};
use serde::Deserialize;
use serde_json::{Value, json};
use std::{
    sync::Arc,
    time::{Duration, Instant},
};
use tokio::sync::watch;

pub struct AppState {
    pub devices: Store,
    pub delivery: Delivery,
    pub registration_secret: Option<String>,
    pub tasks: Tasks,
}

type ApiError = (StatusCode, Json<Value>);
type ApiResult<T> = Result<T, ApiError>;

fn fail(status: StatusCode, message: &'static str) -> ApiError {
    (status, Json(json!({ "error": message })))
}

fn database_error() -> ApiError {
    fail(StatusCode::INTERNAL_SERVER_ERROR, "storage error")
}

fn require_registration_secret(headers: &HeaderMap, secret: &Option<String>) -> ApiResult<()> {
    let expected = secret
        .as_ref()
        .ok_or_else(|| fail(StatusCode::SERVICE_UNAVAILABLE, "registration is disabled"))?;
    let received = headers
        .get("x-registration-secret")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("");
    // 只用于注册准入，与每设备唯一的投递密钥不是同一种用途。
    if received == expected {
        Ok(())
    } else {
        Err(fail(
            StatusCode::UNAUTHORIZED,
            "registration is unauthorized",
        ))
    }
}

fn validate_input(state: &AppState, device: &DeviceInput) -> ApiResult<()> {
    if !device.validate() {
        return Err(fail(StatusCode::BAD_REQUEST, "invalid push destination"));
    }
    if !state.delivery.available(device.platform) {
        return Err(fail(
            StatusCode::SERVICE_UNAVAILABLE,
            "push provider is not configured",
        ));
    }
    Ok(())
}

pub fn router(state: Arc<AppState>) -> Router {
    Router::new()
        .route("/healthz", get(|| async { "ok\n" }))
        .route(
            "/devices",
            post(register).get(device_status).put(update).delete(remove),
        )
        .route("/devices/rotate", post(rotate))
        .route("/commands/{id}", post(command).get(command_status))
        .route("/commands/{id}/result", post(command_result))
        .route("/push", post(push_by_header))
        .layer(DefaultBodyLimit::max(8192))
        .with_state(state)
}

async fn register(
    State(state): State<Arc<AppState>>,
    headers: HeaderMap,
    Json(input): Json<DeviceInput>,
) -> ApiResult<(StatusCode, Json<Credentials>)> {
    require_registration_secret(&headers, &state.registration_secret)?;
    Ok((StatusCode::CREATED, issue(&state, input, None)?))
}

async fn rotate(
    State(state): State<Arc<AppState>>,
    headers: HeaderMap,
    Json(input): Json<DeviceInput>,
) -> ApiResult<Json<Credentials>> {
    issue(&state, input, Some(bearer(&headers)?))
}

fn issue(state: &AppState, input: DeviceInput, old: Option<&str>) -> ApiResult<Json<Credentials>> {
    validate_input(state, &input)?;
    state
        .devices
        .issue(&input, old)
        .map_err(|_| database_error())?
        .map(Json)
        .ok_or_else(|| fail(StatusCode::UNAUTHORIZED, "unknown device or destination"))
}

async fn device_status(
    State(state): State<Arc<AppState>>,
    headers: HeaderMap,
) -> ApiResult<Json<Value>> {
    let device = state
        .devices
        .lookup(bearer(&headers)?)
        .map_err(|_| database_error())?
        .ok_or_else(|| fail(StatusCode::NOT_FOUND, "device not found"))?;
    // 刻意不返回系统推送令牌或其他敏感的路由信息。
    Ok(Json(json!({"platform": device.platform})))
}

async fn update(
    State(state): State<Arc<AppState>>,
    headers: HeaderMap,
    Json(input): Json<DeviceInput>,
) -> ApiResult<StatusCode> {
    validate_input(&state, &input)?;
    if state
        .devices
        .update(bearer(&headers)?, &input)
        .map_err(|_| database_error())?
    {
        Ok(StatusCode::NO_CONTENT)
    } else {
        Err(fail(StatusCode::NOT_FOUND, "device not found"))
    }
}

async fn remove(State(state): State<Arc<AppState>>, headers: HeaderMap) -> ApiResult<StatusCode> {
    if state
        .devices
        .remove(bearer(&headers)?)
        .map_err(|_| database_error())?
    {
        Ok(StatusCode::NO_CONTENT)
    } else {
        Err(fail(StatusCode::NOT_FOUND, "device not found"))
    }
}

fn bearer(headers: &HeaderMap) -> ApiResult<&str> {
    headers
        .get(header::AUTHORIZATION)
        .and_then(|v| v.to_str().ok())
        .and_then(|v| v.strip_prefix("Bearer "))
        .filter(|key| !key.is_empty())
        .ok_or_else(|| fail(StatusCode::UNAUTHORIZED, "missing device key"))
}

async fn push_by_header(
    State(state): State<Arc<AppState>>,
    headers: HeaderMap,
    body: Bytes,
) -> ApiResult<StatusCode> {
    let key = bearer(&headers)?;
    let content_type = headers
        .get(header::CONTENT_TYPE)
        .and_then(|v| v.to_str().ok())
        .unwrap_or("text/plain")
        .split(';')
        .next()
        .unwrap_or("")
        .trim();
    let message = decode_message(body, content_type)?;
    let device = if key.starts_with("pgs_") {
        authorized_sender(&state, key)?.1
    } else {
        state
            .devices
            .lookup(key)
            .map_err(|_| database_error())?
            .ok_or_else(|| fail(StatusCode::UNAUTHORIZED, "unknown device"))?
    };
    state
        .delivery
        .send(&device, &message)
        .await
        .map_err(|err| {
            // 返回精简的提供商故障，不包含推送令牌和消息正文。
            eprintln!("delivery failure: {err}");
            fail(
                StatusCode::BAD_GATEWAY,
                "push provider did not accept message",
            )
        })?;
    // 只表示平台受理，绝不意味着目标设备已经展示或执行了消息。
    Ok(StatusCode::ACCEPTED)
}

fn decode_message(body: Bytes, content_type: &str) -> ApiResult<Message> {
    if body.is_empty() || body.len() > 2800 {
        return Err(fail(
            StatusCode::PAYLOAD_TOO_LARGE,
            "message size must be 1..2800 bytes",
        ));
    }
    let raw = String::from_utf8(body.to_vec())
        .map_err(|_| fail(StatusCode::BAD_REQUEST, "message must be UTF-8"))?;
    Message::from_raw(raw, content_type)
        .map_err(|_| fail(StatusCode::BAD_REQUEST, "unsupported or invalid message"))
}

fn authorized_sender(state: &AppState, key: &str) -> ApiResult<(String, DeviceInput)> {
    state
        .devices
        .sender(key)
        .map_err(|_| database_error())?
        .ok_or_else(|| fail(StatusCode::UNAUTHORIZED, "unknown sender"))
}

fn command_id(id: &str) -> ApiResult<()> {
    if (8..=64).contains(&id.len())
        && id
            .bytes()
            .all(|c| c.is_ascii_alphanumeric() || b"-_.".contains(&c))
    {
        Ok(())
    } else {
        Err(fail(StatusCode::BAD_REQUEST, "invalid request id"))
    }
}

async fn response(
    id: &str,
    mut rx: watch::Receiver<Option<String>>,
    wait: u64,
    delivery: Duration,
) -> Response {
    let start = Instant::now();
    if wait > 0 && rx.borrow_and_update().is_none() {
        let _ = tokio::time::timeout(Duration::from_secs(wait), rx.changed()).await;
    }
    let (status, body) = match rx.borrow().as_ref() {
        Some(result) => (
            StatusCode::OK,
            Json(json!({"id": id, "status": "done", "result": result})),
        ),
        None => (
            StatusCode::ACCEPTED,
            Json(json!({"id": id, "status": "pending"})),
        ),
    };
    let timing = format!(
        "delivery;dur={}, wait;dur={}",
        delivery.as_millis(),
        start.elapsed().as_millis()
    );
    (
        status,
        [
            ("cache-control", "no-store".to_owned()),
            ("server-timing", timing),
        ],
        body,
    )
        .into_response()
}

async fn command(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    headers: HeaderMap,
    body: Bytes,
) -> ApiResult<Response> {
    command_id(&id)?;
    let (hash, device) = authorized_sender(&state, bearer(&headers)?)?;
    let mut message = decode_message(body, "application/json")?;
    message.request_id = Some(id.clone());
    let rx = state.tasks.start(&id, &hash).map_err(|reason| {
        fail(
            if reason == "duplicate request" {
                StatusCode::CONFLICT
            } else {
                StatusCode::TOO_MANY_REQUESTS
            },
            reason,
        )
    })?;
    let start = Instant::now();
    if let Err(err) = state.delivery.send(&device, &message).await {
        state.tasks.remove(&id);
        eprintln!("command delivery failed: {err}");
        return Err(fail(
            StatusCode::BAD_GATEWAY,
            "push provider did not accept command",
        ));
    }
    Ok(response(&id, rx, 15, start.elapsed()).await)
}

#[derive(Deserialize)]
struct Wait {
    #[serde(default)]
    wait: u64,
}

async fn command_status(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    Query(query): Query<Wait>,
    headers: HeaderMap,
) -> ApiResult<Response> {
    command_id(&id)?;
    let (hash, _) = authorized_sender(&state, bearer(&headers)?)?;
    let rx = state
        .tasks
        .subscribe(&id, &hash)
        .ok_or_else(|| fail(StatusCode::NOT_FOUND, "request not found or expired"))?;
    Ok(response(&id, rx, query.wait.min(15), Duration::ZERO).await)
}

async fn command_result(
    State(state): State<Arc<AppState>>,
    Path(id): Path<String>,
    headers: HeaderMap,
    body: Bytes,
) -> ApiResult<StatusCode> {
    command_id(&id)?;
    let hash = key_digest(bearer(&headers)?);
    if state
        .devices
        .lookup_hash(&hash)
        .map_err(|_| database_error())?
        .is_none()
    {
        return Err(fail(StatusCode::UNAUTHORIZED, "unknown device"));
    }
    if body.is_empty() || body.len() > 7800 {
        return Err(fail(StatusCode::PAYLOAD_TOO_LARGE, "result too large"));
    }
    let parsed: Value = serde_json::from_slice(&body)
        .map_err(|_| fail(StatusCode::BAD_REQUEST, "invalid result JSON"))?;
    let result = parsed
        .get("result")
        .and_then(Value::as_str)
        .filter(|x| x.len() <= 6500)
        .ok_or_else(|| fail(StatusCode::BAD_REQUEST, "invalid result"))?;
    if !state.tasks.finish(&id, &hash, result.to_owned()) {
        return Err(fail(StatusCode::NOT_FOUND, "request not found or expired"));
    }
    Ok(StatusCode::NO_CONTENT)
}
