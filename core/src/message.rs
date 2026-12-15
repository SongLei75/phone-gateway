//! Gateway 原始消息解码，不解释 server 的投递结果。
use crate::{command, envelope, security};
use serde_json::{Value, json};

/// Build a signed request for any PG sender. Never downgrade a confidential command.
pub fn signed_command(
    secret: &str,
    id: &str,
    timestamp: i64,
    command: &command::Command,
    sealed: bool,
) -> Result<Value, String> {
    let mut body = command.encode()?;
    if sealed || command.requires_encryption() {
        body = envelope::seal(envelope::REQUEST, secret, id, body)?;
    }
    let signature = security::sign(secret, id, timestamp, &body)?;
    Ok(json!({"type":"command","id":id,"timestamp":timestamp,"command":body,"signature":signature}))
}

pub fn seal_result(secret: &str, id: &str, result: String) -> Result<String, &'static str> {
    envelope::seal(envelope::RESULT, secret, id, result)
}

pub fn open_result(secret: &str, id: &str, result: &str) -> Result<String, &'static str> {
    let encoded = result
        .strip_prefix(envelope::PREFIX)
        .ok_or("INVALID_ENVELOPE")?;
    envelope::open(envelope::RESULT, secret, id, encoded)
}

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
        let encoded = command.strip_prefix(envelope::PREFIX);
        let plain = encoded
            .map(|data| envelope::open(envelope::REQUEST, secret, id, data))
            .transpose()?;
        let sealed = plain.is_some();
        let rejected = |code: &str, message: &str| json!({"kind":"rejected","id":id,"code":code,"message":message,"sealed":sealed});
        return Ok(match command::parse(plain.as_deref().unwrap_or(command)) {
            Ok(cmd) if cmd.requires_encryption() && plain.is_none() => {
                rejected("ENCRYPTION_REQUIRED", "此命令需要加密传输")
            }
            Ok(cmd) => json!({"kind":"command", "id":id, "command":cmd,"sealed":sealed}),
            Err("UNSUPPORTED") => rejected("UNSUPPORTED", "设备不支持此命令"),
            Err(error) => rejected(error, "命令参数无效"),
        });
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
