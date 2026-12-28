//! Shared file-manager engine. Uses std::fs only, so it works on every target
//! (desktop and mobile sandboxes alike) and never requires root for ordinary
//! operations. Platform adapters may supply additional storage roots.

use std::fs::{self, File};
use std::io::{Read, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};

use sha2::{Digest, Sha256};

use crate::core::error::{KsError, Result};
use crate::core::time::{format_timestamp, system_time_to_unix};
use crate::engines::security::{ensure_within, sanitize_file_name, unique_path};

#[derive(Clone, Debug)]
pub struct FileEntry {
    pub name: String,
    pub path: PathBuf,
    pub is_dir: bool,
    pub is_symlink: bool,
    pub size: u64,
    pub modified: i64,
    pub mode: u32,
    pub readonly: bool,
    pub hidden: bool,
}

impl FileEntry {
    pub fn kind_label(&self) -> String {
        if self.is_symlink {
            "Symlink".into()
        } else if self.is_dir {
            "Folder".into()
        } else {
            file_type_label(&self.path)
        }
    }

    pub fn size_label(&self) -> String {
        if self.is_dir { String::new() } else { format_size(self.size) }
    }

    pub fn mode_string(&self) -> String {
        format_mode(self.mode, self.is_dir)
    }
}

pub fn format_size(bytes: u64) -> String {
    const UNITS: [&str; 5] = ["B", "KB", "MB", "GB", "TB"];
    let mut value = bytes as f64;
    let mut idx = 0;
    while value >= 1024.0 && idx < UNITS.len() - 1 {
        value /= 1024.0;
        idx += 1;
    }
    if idx == 0 {
        format!("{bytes} B")
    } else {
        format!("{value:.1} {}", UNITS[idx])
    }
}

pub fn format_mode(mode: u32, is_dir: bool) -> String {
    let type_char = if is_dir { 'd' } else { '-' };
    let mut s = String::with_capacity(10);
    s.push(type_char);
    for shift in [6, 3, 0] {
        let bits = (mode >> shift) & 7;
        s.push(if bits & 4 != 0 { 'r' } else { '-' });
        s.push(if bits & 2 != 0 { 'w' } else { '-' });
        s.push(if bits & 1 != 0 { 'x' } else { '-' });
    }
    s
}

pub fn file_type_label(path: &Path) -> String {
    let ext = path
        .extension()
        .map(|e| e.to_string_lossy().to_ascii_lowercase())
        .unwrap_or_default();
    match ext.as_str() {
        "apk" => "Android APK",
        "apks" => "APK Set",
        "xapk" => "XAPK Bundle",
        "apkm" => "APKM Bundle",
        "aab" => "Android App Bundle",
        "dex" => "Dalvik DEX",
        "smali" => "Smali source",
        "zip" | "jar" => "ZIP archive",
        "tar" => "TAR archive",
        "gz" | "tgz" => "GZip archive",
        "png" | "jpg" | "jpeg" | "webp" | "gif" | "bmp" => "Image",
        "xml" => "XML document",
        "json" => "JSON document",
        "txt" | "md" | "log" | "properties" => "Text document",
        "so" => "Native library",
        "arsc" => "Android resources",
        "rs" | "kt" | "java" | "js" | "ts" | "py" | "c" | "cpp" | "h" | "css" | "html" => "Source file",
        "ks" | "jks" | "p12" | "pfx" | "pem" => "Keystore / key",
        _ => "File",
    }
    .to_string()
}

pub fn list_dir(dir: &Path, show_hidden: bool) -> Result<Vec<FileEntry>> {
    let meta = fs::metadata(dir).map_err(|e| KsError::new(format!("{}: {e}", dir.display())))?;
    if !meta.is_dir() {
        return Err(KsError::new(format!("{} is not a directory", dir.display())));
    }
    let mut entries = Vec::new();
    for item in fs::read_dir(dir)? {
        let item = match item {
            Ok(i) => i,
            Err(_) => continue,
        };
        let path = item.path();
        let name = item.file_name().to_string_lossy().into_owned();
        let hidden = name.starts_with('.');
        if hidden && !show_hidden {
            continue;
        }
        let link_meta = match fs::symlink_metadata(&path) {
            Ok(m) => m,
            Err(_) => continue,
        };
        let is_symlink = link_meta.file_type().is_symlink();
        let meta = if is_symlink {
            fs::metadata(&path).unwrap_or_else(|_| link_meta.clone())
        } else {
            link_meta.clone()
        };
        let is_dir = meta.is_dir();
        let modified = meta.modified().map(system_time_to_unix).unwrap_or(0);
        #[cfg(unix)]
        let mode = {
            use std::os::unix::fs::PermissionsExt;
            meta.permissions().mode()
        };
        #[cfg(not(unix))]
        let mode = if is_dir { 0o755 } else { 0o644 };
        entries.push(FileEntry {
            name,
            path,
            is_dir,
            is_symlink,
            size: if is_dir { 0 } else { meta.len() },
            modified,
            mode,
            readonly: meta.permissions().readonly(),
            hidden,
        });
    }
    entries.sort_by(|a, b| {
        b.is_dir
            .cmp(&a.is_dir)
            .then_with(|| a.name.to_ascii_lowercase().cmp(&b.name.to_ascii_lowercase()))
    });
    Ok(entries)
}

/// Storage locations suitable for the platform, without requiring privileges.
pub fn storage_roots() -> Vec<(String, PathBuf)> {
    let mut roots = Vec::new();
    let home = std::env::var_os("HOME").map(PathBuf::from);
    if let Some(h) = &home {
        roots.push(("Home".into(), h.clone()));
        for (label, sub) in [
            ("Downloads", "Downloads"),
            ("Documents", "Documents"),
            ("Desktop", "Desktop"),
            ("Pictures", "Pictures"),
        ] {
            let p = h.join(sub);
            if p.is_dir() {
                roots.push((label.into(), p));
            }
        }
        let android_data = h.join("Android/data/com.ks.android.files/files");
        let p = if android_data.exists() {
            android_data
        } else {
            h.join("KS Files")
        };
        roots.push(("KS Workspace".into(), p));
    }
    #[cfg(windows)]
    {
        if let Some(profile) = std::env::var_os("USERPROFILE") {
            roots.push(("Profile".into(), PathBuf::from(profile)));
        }
    }
    #[cfg(target_os = "android")]
    {
        let ext = PathBuf::from("/storage/emulated/0");
        if ext.is_dir() {
            roots.insert(0, ("Internal storage".into(), ext));
        }
    }
    #[cfg(any(target_os = "linux", target_os = "macos"))]
    {
        let tmp = PathBuf::from("/tmp/opencode");
        if tmp.is_dir() {
            roots.push(("Temp".into(), tmp));
        }
    }
    roots
}

/// Default starting directory for the file manager.
pub fn default_start_dir() -> PathBuf {
    if let Some(home) = std::env::var_os("HOME") {
        let p = PathBuf::from(home);
        if p.is_dir() {
            return p;
        }
    }
    std::env::current_dir().unwrap_or_else(|_| PathBuf::from(if cfg!(windows) { "C:\\" } else { "/" }))
}

/// Workspace directory for temporary APK projects and outputs.
pub fn workspace_dir() -> PathBuf {
    let base = default_start_dir().join("KS Files");
    let _ = fs::create_dir_all(&base);
    base
}

pub fn copy_recursive(src: &Path, dest: &Path, cancel: Option<&AtomicBool>) -> Result<()> {
    if is_cancelled(cancel) {
        return Err(KsError::new("operation cancelled"));
    }
    let meta = fs::symlink_metadata(src)?;
    if meta.file_type().is_symlink() {
        // Copy symlinks as regular files pointing to their target contents only
        // when the target exists; otherwise skip to avoid dangling links.
        let target = fs::metadata(src)?;
        if target.is_dir() {
            return Err(KsError::new("copying symlinked directories is not supported"));
        }
        fs::copy(src, dest)?;
        return Ok(());
    }
    if meta.is_dir() {
        fs::create_dir_all(dest)?;
        for child in fs::read_dir(src)? {
            let child = child?;
            copy_recursive(&child.path(), &dest.join(child.file_name()), cancel)?;
        }
    } else {
        if let Some(parent) = dest.parent() {
            fs::create_dir_all(parent)?;
        }
        fs::copy(src, dest)?;
        let _ = fs::set_permissions(dest, meta.permissions());
    }
    Ok(())
}

pub fn copy_path(src: &Path, dest_dir: &Path, cancel: Option<&AtomicBool>) -> Result<PathBuf> {
    let name = src
        .file_name()
        .ok_or_else(|| KsError::new("cannot copy a filesystem root"))?
        .to_string_lossy()
        .into_owned();
    fs::create_dir_all(dest_dir)?;
    let target = unique_path(dest_dir, &name);
    ensure_within(dest_dir, &target)?;
    copy_recursive(src, &target, cancel)?;
    Ok(target)
}

pub fn move_path(src: &Path, dest_dir: &Path, cancel: Option<&AtomicBool>) -> Result<PathBuf> {
    let name = src
        .file_name()
        .ok_or_else(|| KsError::new("cannot move a filesystem root"))?
        .to_string_lossy()
        .into_owned();
    fs::create_dir_all(dest_dir)?;
    let target = unique_path(dest_dir, &name);
    ensure_within(dest_dir, &target)?;
    // Refuse moving a directory into itself.
    if src.is_dir() {
        let src_canon = fs::canonicalize(src)?;
        let dest_canon = fs::canonicalize(dest_dir)?;
        if dest_canon.starts_with(&src_canon) {
            return Err(KsError::new("cannot move a folder into itself"));
        }
    }
    if fs::rename(src, &target).is_err() {
        copy_recursive(src, &target, cancel)?;
        delete_path(src)?;
    }
    Ok(target)
}

pub fn rename_path(src: &Path, new_name: &str) -> Result<PathBuf> {
    let clean = sanitize_file_name(new_name)?;
    let parent = src.parent().ok_or_else(|| KsError::new("cannot rename a filesystem root"))?;
    let target = parent.join(&clean);
    if target.exists() {
        return Err(KsError::new(format!("'{}' already exists", clean)));
    }
    fs::rename(src, &target)?;
    Ok(target)
}

pub fn delete_path(path: &Path) -> Result<()> {
    let meta = fs::symlink_metadata(path)?;
    if meta.is_dir() && !meta.file_type().is_symlink() {
        fs::remove_dir_all(path)?;
    } else {
        fs::remove_file(path)?;
    }
    Ok(())
}

pub fn create_dir(parent: &Path, name: &str) -> Result<PathBuf> {
    let clean = sanitize_file_name(name)?;
    let target = parent.join(clean);
    if target.exists() {
        return Err(KsError::new("a file or folder with that name already exists"));
    }
    fs::create_dir(&target)?;
    Ok(target)
}

pub fn create_file(parent: &Path, name: &str, content: &[u8]) -> Result<PathBuf> {
    let clean = sanitize_file_name(name)?;
    let target = parent.join(clean);
    if target.exists() {
        return Err(KsError::new("a file or folder with that name already exists"));
    }
    let mut f = File::create(&target)?;
    f.write_all(content)?;
    Ok(target)
}

pub fn set_permissions(path: &Path, mode: u32) -> Result<()> {
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        if mode > 0o7777 {
            return Err(KsError::new("permission mode must be octal 0000-7777"));
        }
        fs::set_permissions(path, fs::Permissions::from_mode(mode))
            .map_err(|e| KsError::new(format!("could not change permissions: {e}")))?;
        Ok(())
    }
    #[cfg(not(unix))]
    {
        let _ = mode;
        Err(KsError::new("POSIX permissions are not available on this platform"))
    }
}

pub fn search_files(
    root: &Path,
    query: &str,
    max_results: usize,
    cancel: Option<&AtomicBool>,
) -> Result<Vec<PathBuf>> {
    let needle = query.trim().to_ascii_lowercase();
    if needle.is_empty() {
        return Err(KsError::new("search query must not be empty"));
    }
    let mut results = Vec::new();
    let mut stack = vec![root.to_path_buf()];
    let mut visited = 0usize;
    while let Some(dir) = stack.pop() {
        if is_cancelled(cancel) || results.len() >= max_results {
            break;
        }
        let entries = match fs::read_dir(&dir) {
            Ok(e) => e,
            Err(_) => continue,
        };
        for entry in entries.flatten() {
            visited += 1;
            if visited > 200_000 {
                break;
            }
            let path = entry.path();
            let name = entry.file_name().to_string_lossy().into_owned();
            if name.to_ascii_lowercase().contains(&needle) {
                results.push(path.clone());
                if results.len() >= max_results {
                    break;
                }
            }
            if let Ok(m) = fs::symlink_metadata(&path) {
                if m.is_dir() && !m.file_type().is_symlink() {
                    stack.push(path);
                }
            }
        }
    }
    Ok(results)
}

pub fn properties(path: &Path) -> Result<Vec<(String, String)>> {
    let meta = fs::symlink_metadata(path)?;
    let is_link = meta.file_type().is_symlink();
    let effective = if is_link { fs::metadata(path).unwrap_or_else(|_| meta.clone()) } else { meta.clone() };
    let mut props = vec![
        ("Name".into(), path.file_name().map(|s| s.to_string_lossy().into_owned()).unwrap_or_else(|| path.display().to_string())),
        ("Path".into(), path.display().to_string()),
        ("Type".into(), file_type_label(path)),
        ("Size".into(), format!("{} ({} bytes)", format_size(effective.len()), effective.len())),
        ("Modified".into(), format_timestamp(effective.modified().map(system_time_to_unix).unwrap_or(0))),
        ("Read-only".into(), meta.permissions().readonly().to_string()),
        ("Symlink".into(), is_link.to_string()),
    ];
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        props.push(("Permissions".into(), format!("{:04o}", effective.permissions().mode() & 0o7777)));
        use std::os::unix::fs::MetadataExt;
        props.push(("Owner UID / GID".into(), format!("{} / {}", effective.uid(), effective.gid())));
    }
    if effective.is_dir() {
        if let Ok(read) = fs::read_dir(path) {
            props.push(("Direct entries".into(), read.count().to_string()));
        }
    }
    if let Ok(full) = fs::canonicalize(path) {
        props.push(("Resolved".into(), full.display().to_string()));
    }
    Ok(props)
}

fn is_cancelled(cancel: Option<&AtomicBool>) -> bool {
    cancel.map(|c| c.load(Ordering::Relaxed)).unwrap_or(false)
}

pub fn read_text_file(path: &Path, max_bytes: usize) -> Result<String> {
    let meta = fs::metadata(path)?;
    if meta.len() as usize > max_bytes {
        return Err(KsError::new(format!(
            "file is too large to open in the text editor (limit {} MiB)",
            max_bytes / (1024 * 1024)
        )));
    }
    let data = fs::read(path)?;
    if data.contains(&0) {
        return Err(KsError::new("file appears to be binary; use the HEX editor"));
    }
    Ok(String::from_utf8_lossy(&data).into_owned())
}

pub fn write_text_file(path: &Path, text: &str) -> Result<()> {
    let parent = path.parent().unwrap_or_else(|| Path::new("."));
    fs::create_dir_all(parent)?;
    let tmp = parent.join(format!(".{}.tmp", crate::core::time::now_unix_nanos()));
    fs::write(&tmp, text.as_bytes())?;
    fs::rename(&tmp, path)?;
    Ok(())
}

pub fn sha256_file(path: &Path) -> Result<(String, u64)> {
    let mut f = File::open(path)?;
    let mut hasher = Sha256::new();
    let mut buf = [0u8; 64 * 1024];
    let mut total = 0u64;
    loop {
        let n = f.read(&mut buf)?;
        if n == 0 {
            break;
        }
        hasher.update(&buf[..n]);
        total += n as u64;
    }
    Ok((hex::encode(hasher.finalize()), total))
}

/// Line-based diff for the developer tools. Returns unified-style lines
/// prefixed with ` `, `+`, `-`.
pub fn diff_text(old: &str, new: &str) -> Vec<String> {
    let a: Vec<&str> = old.lines().collect();
    let b: Vec<&str> = new.lines().collect();
    let n = a.len();
    let m = b.len();
    if n * m > 4_000_000 {
        // Fall back to a simple whole-file comparison for very large inputs.
        let mut out = Vec::new();
        for line in &a {
            if !b.contains(line) {
                out.push(format!("-{line}"));
            }
        }
        for line in &b {
            if !a.contains(line) {
                out.push(format!("+{line}"));
            }
        }
        return out;
    }
    let mut dp = vec![vec![0u32; m + 1]; n + 1];
    for i in (0..n).rev() {
        for j in (0..m).rev() {
            dp[i][j] = if a[i] == b[j] {
                dp[i + 1][j + 1] + 1
            } else {
                dp[i + 1][j].max(dp[i][j + 1])
            };
        }
    }
    let mut out = Vec::new();
    let (mut i, mut j) = (0, 0);
    while i < n && j < m {
        if a[i] == b[j] {
            out.push(format!(" {}", a[i]));
            i += 1;
            j += 1;
        } else if dp[i + 1][j] >= dp[i][j + 1] {
            out.push(format!("-{}", a[i]));
            i += 1;
        } else {
            out.push(format!("+{}", b[j]));
            j += 1;
        }
    }
    while i < n {
        out.push(format!("-{}", a[i]));
        i += 1;
    }
    while j < m {
        out.push(format!("+{}", b[j]));
        j += 1;
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;
    use tempfile::tempdir;

    #[test]
    fn file_operations_and_search() {
        let dir = tempdir().unwrap();
        fs::write(dir.path().join("alpha.txt"), b"abc").unwrap();
        fs::create_dir(dir.path().join("folder")).unwrap();
        fs::write(dir.path().join("folder/beta.txt"), b"def").unwrap();
        let entries = list_dir(dir.path(), true).unwrap();
        assert_eq!(entries.len(), 2);
        assert!(entries[0].is_dir);
        let copy_dest = dir.path().join("out");
        let copied = copy_path(&dir.path().join("folder"), &copy_dest, None).unwrap();
        assert_eq!(fs::read(copied.join("beta.txt")).unwrap(), b"def");
        let renamed = rename_path(&copied, "renamed").unwrap();
        assert!(renamed.is_dir());
        let moved = move_path(&dir.path().join("alpha.txt"), &copy_dest, None).unwrap();
        assert!(moved.exists());
        assert!(!dir.path().join("alpha.txt").exists());
        let found = search_files(dir.path(), "beta", 10, None).unwrap();
        assert_eq!(found.len(), 2); // original and copied file share the name
        let (hash, len) = sha256_file(&moved).unwrap();
        assert_eq!(len, 3);
        assert_eq!(hash, crate::core::hash::sha256_hex(b"abc"));
        delete_path(&renamed).unwrap();
        assert!(!renamed.exists());
    }

    #[test]
    fn diff_and_validation() {
        let d = diff_text("a\nb\nc", "a\nx\nc");
        assert!(d.contains(&"-b".to_string()));
        assert!(d.contains(&"+x".to_string()));
        assert!(create_dir(Path::new("/tmp"), "../bad").is_err());
        assert_eq!(format_size(1536), "1.5 KB");
    }
}
