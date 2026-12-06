//! Gateway 原始消息解码，不解释 server 的投递结果。
use crate::{command, security};
use serde_json::{Value, json};

pub fn parse_incoming(
    content_type: &str,
    raw: &str,
    secret: &str,
    now: i64,
) -> Result<Value, String> {
    if raw.is_empty() || raw.len() > 2800 {
        return Err("message size outside gateway limits".into());
    }
    if content_type == "text/plain" {
        return Ok(json!({"kind":"notification","title":"Phone Gateway","body":raw}));
    }
    if content_type != "application/json" {
        return Err("unsupported content type".into());
    }
    let value: Value = serde_json::from_str(raw).map_err(|_| "invalid message JSON")?;
    if value.get("type").and_then(Value::as_str) == Some("command") {
        let required = |name: &str| -> Result<&str, String> {
            value
                .get(name)
                .and_then(Value::as_str)
                .ok_or_else(|| format!("missing {name}"))
        };
        let id = required("id")?;
        let command = required("command")?;
        let signature = required("signature")?;
        let timestamp = value
            .get("timestamp")
            .and_then(Value::as_i64)
            .ok_or("missing timestamp")?;
        security::verify(secret, id, timestamp, command, signature, now)?;
        let parsed = command::parse(command).map_err(str::to_owned)?;
        return Ok(json!({
            "kind":"command", "id":id,"name":parsed.name,
            "args":parsed.args,"timestamp":timestamp
        }));
    }
    let title = value
        .get("title")
        .and_then(Value::as_str)
        .unwrap_or("Phone Gateway");
    let body = value
        .get("body")
        .and_then(Value::as_str)
        .unwrap_or("New message");
    Ok(json!({
        "kind":"notification",
        "title":title.chars().take(80).collect::<String>(),
        "body":body.chars().take(512).collect::<String>()
    }))
}
