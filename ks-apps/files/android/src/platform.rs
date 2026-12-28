//! Small platform capability adapter. The shared Rust engines do not assume
//! Android; this module only reports platform storage roots and limitations,
//! and can be extended with native SAF / document-provider bridges.

use std::path::PathBuf;

pub const APP_ID_ANDROID: &str = "com.ks.android.files";
pub const APP_ID_IOS: &str = "com.ks.ios.files";
pub const APP_ID_WINDOWS: &str = "com.ks.windows.files";
pub const APP_ID_MACOS: &str = "com.ks.macos.files";
pub const APP_ID_LINUX: &str = "com.ks.linux.files";

pub fn app_identifier() -> &'static str {
    if cfg!(target_os = "android") {
        APP_ID_ANDROID
    } else if cfg!(target_os = "ios") {
        APP_ID_IOS
    } else if cfg!(target_os = "windows") {
        APP_ID_WINDOWS
    } else if cfg!(target_os = "macos") {
        APP_ID_MACOS
    } else {
        APP_ID_LINUX
    }
}

pub fn platform_name() -> &'static str {
    if cfg!(target_os = "android") {
        "Android"
    } else if cfg!(target_os = "ios") {
        "iOS"
    } else if cfg!(target_os = "windows") {
        "Windows"
    } else if cfg!(target_os = "macos") {
        "macOS"
    } else if cfg!(target_arch = "wasm32") {
        "WebAssembly"
    } else {
        "Linux"
    }
}

/// Workspace for temporary APK projects and default outputs. On mobile the
/// writable app-private directory is preferred; desktops use the user's home
/// folder under `KS Files`, and `KS_FILES_WORKSPACE` overrides either.
pub fn workspace_root() -> PathBuf {
    if let Some(dir) = std::env::var_os("KS_FILES_WORKSPACE") {
        let p = PathBuf::from(dir);
        let _ = std::fs::create_dir_all(&p);
        return p;
    }
    #[cfg(target_os = "android")]
    {
        if let Ok(data) = std::env::var("KS_FILES_APP_DIR") {
            let p = PathBuf::from(data).join("workspace");
            let _ = std::fs::create_dir_all(&p);
            return p;
        }
        let candidate = PathBuf::from(format!("/data/user/0/{APP_ID_ANDROID}/files/workspace"));
        if std::fs::create_dir_all(&candidate).is_ok() {
            return candidate;
        }
    }
    #[cfg(any(target_os = "ios", target_os = "macos"))]
    {
        if let Some(home) = std::env::var_os("HOME") {
            let p = PathBuf::from(home).join("Documents").join("KS Files");
            let _ = std::fs::create_dir_all(&p);
            return p;
        }
    }
    let base = crate::engines::files::default_start_dir().join("KS Files");
    if std::fs::create_dir_all(&base).is_ok() {
        return base;
    }
    std::env::temp_dir().join("ks-files-workspace")
}

/// Storage roots shown in the file manager. Platform additions come first.
pub fn storage_roots() -> Vec<(String, PathBuf)> {
    let mut roots = crate::engines::files::storage_roots();
    #[cfg(target_os = "android")]
    {
        if let Some(dir) = std::env::var_os("KS_FILES_APP_DIR") {
            let p = PathBuf::from(dir);
            if p.is_dir() {
                roots.insert(0, ("App storage".into(), p));
            }
        }
    }
    let ws = workspace_root();
    if !roots.iter().any(|(_, p)| p == &ws) {
        roots.push(("Workspace".into(), ws));
    }
    roots
}

/// Human-readable storage/capability notes for the current target.
pub fn platform_notes() -> Vec<String> {
    let mut notes = Vec::new();
    notes.push(format!(
        "Platform: {} · app id: {}",
        platform_name(),
        app_identifier()
    ));
    if cfg!(target_os = "android") {
        notes.push("Android: ordinary file operations use app-accessible storage and Android's shared-storage rules without requiring root. Grant storage permission or use the system document picker where scoped storage applies.".into());
        notes.push("Android APK install is intentionally not automated; exported signed APKs can be installed manually or through the system package installer.".into());
    } else if cfg!(target_os = "ios") {
        notes.push("iOS: the shared UI and pure-Rust engines run in the app sandbox and use document-provider accessible folders. APK installation and Android package manager integration are not available on iOS.".into());
    } else if cfg!(target_arch = "wasm32") {
        notes.push("WebAssembly: browser builds keep files in memory or browser-provided storage; native filesystem paths, JNI, APK install and external tools are unavailable. File operations requiring native OS paths report that limitation explicitly.".into());
    } else if cfg!(target_os = "windows") {
        notes.push("Windows: native filesystem and archive/APK engines are available. POSIX chmod is not enforced; permission edits report the platform limitation." .into());
    } else if cfg!(target_os = "macos") {
        notes.push("macOS: native filesystem and engines are available; sandboxed app bundles need user-selected folder access for arbitrary locations.".into());
    } else {
        notes.push("Linux: native filesystem, POSIX permissions and all pure-Rust engines are available.".into());
    }
    notes.push("APK signing implements ZIP alignment and APK Signature Scheme v2 with RSA-PKCS1-SHA256. v1 JAR and v3/v4 schemes are not generated; verification reports v1 presence but fully verifies v2 only.".into());
    notes.push("The built-in DEX/Smali assembler is an honest core subset: annotations, static initial values, try/catch blocks, fill-array/switch payloads and newer invoke-polymorphic/custom forms are rejected with explicit errors instead of being silently dropped.".into());
    notes.push("AAB → APK/APKS conversion is not faked: it needs Android SDK bundletool/protobuf compilation. DEX↔Smali, XAPK repackaging, APK extract/rebuild and split handling are implemented where the required inputs are present.".into());
    notes
}

/// Feature matrix text for the About page.
pub fn capability_matrix() -> Vec<String> {
    vec![
        "File manager: dual panel, browse, copy/move/rename/delete, multi-select, search, filter, properties, permissions (POSIX targets), ZIP create/extract, open in editor.".into(),
        "APK editor: overview, safe workspace extraction, project explorer, AXML manifest attributes, ARSC global/resource string editing, assets/text editing, image/file replacement, DEX hand-off, aligned rebuild.".into(),
        "DEX / Smali: DEX parsing, class/method browser, disassembly with labels, Smali editing, search/replace across classes, core Smali assembly to DEX, replace project DEX after validation.".into(),
        "HEX: windowed large-file document, 64-bit offsets, byte overwrite/insert/delete, hex search/replace, undo/redo, atomic save with .ksbak backup, save as.".into(),
        "Converter: content-based detection for APK/APKS/XAPK/APKM/AAB/DEX/Smali/ZIP; DEX↔Smali folder/ZIP; APK/XAPK/APKS/APKM/AAB/ZIP extraction; XAPK creation and validation with splits and OBBs; AAB→APK and new APKS are reported unsupported.".into(),
        "Signer: encrypted .ks keystore (PBKDF2 + AES-256-CBC + HMAC), RSA key/certificate generation, PEM import, cert details, zipalign, v2 signing and verification; output is a newly signed APK (original signing identity is never retained).".into(),
        "Archive: ZIP/JAR/TAR/TAR.GZ/GZIP listing, safe extraction, creation; ZIP entry add/replace/rename/remove.".into(),
        "Developer tools: streaming MD5/SHA-1/SHA-256/SHA-512/CRC32, Base64/Hex/URL/ROT13/case/reverse transforms, binary magic/entropy/strings, text diff, UUID v4, UTC timestamp conversions.".into(),
    ]
}
