//! Pure filesystem backend for KS Files.
//!
//! This module intentionally has no Android or UI dependencies so that every
//! operation can be unit-tested on the host.

use std::fs::{self, File};
use std::io::Read;
use std::path::{Path, PathBuf};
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
    let result = if meta.is_dir() && !meta.file_type().is_symlink() {
        fs::remove_dir_all(path)
    } else {
        fs::remove_file(path)
    };
    result.map_err(|e| io_error("delete", path, &e))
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
        "jpg" | "jpeg" | "png" | "gif" | "webp" | "bmp" | "heic" | "heif" | "ico" => "IMG",
        "mp4" | "mkv" | "avi" | "mov" | "webm" | "3gp" | "m4v" | "flv" | "m2ts" => "VID",
        "mp3" | "wav" | "flac" | "aac" | "ogg" | "m4a" | "opus" | "wma" => "AUD",
        "pdf" => "PDF",
        "doc" | "docx" | "odt" | "rtf" => "DOC",
        "xls" | "xlsx" | "ods" | "csv" | "tsv" => "XLS",
        "ppt" | "pptx" | "odp" => "PPT",
        "txt" | "md" | "markdown" | "log" | "json" | "xml" | "ini" | "conf" | "yml"
        | "yaml" | "toml" | "rs" | "py" | "js" | "ts" | "html" | "htm" | "css" | "c"
        | "h" | "cpp" | "hpp" | "java" | "kt" | "sh" | "svg" => "TXT",
        "zip" | "rar" | "7z" | "tar" | "gz" | "bz2" | "xz" => "ZIP",
        "apk" | "apks" => "APK",
        _ => "FILE",
    }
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
        "TXT" => "Text file",
        "ZIP" => "Archive",
        "APK" => "Android app",
        _ => "File",
    };
    let ext = extension_lower(name);
    if ext.is_empty() {
        label.to_string()
    } else {
        format!("{label} (.{ext})")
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

/// Maps common extensions to a MIME type for ACTION_VIEW / ACTION_SEND.
pub fn mime_for_name(name: &str) -> &'static str {
    match extension_lower(name).as_str() {
        "jpg" | "jpeg" => "image/jpeg",
        "png" => "image/png",
        "gif" => "image/gif",
        "webp" => "image/webp",
        "bmp" => "image/bmp",
        "svg" => "image/svg+xml",
        "heic" => "image/heic",
        "heif" => "image/heif",
        "mp4" | "m4v" => "video/mp4",
        "m2ts" => "video/mp2t",
        "mkv" => "video/x-matroska",
        "webm" => "video/webm",
        "3gp" => "video/3gpp",
        "avi" => "video/x-msvideo",
        "mov" => "video/quicktime",
        "mp3" => "audio/mpeg",
        "wav" => "audio/wav",
        "flac" => "audio/flac",
        "aac" => "audio/aac",
        "ogg" | "opus" => "audio/ogg",
        "m4a" => "audio/mp4",
        "pdf" => "application/pdf",
        "txt" | "log" | "ini" | "conf" | "cfg" | "properties" | "srt" => "text/plain",
        "md" | "markdown" => "text/markdown",
        "html" | "htm" => "text/html",
        "css" => "text/css",
        "csv" => "text/csv",
        "json" => "application/json",
        "xml" => "text/xml",
        "zip" => "application/zip",
        "rar" => "application/vnd.rar",
        "7z" => "application/x-7z-compressed",
        "tar" => "application/x-tar",
        "gz" => "application/gzip",
        "apk" => "application/vnd.android.package-archive",
        "doc" => "application/msword",
        "docx" => "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "xls" => "application/vnd.ms-excel",
        "xlsx" => "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "ppt" => "application/vnd.ms-powerpoint",
        "pptx" => "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "js" | "mjs" => "text/javascript",
        "rs" | "py" | "c" | "h" | "cpp" | "hpp" | "java" | "kt" | "sh" | "ts" | "tsx" | "jsx"
        | "yml" | "yaml" | "toml" | "scss" => "text/plain",
        _ => "application/octet-stream",
    }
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
        assert_eq!(file_kind("notes.txt", false), "TXT");
        assert_eq!(file_kind("mystery.bin", false), "FILE");
        assert_eq!(mime_for_name("photo.jpeg"), "image/jpeg");
        assert_eq!(mime_for_name("doc.pdf"), "application/pdf");
        assert_eq!(mime_for_name("unknown.xyz"), "application/octet-stream");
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
