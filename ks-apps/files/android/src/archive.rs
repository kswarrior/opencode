//! Read-only ZIP archive browsing backend.
//!
//! Archive entries are exposed as virtual entries so the browser can navigate
//! inside a `.zip` file just like a folder. The archive itself is never modified.

use std::collections::{HashMap, HashSet};
use std::fs::File;
use std::io::{Read, Write};
use std::path::{Path, PathBuf};

use zip::ZipArchive;

use crate::files::{FileEntry, FolderSummary, SortKey, sort_entries};

const FOLDER_SUMMARY_BUDGET: usize = 20_000;
const VIRTUAL_SEPARATOR: &str = "!/";

/// Returns true when the file name has the `.zip` extension.
pub fn is_zip_name(name: &str) -> bool {
    Path::new(name)
        .extension()
        .and_then(|ext| ext.to_str())
        .map(|ext| ext.eq_ignore_ascii_case("zip"))
        .unwrap_or(false)
}

/// Builds the display/virtual path for an entry inside an archive.
pub fn virtual_path(archive_path: &Path, inner: &str) -> PathBuf {
    let inner = inner.trim_matches('/');
    if inner.is_empty() {
        archive_path.to_path_buf()
    } else {
        PathBuf::from(format!(
            "{}{VIRTUAL_SEPARATOR}{inner}",
            archive_path.to_string_lossy()
        ))
    }
}

/// Joins a directory path inside an archive with a child name.
pub fn join_inner(dir: &str, name: &str) -> String {
    let dir = dir.trim_matches('/');
    let name = name.trim_matches('/');
    if dir.is_empty() {
        name.to_string()
    } else if name.is_empty() {
        dir.to_string()
    } else {
        format!("{dir}/{name}")
    }
}

/// Returns the parent directory inside an archive, or `None` at archive root.
/// The root folder itself is returned as `Some("")`.
pub fn parent_inner(dir: &str) -> Option<String> {
    let dir = dir.trim_matches('/');
    if dir.is_empty() {
        return None;
    }
    match dir.rfind('/') {
        Some(index) => Some(dir[..index].to_string()),
        None => Some(String::new()),
    }
}

fn normalize_entry_name(raw: &str) -> Option<(String, bool)> {
    let replaced = raw.replace('\\', "/");
    let is_dir = replaced.ends_with('/');
    let mut parts: Vec<&str> = Vec::new();
    for part in replaced.split('/') {
        match part {
            "" | "." => continue,
            ".." => return None,
            other => parts.push(other),
        }
    }
    if parts.is_empty() {
        return None;
    }
    Some((parts.join("/"), is_dir))
}

fn dos_datetime_to_unix(dt: zip::DateTime) -> Option<u64> {
    let year = dt.year() as i64;
    let month = dt.month() as i64;
    let day = dt.day() as i64;
    let hour = dt.hour() as i64;
    let minute = dt.minute() as i64;
    let second = dt.second() as i64;
    let y = if month <= 2 { year - 1 } else { year };
    let era = if y >= 0 { y } else { y - 399 } / 400;
    let yoe = y - era * 400;
    let mp = (month + 9) % 12;
    let doy = (153 * mp + 2) / 5 + day - 1;
    let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    let days = era * 146_097 + doe - 719_468;
    let secs = days * 86_400 + hour * 3_600 + minute * 60 + second;
    if secs < 0 { None } else { Some(secs as u64) }
}

fn open_archive(archive_path: &Path) -> Result<ZipArchive<File>, String> {
    let file = File::open(archive_path).map_err(|err| {
        if err.kind() == std::io::ErrorKind::NotFound {
            "Archive no longer exists".to_string()
        } else {
            format!("Couldn't open archive: {err}")
        }
    })?;
    ZipArchive::new(file).map_err(|_| "Couldn't read ZIP archive".to_string())
}

/// Lists one directory inside a ZIP archive as virtual file entries.
pub fn list_dir(
    archive_path: &Path,
    inner_dir: &str,
    sort: SortKey,
) -> Result<Vec<FileEntry>, String> {
    let mut zip = open_archive(archive_path)?;
    let inner_dir = inner_dir.trim_matches('/');
    let prefix = if inner_dir.is_empty() {
        String::new()
    } else {
        format!("{inner_dir}/")
    };
    let mut children: HashMap<String, FileEntry> = HashMap::new();

    for index in 0..zip.len() {
        let Ok(entry) = zip.by_index(index) else {
            continue;
        };
        let Ok(raw_name) = entry.name() else {
            continue;
        };
        let Some((full_name, explicit_dir)) = normalize_entry_name(&raw_name) else {
            continue;
        };
        if !full_name.starts_with(&prefix) {
            continue;
        }
        let rest = &full_name[prefix.len()..];
        if rest.is_empty() {
            continue;
        }
        let is_nested = rest.contains('/');
        let child_name = rest.split('/').next().unwrap_or(rest).to_string();
        if child_name.is_empty() {
            continue;
        }
        let is_dir = explicit_dir || is_nested;
        let child_inner = join_inner(inner_dir, &child_name);
        let modified = entry.last_modified().and_then(dos_datetime_to_unix);
        let size = if is_dir { 0 } else { entry.size() };

        if is_dir {
            // Prefer an explicit directory record (it may carry a timestamp),
            // otherwise create an implicit folder from a nested file path.
            let replace = !children.contains_key(&child_name);
            if replace || children.get(&child_name).map(|e| !e.is_dir).unwrap_or(false) {
                children.insert(
                    child_name.clone(),
                    FileEntry {
                        name: child_name,
                        path: virtual_path(archive_path, &child_inner),
                        is_dir: true,
                        size: 0,
                        modified,
                    },
                );
            } else if let Some(existing) = children.get_mut(&child_name) {
                if existing.modified.is_none() && modified.is_some() {
                    existing.modified = modified;
                }
            }
        } else {
            // Ignore entries that would collide with an existing folder.
            if children.get(&child_name).map(|e| e.is_dir).unwrap_or(false) {
                continue;
            }
            children.insert(
                child_name.clone(),
                FileEntry {
                    name: child_name,
                    path: virtual_path(archive_path, &child_inner),
                    is_dir: false,
                    size,
                    modified,
                },
            );
        }
    }

    let mut entries: Vec<FileEntry> = children.into_values().collect();
    sort_entries(&mut entries, sort);
    Ok(entries)
}

fn find_entry_index(zip: &mut ZipArchive<File>, inner_file: &str) -> Option<usize> {
    let target = normalize_entry_name(inner_file).map(|(name, _)| name)?;
    for index in 0..zip.len() {
        let Ok(entry) = zip.by_index(index) else {
            continue;
        };
        let Ok(raw_name) = entry.name() else {
            continue;
        };
        let Some((name, is_dir)) = normalize_entry_name(&raw_name) else {
            continue;
        };
        if !is_dir && name == target {
            return Some(index);
        }
    }
    None
}

/// Extracts one file from an archive to `dest`, overwriting any previous copy.
pub fn extract_entry(archive_path: &Path, inner_file: &str, dest: &Path) -> Result<(), String> {
    let mut zip = open_archive(archive_path)?;
    let index = find_entry_index(&mut zip, inner_file)
        .ok_or_else(|| "File no longer exists in archive".to_string())?;
    let mut entry = zip
        .by_index(index)
        .map_err(|_| "Couldn't read file from archive".to_string())?;
    if entry.is_dir() {
        return Err("Can't extract a folder".to_string());
    }
    if entry.encrypted() {
        return Err("Encrypted files aren't supported".to_string());
    }
    if let Some(parent) = dest.parent() {
        std::fs::create_dir_all(parent)
            .map_err(|err| format!("Couldn't prepare extraction folder: {err}"))?;
    }
    let mut out = File::create(dest)
        .map_err(|err| format!("Couldn't extract file: {err}"))?;
    std::io::copy(&mut entry, &mut out)
        .map_err(|_| "Couldn't extract file from archive".to_string())?;
    out.flush()
        .map_err(|err| format!("Couldn't finish extracting file: {err}"))?;
    Ok(())
}

/// Streams a single entry from an archive and tests whether it contains the
/// (already lowercased) needle as text. Used by content search inside archives
/// without extracting the entry to disk.
pub fn entry_contains_text(archive_path: &Path, inner_file: &str, needle: &str) -> bool {
    const MAX_CONTENT_SEARCH_BYTES: u64 = 1024 * 1024;
    let Ok(mut zip) = open_archive(archive_path) else {
        return false;
    };
    let Some(index) = find_entry_index(&mut zip, inner_file) else {
        return false;
    };
    let Ok(mut entry) = zip.by_index(index) else {
        return false;
    };
    if entry.is_dir() || entry.encrypted() {
        return false;
    }
    let mut buffer = Vec::new();
    if Read::take(&mut entry, MAX_CONTENT_SEARCH_BYTES)
        .read_to_end(&mut buffer)
        .is_err()
    {
        return false;
    }
    if buffer.contains(&0) {
        return false;
    }
    String::from_utf8_lossy(&buffer)
        .to_lowercase()
        .contains(needle)
}

/// Summarizes all nested contents below a folder inside an archive.
pub fn folder_summary(archive_path: &Path, inner_dir: &str) -> Option<FolderSummary> {
    let mut zip = open_archive(archive_path).ok()?;
    let inner_dir = inner_dir.trim_matches('/');
    let prefix = if inner_dir.is_empty() {
        String::new()
    } else {
        format!("{inner_dir}/")
    };
    let mut folders: HashSet<String> = HashSet::new();
    let mut files: HashSet<String> = HashSet::new();
    let mut total_size = 0u64;
    let mut complete = true;

    for index in 0..zip.len() {
        if folders.len() + files.len() >= FOLDER_SUMMARY_BUDGET {
            complete = false;
            break;
        }
        let Ok(entry) = zip.by_index(index) else {
            continue;
        };
        let Ok(raw_name) = entry.name() else {
            continue;
        };
        let Some((full_name, explicit_dir)) = normalize_entry_name(&raw_name) else {
            continue;
        };
        if !full_name.starts_with(&prefix) {
            continue;
        }
        let rest = &full_name[prefix.len()..];
        if rest.is_empty() {
            continue;
        }
        // Every parent directory of a nested entry counts as a folder.
        let parts: Vec<&str> = rest.split('/').filter(|part| !part.is_empty()).collect();
        if parts.is_empty() {
            continue;
        }
        for depth in 1..parts.len() {
            folders.insert(join_inner(inner_dir, &parts[..depth].join("/")));
        }
        if explicit_dir {
            folders.insert(join_inner(inner_dir, rest.trim_end_matches('/')));
        } else if files.insert(join_inner(inner_dir, rest)) {
            total_size = total_size.saturating_add(entry.size());
        }
    }

    Some(FolderSummary {
        folders: folders.len() as u64,
        files: files.len() as u64,
        total_size,
        complete,
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Read;
    use std::time::{SystemTime, UNIX_EPOCH};
    use zip::write::SimpleFileOptions;
    use zip::ZipWriter;

    fn temp_dir(label: &str) -> PathBuf {
        let nanos = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        let dir = std::env::temp_dir().join(format!(
            "ks-files-archive-{label}-{}-{nanos}",
            std::process::id()
        ));
        std::fs::create_dir_all(&dir).unwrap();
        dir
    }

    fn make_zip(path: &Path) {
        let file = File::create(path).unwrap();
        let mut writer = ZipWriter::new(file);
        let options = SimpleFileOptions::default();
        writer.start_file("a.txt", options).unwrap();
        writer.write_all(b"alpha").unwrap();
        writer.add_directory("empty/", options).unwrap();
        writer.start_file("folder/b.txt", options).unwrap();
        writer.write_all(b"bravo").unwrap();
        writer.start_file("folder/sub/c.bin", options).unwrap();
        writer.write_all(b"charlie!!").unwrap();
        writer.finish().unwrap();
    }

    #[test]
    fn lists_archive_root_with_folders_first() {
        let dir = temp_dir("root");
        let zip_path = dir.join("sample.zip");
        make_zip(&zip_path);

        let entries = list_dir(&zip_path, "", SortKey::Name).unwrap();
        let names: Vec<&str> = entries.iter().map(|e| e.name.as_str()).collect();
        assert_eq!(names, vec!["empty", "folder", "a.txt"]);
        assert!(entries[0].is_dir);
        assert!(entries[1].is_dir);
        assert!(!entries[2].is_dir);
        assert_eq!(entries[2].size, 5);
        assert!(entries[2].path.to_string_lossy().contains("sample.zip!/a.txt"));

        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn lists_nested_archive_folder_and_extracts_file() {
        let dir = temp_dir("nested");
        let zip_path = dir.join("sample.zip");
        make_zip(&zip_path);

        let entries = list_dir(&zip_path, "folder", SortKey::Name).unwrap();
        let names: Vec<&str> = entries.iter().map(|e| e.name.as_str()).collect();
        assert_eq!(names, vec!["sub", "b.txt"]);

        let dest = dir.join("out").join("b.txt");
        extract_entry(&zip_path, "folder/b.txt", &dest).unwrap();
        let mut text = String::new();
        File::open(&dest).unwrap().read_to_string(&mut text).unwrap();
        assert_eq!(text, "bravo");
        assert_eq!(parent_inner("folder/sub"), Some("folder".to_string()));
        assert_eq!(parent_inner("folder"), Some(String::new()));
        assert_eq!(parent_inner(""), None);

        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn summarizes_archive_folder_contents() {
        let dir = temp_dir("summary");
        let zip_path = dir.join("sample.zip");
        make_zip(&zip_path);

        let summary = folder_summary(&zip_path, "folder").unwrap();
        assert_eq!(summary.folders, 1);
        assert_eq!(summary.files, 2);
        assert_eq!(summary.total_size, 5 + 9);
        assert!(summary.complete);

        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn content_search_reads_entries_directly() {
        let dir = temp_dir("content");
        let zip_path = dir.join("sample.zip");
        make_zip(&zip_path);

        assert!(entry_contains_text(&zip_path, "a.txt", "lph"));
        assert!(entry_contains_text(&zip_path, "folder/b.txt", "bravo"));
        assert!(!entry_contains_text(&zip_path, "folder/b.txt", "charlie"));
        assert!(entry_contains_text(&zip_path, "folder/sub/c.bin", "charlie"));
        assert!(!entry_contains_text(&zip_path, "missing.txt", "alpha"));

        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn skips_unsafe_entry_names() {
        let dir = temp_dir("unsafe");
        let zip_path = dir.join("unsafe.zip");
        let file = File::create(&zip_path).unwrap();
        let mut writer = ZipWriter::new(file);
        let options = SimpleFileOptions::default();
        for name in ["../escape.txt", "folder/../../escape2.txt", "ok.txt"] {
            writer.start_file(name, options).unwrap();
            writer.write_all(b"data").unwrap();
        }
        writer.start_file("nested\\windows.txt", options).unwrap();
        writer.write_all(b"data").unwrap();
        writer.finish().unwrap();

        let entries = list_dir(&zip_path, "", SortKey::Name).unwrap();
        let names: Vec<&str> = entries.iter().map(|e| e.name.as_str()).collect();
        assert_eq!(names, vec!["nested", "ok.txt"]);
        assert!(list_dir(&zip_path, "nested", SortKey::Name).unwrap()[0]
            .name
            .eq("windows.txt"));
        assert!(extract_entry(&zip_path, "../escape.txt", &dir.join("out.txt")).is_err());

        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn invalid_archive_reports_error() {
        let dir = temp_dir("invalid");
        let zip_path = dir.join("broken.zip");
        std::fs::write(&zip_path, b"not a zip").unwrap();
        assert!(list_dir(&zip_path, "", SortKey::Name).is_err());
        assert!(extract_entry(&zip_path, "a.txt", &dir.join("a.txt")).is_err());
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn recognizes_zip_extension() {
        assert!(is_zip_name("photos.zip"));
        assert!(is_zip_name("PHOTOS.ZIP"));
        assert!(!is_zip_name("photos.rar"));
        assert!(!is_zip_name("zip"));
    }
}
