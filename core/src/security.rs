//! 命令签名验证：设备推送密钥不授予远程执行权限。
use hmac::{Hmac, Mac};
use sha2::Sha256;

type HmacSha256 = Hmac<Sha256>;

pub fn verify(
    secret_hex: &str,
    id: &str,
    timestamp: i64,
    command: &str,
    signature_hex: &str,
    now: i64,
) -> Result<(), String> {
    if secret_hex.len() != 64
        || id.len() < 8
        || id.len() > 64
        || !id
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b"_-.".contains(&b))
        || (now as i128 - timestamp as i128).abs() > 180
    {
        return Err("invalid command credentials, id or timestamp".into());
    }
    let secret = hex::decode(secret_hex).map_err(|_| "invalid command key")?;
    let signature = hex::decode(signature_hex).map_err(|_| "invalid command signature")?;
    let mut mac = HmacSha256::new_from_slice(&secret).map_err(|_| "invalid HMAC key")?;
    mac.update(format!("{id}\n{timestamp}\n{command}").as_bytes());
    mac.verify_slice(&signature)
        .map_err(|_| "command signature mismatch".into())
}
