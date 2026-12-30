//! Platform abstraction for KS Files.
//!
//! On Android this is backed by JNI calls into the Android framework; on other
//! platforms the filesystem backend can still be exercised against a local
//! folder (set `KS_FILES_ROOT`).

use std::path::PathBuf;

use crate::files::{CategorySizes, SortKey};

pub const ANDROID_PACKAGE: &str = "com.ks.android.files";
pub const ANDROID_PROVIDER_AUTHORITY: &str = "com.ks.android.files.provider";

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum PermissionState {
    Granted,
    /// Android 11+: all-files access must be granted from the special settings page.
    AllFilesSettings,
    /// Android 8-10: legacy runtime storage permission.
    RuntimePermission,
}

#[derive(Clone, Debug)]
pub struct PlayerState {
    /// 0 stopped, 1 loading/preparing, 2 playing, 3 paused.
    pub status: i32,
    pub position_ms: i32,
    pub duration_ms: i32,
    pub index: i32,
    pub count: i32,
    /// 0 off, 1 repeat all, 2 repeat one.
    pub loop_mode: i32,
    pub shuffle: bool,
    pub background: bool,
    pub title: String,
    pub artist: String,
    pub path: String,
    pub folder: String,
}

impl Default for PlayerState {
    fn default() -> Self {
        Self {
            status: 0,
            position_ms: 0,
            duration_ms: 0,
            index: 0,
            count: 0,
            loop_mode: 0,
            shuffle: false,
            background: true,
            title: String::new(),
            artist: String::new(),
            path: String::new(),
            folder: String::new(),
        }
    }
}

#[cfg(target_os = "android")]
pub use crate::android::{
    compress_image, copy_to_clipboard, external_storage_dir, generate_thumbnail, init_logging,
    init_player, media_category_sizes, open_file, open_file_with, open_in_minecraft, open_video,
    permission_state, player_next, player_on_app_backgrounded,
    player_previous, player_seek_to, player_set_background, player_set_loop_mode,
    player_set_shuffle, player_start, player_state, player_stop, player_take_error,
    player_toggle, request_permission, share_file, total_ram_bytes,
};

#[cfg(not(target_os = "android"))]
pub fn media_category_sizes() -> Option<[u64; 4]> {
    None
}

#[cfg(not(target_os = "android"))]
pub fn total_ram_bytes() -> Option<u64> {
    let text = std::fs::read_to_string("/proc/meminfo").ok()?;
    let line = text.lines().find(|line| line.starts_with("MemTotal:"))?;
    let kb = line.split_whitespace().nth(1)?.parse::<u64>().ok()?;
    Some(kb * 1024)
}

#[cfg(not(target_os = "android"))]
pub fn generate_thumbnail(_input: &std::path::Path, _output: &std::path::Path, _max: i32) -> bool {
    false
}

#[cfg(not(target_os = "android"))]
pub fn init_logging() {}

#[cfg(not(target_os = "android"))]
pub fn external_storage_dir() -> Option<PathBuf> {
    std::env::var_os("KS_FILES_ROOT").map(PathBuf::from)
}

#[cfg(not(target_os = "android"))]
pub fn permission_state() -> PermissionState {
    PermissionState::Granted
}

#[cfg(not(target_os = "android"))]
pub fn request_permission() -> Result<(), String> {
    Ok(())
}

#[cfg(not(target_os = "android"))]
pub fn open_file(_path: &std::path::Path, _mime: &str) -> Result<(), String> {
    Err("Opening files with other apps is only available on Android".to_string())
}

#[cfg(not(target_os = "android"))]
pub fn open_file_with(_path: &std::path::Path, _mime: &str) -> Result<(), String> {
    Err("Opening files with other apps is only available on Android".to_string())
}

#[cfg(not(target_os = "android"))]
pub fn open_video(_path: &std::path::Path, _mime: &str) -> Result<(), String> {
    Err("The built-in video player is only available on Android".to_string())
}

#[cfg(not(target_os = "android"))]
pub fn copy_to_clipboard(_text: &str) -> Result<(), String> {
    Err("Clipboard is only available on Android".to_string())
}

#[cfg(not(target_os = "android"))]
pub fn open_in_minecraft(_path: &std::path::Path) -> Result<(), String> {
    Err("Minecraft integration is only available on Android".to_string())
}

#[cfg(not(target_os = "android"))]
pub fn compress_image(
    _input: &std::path::Path,
    _output: &std::path::Path,
    _format: i32,
    _quality: i32,
    _max_dimension: i32,
    _target_bytes: u64,
) -> Result<(), String> {
    Err("Image compression is only available on Android".to_string())
}

#[cfg(not(target_os = "android"))]
pub fn share_file(_path: &std::path::Path, _mime: &str) -> Result<(), String> {
    Err("Sharing is only available on Android".to_string())
}

#[cfg(not(target_os = "android"))]
pub fn init_player() {}

#[cfg(not(target_os = "android"))]
pub fn player_start(_paths: &[PathBuf], _index: usize) -> Result<(), String> {
    Err("Music playback is only available on Android".to_string())
}

#[cfg(not(target_os = "android"))]
pub fn player_toggle() {}

#[cfg(not(target_os = "android"))]
pub fn player_next() {}

#[cfg(not(target_os = "android"))]
pub fn player_previous() {}

#[cfg(not(target_os = "android"))]
pub fn player_seek_to(_position_ms: i32) {}

#[cfg(not(target_os = "android"))]
pub fn player_stop() {}

#[cfg(not(target_os = "android"))]
pub fn player_set_shuffle(_enabled: bool) {}

#[cfg(not(target_os = "android"))]
pub fn player_set_loop_mode(_mode: i32) {}

#[cfg(not(target_os = "android"))]
pub fn player_set_background(_enabled: bool) {}

#[cfg(not(target_os = "android"))]
pub fn player_on_app_backgrounded() {}

#[cfg(not(target_os = "android"))]
pub fn player_state() -> PlayerState {
    PlayerState::default()
}

#[cfg(not(target_os = "android"))]
pub fn player_take_error() -> Option<String> {
    None
}

/// The root used for "All Files". Falls back to the standard Android path.
pub fn storage_root() -> PathBuf {
    external_storage_dir().unwrap_or_else(|| PathBuf::from("/storage/emulated/0"))
}

/// The public Downloads folder.
pub fn downloads_dir() -> PathBuf {
    storage_root().join("Download")
}

fn app_data_file(name: &str) -> PathBuf {
    #[cfg(target_os = "android")]
    {
        if let Some(dir) = crate::android::app_files_dir() {
            return dir.join(name);
        }
        std::env::temp_dir().join(format!("ks-files-{name}"))
    }
    #[cfg(not(target_os = "android"))]
    {
        std::env::temp_dir().join(format!("ks-files-{name}"))
    }
}

/// Persisted sort choice path (stored in the app's private files directory when
/// available, otherwise in temp).
pub fn settings_file() -> PathBuf {
    app_data_file("settings.txt")
}

/// Cached category sizes so the home screen can show values immediately.
fn category_cache_file() -> PathBuf {
    app_data_file("category-cache.txt")
}

/// Directory holding generated thumbnail files.
fn thumbnail_cache_dir() -> PathBuf {
    app_data_file("thumb-cache")
}

/// Directory used by the in-app recycle bin (app-private, on the same data
/// partition as shared storage so moves normally avoid copying).
pub fn trash_dir() -> PathBuf {
    app_data_file("trash")
}

/// Clears generated thumbnails and extracted archive cache files.
pub fn clear_caches() -> Result<u64, String> {
    let mut removed = crate::files::clear_directory(&thumbnail_cache_dir())?;
    removed = removed.saturating_add(crate::files::clear_directory(&archive_cache_dir())?);
    Ok(removed)
}

/// Stable cache path for a thumbnail of `path`, invalidated by size/mtime.
pub fn thumbnail_path(path: &std::path::Path, modified: Option<u64>, size: u64) -> PathBuf {
    use std::collections::hash_map::DefaultHasher;
    use std::hash::{Hash, Hasher};
    let mut hasher = DefaultHasher::new();
    path.to_string_lossy().hash(&mut hasher);
    modified.unwrap_or(0).hash(&mut hasher);
    size.hash(&mut hasher);
    thumbnail_cache_dir().join(format!("{:016x}.jpg", hasher.finish()))
}

/// App-private directory used for files extracted on demand from ZIP archives.
pub fn archive_cache_dir() -> PathBuf {
    app_data_file("archive-cache")
}

/// Stable extraction path for one entry inside an archive. Each entry gets its
/// own folder so previews/openers keep the original file extension while the
/// music queue cannot accidentally pick up neighboring extracted files.
pub fn archive_cache_entry_path(archive_path: &std::path::Path, inner_file: &str) -> PathBuf {
    use std::collections::hash_map::DefaultHasher;
    use std::hash::{Hash, Hasher};
    let mut archive_hasher = DefaultHasher::new();
    archive_path.to_string_lossy().hash(&mut archive_hasher);
    let mut entry_hasher = DefaultHasher::new();
    archive_path.to_string_lossy().hash(&mut entry_hasher);
    inner_file.hash(&mut entry_hasher);
    let safe_name: String = inner_file
        .rsplit('/')
        .next()
        .unwrap_or("file")
        .chars()
        .map(|ch| {
            if ch.is_ascii_alphanumeric() || matches!(ch, '.' | '-' | '_' | ' ') {
                ch
            } else {
                '_'
            }
        })
        .collect();
    let safe_name = if safe_name.trim_matches('.').is_empty() {
        "file".to_string()
    } else {
        safe_name
    };
    archive_cache_dir()
        .join(format!("{:016x}", archive_hasher.finish()))
        .join(format!("{:016x}", entry_hasher.finish()))
        .join(safe_name)
}

/// True when `path` points to a temporary file extracted from an archive.
pub fn is_archive_cache_path(path: &std::path::Path) -> bool {
    path.starts_with(archive_cache_dir())
}

/// Marker file recording that the first-launch onboarding page has been finished.
fn onboarding_file() -> PathBuf {
    app_data_file("onboarding.txt")
}

pub fn load_onboarding_done() -> bool {
    std::fs::read_to_string(onboarding_file())
        .map(|text| text.trim() == "done")
        .unwrap_or(false)
}

pub fn save_onboarding_done() {
    let path = onboarding_file();
    if let Some(parent) = path.parent() {
        let _ = std::fs::create_dir_all(parent);
    }
    let _ = std::fs::write(path, "done");
}

pub fn load_category_cache() -> Option<CategorySizes> {
    let text = std::fs::read_to_string(category_cache_file()).ok()?;
    let values: Vec<u64> = text
        .split_whitespace()
        .map(|part| part.parse::<u64>().ok())
        .collect::<Option<Vec<_>>>()?;
    if values.len() != 4 {
        return None;
    }
    Some(CategorySizes {
        images: values[0],
        videos: values[1],
        audio: values[2],
        files: values[3],
    })
}

pub fn save_category_cache(sizes: CategorySizes) {
    let path = category_cache_file();
    if let Some(parent) = path.parent() {
        let _ = std::fs::create_dir_all(parent);
    }
    let _ = std::fs::write(
        path,
        format!("{} {} {} {}", sizes.images, sizes.videos, sizes.audio, sizes.files),
    );
}

pub fn load_sort_key() -> SortKey {
    let Ok(text) = std::fs::read_to_string(settings_file()) else {
        return SortKey::Name;
    };
    match text.trim() {
        "date" => SortKey::Date,
        "size" => SortKey::Size,
        _ => SortKey::Name,
    }
}

pub fn save_sort_key(key: SortKey) {
    let value = match key {
        SortKey::Name => "name",
        SortKey::Date => "date",
        SortKey::Size => "size",
    };
    let path = settings_file();
    if let Some(parent) = path.parent() {
        let _ = std::fs::create_dir_all(parent);
    }
    let _ = std::fs::write(path, value);
}

fn show_hidden_file() -> PathBuf {
    app_data_file("show-hidden.txt")
}

fn grid_view_file() -> PathBuf {
    app_data_file("view-mode.txt")
}

pub fn load_grid_view() -> bool {
    std::fs::read_to_string(grid_view_file())
        .map(|text| text.trim() == "grid")
        .unwrap_or(false)
}

pub fn save_grid_view(grid: bool) {
    let path = grid_view_file();
    if let Some(parent) = path.parent() {
        let _ = std::fs::create_dir_all(parent);
    }
    let _ = std::fs::write(path, if grid { "grid" } else { "list" });
}

pub fn load_show_hidden() -> bool {
    std::fs::read_to_string(show_hidden_file())
        .map(|text| matches!(text.trim(), "true" | "1" | "yes"))
        .unwrap_or(false)
}

pub fn save_show_hidden(show: bool) {
    let path = show_hidden_file();
    if let Some(parent) = path.parent() {
        let _ = std::fs::create_dir_all(parent);
    }
    let _ = std::fs::write(path, if show { "true" } else { "false" });
}

fn bookmarks_file() -> PathBuf {
    app_data_file("bookmarks.txt")
}

pub fn load_bookmarks() -> Vec<PathBuf> {
    let Ok(text) = std::fs::read_to_string(bookmarks_file()) else {
        return Vec::new();
    };
    let mut bookmarks: Vec<PathBuf> = Vec::new();
    for line in text.lines() {
        let line = line.trim();
        if line.is_empty() {
            continue;
        }
        let path = PathBuf::from(line);
        if !bookmarks.contains(&path) {
            bookmarks.push(path);
        }
    }
    bookmarks
}

pub fn save_bookmarks(bookmarks: &[PathBuf]) {
    let path = bookmarks_file();
    if let Some(parent) = path.parent() {
        let _ = std::fs::create_dir_all(parent);
    }
    let content = bookmarks
        .iter()
        .map(|bookmark| bookmark.to_string_lossy())
        .collect::<Vec<_>>()
        .join("\n");
    let _ = std::fs::write(path, content);
}

fn recent_file() -> PathBuf {
    app_data_file("recent.txt")
}

#[derive(Clone, Debug)]
pub struct RecentEntry {
    pub path: PathBuf,
    pub time: u64,
}

pub fn load_recent() -> Vec<RecentEntry> {
    let Ok(text) = std::fs::read_to_string(recent_file()) else {
        return Vec::new();
    };
    let mut recent: Vec<RecentEntry> = Vec::new();
    for line in text.lines() {
        if line.trim().is_empty() {
            continue;
        }
        let (stored_time, path_text) = match line.split_once('\t') {
            Some((time, path)) => (time.trim().parse::<u64>().ok(), path),
            None => (None, line),
        };
        let path_text = path_text.trim();
        if path_text.is_empty() {
            continue;
        }
        let path = PathBuf::from(path_text);
        let time = stored_time.unwrap_or_else(|| {
            std::fs::metadata(&path)
                .ok()
                .and_then(|meta| meta.modified().ok())
                .and_then(|time| time.duration_since(std::time::UNIX_EPOCH).ok())
                .map(|duration| duration.as_secs())
                .unwrap_or(0)
        });
        if let Some(existing) = recent.iter_mut().find(|item| item.path == path) {
            existing.time = existing.time.max(time);
        } else {
            recent.push(RecentEntry { path, time });
        }
    }
    recent.sort_by(|a, b| b.time.cmp(&a.time));
    recent
}

pub fn save_recent(recent: &[RecentEntry]) {
    let path = recent_file();
    if let Some(parent) = path.parent() {
        let _ = std::fs::create_dir_all(parent);
    }
    let content = recent
        .iter()
        .map(|item| format!("{}\t{}", item.time, item.path.to_string_lossy()))
        .collect::<Vec<_>>()
        .join("\n");
    let _ = std::fs::write(path, content);
}
