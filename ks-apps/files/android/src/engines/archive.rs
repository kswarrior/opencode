//! Archive manager: ZIP/JAR, TAR, TAR.GZ and GZIP.
//!
//! ZIP is handled by the original `engines::zip` implementation. TAR and gzip
//! use a small, strict ustar reader/writer and `flate2`. Every extraction goes
//! through `engines::security::sanitize_relative_path` and an expanded-size cap.

use std::fs;
use std::io::{Read, Write};
use std::path::{Path, PathBuf};

use flate2::Compression as GzCompression;
use flate2::read::GzDecoder;
use flate2::write::GzEncoder;

use crate::core::error::{KsError, Result};
use crate::engines::security::{sanitize_relative_path, unique_path};
use crate::engines::zip::{Compression, ZipArchive, ZipWriteEntry, write_zip};

pub const MAX_EXTRACT_TOTAL: u64 = 2 * 1024 * 1024 * 1024;
pub const MAX_TAR_ENTRIES: usize = 200_000;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum ArchiveFormat {
    Zip,
    Tar,
    TarGz,
    Gzip,
}

impl ArchiveFormat {
    pub fn label(self) -> &'static str {
        match self {
            Self::Zip => "ZIP / JAR / APK",
            Self::Tar => "TAR",
            Self::TarGz => "TAR.GZ",
            Self::Gzip => "GZIP",
        }
    }

    pub fn extension(self) -> &'static str {
        match self {
            Self::Zip => "zip",
            Self::Tar => "tar",
            Self::TarGz => "tar.gz",
            Self::Gzip => "gz",
        }
    }
}

#[derive(Clone, Debug)]
pub struct ArchiveEntryInfo {
    pub name: String,
    pub size: u64,
    pub compressed_size: u64,
    pub is_dir: bool,
    pub method: String,
}

#[derive(Clone, Debug)]
pub struct ArchiveListing {
    pub format: ArchiveFormat,
    pub entries: Vec<ArchiveEntryInfo>,
    pub comment: String,
}

pub fn detect_format_from_path(path: &Path) -> Option<ArchiveFormat> {
    let name = path.file_name()?.to_string_lossy().to_ascii_lowercase();
    if name.ends_with(".tar.gz") || name.ends_with(".tgz") {
        return Some(ArchiveFormat::TarGz);
    }
    if name.ends_with(".tar") {
        return Some(ArchiveFormat::Tar);
    }
    if name.ends_with(".gz") {
        return Some(ArchiveFormat::Gzip);
    }
    if name.ends_with(".zip") || name.ends_with(".jar") || name.ends_with(".apk") || name.ends_with(".apks") || name.ends_with(".xapk") || name.ends_with(".apkm") || name.ends_with(".aab") {
        return Some(ArchiveFormat::Zip);
    }
    None
}

pub fn detect_format_bytes(data: &[u8], fallback_name: Option<&str>) -> Option<ArchiveFormat> {
    if data.len() >= 4 && data[..4] == [0x50, 0x4b, 0x03, 0x04] {
        return Some(ArchiveFormat::Zip);
    }
    if data.len() >= 2 && data[0] == 0x1f && data[1] == 0x8b {
        if let Some(n) = fallback_name {
            let lower = n.to_ascii_lowercase();
            if lower.ends_with(".tar.gz") || lower.ends_with(".tgz") {
                return Some(ArchiveFormat::TarGz);
            }
        }
        return Some(ArchiveFormat::Gzip);
    }
    if data.len() >= 265 && &data[257..262] == b"ustar" {
        return Some(ArchiveFormat::Tar);
    }
    None
}

/// List entries of any supported archive by path.
pub fn list_archive(path: &Path, max_bytes: u64) -> Result<ArchiveListing> {
    let meta = fs::metadata(path)?;
    if meta.len() > max_bytes {
        return Err(KsError::new(format!(
            "archive is {} bytes, above the {} MiB inspection limit",
            meta.len(),
            max_bytes / (1024 * 1024)
        )));
    }
    let data = fs::read(path)?;
    let format = detect_format_bytes(&data, path.file_name().and_then(|s| s.to_str()))
        .or_else(|| detect_format_from_path(path))
        .ok_or_else(|| KsError::new("unrecognized archive format"))?;
    list_archive_bytes(&data, format)
}

pub fn list_archive_bytes(data: &[u8], format: ArchiveFormat) -> Result<ArchiveListing> {
    match format {
        ArchiveFormat::Zip => {
            let zip = ZipArchive::read(data)?;
            let entries = zip
                .entries
                .iter()
                .map(|e| ArchiveEntryInfo {
                    name: e.name.clone(),
                    size: e.uncompressed_size,
                    compressed_size: e.compressed_size,
                    is_dir: e.is_directory,
                    method: e.compression_name(),
                })
                .collect();
            Ok(ArchiveListing {
                format,
                entries,
                comment: zip.comment,
            })
        }
        ArchiveFormat::Tar => {
            let entries = parse_tar(data)?
                .into_iter()
                .map(|e| ArchiveEntryInfo {
                    name: e.name,
                    size: e.data.len() as u64,
                    compressed_size: e.data.len() as u64,
                    is_dir: e.is_dir,
                    method: "Store".into(),
                })
                .collect();
            Ok(ArchiveListing { format, entries, comment: String::new() })
        }
        ArchiveFormat::TarGz => {
            let raw = gunzip(data, MAX_EXTRACT_TOTAL as usize)?;
            let mut listing = list_archive_bytes(&raw, ArchiveFormat::Tar)?;
            listing.format = ArchiveFormat::TarGz;
            Ok(listing)
        }
        ArchiveFormat::Gzip => {
            let raw = gunzip(data, MAX_EXTRACT_TOTAL as usize)?;
            Ok(ArchiveListing {
                format,
                entries: vec![ArchiveEntryInfo {
                    name: gzip_original_name(data).unwrap_or_else(|| "decompressed.bin".to_string()),
                    size: raw.len() as u64,
                    compressed_size: data.len() as u64,
                    is_dir: false,
                    method: "Deflate".into(),
                }],
                comment: String::new(),
            })
        }
    }
}

/// Decompress gzip with a strict output cap.
pub fn gunzip(data: &[u8], max_out: usize) -> Result<Vec<u8>> {
    let mut dec = GzDecoder::new(data);
    let mut out = Vec::new();
    dec.take(max_out as u64 + 1).read_to_end(&mut out)?;
    if out.len() > max_out {
        return Err(KsError::new(format!(
            "gzip output exceeds the {} byte safety limit",
            max_out
        )));
    }
    Ok(out)
}

pub fn gzip_bytes(data: &[u8]) -> Result<Vec<u8>> {
    let mut enc = GzEncoder::new(Vec::new(), GzCompression::default());
    enc.write_all(data)?;
    Ok(enc.finish()?)
}

fn gzip_original_name(data: &[u8]) -> Option<String> {
    if data.len() < 10 || data[0] != 0x1f || data[1] != 0x8b || data[3] & 0x08 == 0 {
        return None;
    }
    let mut pos = 10usize;
    // FEXTRA
    if data[3] & 0x04 != 0 {
        if pos + 2 > data.len() {
            return None;
        }
        let xlen = u16::from_le_bytes([data[pos], data[pos + 1]]) as usize;
        pos += 2 + xlen;
    }
    if data[3] & 0x08 != 0 {
        let end = data[pos..].iter().position(|&b| b == 0)?;
        return Some(String::from_utf8_lossy(&data[pos..pos + end]).into_owned());
    }
    None
}

struct TarMember {
    name: String,
    data: Vec<u8>,
    is_dir: bool,
    mode: u32,
    mtime: i64,
}

fn parse_octal(field: &[u8]) -> Result<u64> {
    let s: String = field
        .iter()
        .take_while(|&&b| b != 0)
        .map(|&b| b as char)
        .collect();
    let trimmed = s.trim();
    if trimmed.is_empty() {
        return Ok(0);
    }
    u64::from_str_radix(trimmed, 8).map_err(|_| KsError::new(format!("invalid TAR octal field '{trimmed}'")))
}

fn parse_tar(data: &[u8]) -> Result<Vec<TarMember>> {
    let mut members = Vec::new();
    let mut pos = 0usize;
    let mut long_name: Option<String> = None;
    let mut long_link: Option<String> = None;
    while pos + 512 <= data.len() {
        let hdr = &data[pos..pos + 512];
        if hdr.iter().all(|&b| b == 0) {
            break;
        }
        let stored_checksum = parse_octal(&hdr[148..156])?;
        let mut sum: u64 = 0;
        for (i, &b) in hdr.iter().enumerate() {
            sum += if (148..156).contains(&i) { b' ' as u64 } else { b as u64 };
        }
        if sum != stored_checksum {
            return Err(KsError::new("TAR header checksum mismatch"));
        }
        let name_raw = cstr(&hdr[0..100]);
        let prefix = cstr(&hdr[345..500]);
        let mut name = if !prefix.is_empty() {
            format!("{prefix}/{name_raw}")
        } else {
            name_raw
        };
        if let Some(n) = long_name.take() {
            name = n;
        }
        let link_name = long_name.take().or_else(|| {
            if !long_link.is_some() {
                let l = cstr(&hdr[157..257]);
                if l.is_empty() { None } else { Some(l) }
            } else {
                None
            }
        });
        let _ = link_name;
        let size = parse_octal(&hdr[124..136])? as usize;
        let mode = parse_octal(&hdr[100..108])? as u32;
        let mtime = parse_octal(&hdr[136..148])? as i64;
        let typeflag = hdr[156];
        pos += 512;
        let data_start = pos;
        let padded = (size + 511) & !511;
        if data_start + padded > data.len() {
            return Err(KsError::new(format!("TAR entry '{name}' is truncated")));
        }
        let payload = &data[data_start..data_start + size];
        pos += padded;
        if typeflag == b'L' {
            long_name = Some(String::from_utf8_lossy(payload).trim_end_matches('\0').to_string());
            continue;
        }
        if typeflag == b'K' {
            long_link = Some(String::from_utf8_lossy(payload).trim_end_matches('\0').to_string());
            continue;
        }
        if typeflag == b'x' || typeflag == b'g' {
            // PAX extended headers: read "path=" if present, otherwise skip.
            let text = String::from_utf8_lossy(payload);
            for line in text.lines() {
                if let Some(rest) = line.split_once(" path=") {
                    long_name = Some(rest.1.to_string());
                }
            }
            continue;
        }
        if typeflag != b'0' && typeflag != 0 && typeflag != b'5' {
            // Links, devices and other special entries are skipped safely.
            continue;
        }
        let is_dir = typeflag == b'5' || name.ends_with('/');
        members.push(TarMember {
            name,
            data: payload.to_vec(),
            is_dir,
            mode,
            mtime,
        });
        if members.len() > MAX_TAR_ENTRIES {
            return Err(KsError::new("TAR archive has too many entries"));
        }
    }
    Ok(members)
}

fn cstr(bytes: &[u8]) -> String {
    let end = bytes.iter().position(|&b| b == 0).unwrap_or(bytes.len());
    String::from_utf8_lossy(&bytes[..end]).into_owned()
}

/// Extract any supported archive into `dest_dir`. GZIP writes its single
/// decompressed stream. Returns the paths written.
pub fn extract_archive(path: &Path, dest_dir: &Path, max_total: u64) -> Result<Vec<PathBuf>> {
    let data = fs::read(path)?;
    let format = detect_format_bytes(&data, path.file_name().and_then(|s| s.to_str()))
        .or_else(|| detect_format_from_path(path))
        .ok_or_else(|| KsError::new("unrecognized archive format"))?;
    extract_archive_bytes(&data, format, path.file_name().and_then(|s| s.to_str()).unwrap_or("archive"), dest_dir, max_total)
}

pub fn extract_archive_bytes(
    data: &[u8],
    format: ArchiveFormat,
    source_name: &str,
    dest_dir: &Path,
    max_total: u64,
) -> Result<Vec<PathBuf>> {
    match format {
        ArchiveFormat::Zip => {
            let zip = ZipArchive::read(data)?;
            zip.extract_all(dest_dir, max_total)
        }
        ArchiveFormat::Tar | ArchiveFormat::TarGz => {
            let raw = if format == ArchiveFormat::TarGz {
                gunzip(data, usize::try_from(max_total).unwrap_or(usize::MAX).min(usize::MAX))?
            } else {
                data.to_vec()
            };
            let members = parse_tar(&raw)?;
            fs::create_dir_all(dest_dir)?;
            let mut total = 0u64;
            let mut written = Vec::new();
            for m in members {
                let rel = sanitize_relative_path(&m.name)?;
                if rel.as_os_str().is_empty() {
                    continue;
                }
                let target = dest_dir.join(&rel);
                if m.is_dir {
                    fs::create_dir_all(&target)?;
                    continue;
                }
                total = total
                    .checked_add(m.data.len() as u64)
                    .ok_or_else(|| KsError::new("archive expanded size overflow"))?;
                if total > max_total {
                    return Err(KsError::new("archive expands beyond the extraction safety limit"));
                }
                if let Some(parent) = target.parent() {
                    fs::create_dir_all(parent)?;
                }
                write_file_private(&target, &m.data, m.mode)?;
                written.push(target);
            }
            Ok(written)
        }
        ArchiveFormat::Gzip => {
            let raw = gunzip(data, usize::try_from(max_total).unwrap_or(usize::MAX))?;
            fs::create_dir_all(dest_dir)?;
            let base = source_name
                .strip_suffix(".gz")
                .or_else(|| source_name.strip_suffix(".GZ"))
                .unwrap_or("decompressed");
            let target = unique_path(dest_dir, if base.is_empty() { "decompressed" } else { base });
            fs::write(&target, raw)?;
            Ok(vec![target])
        }
    }
}

fn write_file_private(path: &Path, data: &[u8], mode: u32) -> Result<()> {
    fs::write(path, data)?;
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        let m = mode & 0o777;
        if m != 0 {
            let _ = fs::set_permissions(path, fs::Permissions::from_mode(m));
        }
    }
    #[cfg(not(unix))]
    let _ = mode;
    Ok(())
}

/// Recursively collect files under `root` as archive entries (sorted, relative
/// slash-separated names). Empty directories are preserved.
pub fn collect_dir_entries(root: &Path) -> Result<Vec<(String, PathBuf, bool)>> {
    let mut out = Vec::new();
    let mut stack = vec![root.to_path_buf()];
    while let Some(dir) = stack.pop() {
        let mut children: Vec<_> = fs::read_dir(&dir)?.collect::<std::result::Result<Vec<_>, _>>()?;
        children.sort_by_key(|e| e.file_name());
        for child in children {
            let p = child.path();
            let rel = p
                .strip_prefix(root)
                .map_err(|_| KsError::new("failed to relativize path"))?;
            let name = rel
                .components()
                .map(|c| c.as_os_str().to_string_lossy().into_owned())
                .collect::<Vec<_>>()
                .join("/");
            let meta = fs::symlink_metadata(&p)?;
            if meta.file_type().is_symlink() {
                continue;
            }
            if meta.is_dir() {
                out.push((format!("{name}/"), p.clone(), true));
                stack.push(p);
            } else if meta.is_file() {
                out.push((name, p, false));
            }
        }
    }
    out.sort_by(|a, b| a.0.cmp(&b.0));
    Ok(out)
}

/// Create an archive from a directory. ZIP uses deflate; TAR writes ustar.
pub fn create_archive_from_dir(format: ArchiveFormat, src_dir: &Path, out_path: &Path) -> Result<()> {
    let entries = collect_dir_entries(src_dir)?;
    match format {
        ArchiveFormat::Zip => {
            let mut zentries = Vec::new();
            for (name, path, is_dir) in entries {
                let data = if is_dir { Vec::new() } else { fs::read(&path)? };
                zentries.push(ZipWriteEntry::file(name, data));
            }
            let bytes = write_zip(&zentries, &[])?;
            fs::write(out_path, bytes)?;
        }
        ArchiveFormat::Tar => {
            let mut buf = Vec::new();
            write_tar_entries(&mut buf, entries)?;
            fs::write(out_path, buf)?;
        }
        ArchiveFormat::TarGz => {
            let mut buf = Vec::new();
            write_tar_entries(&mut buf, entries)?;
            let gz = gzip_bytes(&buf)?;
            fs::write(out_path, gz)?;
        }
        ArchiveFormat::Gzip => {
            return Err(KsError::new("GZIP can only compress a single file, not a directory"));
        }
    }
    Ok(())
}

fn write_tar_entries(out: &mut Vec<u8>, entries: Vec<(String, PathBuf, bool)>) -> Result<()> {
    for (name, path, is_dir) in entries {
        let data = if is_dir { Vec::new() } else { fs::read(&path)? };
        let meta = fs::metadata(&path)?;
        let mtime = crate::core::time::system_time_to_unix(meta.modified().unwrap_or(std::time::UNIX_EPOCH)) as u64;
        append_tar_header(out, &name, data.len() as u64, if is_dir { b'5' } else { b'0' }, 0o644, mtime)?;
        out.extend_from_slice(&data);
        let pad = (512 - (data.len() % 512)) % 512;
        out.resize(out.len() + pad, 0);
    }
    out.resize(out.len() + 1024, 0);
    Ok(())
}

fn append_tar_header(out: &mut Vec<u8>, name: &str, size: u64, typeflag: u8, mode: u32, mtime: u64) -> Result<()> {
    let name_bytes = name.as_bytes();
    let mut header = [0u8; 512];
    if name_bytes.len() <= 100 {
        header[..name_bytes.len()].copy_from_slice(name_bytes);
    } else {
        // ustar prefix split at the last slash that fits 155/100.
        let split = name_bytes.len().saturating_sub(100);
        let slash = name_bytes[..split].iter().rposition(|&b| b == b'/').ok_or_else(|| {
            KsError::new(format!("path is too long for TAR: {name}"))
        })?;
        let prefix = &name_bytes[..slash];
        let rest = &name_bytes[slash + 1..];
        if prefix.len() > 155 || rest.len() > 100 {
            return Err(KsError::new(format!("path is too long for TAR: {name}")));
        }
        header[..rest.len()].copy_from_slice(rest);
        header[345..345 + prefix.len()].copy_from_slice(prefix);
    }
    write_octal(&mut header[100..108], mode as u64);
    write_octal(&mut header[108..116], 0);
    write_octal(&mut header[116..124], 0);
    write_octal(&mut header[124..136], size);
    write_octal(&mut header[136..148], mtime);
    for b in &mut header[148..156] {
        *b = b' ';
    }
    header[156] = typeflag;
    header[257..263].copy_from_slice(b"ustar\0");
    header[263..265].copy_from_slice(b"00");
    let sum: u64 = header.iter().map(|&b| b as u64).sum();
    write_octal(&mut header[148..155], sum);
    header[155] = b' ';
    out.extend_from_slice(&header);
    Ok(())
}

fn write_octal(field: &mut [u8], value: u64) {
    let width = field.len() - 1;
    let s = format!("{value:0width$o}", width = width);
    let bytes = s.as_bytes();
    let start = bytes.len().saturating_sub(width);
    field[..width].copy_from_slice(&bytes[start..]);
    field[width] = 0;
}

/// Replace or add an entry inside a ZIP file, preserving other entries. Returns
/// the re-encoded archive bytes for preview/saving.
pub fn zip_upsert_entry(zip_path: &Path, entry_name: &str, data: &[u8]) -> Result<Vec<u8>> {
    let raw = fs::read(zip_path)?;
    let archive = ZipArchive::read(&raw)?;
    let mut entries = Vec::new();
    let mut replaced = false;
    for e in &archive.entries {
        if e.name == entry_name {
            entries.push(ZipWriteEntry::file(entry_name.to_string(), data.to_vec()));
            replaced = true;
        } else if !e.is_directory {
            entries.push(ZipWriteEntry::file(e.name.clone(), archive.read_entry(e)?));
        }
    }
    if !replaced {
        entries.push(ZipWriteEntry::file(entry_name.to_string(), data.to_vec()));
    }
    write_zip(&entries, &archive.comment_bytes)
}

pub fn zip_rename_entry(zip_path: &Path, old_name: &str, new_name: &str) -> Result<Vec<u8>> {
    let list = list_archive(zip_path, 512 * 1024 * 1024)?;
    if !list.entries.iter().any(|e| e.name == old_name) {
        return Err(KsError::new(format!("entry not found: {old_name}")));
    }
    let raw = fs::read(zip_path)?;
    let archive = ZipArchive::read(&raw)?;
    let mut entries = Vec::new();
    for e in &archive.entries {
        let target = if e.name == old_name { new_name.to_string() } else { e.name.clone() };
        let data = if e.is_directory { Vec::new() } else { archive.read_entry(e)? };
        entries.push(ZipWriteEntry::file(target, data));
    }
    write_zip(&entries, &archive.comment_bytes)
}

pub fn zip_remove_entry(zip_path: &Path, name: &str) -> Result<Vec<u8>> {
    let raw = fs::read(zip_path)?;
    let archive = ZipArchive::read(&raw)?;
    if !archive.entries.iter().any(|e| e.name == name) {
        return Err(KsError::new(format!("entry not found: {name}")));
    }
    let mut entries = Vec::new();
    for e in &archive.entries {
        if e.name == name {
            continue;
        }
        let data = if e.is_directory { Vec::new() } else { archive.read_entry(e)? };
        entries.push(ZipWriteEntry::file(e.name.clone(), data));
    }
    write_zip(&entries, &archive.comment_bytes)
}

/// Rebuild a ZIP from scratch using files/folders under `root`. Used by "New ZIP".
pub fn create_zip_from_files(files: &[(String, Vec<u8>)]) -> Result<Vec<u8>> {
    let entries: Vec<ZipWriteEntry> = files
        .iter()
        .map(|(name, data)| ZipWriteEntry::file(name.clone(), data.clone()))
        .collect();
    write_zip(&entries, &[])
}

/// Sanitized filename inside an archive. Kept public for UI validation.
pub fn validate_entry_name(name: &str) -> Result<String> {
    crate::engines::security::sanitize_zip_entry_name(name)
}

/// Return a `(compression, stored)` pairing helper for tests/UI.
pub fn compression_stored() -> Compression {
    Compression::Stored
}

#[cfg(test)]
mod tests {
    use super::*;
    use tempfile::tempdir;

    #[test]
    fn tar_roundtrip_and_safe_extract() {
        let src = tempdir().unwrap();
        fs::create_dir_all(src.path().join("sub")).unwrap();
        fs::write(src.path().join("hello.txt"), b"hello archive").unwrap();
        fs::write(src.path().join("sub/data.bin"), [1u8, 2, 3, 4]).unwrap();
        let out = tempdir().unwrap();
        let tar = out.path().join("test.tar");
        create_archive_from_dir(ArchiveFormat::Tar, src.path(), &tar).unwrap();
        let listing = list_archive(&tar, 10_000_000).unwrap();
        assert_eq!(listing.format, ArchiveFormat::Tar);
        assert!(listing.entries.iter().any(|e| e.name == "hello.txt"));
        assert!(listing.entries.iter().any(|e| e.name == "sub/data.bin"));
        let dest = out.path().join("extract");
        extract_archive(&tar, &dest, 10_000_000).unwrap();
        assert_eq!(fs::read(dest.join("hello.txt")).unwrap(), b"hello archive");
        assert_eq!(fs::read(dest.join("sub/data.bin")).unwrap(), [1u8, 2, 3, 4]);

        let tgz = out.path().join("test.tar.gz");
        create_archive_from_dir(ArchiveFormat::TarGz, src.path(), &tgz).unwrap();
        assert_eq!(list_archive(&tgz, 10_000_000).unwrap().format, ArchiveFormat::TarGz);
        let dest2 = out.path().join("extract2");
        extract_archive(&tgz, &dest2, 10_000_000).unwrap();
        assert_eq!(fs::read(dest2.join("hello.txt")).unwrap(), b"hello archive");
    }

    #[test]
    fn gzip_roundtrip() {
        let gz = gzip_bytes(b"hello gzip").unwrap();
        assert_eq!(gunzip(&gz, 1024).unwrap(), b"hello gzip");
        assert!(gunzip(&gz, 3).is_err());
    }

    #[test]
    fn zip_edit_entries() {
        let dir = tempdir().unwrap();
        let zip = dir.path().join("a.zip");
        fs::write(&zip, write_zip(&[ZipWriteEntry::file("a.txt", b"one".to_vec()), ZipWriteEntry::file("b.txt", b"two".to_vec())], &[]).unwrap()).unwrap();
        let renamed = zip_rename_entry(&zip, "a.txt", "c.txt").unwrap();
        assert_eq!(ZipArchive::read(&renamed).unwrap().read_by_name("c.txt", None).unwrap(), b"one");
        let removed = zip_remove_entry(&zip, "b.txt").unwrap();
        assert!(ZipArchive::read(&removed).unwrap().find("b.txt").is_none());
        let upserted = zip_upsert_entry(&zip, "a.txt", b"updated").unwrap();
        assert_eq!(ZipArchive::read(&upserted).unwrap().read_by_name("a.txt", None).unwrap(), b"updated");
    }
}
