//! Developer utilities: streaming hashing, encoding/decoding, binary
//! inspection, text comparison helpers, UUIDs and timestamp conversions.

use std::fs::File;
use std::io::Read;
use std::path::Path;

use md5::Md5;
use sha1::Sha1;
use sha2::{Digest, Sha256, Sha512};

use crate::core::encoding::{
    base64_decode, base64_encode, hex_decode, hex_encode, looks_like_text, url_decode, url_encode,
};
use crate::core::error::{KsError, Result};
use crate::core::hash::HashAlgorithm;
use crate::core::time::{civil_from_unix, unix_from_civil};

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum TextTransform {
    Base64Encode,
    Base64Decode,
    HexEncode,
    HexDecode,
    UrlEncode,
    UrlDecode,
    Rot13,
    UpperCase,
    LowerCase,
    Reverse,
}

impl TextTransform {
    pub const ALL: &'static [TextTransform] = &[
        Self::Base64Encode,
        Self::Base64Decode,
        Self::HexEncode,
        Self::HexDecode,
        Self::UrlEncode,
        Self::UrlDecode,
        Self::Rot13,
        Self::UpperCase,
        Self::LowerCase,
        Self::Reverse,
    ];

    pub fn label(self) -> &'static str {
        match self {
            Self::Base64Encode => "Base64 encode",
            Self::Base64Decode => "Base64 decode",
            Self::HexEncode => "Hex encode",
            Self::HexDecode => "Hex decode",
            Self::UrlEncode => "URL encode",
            Self::UrlDecode => "URL decode",
            Self::Rot13 => "ROT13",
            Self::UpperCase => "Uppercase",
            Self::LowerCase => "Lowercase",
            Self::Reverse => "Reverse text",
        }
    }

    pub fn from_label(label: &str) -> Option<Self> {
        Self::ALL.iter().copied().find(|t| t.label() == label)
    }
}

pub fn transform_text(kind: TextTransform, input: &str) -> Result<String> {
    match kind {
        TextTransform::Base64Encode => Ok(base64_encode(input.as_bytes())),
        TextTransform::Base64Decode => {
            let bytes = base64_decode(input)?;
            bytes_to_utf8_text(&bytes)
        }
        TextTransform::HexEncode => Ok(hex_encode(input.as_bytes())),
        TextTransform::HexDecode => {
            let bytes = hex_decode(input)?;
            bytes_to_utf8_text(&bytes)
        }
        TextTransform::UrlEncode => Ok(url_encode(input)),
        TextTransform::UrlDecode => url_decode(input),
        TextTransform::Rot13 => Ok(input
            .chars()
            .map(|c| match c {
                'a'..='z' => (((c as u8 - b'a' + 13) % 26) + b'a') as char,
                'A'..='Z' => (((c as u8 - b'A' + 13) % 26) + b'A') as char,
                _ => c,
            })
            .collect()),
        TextTransform::UpperCase => Ok(input.to_uppercase()),
        TextTransform::LowerCase => Ok(input.to_lowercase()),
        TextTransform::Reverse => Ok(input.chars().rev().collect()),
    }
}

fn bytes_to_utf8_text(bytes: &[u8]) -> Result<String> {
    match String::from_utf8(bytes.to_vec()) {
        Ok(s) => Ok(s),
        Err(_) => Err(KsError::new(format!(
            "decoded {} bytes are not valid UTF-8 text; use binary inspection or save to a file",
            bytes.len()
        ))),
    }
}

/// Streaming file hash; reads in 64 KiB chunks so large files do not need to
/// fit in memory. CRC32 is also supported via `hash_file_crc32`.
pub fn hash_file(path: &Path, algo: HashAlgorithm) -> Result<String> {
    let mut file = File::open(path).map_err(|e| KsError::new(format!("cannot open file: {e}")))?;
    let mut buf = [0u8; 64 * 1024];
    macro_rules! stream {
        ($ty:ty) => {{
            let mut hasher = <$ty>::new();
            loop {
                let n = file.read(&mut buf)?;
                if n == 0 {
                    break;
                }
                hasher.update(&buf[..n]);
            }
            hex::encode(hasher.finalize())
        }};
    }
    Ok(match algo {
        HashAlgorithm::Md5 => stream!(Md5),
        HashAlgorithm::Sha1 => stream!(Sha1),
        HashAlgorithm::Sha256 => stream!(Sha256),
        HashAlgorithm::Sha512 => stream!(Sha512),
    })
}

pub fn hash_file_all(path: &Path) -> Result<Vec<(&'static str, String)>> {
    let mut out = Vec::new();
    for algo in [
        HashAlgorithm::Md5,
        HashAlgorithm::Sha1,
        HashAlgorithm::Sha256,
        HashAlgorithm::Sha512,
    ] {
        out.push((algo.label(), hash_file(path, algo)?));
    }
    // CRC32 streaming
    let mut file = File::open(path)?;
    let mut hasher = crc32fast::Hasher::new();
    let mut buf = [0u8; 64 * 1024];
    loop {
        let n = file.read(&mut buf)?;
        if n == 0 {
            break;
        }
        hasher.update(&buf[..n]);
    }
    out.push(("CRC32", format!("{:08x}", hasher.finalize())));
    Ok(out)
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum BinaryKind {
    ZipOrApk,
    Dex,
    Png,
    Jpeg,
    Gif,
    WebP,
    Bmp,
    Pdf,
    Elf,
    MachO,
    Pe,
    AndroidBinaryXml,
    AndroidResources,
    Gzip,
    Bzip2,
    Xz,
    SevenZip,
    Rar,
    Tar,
    Sqlite,
    JavaClass,
    Wasm,
    PlainText,
    Unknown,
}

impl BinaryKind {
    pub fn label(self) -> &'static str {
        match self {
            Self::ZipOrApk => "ZIP / APK container",
            Self::Dex => "Dalvik DEX",
            Self::Png => "PNG image",
            Self::Jpeg => "JPEG image",
            Self::Gif => "GIF image",
            Self::WebP => "WebP image",
            Self::Bmp => "BMP image",
            Self::Pdf => "PDF document",
            Self::Elf => "ELF executable / library",
            Self::MachO => "Mach-O executable",
            Self::Pe => "PE / Windows executable",
            Self::AndroidBinaryXml => "Android binary XML (AXML)",
            Self::AndroidResources => "Android resources.arsc",
            Self::Gzip => "GZIP stream",
            Self::Bzip2 => "BZIP2 stream",
            Self::Xz => "XZ stream",
            Self::SevenZip => "7-Zip archive",
            Self::Rar => "RAR archive",
            Self::Tar => "TAR archive",
            Self::Sqlite => "SQLite database",
            Self::JavaClass => "Java class file",
            Self::Wasm => "WebAssembly module",
            Self::PlainText => "Plain text",
            Self::Unknown => "Unknown binary",
        }
    }
}

pub fn detect_binary_kind(data: &[u8]) -> BinaryKind {
    if data.is_empty() {
        return BinaryKind::PlainText;
    }
    let starts = |magic: &[u8]| data.starts_with(magic);
    if starts(b"PK\x03\x04") || starts(b"PK\x05\x06") || starts(b"PK\x07\x08") {
        return BinaryKind::ZipOrApk;
    }
    if data.len() >= 8 && &data[0..4] == b"dex\n" {
        return BinaryKind::Dex;
    }
    if starts(&[0x89, b'P', b'N', b'G', 0x0d, 0x0a, 0x1a, 0x0a]) {
        return BinaryKind::Png;
    }
    if starts(&[0xff, 0xd8, 0xff]) {
        return BinaryKind::Jpeg;
    }
    if starts(b"GIF87a") || starts(b"GIF89a") {
        return BinaryKind::Gif;
    }
    if data.len() >= 12 && &data[0..4] == b"RIFF" && &data[8..12] == b"WEBP" {
        return BinaryKind::WebP;
    }
    if starts(b"BM") && data.len() >= 14 {
        return BinaryKind::Bmp;
    }
    if starts(b"%PDF-") {
        return BinaryKind::Pdf;
    }
    if starts(b"\x7fELF") {
        return BinaryKind::Elf;
    }
    if matches!(
        data.get(0..4),
        Some([0xfe, 0xed, 0xfa, 0xce])
            | Some([0xfe, 0xed, 0xfa, 0xcf])
            | Some([0xce, 0xfa, 0xed, 0xfe])
            | Some([0xcf, 0xfa, 0xed, 0xfe])
            | Some([0xca, 0xfe, 0xba, 0xbe])
    ) {
        return BinaryKind::MachO;
    }
    if starts(b"MZ") {
        return BinaryKind::Pe;
    }
    if data.len() >= 8 && &data[0..4] == b"\x03\x00\x08\x00" {
        return BinaryKind::AndroidBinaryXml;
    }
    if data.len() >= 4 && &data[0..4] == b"\x02\x00\x0c\x00" {
        return BinaryKind::AndroidResources;
    }
    if starts(&[0x1f, 0x8b]) {
        return BinaryKind::Gzip;
    }
    if starts(b"BZh") {
        return BinaryKind::Bzip2;
    }
    if starts(&[0xfd, b'7', b'z', b'X', b'Z', 0x00]) {
        return BinaryKind::Xz;
    }
    if starts(&[0x37, 0x7a, 0xbc, 0xaf, 0x27, 0x1c]) {
        return BinaryKind::SevenZip;
    }
    if starts(b"Rar!\x1a\x07") {
        return BinaryKind::Rar;
    }
    if data.len() >= 262 && &data[257..262] == b"ustar" {
        return BinaryKind::Tar;
    }
    if starts(b"SQLite format 3\0") {
        return BinaryKind::Sqlite;
    }
    if starts(&[0xca, 0xfe, 0xba, 0xbe]) && data.len() >= 8 {
        return BinaryKind::JavaClass;
    }
    if starts(b"\0asm") {
        return BinaryKind::Wasm;
    }
    if looks_like_text(data) {
        return BinaryKind::PlainText;
    }
    BinaryKind::Unknown
}

fn shannon_entropy(data: &[u8]) -> f64 {
    if data.is_empty() {
        return 0.0;
    }
    let sample = &data[..data.len().min(256 * 1024)];
    let mut counts = [0usize; 256];
    for &b in sample {
        counts[b as usize] += 1;
    }
    let len = sample.len() as f64;
    counts
        .iter()
        .filter(|&&c| c > 0)
        .map(|&c| {
            let p = c as f64 / len;
            -p * p.log2()
        })
        .sum()
}

pub fn binary_info(path: &Path, max_bytes: usize) -> Result<Vec<(String, String)>> {
    let mut file = File::open(path)?;
    let meta = file.metadata()?;
    let size = meta.len();
    let mut data = Vec::new();
    file.by_ref().take(max_bytes as u64).read_to_end(&mut data)?;
    let kind = detect_binary_kind(&data);
    let mut out = vec![
        ("File".to_string(), path.display().to_string()),
        ("Size".to_string(), format!("{size} bytes ({})", crate::engines::files::format_size(size))),
        ("Detected type".to_string(), kind.label().to_string()),
    ];
    if !data.is_empty() {
        let prefix: String = data[..data.len().min(32)].iter().map(|b| format!("{b:02x}")).collect::<Vec<_>>().join(" ");
        out.push(("Header bytes".to_string(), prefix));
        out.push(("Entropy".to_string(), format!("{:.3} bits/byte (first {} bytes)", shannon_entropy(&data), data.len())));
    }
    Ok(out)
}

/// Extract printable ASCII strings (minimum `min_len`) from binary data.
pub fn extract_ascii_strings(data: &[u8], min_len: usize) -> Vec<String> {
    let min_len = min_len.max(2);
    let mut out = Vec::new();
    let mut cur = Vec::new();
    for &b in data {
        if (0x20..=0x7e).contains(&b) || b == b'\t' {
            cur.push(b);
        } else {
            if cur.len() >= min_len {
                out.push(String::from_utf8_lossy(&cur).into_owned());
            }
            cur.clear();
        }
        if out.len() >= 5000 {
            break;
        }
    }
    if cur.len() >= min_len && out.len() < 5000 {
        out.push(String::from_utf8_lossy(&cur).into_owned());
    }
    out
}

pub fn compare_text(a: &str, b: &str) -> Vec<String> {
    crate::engines::files::diff_text(a, b)
}

/// Generate a random RFC 4122 version 4 UUID string.
pub fn random_uuid_v4() -> String {
    use rand::RngCore;
    let mut bytes = [0u8; 16];
    rand::thread_rng().fill_bytes(&mut bytes);
    bytes[6] = (bytes[6] & 0x0f) | 0x40;
    bytes[8] = (bytes[8] & 0x3f) | 0x80;
    format!(
        "{:02x}{:02x}{:02x}{:02x}-{:02x}{:02x}-{:02x}{:02x}-{:02x}{:02x}-{:02x}{:02x}{:02x}{:02x}{:02x}{:02x}",
        bytes[0], bytes[1], bytes[2], bytes[3], bytes[4], bytes[5], bytes[6], bytes[7],
        bytes[8], bytes[9], bytes[10], bytes[11], bytes[12], bytes[13], bytes[14], bytes[15]
    )
}

/// Convert Unix seconds (optionally with fractional part) to `YYYY-MM-DD HH:MM:SS UTC`.
pub fn timestamp_to_utc_text(secs: i64) -> String {
    crate::core::time::format_timestamp(secs) + " UTC"
}

/// Parse `YYYY-MM-DD HH:MM:SS` (UTC) into Unix seconds. Also accepts just a date.
pub fn utc_text_to_timestamp(text: &str) -> Result<i64> {
    let cleaned = text.trim().trim_end_matches("UTC").trim();
    let (date_part, time_part) = match cleaned.split_once(['T', ' ']) {
        Some((d, t)) => (d, t),
        None => (cleaned, "00:00:00"),
    };
    let date: Vec<i64> = date_part
        .split('-')
        .map(|p| p.parse::<i64>().map_err(|_| KsError::new("invalid date; expected YYYY-MM-DD")))
        .collect::<Result<Vec<_>>>()?;
    if date.len() != 3 {
        return Err(KsError::new("invalid date; expected YYYY-MM-DD"));
    }
    let time_parts: Vec<u32> = time_part
        .trim_end_matches('Z')
        .split(':')
        .map(|p| p.parse::<u32>().map_err(|_| KsError::new("invalid time; expected HH:MM:SS")))
        .collect::<Result<Vec<_>>>()?;
    if time_parts.is_empty() || time_parts.len() > 3 {
        return Err(KsError::new("invalid time; expected HH:MM:SS"));
    }
    let month = date[1] as u32;
    let day = date[2] as u32;
    if !(1..=12).contains(&month) || !(1..=31).contains(&day) {
        return Err(KsError::new("date is out of range"));
    }
    let h = time_parts[0];
    let m = *time_parts.get(1).unwrap_or(&0);
    let s = *time_parts.get(2).unwrap_or(&0);
    if h > 23 || m > 59 || s > 59 {
        return Err(KsError::new("time is out of range"));
    }
    Ok(unix_from_civil(date[0], month, day, h, m, s))
}

pub fn describe_civil(secs: i64) -> String {
    let (y, mo, d, h, mi, s) = civil_from_unix(secs);
    format!("{y:04}-{mo:02}-{d:02} {h:02}:{mi:02}:{s:02}")
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::fs;

    #[test]
    fn transforms_and_hashes() {
        assert_eq!(transform_text(TextTransform::Base64Encode, "KS").unwrap(), "S1M=");
        assert_eq!(transform_text(TextTransform::Base64Decode, "S1M=").unwrap(), "KS");
        assert_eq!(transform_text(TextTransform::HexEncode, "KS").unwrap(), "4b53");
        assert_eq!(transform_text(TextTransform::HexDecode, "4b53").unwrap(), "KS");
        assert_eq!(transform_text(TextTransform::Rot13, "Hello").unwrap(), "Uryyb");
        assert!(transform_text(TextTransform::Base64Decode, "***").is_err());
        let dir = std::env::temp_dir().join(format!("ks-devtools-{}.txt", std::process::id()));
        fs::write(&dir, b"abc").unwrap();
        assert_eq!(
            hash_file(&dir, HashAlgorithm::Sha256).unwrap(),
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        );
        let _ = fs::remove_file(&dir);
    }

    #[test]
    fn binary_detection_and_strings() {
        assert_eq!(detect_binary_kind(b"dex\n035\0rest"), BinaryKind::Dex);
        assert_eq!(detect_binary_kind(b"%PDF-1.7"), BinaryKind::Pdf);
        assert_eq!(detect_binary_kind(&[0x89, b'P', b'N', b'G', 0x0d, 0x0a, 0x1a, 0x0a]), BinaryKind::Png);
        assert_eq!(detect_binary_kind(b"hello world\n"), BinaryKind::PlainText);
        let words = extract_ascii_strings(b"xx\x00hello\x01world!!\x00abcd", 4);
        assert!(words.contains(&"hello".to_string()));
        assert!(words.contains(&"world!!".to_string()));
    }

    #[test]
    fn time_and_uuid() {
        assert_eq!(utc_text_to_timestamp("2023-11-14 22:13:20").unwrap(), 1_700_000_000);
        assert_eq!(timestamp_to_utc_text(0), "1970-01-01 00:00:00 UTC");
        let id = random_uuid_v4();
        assert_eq!(id.len(), 36);
        assert_eq!(&id[14..15], "4");
    }
}
