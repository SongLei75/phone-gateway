//! Google FCM HTTP v1：服务账号 OAuth2 换取令牌，再通过云推送 HTTP 接口发送。
use crate::{config::Config, push::Message};
use jsonwebtoken::{Algorithm, EncodingKey, Header, encode};
use serde::{Deserialize, Serialize};
use std::{
    fs,
    sync::Arc,
    time::{Duration, Instant, SystemTime, UNIX_EPOCH},
};
use tokio::sync::Mutex;

#[derive(Deserialize)]
struct Account {
    project_id: String,
    client_email: String,
    private_key: String,
}

#[derive(Serialize)]
struct Claims<'a> {
    iss: &'a str,
    scope: &'static str,
    aud: &'static str,
    iat: u64,
    exp: u64,
}

#[derive(Deserialize)]
struct TokenResponse {
    access_token: String,
    expires_in: u64,
}

pub struct Fcm {
    http: reqwest::Client,
    project_id: String,
    email: String,
    private_key: EncodingKey,
    ttl_seconds: u32,
    cached_token: Arc<Mutex<Option<(Instant, String)>>>,
}

impl Fcm {
    pub fn from_config(
        config: &Config,
        http: reqwest::Client,
    ) -> Result<Option<Self>, Box<dyn std::error::Error>> {
        let Some(path) = &config.fcm_service_account else {
            return Ok(None);
        };
        let account: Account = serde_json::from_slice(&fs::read(path)?)?;
        let key = EncodingKey::from_rsa_pem(account.private_key.as_bytes())?;
        Ok(Some(Self {
            http,
            project_id: account.project_id,
            email: account.client_email,
            private_key: key,
            ttl_seconds: config.ttl_seconds,
            cached_token: Arc::new(Mutex::new(None)),
        }))
    }

    async fn access_token(&self) -> Result<String, String> {
        let mut cache = self.cached_token.lock().await;
        if let Some((valid_until, token)) = cache.as_ref()
            && Instant::now() < *valid_until
        {
            return Ok(token.clone());
        }
        let now = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map_err(|_| "invalid system clock")?
            .as_secs();
        let assertion = encode(
            &Header::new(Algorithm::RS256),
            &Claims {
                iss: &self.email,
                scope: "https://www.googleapis.com/auth/firebase.messaging",
                aud: "https://oauth2.googleapis.com/token",
                iat: now,
                exp: now + 3600,
            },
            &self.private_key,
        )
        .map_err(|_| "FCM credentials signing failed")?;
        let response = self
            .http
            .post("https://oauth2.googleapis.com/token")
            .form(&[
                ("grant_type", "urn:ietf:params:oauth:grant-type:jwt-bearer"),
                ("assertion", assertion.as_str()),
            ])
            .send()
            .await
            .map_err(|_| "FCM OAuth connection failed")?;
        if !response.status().is_success() {
            return Err(format!("FCM OAuth rejected ({})", response.status()));
        }
        let token: TokenResponse = response
            .json()
            .await
            .map_err(|_| "FCM OAuth response is invalid")?;
        if token.expires_in < 120 || token.access_token.is_empty() {
            return Err("FCM OAuth issued invalid expiry or token".into());
        }
        *cache = Some((
            Instant::now() + Duration::from_secs(token.expires_in - 90),
            token.access_token.clone(),
        ));
        Ok(token.access_token)
    }

    pub async fn send(&self, destination: &str, message: &Message) -> Result<(), String> {
        let access_token = self.access_token().await?;
        // 仅发 data 消息，让独立 Android 客户端收到回调后决定如何显示和处理。
        // 不能同时使用 notification：其后台自动显示机制会阻碍客户端立即处理数据。
        let mut request = serde_json::json!({
            "message": {
                "token": destination,
                "data": {
                    "gateway_content_type": message.content_type,
                    "gateway_content": message.raw
                },
                "android": {
                    "priority": "HIGH",
                    "ttl": format!("{}s", self.ttl_seconds)
                }
            }
        });
        if let Some(id) = &message.request_id {
            request["message"]["data"]["gateway_request_id"] = id.as_str().into();
        }
        let response = self
            .http
            .post(format!(
                "https://fcm.googleapis.com/v1/projects/{}/messages:send",
                self.project_id
            ))
            .bearer_auth(access_token)
            .json(&request)
            .send()
            .await
            .map_err(|_| "FCM connection failed")?;
        if response.status().is_success() {
            Ok(())
        } else {
            Err(format!("FCM rejected request ({})", response.status()))
        }
    }
}
