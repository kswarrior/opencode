//! Platform abstraction for KS Files.
//!
//! On Android this is backed by JNI calls into the Android framework; on other
//! platforms the filesystem backend can still be exercised against a local
//! folder (set `KS_FILES_ROOT`).

use std::path::PathBuf;

use crate::files::SortKey;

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

#[cfg(target_os = "android")]
pub use crate::android::{
    external_storage_dir, init_logging, open_file, permission_state, request_permission,
    share_file,
};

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
pub fn share_file(_path: &std::path::Path, _mime: &str) -> Result<(), String> {
    Err("Sharing is only available on Android".to_string())
}

/// The root used for "All Files". Falls back to the standard Android path.
pub fn storage_root() -> PathBuf {
    external_storage_dir().unwrap_or_else(|| PathBuf::from("/storage/emulated/0"))
}

/// The public Downloads folder.
pub fn downloads_dir() -> PathBuf {
    storage_root().join("Download")
}

/// Persisted sort choice path (stored in the app's private files directory when
/// available, otherwise next to the storage root is not writable, so use temp).
pub fn settings_file() -> PathBuf {
    #[cfg(target_os = "android")]
    {
        if let Some(dir) = crate::android::app_files_dir() {
            return dir.join("settings.txt");
        }
        std::env::temp_dir().join("ks-files-settings.txt")
    }
    #[cfg(not(target_os = "android"))]
    {
        std::env::temp_dir().join("ks-files-settings.txt")
    }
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
