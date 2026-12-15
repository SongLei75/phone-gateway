use crate::wire::*;
use alloc::{format, string::String};
use serde::Serialize;

const INVALID: &str = "INVALID_ARGUMENTS";

#[derive(Debug, PartialEq, Eq, Serialize)]
pub struct Target {
    pub slot: u16,
    // Optional guard against a subscription changing after a menu was displayed.
    pub subscription_id: Option<i32>,
}

#[derive(Debug, PartialEq, Eq, Serialize)]
#[serde(tag = "action", rename_all = "snake_case")]
pub enum Action {
    Slots,
    List {
        count: usize,
        cursor: Option<String>,
    },
    Send {
        target: Target,
        number: String,
        body: String,
    },
}

impl Action {
    pub(super) fn encode(&self) -> Result<String, &'static str> {
        Ok(match self {
            Self::Slots => SLOTS.into(),
            Self::List { count, cursor } => match cursor {
                None => format!("{LIST} {count}"),
                Some(value) => format!("{LIST} {count} {value}"),
            },
            Self::Send {
                target,
                number,
                body,
            } => {
                let slot = target.slot;
                let guard = target
                    .subscription_id
                    .map(|id| format!(":{id}"))
                    .unwrap_or_default();
                let text = serde_json::to_string(body).map_err(|_| INVALID)?;
                format!("{slot}{guard} {SEND} {number} {text}")
            }
        })
    }
}

fn target(value: &str) -> Result<Target, &'static str> {
    if !value.bytes().all(|b| b.is_ascii_digit() || b == b':') {
        return Err(INVALID);
    }
    let (slot, subscription_id) = match value.split_once(':') {
        Some((slot, id)) => (
            slot,
            Some(id.parse::<i32>().ok().filter(|n| *n >= 0).ok_or(INVALID)?),
        ),
        None => (value, None),
    };
    Ok(Target {
        slot: slot.parse().map_err(|_| INVALID)?,
        subscription_id,
    })
}

pub(super) fn parse(args: &str) -> Result<Action, &'static str> {
    if args == SLOTS {
        return Ok(Action::Slots);
    }
    let mut fields = args.splitn(4, ' ');
    let first = fields.next().ok_or(INVALID)?;
    if first == LIST {
        let count = match fields.next() {
            None => SMS_LIST_MAX,
            Some(value) if value.bytes().all(|b| b.is_ascii_digit()) => value
                .parse()
                .ok()
                .filter(|n| (1..=SMS_LIST_MAX).contains(n))
                .ok_or(INVALID)?,
            _ => return Err(INVALID),
        };
        let cursor = fields.next();
        if fields.next().is_some()
            || cursor.is_some_and(|s| {
                s.is_empty()
                    || s.len() > CURSOR_BYTES
                    || !s
                        .bytes()
                        .all(|b| b.is_ascii_alphanumeric() || b"._-".contains(&b))
            })
        {
            return Err(INVALID);
        }
        return Ok(Action::List {
            count,
            cursor: cursor.map(String::from),
        });
    }
    let target = target(first)?;
    if fields.next().ok_or(INVALID)? != SEND {
        return Err("UNSUPPORTED");
    }
    let number = fields.next().ok_or(INVALID)?;
    let digits = number.strip_prefix('+').unwrap_or(number);
    if !(NUMBER_MIN..=NUMBER_MAX).contains(&digits.len())
        || !digits.bytes().all(|b| b.is_ascii_digit())
    {
        return Err(INVALID);
    }
    // The last field is one JSON string, including any spaces and escaped newlines.
    let body: String = serde_json::from_str(fields.next().ok_or(INVALID)?).map_err(|_| INVALID)?;
    if body.trim().is_empty() || body.contains('\0') {
        return Err(INVALID);
    }
    Ok(Action::Send {
        target,
        number: number.into(),
        body,
    })
}
