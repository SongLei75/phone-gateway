//! 可选 Bark 渠道；它不是 Apple APNs 的替代。
use crate::push::Message;
use reqwest::{Client, Url};

pub struct Bark {
    http: Client,
    endpoint: Url,
}

impl Bark {
    pub fn new(http: Client, base_url: &str) -> Result<Self, Box<dyn std::error::Error>> {
        let url = Url::parse(base_url)?;
        if url.scheme() != "https" && url.scheme() != "http" {
            return Err("Bark URL must use HTTP or HTTPS".into());
        }
        let mut root = base_url.trim_end_matches('/').to_owned();
        root.push_str("/push");
        Ok(Self {
            http,
            endpoint: Url::parse(&root)?,
        })
    }

    pub async fn send(&self, destination: &str, message: &Message) -> Result<(), String> {
        let response = self
            .http
            .post(self.endpoint.clone())
            .json(&serde_json::json!({
                "device_key": destination,
                "title": message.title,
                "body": message.body
            }))
            .send()
            .await
            .map_err(|_| "Bark connection failed")?;
        if !response.status().is_success() {
            return Err(format!("Bark rejected request ({})", response.status()));
        }
        let result: serde_json::Value = response
            .json()
            .await
            .map_err(|_| "Bark response is invalid")?;
        if result.get("code").and_then(|c| c.as_i64()) == Some(200) {
            Ok(())
        } else {
            Err("Bark did not confirm delivery".into())
        }
    }
}
