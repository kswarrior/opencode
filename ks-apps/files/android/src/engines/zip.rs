//! Original pure-Rust ZIP reader/writer used by the APK, archive, converter and
//! signing engines. Reads stored and deflated entries (including ZIP64 central
//! directories), verifies CRCs, writes aligned ZIPs and supports inserting an
//! APK Signing Block between the entries and the central directory.

use std::io::Read;

use flate2::Compression as FlateCompression;
use flate2::read::DeflateDecoder;
use flate2::write::DeflateEncoder;
use std::io::Write;

use crate::core::bytes::{Cursor, put_u16, put_u32, u32_at, u64_at};
use crate::core::error::{KsError, Result};
use crate::core::hash::crc32;
use crate::core::time::{now_unix, unix_to_dos};

pub const EOCD_SIG: u32 = 0x0605_4b50;
pub const CD_SIG: u32 = 0x0201_4b50;
pub const LOCAL_SIG: u32 = 0x0403_4b50;
pub const ZIP64_EOCD_SIG: u32 = 0x0606_4b50;
pub const ZIP64_LOCATOR_SIG: u32 = 0x0706_4b50;

pub const ZIP_FLAG_ENCRYPTED: u16 = 0x0001;
pub const ZIP_FLAG_DATA_DESCRIPTOR: u16 = 0x0008;
pub const ZIP_FLAG_UTF8: u16 = 0x0800;

pub const MAX_ENTRIES: usize = 200_000;
pub const MAX_NAME_LEN: usize = 4096;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Compression {
    Stored,
    Deflated,
}

impl Compression {
    pub fn name(self) -> &'static str {
        match self {
            Self::Stored => "Stored",
            Self::Deflated => "Deflate",
        }
    }

    pub fn method_id(self) -> u16 {
        match self {
            Self::Stored => 0,
            Self::Deflated => 8,
        }
    }
}

#[derive(Clone, Debug)]
pub struct ZipEntryMeta {
    pub index: usize,
    pub name: String,
    pub compression: u16,
    pub flags: u16,
    pub crc32: u32,
    pub compressed_size: u64,
    pub uncompressed_size: u64,
    pub local_header_offset: u64,
    pub external_attrs: u32,
    pub last_mod_time: u16,
    pub last_mod_date: u16,
    pub is_directory: bool,
    pub encrypted: bool,
    pub comment: String,
}

impl ZipEntryMeta {
    pub fn compression_name(&self) -> String {
        match self.compression {
            0 => "Stored".to_string(),
            8 => "Deflate".to_string(),
            other => format!("Method {other}"),
        }
    }

    pub fn is_compressed(&self) -> bool {
        self.compression != 0
    }
}

#[derive(Clone, Debug)]
pub struct EocdInfo {
    pub eocd_offset: usize,
    pub cd_offset: usize,
    pub cd_size: usize,
    pub entry_count: usize,
    pub comment: Vec<u8>,
}

/// Locate and parse the End Of Central Directory record.
pub fn find_eocd(data: &[u8]) -> Result<EocdInfo> {
    if data.len() < 22 {
        return Err(KsError::new("not a ZIP archive: file is too small"));
    }
    let max_back = data.len().min(22 + 0xffff);
    let start = data.len() - max_back;
    let mut found: Option<usize> = None;
    let mut i = data.len() - 22;
    loop {
        if u32_at(data, i).ok() == Some(EOCD_SIG) {
            let comment_len = u16::from_le_bytes([data[i + 20], data[i + 21]]) as usize;
            if i + 22 + comment_len == data.len() {
                found = Some(i);
                break;
            }
        }
        if i == start {
            break;
        }
        i -= 1;
    }
    let pos = found.ok_or_else(|| KsError::new("not a ZIP archive: end of central directory not found"))?;
    let mut cur = Cursor::at(data, pos + 4);
    let disk = cur.u16()?;
    let cd_disk = cur.u16()?;
    let entries_disk = cur.u16()?;
    let entries_total = cur.u16()?;
    let cd_size32 = cur.u32()?;
    let cd_offset32 = cur.u32()?;
    let comment_len = cur.u16()? as usize;
    let comment = data
        .get(pos + 22..pos + 22 + comment_len)
        .ok_or_else(|| KsError::new("truncated ZIP comment"))?
        .to_vec();

    if entries_total == 0xffff || entries_disk == 0xffff || cd_size32 == 0xffff_ffff || cd_offset32 == 0xffff_ffff {
        // ZIP64: locator sits immediately before the classic EOCD.
        if pos >= 20 && u32_at(data, pos - 20)? == ZIP64_LOCATOR_SIG {
            let z64_off = u64_at(data, pos - 20 + 8)? as usize;
            if u64_at(data, pos - 20 + 16)? > 0xffff {
                return Err(KsError::new("multi-disk ZIP archives are not supported"));
            }
            if z64_off + 56 > data.len() || u32_at(data, z64_off)? != ZIP64_EOCD_SIG {
                return Err(KsError::new("invalid ZIP64 end of central directory"));
            }
            let entries_disk64 = u64_at(data, z64_off + 24)?;
            let entries_total64 = u64_at(data, z64_off + 32)?;
            let cd_size64 = u64_at(data, z64_off + 40)?;
            let cd_offset64 = u64_at(data, z64_off + 48)?;
            let disk64 = u32_at(data, z64_off + 16)?;
            if disk64 != 0 {
                return Err(KsError::new("multi-disk ZIP archives are not supported"));
            }
            let entry_count = usize::try_from(entries_total64).map_err(|_| KsError::new("ZIP entry count too large"))?;
            let cd_offset = usize::try_from(cd_offset64).map_err(|_| KsError::new("ZIP central directory offset too large"))?;
            let cd_size = usize::try_from(cd_size64).map_err(|_| KsError::new("ZIP central directory size too large"))?;
            if entries_disk64 > 0xffff_ffff || entry_count > MAX_ENTRIES {
                return Err(KsError::new("ZIP contains too many entries"));
            }
            return Ok(EocdInfo {
                eocd_offset: pos,
                cd_offset,
                cd_size,
                entry_count,
                comment,
            });
        }
        return Err(KsError::new("ZIP64 archive is missing its end-of-central-directory locator"));
    }
    if disk != 0 || cd_disk != 0 {
        return Err(KsError::new("multi-disk ZIP archives are not supported"));
    }
    Ok(EocdInfo {
        eocd_offset: pos,
        cd_offset: cd_offset32 as usize,
        cd_size: cd_size32 as usize,
        entry_count: entries_total as usize,
        comment,
    })
}

/// Parsed view over a ZIP archive held in memory.
pub struct ZipArchive<'a> {
    data: &'a [u8],
    pub entries: Vec<ZipEntryMeta>,
    pub comment: String,
    pub comment_bytes: Vec<u8>,
    pub eocd: EocdInfo,
    source_is_apk_signable: bool,
}

impl<'a> ZipArchive<'a> {
    pub fn read(data: &'a [u8]) -> Result<Self> {
        let eocd = find_eocd(data)?;
        if eocd.entry_count > MAX_ENTRIES {
            return Err(KsError::new(format!("ZIP contains {} entries, above the {MAX_ENTRIES} safety limit", eocd.entry_count)));
        }
        let cd_end = eocd
            .cd_offset
            .checked_add(eocd.cd_size)
            .ok_or_else(|| KsError::new("central directory size overflow"))?;
        if cd_end > data.len() {
            return Err(KsError::new("ZIP central directory extends past end of file"));
        }
        let mut entries = Vec::with_capacity(eocd.entry_count);
        let mut cur = Cursor::at(data, eocd.cd_offset);
        for index in 0..eocd.entry_count {
            if cur.pos() + 46 > data.len() {
                return Err(KsError::new("truncated ZIP central directory"));
            }
            if cur.u32()? != CD_SIG {
                return Err(KsError::new(format!("bad central directory signature at entry {index}")));
            }
            let _version_made = cur.u16()?;
            let _version_needed = cur.u16()?;
            let flags = cur.u16()?;
            let method = cur.u16()?;
            let mod_time = cur.u16()?;
            let mod_date = cur.u16()?;
            let crc = cur.u32()?;
            let comp32 = cur.u32()?;
            let uncomp32 = cur.u32()?;
            let name_len = cur.u16()? as usize;
            let extra_len = cur.u16()? as usize;
            let comment_len = cur.u16()? as usize;
            let _disk_start = cur.u16()?;
            let _internal_attrs = cur.u16()?;
            let external_attrs = cur.u32()?;
            let local_offset32 = cur.u32()?;
            if name_len > MAX_NAME_LEN {
                return Err(KsError::new("ZIP entry name exceeds safety limit"));
            }
            let name_bytes = cur.take(name_len)?;
            let extra = cur.take(extra_len)?;
            let comment_bytes = cur.take(comment_len)?;

            let name = if flags & ZIP_FLAG_UTF8 != 0 {
                String::from_utf8_lossy(name_bytes).into_owned()
            } else {
                // Many legacy archives are ASCII or UTF-8 even without the UTF-8 flag.
                match std::str::from_utf8(name_bytes) {
                    Ok(s) => s.to_string(),
                    Err(_) => decode_cp437(name_bytes),
                }
            };
            let mut uncomp = uncomp32 as u64;
            let mut comp = comp32 as u64;
            let mut local_offset = local_offset32 as u64;
            let mut zip64_disk = 0u32;
            if uncomp32 == 0xffff_ffff || comp32 == 0xffff_ffff || local_offset32 == 0xffff_ffff {
                let mut ec = Cursor::new(extra);
                let mut resolved = false;
                while ec.remaining() >= 4 {
                    let id = ec.u16()?;
                    let len = ec.u16()? as usize;
                    if len > ec.remaining() {
                        break;
                    }
                    let block = ec.take(len)?;
                    if id == 0x0001 {
                        let mut z = Cursor::new(block);
                        if uncomp32 == 0xffff_ffff {
                            uncomp = z.u64()?;
                        }
                        if comp32 == 0xffff_ffff {
                            comp = z.u64()?;
                        }
                        if local_offset32 == 0xffff_ffff {
                            local_offset = z.u64()?;
                        }
                        if _disk_start == 0xffff && z.remaining() >= 4 {
                            zip64_disk = z.u32()?;
                        }
                        resolved = true;
                        break;
                    }
                }
                if !resolved {
                    return Err(KsError::new(format!("ZIP entry '{name}' is missing ZIP64 metadata")));
                }
            }
            if zip64_disk != 0 {
                return Err(KsError::new("multi-disk ZIP archives are not supported"));
            }
            let is_directory = name.ends_with('/') || (external_attrs & 0x10 != 0 && uncomp == 0);
            let encrypted = flags & ZIP_FLAG_ENCRYPTED != 0;
            entries.push(ZipEntryMeta {
                index,
                name,
                compression: method,
                flags,
                crc32: crc,
                compressed_size: comp,
                uncompressed_size: uncomp,
                local_header_offset: local_offset,
                external_attrs,
                last_mod_time: mod_time,
                last_mod_date: mod_date,
                is_directory,
                encrypted,
                comment: String::from_utf8_lossy(comment_bytes).into_owned(),
            });
        }

        // Sanity check local headers (magic) for each entry.
        for e in &entries {
            let off = usize::try_from(e.local_header_offset)
                .map_err(|_| KsError::new("ZIP local header offset too large"))?;
            if off + 30 > data.len() {
                return Err(KsError::new(format!("ZIP entry '{}' has out-of-range local header", e.name)));
            }
            if u32_at(data, off)? != LOCAL_SIG {
                return Err(KsError::new(format!("ZIP entry '{}' has an invalid local header", e.name)));
            }
        }

        // An APK Signing Block, if present, sits between the entries and the central directory.
        let mut source_is_apk_signable = false;
        if eocd.cd_offset >= 24 {
            let magic = &data[eocd.cd_offset - 16..eocd.cd_offset];
            if magic == b"APK Sig Block 42" {
                source_is_apk_signable = true;
            }
        }

        Ok(Self {
            data,
            entries,
            comment: String::from_utf8_lossy(&eocd.comment).into_owned(),
            comment_bytes: eocd.comment.clone(),
            eocd,
            source_is_apk_signable,
        })
    }

    pub fn has_signing_block(&self) -> bool {
        self.source_is_apk_signable
    }

    pub fn data(&self) -> &'a [u8] {
        self.data
    }

    pub fn find(&self, name: &str) -> Option<&ZipEntryMeta> {
        self.entries.iter().find(|e| e.name == name)
    }

    pub fn raw_compressed_range(&self, entry: &ZipEntryMeta) -> Result<(usize, usize)> {
        let off = usize::try_from(entry.local_header_offset)
            .map_err(|_| KsError::new("ZIP local header offset too large"))?;
        if off + 30 > self.data.len() {
            return Err(KsError::new("ZIP local header out of range"));
        }
        let name_len = u16::from_le_bytes([self.data[off + 26], self.data[off + 27]]) as usize;
        let extra_len = u16::from_le_bytes([self.data[off + 28], self.data[off + 29]]) as usize;
        let start = off
            .checked_add(30)
            .and_then(|v| v.checked_add(name_len))
            .and_then(|v| v.checked_add(extra_len))
            .ok_or_else(|| KsError::new("ZIP data offset overflow"))?;
        let csize = usize::try_from(entry.compressed_size)
            .map_err(|_| KsError::new("ZIP compressed size too large"))?;
        let end = start
            .checked_add(csize)
            .ok_or_else(|| KsError::new("ZIP data range overflow"))?;
        if end > self.data.len() {
            return Err(KsError::new(format!("ZIP entry '{}' data extends past end of file", entry.name)));
        }
        Ok((start, end))
    }

    pub fn read_entry(&self, entry: &ZipEntryMeta) -> Result<Vec<u8>> {
        self.read_entry_limited(entry, None)
    }

    pub fn read_entry_limited(&self, entry: &ZipEntryMeta, max_bytes: Option<usize>) -> Result<Vec<u8>> {
        if entry.encrypted {
            return Err(KsError::new(format!("ZIP entry '{}' is encrypted; encrypted ZIP archives are not supported", entry.name)));
        }
        if let Some(limit) = max_bytes {
            if entry.uncompressed_size > limit as u64 {
                return Err(KsError::new(format!(
                    "ZIP entry '{}' expands to {} bytes, above the {} byte limit",
                    entry.name, entry.uncompressed_size, limit
                )));
            }
        }
        let (start, end) = self.raw_compressed_range(entry)?;
        let raw = &self.data[start..end];
        let out = match entry.compression {
            0 => {
                if entry.compressed_size != entry.uncompressed_size {
                    return Err(KsError::new(format!("stored ZIP entry '{}' has mismatched sizes", entry.name)));
                }
                raw.to_vec()
            }
            8 => {
                let mut decoder = DeflateDecoder::new(raw);
                let mut out = Vec::with_capacity(entry.uncompressed_size.min(64 * 1024 * 1024) as usize);
                if let Some(limit) = max_bytes {
                    let mut lim = decoder.take(limit as u64 + 1);
                    lim.read_to_end(&mut out)?;
                } else {
                    decoder.read_to_end(&mut out)?;
                }
                out
            }
            other => {
                return Err(KsError::new(format!(
                    "ZIP entry '{}' uses unsupported compression method {other} (only Stored and Deflate are supported)",
                    entry.name
                )));
            }
        };
        if let Some(limit) = max_bytes {
            if out.len() > limit {
                return Err(KsError::new(format!("ZIP entry '{}' expands beyond the safety limit", entry.name)));
            }
        }
        if out.len() as u64 != entry.uncompressed_size {
            return Err(KsError::new(format!(
                "ZIP entry '{}' size mismatch: expected {} bytes, decoded {}",
                entry.name,
                entry.uncompressed_size,
                out.len()
            )));
        }
        let actual_crc = crc32(&out);
        if actual_crc != entry.crc32 {
            return Err(KsError::new(format!(
                "ZIP entry '{}' failed CRC32 check (expected {:08x}, got {:08x})",
                entry.name, entry.crc32, actual_crc
            )));
        }
        Ok(out)
    }

    pub fn read_by_name(&self, name: &str, max_bytes: Option<usize>) -> Result<Vec<u8>> {
        let entry = self
            .find(name)
            .ok_or_else(|| KsError::new(format!("entry not found in archive: {name}")))?;
        self.read_entry_limited(entry, max_bytes)
    }

    pub fn read_text(&self, name: &str, max_bytes: usize) -> Result<String> {
        let data = self.read_by_name(name, Some(max_bytes))?;
        Ok(String::from_utf8_lossy(&data).into_owned())
    }

    /// Extract every entry into `dest` using safe path handling (no traversal,
    /// no symlinks, bounded total output). Returns written file paths.
    pub fn extract_all(&self, dest: &std::path::Path, max_total: u64) -> Result<Vec<std::path::PathBuf>> {
        std::fs::create_dir_all(dest)?;
        let base = dest.canonicalize()?;
        let mut total: u64 = 0;
        let mut written = Vec::new();
        for entry in &self.entries {
            let safe_rel = crate::engines::security::sanitize_relative_path(&entry.name)?;
            if safe_rel.as_os_str().is_empty() {
                continue;
            }
            let target = base.join(&safe_rel);
            if entry.is_directory {
                std::fs::create_dir_all(&target)?;
                continue;
            }
            total = total
                .checked_add(entry.uncompressed_size)
                .ok_or_else(|| KsError::new("archive expanded size overflow"))?;
            if total > max_total {
                return Err(KsError::new(format!(
                    "archive expands beyond the {max_total} byte safety limit; extraction stopped"
                )));
            }
            let data = self.read_entry_limited(entry, Some(max_total as usize))?;
            if let Some(parent) = target.parent() {
                std::fs::create_dir_all(parent)?;
            }
            // Ensure the parent directory is still under the destination.
            let parent_canon = target
                .parent()
                .map(|p| p.canonicalize())
                .transpose()?
                .unwrap_or_else(|| base.clone());
            if !parent_canon.starts_with(&base) {
                return Err(KsError::new(format!("refusing to extract outside destination: {}", entry.name)));
            }
            std::fs::write(&target, &data)?;
            written.push(target);
        }
        Ok(written)
    }
}

fn decode_cp437(bytes: &[u8]) -> String {
    const HIGH: [char; 128] = [
        'Ç', 'ü', 'é', 'â', 'ä', 'à', 'å', 'ç', 'ê', 'ë', 'è', 'ï', 'î', 'ì', 'Ä', 'Å', 'É', 'æ', 'Æ', 'ô', 'ö', 'ò', 'û', 'ù', 'ÿ',
        'Ö', 'Ü', '¢', '£', '¥', '₧', 'ƒ', 'á', 'í', 'ó', 'ú', 'ñ', 'Ñ', 'ª', 'º', '¿', '⌐', '¬', '½', '¼', '¡', '«', '»', '░', '▒',
        '▓', '│', '┤', '╡', '╢', '╖', '╕', '╣', '║', '╗', '╝', '╜', '╛', '┐', '└', '┴', '┬', '├', '─', '┼', '╞', '╟', '╚', '╔', '╩',
        '╦', '╠', '═', '╬', '╧', '╨', '╤', '╥', '╙', '╘', '╒', '╓', '╫', '╪', '┘', '┌', '█', '▄', '▌', '▐', '▀', 'α', 'ß', 'Γ', 'π',
        'Σ', 'σ', 'µ', 'τ', 'Φ', 'Θ', 'Ω', 'δ', '∞', 'φ', 'ε', '∩', '≡', '±', '≥', '≤', '⌠', '⌡', '÷', '≈', '°', '∙', '·', '√', 'ⁿ', '²',
        '■', '\u{a0}',
    ];
    let mut out = String::with_capacity(bytes.len());
    for &b in bytes {
        if b < 0x80 {
            out.push(b as char);
        } else {
            out.push(HIGH[(b - 0x80) as usize]);
        }
    }
    out
}

/// One entry passed to the ZIP writer.
#[derive(Clone, Debug)]
pub struct ZipWriteEntry {
    pub name: String,
    pub data: Vec<u8>,
    /// None = automatic (deflate when smaller), Some(Stored/Deflated) = forced.
    pub compression: Option<Compression>,
    /// Data offset alignment in bytes (only applied to stored entries).
    pub align: u32,
    pub mod_time: Option<u16>,
    pub mod_date: Option<u16>,
    /// Unix permissions stored in the upper 16 bits of external attributes.
    pub unix_mode: Option<u32>,
}

impl ZipWriteEntry {
    pub fn file(name: impl Into<String>, data: Vec<u8>) -> Self {
        Self {
            name: name.into(),
            data,
            compression: None,
            align: 0,
            mod_time: None,
            mod_date: None,
            unix_mode: None,
        }
    }

    pub fn stored(name: impl Into<String>, data: Vec<u8>) -> Self {
        Self {
            name: name.into(),
            data,
            compression: Some(Compression::Stored),
            align: 0,
            mod_time: None,
            mod_date: None,
            unix_mode: None,
        }
    }

    pub fn with_align(mut self, align: u32) -> Self {
        self.align = align;
        self
    }
}

fn build_extra_for_alignment(local_offset: usize, base_len: usize, align: u32) -> Result<Vec<u8>> {
    if align <= 1 {
        return Ok(Vec::new());
    }
    let align = align as usize;
    let current = (local_offset + base_len) % align;
    let mut need = (align - current) % align;
    if need == 0 {
        return Ok(Vec::new());
    }
    if need < 4 {
        need += align;
    }
    if need > u16::MAX as usize {
        return Err(KsError::new("alignment padding exceeds ZIP extra field limit"));
    }
    let mut extra = Vec::with_capacity(need);
    put_u16(&mut extra, 0x0000);
    put_u16(&mut extra, (need - 4) as u16);
    extra.resize(need, 0);
    Ok(extra)
}

/// Build a ZIP archive from entries. Uses UTF-8 names, no data descriptors, and
/// optional per-entry alignment padding for stored entries.
pub fn write_zip(entries: &[ZipWriteEntry], comment: &[u8]) -> Result<Vec<u8>> {
    if entries.len() > 0xffff {
        return Err(KsError::new("too many entries for a non-ZIP64 archive (limit 65535)"));
    }
    if comment.len() > 0xffff {
        return Err(KsError::new("ZIP comment is too long"));
    }
    let now = now_unix();
    let (default_time, default_date) = unix_to_dos(now);
    let mut out: Vec<u8> = Vec::new();
    let mut central: Vec<u8> = Vec::new();
    let mut central_count: usize = 0;

    for (idx, entry) in entries.iter().enumerate() {
        if entry.name.is_empty() {
            return Err(KsError::new("ZIP entry name must not be empty"));
        }
        let is_dir = entry.name.ends_with('/');
        let crc = crc32(&entry.data);
        let (method, compressed): (Compression, Vec<u8>) = if is_dir || entry.data.is_empty() {
            (Compression::Stored, entry.data.clone())
        } else {
            match entry.compression {
                Some(Compression::Stored) => (Compression::Stored, entry.data.clone()),
                Some(Compression::Deflated) => {
                    let mut enc = DeflateEncoder::new(Vec::new(), FlateCompression::default());
                    enc.write_all(&entry.data)?;
                    let c = enc.finish()?;
                    if c.len() > u32::MAX as usize {
                        return Err(KsError::new("compressed entry exceeds 4 GiB; ZIP64 output is not supported"));
                    }
                    (Compression::Deflated, c)
                }
                None => {
                    let mut enc = DeflateEncoder::new(Vec::new(), FlateCompression::default());
                    enc.write_all(&entry.data)?;
                    let c = enc.finish()?;
                    if c.len() < entry.data.len() {
                        (Compression::Deflated, c)
                    } else {
                        (Compression::Stored, entry.data.clone())
                    }
                }
            }
        };
        let local_offset = out.len();
        if local_offset > u32::MAX as usize {
            return Err(KsError::new("archive exceeds 4 GiB; ZIP64 output is not supported"));
        }
        let name_bytes = entry.name.as_bytes();
        if name_bytes.len() > MAX_NAME_LEN {
            return Err(KsError::new("ZIP entry name too long"));
        }
        let align = if method == Compression::Stored { entry.align } else { 0 };
        let base_len = 30 + name_bytes.len();
        let extra = build_extra_for_alignment(local_offset, base_len, align)?;
        let mod_time = entry.mod_time.unwrap_or(default_time);
        let mod_date = entry.mod_date.unwrap_or(default_date);
        let flags = ZIP_FLAG_UTF8;
        let version_needed: u16 = if method == Compression::Deflated { 20 } else { 10 };

        // Local file header
        put_u32(&mut out, LOCAL_SIG);
        put_u16(&mut out, version_needed);
        put_u16(&mut out, flags);
        put_u16(&mut out, method.method_id());
        put_u16(&mut out, mod_time);
        put_u16(&mut out, mod_date);
        put_u32(&mut out, crc);
        put_u32(&mut out, compressed.len() as u32);
        put_u32(&mut out, entry.data.len() as u32);
        put_u16(&mut out, name_bytes.len() as u16);
        put_u16(&mut out, extra.len() as u16);
        out.extend_from_slice(name_bytes);
        out.extend_from_slice(&extra);
        if method == Compression::Stored && align > 1 && (out.len() % align as usize) != 0 {
            return Err(KsError::new("internal error: alignment padding calculation failed"));
        }
        let data_offset = out.len();
        out.extend_from_slice(&compressed);

        // Central directory record
        let unix_mode = entry.unix_mode.unwrap_or(if is_dir { 0o040755 } else { 0o100644 });
        let external_attrs = (unix_mode << 16) | if is_dir { 0x10 } else { 0 };
        put_u32(&mut central, CD_SIG);
        put_u16(&mut central, 0x031e); // made by: Unix, version 3.0
        put_u16(&mut central, version_needed);
        put_u16(&mut central, flags);
        put_u16(&mut central, method.method_id());
        put_u16(&mut central, mod_time);
        put_u16(&mut central, mod_date);
        put_u32(&mut central, crc);
        put_u32(&mut central, compressed.len() as u32);
        put_u32(&mut central, entry.data.len() as u32);
        put_u16(&mut central, name_bytes.len() as u16);
        put_u16(&mut central, 0);
        put_u16(&mut central, 0);
        put_u16(&mut central, 0);
        put_u16(&mut central, 0);
        put_u32(&mut central, external_attrs);
        put_u32(&mut central, local_offset as u32);
        central.extend_from_slice(name_bytes);
        central_count += 1;
        let _ = (idx, data_offset);
    }

    let cd_offset = out.len();
    if cd_offset > u32::MAX as usize || cd_offset + central.len() > u32::MAX as usize {
        return Err(KsError::new("archive exceeds 4 GiB; ZIP64 output is not supported"));
    }
    out.extend_from_slice(&central);
    put_u32(&mut out, EOCD_SIG);
    put_u16(&mut out, 0);
    put_u16(&mut out, 0);
    put_u16(&mut out, central_count as u16);
    put_u16(&mut out, central_count as u16);
    put_u32(&mut out, central.len() as u32);
    put_u32(&mut out, cd_offset as u32);
    put_u16(&mut out, comment.len() as u16);
    out.extend_from_slice(comment);
    Ok(out)
}

/// Insert an APK Signing Block just before the central directory and update the
/// EOCD's central-directory offset. The input must be a freshly written ZIP
/// without an existing signing block (or one whose block should be replaced).
pub fn insert_block_before_cd(zip: &[u8], block: &[u8]) -> Result<Vec<u8>> {
    let eocd = find_eocd(zip)?;
    if eocd.cd_offset < 22 || eocd.entry_count > 0xffff || eocd.cd_offset > u32::MAX as usize {
        return Err(KsError::new("unsupported ZIP layout for APK signing"));
    }
    let cd_and_eocd = &zip[eocd.cd_offset..eocd.eocd_offset];
    let new_cd_offset = eocd
        .cd_offset
        .checked_add(block.len())
        .ok_or_else(|| KsError::new("signing block offset overflow"))?;
    if new_cd_offset > u32::MAX as usize {
        return Err(KsError::new("signed APK would exceed 4 GiB"));
    }
    let entries_count = count_central_entries(zip, eocd.cd_offset, eocd.cd_size)?;
    if entries_count > 0xffff {
        return Err(KsError::new("too many entries for APK signing"));
    }
    let mut out = Vec::with_capacity(zip.len() + block.len());
    out.extend_from_slice(&zip[..eocd.cd_offset]);
    out.extend_from_slice(block);
    out.extend_from_slice(cd_and_eocd);
    put_u32(&mut out, EOCD_SIG);
    put_u16(&mut out, 0);
    put_u16(&mut out, 0);
    put_u16(&mut out, entries_count as u16);
    put_u16(&mut out, entries_count as u16);
    put_u32(&mut out, eocd.cd_size as u32);
    put_u32(&mut out, new_cd_offset as u32);
    put_u16(&mut out, eocd.comment.len() as u16);
    out.extend_from_slice(&eocd.comment);
    Ok(out)
}

fn count_central_entries(zip: &[u8], cd_offset: usize, cd_size: usize) -> Result<usize> {
    let mut cur = Cursor::at(zip, cd_offset);
    let end = cd_offset
        .checked_add(cd_size)
        .ok_or_else(|| KsError::new("central directory overflow"))?;
    let mut count = 0usize;
    while cur.pos() < end {
        if cur.u32()? != CD_SIG {
            return Err(KsError::new("corrupt central directory while preparing APK signature"));
        }
        cur.skip(4 + 4)?; // version made/needed
        cur.skip(4)?; // flags + method
        cur.skip(4)?; // time + date
        cur.skip(4)?; // crc
        cur.skip(4)?; // compressed size
        cur.skip(4)?; // uncompressed size
        let name_len = cur.u16()? as usize;
        let extra_len = cur.u16()? as usize;
        let comment_len = cur.u16()? as usize;
        cur.skip(2 + 2 + 4 + 4)?; // disk, internal, external, local offset
        cur.skip(name_len + extra_len + comment_len)?;
        count += 1;
    }
    Ok(count)
}

/// Find a stored/raw entry's local data range without decompressing.
pub fn zip_detect(data: &[u8]) -> bool {
    data.len() >= 22 && find_eocd(data).is_ok()
}

/// Return an empty ZIP archive (just EOCD).
pub fn empty_zip() -> Vec<u8> {
    let mut out = Vec::with_capacity(22);
    put_u32(&mut out, EOCD_SIG);
    put_u16(&mut out, 0);
    put_u16(&mut out, 0);
    put_u16(&mut out, 0);
    put_u16(&mut out, 0);
    put_u32(&mut out, 0);
    put_u32(&mut out, 0);
    put_u16(&mut out, 0);
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn roundtrip_zip_and_alignment() {
        let entries = vec![
            ZipWriteEntry::file("hello.txt", b"hello zip".to_vec()),
            ZipWriteEntry::stored("lib/arm64-v8a/libx.so", vec![7u8; 5000]).with_align(4096),
            ZipWriteEntry::file("empty/", Vec::new()),
        ];
        let bytes = write_zip(&entries, b"comment").unwrap();
        let archive = ZipArchive::read(&bytes).unwrap();
        assert_eq!(archive.entries.len(), 3);
        assert_eq!(archive.comment, "comment");
        assert_eq!(archive.read_by_name("hello.txt", None).unwrap(), b"hello zip");
        let so = archive.find("lib/arm64-v8a/libx.so").unwrap();
        let (start, _) = archive.raw_compressed_range(so).unwrap();
        assert_eq!(start % 4096, 0);
        assert_eq!(archive.read_entry(so).unwrap().len(), 5000);
        assert!(archive.find("empty/").unwrap().is_directory);
    }

    #[test]
    fn rejects_traversal_and_bad_zip() {
        assert!(ZipArchive::read(b"not a zip").is_err());
        let err = crate::engines::security::sanitize_relative_path("../evil.txt").unwrap_err();
        assert!(err.to_string().contains(".."));
    }

    #[test]
    fn block_insert_updates_cd_offset() {
        let bytes = write_zip(&[ZipWriteEntry::file("a.txt", b"abc".to_vec())], &[]).unwrap();
        let block = vec![0u8; 64];
        let signed = insert_block_before_cd(&bytes, &block).unwrap();
        let arch = ZipArchive::read(&signed).unwrap();
        assert_eq!(arch.read_by_name("a.txt", None).unwrap(), b"abc");
        assert_eq!(arch.eocd.cd_offset, find_eocd(&bytes).unwrap().cd_offset + 64);
    }
}
