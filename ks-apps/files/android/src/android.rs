//! Android platform bridge implemented with JNI.
//!
//! Everything here runs on the Slint UI thread. Java exceptions are always
//! cleared and converted into short error strings so the UI can show a toast.

use std::path::{Path, PathBuf};
use std::sync::OnceLock;

use jni::objects::{GlobalRef, JObject, JString, JValue};
use jni::sys::jobject;
use jni::{JNIEnv, JavaVM};

use crate::platform::{
    PermissionState, PlayerState, ANDROID_PACKAGE, ANDROID_PROVIDER_AUTHORITY,
};

/// Global JNI reference to the NativeActivity, captured in `android_main`.
static ACTIVITY: OnceLock<usize> = OnceLock::new();

/// Cached JNI class reference for the MediaStore helper. App classes must be
/// looked up on the UI thread; native worker threads cannot use FindClass.
static MEDIA_STATS_CLASS: OnceLock<GlobalRef> = OnceLock::new();

/// Cached JNI class reference for the thumbnail helper.
static THUMBNAIL_CLASS: OnceLock<GlobalRef> = OnceLock::new();

/// Cached JNI class reference for the file opener helper.
static OPENER_CLASS: OnceLock<GlobalRef> = OnceLock::new();

/// Cached JNI class reference for the image compressor helper.
static COMPRESSOR_CLASS: OnceLock<GlobalRef> = OnceLock::new();

/// Cached JNI class reference for the background music player service.
static PLAYER_CLASS: OnceLock<GlobalRef> = OnceLock::new();

fn load_app_class(class_name: &str) -> Option<GlobalRef> {
    with_env(|env| {
        let act = activity();
        let loader = env
            .call_method(&act, "getClassLoader", "()Ljava/lang/ClassLoader;", &[])?
            .l()?;
        let name = env.new_string(class_name)?;
        let class = env
            .call_method(
                &loader,
                "loadClass",
                "(Ljava/lang/String;)Ljava/lang/Class;",
                &[JValue::Object(&name)],
            )?
            .l()?;
        env.new_global_ref(class)
    })
    .ok()
}

/// Loads the MediaStore helper class via the activity's class loader.
pub fn init_media_stats() {
    if let Some(global) = load_app_class("com.ks.android.files.KsFilesMediaStats") {
        let _ = MEDIA_STATS_CLASS.set(global);
    }
}

/// Loads the thumbnail helper class via the activity's class loader.
pub fn init_thumbnails() {
    if let Some(global) = load_app_class("com.ks.android.files.KsFilesThumbnails") {
        let _ = THUMBNAIL_CLASS.set(global);
    }
}

/// Loads the file opener/share helper class via the activity's class loader.
pub fn init_opener() {
    if let Some(global) = load_app_class("com.ks.android.files.KsFilesOpener") {
        let _ = OPENER_CLASS.set(global);
    }
}

/// Loads the image compressor helper class via the activity's class loader.
pub fn init_image_compressor() {
    if let Some(global) = load_app_class("com.ks.android.files.KsFilesImageCompressor") {
        let _ = COMPRESSOR_CLASS.set(global);
    }
}

/// Loads and initializes the background music player service.
pub fn init_player() {
    if let Some(global) = load_app_class("com.ks.android.files.KsFilesPlayerService") {
        let _ = with_env(|env| {
            let act = activity();
            env.call_static_method(
                &global,
                "init",
                "(Landroid/content/Context;)V",
                &[JValue::Object(&act)],
            )?;
            Ok(())
        });
        let _ = PLAYER_CLASS.set(global);
    }
}

fn player_call_void(method: &str) -> Result<(), String> {
    let Some(class) = PLAYER_CLASS.get() else {
        return Err("Music player unavailable".to_string());
    };
    with_env(|env| {
        let act = activity();
        env.call_static_method(
            class,
            method,
            "(Landroid/content/Context;)V",
            &[JValue::Object(&act)],
        )?;
        Ok(())
    })
}

/// Starts playback of `paths` at `index` in the background music service.
pub fn player_start(paths: &[PathBuf], index: usize) -> Result<(), String> {
    let Some(class) = PLAYER_CLASS.get() else {
        return Err("Music player unavailable".to_string());
    };
    with_env(|env| {
        let act = activity();
        env.call_static_method(
            class,
            "requestNotificationPermission",
            "(Landroid/content/Context;)V",
            &[JValue::Object(&act)],
        )?;
        let string_class = env.find_class("java/lang/String")?;
        let array = env.new_object_array(
            paths.len() as i32,
            string_class,
            JObject::null(),
        )?;
        for (i, path) in paths.iter().enumerate() {
            let value = env.new_string(path.to_string_lossy().as_ref())?;
            env.set_object_array_element(&array, i as i32, &value)?;
        }
        env.call_static_method(
            class,
            "start",
            "(Landroid/content/Context;[Ljava/lang/String;I)V",
            &[
                JValue::Object(&act),
                JValue::Object(&array),
                JValue::Int(index as i32),
            ],
        )?;
        Ok(())
    })
}

pub fn player_toggle() {
    let _ = player_call_void("toggle");
}

pub fn player_next() {
    let _ = player_call_void("next");
}

pub fn player_previous() {
    let _ = player_call_void("previous");
}

pub fn player_stop() {
    let _ = player_call_void("stop");
}

pub fn player_on_app_backgrounded() {
    let _ = player_call_void("onAppBackgrounded");
}

pub fn player_seek_to(position_ms: i32) {
    let Some(class) = PLAYER_CLASS.get() else {
        return;
    };
    let _ = with_env(|env| {
        let act = activity();
        env.call_static_method(
            class,
            "seekTo",
            "(Landroid/content/Context;I)V",
            &[JValue::Object(&act), JValue::Int(position_ms)],
        )?;
        Ok(())
    });
}

pub fn player_set_shuffle(enabled: bool) {
    let Some(class) = PLAYER_CLASS.get() else {
        return;
    };
    let _ = with_env(|env| {
        let act = activity();
        env.call_static_method(
            class,
            "setShuffle",
            "(Landroid/content/Context;Z)V",
            &[
                JValue::Object(&act),
                JValue::Bool(if enabled { 1 } else { 0 }),
            ],
        )?;
        Ok(())
    });
}

pub fn player_set_loop_mode(mode: i32) {
    let Some(class) = PLAYER_CLASS.get() else {
        return;
    };
    let _ = with_env(|env| {
        let act = activity();
        env.call_static_method(
            class,
            "setLoop",
            "(Landroid/content/Context;I)V",
            &[JValue::Object(&act), JValue::Int(mode)],
        )?;
        Ok(())
    });
}

pub fn player_set_background(enabled: bool) {
    let Some(class) = PLAYER_CLASS.get() else {
        return;
    };
    let _ = with_env(|env| {
        let act = activity();
        env.call_static_method(
            class,
            "setBackground",
            "(Landroid/content/Context;Z)V",
            &[
                JValue::Object(&act),
                JValue::Bool(if enabled { 1 } else { 0 }),
            ],
        )?;
        Ok(())
    });
}

fn parse_state(text: &str) -> Option<PlayerState> {
    let parts: Vec<&str> = text.split('\u{1f}').collect();
    if parts.len() < 12 {
        return None;
    }
    let number = |value: &str| value.trim().parse::<i32>().unwrap_or(0);
    Some(PlayerState {
        status: number(parts[0]),
        position_ms: number(parts[1]),
        duration_ms: number(parts[2]),
        index: number(parts[3]),
        count: number(parts[4]),
        loop_mode: number(parts[5]).clamp(0, 2),
        shuffle: parts[6] == "1",
        background: parts[7] != "0",
        title: parts[8].to_string(),
        artist: parts[9].to_string(),
        path: parts[10].to_string(),
        folder: parts[11].to_string(),
    })
}

pub fn player_state() -> PlayerState {
    let Some(class) = PLAYER_CLASS.get() else {
        return PlayerState::default();
    };
    let text = with_env(|env| {
        let result = env
            .call_static_method(class, "getState", "()Ljava/lang/String;", &[])?
            .l()?;
        if result.as_raw().is_null() {
            return Ok(String::new());
        }
        jstring_value(env, &result)
    })
    .unwrap_or_default();
    parse_state(&text).unwrap_or_default()
}

pub fn player_take_error() -> Option<String> {
    let class = PLAYER_CLASS.get()?;
    let text = with_env(|env| {
        let result = env
            .call_static_method(class, "takeError", "()Ljava/lang/String;", &[])?
            .l()?;
        if result.as_raw().is_null() {
            return Ok(String::new());
        }
        jstring_value(env, &result)
    })
    .ok()?;
    if text.trim().is_empty() {
        None
    } else {
        Some(text)
    }
}

/// Generates a thumbnail JPEG for an image/GIF/video at `output`.
/// Safe to call from a background thread.
pub fn generate_thumbnail(input: &Path, output: &Path, max_size: i32) -> bool {
    let Some(class) = THUMBNAIL_CLASS.get() else {
        return false;
    };
    with_env(|env| {
        let act = activity();
        let input_js = env.new_string(input.to_string_lossy().as_ref())?;
        let output_js = env.new_string(output.to_string_lossy().as_ref())?;
        let result = env
            .call_static_method(
                class,
                "create",
                "(Landroid/content/Context;Ljava/lang/String;Ljava/lang/String;I)Z",
                &[
                    JValue::Object(&act),
                    JValue::Object(&input_js),
                    JValue::Object(&output_js),
                    JValue::Int(max_size),
                ],
            )?
            .z()?;
        Ok(result)
    })
    .unwrap_or(false)
}

/// Returns [images, videos, audio, files] sizes from MediaStore, or `None` if
/// the query failed or returned no data.
pub fn media_category_sizes() -> Option<[u64; 4]> {
    let class = MEDIA_STATS_CLASS.get()?;
    let text = with_env(|env| {
        let act = activity();
        let result = env
            .call_static_method(
                class,
                "getCategorySizes",
                "(Landroid/content/Context;)Ljava/lang/String;",
                &[JValue::Object(&act)],
            )?
            .l()?;
        if result.as_raw().is_null() {
            return Ok(String::new());
        }
        jstring_value(env, &result)
    })
    .ok()?;
    let parts: Vec<u64> = text
        .split(',')
        .map(|part| part.trim().parse::<u64>().ok())
        .collect::<Option<Vec<_>>>()?;
    if parts.len() != 4 {
        return None;
    }
    Some([parts[0], parts[1], parts[2], parts[3]])
}

pub fn set_activity(activity: *mut std::ffi::c_void) {
    let _ = ACTIVITY.set(activity as usize);
}

pub fn init_logging() {
    android_logger::init_once(
        android_logger::Config::default()
            .with_max_level(log::LevelFilter::Info)
            .with_tag("KSFiles"),
    );
    std::panic::set_hook(Box::new(|info| {
        log::error!("panic: {info}");
    }));
}

fn android_vm() -> JavaVM {
    let ctx = ndk_context::android_context();
    // SAFETY: `ndk_context` is initialized by android-activity before android_main runs.
    unsafe { JavaVM::from_raw(ctx.vm().cast()).expect("JavaVM pointer is invalid") }
}

fn activity() -> JObject<'static> {
    if let Some(ptr) = ACTIVITY.get() {
        // SAFETY: this is a global reference owned by android-activity and kept
        // alive for the whole lifetime of the process. `JObject` does not delete
        // the reference on drop, so wrapping it is safe.
        return unsafe { JObject::from_raw(*ptr as jobject) };
    }
    let ctx = ndk_context::android_context();
    // Fallback: the Application context (enough for context APIs that don't need an Activity).
    unsafe { JObject::from_raw(ctx.context() as jobject) }
}

fn with_env<F, R>(f: F) -> Result<R, String>
where
    F: for<'local> FnOnce(&mut JNIEnv<'local>) -> jni::errors::Result<R>,
{
    let vm = android_vm();
    let mut env = vm
        .attach_current_thread_permanently()
        .map_err(|e| format!("JNI attach failed: {e}"))?;
    match f(&mut env) {
        Ok(value) => Ok(value),
        Err(err) => {
            let mut java_message = None;
            if let Ok(exception) = env.exception_occurred() {
                let _ = env.exception_clear();
                if let Ok(value) = env
                    .call_method(&exception, "toString", "()Ljava/lang/String;", &[])
                    .and_then(|v| v.l())
                {
                    if !value.as_raw().is_null() {
                        java_message = jstring_value(&mut env, &value).ok();
                    }
                }
            } else {
                let _ = env.exception_clear();
            }
            match java_message {
                Some(msg) => {
                    log::warn!("JNI call failed: {err}: {msg}");
                    Err(format!("Android error: {msg}"))
                }
                None => {
                    log::warn!("JNI call failed: {err}");
                    Err(format!("Android error: {err}"))
                }
            }
        }
    }
}

fn jstring_value(env: &mut JNIEnv<'_>, obj: &JObject<'_>) -> jni::errors::Result<String> {
    let js = unsafe { JString::from_raw(obj.as_raw()) };
    let value: String = env.get_string(&js)?.into();
    Ok(value)
}

fn uri_encode(env: &mut JNIEnv<'_>, value: &str) -> jni::errors::Result<String> {
    let js = env.new_string(value)?;
    let encoded = env
        .call_static_method(
            "android/net/Uri",
            "encode",
            "(Ljava/lang/String;)Ljava/lang/String;",
            &[JValue::Object(&js)],
        )?
        .l()?;
    jstring_value(env, &encoded)
}

fn content_uri_for<'local>(
    env: &mut JNIEnv<'local>,
    path: &Path,
) -> jni::errors::Result<JObject<'local>> {
    let path_str = path.to_string_lossy();
    let encoded = uri_encode(env, &path_str)?;
    let name = path
        .file_name()
        .map(|n| n.to_string_lossy().into_owned())
        .unwrap_or_else(|| "file".to_string());
    let encoded_name = uri_encode(env, &name)?;
    // Keep the filename (and therefore the extension) in the URI path:
    // Minecraft's ACTION_VIEW intent filter matches on path patterns such as
    // .*\.mcpack and rejects opaque query-only content URIs.
    let uri_text =
        format!("content://{ANDROID_PROVIDER_AUTHORITY}/file/{encoded_name}?path={encoded}");
    let uri_js = env.new_string(uri_text)?;
    let uri = env
        .call_static_method(
            "android/net/Uri",
            "parse",
            "(Ljava/lang/String;)Landroid/net/Uri;",
            &[JValue::Object(&uri_js)],
        )?
        .l()?;
    Ok(uri)
}

/// Android API level (for example 35).
pub fn api_level() -> i32 {
    static API_LEVEL: OnceLock<i32> = OnceLock::new();
    *API_LEVEL.get_or_init(|| {
        with_env(|env| {
            env.get_static_field("android/os/Build$VERSION", "SDK_INT", "I")?.i()
        })
        .unwrap_or(26)
    })
}

/// Absolute path of the shared internal storage (`/storage/emulated/0`).
pub fn external_storage_dir() -> Option<PathBuf> {
    with_env(|env| {
        let file = env
            .call_static_method(
                "android/os/Environment",
                "getExternalStorageDirectory",
                "()Ljava/io/File;",
                &[],
            )?
            .l()?;
        if file.as_raw().is_null() {
            return Ok(String::new());
        }
        let path = env
            .call_method(&file, "getAbsolutePath", "()Ljava/lang/String;", &[])?
            .l()?;
        jstring_value(env, &path)
    })
    .ok()
    .filter(|p| !p.is_empty())
    .map(PathBuf::from)
}

/// App-private files directory (`Context.getFilesDir()`).
pub fn app_files_dir() -> Option<PathBuf> {
    with_env(|env| {
        let act = activity();
        let file = env.call_method(&act, "getFilesDir", "()Ljava/io/File;", &[])?.l()?;
        if file.as_raw().is_null() {
            return Ok(String::new());
        }
        let path = env
            .call_method(&file, "getAbsolutePath", "()Ljava/lang/String;", &[])?
            .l()?;
        jstring_value(env, &path)
    })
    .ok()
    .filter(|p| !p.is_empty())
    .map(PathBuf::from)
}

pub fn permission_state() -> PermissionState {
    if api_level() >= 30 {
        let granted = with_env(|env| {
            env.call_static_method(
                "android/os/Environment",
                "isExternalStorageManager",
                "()Z",
                &[],
            )?
            .z()
        })
        .unwrap_or(false);
        if granted {
            PermissionState::Granted
        } else {
            PermissionState::AllFilesSettings
        }
    } else {
        let granted = with_env(|env| {
            let perm = env.new_string("android.permission.WRITE_EXTERNAL_STORAGE")?;
            let act = activity();
            let result = env
                .call_method(
                    &act,
                    "checkSelfPermission",
                    "(Ljava/lang/String;)I",
                    &[JValue::Object(&perm)],
                )?
                .i()?;
            // PackageManager.PERMISSION_GRANTED == 0
            Ok(result == 0)
        })
        .unwrap_or(false);
        if granted {
            PermissionState::Granted
        } else {
            PermissionState::RuntimePermission
        }
    }
}

pub fn request_permission() -> Result<(), String> {
    if api_level() >= 30 {
        let specific = launch_settings_intent(
            "android.settings.MANAGE_APP_ALL_FILES_ACCESS_PERMISSION",
            Some(&format!("package:{ANDROID_PACKAGE}")),
        );
        if specific.is_ok() {
            return Ok(());
        }
        launch_settings_intent("android.settings.MANAGE_ALL_FILES_ACCESS_PERMISSION", None)
            .map_err(|_| "Couldn't open the all-files access settings page".to_string())?;
        Ok(())
    } else {
        with_env(|env| {
            let string_class = env.find_class("java/lang/String")?;
            let permissions = env.new_object_array(2, string_class, JObject::null())?;
            let read = env.new_string("android.permission.READ_EXTERNAL_STORAGE")?;
            let write = env.new_string("android.permission.WRITE_EXTERNAL_STORAGE")?;
            env.set_object_array_element(&permissions, 0, &read)?;
            env.set_object_array_element(&permissions, 1, &write)?;
            let act = activity();
            env.call_method(
                &act,
                "requestPermissions",
                "([Ljava/lang/String;I)V",
                &[JValue::Object(&permissions), JValue::Int(1001)],
            )?;
            Ok(())
        })
        .map_err(|_| "Couldn't request storage permission".to_string())
    }
}

fn launch_settings_intent(action: &str, data: Option<&str>) -> Result<(), String> {
    with_env(|env| {
        let action_js = env.new_string(action)?;
        let intent = env.new_object(
            "android/content/Intent",
            "(Ljava/lang/String;)V",
            &[JValue::Object(&action_js)],
        )?;
        if let Some(data) = data {
            let data_js = env.new_string(data)?;
            let uri = env
                .call_static_method(
                    "android/net/Uri",
                    "parse",
                    "(Ljava/lang/String;)Landroid/net/Uri;",
                    &[JValue::Object(&data_js)],
                )?
                .l()?;
            env.call_method(
                &intent,
                "setData",
                "(Landroid/net/Uri;)Landroid/content/Intent;",
                &[JValue::Object(&uri)],
            )?;
        }
        let act = activity();
        env.call_method(
            &act,
            "startActivity",
            "(Landroid/content/Intent;)V",
            &[JValue::Object(&intent)],
        )?;
        Ok(())
    })
    .map_err(|_| format!("Couldn't open settings ({action})"))
}

fn ensure_opener_class() -> Option<&'static GlobalRef> {
    if OPENER_CLASS.get().is_none() {
        if let Some(global) = load_app_class("com.ks.android.files.KsFilesOpener") {
            let _ = OPENER_CLASS.set(global);
        }
    }
    OPENER_CLASS.get()
}

fn launch_open(path: &Path, mime: &str, chooser: bool, title: &str) -> Result<(), String> {
    let Some(class) = ensure_opener_class() else {
        return Err("Couldn't open file: helper unavailable".to_string());
    };
    let outcome = with_env(|env| {
        let uri = content_uri_for(env, path)?;
        let act = activity();
        let mime_js = env.new_string(mime)?;
        let title_js = env.new_string(title)?;
        let result = env
            .call_static_method(
                class,
                "open",
                "(Landroid/content/Context;Landroid/net/Uri;Ljava/lang/String;ZLjava/lang/String;)Ljava/lang/String;",
                &[
                    JValue::Object(&act),
                    JValue::Object(&uri),
                    JValue::Object(&mime_js),
                    JValue::Bool(if chooser { 1 } else { 0 }),
                    JValue::Object(&title_js),
                ],
            )?
            .l()?;
        if result.as_raw().is_null() {
            Ok(None)
        } else {
            Ok(Some(jstring_value(env, &result)?))
        }
    });
    match outcome {
        Ok(None) => Ok(()),
        Ok(Some(message)) => Err(message),
        Err(err) => Err(err),
    }
}

/// Opens a video in the app's built-in video player activity.
pub fn open_video(path: &Path, mime: &str) -> Result<(), String> {
    let Some(class) = ensure_opener_class() else {
        return Err("Couldn't open video: helper unavailable".to_string());
    };
    let outcome = with_env(|env| {
        let uri = content_uri_for(env, path)?;
        let act = activity();
        let mime_js = env.new_string(mime)?;
        let result = env
            .call_static_method(
                class,
                "openVideo",
                "(Landroid/content/Context;Landroid/net/Uri;Ljava/lang/String;)Ljava/lang/String;",
                &[
                    JValue::Object(&act),
                    JValue::Object(&uri),
                    JValue::Object(&mime_js),
                ],
            )?
            .l()?;
        if result.as_raw().is_null() {
            Ok(None)
        } else {
            Ok(Some(jstring_value(env, &result)?))
        }
    });
    match outcome {
        Ok(None) => Ok(()),
        Ok(Some(message)) => Err(message),
        Err(err) => Err(err),
    }
}

/// Copies plain text to the Android system clipboard.
pub fn copy_to_clipboard(text: &str) -> Result<(), String> {
    let Some(class) = ensure_opener_class() else {
        return Err("Clipboard helper unavailable".to_string());
    };
    let outcome = with_env(|env| {
        let act = activity();
        let text_js = env.new_string(text)?;
        let result = env
            .call_static_method(
                class,
                "copyText",
                "(Landroid/content/Context;Ljava/lang/String;)Ljava/lang/String;",
                &[JValue::Object(&act), JValue::Object(&text_js)],
            )?
            .l()?;
        if result.as_raw().is_null() {
            Ok(None)
        } else {
            Ok(Some(jstring_value(env, &result)?))
        }
    });
    match outcome {
        Ok(None) => Ok(()),
        Ok(Some(message)) => Err(message),
        Err(err) => Err(err),
    }
}

/// Returns the device's total physical RAM in bytes when Android can report it.
pub fn total_ram_bytes() -> Option<u64> {
    let class = COMPRESSOR_CLASS.get()?;
    let bytes = with_env(|env| {
        let act = activity();
        let value = env.call_static_method(
            class,
            "totalRamBytes",
            "(Landroid/content/Context;)J",
            &[JValue::Object(&act)],
        )?;
        value.j()
    })
    .ok()?;
    if bytes > 0 {
        Some(bytes as u64)
    } else {
        None
    }
}

/// Re-encodes an image using Android's native bitmap codecs.
/// `format`: 1 = JPEG, 2 = PNG, 3 = WebP.
pub fn compress_image(
    input: &Path,
    output: &Path,
    format: i32,
    quality: i32,
    max_dimension: i32,
    target_bytes: u64,
) -> Result<(), String> {
    let Some(class) = COMPRESSOR_CLASS.get() else {
        return Err("Image compressor unavailable".to_string());
    };
    let input_text = input.to_string_lossy();
    let output_text = output.to_string_lossy();
    let outcome = with_env(|env| {
        // Bound JNI local references so large batch scans cannot overflow
        // the local reference table on a long-lived worker thread.
        env.with_local_frame(16, |env| {
            let input_js = env.new_string(input_text.as_ref())?;
            let output_js = env.new_string(output_text.as_ref())?;
            let result = env
                .call_static_method(
                    class,
                    "compress",
                    "(Ljava/lang/String;Ljava/lang/String;IIIJ)Ljava/lang/String;",
                    &[
                        JValue::Object(&input_js),
                        JValue::Object(&output_js),
                        JValue::Int(format),
                        JValue::Int(quality),
                        JValue::Int(max_dimension),
                        JValue::Long(target_bytes.min(i64::MAX as u64) as i64),
                    ],
                )?
                .l()?;
            if result.as_raw().is_null() {
                Ok(None)
            } else {
                Ok(Some(jstring_value(env, &result)?))
            }
        })
    });
    match outcome {
        Ok(None) => Ok(()),
        Ok(Some(message)) => Err(message),
        Err(err) => Err(err),
    }
}

/// Opens a Minecraft Bedrock package directly in Minecraft.
pub fn open_in_minecraft(path: &Path) -> Result<(), String> {
    let Some(class) = ensure_opener_class() else {
        return Err("Couldn't open Minecraft: helper unavailable".to_string());
    };
    let outcome = with_env(|env| {
        let uri = content_uri_for(env, path)?;
        let act = activity();
        let mime_js = env.new_string("application/octet-stream")?;
        let result = env
            .call_static_method(
                class,
                "openInMinecraft",
                "(Landroid/content/Context;Landroid/net/Uri;Ljava/lang/String;)Ljava/lang/String;",
                &[
                    JValue::Object(&act),
                    JValue::Object(&uri),
                    JValue::Object(&mime_js),
                ],
            )?
            .l()?;
        if result.as_raw().is_null() {
            Ok(None)
        } else {
            Ok(Some(jstring_value(env, &result)?))
        }
    });
    match outcome {
        Ok(None) => Ok(()),
        Ok(Some(message)) => Err(message),
        Err(err) => Err(err),
    }
}

/// Opens a file with the system's default handler.
pub fn open_file(path: &Path, mime: &str) -> Result<(), String> {
    launch_open(path, mime, false, "Open")
}

/// Opens a file with a system chooser listing every compatible app.
pub fn open_file_with(path: &Path, mime: &str) -> Result<(), String> {
    launch_open(path, mime, true, "Open with")
}

/// Shares a file through the Android share sheet.
pub fn share_file(path: &Path, mime: &str) -> Result<(), String> {
    let Some(class) = ensure_opener_class() else {
        return Err("Couldn't share file: helper unavailable".to_string());
    };
    let outcome = with_env(|env| {
        let uri = content_uri_for(env, path)?;
        let act = activity();
        let mime_js = env.new_string(mime)?;
        let title_js = env.new_string("Share with")?;
        let result = env
            .call_static_method(
                class,
                "share",
                "(Landroid/content/Context;Landroid/net/Uri;Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;",
                &[
                    JValue::Object(&act),
                    JValue::Object(&uri),
                    JValue::Object(&mime_js),
                    JValue::Object(&title_js),
                ],
            )?
            .l()?;
        if result.as_raw().is_null() {
            Ok(None)
        } else {
            Ok(Some(jstring_value(env, &result)?))
        }
    });
    match outcome {
        Ok(None) => Ok(()),
        Ok(Some(message)) => Err(message),
        Err(err) => Err(err),
    }
}
