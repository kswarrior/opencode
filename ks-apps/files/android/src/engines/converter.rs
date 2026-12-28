//! Honest, content-driven package format detection and conversion.
//!
//! Supported conversions are real transformations:
//! - DEX -> Smali folder/ZIP (disassembly)
//! - Smali folder/ZIP -> DEX (built-in assembler, with explicit unsupported
//!   construct errors instead of silent drops)
//! - APK/XAPK/APKS/APKM/AAB/ZIP -> extracted folder (safe path handling)
//! - APK or APK split container (XAPK/APKS/APKM) -> XAPK container with a
//!   generated `manifest.json` and preserved OBB expansions
//!
//! Unsupported conversions (for example AAB -> APK, or writing APKS `toc.pb`
//! without bundletool) return a clear error and never merely rename files.

use std::collections::{BTreeMap, BTreeSet};
use std::fs;
use std::path::Path;
use std::sync::atomic::{AtomicBool, Ordering};

use serde::{Deserialize, Serialize};

use crate::core::error::{KsError, Result};
use crate::engines::apk::axml::XmlDocument;
use crate::engines::apk::project::{inspect_apk_bytes, ApkOverview};
use crate::engines::archive::collect_dir_entries;
use crate::engines::dex::{assemble_smali, build_dex, parse_smali_class, BuildClass, DexFile};
use crate::engines::files::format_size;
use crate::engines::security::{ensure_within, sanitize_relative_path};
use crate::engines::zip::{write_zip, ZipArchive, ZipWriteEntry};

pub const MAX_EXTRACT_TOTAL: u64 = 16 * 1024 * 1024 * 1024;
pub const MAX_EXTRACT_ENTRIES: usize = 250_000;

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum PackageFormat {
    Apk,
    Xapk,
    Apks,
    Apkm,
    Aab,
    Dex,
    SmaliDir,
    SmaliZip,
    Zip,
    #[default]
    Unknown,
}

impl PackageFormat {
    pub fn label(self) -> &'static str {
        match self {
            Self::Apk => "Android APK",
            Self::Xapk => "XAPK package",
            Self::Apks => "APKS bundle",
            Self::Apkm => "APKM bundle",
            Self::Aab => "Android App Bundle (AAB)",
            Self::Dex => "Dalvik DEX",
            Self::SmaliDir => "Smali source folder",
            Self::SmaliZip => "Smali source ZIP",
            Self::Zip => "ZIP archive",
            Self::Unknown => "Unknown / unsupported",
        }
    }

    pub fn description(self) -> &'static str {
        match self {
            Self::Apk => "Android application package (ZIP with AndroidManifest.xml)",
            Self::Xapk => "APK set with manifest.json and optional OBB expansions",
            Self::Apks => "Android App Bundle APK set (contains toc.pb)",
            Self::Apkm => "APKMirror-style APK bundle (contains info.json)",
            Self::Aab => "Android App Bundle source (protobuf manifest/resources)",
            Self::Dex => "Dalvik executable bytecode",
            Self::SmaliDir => "Folder containing .smali class sources",
            Self::SmaliZip => "ZIP archive containing .smali sources",
            Self::Zip => "Generic ZIP archive",
            Self::Unknown => "Not a recognized package or supported source",
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum ConvertTarget {
    ExtractFolder,
    SmaliFolder,
    SmaliZip,
    Dex,
    Xapk,
}

impl ConvertTarget {
    pub fn label(self) -> &'static str {
        match self {
            Self::ExtractFolder => "Extract to folder",
            Self::SmaliFolder => "DEX → Smali folder",
            Self::SmaliZip => "Smali ZIP",
            Self::Dex => "Smali → DEX",
            Self::Xapk => "Repackage as XAPK",
        }
    }

    pub fn is_directory_output(self) -> bool {
        matches!(self, Self::ExtractFolder | Self::SmaliFolder)
    }
}

/// Content-based detection. Never relies on file extensions alone.
pub fn detect_format(path: &Path) -> Result<PackageFormat> {
    if path.is_dir() {
        let entries = collect_dir_entries(path)?;
        if entries
            .iter()
            .any(|(_, p, is_dir)| !is_dir && p.extension().map(|e| e.eq_ignore_ascii_case("smali")).unwrap_or(false))
        {
            return Ok(PackageFormat::SmaliDir);
        }
        return Ok(PackageFormat::Unknown);
    }
    let data = fs::read(path).map_err(|e| KsError::new(format!("cannot read input: {e}")))?;
    detect_format_bytes(&data)
}

pub fn detect_format_bytes(data: &[u8]) -> Result<PackageFormat> {
    if data.len() >= 8 && &data[0..4] == b"dex\n" {
        return Ok(PackageFormat::Dex);
    }
    let Ok(archive) = ZipArchive::read(data) else {
        return Ok(PackageFormat::Unknown);
    };
    let names: BTreeSet<&str> = archive.entries.iter().map(|e| e.name.as_str()).collect();
    let has_apk = archive
        .entries
        .iter()
        .any(|e| !e.is_directory && e.name.to_ascii_lowercase().ends_with(".apk"));
    if names.contains("BundleConfig.pb")
        || names.iter().any(|n| n.starts_with("base/manifest/") || n.starts_with("base/dex/"))
        || (names.contains("manifest/AndroidManifest.xml") && !names.contains("AndroidManifest.xml"))
    {
        return Ok(PackageFormat::Aab);
    }
    if names.contains("toc.pb") {
        return Ok(PackageFormat::Apks);
    }
    if names.contains("AndroidManifest.xml") {
        return Ok(PackageFormat::Apk);
    }
    if names.contains("info.json") && has_apk {
        return Ok(PackageFormat::Apkm);
    }
    if names.contains("manifest.json") && has_apk {
        return Ok(PackageFormat::Xapk);
    }
    if archive
        .entries
        .iter()
        .any(|e| !e.is_directory && e.name.ends_with(".smali"))
    {
        return Ok(PackageFormat::SmaliZip);
    }
    Ok(PackageFormat::Zip)
}

#[derive(Clone, Debug)]
pub struct ContainerApk {
    pub file: String,
    pub size: u64,
    pub package: Option<String>,
    pub split: Option<String>,
    pub version_name: Option<String>,
    pub overview: ApkOverview,
}

#[derive(Clone, Debug, Default)]
pub struct ContainerInfo {
    pub format: PackageFormat,
    pub entry_count: usize,
    pub apks: Vec<ContainerApk>,
    pub obbs: Vec<String>,
    pub dex_files: Vec<String>,
    pub notes: Vec<String>,
}

pub fn inspect_container(path: &Path) -> Result<ContainerInfo> {
    let format = detect_format(path)?;
    if path.is_dir() {
        let entries = collect_dir_entries(path)?;
        let count = entries.iter().filter(|(_, _, d)| !*d).count();
        return Ok(ContainerInfo {
            format,
            entry_count: count,
            notes: vec!["Directory inspected; only .smali file count is shown here.".into()],
            ..Default::default()
        });
    }
    let data = fs::read(path)?;
    if format == PackageFormat::Dex {
        let dex = DexFile::parse(&data)?;
        let mut notes = dex.summary_lines();
        notes.push("DEX can be disassembled to Smali and assembled back in the Converter.".into());
        return Ok(ContainerInfo {
            format,
            entry_count: 1,
            notes,
            ..Default::default()
        });
    }
    let archive = ZipArchive::read(&data)?;
    let mut info = ContainerInfo {
        format,
        entry_count: archive.entries.len(),
        ..Default::default()
    };
    if format == PackageFormat::Apk {
        let overview = inspect_apk_bytes(&data)?;
        let file = path
            .file_name()
            .map(|s| s.to_string_lossy().into_owned())
            .unwrap_or_else(|| "app.apk".into());
        info.apks.push(ContainerApk {
            file,
            size: data.len() as u64,
            package: overview.package.clone(),
            split: overview.split.clone(),
            version_name: overview.version_name.clone(),
            overview,
        });
    }
    for e in &archive.entries {
        if e.is_directory {
            continue;
        }
        if format == PackageFormat::Apk {
            // Still collect DEX/asset-ish summaries for the top-level APK itself.
            let lower = e.name.to_ascii_lowercase();
            if lower.ends_with(".dex") {
                info.dex_files.push(e.name.clone());
            }
            continue;
        }
        let lower = e.name.to_ascii_lowercase();
        if lower.ends_with(".apk") {
            match archive.read_entry(e) {
                Ok(bytes) => match inspect_apk_bytes(&bytes) {
                    Ok(overview) => info.apks.push(ContainerApk {
                        file: e.name.clone(),
                        size: bytes.len() as u64,
                        package: overview.package.clone(),
                        split: overview.split.clone(),
                        version_name: overview.version_name.clone(),
                        overview,
                    }),
                    Err(err) => info.notes.push(format!("{}: not a valid APK ({err})", e.name)),
                },
                Err(err) => info.notes.push(format!("{}: cannot read APK entry ({err})", e.name)),
            }
        } else if lower.ends_with(".obb") {
            info.obbs.push(e.name.clone());
        } else if lower.ends_with(".dex") {
            info.dex_files.push(e.name.clone());
        }
    }
    match format {
        PackageFormat::Apk => {
            if let Some(a) = info.apks.first() {
                info.notes.extend(a.overview.summary_lines());
            }
        }
        PackageFormat::Xapk => {
            info.notes.push("XAPK container: APK splits and OBB expansions can be extracted or repackaged as XAPK.".into());
        }
        PackageFormat::Apks => {
            info.notes.push("APKS container (toc.pb). You can extract splits or repackage as XAPK; generating a new APKS requires bundletool.".into());
        }
        PackageFormat::Apkm => {
            info.notes.push("APKM container (info.json). You can extract APKs or repackage as XAPK.".into());
        }
        PackageFormat::Aab => {
            info.notes.push("AAB detected. Building installable APK splits from AAB requires compiling protobuf resources/manifest and bundletool, which is not bundled; use Extract to folder to inspect DEX/assets, or export Smali code.".into());
        }
        _ => {}
    }
    Ok(info)
}

pub fn convert_targets_for(format: PackageFormat) -> Vec<ConvertTarget> {
    match format {
        PackageFormat::Apk => vec![ConvertTarget::ExtractFolder, ConvertTarget::Xapk],
        PackageFormat::Xapk | PackageFormat::Apks | PackageFormat::Apkm => {
            vec![ConvertTarget::ExtractFolder, ConvertTarget::Xapk]
        }
        PackageFormat::Aab => vec![ConvertTarget::ExtractFolder],
        PackageFormat::Dex => vec![ConvertTarget::SmaliFolder, ConvertTarget::SmaliZip],
        PackageFormat::SmaliDir => vec![ConvertTarget::Dex, ConvertTarget::SmaliZip],
        PackageFormat::SmaliZip => vec![
            ConvertTarget::Dex,
            ConvertTarget::SmaliFolder,
            ConvertTarget::ExtractFolder,
        ],
        PackageFormat::Zip => vec![ConvertTarget::ExtractFolder],
        PackageFormat::Unknown => Vec::new(),
    }
}

pub fn output_hint(target: ConvertTarget) -> &'static str {
    match target {
        ConvertTarget::ExtractFolder | ConvertTarget::SmaliFolder => "Choose a destination folder",
        ConvertTarget::SmaliZip => "Output .zip file",
        ConvertTarget::Dex => "Output .dex file",
        ConvertTarget::Xapk => "Output .xapk file",
    }
}

fn check_cancel(cancel: Option<&AtomicBool>) -> Result<()> {
    if let Some(c) = cancel {
        if c.load(Ordering::Relaxed) {
            return Err(KsError::new("operation cancelled"));
        }
    }
    Ok(())
}

/// Perform the selected conversion. Returns a human-readable report.
pub fn convert_path(
    input: &Path,
    target: ConvertTarget,
    output: &Path,
    cancel: Option<&AtomicBool>,
) -> Result<String> {
    let format = detect_format(input)?;
    if format == PackageFormat::Unknown {
        return Err(KsError::new(
            "input was not recognized as APK/XAPK/APKS/APKM/AAB/DEX/Smali/ZIP (detection is content-based)",
        ));
    }
    if !convert_targets_for(format).contains(&target) {
        return Err(KsError::new(format!(
            "{} → {} is not supported. {}",
            format.label(),
            target.label(),
            unsupported_reason(format, target)
        )));
    }
    check_cancel(cancel)?;
    match (format, target) {
        (PackageFormat::Dex, ConvertTarget::SmaliFolder) => {
            let data = fs::read(input)?;
            dex_to_smali_dir(&data, output, cancel)
        }
        (PackageFormat::Dex, ConvertTarget::SmaliZip) => {
            let data = fs::read(input)?;
            dex_to_smali_zip(&data, output, cancel)
        }
        (PackageFormat::SmaliDir, ConvertTarget::Dex) => {
            let classes = load_smali_dir(input)?;
            write_dex_from_classes(classes, output)
        }
        (PackageFormat::SmaliDir, ConvertTarget::SmaliZip) => {
            smali_dir_to_zip(input, output, cancel)
        }
        (PackageFormat::SmaliZip, ConvertTarget::Dex) => {
            let data = fs::read(input)?;
            let classes = load_smali_zip(&data)?;
            write_dex_from_classes(classes, output)
        }
        (PackageFormat::SmaliZip, ConvertTarget::SmaliFolder | ConvertTarget::ExtractFolder) => {
            let data = fs::read(input)?;
            extract_zip_bytes_to_dir(&data, output, cancel)
        }
        (PackageFormat::Apk, ConvertTarget::ExtractFolder) => {
            let data = fs::read(input)?;
            extract_zip_bytes_to_dir(&data, output, cancel)
        }
        (PackageFormat::Apk, ConvertTarget::Xapk) => {
            let data = fs::read(input)?;
            write_xapk_from_apks(&[("base.apk".to_string(), data)], &[], output)
        }
        (PackageFormat::Xapk | PackageFormat::Apks | PackageFormat::Apkm, ConvertTarget::ExtractFolder) => {
            let data = fs::read(input)?;
            extract_zip_bytes_to_dir(&data, output, cancel)
        }
        (PackageFormat::Aab | PackageFormat::Zip, ConvertTarget::ExtractFolder) => {
            let data = fs::read(input)?;
            extract_zip_bytes_to_dir(&data, output, cancel)
        }
        (PackageFormat::Xapk | PackageFormat::Apks | PackageFormat::Apkm, ConvertTarget::Xapk) => {
            let data = fs::read(input)?;
            let (apks, obbs) = collect_container_apks(&data, format, cancel)?;
            write_xapk_from_apks(&apks, &obbs, output)
        }
        _ => Err(KsError::new(format!(
            "{} → {} is not supported. {}",
            format.label(),
            target.label(),
            unsupported_reason(format, target)
        ))),
    }
}

pub fn unsupported_reason(source: PackageFormat, target: ConvertTarget) -> String {
    match (source, target) {
        (PackageFormat::Aab, ConvertTarget::Xapk)
        | (PackageFormat::Aab, ConvertTarget::ExtractFolder) => {
            "AAB resources and manifest are protobuf-encoded; producing installable APKs requires Android SDK/bundletool compilation, so KS Files reports this instead of renaming files.".into()
        }
        (PackageFormat::Aab, _) => {
            "AAB → APK/Smali requires compiling protobuf resources and DEX packaging (bundletool/Android SDK). Extract the AAB folder and open its DEX files with the DEX editor instead.".into()
        }
        (_, ConvertTarget::Xapk) if source == PackageFormat::Xapk => {
            "XAPK repackaging is supported.".into()
        }
        (PackageFormat::Apk, ConvertTarget::SmaliFolder)
        | (PackageFormat::Apk, ConvertTarget::SmaliZip)
        | (PackageFormat::Apk, ConvertTarget::Dex)
        | (PackageFormat::Xapk, ConvertTarget::Dex)
        | (PackageFormat::Apks, ConvertTarget::Dex)
        | (PackageFormat::Apkm, ConvertTarget::Dex) => {
            "Extract the container or DEX files first, then convert the DEX to/from Smali.".into()
        }
        (_, ConvertTarget::Xapk) => {
            "This source does not contain APK files that can form an XAPK set.".into()
        }
        _ => {
            "That conversion is not implemented; no extension-only renaming is performed.".into()
        }
    }
}

fn extract_zip_bytes_to_dir(
    data: &[u8],
    output: &Path,
    cancel: Option<&AtomicBool>,
) -> Result<String> {
    let archive = ZipArchive::read(data)?;
    if archive.entries.len() > MAX_EXTRACT_ENTRIES {
        return Err(KsError::new("archive has too many entries for safe extraction"));
    }
    fs::create_dir_all(output)?;
    let mut total = 0u64;
    let mut files = 0usize;
    for entry in &archive.entries {
        check_cancel(cancel)?;
        let safe = sanitize_relative_path(&entry.name)?;
        if safe.as_os_str().is_empty() {
            continue;
        }
        let target = output.join(&safe);
        ensure_within(output, &target)?;
        if entry.is_directory {
            fs::create_dir_all(&target)?;
            continue;
        }
        let bytes = archive.read_entry(entry)?;
        total = total.saturating_add(bytes.len() as u64);
        if total > MAX_EXTRACT_TOTAL {
            return Err(KsError::new("extraction exceeds the 16 GiB safety limit"));
        }
        if let Some(parent) = target.parent() {
            fs::create_dir_all(parent)?;
        }
        fs::write(&target, bytes)?;
        files += 1;
    }
    Ok(format!(
        "Extracted {} file(s) ({}) to {}",
        files,
        format_size(total),
        output.display()
    ))
}

/// Read all APK and OBB entries from a split container. When an APKS includes
/// both `splits/` and `standalones/`, standalone variants are ignored so the
/// resulting XAPK contains a coherent split set.
fn collect_container_apks(
    data: &[u8],
    format: PackageFormat,
    cancel: Option<&AtomicBool>,
) -> Result<(Vec<(String, Vec<u8>)>, Vec<(String, Vec<u8>)>)> {
    let archive = ZipArchive::read(data)?;
    let apk_paths: Vec<String> = archive
        .entries
        .iter()
        .filter(|e| !e.is_directory && e.name.to_ascii_lowercase().ends_with(".apk"))
        .map(|e| e.name.clone())
        .collect();
    let has_splits = apk_paths
        .iter()
        .any(|p| p.starts_with("splits/") || p.contains("/splits/"));
    let mut apks: Vec<(String, Vec<u8>)> = Vec::new();
    let mut used_names: BTreeSet<String> = BTreeSet::new();
    for e in &archive.entries {
        check_cancel(cancel)?;
        if e.is_directory {
            continue;
        }
        let lower = e.name.to_ascii_lowercase();
        if lower.ends_with(".apk") {
            if has_splits
                && (e.name.starts_with("standalones/")
                    || e.name.contains("/standalones/")
                    || e.name == "universal.apk")
            {
                continue;
            }
            let base = Path::new(&e.name)
                .file_name()
                .map(|s| s.to_string_lossy().into_owned())
                .ok_or_else(|| KsError::new("invalid APK entry name"))?;
            let mut name = base;
            let mut counter = 2;
            while !used_names.insert(name.clone()) {
                name = format!("split_{counter}_{}", Path::new(&e.name).file_name().map(|s| s.to_string_lossy()).unwrap_or_default());
                counter += 1;
            }
            let bytes = archive.read_entry(e)?;
            // Validate each APK before packaging it.
            inspect_apk_bytes(&bytes)
                .map_err(|err| KsError::new(format!("{} is not a valid APK: {err}", e.name)))?;
            apks.push((name, bytes));
        } else if lower.ends_with(".obb") {
            let mut path = e.name.clone();
            if let Ok(safe) = sanitize_relative_path(&path) {
                path = safe.to_string_lossy().replace('\\', "/");
            }
            let bytes = archive.read_entry(e)?;
            apks.len(); // no-op
            // OBBs are returned separately below.
            let _ = bytes;
        }
    }
    let mut obbs: Vec<(String, Vec<u8>)> = Vec::new();
    for e in &archive.entries {
        if !e.is_directory && e.name.to_ascii_lowercase().ends_with(".obb") {
            let path = sanitize_relative_path(&e.name)
                .map(|p| p.to_string_lossy().replace('\\', "/"))
                .unwrap_or_else(|_| e.name.replace('\\', "/"));
            obbs.push((path, archive.read_entry(e)?));
        }
    }
    if apks.is_empty() {
        return Err(KsError::new(format!(
            "{} container has no APK entries to package",
            format.label()
        )));
    }
    apks.sort_by(|a, b| {
        let ab = a.0.starts_with("base");
        let bb = b.0.starts_with("base");
        bb.cmp(&ab).then_with(|| a.0.cmp(&b.0))
    });
    Ok((apks, obbs))
}

#[derive(Serialize, Deserialize, Clone, Debug)]
struct XapkSplit {
    file: String,
    id: String,
}

#[derive(Serialize, Deserialize, Clone, Debug)]
struct XapkExpansion {
    file: String,
    install_location: String,
    install_path: String,
}

#[derive(Serialize, Deserialize, Clone, Debug)]
struct XapkManifest {
    xapk_version: u32,
    package_name: String,
    name: String,
    version_code: String,
    version_name: String,
    min_sdk_version: String,
    target_sdk_version: String,
    permissions: Vec<String>,
    split_apks: Vec<XapkSplit>,
    #[serde(default)]
    expansions: Vec<XapkExpansion>,
}

fn split_id_from(apk_overview: &ApkOverview, file: &str) -> String {
    if let Some(s) = &apk_overview.split {
        if !s.is_empty() {
            return s.clone();
        }
    }
    let stem = Path::new(file)
        .file_stem()
        .map(|s| s.to_string_lossy().into_owned())
        .unwrap_or_else(|| file.to_string());
    if stem.eq_ignore_ascii_case("base") || stem.eq_ignore_ascii_case("base-master") {
        "base".into()
    } else {
        stem
    }
}

/// Create an XAPK archive from APK payloads and optional OBB payloads.
pub fn write_xapk_from_apks(
    apks: &[(String, Vec<u8>)],
    obbs: &[(String, Vec<u8>)],
    output: &Path,
) -> Result<String> {
    if apks.is_empty() {
        return Err(KsError::new("cannot build an XAPK without any APK"));
    }
    let mut inspected: Vec<(&str, &[u8], ApkOverview, u64)> = Vec::new();
    for (name, bytes) in apks {
        let overview = inspect_apk_bytes(bytes)
            .map_err(|e| KsError::new(format!("{name} is not a valid APK: {e}")))?;
        inspected.push((name.as_str(), bytes.as_slice(), overview, bytes.len() as u64));
    }
    let packages: BTreeSet<Option<String>> = inspected.iter().map(|x| x.2.package.clone()).collect();
    if packages.len() > 1 {
        return Err(KsError::new(format!(
            "APK splits have mismatched package names: {}",
            packages
                .iter()
                .map(|p| p.clone().unwrap_or_else(|| "(unknown)".into()))
                .collect::<Vec<_>>()
                .join(", ")
        )));
    }
    // Select base APK: manifest has no split attribute and filename contains base.
    let base = inspected
        .iter()
        .find(|x| x.2.split.is_none() && x.0.to_ascii_lowercase().contains("base"))
        .or_else(|| inspected.iter().find(|x| x.2.split.is_none()))
        .or_else(|| {
            inspected
                .iter()
                .find(|x| x.0.to_ascii_lowercase().contains("base"))
        })
        .ok_or_else(|| KsError::new("no base APK found in APK set"))?;
    let mut split_apks = Vec::new();
    let mut zentries: Vec<ZipWriteEntry> = Vec::new();
    let mut seen_files: BTreeSet<String> = BTreeSet::new();
    for (name, bytes, overview, _) in inspected.iter() {
        let file = if *name == base.0 {
            // Keep base APK filename clear for tooling compatibility.
            "base.apk".to_string()
        } else if *name == "base.apk" {
            "base.apk".to_string()
        } else {
            (*name).to_string()
        };
        if !seen_files.insert(file.clone()) {
            return Err(KsError::new(format!("duplicate APK filename '{file}' in set")));
        }
        split_apks.push(XapkSplit {
            file: file.clone(),
            id: split_id_from(overview, &file),
        });
        zentries.push(ZipWriteEntry::file(file, bytes.to_vec()));
    }
    let base_overview = &base.2;
    let package_name = base_overview
        .package
        .clone()
        .unwrap_or_else(|| "unknown.package".to_string());
    let mut expansions = Vec::new();
    for (name, bytes) in obbs {
        let mut rel = name.replace('\\', "/");
        if rel.starts_with('/') || rel.contains("..") || rel.is_empty() {
            rel = format!(
                "Android/obb/{}/{}",
                package_name,
                Path::new(name)
                    .file_name()
                    .map(|s| s.to_string_lossy().into_owned())
                    .unwrap_or_else(|| "expansion.obb".into())
            );
        }
        if rel.to_ascii_lowercase().ends_with(".obb") && seen_files.insert(rel.clone()) {
            expansions.push(XapkExpansion {
                file: rel.clone(),
                install_location: "external".into(),
                install_path: format!("Android/obb/{package_name}"),
            });
            zentries.push(ZipWriteEntry::file(rel, bytes.clone()));
        }
    }
    let expansion_count = expansions.len();
    let manifest = XapkManifest {
        xapk_version: 2,
        package_name,
        name: base_overview
            .app_label
            .clone()
            .or(package_name_or(base_overview))
            .unwrap_or_else(|| "Unknown app".into()),
        version_code: base_overview.version_code.clone().unwrap_or_else(|| "0".into()),
        version_name: base_overview.version_name.clone().unwrap_or_else(|| "0".into()),
        min_sdk_version: base_overview.min_sdk.clone().unwrap_or_else(|| "21".into()),
        target_sdk_version: base_overview.target_sdk.clone().unwrap_or_else(|| "35".into()),
        permissions: base_overview.permissions.clone(),
        split_apks,
        expansions,
    };
    let manifest_json = serde_json::to_vec_pretty(&manifest)
        .map_err(|e| KsError::new(format!("cannot serialize XAPK manifest: {e}")))?;
    zentries.insert(0, ZipWriteEntry::file("manifest.json".to_string(), manifest_json));
    let bytes = write_zip(&zentries, &[])?;
    if let Some(parent) = output.parent() {
        if !parent.as_os_str().is_empty() {
            fs::create_dir_all(parent)?;
        }
    }
    fs::write(output, &bytes)?;
    let mut report = vec![format!(
        "Created XAPK: {} ({})",
        output.display(),
        format_size(bytes.len() as u64)
    )];
    report.push(format!("Package: {}", manifest_package(base_overview)));
    report.push(format!(
        "APK splits: {} | OBB expansions: {}",
        zentries.iter().filter(|e| e.name.ends_with(".apk")).count(),
        expansion_count
    ));
    report.push(
        "This XAPK is a repackaged split set with a generated manifest.json; the original signing identities of the APKs are preserved inside each APK.".into(),
    );
    Ok(report.join("\n"))
}

fn package_name_or(o: &ApkOverview) -> Option<String> {
    o.package.clone()
}

fn manifest_package(o: &ApkOverview) -> String {
    o.package.clone().unwrap_or_else(|| "unknown".into())
}

/// Disassemble a DEX into a map of relative `.smali` paths to source text.
pub fn dex_to_smali_bundle(data: &[u8]) -> Result<(BTreeMap<String, String>, usize)> {
    let dex = DexFile::parse(data)?;
    let bundle = dex.disassemble_all()?;
    let mut files = BTreeMap::new();
    let mut unsupported = 0usize;
    for (descriptor, smali) in bundle {
        let path = smali_path_for_descriptor(&descriptor)?;
        if smali.contains("KS_UNSUPPORTED") {
            unsupported += 1;
        }
        files.insert(path, smali);
    }
    Ok((files, unsupported))
}

fn smali_path_for_descriptor(desc: &str) -> Result<String> {
    let inner = desc
        .strip_prefix('L')
        .and_then(|s| s.strip_suffix(';'))
        .ok_or_else(|| KsError::new(format!("invalid class descriptor '{desc}'")))?;
    if inner.is_empty() || inner.contains("..") || inner.starts_with('/') || inner.contains('\\') {
        return Err(KsError::new(format!("unsafe class descriptor '{desc}'")));
    }
    Ok(format!("{inner}.smali"))
}

pub fn dex_to_smali_dir(
    data: &[u8],
    out_dir: &Path,
    cancel: Option<&AtomicBool>,
) -> Result<String> {
    let (files, unsupported) = dex_to_smali_bundle(data)?;
    fs::create_dir_all(out_dir)?;
    for (rel, text) in &files {
        check_cancel(cancel)?;
        let safe = sanitize_relative_path(rel)?;
        let target = out_dir.join(&safe);
        ensure_within(out_dir, &target)?;
        if let Some(parent) = target.parent() {
            fs::create_dir_all(parent)?;
        }
        fs::write(&target, text)?;
    }
    let mut report = vec![format!(
        "Disassembled {} class(es) to {}",
        files.len(),
        out_dir.display()
    )];
    if unsupported > 0 {
        report.push(format!(
            "Note: {unsupported} class(es) contain try/catch blocks or payloads marked KS_UNSUPPORTED; the built-in assembler will refuse them instead of silently dropping code."
        ));
    }
    Ok(report.join("\n"))
}

pub fn dex_to_smali_zip(
    data: &[u8],
    out_path: &Path,
    cancel: Option<&AtomicBool>,
) -> Result<String> {
    let (files, unsupported) = dex_to_smali_bundle(data)?;
    let mut entries = Vec::new();
    for (rel, text) in &files {
        check_cancel(cancel)?;
        entries.push(ZipWriteEntry::file(rel.clone(), text.clone().into_bytes()));
    }
    let bytes = write_zip(&entries, &[])?;
    if let Some(parent) = out_path.parent() {
        if !parent.as_os_str().is_empty() {
            fs::create_dir_all(parent)?;
        }
    }
    fs::write(out_path, &bytes)?;
    let mut report = vec![format!(
        "Created Smali ZIP: {} ({} classes, {})",
        out_path.display(),
        files.len(),
        format_size(bytes.len() as u64)
    )];
    if unsupported > 0 {
        report.push(format!(
            "Note: {unsupported} class(es) contain constructs the built-in assembler refuses (KS_UNSUPPORTED markers)."
        ));
    }
    Ok(report.join("\n"))
}

fn load_smali_dir(dir: &Path) -> Result<Vec<BuildClass>> {
    let entries = collect_dir_entries(dir)?;
    let mut classes = Vec::new();
    for (rel, path, is_dir) in entries {
        if is_dir || !path.extension().map(|e| e.eq_ignore_ascii_case("smali")).unwrap_or(false) {
            continue;
        }
        let text = fs::read_to_string(&path)
            .map_err(|e| KsError::new(format!("{rel}: cannot read as UTF-8 text: {e}")))?;
        let class = parse_smali_class(&text).map_err(|e| KsError::new(format!("{rel}: {e}")))?;
        classes.push(class);
    }
    Ok(classes)
}

fn load_smali_zip(data: &[u8]) -> Result<Vec<BuildClass>> {
    let archive = ZipArchive::read(data)?;
    let mut classes = Vec::new();
    for e in &archive.entries {
        if e.is_directory || !e.name.to_ascii_lowercase().ends_with(".smali") {
            continue;
        }
        let bytes = archive.read_entry(e)?;
        let text = String::from_utf8(bytes)
            .map_err(|_| KsError::new(format!("{}: Smali file is not UTF-8 text", e.name)))?;
        let entry_name = e.name.clone();
        let class = parse_smali_class(&text).map_err(|err| KsError::new(format!("{entry_name}: {err}")))?;
        classes.push(class);
    }
    Ok(classes)
}

fn write_dex_from_classes(classes: Vec<BuildClass>, output: &Path) -> Result<String> {
    if classes.is_empty() {
        return Err(KsError::new("no .smali files found in input"));
    }
    let mut seen = BTreeSet::new();
    for c in &classes {
        if !seen.insert(c.descriptor.clone()) {
            return Err(KsError::new(format!("duplicate class descriptor {}", c.descriptor)));
        }
    }
    let count = classes.len();
    let bytes = build_dex(&classes)?;
    if let Some(parent) = output.parent() {
        if !parent.as_os_str().is_empty() {
            fs::create_dir_all(parent)?;
        }
    }
    fs::write(output, &bytes)?;
    // Validate what we wrote by parsing it back.
    let parsed = DexFile::parse(&bytes)?;
    Ok(format!(
        "Assembled {} class(es) into {} ({} bytes, {} types, {} methods). Built-in assembler supports core Smali without annotations, try/catch, payloads, or static initial values; those constructs are rejected explicitly.",
        count,
        parsed.classes.len(),
        bytes.len(),
        parsed.types.len(),
        parsed.methods.len()
    ))
}

fn smali_dir_to_zip(dir: &Path, out_path: &Path, cancel: Option<&AtomicBool>) -> Result<String> {
    let entries = collect_dir_entries(dir)?;
    let mut zentries = Vec::new();
    for (rel, path, is_dir) in entries {
        check_cancel(cancel)?;
        if is_dir {
            continue;
        }
        let data = fs::read(&path)?;
        zentries.push(ZipWriteEntry::file(rel, data));
    }
    let bytes = write_zip(&zentries, &[])?;
    if let Some(parent) = out_path.parent() {
        if !parent.as_os_str().is_empty() {
            fs::create_dir_all(parent)?;
        }
    }
    fs::write(out_path, &bytes)?;
    Ok(format!(
        "Created ZIP with {} file(s) ({}): {}",
        zentries.len(),
        format_size(bytes.len() as u64),
        out_path.display()
    ))
}

/// Validate a set of APK payloads and optional OBB names. Returns report lines;
/// lines beginning with `ERROR` indicate failures.
pub fn validate_apk_set(apks: &[(String, Vec<u8>)], obbs: &[String]) -> Vec<String> {
    let mut lines = Vec::new();
    if apks.is_empty() {
        lines.push("ERROR: no APK files in set".into());
        return lines;
    }
    let mut packages: BTreeSet<String> = BTreeSet::new();
    let mut abis: BTreeSet<String> = BTreeSet::new();
    let mut base_found = false;
    for (name, bytes) in apks {
        match inspect_apk_bytes(bytes) {
            Ok(o) => {
                if let Some(p) = &o.package {
                    packages.insert(p.clone());
                } else {
                    lines.push(format!("WARN: {name}: no package name in manifest"));
                }
                if o.split.is_none() {
                    base_found = true;
                }
                for abi in &o.native_abis {
                    abis.insert(abi.clone());
                }
                lines.push(format!(
                    "APK {name}: package={} version={} split={} size={} v2={} aligned={}",
                    o.package.as_deref().unwrap_or("?"),
                    o.version_name.as_deref().unwrap_or("?"),
                    o.split.as_deref().unwrap_or("(base)"),
                    format_size(bytes.len() as u64),
                    o.v2_verified,
                    o.aligned
                ));
            }
            Err(e) => lines.push(format!("ERROR: {name}: invalid APK: {e}")),
        }
    }
    if packages.len() > 1 {
        lines.push(format!(
            "ERROR: mismatched package names: {}",
            packages.into_iter().collect::<Vec<_>>().join(", ")
        ));
    }
    if !base_found {
        lines.push("WARN: no base APK (split-less manifest) found".into());
    }
    if !abis.is_empty() {
        lines.push(format!("Native ABIs: {}", abis.into_iter().collect::<Vec<_>>().join(", ")));
    }
    for o in obbs {
        lines.push(format!("OBB {o}"));
    }
    if !lines.iter().any(|l| l.starts_with("ERROR")) {
        lines.push(format!("Validation OK: {} APK(s), {} OBB(s)", apks.len(), obbs.len()));
    }
    lines
}

/// Validate an XAPK container file, checking manifest and included splits.
pub fn validate_xapk(path: &Path) -> Result<Vec<String>> {
    let data = fs::read(path)?;
    let archive = ZipArchive::read(&data)?;
    let manifest_entry = archive
        .find("manifest.json")
        .ok_or_else(|| KsError::new("XAPK manifest.json not found"))?;
    let manifest_bytes = archive.read_entry(manifest_entry)?;
    let manifest: serde_json::Value = serde_json::from_slice(&manifest_bytes)
        .map_err(|e| KsError::new(format!("invalid XAPK manifest.json: {e}")))?;
    let mut lines = Vec::new();
    lines.push(format!(
        "XAPK package: {} version {} ({})",
        manifest.get("package_name").and_then(|v| v.as_str()).unwrap_or("?"),
        manifest.get("version_name").and_then(|v| v.as_str()).unwrap_or("?"),
        manifest.get("version_code").and_then(|v| v.as_str()).unwrap_or("?")
    ));
    let listed: Vec<String> = manifest
        .get("split_apks")
        .and_then(|v| v.as_array())
        .map(|arr| {
            arr.iter()
                .filter_map(|x| x.get("file").and_then(|f| f.as_str()).map(|s| s.to_string()))
                .collect()
        })
        .unwrap_or_default();
    for f in &listed {
        if archive.find(f).is_none() {
            lines.push(format!("ERROR: manifest references missing APK '{f}'"));
        }
    }
    let mut apks = Vec::new();
    let mut obbs = Vec::new();
    for e in &archive.entries {
        if e.is_directory {
            continue;
        }
        let lower = e.name.to_ascii_lowercase();
        if lower.ends_with(".apk") {
            apks.push((e.name.clone(), archive.read_entry(e)?));
        } else if lower.ends_with(".obb") {
            obbs.push(e.name.clone());
        }
    }
    if listed.is_empty() {
        lines.push("WARN: manifest.json split_apks list is empty".into());
    }
    for f in &listed {
        if !apks.iter().any(|(n, _)| n == f) {
            lines.push(format!("WARN: manifest entry '{f}' not found"));
        }
    }
    lines.extend(validate_apk_set(&apks, &obbs));
    Ok(lines)
}

/// Quick capability matrix for documentation/UI.
pub fn conversion_matrix() -> Vec<(String, String, String)> {
    let formats = [
        PackageFormat::Apk,
        PackageFormat::Xapk,
        PackageFormat::Apks,
        PackageFormat::Apkm,
        PackageFormat::Aab,
        PackageFormat::Dex,
        PackageFormat::SmaliDir,
        PackageFormat::SmaliZip,
        PackageFormat::Zip,
    ];
    let mut out = Vec::new();
    for f in formats {
        let targets: Vec<String> = convert_targets_for(f).iter().map(|t| t.label().to_string()).collect();
        out.push((
            f.label().to_string(),
            targets.join(", "),
            f.description().to_string(),
        ));
    }
    out
}

/// Parse a minimal base manifest from an APK payload if present (for display).
pub fn apk_manifest_hint(data: &[u8]) -> Option<String> {
    let archive = ZipArchive::read(data).ok()?;
    let m = archive.read_by_name("AndroidManifest.xml", Some(8 * 1024 * 1024)).ok()?;
    let doc = XmlDocument::parse(&m).ok()?;
    Some(doc.render_xml())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::engines::apk::axml::{XmlAttr, XmlEvent, ANDROID_NS, TYPE_INT_DEC, TYPE_STRING};
    use tempfile::tempdir;

    fn sample_manifest(package: &str, split: Option<&str>) -> Vec<u8> {
        let mut attrs = vec![
            XmlAttr::new(None, "package", TYPE_STRING, package),
            XmlAttr::new(Some(ANDROID_NS), "versionCode", TYPE_INT_DEC, "7"),
            XmlAttr::new(Some(ANDROID_NS), "versionName", TYPE_STRING, "1.7"),
        ];
        if let Some(s) = split {
            attrs.push(XmlAttr::new(None, "split", TYPE_STRING, s));
        }
        XmlDocument::from_events(vec![
            XmlEvent::StartNamespace { prefix: "android".into(), uri: ANDROID_NS.into(), line: 1, comment: None },
            XmlEvent::StartElement { namespace: None, name: "manifest".into(), line: 1, comment: None, attrs },
            XmlEvent::StartElement {
                namespace: None,
                name: "uses-sdk".into(), line: 2, comment: None,
                attrs: vec![
                    XmlAttr::new(Some(ANDROID_NS), "minSdkVersion", TYPE_INT_DEC, "24"),
                    XmlAttr::new(Some(ANDROID_NS), "targetSdkVersion", TYPE_INT_DEC, "35"),
                ],
            },
            XmlEvent::EndElement { namespace: None, name: "uses-sdk".into(), line: 2, comment: None },
            XmlEvent::StartElement {
                namespace: None, name: "application".into(), line: 3, comment: None,
                attrs: vec![XmlAttr::new(Some(ANDROID_NS), "label", TYPE_STRING, "Demo App")],
            },
            XmlEvent::EndElement { namespace: None, name: "application".into(), line: 3, comment: None },
            XmlEvent::EndElement { namespace: None, name: "manifest".into(), line: 1, comment: None },
            XmlEvent::EndNamespace { prefix: "android".into(), uri: ANDROID_NS.into(), line: 1, comment: None },
        ])
        .encode()
        .unwrap()
    }

    fn sample_apk(package: &str, split: Option<&str>) -> Vec<u8> {
        let mut entries = vec![
            ZipWriteEntry::file("AndroidManifest.xml", sample_manifest(package, split)),
            ZipWriteEntry::stored("resources.arsc", b"\x02\x00\x0c\x00dummy".to_vec()),
        ];
        if split.is_none() {
            entries.push(ZipWriteEntry::file("classes.dex", b"dex\n035\0dummy".to_vec()));
        }
        write_zip(&entries, &[]).unwrap()
    }

    #[test]
    fn dex_smali_roundtrip_via_convert() {
        let dir = tempdir().unwrap();
        let src = r#"
.class public Lcom/example/Conv;
.super Ljava/lang/Object;
.source "Conv.java"

.method public static answer()I
    .registers 1
    const/16 v0, 42
    return v0
.end method
"#;
        let dex_bytes = assemble_smali(src).unwrap();
        let dex_path = dir.path().join("classes.dex");
        fs::write(&dex_path, &dex_bytes).unwrap();
        assert_eq!(detect_format(&dex_path).unwrap(), PackageFormat::Dex);
        let smali_dir = dir.path().join("smali");
        let report = convert_path(&dex_path, ConvertTarget::SmaliFolder, &smali_dir, None).unwrap();
        assert!(report.contains("1 class"));
        let file = smali_dir.join("com/example/Conv.smali");
        assert!(file.is_file());
        assert!(fs::read_to_string(&file).unwrap().contains("const/16 v0, 42"));
        let dex2 = dir.path().join("out.dex");
        convert_path(&smali_dir, ConvertTarget::Dex, &dex2, None).unwrap();
        let dex = DexFile::parse(&fs::read(&dex2).unwrap()).unwrap();
        assert_eq!(dex.classes.len(), 1);
        assert_eq!(dex.class_descriptor(&dex.classes[0]), "Lcom/example/Conv;");
    }

    #[test]
    fn apk_and_container_conversions() {
        let dir = tempdir().unwrap();
        let apk_path = dir.path().join("demo.apk");
        fs::write(&apk_path, sample_apk("com.example.alpha", None)).unwrap();
        assert_eq!(detect_format(&apk_path).unwrap(), PackageFormat::Apk);
        let info = inspect_container(&apk_path).unwrap();
        assert_eq!(info.format, PackageFormat::Apk);
        assert_eq!(info.apks.len(), 1);
        assert_eq!(info.apks[0].package.as_deref(), Some("com.example.alpha"));
        let xapk = dir.path().join("demo.xapk");
        let report = convert_path(&apk_path, ConvertTarget::Xapk, &xapk, None).unwrap();
        assert!(report.contains("Created XAPK"));
        assert_eq!(detect_format(&xapk).unwrap(), PackageFormat::Xapk);
        let manifest = xapk_manifest_json(&xapk);
        assert_eq!(manifest["package_name"], "com.example.alpha");
        assert_eq!(manifest["split_apks"].as_array().unwrap().len(), 1);
        let lines = validate_xapk(&xapk).unwrap();
        assert!(lines.iter().any(|l| l.contains("Validation OK")), "{lines:?}");
        let extract = dir.path().join("extracted");
        convert_path(&xapk, ConvertTarget::ExtractFolder, &extract, None).unwrap();
        assert!(extract.join("base.apk").is_file());
        assert!(extract.join("manifest.json").is_file());

        // Fake APKS split container -> XAPK.
        let mut z = vec![ZipWriteEntry::file("toc.pb", vec![1, 2, 3])];
        z.push(ZipWriteEntry::file("splits/base-master.apk", sample_apk("com.example.beta", None)));
        z.push(ZipWriteEntry::file("splits/base-arm64_v8a.apk", sample_apk("com.example.beta", Some("config.arm64_v8a"))));
        z.push(ZipWriteEntry::file("standalones/standalone-arm64_v8a.apk", sample_apk("com.example.beta", None)));
        z.push(ZipWriteEntry::file("Android/obb/com.example.beta/main.1.com.example.beta.obb", b"obb".to_vec()));
        let apks_path = dir.path().join("bundle.apks");
        fs::write(&apks_path, write_zip(&z, &[]).unwrap()).unwrap();
        assert_eq!(detect_format(&apks_path).unwrap(), PackageFormat::Apks);
        let info = inspect_container(&apks_path).unwrap();
        assert_eq!(info.obbs.len(), 1);
        let out_xapk = dir.path().join("from_apks.xapk");
        convert_path(&apks_path, ConvertTarget::Xapk, &out_xapk, None).unwrap();
        assert_eq!(detect_format(&out_xapk).unwrap(), PackageFormat::Xapk);
        let out_bytes = fs::read(&out_xapk).unwrap();
        let archive = ZipArchive::read(&out_bytes).unwrap();
        let names: Vec<&str> = archive.entries.iter().map(|e| e.name.as_str()).collect();
        assert!(names.contains(&"base.apk"));
        assert_eq!(names.iter().filter(|n| n.ends_with(".apk")).count(), 2);
        assert!(names.iter().any(|n| n.ends_with(".obb")));
        let lines = validate_xapk(&out_xapk).unwrap();
        assert!(lines.iter().any(|l| l.contains("Validation OK")), "{lines:?}");
    }

    #[test]
    fn aab_detected_and_not_fake_converted() {
        let dir = tempdir().unwrap();
        let aab = dir.path().join("app.aab");
        let bytes = write_zip(
            &[
                ZipWriteEntry::file("BundleConfig.pb", vec![0, 1, 2]),
                ZipWriteEntry::file("base/manifest/AndroidManifest.xml", vec![0, 1, 2]),
                ZipWriteEntry::file("base/dex/classes.dex", assemble_smali(".class public Lx; \n.super Ljava/lang/Object;\n").unwrap_or_default()),
            ],
            &[],
        )
        .unwrap();
        fs::write(&aab, bytes).unwrap();
        assert_eq!(detect_format(&aab).unwrap(), PackageFormat::Aab);
        let out = dir.path().join("out.xapk");
        let err = convert_path(&aab, ConvertTarget::Xapk, &out, None).unwrap_err();
        assert!(err.to_string().contains("bundletool") || err.to_string().contains("not supported"));
        assert!(!out.exists());
        let extract = dir.path().join("aab_extract");
        convert_path(&aab, ConvertTarget::ExtractFolder, &extract, None).unwrap();
        assert!(extract.join("base/dex/classes.dex").is_file());
    }

    fn xapk_manifest_json(path: &Path) -> serde_json::Value {
        let data = fs::read(path).unwrap();
        let archive = ZipArchive::read(&data).unwrap();
        let entry = archive.find("manifest.json").unwrap();
        serde_json::from_slice(&archive.read_entry(entry).unwrap()).unwrap()
    }
}
