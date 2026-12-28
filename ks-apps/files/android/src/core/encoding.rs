use base64::Engine as _;

use crate::core::error::{KsError, Result};

pub fn base64_encode(data: &[u8]) -> String {
    base64::engine::general_purpose::STANDARD.encode(data)
}

pub fn base64_decode(text: &str) -> Result<Vec<u8>> {
    let cleaned: String = text.chars().filter(|c| !c.is_whitespace()).collect();
    base64::engine::general_purpose::STANDARD
        .decode(cleaned.as_bytes())
        .map_err(|e| KsError::new(format!("invalid Base64: {e}")))
}

pub fn hex_encode(data: &[u8]) -> String {
    hex::encode(data)
}

pub fn hex_decode(text: &str) -> Result<Vec<u8>> {
    let cleaned: String = text.chars().filter(|c| !c.is_whitespace() && *c != ':' && *c != '-').collect();
    let cleaned = cleaned.strip_prefix("0x").or_else(|| cleaned.strip_prefix("0X")).unwrap_or(&cleaned);
    if cleaned.len() % 2 != 0 {
        return Err(KsError::new("hex input has an odd number of digits"));
    }
    hex::decode(cleaned).map_err(|e| KsError::new(format!("invalid hex input: {e}")))
}

pub fn url_encode(text: &str) -> String {
    let mut out = String::new();
    for b in text.bytes() {
        if b.is_ascii_alphanumeric() || matches!(b, b'-' | b'_' | b'.' | b'~') {
            out.push(b as char);
        } else {
            out.push_str(&format!("%{b:02X}"));
        }
    }
    out
}

pub fn url_decode(text: &str) -> Result<String> {
    let bytes = text.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        match bytes[i] {
            b'%' => {
                let hi = *bytes.get(i + 1).ok_or_else(|| KsError::new("truncated percent escape"))?;
                let lo = *bytes.get(i + 2).ok_or_else(|| KsError::new("truncated percent escape"))?;
                let h = (hi as char).to_digit(16).ok_or_else(|| KsError::new("invalid percent escape"))?;
                let l = (lo as char).to_digit(16).ok_or_else(|| KsError::new("invalid percent escape"))?;
                out.push((h * 16 + l) as u8);
                i += 3;
            }
            b'+' => {
                out.push(b' ');
                i += 1;
            }
            b => {
                out.push(b);
                i += 1;
            }
        }
    }
    String::from_utf8(out).map_err(|e| KsError::new(format!("decoded bytes are not UTF-8: {e}")))
}

/// Heuristic: treat a byte slice as text when it contains no NUL bytes and is
/// mostly printable UTF-8.
pub fn looks_like_text(data: &[u8]) -> bool {
    if data.is_empty() {
        return true;
    }
    let sample = &data[..data.len().min(8192)];
    if sample.contains(&0) {
        return false;
    }
    match std::str::from_utf8(sample) {
        Ok(s) => {
            let printable = s.chars().filter(|c| !c.is_control() || matches!(c, '\n' | '\r' | '\t')).count();
            printable * 100 / s.chars().count().max(1) >= 90
        }
        Err(_) => false,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn encoding_roundtrips() {
        let data = b"KS Files \x00\xff";
        assert_eq!(base64_decode(&base64_encode(data)).unwrap(), data);
        assert_eq!(hex_decode(&hex_encode(data)).unwrap(), data);
        assert_eq!(url_decode(&url_encode("a b/c?d=e&f")).unwrap(), "a b/c?d=e&f");
        assert!(base64_decode("***").is_err());
        assert!(hex_decode("abc").is_err());
    }
}
