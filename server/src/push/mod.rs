//! 原生系统推送通道及通用消息封装。
pub mod apns;
pub mod fcm;

use crate::{
    channels::bark::Bark,
    config::Config,
    device::{DeviceInput, Platform},
};
use serde_json::Value;
use std::time::Duration;

pub struct Message {
    pub request_id: Option<String>,
    pub raw: String,
    pub content_type: String,
    pub title: String,
    pub body: String,
}

impl Message {
    // 只解析通用的展示字段，不解释任何命令、Hook 或其他业务字段。
    pub fn from_raw(raw: String, content_type: &str) -> Result<Self, &'static str> {
        if raw.trim().is_empty() {
            return Err("empty message");
        }
        let (title, body) = match content_type {
            "text/plain" => ("phone-gateway".to_string(), raw.clone()),
            "application/json" => {
                let json: Value = serde_json::from_str(&raw).map_err(|_| "invalid JSON payload")?;
                let title = json
                    .get("title")
                    .and_then(Value::as_str)
                    .filter(|s| !s.is_empty())
                    .unwrap_or("phone-gateway");
                let body = json
                    .get("body")
                    .and_then(Value::as_str)
                    .filter(|s| !s.is_empty())
                    .unwrap_or("New message");
                (title.to_string(), body.to_string())
            }
            _ => return Err("unsupported content type"),
        };
        Ok(Self {
            request_id: None,
            raw,
            content_type: content_type.into(),
            title: title.chars().take(80).collect(),
            body, // Channel adapters decide their own display limits.
        })
    }
}

pub struct Delivery {
    pub apns: Option<apns::Apns>,
    pub fcm: Option<fcm::Fcm>,
    bark: Bark,
}

impl Delivery {
    pub fn new(config: &Config) -> Result<Self, Box<dyn std::error::Error>> {
        let http = reqwest::Client::builder()
            .timeout(Duration::from_secs(12))
            .build()?;
        let apns = apns::Apns::from_config(config)?;
        let fcm = fcm::Fcm::from_config(config, http.clone())?;
        let bark = Bark::new(http, &config.bark_base_url)?;
        Ok(Self { apns, fcm, bark })
    }

    pub fn available(&self, platform: Platform) -> bool {
        match platform {
            Platform::Apns => self.apns.is_some(),
            Platform::Fcm => self.fcm.is_some(),
            Platform::Bark => true,
        }
    }

    pub async fn send(&self, device: &DeviceInput, message: &Message) -> Result<(), String> {
        match device.platform {
            Platform::Apns => match &self.apns {
                Some(sender) => sender.send(&device.token, message).await,
                None => Err("APNs is not configured".into()),
            },
            Platform::Fcm => match &self.fcm {
                Some(sender) => sender.send(&device.token, message).await,
                None => Err("FCM is not configured".into()),
            },
            Platform::Bark => self.bark.send(&device.token, message).await,
        }
    }
}
