//! 通用 HTTP 消息入口。不解释 command、search 等客户端私有字段。
use crate::{
    device::{DeviceInput, Store},
    push::{Delivery, Message},
};
use axum::{
    Json, Router,
    body::Bytes,
    extract::{DefaultBodyLimit, Path, State},
    http::{HeaderMap, StatusCode, header},
    routing::{get, post},
};
use serde_json::{Value, json};
use std::sync::Arc;

pub struct AppState {
    pub devices: Store,
    pub delivery: Delivery,
    pub registration_secret: Option<String>,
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
        .route("/devices", post(register))
        .route(
            "/devices/{key}",
            get(device_status).put(update).delete(remove),
        )
        .route("/push", post(push_by_header))
        .route("/push/{key}", post(push_by_path))
        .layer(DefaultBodyLimit::max(8192))
        .with_state(state)
}

async fn register(
    State(state): State<Arc<AppState>>,
    headers: HeaderMap,
    Json(input): Json<DeviceInput>,
) -> ApiResult<(StatusCode, Json<Value>)> {
    require_registration_secret(&headers, &state.registration_secret)?;
    validate_input(&state, &input)?;
    let key = state
        .devices
        .register(&input)
        .map_err(|_| database_error())?;
    Ok((
        StatusCode::CREATED,
        Json(json!({"device_key": key, "platform": input.platform})),
    ))
}

async fn device_status(
    State(state): State<Arc<AppState>>,
    Path(key): Path<String>,
) -> ApiResult<Json<Value>> {
    let device = state
        .devices
        .lookup(&key)
        .map_err(|_| database_error())?
        .ok_or_else(|| fail(StatusCode::NOT_FOUND, "device not found"))?;
    // 刻意不返回系统推送令牌或其他敏感的路由信息。
    Ok(Json(json!({"platform": device.platform})))
}

async fn update(
    State(state): State<Arc<AppState>>,
    Path(key): Path<String>,
    Json(input): Json<DeviceInput>,
) -> ApiResult<StatusCode> {
    validate_input(&state, &input)?;
    if state
        .devices
        .update(&key, &input)
        .map_err(|_| database_error())?
    {
        Ok(StatusCode::NO_CONTENT)
    } else {
        Err(fail(StatusCode::NOT_FOUND, "device not found"))
    }
}

async fn remove(
    State(state): State<Arc<AppState>>,
    Path(key): Path<String>,
) -> ApiResult<StatusCode> {
    if state.devices.remove(&key).map_err(|_| database_error())? {
        Ok(StatusCode::NO_CONTENT)
    } else {
        Err(fail(StatusCode::NOT_FOUND, "device not found"))
    }
}

async fn push_by_header(
    State(state): State<Arc<AppState>>,
    headers: HeaderMap,
    body: Bytes,
) -> ApiResult<StatusCode> {
    let key = headers
        .get(header::AUTHORIZATION)
        .and_then(|v| v.to_str().ok())
        .and_then(|v| v.strip_prefix("Bearer "))
        .filter(|key| !key.is_empty())
        .ok_or_else(|| fail(StatusCode::UNAUTHORIZED, "missing device key"))?;
    deliver(state, key, &headers, body).await
}

async fn push_by_path(
    State(state): State<Arc<AppState>>,
    Path(key): Path<String>,
    headers: HeaderMap,
    body: Bytes,
) -> ApiResult<StatusCode> {
    deliver(state, &key, &headers, body).await
}

async fn deliver(
    state: Arc<AppState>,
    key: &str,
    headers: &HeaderMap,
    body: Bytes,
) -> ApiResult<StatusCode> {
    if body.is_empty() || body.len() > 2800 {
        return Err(fail(
            StatusCode::PAYLOAD_TOO_LARGE,
            "message size must be 1..2800 bytes",
        ));
    }
    let content_type = headers
        .get(header::CONTENT_TYPE)
        .and_then(|v| v.to_str().ok())
        .unwrap_or("text/plain")
        .split(';')
        .next()
        .unwrap_or("")
        .trim();
    let raw = String::from_utf8(body.to_vec())
        .map_err(|_| fail(StatusCode::BAD_REQUEST, "message must be UTF-8"))?;
    let message = Message::from_raw(raw, content_type)
        .map_err(|_| fail(StatusCode::BAD_REQUEST, "unsupported or invalid message"))?;
    let device = state
        .devices
        .lookup(key)
        .map_err(|_| database_error())?
        .ok_or_else(|| fail(StatusCode::NOT_FOUND, "device not found"))?;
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
