//! PG command grammar shared by producers and consumers. No transport or operating system.
#![no_std]

extern crate alloc;

use alloc::{format, string::String};
use serde::Serialize;

pub mod sim;
pub mod sms;
pub mod wire {
    include!(concat!(env!("OUT_DIR"), "/wire.rs"));
}
use wire::*;

#[derive(Debug, PartialEq, Eq, Serialize)]
#[serde(tag = "module", rename_all = "snake_case")]
pub enum Command {
    Capabilities,
    Sim(sim::Action),
    Sms(sms::Action),
}

impl Command {
    /// Produce canonical command text. Enforce the same argument rules in both directions.
    pub fn encode(&self) -> Result<String, &'static str> {
        let text = match self {
            Self::Capabilities => CAPABILITIES.into(),
            Self::Sim(action) => format!("{SIM} {}", action.encode()),
            Self::Sms(action) => format!("{SMS} {}", action.encode()?),
        };
        if parse(&text)? != *self {
            return Err("INVALID_ARGUMENTS");
        }
        Ok(text)
    }

    pub fn requires_encryption(&self) -> bool {
        matches!(self, Self::Sms(_))
    }
}

pub fn parse(input: &str) -> Result<Command, &'static str> {
    if input.len() > COMMAND_BYTES || !input.starts_with('/') || input.contains(['\n', '\r', '\0'])
    {
        return Err("INVALID_ARGUMENTS");
    }
    let mut fields = input.splitn(2, char::is_whitespace);
    let module = fields.next().unwrap_or_default();
    let args = fields.next().unwrap_or_default().trim();
    match module {
        CAPABILITIES if args.is_empty() => Ok(Command::Capabilities),
        CAPABILITIES => Err("INVALID_ARGUMENTS"),
        SIM => sim::parse(args).map(Command::Sim),
        SMS => sms::parse(args).map(Command::Sms),
        _ => Err("UNSUPPORTED"),
    }
}
