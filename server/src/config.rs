//! 网关自身的配置，密钥只从环境变量或私有文件读取。
use std::{env, path::PathBuf};

pub struct Config {
    pub bind_addr: String,
    pub db_path: PathBuf,
    pub registration_secret: Option<String>,
    pub bark_base_url: String,
    pub apns_team_id: Option<String>,
    pub apns_key_id: Option<String>,
    pub apns_topic: Option<String>,
    pub apns_private_key: Option<PathBuf>,
    pub apns_sandbox: bool,
    pub fcm_service_account: Option<PathBuf>,
    pub ttl_seconds: u32,
}

fn optional(name: &str) -> Option<String> {
    env::var(name).ok().filter(|v| !v.is_empty())
}

impl Config {
    pub fn from_env() -> Result<Self, Box<dyn std::error::Error>> {
        let home = env::var("HOME")?;
        let ttl_seconds = env::var("PHONE_GATEWAY_TTL_SECONDS")
            .unwrap_or_else(|_| "60".into())
            .parse::<u32>()?;
        if ttl_seconds > 86400 {
            return Err("TTL must be <= 86400 seconds".into());
        }
        let registration_secret = optional("PHONE_GATEWAY_REGISTRATION_SECRET");
        if registration_secret.as_ref().is_some_and(|s| s.len() < 24) {
            return Err("PHONE_GATEWAY_REGISTRATION_SECRET must be >= 24 characters".into());
        }
        Ok(Self {
            bind_addr: env::var("PHONE_GATEWAY_ADDR").unwrap_or_else(|_| "127.0.0.1:18180".into()),
            db_path: env::var("PHONE_GATEWAY_DB")
                .map(PathBuf::from)
                .unwrap_or_else(|_| {
                    PathBuf::from(home).join(".local/share/phone-gateway/devices.db")
                }),
            registration_secret,
            bark_base_url: env::var("BARK_BASE_URL")
                .unwrap_or_else(|_| "https://api.day.app".into()),
            apns_team_id: optional("APNS_TEAM_ID"),
            apns_key_id: optional("APNS_KEY_ID"),
            apns_topic: optional("APNS_TOPIC"),
            apns_private_key: optional("APNS_PRIVATE_KEY").map(PathBuf::from),
            apns_sandbox: env::var("APNS_SANDBOX").is_ok_and(|v| v == "true" || v == "1"),
            fcm_service_account: optional("FCM_SERVICE_ACCOUNT").map(PathBuf::from),
            ttl_seconds,
        })
    }
}
