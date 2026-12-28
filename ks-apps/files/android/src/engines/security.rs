//! Security helpers: safe relative paths, bounded extraction, file names and
//! workspace hygiene.

use std::path::{Component, Path, PathBuf};

use crate::core::error::{KsError, Result};

/// Validate an archive entry name and turn it into a relative path that cannot
/// escape the extraction root. Rejects absolute paths, drive prefixes, `..`
/// components and NUL bytes.
pub fn sanitize_relative_path(name: &str) -> Result<PathBuf> {
    if name.contains('\0') {
        return Err(KsError::new("path contains a NUL byte"));
    }
    let normalized = name.replace('\\', "/");
    let mut out = PathBuf::new();
    for part in normalized.split('/') {
        if part.is_empty() || part == "." {
            continue;
        }
        if part == ".." {
            return Err(KsError::new(format!("unsafe archive path contains '..': {name}")));
        }
        if part.ends_with(':') || part.contains(':') {
            return Err(KsError::new(format!("unsafe archive path contains ':': {name}")));
        }
        if part.chars().any(|c| c.is_control()) {
            return Err(KsError::new(format!("unsafe archive path contains control characters: {name}")));
        }
        out.push(part);
    }
    Ok(out)
}

/// Validate a user-supplied single file/folder name (no path separators).
pub fn sanitize_file_name(name: &str) -> Result<String> {
    let trimmed = name.trim();
    if trimmed.is_empty() {
        return Err(KsError::new("name must not be empty"));
    }
    if trimmed == "." || trimmed == ".." {
        return Err(KsError::new("name must not be '.' or '..'"));
    }
    if trimmed.contains('/') || trimmed.contains('\\') || trimmed.contains('\0') {
        return Err(KsError::new("name must not contain path separators or NUL bytes"));
    }
    if trimmed.chars().any(|c| c.is_control()) {
        return Err(KsError::new("name must not contain control characters"));
    }
    if trimmed.ends_with('.') || trimmed.ends_with(' ') {
        return Err(KsError::new("name must not end with a dot or space"));
    }
    Ok(trimmed.to_string())
}

/// Validation for ZIP entry paths supplied by the UI when adding/renaming an
/// entry inside an archive. Leading slash and traversal are rejected.
pub fn sanitize_zip_entry_name(name: &str) -> Result<String> {
    let normalized = name.trim().replace('\\', "/");
    if normalized.is_empty() {
        return Err(KsError::new("entry name is required"));
    }
    if normalized.starts_with('/') {
        return Err(KsError::new("entry name must be relative"));
    }
    let rel = sanitize_relative_path(&normalized)?;
    let text = rel
        .components()
        .map(|c| c.as_os_str().to_string_lossy().into_owned())
        .collect::<Vec<_>>()
        .join("/");
    if text.is_empty() {
        return Err(KsError::new("entry name is required"));
    }
    if normalized.ends_with('/') {
        Ok(format!("{text}/"))
    } else {
        Ok(text)
    }
}

/// Ensure `candidate` is inside `root` after lexical normalization. Used as a
/// final guard before writing extracted files.
pub fn ensure_within(root: &Path, candidate: &Path) -> Result<()> {
    if candidate.components().any(|c| matches!(c, Component::ParentDir)) {
        return Err(KsError::new("destination path escapes its root"));
    }
    if !candidate.starts_with(root) {
        return Err(KsError::new("destination path is outside the target directory"));
    }
    Ok(())
}

/// A unique non-existing path inside `dir`, appending " (2)", " (3)" etc.
pub fn unique_path(dir: &Path, file_name: &str) -> PathBuf {
    let initial = dir.join(file_name);
    if !initial.exists() {
        return initial;
    }
    let path = Path::new(file_name);
    let stem = path.file_stem().map(|s| s.to_string_lossy().into_owned()).unwrap_or_else(|| file_name.to_string());
    let ext = path.extension().map(|s| s.to_string_lossy().into_owned());
    for n in 2..10_000u32 {
        let candidate_name = match &ext {
            Some(ext) => format!("{stem} ({n}).{ext}"),
            None => format!("{stem} ({n})"),
        };
        let candidate = dir.join(candidate_name);
        if !candidate.exists() {
            return candidate;
        }
    }
    dir.join(format!("{stem}-{}", crate::core::time::now_unix_nanos()))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn traversal_is_rejected() {
        assert!(sanitize_relative_path("../etc/passwd").is_err());
        assert!(sanitize_relative_path("a/../../b").is_err());
        assert!(sanitize_relative_path("/abs/path").unwrap().is_relative());
        assert!(sanitize_relative_path("C:/Windows/system32").is_err());
        assert_eq!(sanitize_relative_path("a/./b/c.txt").unwrap(), PathBuf::from("a/b/c.txt"));
        assert_eq!(sanitize_zip_entry_name("foo/bar.txt").unwrap(), "foo/bar.txt");
        assert!(sanitize_zip_entry_name("../bad").is_err());
        assert!(sanitize_file_name("bad/name").is_err());
        assert_eq!(sanitize_file_name("good name.txt").unwrap(), "good name.txt");
    }
}
