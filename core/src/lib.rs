//! Reusable PG command codec and authenticated transport.
pub use phone_gateway_protocol as command;
mod envelope;
pub mod message;
pub mod security;

#[cfg(target_os = "android")]
mod android;
