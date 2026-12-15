//! Authenticated confidential payloads inside the existing signed command transport.
use base64::{Engine, engine::general_purpose::URL_SAFE_NO_PAD};
use ring::{
    aead, hmac,
    rand::{SecureRandom, SystemRandom},
};

pub const PREFIX: &str = "pg1.";
pub const REQUEST: &[u8] = b"pg/v1/request";
pub const RESULT: &[u8] = b"pg/v1/result";
const INVALID: &str = "INVALID_ENVELOPE";

fn key(secret: &str, direction: &[u8]) -> Result<aead::LessSafeKey, &'static str> {
    if secret.len() != 64 {
        return Err(INVALID);
    }
    let bytes = hex::decode(secret).map_err(|_| INVALID)?;
    let master = hmac::Key::new(hmac::HMAC_SHA256, &bytes);
    let derived = hmac::sign(&master, direction);
    let key =
        aead::UnboundKey::new(&aead::CHACHA20_POLY1305, derived.as_ref()).map_err(|_| INVALID)?;
    Ok(aead::LessSafeKey::new(key))
}

pub fn open(
    direction: &[u8],
    secret: &str,
    id: &str,
    encoded: &str,
) -> Result<String, &'static str> {
    let mut bytes = URL_SAFE_NO_PAD.decode(encoded).map_err(|_| INVALID)?;
    let (nonce, body) = bytes.split_at_mut_checked(aead::NONCE_LEN).ok_or(INVALID)?;
    let nonce = aead::Nonce::try_assume_unique_for_key(nonce).map_err(|_| INVALID)?;
    let text = key(secret, direction)?
        .open_in_place(nonce, aead::Aad::from(id.as_bytes()), body)
        .map_err(|_| INVALID)?;
    String::from_utf8(text.to_vec()).map_err(|_| INVALID)
}

pub fn seal(
    direction: &[u8],
    secret: &str,
    id: &str,
    result: String,
) -> Result<String, &'static str> {
    let mut nonce = [0u8; aead::NONCE_LEN];
    SystemRandom::new().fill(&mut nonce).map_err(|_| INVALID)?;
    let mut body = result.into_bytes();
    key(secret, direction)?
        .seal_in_place_append_tag(
            aead::Nonce::assume_unique_for_key(nonce),
            aead::Aad::from(id.as_bytes()),
            &mut body,
        )
        .map_err(|_| INVALID)?;
    Ok(format!(
        "{PREFIX}{}",
        URL_SAFE_NO_PAD.encode([nonce.as_slice(), &body].concat())
    ))
}
