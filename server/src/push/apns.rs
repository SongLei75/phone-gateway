//! Apple APNs 直接投递：基于 ES256 的 Provider Token 和 HTTP/2。
use crate::{config::Config, push::Message};
use jsonwebtoken::{Algorithm, EncodingKey, Header, encode};
use serde::Serialize;
use std::{
    fs,
    time::{Duration, SystemTime, UNIX_EPOCH},
};

#[derive(Serialize)]
struct Claims<'a> {
    iss: &'a str,
    iat: u64,
}

pub struct Apns {
    http: reqwest::Client,
    team_id: String,
    key_id: String,
    topic: String,
    private_key: EncodingKey,
    host: String,
    ttl_seconds: u32,
}

impl Apns {
    pub fn from_config(config: &Config) -> Result<Option<Self>, Box<dyn std::error::Error>> {
        let Some(path) = &config.apns_private_key else {
            return Ok(None);
        };
        let (Some(team_id), Some(key_id), Some(topic)) = (
            &config.apns_team_id,
            &config.apns_key_id,
            &config.apns_topic,
        ) else {
            return Err("APNs credentials are incomplete".into());
        };
        let pem = fs::read(path)?;
        let private_key = EncodingKey::from_ec_pem(&pem)?;
        let http = reqwest::Client::builder()
            .timeout(Duration::from_secs(12))
            .http2_prior_knowledge()
            .build()?;
        let host = if config.apns_sandbox {
            "https://api.sandbox.push.apple.com"
        } else {
            "https://api.push.apple.com"
        };
        Ok(Some(Self {
            http,
            team_id: team_id.clone(),
            key_id: key_id.clone(),
            topic: topic.clone(),
            private_key,
            host: host.into(),
            ttl_seconds: config.ttl_seconds,
        }))
    }

    pub async fn send(&self, token: &str, message: &Message) -> Result<(), String> {
        let now = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map_err(|_| "invalid system clock")?
            .as_secs();
        let mut header = Header::new(Algorithm::ES256);
        header.kid = Some(self.key_id.clone());
        let jwt = encode(
            &header,
            &Claims {
                iss: &self.team_id,
                iat: now,
            },
            &self.private_key,
        )
        .map_err(|_| "APNs signing failed")?;

        // 两个平台的载荷差异只在这一层处理，原始消息始终完整保留。
        let mut payload = serde_json::json!({
            "aps": {
                "alert": { "title": message.title, "body": message.body.chars().take(512).collect::<String>() },
                "content-available": 1
            },
            "gateway_content_type": message.content_type,
            "gateway_content": message.raw
        });
        if let Some(id) = &message.request_id {
            payload["gateway_request_id"] = id.as_str().into();
        }
        let bytes = serde_json::to_vec(&payload).map_err(|_| "JSON encoding failed")?;
        if bytes.len() > 4096 {
            return Err("APNs payload exceeds 4096 bytes".into());
        }
        let expiration = if self.ttl_seconds == 0 {
            0
        } else {
            now + u64::from(self.ttl_seconds)
        };
        let response = self
            .http
            .post(format!("{}/3/device/{}", self.host, token))
            .bearer_auth(jwt)
            .header("apns-topic", &self.topic)
            .header("apns-push-type", "alert")
            .header("apns-priority", "10")
            .header("apns-expiration", expiration.to_string())
            .header(reqwest::header::CONTENT_TYPE, "application/json")
            .body(bytes)
            .send()
            .await
            .map_err(|_| "APNs connection failed")?;
        if response.status().is_success() {
            Ok(())
        } else {
            Err(format!("APNs rejected request ({})", response.status()))
        }
    }
}
