//! Pure filesystem backend for KS Files.
//!
//! This module intentionally has no Android or UI dependencies so that every
//! operation can be unit-tested on the host.

use std::fs::{self, File};
use std::io::Read;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::time::UNIX_EPOCH;

/// How entries are ordered inside a directory listing.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum SortKey {
    Name,
    Date,
    Size,
}

impl SortKey {
    /// Maps the integer values exposed to Slint (0 = name, 1 = date, 2 = size).
    pub fn from_index(index: i32) -> Self {
        match index {
            1 => SortKey::Date,
            2 => SortKey::Size,
            _ => SortKey::Name,
        }
    }

    pub fn index(self) -> i32 {
        match self {
            SortKey::Name => 0,
            SortKey::Date => 1,
            SortKey::Size => 2,
        }
    }
}

/// A single directory entry with the metadata needed by the UI.
#[derive(Clone, Debug)]
pub struct FileEntry {
    pub name: String,
    pub path: PathBuf,
    pub is_dir: bool,
    pub size: u64,
    /// Modification time as seconds since the Unix epoch.
    pub modified: Option<u64>,
}

impl FileEntry {
    pub fn size_text(&self) -> String {
        if self.is_dir {
            match count_children(&self.path) {
                Some(0) => "Empty".to_string(),
                Some(1) => "1 item".to_string(),
                Some(n) => format!("{n} items"),
                None => "—".to_string(),
            }
        } else {
            format_size(self.size)
        }
    }

    pub fn date_text(&self) -> String {
        self.modified.map(format_timestamp).unwrap_or_else(|| "Unknown date".to_string())
    }
}

/// Recursive contents summary for a folder, shown on the selected-item card.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct FolderSummary {
    pub folders: u64,
    pub files: u64,
    pub total_size: u64,
    /// False when the scan hit its entry budget or an unreadable subfolder.
    pub complete: bool,
}

const FOLDER_SUMMARY_BUDGET: usize = 20_000;
const FOLDER_SUMMARY_MAX_DEPTH: usize = 32;

/// Summarizes a folder's contents. The traversal is bounded and parallel so
/// very large folders finish quickly without blocking the caller.
#[cfg_attr(not(test), allow(dead_code))]
pub fn folder_summary(dir: &Path) -> Option<FolderSummary> {
    folder_summary_cancellable(dir, &|| false)
}

/// Same as [`folder_summary`], but stops early when `cancelled` returns true.
/// Used by the UI so a stale action-sheet scan does not keep using storage I/O.
pub fn folder_summary_cancellable(
    dir: &Path,
    cancelled: &(dyn Fn() -> bool + Sync),
) -> Option<FolderSummary> {
    if !fs::metadata(dir).ok()?.is_dir() {
        return None;
    }
    let mut summary = FolderSummary { complete: true, ..Default::default() };
    let budget = AtomicUsize::new(FOLDER_SUMMARY_BUDGET);
    let Ok(reader) = fs::read_dir(dir) else {
        return Some(FolderSummary { complete: false, ..Default::default() });
    };

    let mut subdirs: Vec<PathBuf> = Vec::new();
    for item in reader.flatten() {
        if cancelled() {
            summary.complete = false;
            return Some(summary);
        }
        if !take_summary_budget(&budget) {
            summary.complete = false;
            break;
        }
        let Ok(file_type) = item.file_type() else {
            continue;
        };
        if file_type.is_symlink() {
            summary.files = summary.files.saturating_add(1);
        } else if file_type.is_dir() {
            summary.folders = summary.folders.saturating_add(1);
            subdirs.push(item.path());
        } else {
            summary.files = summary.files.saturating_add(1);
            if let Ok(meta) = item.metadata() {
                summary.total_size = summary.total_size.saturating_add(meta.len());
            }
        }
    }

    if subdirs.is_empty() || budget.load(Ordering::Relaxed) == 0 {
        if budget.load(Ordering::Relaxed) == 0 {
            summary.complete = false;
        }
        return Some(summary);
    }

    let workers = subdirs.len().min(8);
    let mut chunks: Vec<Vec<PathBuf>> = (0..workers).map(|_| Vec::new()).collect();
    for (index, subdir) in subdirs.into_iter().enumerate() {
        chunks[index % workers].push(subdir);
    }
    let partial = std::thread::scope(|scope| {
        let handles: Vec<_> = chunks
            .into_iter()
            .filter(|chunk| !chunk.is_empty())
            .map(|chunk| {
                let budget = &budget;
                scope.spawn(move || {
                    let mut local = FolderSummary { complete: true, ..Default::default() };
                    for subdir in chunk {
                        scan_folder_contents(&subdir, &mut local, budget, cancelled);
                        if cancelled() || budget.load(Ordering::Relaxed) == 0 {
                            break;
                        }
                    }
                    local
                })
            })
            .collect();
        handles.into_iter().filter_map(|handle| handle.join().ok()).collect::<Vec<_>>()
    });

    for part in partial {
        summary.folders = summary.folders.saturating_add(part.folders);
        summary.files = summary.files.saturating_add(part.files);
        summary.total_size = summary.total_size.saturating_add(part.total_size);
        if !part.complete {
            summary.complete = false;
        }
    }
    if cancelled() {
        summary.complete = false;
    }
    Some(summary)
}

fn take_summary_budget(budget: &AtomicUsize) -> bool {
    budget
        .try_update(Ordering::Relaxed, Ordering::Relaxed, |value| value.checked_sub(1))
        .is_ok()
}

/// Iteratively scans the contents of one already-counted top-level folder.
fn scan_folder_contents(
    dir: &Path,
    summary: &mut FolderSummary,
    budget: &AtomicUsize,
    cancelled: &(dyn Fn() -> bool + Sync),
) {
    let mut stack: Vec<(PathBuf, usize)> = vec![(dir.to_path_buf(), 1)];
    while let Some((current, depth)) = stack.pop() {
        if cancelled() {
            summary.complete = false;
            return;
        }
        let Ok(reader) = fs::read_dir(&current) else {
            summary.complete = false;
            continue;
        };
        for item in reader.flatten() {
            if cancelled() {
                summary.complete = false;
                return;
            }
            if !take_summary_budget(budget) {
                summary.complete = false;
                return;
            }
            let Ok(file_type) = item.file_type() else {
                continue;
            };
            if file_type.is_symlink() {
                summary.files = summary.files.saturating_add(1);
            } else if file_type.is_dir() {
                summary.folders = summary.folders.saturating_add(1);
                if depth >= FOLDER_SUMMARY_MAX_DEPTH {
                    summary.complete = false;
                } else {
                    stack.push((item.path(), depth + 1));
                }
            } else {
                summary.files = summary.files.saturating_add(1);
                if let Ok(meta) = item.metadata() {
                    summary.total_size = summary.total_size.saturating_add(meta.len());
                }
            }
        }
    }
}

/// Reads the pixel dimensions of common image formats from the file header.
pub fn image_dimensions(path: &Path) -> Option<(u32, u32)> {
    let file = File::open(path).ok()?;
    let mut data = Vec::new();
    file.take(512 * 1024).read_to_end(&mut data).ok()?;
    parse_image_dimensions(&data)
}

fn parse_image_dimensions(data: &[u8]) -> Option<(u32, u32)> {
    let be32 = |b: &[u8], i: usize| -> u32 {
        u32::from_be_bytes([b[i], b[i + 1], b[i + 2], b[i + 3]])
    };
    let le16 = |b: &[u8], i: usize| -> u32 { u16::from_le_bytes([b[i], b[i + 1]]) as u32 };
    let le24 = |b: &[u8], i: usize| -> u32 {
        b[i] as u32 | ((b[i + 1] as u32) << 8) | ((b[i + 2] as u32) << 16)
    };
    let le32 = |b: &[u8], i: usize| -> u32 {
        u32::from_le_bytes([b[i], b[i + 1], b[i + 2], b[i + 3]])
    };
    let valid = |w: u32, h: u32| if w > 0 && h > 0 { Some((w, h)) } else { None };

    if data.len() >= 24 && data[..8] == [0x89, b'P', b'N', b'G', 0x0D, 0x0A, 0x1A, 0x0A] {
        return valid(be32(data, 16), be32(data, 20));
    }
    if data.len() >= 10 && (&data[..6] == b"GIF87a" || &data[..6] == b"GIF89a") {
        return valid(le16(data, 6), le16(data, 8));
    }
    if data.len() >= 26 && data[0] == b'B' && data[1] == b'M' {
        let w = le32(data, 18) as i32;
        let h = le32(data, 22) as i32;
        if w > 0 && h != 0 {
            return Some((w as u32, h.unsigned_abs()));
        }
    }
    if data.len() >= 4 && data[0] == 0xFF && data[1] == 0xD8 {
        let mut i = 2usize;
        while i + 9 < data.len() {
            if data[i] != 0xFF {
                i += 1;
                continue;
            }
            let mut m = i + 1;
            while m < data.len() && data[m] == 0xFF {
                m += 1;
            }
            if m >= data.len() {
                break;
            }
            let marker = data[m];
            if marker == 0xD8 || marker == 0xD9 || (0xD0..=0xD7).contains(&marker) {
                i = m + 1;
                continue;
            }
            if marker == 0x01 {
                i = m + 1;
                continue;
            }
            if m + 2 >= data.len() {
                break;
            }
            let len = u16::from_be_bytes([data[m + 1], data[m + 2]]) as usize;
            if (0xC0..=0xCF).contains(&marker)
                && marker != 0xC4
                && marker != 0xC8
                && marker != 0xCC
                && m + 7 < data.len()
            {
                let h = u16::from_be_bytes([data[m + 4], data[m + 5]]) as u32;
                let w = u16::from_be_bytes([data[m + 6], data[m + 7]]) as u32;
                return valid(w, h);
            }
            if len < 2 {
                break;
            }
            i = m + 1 + len;
        }
    }
    if data.len() >= 30 && &data[..4] == b"RIFF" && &data[8..12] == b"WEBP" {
        match &data[12..16] {
            b"VP8 " => {
                if &data[23..26] == [0x9D, 0x01, 0x2A] {
                    let w = le16(data, 26) & 0x3FFF;
                    let h = le16(data, 28) & 0x3FFF;
                    return valid(w, h);
                }
            }
            b"VP8L" => {
                if data[20] == 0x2F {
                    let bits = le32(data, 21);
                    return valid((bits & 0x3FFF) + 1, ((bits >> 14) & 0x3FFF) + 1);
                }
            }
            b"VP8X" => {
                return valid(le24(data, 24) + 1, le24(data, 27) + 1);
            }
            _ => {}
        }
    }
    None
}

/// Storage usage numbers for the overview card.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct StorageStats {
    pub total: u64,
    pub used: u64,
    pub available: u64,
}

impl StorageStats {
    pub fn used_ratio(&self) -> f32 {
        if self.total == 0 {
            0.0
        } else {
            (self.used as f64 / self.total as f64).clamp(0.0, 1.0) as f32
        }
    }
}

/// What kind of built-in preview a file supports.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum PreviewKind {
    Text,
    Image,
    None,
}

/// Result of loading a text preview.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct TextPreview {
    pub text: String,
    pub truncated: bool,
}

pub const MAX_TEXT_PREVIEW_BYTES: u64 = 64 * 1024;
pub const MAX_EDITABLE_TEXT_BYTES: u64 = 2 * 1024 * 1024;

/// Original line-ending style of a text file. The editor works with `\n` and
/// restores this style when saving.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum LineEnding {
    Lf,
    Crlf,
    Cr,
}

impl LineEnding {
    pub fn detect(text: &str) -> Self {
        if text.contains("\r\n") {
            LineEnding::Crlf
        } else if text.contains('\r') {
            LineEnding::Cr
        } else {
            LineEnding::Lf
        }
    }
}

/// Full contents of a text file loaded for editing.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct EditableText {
    /// UTF-8 text normalized to `\n` line endings.
    pub text: String,
    pub has_bom: bool,
    pub line_ending: LineEnding,
}

/// Lists a directory. Entries that can no longer be stat'ed are skipped instead
/// of failing the whole listing (this happens for system folders with restricted
/// access on Android).
pub fn list_dir(dir: &Path, sort: SortKey) -> Result<Vec<FileEntry>, String> {
    let reader = fs::read_dir(dir).map_err(|e| io_error("open", dir, &e))?;
    let mut entries = Vec::new();

    for item in reader.flatten() {
        let name = item.file_name().to_string_lossy().into_owned();
        if name.is_empty() {
            continue;
        }
        let path = item.path();
        // Follow symlinks first, fall back to the link itself for broken links.
        let meta = item.metadata().or_else(|_| fs::symlink_metadata(&path));
        let (is_dir, size, modified) = match meta {
            Ok(m) => {
                let is_dir = m.is_dir();
                let size = if is_dir { 0 } else { m.len() };
                let modified = m.modified().ok().and_then(system_time_to_secs);
                (is_dir, size, modified)
            }
            Err(_) => (false, 0, None),
        };
        entries.push(FileEntry { name, path, is_dir, size, modified });
    }

    sort_entries(&mut entries, sort);
    Ok(entries)
}

pub fn sort_entries(entries: &mut [FileEntry], sort: SortKey) {
    entries.sort_by(|a, b| {
        if a.is_dir != b.is_dir {
            // Folders always come first.
            return if a.is_dir { std::cmp::Ordering::Less } else { std::cmp::Ordering::Greater };
        }
        if a.is_dir {
            // Folders stay alphabetical in every sort mode.
            return cmp_name(&a.name, &b.name);
        }
        let primary = match sort {
            SortKey::Name => cmp_name(&a.name, &b.name),
            SortKey::Date => b
                .modified
                .unwrap_or(0)
                .cmp(&a.modified.unwrap_or(0))
                .then_with(|| cmp_name(&a.name, &b.name)),
            SortKey::Size => b.size.cmp(&a.size).then_with(|| cmp_name(&a.name, &b.name)),
        };
        primary
    });
}

fn cmp_name(a: &str, b: &str) -> std::cmp::Ordering {
    a.to_lowercase().cmp(&b.to_lowercase()).then_with(|| a.cmp(b))
}

fn system_time_to_secs(t: std::time::SystemTime) -> Option<u64> {
    t.duration_since(UNIX_EPOCH).ok().map(|d| d.as_secs())
}

/// Checks a user supplied name before it is used to create or rename an entry.
pub fn validate_name(name: &str) -> Result<&str, String> {
    let trimmed = name.trim();
    if trimmed.is_empty() {
        return Err("Name can't be empty".to_string());
    }
    if trimmed == "." || trimmed == ".." {
        return Err("That name is reserved".to_string());
    }
    if trimmed.contains('/') {
        return Err("Name can't contain '/'".to_string());
    }
    if trimmed.contains('\0') {
        return Err("Name contains invalid characters".to_string());
    }
    if trimmed.len() > 255 {
        return Err("Name is too long".to_string());
    }
    Ok(trimmed)
}

/// Renames a file or folder inside its current parent directory.
pub fn rename_entry(path: &Path, new_name: &str) -> Result<PathBuf, String> {
    let new_name = validate_name(new_name)?;
    let current_name = path
        .file_name()
        .map(|n| n.to_string_lossy().into_owned())
        .ok_or_else(|| "This item can't be renamed".to_string())?;
    if current_name == new_name {
        return Ok(path.to_path_buf());
    }
    let parent = path.parent().ok_or_else(|| "This item can't be renamed".to_string())?;
    let target = parent.join(new_name);
    if fs::symlink_metadata(&target).is_ok() {
        return Err("A file or folder with that name already exists".to_string());
    }
    fs::rename(path, &target).map_err(|e| io_error("rename", path, &e))?;
    Ok(target)
}

/// Deletes a file, symlink or folder (recursively for folders).
pub fn delete_entry(path: &Path) -> Result<(), String> {
    let meta = fs::symlink_metadata(path).map_err(|e| io_error("delete", path, &e))?;
    if !meta.is_dir() || meta.file_type().is_symlink() {
        return fs::remove_file(path).map_err(|e| io_error("delete", path, &e));
    }

    // Walk the tree iteratively, deleting files as we encounter them and
    // removing each directory after its children. This avoids recursion depth
    // limits on deeply nested folders and keeps UI callers off this slow path.
    let mut stack: Vec<(PathBuf, Option<fs::ReadDir>)> = vec![(path.to_path_buf(), None)];
    let mut first_error: Option<String> = None;
    let mut record = |target: &Path, err: &std::io::Error| {
        if first_error.is_none() && err.kind() != std::io::ErrorKind::NotFound {
            first_error = Some(io_error("delete", target, err));
        }
    };

    loop {
        let Some(top) = stack.len().checked_sub(1) else {
            break;
        };
        let current = stack[top].0.clone();

        if stack[top].1.is_none() {
            match fs::read_dir(&current) {
                Ok(reader) => stack[top].1 = Some(reader),
                Err(err) => {
                    record(&current, &err);
                    stack.pop();
                    if let Err(err) = fs::remove_dir(&current) {
                        record(&current, &err);
                    }
                }
            }
            continue;
        }

        let next = match stack[top].1.as_mut().expect("reader present").next() {
            Some(Ok(entry)) => {
                let child = entry.path();
                let kind = entry.file_type();
                Some(Ok((child, kind)))
            }
            Some(Err(err)) => Some(Err(err)),
            None => None,
        };

        match next {
            Some(Ok((child, Ok(file_type))))
                if file_type.is_dir() && !file_type.is_symlink() =>
            {
                stack.push((child, None));
            }
            Some(Ok((child, Ok(_)))) => {
                if let Err(err) = fs::remove_file(&child) {
                    record(&child, &err);
                }
            }
            Some(Ok((child, Err(err)))) => record(&child, &err),
            Some(Err(err)) => record(&current, &err),
            None => {
                let (dir, _) = stack.pop().expect("directory frame present");
                if let Err(err) = fs::remove_dir(&dir) {
                    record(&dir, &err);
                }
            }
        }
    }

    match first_error {
        Some(err) => Err(err),
        None => Ok(()),
    }
}

/// Creates a new folder and returns its path.
pub fn create_folder(parent: &Path, name: &str) -> Result<PathBuf, String> {
    let name = validate_name(name)?;
    let target = parent.join(name);
    if fs::symlink_metadata(&target).is_ok() {
        return Err("A file or folder with that name already exists".to_string());
    }
    fs::create_dir(&target).map_err(|e| io_error("create folder", &target, &e))?;
    Ok(target)
}

/// Creates a new empty file and returns its path.
pub fn create_file(parent: &Path, name: &str) -> Result<PathBuf, String> {
    let name = validate_name(name)?;
    let target = parent.join(name);
    if fs::symlink_metadata(&target).is_ok() {
        return Err("A file or folder with that name already exists".to_string());
    }
    fs::OpenOptions::new()
        .write(true)
        .create_new(true)
        .open(&target)
        .map_err(|e| io_error("create file", &target, &e))?;
    Ok(target)
}

fn split_file_extension(name: &str) -> (&str, &str) {
    match name.rfind('.') {
        Some(index) if index > 0 => (&name[..index], &name[index..]),
        _ => (name, ""),
    }
}

/// Returns a path in `dir` that does not exist yet. When `name` is already
/// taken, ` (1)`, ` (2)`, ... is inserted before the extension (or appended
/// for folders) so copy/paste and duplicate never overwrite existing files.
pub fn unique_path(dir: &Path, name: &str, is_dir: bool) -> PathBuf {
    let direct = dir.join(name);
    if fs::symlink_metadata(&direct).is_err() {
        return direct;
    }
    let (stem, extension) = if is_dir {
        (name, "")
    } else {
        split_file_extension(name)
    };
    for index in 1..10_000 {
        let candidate = format!("{stem} ({index}){extension}");
        let path = dir.join(candidate);
        if fs::symlink_metadata(&path).is_err() {
            return path;
        }
    }
    direct
}

fn copy_tree(src: &Path, dst: &Path, depth: usize) -> Result<(), String> {
    if depth > 64 {
        return Err("Folder is nested too deeply to copy".to_string());
    }
    let meta = fs::metadata(src).map_err(|e| io_error("copy", src, &e))?;
    if meta.is_dir() {
        fs::create_dir_all(dst).map_err(|e| io_error("copy", dst, &e))?;
        let reader = fs::read_dir(src).map_err(|e| io_error("copy", src, &e))?;
        for item in reader {
            let item = item.map_err(|e| io_error("copy", src, &e))?;
            copy_tree(&item.path(), &dst.join(item.file_name()), depth + 1)?;
        }
        Ok(())
    } else {
        fs::copy(src, dst)
            .map(|_| ())
            .map_err(|e| io_error("copy", src, &e))
    }
}

/// Copies a file or folder into `dest_dir`, picking a unique name if needed.
pub fn copy_entry_to(src: &Path, dest_dir: &Path) -> Result<PathBuf, String> {
    let meta = fs::metadata(src).map_err(|e| io_error("copy", src, &e))?;
    let name = src
        .file_name()
        .map(|n| n.to_string_lossy().into_owned())
        .ok_or_else(|| "This item can't be copied".to_string())?;
    if !dest_dir.is_dir() {
        return Err("Destination folder doesn't exist".to_string());
    }
    let target = unique_path(dest_dir, &name, meta.is_dir());
    if meta.is_dir() && target.starts_with(src) {
        return Err("Can't copy a folder into itself".to_string());
    }
    copy_tree(src, &target, 0)?;
    Ok(target)
}

/// Moves a file or folder into `dest_dir`, avoiding overwrites. Uses rename
/// when possible and falls back to copy + delete across filesystems.
pub fn move_entry_to(src: &Path, dest_dir: &Path) -> Result<PathBuf, String> {
    let meta = fs::symlink_metadata(src).map_err(|e| io_error("move", src, &e))?;
    let is_dir = meta.is_dir();
    let name = src
        .file_name()
        .map(|n| n.to_string_lossy().into_owned())
        .ok_or_else(|| "This item can't be moved".to_string())?;
    if !dest_dir.is_dir() {
        return Err("Destination folder doesn't exist".to_string());
    }
    if src.parent() == Some(dest_dir) {
        return Ok(src.to_path_buf());
    }
    let target = unique_path(dest_dir, &name, is_dir);
    if is_dir && target.starts_with(src) {
        return Err("Can't move a folder into itself".to_string());
    }
    match fs::rename(src, &target) {
        Ok(()) => Ok(target),
        Err(_) => {
            copy_tree(src, &target, 0)?;
            if let Err(err) = delete_entry(src) {
                let _ = delete_entry(&target);
                return Err(err);
            }
            Ok(target)
        }
    }
}

/// Duplicates a file or folder next to itself using a unique name.
pub fn duplicate_entry(path: &Path) -> Result<PathBuf, String> {
    let parent = path
        .parent()
        .ok_or_else(|| "This item can't be duplicated".to_string())?;
    copy_entry_to(path, parent)
}

/// Picks a non-existing "New folder" style name for the create-folder dialog.
pub fn suggest_new_folder_name(parent: &Path) -> String {
    let base = "New folder";
    if fs::symlink_metadata(parent.join(base)).is_err() {
        return base.to_string();
    }
    for n in 2..10_000 {
        let candidate = format!("{base} ({n})");
        if fs::symlink_metadata(parent.join(&candidate)).is_err() {
            return candidate;
        }
    }
    base.to_string()
}

/// Counts direct children of a directory. Used for the Downloads card.
pub fn count_children(dir: &Path) -> Option<usize> {
    let reader = fs::read_dir(dir).ok()?;
    Some(reader.flatten().count())
}

/// Returns the badge text shown for a file type.
pub fn file_kind(name: &str, is_dir: bool) -> &'static str {
    if is_dir {
        return "DIR";
    }
    let ext = extension_lower(name);
    match ext.as_str() {
        "jpg" | "jpeg" | "jfif" | "png" | "gif" | "webp" | "bmp" | "heic" | "heif"
        | "avif" | "ico" | "svg" | "tif" | "tiff" => "IMG",
        "mp4" | "mkv" | "avi" | "mov" | "webm" | "3gp" | "3g2" | "m4v" | "flv"
        | "m2ts" | "wmv" | "mpg" | "mpeg" | "ogv" => "VID",
        "mp3" | "wav" | "flac" | "aac" | "ogg" | "m4a" | "m4b" | "opus" | "wma" | "amr"
        | "mid" | "midi" | "aif" | "aiff" | "mka" => "AUD",
        "pdf" => "PDF",
        "doc" | "docx" | "docm" | "dot" | "dotx" | "dotm" | "odt" | "odg" | "rtf" => "DOC",
        "xls" | "xlsx" | "xlsm" | "xlsb" | "ods" | "csv" | "tsv" => "XLS",
        "ppt" | "pptx" | "pptm" | "pps" | "ppsx" | "ppsm" | "potx" | "potm" | "odp" => "PPT",
        "txt" | "md" | "markdown" | "log" | "json" | "xml" | "ini" | "conf" | "cfg"
        | "properties" | "yml" | "yaml" | "toml" | "srt" => "TXT",
        "rs" | "py" | "js" | "mjs" | "ts" | "tsx" | "jsx" | "html" | "htm" | "css"
        | "scss" | "c" | "h" | "cpp" | "hpp" | "java" | "kt" | "kts" | "go" | "rb"
        | "php" | "sh" | "bash" => "CODE",
        "zip" | "rar" | "7z" | "tar" | "gz" | "bz2" | "bzip2" | "xz" | "tgz"
        | "tbz2" | "txz" | "iso" | "jar" => "ZIP",
        "apk" | "apks" | "apkx" | "xapk" | "apkm" => "APK",
        "epub" | "cbz" | "cbr" | "mobi" | "azw" | "azw3" | "prc" | "fb2" => "BOOK",
        "ttf" | "otf" | "ttc" | "woff" | "woff2" => "FONT",
        _ => "FILE",
    }
}

/// Whether the file name is handled by the built-in music player.
pub fn is_audio_file(name: &str) -> bool {
    file_kind(name, false) == "AUD"
}

/// A human-readable type label for the details dialog.
pub fn type_label(name: &str, is_dir: bool) -> String {
    if is_dir {
        return "Folder".to_string();
    }
    let label = match file_kind(name, false) {
        "IMG" => "Image",
        "VID" => "Video",
        "AUD" => "Audio",
        "PDF" => "PDF document",
        "DOC" => "Document",
        "XLS" => "Spreadsheet",
        "PPT" => "Presentation",
        "TXT" => "Text",
        "CODE" => "Code",
        "ZIP" => "Archive",
        "APK" => "Android app",
        "BOOK" => "E-book",
        "FONT" => "Font",
        _ => "Unknown",
    };
    let ext = extension_lower(name);
    if ext.is_empty() {
        label.to_string()
    } else {
        format!("{label} (.{ext})")
    }
}

/// Describes a file's type for the selected-item card, tailored to its format.
pub fn file_description(name: &str) -> String {
    let ext = extension_lower(name);
    let upper = ext.to_uppercase();
    match file_kind(name, false) {
        "IMG" => {
            if ext == "svg" {
                "SVG image".to_string()
            } else {
                format!("{upper} image")
            }
        }
        "VID" => format!("{upper} video"),
        "AUD" => format!("{upper} audio"),
        "PDF" => "PDF document".to_string(),
        "DOC" => match ext.as_str() {
            "doc" | "docx" => "Word document".to_string(),
            "odt" => "ODT document".to_string(),
            "rtf" => "RTF document".to_string(),
            _ => "Document".to_string(),
        },
        "XLS" => match ext.as_str() {
            "csv" => "CSV spreadsheet".to_string(),
            "tsv" => "TSV spreadsheet".to_string(),
            "ods" => "ODS spreadsheet".to_string(),
            _ => "Excel spreadsheet".to_string(),
        },
        "PPT" => match ext.as_str() {
            "ppt" | "pptx" => "PowerPoint presentation".to_string(),
            "odp" => "ODP presentation".to_string(),
            _ => "Presentation".to_string(),
        },
        "TXT" => match ext.as_str() {
            "txt" => "Plain text".to_string(),
            "md" | "markdown" => "Markdown document".to_string(),
            "json" => "JSON data".to_string(),
            "xml" => "XML document".to_string(),
            "log" => "Log text".to_string(),
            "srt" => "Subtitles".to_string(),
            "yml" | "yaml" => "YAML config".to_string(),
            "toml" => "TOML config".to_string(),
            "ini" | "conf" | "cfg" | "properties" => "Config text".to_string(),
            _ => "Text".to_string(),
        },
        "CODE" => match ext.as_str() {
            "rs" => "Rust source".to_string(),
            "py" => "Python script".to_string(),
            "js" | "mjs" | "jsx" => "JavaScript".to_string(),
            "ts" | "tsx" => "TypeScript".to_string(),
            "html" | "htm" => "HTML page".to_string(),
            "css" | "scss" => "Stylesheet".to_string(),
            "c" | "h" => "C source".to_string(),
            "cpp" | "hpp" => "C++ source".to_string(),
            "java" => "Java source".to_string(),
            "kt" | "kts" => "Kotlin source".to_string(),
            "go" => "Go source".to_string(),
            "rb" => "Ruby script".to_string(),
            "php" => "PHP script".to_string(),
            "sh" | "bash" => "Shell script".to_string(),
            _ => format!("{upper} source"),
        },
        "ZIP" => match ext.as_str() {
            "zip" => "ZIP archive".to_string(),
            "rar" => "RAR archive".to_string(),
            "7z" => "7Z archive".to_string(),
            "tar" => "TAR archive".to_string(),
            "gz" => "GZip archive".to_string(),
            "bz2" => "BZip2 archive".to_string(),
            "xz" => "XZ archive".to_string(),
            _ => "Archive".to_string(),
        },
        "APK" => "Android app".to_string(),
        "BOOK" => match ext.as_str() {
            "epub" => "EPUB e-book".to_string(),
            "cbz" | "cbr" => "Comic archive".to_string(),
            "mobi" | "azw" | "azw3" | "prc" => "Kindle e-book".to_string(),
            "fb2" => "FictionBook".to_string(),
            _ => "E-book".to_string(),
        },
        "FONT" => match ext.as_str() {
            "ttf" => "TrueType font".to_string(),
            "otf" => "OpenType font".to_string(),
            "ttc" => "Font collection".to_string(),
            "woff" => "WOFF font".to_string(),
            "woff2" => "WOFF2 font".to_string(),
            _ => "Font".to_string(),
        },
        _ => {
            if upper.is_empty() {
                "Unknown type".to_string()
            } else {
                format!("{upper} data")
            }
        }
    }
}

/// Picks the built-in preview a file supports.
pub fn preview_kind(name: &str) -> PreviewKind {
    let ext = extension_lower(name);
    match ext.as_str() {
        "png" | "jpg" | "jpeg" | "webp" | "bmp" | "gif" => PreviewKind::Image,
        "txt" | "md" | "markdown" | "log" | "json" | "xml" | "csv" | "tsv" | "ini" | "conf"
        | "cfg" | "properties" | "yml" | "yaml" | "toml" | "rs" | "py" | "js" | "mjs" | "ts"
        | "tsx" | "jsx" | "html" | "htm" | "css" | "scss" | "c" | "h" | "cpp" | "hpp" | "java"
        | "kt" | "kts" | "go" | "rb" | "php" | "sh" | "bash" | "svg" | "srt" => PreviewKind::Text,
        _ => {
            let lower = name.to_lowercase();
            if matches!(lower.as_str(), "makefile" | "dockerfile" | "license" | "readme") {
                PreviewKind::Text
            } else {
                PreviewKind::None
            }
        }
    }
}

/// Reads the start of a text file for the in-app viewer.
pub fn read_text_preview(path: &Path, max_bytes: u64) -> Result<TextPreview, String> {
    let file = File::open(path).map_err(|e| io_error("open", path, &e))?;
    let mut buffer = Vec::new();
    file.take(max_bytes + 1).read_to_end(&mut buffer).map_err(|e| io_error("read", path, &e))?;

    let truncated = buffer.len() as u64 > max_bytes;
    if truncated {
        buffer.truncate(max_bytes as usize);
        // Do not leave a torn UTF-8 sequence at the end.
        while !buffer.is_empty() && std::str::from_utf8(&buffer).is_err() {
            buffer.pop();
        }
    }

    if buffer.contains(&0) {
        return Err("This file looks like binary data and can't be previewed as text".to_string());
    }

    let mut text = String::from_utf8_lossy(&buffer).into_owned();
    if let Some(stripped) = text.strip_prefix('\u{feff}') {
        text = stripped.to_string();
    }
    Ok(TextPreview { text, truncated })
}

/// Whether a file of this name and size can be opened in the text editor.
pub fn is_text_editable(name: &str, size: u64) -> bool {
    matches!(preview_kind(name), PreviewKind::Text) && size <= MAX_EDITABLE_TEXT_BYTES
}

/// Loads a complete UTF-8 text file for editing. Binary data, invalid UTF-8
/// and files above `max_bytes` are rejected so saving can never corrupt or
/// silently replace parts of the original file.
pub fn read_text_file(path: &Path, max_bytes: u64) -> Result<EditableText, String> {
    let meta = fs::metadata(path).map_err(|e| io_error("open", path, &e))?;
    if meta.is_dir() {
        return Err("Folders can't be edited".to_string());
    }
    if meta.len() > max_bytes {
        return Err(format!(
            "File is too large to edit (limit {})",
            format_size(max_bytes)
        ));
    }
    let bytes = fs::read(path).map_err(|e| io_error("read", path, &e))?;
    if bytes.len() as u64 > max_bytes {
        return Err(format!(
            "File is too large to edit (limit {})",
            format_size(max_bytes)
        ));
    }
    let (has_bom, content) = if bytes.starts_with(&[0xEF, 0xBB, 0xBF]) {
        (true, &bytes[3..])
    } else {
        (false, &bytes[..])
    };
    if content.contains(&0) {
        return Err("Binary files can't be edited as text".to_string());
    }
    let decoded = std::str::from_utf8(content)
        .map_err(|_| "This file isn't UTF-8 text and can't be edited".to_string())?;
    Ok(EditableText {
        text: normalize_line_endings(decoded),
        has_bom,
        line_ending: LineEnding::detect(decoded),
    })
}

/// Saves editor text to a file, preserving the original UTF-8 BOM and
/// line-ending style. Creates the file when it does not exist yet (Save as).
pub fn write_text_file(
    path: &Path,
    text: &str,
    has_bom: bool,
    line_ending: LineEnding,
) -> Result<u64, String> {
    if let Ok(meta) = fs::metadata(path) {
        if meta.is_dir() {
            return Err("Folders can't be edited".to_string());
        }
    }
    let normalized = normalize_line_endings(text);
    let encoded = match line_ending {
        LineEnding::Lf => normalized,
        LineEnding::Crlf => normalized.replace('\n', "\r\n"),
        LineEnding::Cr => normalized.replace('\n', "\r"),
    };
    let mut bytes = Vec::with_capacity(encoded.len() + if has_bom { 3 } else { 0 });
    if has_bom {
        bytes.extend_from_slice(&[0xEF, 0xBB, 0xBF]);
    }
    bytes.extend_from_slice(encoded.as_bytes());
    fs::write(path, &bytes).map_err(|e| io_error("save", path, &e))?;
    Ok(bytes.len() as u64)
}

fn normalize_line_endings(text: &str) -> String {
    let mut result = String::with_capacity(text.len());
    let mut chars = text.chars().peekable();
    while let Some(ch) = chars.next() {
        if ch == '\r' {
            if chars.peek() == Some(&'\n') {
                chars.next();
            }
            result.push('\n');
        } else {
            result.push(ch);
        }
    }
    result
}

/// Maps a lower-case file extension to a MIME type understood by Android apps.
fn mime_for_extension(ext: &str) -> Option<&'static str> {
    Some(match ext {
        "jpg" | "jpeg" | "jfif" => "image/jpeg",
        "png" => "image/png",
        "gif" => "image/gif",
        "webp" => "image/webp",
        "bmp" => "image/bmp",
        "svg" => "image/svg+xml",
        "heic" => "image/heic",
        "heif" => "image/heif",
        "avif" => "image/avif",
        "ico" => "image/x-icon",
        "tif" | "tiff" => "image/tiff",
        "mp4" | "m4v" => "video/mp4",
        "m2ts" => "video/mp2t",
        "mkv" => "video/x-matroska",
        "webm" => "video/webm",
        "3gp" => "video/3gpp",
        "3g2" => "video/3gpp2",
        "avi" => "video/x-msvideo",
        "mov" => "video/quicktime",
        "flv" => "video/x-flv",
        "wmv" => "video/x-ms-wmv",
        "mpg" | "mpeg" => "video/mpeg",
        "ogv" => "video/ogg",
        "mp3" => "audio/mpeg",
        "wav" => "audio/wav",
        "flac" => "audio/flac",
        "aac" => "audio/aac",
        "ogg" | "opus" | "oga" => "audio/ogg",
        "m4a" | "m4b" => "audio/mp4",
        "wma" => "audio/x-ms-wma",
        "amr" => "audio/amr",
        "mid" | "midi" => "audio/midi",
        "aif" | "aiff" => "audio/aiff",
        "mka" => "audio/x-matroska",
        "pdf" => "application/pdf",
        "txt" | "log" | "ini" | "conf" | "cfg" | "properties" | "srt" => "text/plain",
        "md" | "markdown" => "text/markdown",
        "html" | "htm" => "text/html",
        "css" => "text/css",
        "csv" => "text/csv",
        "tsv" => "text/tab-separated-values",
        "json" => "application/json",
        "xml" => "text/xml",
        "zip" => "application/zip",
        "rar" => "application/vnd.rar",
        "7z" => "application/x-7z-compressed",
        "tar" => "application/x-tar",
        "gz" | "tgz" => "application/gzip",
        "bz2" | "bzip2" | "tbz2" => "application/x-bzip2",
        "xz" | "txz" => "application/x-xz",
        "iso" => "application/x-iso9660-image",
        "jar" => "application/java-archive",
        "apk" | "apks" | "apkx" | "xapk" | "apkm" => {
            "application/vnd.android.package-archive"
        }
        "doc" | "dot" => "application/msword",
        "docx" => "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "xls" => "application/vnd.ms-excel",
        "xlsx" => "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "ppt" | "pps" | "pot" => "application/vnd.ms-powerpoint",
        "pptx" | "ppsx" | "potx" => {
            "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        }
        "pptm" | "ppsm" | "potm" => {
            "application/vnd.ms-powerpoint.presentation.macroEnabled.12"
        }
        "docm" | "dotm" => "application/vnd.ms-word.document.macroEnabled.12",
        "dotx" => "application/vnd.openxmlformats-officedocument.wordprocessingml.template",
        "xlsm" => "application/vnd.ms-excel.sheet.macroEnabled.12",
        "xlsb" => "application/vnd.ms-excel.sheet.binary.macroEnabled.12",
        "odt" => "application/vnd.oasis.opendocument.text",
        "ods" => "application/vnd.oasis.opendocument.spreadsheet",
        "odp" => "application/vnd.oasis.opendocument.presentation",
        "odg" => "application/vnd.oasis.opendocument.graphics",
        "rtf" => "application/rtf",
        "epub" => "application/epub+zip",
        "cbz" => "application/vnd.comicbook+zip",
        "cbr" => "application/vnd.comicbook-rar",
        "mobi" | "azw" | "azw3" | "prc" => "application/x-mobipocket-ebook",
        "fb2" => "application/x-fictionbook+xml",
        "ttf" => "font/ttf",
        "otf" => "font/otf",
        "ttc" => "font/collection",
        "woff" => "font/woff",
        "woff2" => "font/woff2",
        "js" | "mjs" => "text/javascript",
        "rs" | "py" | "c" | "h" | "cpp" | "hpp" | "java" | "kt" | "kts" | "go" | "rb"
        | "php" | "sh" | "bash" | "ts" | "tsx" | "jsx" | "yml" | "yaml" | "toml"
        | "scss" => "text/plain",
        _ => return None,
    })
}

/// MIME type used when opening a file in another Android app, or `None` for an
/// unknown/unsupported file type. Known extensionless text files fall back to
/// `text/plain`.
pub fn open_mime_for_name(name: &str) -> Option<&'static str> {
    if let Some(mime) = mime_for_extension(&extension_lower(name)) {
        return Some(mime);
    }
    match preview_kind(name) {
        PreviewKind::Text => Some("text/plain"),
        PreviewKind::Image | PreviewKind::None => None,
    }
}

/// Maps common extensions to a MIME type for ACTION_VIEW / ACTION_SEND.
pub fn mime_for_name(name: &str) -> &'static str {
    open_mime_for_name(name).unwrap_or("application/octet-stream")
}

fn extension_lower(name: &str) -> String {
    Path::new(name)
        .extension()
        .and_then(|e| e.to_str())
        .map(|e| e.to_lowercase())
        .unwrap_or_default()
}

/// Human friendly file size (for example "2.4 MB").
pub fn format_size(bytes: u64) -> String {
    const UNITS: [&str; 5] = ["B", "KB", "MB", "GB", "TB"];
    if bytes < 1024 {
        return format!("{bytes} B");
    }
    let mut value = bytes as f64;
    let mut unit = 0usize;
    while value >= 1024.0 && unit < UNITS.len() - 1 {
        value /= 1024.0;
        unit += 1;
    }
    if value >= 100.0 {
        format!("{value:.0} {}", UNITS[unit])
    } else {
        format!("{value:.1} {}", UNITS[unit])
    }
}

/// Formats a Unix timestamp using the device's local timezone.
pub fn format_timestamp(secs: u64) -> String {
    #[cfg(unix)]
    {
        let time = secs as libc::time_t;
        let mut tm: libc::tm = unsafe { std::mem::zeroed() };
        let ok = unsafe { !libc::localtime_r(&time, &mut tm).is_null() };
        if ok {
            let mut buf = [0 as libc::c_char; 32];
            let fmt = b"%Y-%m-%d %H:%M\0";
            let len = unsafe {
                libc::strftime(
                    buf.as_mut_ptr(),
                    buf.len(),
                    fmt.as_ptr() as *const libc::c_char,
                    &tm,
                )
            };
            if len > 0 {
                let bytes: Vec<u8> = buf[..len].iter().map(|c| *c as u8).collect();
                return String::from_utf8_lossy(&bytes).into_owned();
            }
        }
    }
    format!("{secs}")
}

/// Reads filesystem usage of the volume that contains `path`.
pub fn storage_stats(path: &Path) -> Option<StorageStats> {
    #[cfg(unix)]
    {
        use std::ffi::CString;
        use std::os::unix::ffi::OsStrExt;
        let c_path = CString::new(path.as_os_str().as_bytes()).ok()?;
        let mut st: libc::statvfs = unsafe { std::mem::zeroed() };
        if unsafe { libc::statvfs(c_path.as_ptr(), &mut st) } != 0 {
            return None;
        }
        let frsize = st.f_frsize as u64;
        let total = (st.f_blocks as u64).saturating_mul(frsize);
        let free = (st.f_bfree as u64).saturating_mul(frsize);
        let available = (st.f_bavail as u64).saturating_mul(frsize);
        Some(StorageStats {
            total,
            used: total.saturating_sub(free),
            available,
        })
    }
    #[cfg(not(unix))]
    {
        let _ = path;
        None
    }
}

/// Total sizes of the media and file categories shown on the home screen.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct CategorySizes {
    pub images: u64,
    pub videos: u64,
    pub audio: u64,
    pub files: u64,
}

impl CategorySizes {
    pub fn total(&self) -> u64 {
        self.images
            .saturating_add(self.videos)
            .saturating_add(self.audio)
            .saturating_add(self.files)
    }
}

/// Finds files whose contents were modified recently, newest first.
/// Folders, hidden entries, symlinks and the app-data `Android` folder are
/// skipped. Used by the home Recent section so files downloaded or edited
/// outside the app also show up.
pub fn scan_recent_files(root: &Path, limit: usize) -> Vec<PathBuf> {
    if limit == 0 {
        return Vec::new();
    }
    let Ok(reader) = fs::read_dir(root) else {
        return Vec::new();
    };
    let mut candidates: Vec<(u64, PathBuf)> = Vec::new();
    let mut dirs = Vec::new();
    for item in reader.flatten() {
        let name = item.file_name();
        let name_text = name.to_string_lossy();
        if name_text.starts_with('.') {
            continue;
        }
        let Ok(file_type) = item.file_type() else {
            continue;
        };
        if file_type.is_symlink() {
            continue;
        }
        if file_type.is_dir() {
            if name_text.eq_ignore_ascii_case("Android") {
                continue;
            }
            dirs.push(item.path());
        } else if file_type.is_file() {
            if let Ok(meta) = item.metadata() {
                if let Some(time) = meta.modified().ok().and_then(system_time_to_secs) {
                    candidates.push((time, item.path()));
                }
            }
        }
    }

    if !dirs.is_empty() {
        let workers = dirs.len().min(8);
        let mut chunks: Vec<Vec<PathBuf>> = (0..workers).map(|_| Vec::new()).collect();
        for (index, dir) in dirs.into_iter().enumerate() {
            chunks[index % workers].push(dir);
        }
        let partial = std::thread::scope(|scope| {
            let handles: Vec<_> = chunks
                .into_iter()
                .filter(|chunk| !chunk.is_empty())
                .map(|chunk| {
                    scope.spawn(move || {
                        let mut local = Vec::new();
                        for dir in chunk {
                            local.extend(scan_recent_dir(&dir, limit));
                        }
                        local.sort_by(|a, b| b.0.cmp(&a.0).then_with(|| a.1.cmp(&b.1)));
                        local.truncate(limit);
                        local
                    })
                })
                .collect();
            handles
                .into_iter()
                .filter_map(|handle| handle.join().ok())
                .collect::<Vec<_>>()
        });
        for part in partial {
            candidates.extend(part);
        }
    }

    candidates.sort_by(|a, b| b.0.cmp(&a.0).then_with(|| a.1.cmp(&b.1)));
    candidates.truncate(limit);
    candidates.into_iter().map(|(_, path)| path).collect()
}

fn scan_recent_dir(dir: &Path, limit: usize) -> Vec<(u64, PathBuf)> {
    let mut results: Vec<(u64, PathBuf)> = Vec::new();
    let mut stack: Vec<(PathBuf, usize)> = vec![(dir.to_path_buf(), 0)];
    while let Some((current, depth)) = stack.pop() {
        if depth > 32 {
            continue;
        }
        let Ok(reader) = fs::read_dir(&current) else {
            continue;
        };
        for item in reader.flatten() {
            let name = item.file_name();
            let name_text = name.to_string_lossy();
            if name_text.starts_with('.') {
                continue;
            }
            let Ok(file_type) = item.file_type() else {
                continue;
            };
            if file_type.is_symlink() {
                continue;
            }
            if file_type.is_dir() {
                stack.push((item.path(), depth + 1));
            } else if file_type.is_file() {
                if let Ok(meta) = item.metadata() {
                    if let Some(time) = meta.modified().ok().and_then(system_time_to_secs) {
                        results.push((time, item.path()));
                    }
                }
            }
        }
    }
    results.sort_by(|a, b| b.0.cmp(&a.0).then_with(|| a.1.cmp(&b.1)));
    results.truncate(limit);
    results
}

/// Walks shared storage and sums file sizes for each category.
/// Unreadable entries and hidden folders are skipped. The `Android` folder is
/// skipped at the storage root because it mostly contains app data.
///
/// Top-level folders are scanned in parallel (up to 8 threads) because metadata
/// lookups on shared storage are latency-bound.
pub fn scan_category_sizes(root: &Path) -> CategorySizes {
    let mut sizes = CategorySizes::default();
    let Ok(reader) = fs::read_dir(root) else {
        return sizes;
    };
    let mut dirs = Vec::new();
    for item in reader.flatten() {
        let name = item.file_name();
        let name_text = name.to_string_lossy();
        if name_text.starts_with('.') {
            continue;
        }
        let Ok(file_type) = item.file_type() else {
            continue;
        };
        if file_type.is_symlink() {
            continue;
        }
        if file_type.is_dir() {
            if name_text.eq_ignore_ascii_case("Android") {
                continue;
            }
            dirs.push(item.path());
        } else if file_type.is_file() {
            if let Ok(meta) = item.metadata() {
                add_category_size(&name_text, meta.len(), &mut sizes);
            }
        }
    }
    if dirs.is_empty() {
        return sizes;
    }

    let workers = dirs.len().min(8);
    let mut chunks: Vec<Vec<PathBuf>> = (0..workers).map(|_| Vec::new()).collect();
    for (index, dir) in dirs.into_iter().enumerate() {
        chunks[index % workers].push(dir);
    }
    let partial = std::thread::scope(|scope| {
        let handles: Vec<_> = chunks
            .into_iter()
            .filter(|chunk| !chunk.is_empty())
            .map(|chunk| {
                scope.spawn(move || {
                    let mut local = CategorySizes::default();
                    for dir in chunk {
                        scan_category_dir(&dir, &mut local, 1);
                    }
                    local
                })
            })
            .collect();
        handles.into_iter().filter_map(|handle| handle.join().ok()).collect::<Vec<_>>()
    });
    for part in partial {
        sizes.images = sizes.images.saturating_add(part.images);
        sizes.videos = sizes.videos.saturating_add(part.videos);
        sizes.audio = sizes.audio.saturating_add(part.audio);
        sizes.files = sizes.files.saturating_add(part.files);
    }
    sizes
}

fn add_category_size(name: &str, len: u64, sizes: &mut CategorySizes) {
    let extension = extension_lower(name);
    match extension.as_str() {
        "jpg" | "jpeg" | "png" | "gif" | "webp" | "bmp" | "heic" | "heif" | "svg" | "ico"
        | "tif" | "tiff" => {
            sizes.images = sizes.images.saturating_add(len);
        }
        "mp4" | "mkv" | "mov" | "avi" | "webm" | "3gp" | "m4v" | "ts" | "flv" | "wmv"
        | "mpg" | "mpeg" => {
            sizes.videos = sizes.videos.saturating_add(len);
        }
        "mp3" | "wav" | "flac" | "aac" | "m4a" | "ogg" | "opus" | "wma" | "amr" | "mid"
        | "midi" => {
            sizes.audio = sizes.audio.saturating_add(len);
        }
        _ => {
            sizes.files = sizes.files.saturating_add(len);
        }
    }
}

fn scan_category_dir(dir: &Path, sizes: &mut CategorySizes, depth: usize) {
    if depth > 32 {
        return;
    }
    let Ok(reader) = fs::read_dir(dir) else {
        return;
    };
    for item in reader.flatten() {
        let name = item.file_name();
        let name_text = name.to_string_lossy();
        if name_text.starts_with('.') {
            continue;
        }
        let Ok(file_type) = item.file_type() else {
            continue;
        };
        if file_type.is_symlink() {
            continue;
        }
        if file_type.is_dir() {
            scan_category_dir(&item.path(), sizes, depth + 1);
        } else if file_type.is_file() {
            if let Ok(meta) = item.metadata() {
                add_category_size(&name_text, meta.len(), sizes);
            }
        }
    }
}

/// Turns an I/O error into a short, user-facing message.
fn io_error(action: &str, path: &Path, err: &std::io::Error) -> String {
    use std::io::ErrorKind;
    let name = path
        .file_name()
        .map(|n| n.to_string_lossy().into_owned())
        .unwrap_or_else(|| path.display().to_string());
    match err.kind() {
        ErrorKind::PermissionDenied => format!("Permission denied for \"{name}\""),
        ErrorKind::NotFound => format!("\"{name}\" no longer exists"),
        ErrorKind::AlreadyExists => "A file or folder with that name already exists".to_string(),
        ErrorKind::InvalidInput => "Invalid name".to_string(),
        ErrorKind::StorageFull => format!("Not enough storage to {action} \"{name}\""),
        _ => format!("Couldn't {action} \"{name}\": {err}"),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::time::{Duration, SystemTime};

    fn temp_dir(label: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!(
            "ks-files-test-{label}-{}-{}",
            std::process::id(),
            SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_nanos()
        ));
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    fn write_file(path: &Path, bytes: &[u8]) {
        fs::write(path, bytes).unwrap();
    }

    #[test]
    fn list_dir_puts_folders_first_and_sorts_files() {
        let dir = temp_dir("list");
        write_file(&dir.join("b.txt"), b"12345");
        write_file(&dir.join("A.txt"), b"1");
        write_file(&dir.join("c.log"), b"1234567890");
        fs::create_dir(dir.join("Zebra")).unwrap();
        fs::create_dir(dir.join("alpha")).unwrap();

        let entries = list_dir(&dir, SortKey::Name).unwrap();
        let names: Vec<&str> = entries.iter().map(|e| e.name.as_str()).collect();
        assert_eq!(names, vec!["alpha", "Zebra", "A.txt", "b.txt", "c.log"]);

        let entries = list_dir(&dir, SortKey::Size).unwrap();
        let names: Vec<&str> = entries.iter().map(|e| e.name.as_str()).collect();
        assert_eq!(names, vec!["alpha", "Zebra", "c.log", "b.txt", "A.txt"]);

        fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn list_dir_sorts_by_modification_date_descending() {
        let dir = temp_dir("dates");
        write_file(&dir.join("older.txt"), b"a");
        write_file(&dir.join("newer.txt"), b"b");
        let now = SystemTime::now();
        fs::File::options()
            .write(true)
            .open(dir.join("older.txt"))
            .unwrap()
            .set_modified(now - Duration::from_secs(3600))
            .unwrap();
        let entries = list_dir(&dir, SortKey::Date).unwrap();
        let names: Vec<&str> = entries.iter().map(|e| e.name.as_str()).collect();
        assert_eq!(names, vec!["newer.txt", "older.txt"]);
        fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn list_dir_missing_folder_is_an_error() {
        let err = list_dir(Path::new("/definitely/not/here/ks-files"), SortKey::Name).unwrap_err();
        assert!(!err.is_empty());
    }

    #[test]
    fn rename_and_conflict_detection() {
        let dir = temp_dir("rename");
        write_file(&dir.join("one.txt"), b"1");
        write_file(&dir.join("two.txt"), b"2");

        let renamed = rename_entry(&dir.join("one.txt"), "renamed.txt").unwrap();
        assert_eq!(renamed, dir.join("renamed.txt"));
        assert!(dir.join("renamed.txt").exists());
        assert!(!dir.join("one.txt").exists());

        let err = rename_entry(&dir.join("renamed.txt"), "two.txt").unwrap_err();
        assert!(err.contains("already exists"));

        // Renaming to the same name is a no-op success.
        assert_eq!(rename_entry(&dir.join("renamed.txt"), "renamed.txt").unwrap(), renamed);

        fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn create_folder_and_suggestions() {
        let dir = temp_dir("create");
        assert_eq!(suggest_new_folder_name(&dir), "New folder");
        let created = create_folder(&dir, "New folder").unwrap();
        assert!(created.is_dir());
        assert_eq!(suggest_new_folder_name(&dir), "New folder (2)");
        create_folder(&dir, "New folder (2)").unwrap();
        assert_eq!(suggest_new_folder_name(&dir), "New folder (3)");
        assert!(create_folder(&dir, "New folder").is_err());
        fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn create_file_and_conflict_detection() {
        let dir = temp_dir("create-file");
        let created = create_file(&dir, "notes.txt").unwrap();
        assert!(created.is_file());
        assert_eq!(fs::metadata(&created).unwrap().len(), 0);
        assert!(create_file(&dir, "notes.txt").is_err());
        assert!(create_file(&dir, "folder/name.txt").is_err());
        assert!(create_file(&dir, "   ").is_err());
        fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn copy_move_and_duplicate_avoid_overwrites() {
        let dir = temp_dir("copy-move");
        let src_dir = dir.join("source");
        let dst_dir = dir.join("dest");
        fs::create_dir_all(src_dir.join("nested")).unwrap();
        fs::create_dir_all(&dst_dir).unwrap();
        write_file(&src_dir.join("photo.jpg"), b"first");
        write_file(&src_dir.join("nested/info.txt"), b"nested");
        write_file(&src_dir.join(".env"), b"secret");
        write_file(&dst_dir.join("photo.jpg"), b"existing");

        // Copy keeps existing files untouched and picks a unique name.
        let copied = copy_entry_to(&src_dir.join("photo.jpg"), &dst_dir).unwrap();
        assert_eq!(copied, dst_dir.join("photo (1).jpg"));
        assert_eq!(fs::read(dst_dir.join("photo.jpg")).unwrap(), b"existing");
        assert_eq!(fs::read(&copied).unwrap(), b"first");

        // Hidden files keep their dot prefix before the suffix.
        let hidden = copy_entry_to(&src_dir.join(".env"), &dst_dir).unwrap();
        assert_eq!(hidden, dst_dir.join(".env"));

        // Recursive folder copy includes nested contents.
        let copied_dir = copy_entry_to(&src_dir, &dst_dir).unwrap();
        assert_eq!(copied_dir, dst_dir.join("source"));
        assert_eq!(fs::read(copied_dir.join("nested/info.txt")).unwrap(), b"nested");

        // Copying a folder into itself is rejected.
        assert!(copy_entry_to(&src_dir, &src_dir.join("nested")).is_err());

        // Moving into another folder removes the source.
        let moved = move_entry_to(&copied, &dir).unwrap();
        assert_eq!(moved, dir.join("photo (1).jpg"));
        assert!(!copied.exists());

        // Moving inside the same folder is a no-op.
        assert_eq!(move_entry_to(&moved, &dir).unwrap(), moved);

        // Duplicate uses the same unique-name logic.
        let dup = duplicate_entry(&moved).unwrap();
        assert_eq!(dup, dir.join("photo (1) (1).jpg"));
        assert_eq!(fs::read(&dup).unwrap(), b"first");

        fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn editor_loads_and_saves_text_preserving_style() {
        let dir = temp_dir("editor");
        let crlf = dir.join("crlf.txt");
        write_file(&crlf, b"\xEF\xBB\xBFone\r\ntwo\r\n");
        let loaded = read_text_file(&crlf, MAX_EDITABLE_TEXT_BYTES).unwrap();
        assert_eq!(loaded.text, "one\ntwo\n");
        assert!(loaded.has_bom);
        assert_eq!(loaded.line_ending, LineEnding::Crlf);

        let saved = write_text_file(
            &crlf,
            "one\nchanged\n",
            loaded.has_bom,
            loaded.line_ending,
        )
        .unwrap();
        assert_eq!(saved, 3 + b"one\r\nchanged\r\n".len() as u64);
        assert_eq!(fs::read(&crlf).unwrap(), b"\xEF\xBB\xBFone\r\nchanged\r\n");

        // Save as can create a brand-new file.
        let fresh = dir.join("fresh.txt");
        write_text_file(&fresh, "hello\nworld", false, LineEnding::Lf).unwrap();
        assert_eq!(fs::read_to_string(&fresh).unwrap(), "hello\nworld");

        // Binary, invalid UTF-8 and oversized files are rejected.
        let binary = dir.join("binary.txt");
        write_file(&binary, &[b'a', 0, b'b']);
        assert!(read_text_file(&binary, MAX_EDITABLE_TEXT_BYTES).is_err());
        let invalid = dir.join("invalid.txt");
        write_file(&invalid, &[0xff, 0xfe]);
        assert!(read_text_file(&invalid, MAX_EDITABLE_TEXT_BYTES).is_err());
        assert!(read_text_file(&fresh, 2).is_err());
        assert!(write_text_file(&dir, "x", false, LineEnding::Lf).is_err());

        assert!(is_text_editable("notes.txt", 10));
        assert!(!is_text_editable("notes.txt", MAX_EDITABLE_TEXT_BYTES + 1));
        assert!(!is_text_editable("photo.png", 10));
        fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn delete_removes_files_and_directories_recursively() {
        let dir = temp_dir("delete");
        write_file(&dir.join("file.txt"), b"x");
        let nested = dir.join("folder/inner");
        fs::create_dir_all(&nested).unwrap();
        write_file(&nested.join("deep.txt"), b"y");

        delete_entry(&dir.join("file.txt")).unwrap();
        assert!(!dir.join("file.txt").exists());

        delete_entry(&dir.join("folder")).unwrap();
        assert!(!dir.join("folder").exists());
        fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn delete_handles_large_nested_trees() {
        let dir = temp_dir("delete-large");
        let mut current = dir.join("root");
        for depth in 0..80 {
            for index in 0..8 {
                let path = current.join(format!("file-{depth}-{index}.txt"));
                fs::create_dir_all(&current).unwrap();
                write_file(&path, b"data");
            }
            current = current.join("nested");
        }
        fs::create_dir_all(&current).unwrap();
        write_file(&current.join("deep.txt"), b"deep");

        delete_entry(&dir.join("root")).unwrap();
        assert!(!dir.join("root").exists());
        fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn validate_name_rules() {
        assert_eq!(validate_name("  hello.txt  ").unwrap(), "hello.txt");
        assert!(validate_name("").is_err());
        assert!(validate_name("   ").is_err());
        assert!(validate_name(".").is_err());
        assert!(validate_name("..").is_err());
        assert!(validate_name("a/b").is_err());
        assert!(validate_name(&"x".repeat(256)).is_err());
        assert!(validate_name("nul\0byte").is_err());
    }

    #[test]
    fn format_size_units() {
        assert_eq!(format_size(0), "0 B");
        assert_eq!(format_size(1023), "1023 B");
        assert_eq!(format_size(1024), "1.0 KB");
        assert_eq!(format_size(1536), "1.5 KB");
        assert_eq!(format_size(1024 * 1024 * 2 + 400 * 1024), "2.4 MB");
        assert_eq!(format_size(120 * 1024 * 1024), "120 MB");
        assert_eq!(format_size(1024u64.pow(4)), "1.0 TB");
    }

    #[test]
    fn file_kinds_and_mime_types() {
        assert_eq!(file_kind("DCIM", true), "DIR");
        assert_eq!(file_kind("photo.JPG", false), "IMG");
        assert_eq!(file_kind("song.mp3", false), "AUD");
        assert_eq!(file_kind("app.apk", false), "APK");
        assert!(is_audio_file("song.MP3"));
        assert!(is_audio_file("recording.m4a"));
        assert!(!is_audio_file("song.txt"));
        assert_eq!(file_kind("notes.txt", false), "TXT");
        assert_eq!(file_kind("Main.rs", false), "CODE");
        assert_eq!(file_kind("mystery.bin", false), "FILE");
        assert_eq!(mime_for_name("photo.jpeg"), "image/jpeg");
        assert_eq!(mime_for_name("doc.pdf"), "application/pdf");
        assert_eq!(mime_for_name("unknown.xyz"), "application/octet-stream");
        assert_eq!(
            open_mime_for_name("app.apk"),
            Some("application/vnd.android.package-archive")
        );
        assert_eq!(open_mime_for_name("movie.mp4"), Some("video/mp4"));
        assert_eq!(open_mime_for_name("archive.7z"), Some("application/x-7z-compressed"));
        assert_eq!(open_mime_for_name("Makefile"), Some("text/plain"));
        assert_eq!(open_mime_for_name("unknown.xyz"), None);
        assert_eq!(open_mime_for_name("binary.bin"), None);
    }

    #[test]
    fn file_descriptions_are_type_specific() {
        assert_eq!(file_description("photo.jpg"), "JPG image");
        assert_eq!(file_description("clip.mp4"), "MP4 video");
        assert_eq!(file_description("song.mp3"), "MP3 audio");
        assert_eq!(file_description("paper.pdf"), "PDF document");
        assert_eq!(file_description("report.xlsx"), "Excel spreadsheet");
        assert_eq!(file_description("notes.txt"), "Plain text");
        assert_eq!(file_description("Main.rs"), "Rust source");
        assert_eq!(file_description("bundle.zip"), "ZIP archive");
        assert_eq!(file_description("app.apk"), "Android app");
        assert_eq!(file_description("mystery.bin"), "BIN data");
    }

    #[test]
    fn folder_summary_counts_recursively() {
        let dir = temp_dir("summary");
        fs::create_dir_all(dir.join("a/b")).unwrap();
        write_file(&dir.join("one.txt"), b"12345");
        write_file(&dir.join("a/two.txt"), b"123");
        write_file(&dir.join("a/b/three.txt"), b"12");

        let summary = folder_summary(&dir).unwrap();
        assert_eq!(summary.folders, 2);
        assert_eq!(summary.files, 3);
        assert_eq!(summary.total_size, 10);
        assert!(summary.complete);
        fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn image_dimensions_reads_png_gif_bmp_jpeg() {
        // Minimal PNG header: signature + IHDR chunk with 640x480.
        let mut png = vec![0x89, b'P', b'N', b'G', 0x0D, 0x0A, 0x1A, 0x0A];
        png.extend_from_slice(&[0, 0, 0, 13, b'I', b'H', b'D', b'R']);
        png.extend_from_slice(&640u32.to_be_bytes());
        png.extend_from_slice(&480u32.to_be_bytes());
        assert_eq!(parse_image_dimensions(&png), Some((640, 480)));

        let mut gif = b"GIF89a".to_vec();
        gif.extend_from_slice(&320u16.to_le_bytes());
        gif.extend_from_slice(&200u16.to_le_bytes());
        assert_eq!(parse_image_dimensions(&gif), Some((320, 200)));

        let mut bmp = vec![0u8; 26];
        bmp[0] = b'B';
        bmp[1] = b'M';
        bmp[18..22].copy_from_slice(&1024i32.to_le_bytes());
        bmp[22..26].copy_from_slice(&768i32.to_le_bytes());
        assert_eq!(parse_image_dimensions(&bmp), Some((1024, 768)));

        // JPEG with SOF0 marker carrying 800x600.
        let jpeg = vec![
            0xFF, 0xD8, 0xFF, 0xC0, 0x00, 0x11, 0x08, 0x02, 0x58, 0x03, 0x20, 0x00, 0x00,
        ];
        assert_eq!(parse_image_dimensions(&jpeg), Some((800, 600)));

        let dir = temp_dir("dims");
        let path = dir.join("pic.png");
        write_file(&path, &png);
        assert_eq!(image_dimensions(&path), Some((640, 480)));
        fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn preview_kinds() {
        assert_eq!(preview_kind("notes.txt"), PreviewKind::Text);
        assert_eq!(preview_kind("Main.rs"), PreviewKind::Text);
        assert_eq!(preview_kind("Makefile"), PreviewKind::Text);
        assert_eq!(preview_kind("picture.png"), PreviewKind::Image);
        assert_eq!(preview_kind("video.mp4"), PreviewKind::None);
        assert_eq!(preview_kind("archive.zip"), PreviewKind::None);
    }

    #[test]
    fn text_preview_truncates_and_rejects_binary() {
        let dir = temp_dir("preview");
        let long = dir.join("long.txt");
        write_file(&long, &vec![b'a'; 50]);
        let preview = read_text_preview(&long, 20).unwrap();
        assert!(preview.truncated);
        assert_eq!(preview.text.len(), 20);

        let utf8 = dir.join("utf8.txt");
        write_file(&utf8, "héllo wörld".as_bytes());
        let preview = read_text_preview(&utf8, 100).unwrap();
        assert_eq!(preview.text, "héllo wörld");
        assert!(!preview.truncated);

        // Truncating in the middle of a multi-byte character must not break UTF-8.
        let preview = read_text_preview(&utf8, 2).unwrap();
        assert!(preview.truncated);
        assert_eq!(preview.text, "h");

        let binary = dir.join("data.bin");
        write_file(&binary, &[1, 2, 0, 4]);
        assert!(read_text_preview(&binary, 100).is_err());

        let bom = dir.join("bom.txt");
        write_file(&bom, "\u{feff}hello".as_bytes());
        assert_eq!(read_text_preview(&bom, 100).unwrap().text, "hello");

        fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn count_children_and_storage_stats() {
        let dir = temp_dir("count");
        assert_eq!(count_children(&dir), Some(0));
        write_file(&dir.join("a"), b"a");
        fs::create_dir(dir.join("sub")).unwrap();
        assert_eq!(count_children(&dir), Some(2));
        assert_eq!(count_children(&dir.join("missing")), None);

        let stats = storage_stats(&dir).unwrap();
        assert!(stats.total > 0);
        assert!(stats.used_ratio() >= 0.0 && stats.used_ratio() <= 1.0);
        fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn timestamp_format_has_expected_shape() {
        let formatted = format_timestamp(1_700_000_000);
        assert_eq!(formatted.len(), 16, "{formatted}");
        assert_eq!(&formatted[4..5], "-");
        assert_eq!(&formatted[13..14], ":");
    }

    #[test]
    fn sort_key_round_trip() {
        for key in [SortKey::Name, SortKey::Date, SortKey::Size] {
            assert_eq!(SortKey::from_index(key.index()), key);
        }
    }

    #[test]
    fn category_scan_sums_media_and_files() {
        let dir = temp_dir("categories");
        fs::create_dir_all(dir.join("DCIM/Camera")).unwrap();
        fs::create_dir_all(dir.join("Music")).unwrap();
        fs::create_dir_all(dir.join("Download")).unwrap();
        fs::create_dir_all(dir.join("Android/data")).unwrap();
        fs::create_dir_all(dir.join(".thumbnails")).unwrap();
        write_file(&dir.join("DCIM/Camera/a.jpg"), &vec![1u8; 100]);
        write_file(&dir.join("DCIM/Camera/b.MP4"), &vec![1u8; 300]);
        write_file(&dir.join("Music/song.mp3"), &vec![1u8; 50]);
        write_file(&dir.join("Download/doc.pdf"), &vec![1u8; 25]);
        write_file(&dir.join("Android/data/ignored.bin"), &vec![1u8; 999]);
        write_file(&dir.join(".thumbnails/ignored.png"), &vec![1u8; 999]);

        let sizes = scan_category_sizes(&dir);
        assert_eq!(
            sizes,
            CategorySizes { images: 100, videos: 300, audio: 50, files: 25 }
        );
        assert_eq!(sizes.total(), 475);
        fs::remove_dir_all(&dir).unwrap();
    }
}
