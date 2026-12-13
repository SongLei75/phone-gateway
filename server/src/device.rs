//! 只持久化设备的密钥摘要和推送路由，不保存任何消息。
use std::{path::Path, sync::Mutex};

use getrandom::fill;
use rusqlite::{Connection, OptionalExtension, params};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};

#[derive(Clone, Copy, Debug, Deserialize, Serialize)]
#[serde(rename_all = "lowercase")]
pub enum Platform {
    Apns,
    Fcm,
    Bark,
}

impl Platform {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Apns => "apns",
            Self::Fcm => "fcm",
            Self::Bark => "bark",
        }
    }

    fn parse(value: &str) -> Option<Self> {
        match value {
            "apns" => Some(Self::Apns),
            "fcm" => Some(Self::Fcm),
            "bark" => Some(Self::Bark),
            _ => None,
        }
    }
}

#[derive(Debug, Clone, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct DeviceInput {
    pub platform: Platform,
    pub token: String,
}

impl DeviceInput {
    pub fn validate(&self) -> bool {
        let token = self.token.as_str();
        match self.platform {
            Platform::Apns => token.len() == 64 && token.bytes().all(|b| b.is_ascii_hexdigit()),
            Platform::Fcm => {
                (20..=4096).contains(&token.len()) && token.bytes().all(|b| b.is_ascii_graphic())
            }
            Platform::Bark => {
                (8..=256).contains(&token.len())
                    && token
                        .bytes()
                        .all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_')
            }
        }
    }
}

#[derive(Serialize)]
pub struct Credentials {
    device_key: String,
    sender_key: String,
    platform: Platform,
}

fn token(prefix: &str) -> String {
    let mut bytes = [0u8; 32];
    fill(&mut bytes).expect("OS secure randomness unavailable");
    format!("{prefix}{}", hex::encode(bytes))
}

pub struct Store {
    conn: Mutex<Connection>,
}

pub fn key_digest(key: &str) -> String {
    hex::encode(Sha256::digest(key.as_bytes()))
}

impl Store {
    pub fn open(path: &Path) -> Result<Self, Box<dyn std::error::Error>> {
        if let Some(dir) = path.parent()
            && !dir.exists()
        {
            std::fs::create_dir_all(dir)?;
            #[cfg(unix)]
            {
                use std::os::unix::fs::PermissionsExt;
                // 只限制新创建的网关目录，不修改已有目录的权限。
                std::fs::set_permissions(dir, std::fs::Permissions::from_mode(0o700))?;
            }
        }
        #[cfg(unix)]
        {
            use std::os::unix::fs::OpenOptionsExt;
            // SQLite 首次创建文件前先限定权限，避免默认 umask 带来的短暂暴露。
            let _ = std::fs::OpenOptions::new()
                .write(true)
                .create(true)
                .truncate(false)
                .mode(0o600)
                .open(path)?;
        }
        let conn = Connection::open(path)?;
        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            std::fs::set_permissions(path, std::fs::Permissions::from_mode(0o600))?;
        }
        conn.execute_batch(
            "PRAGMA busy_timeout=2000;
             PRAGMA foreign_keys=ON;
             CREATE TABLE IF NOT EXISTS devices (
                 key_hash TEXT PRIMARY KEY,
                 platform TEXT NOT NULL,
                 destination TEXT NOT NULL
             );
             CREATE TABLE IF NOT EXISTS senders (
                 sender_hash TEXT PRIMARY KEY,
                 device_hash TEXT UNIQUE NOT NULL REFERENCES devices(key_hash) ON DELETE CASCADE
             );",
        )?;
        Ok(Self {
            conn: Mutex::new(conn),
        })
    }

    // Rotation requires both the current device credential and its exact push destination.
    pub fn issue(
        &self,
        device: &DeviceInput,
        replace: Option<&str>,
    ) -> rusqlite::Result<Option<Credentials>> {
        let keys = Credentials {
            device_key: token("pg_"),
            sender_key: token("pgs_"),
            platform: device.platform,
        };
        let mut guard = self.conn.lock().expect("database mutex poisoned");
        let tx = guard.transaction()?;
        if let Some(old) = replace {
            let deleted = tx.execute(
                "DELETE FROM devices WHERE key_hash=?1 AND platform=?2 AND destination=?3",
                params![key_digest(old), device.platform.as_str(), device.token],
            )?;
            if deleted == 0 {
                return Ok(None);
            }
        }
        let hash = key_digest(&keys.device_key);
        tx.execute(
            "INSERT INTO devices (key_hash, platform, destination) VALUES (?1, ?2, ?3)",
            params![hash, device.platform.as_str(), device.token],
        )?;
        tx.execute(
            "INSERT INTO senders (sender_hash, device_hash) VALUES (?1, ?2)",
            params![key_digest(&keys.sender_key), hash],
        )?;
        tx.commit()?;
        Ok(Some(keys))
    }

    pub fn sender(&self, key: &str) -> rusqlite::Result<Option<(String, DeviceInput)>> {
        let guard = self.conn.lock().expect("database mutex poisoned");
        guard.query_row(
            "SELECT platform, destination, key_hash FROM senders JOIN devices ON device_hash=key_hash WHERE sender_hash=?1",
            params![key_digest(key)], |row| Ok((row.get(2)?, Self::route(row)?)),
        ).optional()
    }

    fn route(row: &rusqlite::Row<'_>) -> rusqlite::Result<DeviceInput> {
        let platform: String = row.get(0)?;
        Ok(DeviceInput {
            platform: Platform::parse(&platform).ok_or(rusqlite::Error::InvalidQuery)?,
            token: row.get(1)?,
        })
    }

    pub fn lookup(&self, key: &str) -> Result<Option<DeviceInput>, rusqlite::Error> {
        self.lookup_hash(&key_digest(key))
    }

    pub fn lookup_hash(&self, hash: &str) -> Result<Option<DeviceInput>, rusqlite::Error> {
        let guard = self.conn.lock().expect("database mutex poisoned");
        guard
            .query_row(
                "SELECT platform, destination FROM devices WHERE key_hash=?1",
                params![hash],
                Self::route,
            )
            .optional()
    }

    pub fn update(&self, key: &str, device: &DeviceInput) -> Result<bool, rusqlite::Error> {
        let guard = self.conn.lock().expect("database mutex poisoned");
        Ok(guard.execute(
            "UPDATE devices SET platform=?1, destination=?2 WHERE key_hash=?3",
            params![device.platform.as_str(), device.token, key_digest(key)],
        )? > 0)
    }

    pub fn remove(&self, key: &str) -> Result<bool, rusqlite::Error> {
        let guard = self.conn.lock().expect("database mutex poisoned");
        Ok(guard.execute(
            "DELETE FROM devices WHERE key_hash=?1",
            params![key_digest(key)],
        )? > 0)
    }
}
