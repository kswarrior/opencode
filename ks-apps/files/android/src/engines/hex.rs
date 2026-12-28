//! Windowed hexadecimal editor engine with 64-bit offsets, insert/delete,
//! overwrite, search/replace, undo/redo and safe temp-file saving with backup.
//!
//! Files are not loaded into memory. The document is a list of segments that
//! reference ranges of the original file or owned replacement bytes, so opening
//! a multi-gigabyte file is cheap and only modified bytes consume RAM.

use std::fs::{self, File, OpenOptions};
use std::io::{Read, Seek, SeekFrom, Write};
use std::path::{Path, PathBuf};

use crate::core::error::{KsError, Result};
use crate::core::time::now_unix_nanos;

const IO_CHUNK: usize = 64 * 1024;

#[derive(Clone, Debug)]
enum Segment {
    File { start: u64, len: u64 },
    Owned(Vec<u8>),
}

impl Segment {
    fn len(&self) -> u64 {
        match self {
            Segment::File { len, .. } => *len,
            Segment::Owned(v) => v.len() as u64,
        }
    }
}

#[derive(Clone, Debug)]
struct EditOp {
    at: u64,
    removed: Vec<u8>,
    inserted: Vec<u8>,
}

pub struct HexDocument {
    path: PathBuf,
    file: File,
    segments: Vec<Segment>,
    total: u64,
    undo: Vec<EditOp>,
    redo: Vec<EditOp>,
    dirty: bool,
}

impl HexDocument {
    pub fn open(path: &Path) -> Result<Self> {
        let file = File::open(path)?;
        let len = file.metadata()?.len();
        Ok(Self {
            path: path.to_path_buf(),
            file,
            segments: if len == 0 { Vec::new() } else { vec![Segment::File { start: 0, len }] },
            total: len,
            undo: Vec::new(),
            redo: Vec::new(),
            dirty: false,
        })
    }

    pub fn path(&self) -> &Path {
        &self.path
    }

    pub fn len(&self) -> u64 {
        self.total
    }

    pub fn is_empty(&self) -> bool {
        self.total == 0
    }

    pub fn is_dirty(&self) -> bool {
        self.dirty
    }

    pub fn can_undo(&self) -> bool {
        !self.undo.is_empty()
    }

    pub fn can_redo(&self) -> bool {
        !self.redo.is_empty()
    }

    fn read_file_range(&self, start: u64, len: usize) -> Result<Vec<u8>> {
        let mut buf = vec![0u8; len];
        let mut f = &self.file;
        f.seek(SeekFrom::Start(start))?;
        f.read_exact(&mut buf)?;
        Ok(buf)
    }

    fn read_raw(&self, offset: u64, len: usize) -> Result<Vec<u8>> {
        let end = offset
            .checked_add(len as u64)
            .ok_or_else(|| KsError::new("offset overflow"))?;
        if end > self.total {
            return Err(KsError::new("read past end of file"));
        }
        if len == 0 {
            return Ok(Vec::new());
        }
        let mut out = Vec::with_capacity(len);
        let mut pos = 0u64;
        for seg in &self.segments {
            let seg_len = seg.len();
            let seg_end = pos + seg_len;
            if seg_end <= offset {
                pos = seg_end;
                continue;
            }
            if pos >= end {
                break;
            }
            let take_start = offset.max(pos) - pos;
            let take_end = end.min(seg_end) - pos;
            let take_len = (take_end - take_start) as usize;
            match seg {
                Segment::File { start, .. } => {
                    let data = self.read_file_range(start + take_start, take_len)?;
                    out.extend_from_slice(&data);
                }
                Segment::Owned(v) => {
                    out.extend_from_slice(&v[take_start as usize..take_end as usize]);
                }
            }
            pos = seg_end;
        }
        if out.len() != len {
            return Err(KsError::new("internal hex segment inconsistency"));
        }
        Ok(out)
    }

    /// Read a window of bytes (bounded by EOF). Offset is absolute 64-bit.
    pub fn read(&self, offset: u64, len: usize) -> Result<Vec<u8>> {
        if offset >= self.total {
            return Ok(Vec::new());
        }
        let avail = (self.total - offset).min(len as u64) as usize;
        self.read_raw(offset, avail)
    }

    fn split_at(&mut self, pos: u64) {
        if pos > self.total {
            return;
        }
        let mut cursor = 0u64;
        for i in 0..self.segments.len() {
            let len = self.segments[i].len();
            if pos > cursor && pos < cursor + len {
                let inside = pos - cursor;
                let (left, right) = match &self.segments[i] {
                    Segment::File { start, len } => (
                        Segment::File { start: *start, len: inside },
                        Segment::File { start: *start + inside, len: *len - inside },
                    ),
                    Segment::Owned(v) => (
                        Segment::Owned(v[..inside as usize].to_vec()),
                        Segment::Owned(v[inside as usize..].to_vec()),
                    ),
                };
                self.segments[i] = left;
                self.segments.insert(i + 1, right);
                return;
            }
            cursor += len;
            if cursor >= pos {
                return;
            }
        }
    }

    fn merge_adjacent(&mut self) {
        let mut out: Vec<Segment> = Vec::with_capacity(self.segments.len());
        for seg in self.segments.drain(..) {
            if seg.len() == 0 {
                continue;
            }
            match (out.last_mut(), seg) {
                (Some(Segment::File { start: s1, len: l1 }), Segment::File { start: s2, len: l2 })
                    if *s1 + *l1 == s2 =>
                {
                    *l1 += l2;
                }
                (Some(Segment::Owned(a)), Segment::Owned(b)) => {
                    a.extend_from_slice(&b);
                }
                (_, seg) => out.push(seg),
            }
        }
        self.segments = out;
    }

    fn apply_replace(&mut self, at: u64, delete_len: usize, insert: &[u8]) -> Result<Vec<u8>> {
        let end = at
            .checked_add(delete_len as u64)
            .ok_or_else(|| KsError::new("edit range overflow"))?;
        if end > self.total {
            return Err(KsError::new("edit range extends past end of file"));
        }
        let removed = if delete_len > 0 { self.read_raw(at, delete_len)? } else { Vec::new() };
        self.split_at(at);
        self.split_at(end);
        let mut new_segments = Vec::new();
        let mut cursor = 0u64;
        let mut inserted_segment = false;
        let mut replaced = false;
        for seg in &self.segments {
            let seg_len = seg.len();
            let seg_start = cursor;
            let seg_end = cursor + seg_len;
            cursor = seg_end;
            if seg_end <= at {
                new_segments.push(seg.clone());
            } else if seg_start >= end {
                if !replaced {
                    if !insert.is_empty() {
                        new_segments.push(Segment::Owned(insert.to_vec()));
                    }
                    inserted_segment = true;
                    replaced = true;
                }
                new_segments.push(seg.clone());
            } else {
                // Overlapped segment boundaries were split exactly, so skip it.
                if !replaced && seg_start >= at {
                    if !insert.is_empty() {
                        new_segments.push(Segment::Owned(insert.to_vec()));
                    }
                    inserted_segment = true;
                    replaced = true;
                }
            }
        }
        if !inserted_segment && !insert.is_empty() {
            new_segments.push(Segment::Owned(insert.to_vec()));
        }
        self.segments = new_segments;
        self.total = self.total - delete_len as u64 + insert.len() as u64;
        self.merge_adjacent();
        Ok(removed)
    }

    fn record_and_apply(&mut self, at: u64, delete_len: usize, insert: &[u8]) -> Result<()> {
        let removed = self.apply_replace(at, delete_len, insert)?;
        self.undo.push(EditOp {
            at,
            removed,
            inserted: insert.to_vec(),
        });
        self.redo.clear();
        self.dirty = true;
        Ok(())
    }

    pub fn overwrite(&mut self, offset: u64, bytes: &[u8]) -> Result<()> {
        self.record_and_apply(offset, bytes.len(), bytes)
    }

    pub fn insert(&mut self, offset: u64, bytes: &[u8]) -> Result<()> {
        if offset > self.total {
            return Err(KsError::new("insert offset is past end of file"));
        }
        self.record_and_apply(offset, 0, bytes)
    }

    pub fn delete(&mut self, offset: u64, len: usize) -> Result<()> {
        self.record_and_apply(offset, len, &[])
    }

    pub fn undo(&mut self) -> Result<bool> {
        let Some(op) = self.undo.pop() else { return Ok(false) };
        self.apply_replace(op.at, op.inserted.len(), &op.removed)?;
        self.redo.push(op);
        self.dirty = true;
        Ok(true)
    }

    pub fn redo(&mut self) -> Result<bool> {
        let Some(op) = self.redo.pop() else { return Ok(false) };
        self.apply_replace(op.at, op.removed.len(), &op.inserted)?;
        self.undo.push(op);
        self.dirty = true;
        Ok(true)
    }

    /// Search for a byte pattern starting at `from` (inclusive). Returns the
    /// offset of the next occurrence, or None. Reads in bounded windows.
    pub fn find(&self, pattern: &[u8], from: u64, backwards: bool) -> Result<Option<u64>> {
        if pattern.is_empty() || pattern.len() as u64 > self.total {
            return Ok(None);
        }
        if !backwards {
            if from >= self.total {
                return Ok(None);
            }
            let overlap = pattern.len().saturating_sub(1);
            let mut pos = from;
            let mut carry = Vec::new();
            while pos < self.total {
                let want = IO_CHUNK.min((self.total - pos) as usize);
                let chunk = self.read_raw(pos, want)?;
                let mut window = Vec::with_capacity(carry.len() + chunk.len());
                window.extend_from_slice(&carry);
                window.extend_from_slice(&chunk);
                let base = pos - carry.len() as u64;
                if let Some(found) = find_subslice(&window, pattern) {
                    let abs = base + found as u64;
                    if abs >= from {
                        return Ok(Some(abs));
                    }
                }
                if chunk.len() <= overlap {
                    break;
                }
                carry = chunk[chunk.len() - overlap..].to_vec();
                pos += chunk.len() as u64 - overlap as u64;
            }
            Ok(None)
        } else {
            let start_limit = from.min(self.total.saturating_sub(pattern.len() as u64));
            let mut end = start_limit + pattern.len() as u64;
            while end >= pattern.len() as u64 {
                let begin = end.saturating_sub(IO_CHUNK as u64);
                let chunk = self.read_raw(begin, (end - begin) as usize)?;
                // Search from the end for the pattern whose start <= start_limit.
                let mut i = chunk.len();
                while i >= pattern.len() {
                    let s = i - pattern.len();
                    if &chunk[s..s + pattern.len()] == pattern {
                        let abs = begin + s as u64;
                        if abs <= start_limit {
                            return Ok(Some(abs));
                        }
                    }
                    i -= 1;
                }
                if begin == 0 {
                    break;
                }
                end = begin + pattern.len() as u64 - 1;
            }
            Ok(None)
        }
    }

    /// Replace all occurrences, recorded as separate undoable edits (callers
    /// should confirm destructive operations in the UI).
    pub fn replace_all(&mut self, pattern: &[u8], replacement: &[u8]) -> Result<usize> {
        if pattern.is_empty() {
            return Err(KsError::new("search pattern must not be empty"));
        }
        let mut positions = Vec::new();
        let mut from = 0u64;
        while let Some(pos) = self.find(pattern, from, false)? {
            positions.push(pos);
            from = pos + pattern.len() as u64;
        }
        let count = positions.len();
        // Apply from the end so earlier offsets remain valid for recording.
        for pos in positions.into_iter().rev() {
            self.record_and_apply(pos, pattern.len(), replacement)?;
        }
        Ok(count)
    }

    pub fn clear_history(&mut self) {
        self.undo.clear();
        self.redo.clear();
    }

    /// Save atomically: write to a temporary file in the destination folder,
    /// fsync, back up the previous file to `*.ksbak`, then rename into place.
    pub fn save(&self) -> Result<PathBuf> {
        self.save_as(&self.path)
    }

    pub fn save_as(&self, dest: &Path) -> Result<PathBuf> {
        let parent = dest.parent().unwrap_or_else(|| Path::new("."));
        fs::create_dir_all(parent)?;
        let file_name = dest
            .file_name()
            .map(|s| s.to_string_lossy().into_owned())
            .unwrap_or_else(|| "document.bin".into());
        let tmp = parent.join(format!(".{file_name}.{}.tmp", now_unix_nanos()));
        {
            let mut out = OpenOptions::new().write(true).create_new(true).open(&tmp)?;
            let mut pos = 0u64;
            for seg in &self.segments {
                match seg {
                    Segment::File { start, len } => {
                        let mut f = &self.file;
                        f.seek(SeekFrom::Start(*start))?;
                        let mut remaining = *len;
                        let mut buf = vec![0u8; IO_CHUNK];
                        while remaining > 0 {
                            let want = remaining.min(IO_CHUNK as u64) as usize;
                            f.read_exact(&mut buf[..want])?;
                            out.write_all(&buf[..want])?;
                            remaining -= want as u64;
                        }
                    }
                    Segment::Owned(v) => out.write_all(v)?,
                }
                pos += seg.len();
            }
            let _ = pos;
            out.sync_all()?;
        }
        // Backup existing destination.
        let mut backup: Option<PathBuf> = None;
        if dest.exists() {
            let bak = parent.join(format!("{file_name}.ksbak"));
            let bak = if bak.exists() {
                parent.join(format!("{file_name}.{}.ksbak", now_unix_nanos()))
            } else {
                bak
            };
            if let Err(e) = fs::copy(dest, &bak) {
                let _ = fs::remove_file(&tmp);
                return Err(KsError::new(format!("failed to create backup: {e}")));
            }
            backup = Some(bak);
        }
        if let Err(e) = fs::rename(&tmp, dest) {
            let _ = fs::remove_file(&tmp);
            return Err(KsError::new(format!("failed to replace destination: {e}")));
        }
        Ok(backup.unwrap_or_default())
    }
}

pub fn find_subslice(haystack: &[u8], needle: &[u8]) -> Option<usize> {
    if needle.is_empty() || needle.len() > haystack.len() {
        return None;
    }
    haystack.windows(needle.len()).position(|w| w == needle)
}

/// Format a line of bytes as `OFFSET  hex bytes  |ascii|`.
pub fn format_hex_line(offset: u64, bytes: &[u8]) -> (String, String, String) {
    let mut hex = String::with_capacity(bytes.len() * 3);
    for i in 0..16 {
        if i < bytes.len() {
            hex.push_str(&format!("{:02X} ", bytes[i]));
        } else {
            hex.push_str("   ");
        }
        if i == 7 {
            hex.push(' ');
        }
    }
    let mut ascii = String::with_capacity(16);
    for &b in bytes.iter().take(16) {
        if (0x20..0x7f).contains(&b) {
            ascii.push(b as char);
        } else {
            ascii.push('.');
        }
    }
    (format!("{offset:08X}"), hex, ascii)
}

pub fn parse_hex_bytes(text: &str) -> Result<Vec<u8>> {
    crate::core::encoding::hex_decode(text)
}

#[cfg(test)]
mod tests {
    use super::*;
    use tempfile::tempdir;

    fn make_doc(content: &[u8]) -> (tempfile::TempDir, HexDocument) {
        let dir = tempdir().unwrap();
        let path = dir.path().join("test.bin");
        fs::write(&path, content).unwrap();
        let doc = HexDocument::open(&path).unwrap();
        (dir, doc)
    }

    #[test]
    fn windowed_read_edit_undo_redo_save() {
        let (dir, mut doc) = make_doc(b"hello world");
        assert_eq!(doc.read(0, 5).unwrap(), b"hello");
        assert_eq!(doc.read(6, 100).unwrap(), b"world");
        doc.overwrite(0, b"HELLO").unwrap();
        doc.insert(5, b",").unwrap();
        doc.delete(5, 1).unwrap();
        assert_eq!(doc.read(0, 11).unwrap(), b"HELLO world");
        assert_eq!(doc.len(), 11);
        doc.undo().unwrap();
        assert_eq!(doc.read(0, 12).unwrap(), b"HELLO, world");
        doc.undo().unwrap();
        assert_eq!(doc.read(0, 11).unwrap(), b"HELLO world");
        doc.redo().unwrap();
        doc.redo().unwrap();
        assert_eq!(doc.read(0, 11).unwrap(), b"HELLO world");
        let bak = doc.save().unwrap();
        assert!(bak.exists());
        assert_eq!(fs::read(dir.path().join("test.bin")).unwrap(), b"HELLO world");
        assert_eq!(fs::read(&bak).unwrap(), b"hello world");
    }

    #[test]
    fn search_and_replace() {
        let (_dir, mut doc) = make_doc(b"abc abc abc");
        assert_eq!(doc.find(b"abc", 0, false).unwrap(), Some(0));
        assert_eq!(doc.find(b"abc", 1, false).unwrap(), Some(4));
        assert_eq!(doc.find(b"abc", 100, true).unwrap(), Some(8));
        assert_eq!(doc.replace_all(b"abc", b"XY").unwrap(), 3);
        assert_eq!(doc.read(0, 100).unwrap(), b"XY XY XY");
    }

    #[test]
    fn format_and_parse_hex() {
        let (off, hex, ascii) = format_hex_line(0x10, b"AB\x00");
        assert_eq!(off, "00000010");
        assert!(hex.starts_with("41 42 00"));
        assert_eq!(ascii, "AB.");
        assert_eq!(parse_hex_bytes("41 42 0a").unwrap(), b"AB\n");
    }
}
