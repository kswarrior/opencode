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
    PermissionState, ANDROID_PACKAGE, ANDROID_PROVIDER_AUTHORITY,
};

/// Global JNI reference to the NativeActivity, captured in `android_main`.
static ACTIVITY: OnceLock<usize> = OnceLock::new();

/// Cached JNI class reference for the MediaStore helper. App classes must be
/// looked up on the UI thread; native worker threads cannot use FindClass.
static MEDIA_STATS_CLASS: OnceLock<GlobalRef> = OnceLock::new();

/// Cached JNI class reference for the thumbnail helper.
static THUMBNAIL_CLASS: OnceLock<GlobalRef> = OnceLock::new();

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
    let uri_text = format!("content://{ANDROID_PROVIDER_AUTHORITY}/file?path={encoded}");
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

/// Opens a file with the system's default handler.
pub fn open_file(path: &Path, mime: &str) -> Result<(), String> {
    with_env(|env| {
        let uri = content_uri_for(env, path)?;
        let action = env.new_string("android.intent.action.VIEW")?;
        let intent = env.new_object(
            "android/content/Intent",
            "(Ljava/lang/String;)V",
            &[JValue::Object(&action)],
        )?;
        let mime_js = env.new_string(mime)?;
        env.call_method(
            &intent,
            "setDataAndType",
            "(Landroid/net/Uri;Ljava/lang/String;)Landroid/content/Intent;",
            &[JValue::Object(&uri), JValue::Object(&mime_js)],
        )?;
        // FLAG_GRANT_READ_URI_PERMISSION
        env.call_method(
            &intent,
            "addFlags",
            "(I)Landroid/content/Intent;",
            &[JValue::Int(1)],
        )?;
        // Attach ClipData so the URI grant is honoured by receivers such as
        // the Android package installer.
        let label = env.new_string("KS Files")?;
        let clip = env
            .call_static_method(
                "android/content/ClipData",
                "newRawUri",
                "(Ljava/lang/CharSequence;Landroid/net/Uri;)Landroid/content/ClipData;",
                &[JValue::Object(&label), JValue::Object(&uri)],
            )?
            .l()?;
        env.call_method(
            &intent,
            "setClipData",
            "(Landroid/content/ClipData;)Landroid/content/Intent;",
            &[JValue::Object(&clip)],
        )?;

        let act = activity();
        env.call_method(
            &act,
            "startActivity",
            "(Landroid/content/Intent;)V",
            &[JValue::Object(&intent)],
        )?;
        Ok(())
    })
    .map_err(|_| "No app found to open this file".to_string())
}

/// Opens a file with a system chooser listing every compatible app.
pub fn open_file_with(path: &Path, mime: &str) -> Result<(), String> {
    with_env(|env| {
        let uri = content_uri_for(env, path)?;
        let action = env.new_string("android.intent.action.VIEW")?;
        let intent = env.new_object(
            "android/content/Intent",
            "(Ljava/lang/String;)V",
            &[JValue::Object(&action)],
        )?;
        let mime_js = env.new_string(mime)?;
        env.call_method(
            &intent,
            "setDataAndType",
            "(Landroid/net/Uri;Ljava/lang/String;)Landroid/content/Intent;",
            &[JValue::Object(&uri), JValue::Object(&mime_js)],
        )?;
        // FLAG_GRANT_READ_URI_PERMISSION
        env.call_method(
            &intent,
            "addFlags",
            "(I)Landroid/content/Intent;",
            &[JValue::Int(1)],
        )?;
        // Grant access to the URI through ClipData as well.
        let label = env.new_string("KS Files")?;
        let clip = env
            .call_static_method(
                "android/content/ClipData",
                "newRawUri",
                "(Ljava/lang/CharSequence;Landroid/net/Uri;)Landroid/content/ClipData;",
                &[JValue::Object(&label), JValue::Object(&uri)],
            )?
            .l()?;
        env.call_method(
            &intent,
            "setClipData",
            "(Landroid/content/ClipData;)Landroid/content/Intent;",
            &[JValue::Object(&clip)],
        )?;

        let title = env.new_string("Open with")?;
        let chooser = env
            .call_static_method(
                "android/content/Intent",
                "createChooser",
                "(Landroid/content/Intent;Ljava/lang/CharSequence;)Landroid/content/Intent;",
                &[JValue::Object(&intent), JValue::Object(&title)],
            )?
            .l()?;
        let act = activity();
        env.call_method(
            &act,
            "startActivity",
            "(Landroid/content/Intent;)V",
            &[JValue::Object(&chooser)],
        )?;
        Ok(())
    })
    .map_err(|_| "No app found to open this file".to_string())
}

/// Shares a file through the Android share sheet.
pub fn share_file(path: &Path, mime: &str) -> Result<(), String> {
    with_env(|env| {
        let uri = content_uri_for(env, path)?;
        let action = env.new_string("android.intent.action.SEND")?;
        let intent = env.new_object(
            "android/content/Intent",
            "(Ljava/lang/String;)V",
            &[JValue::Object(&action)],
        )?;
        let mime_js = env.new_string(mime)?;
        env.call_method(
            &intent,
            "setType",
            "(Ljava/lang/String;)Landroid/content/Intent;",
            &[JValue::Object(&mime_js)],
        )?;
        let extra = env.new_string("android.intent.extra.STREAM")?;
        env.call_method(
            &intent,
            "putExtra",
            "(Ljava/lang/String;Landroid/os/Parcelable;)Landroid/content/Intent;",
            &[JValue::Object(&extra), JValue::Object(&uri)],
        )?;

        // Attach ClipData so FLAG_GRANT_READ_URI_PERMISSION also covers EXTRA_STREAM.
        let label = env.new_string("KS Files")?;
        let clip = env
            .call_static_method(
                "android/content/ClipData",
                "newRawUri",
                "(Ljava/lang/CharSequence;Landroid/net/Uri;)Landroid/content/ClipData;",
                &[JValue::Object(&label), JValue::Object(&uri)],
            )?
            .l()?;
        env.call_method(
            &intent,
            "setClipData",
            "(Landroid/content/ClipData;)Landroid/content/Intent;",
            &[JValue::Object(&clip)],
        )?;
        env.call_method(
            &intent,
            "addFlags",
            "(I)Landroid/content/Intent;",
            &[JValue::Int(1)],
        )?;

        let title = env.new_string("Share with")?;
        let chooser = env
            .call_static_method(
                "android/content/Intent",
                "createChooser",
                "(Landroid/content/Intent;Ljava/lang/CharSequence;)Landroid/content/Intent;",
                &[JValue::Object(&intent), JValue::Object(&title)],
            )?
            .l()?;
        let act = activity();
        env.call_method(
            &act,
            "startActivity",
            "(Landroid/content/Intent;)V",
            &[JValue::Object(&chooser)],
        )?;
        Ok(())
    })
    .map_err(|_| "No app found to share with".to_string())
}
