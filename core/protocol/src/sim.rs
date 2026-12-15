use crate::wire::*;
use alloc::{format, string::String, vec::Vec};
use serde::Serialize;

#[derive(Debug, PartialEq, Eq, Serialize)]
#[serde(tag = "action", rename_all = "snake_case")]
pub enum Action {
    Slots { profiles: bool },
    Show { slot: u32 },
    Profiles { slot: u32 },
    Switch { slot: u32, iccid: String },
}

impl Action {
    pub(super) fn encode(&self) -> String {
        match self {
            Self::Slots { profiles: false } => SLOTS.into(),
            Self::Slots { profiles: true } => format!("{SLOTS} {PROFILES}"),
            Self::Show { slot } => format!("{slot} {SHOW}"),
            Self::Profiles { slot } => format!("{slot} {LIST}"),
            Self::Switch { slot, iccid } => format!("{slot} {SWITCH} {iccid}"),
        }
    }
}

pub(super) fn parse(args: &str) -> Result<Action, &'static str> {
    let fields = args.split_whitespace().collect::<Vec<_>>();
    let slot = |s: &str| {
        s.parse::<u32>()
            .ok()
            .filter(|_| s.bytes().all(|b| b.is_ascii_digit()))
            .ok_or("INVALID_ARGUMENTS")
    };
    match fields.as_slice() {
        [SLOTS] => Ok(Action::Slots { profiles: false }),
        [SLOTS, PROFILES] => Ok(Action::Slots { profiles: true }),
        [n, SHOW] => Ok(Action::Show { slot: slot(n)? }),
        [n, LIST] => Ok(Action::Profiles { slot: slot(n)? }),
        [n, SWITCH, iccid]
            if (ICCID_MIN..=ICCID_MAX).contains(&iccid.len())
                && iccid.bytes().all(|b| b.is_ascii_digit()) =>
        {
            Ok(Action::Switch {
                slot: slot(n)?,
                iccid: (*iccid).into(),
            })
        }
        [n, action, ..] if slot(n).is_ok() && !matches!(*action, SHOW | LIST | SWITCH) => {
            Err("UNSUPPORTED")
        }
        _ => Err("INVALID_ARGUMENTS"),
    }
}
