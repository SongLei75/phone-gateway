//! 跨平台客户端核心：仅存放与操作系统无关的通用逻辑。
//! 具体协议与执行逻辑确认后再实现，不预先添加抽象层。
pub mod message;
pub mod command;
pub mod security;
