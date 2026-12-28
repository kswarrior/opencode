//! KS Files core library: original pure-Rust engines and application model.
//! The Slint user interface lives in the binary crate and calls into this library.

pub mod core;
pub mod engines;

pub const APP_NAME: &str = "KS Files";
pub const APP_VERSION: &str = env!("CARGO_PKG_VERSION");

pub fn version() -> &'static str {
    APP_VERSION
}
