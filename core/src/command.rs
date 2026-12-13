//! Client command grammar. Slot availability and card access belong to the platform.
use serde::Serialize;

#[derive(Debug, Serialize)]
#[serde(tag = "action", rename_all = "snake_case")]
pub enum Command {
    Capabilities,
    Slots,
    Show { slot: u32 },
    Profiles { slot: u32 },
    Switch { slot: u32, iccid: String },
}

pub fn parse(input: &str) -> Result<Command, &'static str> {
    if input.len() > 1024 || !input.starts_with('/') || input.contains(['\n', '\r', '\0']) {
        return Err("INVALID_ARGUMENTS");
    }
    let fields = input.split_whitespace().collect::<Vec<_>>();
    let slot = |s: &str| s.parse::<u32>().map_err(|_| "INVALID_ARGUMENTS");
    match fields.as_slice() {
        ["/capabilities"] => Ok(Command::Capabilities),
        ["/sim", "slots"] => Ok(Command::Slots),
        ["/sim", n, "show"] => Ok(Command::Show { slot: slot(n)? }),
        ["/sim", n, "list"] => Ok(Command::Profiles { slot: slot(n)? }),
        ["/sim", n, "switch", iccid]
            if (18..=22).contains(&iccid.len()) && iccid.bytes().all(|b| b.is_ascii_digit()) =>
        {
            Ok(Command::Switch {
                slot: slot(n)?,
                iccid: (*iccid).into(),
            })
        }
        ["/sim" | "/capabilities", ..] => Err("INVALID_ARGUMENTS"),
        _ => Err("UNSUPPORTED"),
    }
}
