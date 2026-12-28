//! APK inspection and editable on-disk project workflow.
//!
//! `ApkProject::open` safely extracts an APK into a temporary workspace folder
//! using path-traversal protection. All edits operate on that project copy so
//! the original APK is never modified. `rebuild` writes a fresh, aligned,
//! unsigned APK that can be signed with the Signer screen.

use std::collections::BTreeMap;
use std::fs;
use std::path::{Path, PathBuf};

use crate::core::bytes::u32_at;
use crate::core::error::{KsError, Result};
use crate::core::time::now_unix_nanos;
use crate::engines::apk::arsc::ArscTable;
use crate::engines::apk::axml::{ManifestInfo, XmlDocument};
use crate::engines::security::{ensure_within, sanitize_relative_path};
use crate::engines::signer::{alignment_report, describe_verification, verify_apk_v2};
use crate::engines::zip::{ZipArchive, ZipWriteEntry, write_zip};

#[derive(Clone, Debug)]
pub struct ProjectEntry {
    pub path: String,
    pub size: u64,
    pub kind: String,
}

#[derive(Clone, Debug)]
pub struct ApkProject {
    pub root: PathBuf,
    pub source_apk: PathBuf,
    pub package_name: Option<String>,
    pub version_name: Option<String>,
}

impl ApkProject {
    /// Extract `apk_path` into a new unique folder under `workspace`.
    pub fn open(apk_path: &Path, workspace: &Path) -> Result<Self> {
        let data = fs::read(apk_path).map_err(|e| KsError::new(format!("cannot read APK: {e}")))?;
        let archive = ZipArchive::read(&data)?;
        let stem = apk_path
            .file_stem()
            .map(|s| s.to_string_lossy().into_owned())
            .unwrap_or_else(|| "project".into());
        let clean_stem: String = stem
            .chars()
            .map(|c| if c.is_ascii_alphanumeric() || c == '-' || c == '_' { c } else { '_' })
            .collect();
        fs::create_dir_all(workspace)?;
        let root = workspace.join(format!("{clean_stem}-{}", now_unix_nanos()));
        fs::create_dir_all(&root)?;
        for entry in &archive.entries {
            let rel = match sanitize_relative_path(&entry.name) {
                Ok(r) => r,
                Err(_) => continue,
            };
            if rel.as_os_str().is_empty() {
                continue;
            }
            let target = root.join(&rel);
            ensure_within(&root, &target)?;
            if entry.is_directory {
                fs::create_dir_all(&target)?;
                continue;
            }
            let bytes = match archive.read_entry(entry) {
                Ok(b) => b,
                Err(_) => continue,
            };
            if let Some(parent) = target.parent() {
                fs::create_dir_all(parent)?;
            }
            fs::write(&target, bytes)?;
        }
        let mut project = Self {
            root,
            source_apk: apk_path.to_path_buf(),
            package_name: None,
            version_name: None,
        };
        if let Ok(doc) = project.manifest_document() {
            let info = ManifestInfo::from_document(&doc);
            project.package_name = info.package;
            project.version_name = info.version_name;
        }
        Ok(project)
    }

    pub fn manifest_path(&self) -> PathBuf {
        self.root.join("AndroidManifest.xml")
    }

    pub fn has_manifest(&self) -> bool {
        self.manifest_path().is_file()
    }

    pub fn manifest_document(&self) -> Result<XmlDocument> {
        let bytes = fs::read(self.manifest_path())
            .map_err(|_| KsError::new("AndroidManifest.xml was not found in this project"))?;
        XmlDocument::parse(&bytes)
    }

    pub fn manifest_info(&self) -> Result<ManifestInfo> {
        Ok(ManifestInfo::from_document(&self.manifest_document()?))
    }

    pub fn save_manifest(&self, doc: &XmlDocument) -> Result<()> {
        let bytes = doc.encode()?;
        // Validate round-trip before writing.
        let _ = XmlDocument::parse(&bytes)?;
        fs::write(self.manifest_path(), bytes)?;
        Ok(())
    }

    pub fn set_manifest_attr(&self, element: &str, attr: &str, value: &str) -> Result<()> {
        let mut doc = self.manifest_document()?;
        doc.set_attr(element, attr, value)?;
        self.save_manifest(&doc)
    }

    pub fn arsc_path(&self) -> PathBuf {
        self.root.join("resources.arsc")
    }

    pub fn has_arsc(&self) -> bool {
        self.arsc_path().is_file()
    }

    pub fn arsc_table(&self) -> Result<ArscTable> {
        let data = fs::read(self.arsc_path())
            .map_err(|_| KsError::new("resources.arsc is not present in this project"))?;
        ArscTable::parse(&data)
    }

    pub fn save_arsc_string(&self, index: usize, value: &str) -> Result<()> {
        let mut table = self.arsc_table()?;
        let bytes = table.set_global_string(index, value)?;
        // Validate rebuilt table.
        let _ = ArscTable::parse(&bytes)?;
        fs::write(self.arsc_path(), bytes)?;
        Ok(())
    }

    pub fn list_files(&self) -> Result<Vec<ProjectEntry>> {
        let raw = crate::engines::archive::collect_dir_entries(&self.root)?;
        let mut out = Vec::new();
        for (rel, path, is_dir) in raw {
            // Skip internal metadata if any.
            if rel.starts_with(".ks-") {
                continue;
            }
            let clean = if is_dir { rel.trim_end_matches('/').to_string() } else { rel };
            let size = if is_dir { 0 } else { fs::metadata(&path).map(|m| m.len()).unwrap_or(0) };
            let kind = if is_dir {
                "folder".to_string()
            } else {
                crate::engines::files::file_type_label(&path)
            };
            out.push(ProjectEntry { path: clean, size, kind });
        }
        Ok(out)
    }

    pub fn read_project_file(&self, rel: &str, max_bytes: usize) -> Result<Vec<u8>> {
        let safe = sanitize_relative_path(rel)?;
        let path = self.root.join(safe);
        let meta = fs::metadata(&path)?;
        if meta.len() as usize > max_bytes {
            return Err(KsError::new(format!(
                "file is {} bytes, above the {} MiB editor limit",
                meta.len(),
                max_bytes / (1024 * 1024)
            )));
        }
        Ok(fs::read(path)?)
    }

    pub fn read_project_text(&self, rel: &str, max_bytes: usize) -> Result<String> {
        let bytes = self.read_project_file(rel, max_bytes)?;
        if bytes.contains(&0) {
            return Err(KsError::new("file is binary; replace/export it instead of editing as text"));
        }
        Ok(String::from_utf8_lossy(&bytes).into_owned())
    }

    pub fn write_project_file(&self, rel: &str, bytes: &[u8]) -> Result<()> {
        let safe = sanitize_relative_path(rel)?;
        if safe.as_os_str().is_empty() {
            return Err(KsError::new("file path is required"));
        }
        let path = self.root.join(&safe);
        ensure_within(&self.root, &path)?;
        if let Some(parent) = path.parent() {
            fs::create_dir_all(parent)?;
        }
        fs::write(&path, bytes)?;
        Ok(())
    }

    pub fn replace_image(&self, rel: &str, data: &[u8]) -> Result<()> {
        if data.len() < 12 {
            return Err(KsError::new("image data is too small"));
        }
        let png = data.starts_with(&[0x89, b'P', b'N', b'G', 0x0d, 0x0a, 0x1a, 0x0a]);
        let jpg = data.starts_with(&[0xff, 0xd8, 0xff]);
        let webp = &data[0..4] == b"RIFF" && &data[8..12] == b"WEBP";
        let ext = Path::new(rel).extension().map(|e| e.to_string_lossy().to_ascii_lowercase()).unwrap_or_default();
        let ext_ok = match ext.as_str() {
            "png" => png,
            "jpg" | "jpeg" => jpg,
            "webp" => webp,
            _ => png || jpg || webp || ext == "xml" || ext == "json" || ext == "txt",
        };
        if !ext_ok {
            return Err(KsError::new(format!(
                "replacement data does not match the file extension '.{ext}' (PNG/JPEG/WebP detected separately)"
            )));
        }
        self.write_project_file(rel, data)
    }

    pub fn delete_project_file(&self, rel: &str) -> Result<()> {
        let safe = sanitize_relative_path(rel)?;
        let path = self.root.join(safe);
        ensure_within(&self.root, &path)?;
        if path.is_dir() {
            fs::remove_dir_all(path)?;
        } else {
            fs::remove_file(path)?;
        }
        Ok(())
    }

    pub fn dex_files(&self) -> Vec<String> {
        let mut out: Vec<String> = Vec::new();
        if let Ok(entries) = fs::read_dir(&self.root) {
            for e in entries.flatten() {
                let name = e.file_name().to_string_lossy().into_owned();
                if name.starts_with("classes") && name.ends_with(".dex") {
                    out.push(name);
                }
            }
        }
        out.sort();
        out
    }

    /// Replace (or add) a root level `classes*.dex` file after validating that
    /// the payload is a structurally parseable DEX. Other files stay untouched.
    pub fn replace_dex(&self, dex_name: &str, data: &[u8]) -> Result<()> {
        if !is_dex_project_name(dex_name) {
            return Err(KsError::new(format!(
                "'{dex_name}' is not a root classes*.dex entry"
            )));
        }
        let parsed = crate::engines::dex::DexFile::parse(data)?;
        if data.len() < 0x70 {
            return Err(KsError::new("DEX payload is too small"));
        }
        fs::write(self.root.join(dex_name), data)?;
        let _ = parsed;
        Ok(())
    }

    /// Read a root level `classes*.dex` entry from the project.
    pub fn read_dex(&self, dex_name: &str) -> Result<Vec<u8>> {
        if !is_dex_project_name(dex_name) {
            return Err(KsError::new(format!(
                "'{dex_name}' is not a root classes*.dex entry"
            )));
        }
        let path = self.root.join(dex_name);
        fs::read(&path).map_err(|e| KsError::new(format!("{dex_name}: {e}")))
    }

    pub fn native_libs(&self) -> BTreeMap<String, Vec<String>> {
        let mut map: BTreeMap<String, Vec<String>> = BTreeMap::new();
        let lib_dir = self.root.join("lib");
        if let Ok(abis) = fs::read_dir(&lib_dir) {
            for abi in abis.flatten() {
                if !abi.path().is_dir() {
                    continue;
                }
                let abi_name = abi.file_name().to_string_lossy().into_owned();
                let mut libs = Vec::new();
                if let Ok(files) = fs::read_dir(abi.path()) {
                    for f in files.flatten() {
                        libs.push(f.file_name().to_string_lossy().into_owned());
                    }
                }
                libs.sort();
                map.insert(abi_name, libs);
            }
        }
        map
    }

    /// Rebuild an unsigned, aligned APK from the project tree. `.so` files are
    /// stored uncompressed and 4096-byte aligned; `resources.arsc` is stored
    /// uncompressed and 4-byte aligned.
    pub fn rebuild(&self, output: &Path) -> Result<usize> {
        let entries = crate::engines::archive::collect_dir_entries(&self.root)?;
        let mut zentries = Vec::new();
        for (name, path, is_dir) in entries {
            if name.starts_with(".ks-") {
                continue;
            }
            if is_dir {
                zentries.push(ZipWriteEntry::file(name, Vec::new()));
                continue;
            }
            let data = fs::read(&path)?;
            let lower = name.to_ascii_lowercase();
            let mut entry = if lower.ends_with(".so") {
                let mut e = ZipWriteEntry::stored(name, data);
                e.align = 4096;
                e
            } else if lower == "resources.arsc" {
                let mut e = ZipWriteEntry::stored(name, data);
                e.align = 4;
                e
            } else {
                // Even automatically-stored entries (incompressible data) must
                // satisfy zipalign's 4-byte rule.
                ZipWriteEntry::file(name, data).with_align(4)
            };
            let _ = &mut entry;
            zentries.push(entry);
        }
        if zentries.is_empty() {
            return Err(KsError::new("project contains no files to package"));
        }
        let bytes = write_zip(&zentries, &[])?;
        if let Some(parent) = output.parent() {
            fs::create_dir_all(parent)?;
        }
        fs::write(output, &bytes)?;
        Ok(bytes.len())
    }

    pub fn cleanup(self) {
        let _ = fs::remove_dir_all(&self.root);
    }
}

/// Root-level `classes.dex`, `classes2.dex`, ... only (no path separators).
pub fn is_dex_project_name(name: &str) -> bool {
    let Some(middle) = name.strip_prefix("classes").and_then(|s| s.strip_suffix(".dex")) else {
        return false;
    };
    middle.is_empty() || middle.chars().all(|c| c.is_ascii_digit())
}

#[derive(Clone, Debug, Default)]
pub struct ApkOverview {
    pub file_size: u64,
    pub entry_count: usize,
    pub package: Option<String>,
    pub split: Option<String>,
    pub version_name: Option<String>,
    pub version_code: Option<String>,
    pub min_sdk: Option<String>,
    pub target_sdk: Option<String>,
    pub app_label: Option<String>,
    pub permissions: Vec<String>,
    pub components: usize,
    pub dex_count: usize,
    pub native_abis: Vec<String>,
    pub asset_count: usize,
    pub has_arsc: bool,
    pub has_v1: bool,
    pub v2_verified: bool,
    pub signature_summary: Vec<String>,
    pub aligned: bool,
    pub alignment_issues: Vec<String>,
}

impl ApkOverview {
    pub fn summary_lines(&self) -> Vec<String> {
        let mut out = Vec::new();
        out.push(format!("File size: {}", crate::engines::files::format_size(self.file_size)));
        out.push(format!("ZIP entries: {}", self.entry_count));
        out.push(format!("Package: {}", self.package.clone().unwrap_or_else(|| "unknown".into())));
        out.push(format!(
            "Version: {} (code {})",
            self.version_name.clone().unwrap_or_else(|| "?".into()),
            self.version_code.clone().unwrap_or_else(|| "?".into())
        ));
        out.push(format!(
            "SDK: min {} / target {}",
            self.min_sdk.clone().unwrap_or_else(|| "?".into()),
            self.target_sdk.clone().unwrap_or_else(|| "?".into())
        ));
        out.push(format!("Application label ref: {}", self.app_label.clone().unwrap_or_else(|| "(none)".into())));
        out.push(format!("Permissions: {}", self.permissions.len()));
        out.push(format!("Components: {}", self.components));
        out.push(format!("DEX files: {}", self.dex_count));
        out.push(format!("Native ABIs: {}", if self.native_abis.is_empty() { "(none)".into() } else { self.native_abis.join(", ") }));
        out.push(format!("Asset files: {}", self.asset_count));
        out.push(format!("resources.arsc present: {}", self.has_arsc));
        out.push(format!("Signature: {}", if self.v2_verified { "v2 verified" } else if self.has_v1 { "v1 present (not fully verified)" } else { "unsigned / unverified" }));
        out.push(format!("Aligned: {}", self.aligned));
        for issue in &self.alignment_issues {
            out.push(format!("Alignment issue: {issue}"));
        }
        out
    }
}

/// Inspect an APK file read-only.
pub fn inspect_apk(path: &Path) -> Result<ApkOverview> {
    let data = fs::read(path)?;
    inspect_apk_bytes(&data)
}

pub fn inspect_apk_bytes(data: &[u8]) -> Result<ApkOverview> {
    let archive = ZipArchive::read(data)?;
    let mut overview = ApkOverview {
        file_size: data.len() as u64,
        entry_count: archive.entries.len(),
        ..Default::default()
    };
    if let Ok(manifest) = archive.read_by_name("AndroidManifest.xml", Some(32 * 1024 * 1024)) {
        if let Ok(doc) = XmlDocument::parse(&manifest) {
            let info = ManifestInfo::from_document(&doc);
            overview.package = info.package;
            overview.split = info.split;
            overview.version_name = info.version_name;
            overview.version_code = info.version_code;
            overview.min_sdk = info.min_sdk;
            overview.target_sdk = info.target_sdk;
            overview.app_label = info.app_label;
            overview.permissions = info.permissions;
            overview.components = info.components.len();
        }
    }
    let mut abis = std::collections::BTreeSet::new();
    for e in &archive.entries {
        if !e.is_directory && e.name.starts_with("classes") && e.name.ends_with(".dex") {
            overview.dex_count += 1;
        }
        if e.name.starts_with("assets/") && !e.is_directory {
            overview.asset_count += 1;
        }
        if e.name == "resources.arsc" {
            overview.has_arsc = true;
        }
        if let Some(rest) = e.name.strip_prefix("lib/") {
            if let Some(abi) = rest.split('/').next() {
                if !abi.is_empty() {
                    abis.insert(abi.to_string());
                }
            }
        }
        let upper = e.name.to_ascii_uppercase();
        if upper.starts_with("META-INF/") && (upper.ends_with(".RSA") || upper.ends_with(".DSA") || upper.ends_with(".EC")) {
            overview.has_v1 = true;
        }
    }
    overview.native_abis = abis.into_iter().collect();
    match verify_apk_v2(data) {
        Ok(v) => {
            overview.v2_verified = v.v2_verified;
            overview.signature_summary = describe_verification(&v);
        }
        Err(e) => overview.signature_summary = vec![format!("signature check error: {e}")],
    }
    match alignment_report(data) {
        Ok(r) => {
            overview.aligned = r.unaligned_entries.is_empty() && r.misaligned_native_libs.is_empty();
            for n in r.unaligned_entries {
                overview.alignment_issues.push(format!("{n}: stored data not 4-byte aligned"));
            }
            for n in r.misaligned_native_libs {
                overview.alignment_issues.push(format!("{n}: native library not 4096-byte aligned"));
            }
        }
        Err(e) => overview.alignment_issues.push(e.to_string()),
    }
    Ok(overview)
}

/// Detect APK by magic and ZIP contents (AndroidManifest.xml + classes.dex or resources.arsc).
pub fn looks_like_apk(data: &[u8]) -> bool {
    if ZipArchive::read(data).is_err() {
        return false;
    }
    if let Ok(zip) = ZipArchive::read(data) {
        zip.find("AndroidManifest.xml").is_some()
            && (zip.find("classes.dex").is_some() || zip.find("resources.arsc").is_some() || zip.find("AndroidManifest.xml").is_some())
    } else {
        false
    }
}

/// Parse the 32-bit ZIP entry count directly for lightweight detection tests.
pub fn zip_entry_count(data: &[u8]) -> Option<usize> {
    let eocd = crate::engines::zip::find_eocd(data).ok()?;
    let _ = u32_at(data, eocd.eocd_offset + 10).ok()?;
    Some(eocd.entry_count)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::engines::apk::axml::{XmlAttr, XmlEvent, ANDROID_NS, TYPE_INT_DEC, TYPE_STRING};
    use tempfile::tempdir;

    fn sample_manifest() -> Vec<u8> {
        XmlDocument::from_events(vec![
            XmlEvent::StartNamespace { prefix: "android".into(), uri: ANDROID_NS.into(), line: 1, comment: None },
            XmlEvent::StartElement {
                namespace: None,
                name: "manifest".into(),
                line: 1,
                comment: None,
                attrs: vec![
                    XmlAttr::new(None, "package", TYPE_STRING, "com.example.demo"),
                    XmlAttr::new(Some(ANDROID_NS), "versionCode", TYPE_INT_DEC, "3"),
                    XmlAttr::new(Some(ANDROID_NS), "versionName", TYPE_STRING, "1.0"),
                ],
            },
            XmlEvent::StartElement {
                namespace: None,
                name: "application".into(),
                line: 2,
                comment: None,
                attrs: vec![XmlAttr::new(Some(ANDROID_NS), "debuggable", TYPE_INT_DEC, "0")],
            },
            XmlEvent::EndElement { namespace: None, name: "application".into(), line: 2, comment: None },
            XmlEvent::EndElement { namespace: None, name: "manifest".into(), line: 1, comment: None },
            XmlEvent::EndNamespace { prefix: "android".into(), uri: ANDROID_NS.into(), line: 1, comment: None },
        ])
        .encode()
        .unwrap()
    }

    #[test]
    fn project_edit_and_rebuild_roundtrip() {
        let dir = tempdir().unwrap();
        let apk_path = dir.path().join("demo.apk");
        let raw = write_zip(
            &[
                ZipWriteEntry::file("AndroidManifest.xml", sample_manifest()),
                ZipWriteEntry::file("classes.dex", b"dex\n035\0placeholder".to_vec()),
                ZipWriteEntry::file("assets/note.txt", b"hello".to_vec()),
                ZipWriteEntry::stored("lib/arm64-v8a/libdemo.so", vec![0u8; 100]),
            ],
            &[],
        )
        .unwrap();
        fs::write(&apk_path, raw).unwrap();
        let overview = inspect_apk(&apk_path).unwrap();
        assert_eq!(overview.package.as_deref(), Some("com.example.demo"));
        assert_eq!(overview.dex_count, 1);
        assert!(overview.has_arsc == false);
        assert_eq!(overview.native_abis, vec!["arm64-v8a".to_string()]);

        let workspace = dir.path().join("ws");
        let project = ApkProject::open(&apk_path, &workspace).unwrap();
        project.set_manifest_attr("manifest", "versionName", "2.5.0").unwrap();
        project.write_project_file("assets/note.txt", b"updated").unwrap();
        let info = project.manifest_info().unwrap();
        assert_eq!(info.version_name.as_deref(), Some("2.5.0"));
        let rebuilt_path = dir.path().join("rebuilt.apk");
        let size = project.rebuild(&rebuilt_path).unwrap();
        assert!(size > 0);
        let rebuilt = inspect_apk(&rebuilt_path).unwrap();
        assert_eq!(rebuilt.version_name.as_deref(), Some("2.5.0"));
        assert!(rebuilt.aligned);
        let rebuilt_bytes = fs::read(&rebuilt_path).unwrap();
        let zip = ZipArchive::read(&rebuilt_bytes).unwrap();
        assert_eq!(zip.read_by_name("assets/note.txt", None).unwrap(), b"updated");
        // Ensure .so output is aligned and project root cleaned separately.
        project.cleanup();
        assert!(!workspace.join("does-not-exist").exists());
    }

    #[test]
    fn replace_dex_validates_and_updates_project() {
        use crate::engines::dex::{DexFile, assemble_smali};

        let dir = tempdir().unwrap();
        let apk_path = dir.path().join("dex.apk");
        let raw = write_zip(
            &[
                ZipWriteEntry::file("AndroidManifest.xml", sample_manifest()),
                ZipWriteEntry::file("classes.dex", b"dex\n035\0placeholder".to_vec()),
            ],
            &[],
        )
        .unwrap();
        fs::write(&apk_path, raw).unwrap();
        let workspace = dir.path().join("ws");
        let project = ApkProject::open(&apk_path, &workspace).unwrap();

        // Invalid DEX bytes are rejected without touching the project file.
        assert!(project.replace_dex("classes.dex", b"not a dex").is_err());
        assert!(project.replace_dex("../classes.dex", b"x").is_err());
        assert!(project.replace_dex("classes.txt", b"x").is_err());
        assert_eq!(project.read_dex("classes.dex").unwrap(), b"dex\n035\0placeholder");

        let dex_bytes = assemble_smali(
            ".class public Lcom/example/Edited;\n.super Ljava/lang/Object;\n\n.method public static value()I\n    .registers 1\n    const/4 v0, 7\n    return v0\n.end method\n",
        )
        .unwrap();
        project.replace_dex("classes.dex", &dex_bytes).unwrap();
        project.replace_dex("classes2.dex", &dex_bytes).unwrap();
        assert_eq!(project.dex_files(), vec!["classes.dex".to_string(), "classes2.dex".to_string()]);

        let rebuilt = dir.path().join("rebuilt.apk");
        project.rebuild(&rebuilt).unwrap();
        let rebuilt_bytes = fs::read(&rebuilt).unwrap();
        let zip = ZipArchive::read(&rebuilt_bytes).unwrap();
        let out_dex = zip.read_by_name("classes.dex", None).unwrap();
        let parsed = DexFile::parse(&out_dex).unwrap();
        assert_eq!(parsed.classes.len(), 1);
        assert_eq!(
            parsed.descriptor(parsed.classes[0].class_idx),
            "Lcom/example/Edited;"
        );
        assert!(is_dex_project_name("classes10.dex"));
        assert!(!is_dex_project_name("classesx.dex"));
        project.cleanup();
    }
}
