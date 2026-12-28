//! Shared page identifiers used by the Slint shell and the Rust backend.

pub const PAGE_FILES: i32 = 0;
pub const PAGE_APK: i32 = 1;
pub const PAGE_SMALI: i32 = 2;
pub const PAGE_HEX: i32 = 3;
pub const PAGE_CONVERTER: i32 = 4;
pub const PAGE_SIGNER: i32 = 5;
pub const PAGE_ARCHIVE: i32 = 6;
pub const PAGE_DEVTOOLS: i32 = 7;
pub const PAGE_EDITOR: i32 = 8;
pub const PAGE_ABOUT: i32 = 9;

pub const PAGES: &[(&str, &str, i32)] = &[
    ("Files", "Dual-panel file manager", PAGE_FILES),
    ("APK Editor", "Inspect, edit and rebuild APK projects", PAGE_APK),
    ("DEX / Smali", "Disassemble, edit and assemble Dalvik bytecode", PAGE_SMALI),
    ("HEX Editor", "Windowed binary editing with 64-bit offsets", PAGE_HEX),
    ("Converter", "Content-detected package conversions", PAGE_CONVERTER),
    ("Signer", "Keystore, alignment, APK signing and verification", PAGE_SIGNER),
    ("Archive", "ZIP / JAR / TAR / GZIP manager", PAGE_ARCHIVE),
    ("Developer Tools", "Hashing, encoding, inspection and diff", PAGE_DEVTOOLS),
    ("Text Editor", "UTF-8 text and code editor", PAGE_EDITOR),
    ("About", "Capabilities, platform notes and support matrix", PAGE_ABOUT),
];

pub fn page_title(page: i32) -> &'static str {
    PAGES
        .iter()
        .find(|(_, _, id)| *id == page)
        .map(|(title, _, _)| *title)
        .unwrap_or("KS Files")
}
