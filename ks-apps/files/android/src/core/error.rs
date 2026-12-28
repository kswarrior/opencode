use std::fmt;

/// Error type used across every KS Files engine. Errors carry a human-readable
/// explanation and never panic on malformed input.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct KsError {
    pub message: String,
}

impl KsError {
    pub fn new(message: impl Into<String>) -> Self {
        Self { message: message.into() }
    }
}

impl fmt::Display for KsError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(&self.message)
    }
}

impl std::error::Error for KsError {}

impl From<String> for KsError {
    fn from(value: String) -> Self {
        Self::new(value)
    }
}

impl From<&str> for KsError {
    fn from(value: &str) -> Self {
        Self::new(value)
    }
}

impl From<std::io::Error> for KsError {
    fn from(value: std::io::Error) -> Self {
        Self::new(value.to_string())
    }
}

impl From<std::string::FromUtf8Error> for KsError {
    fn from(value: std::string::FromUtf8Error) -> Self {
        Self::new(value.to_string())
    }
}

impl From<std::str::Utf8Error> for KsError {
    fn from(value: std::str::Utf8Error) -> Self {
        Self::new(value.to_string())
    }
}

pub type Result<T> = std::result::Result<T, KsError>;

#[macro_export]
macro_rules! ks_bail {
    ($($arg:tt)*) => {
        return Err($crate::core::error::KsError::new(format!($($arg)*)))
    };
}

#[macro_export]
macro_rules! ks_err {
    ($($arg:tt)*) => {
        $crate::core::error::KsError::new(format!($($arg)*))
    };
}
