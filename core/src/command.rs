//! 所有功能的通用斜杠命令语法，不依赖 SIM 等具体模块。
use serde::Serialize;

#[derive(Debug, Serialize)]
pub struct Command {
    pub name: String,
    pub args: Vec<String>,
}

pub fn parse(input: &str) -> Result<Command, &'static str> {
    if input.len() > 1024 || !input.starts_with('/') || input.contains(['\n', '\r', '\0']) {
        return Err("invalid command");
    }
    let mut parts = input.split_whitespace();
    let name = parts.next().ok_or("empty command")?;
    let name = name.strip_prefix('/').ok_or("missing command prefix")?;
    if name.is_empty() || !name.bytes().all(|b| b.is_ascii_lowercase() || b == b'-') {
        return Err("invalid command name");
    }
    let args: Vec<String> = parts.map(str::to_owned).collect();
    if args.len() > 12 || args.iter().any(|s| s.len() > 160) {
        return Err("too many or too long arguments");
    }
    Ok(Command {
        name: name.into(),
        args,
    })
}
