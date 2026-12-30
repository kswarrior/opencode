//! KS Files - a simple file manager for Android built with Rust and Slint.

mod app;
mod archive;
mod files;
mod platform;

#[cfg(target_os = "android")]
mod android;

slint::include_modules!();

/// Desktop entry point (also used by tests and development builds).
pub fn run() -> Result<(), slint::PlatformError> {
    platform::init_logging();
    let (window, _state) = app::create_app()?;
    window.run()
}

/// Android entry point called by android-activity / Slint.
#[cfg(target_os = "android")]
#[unsafe(no_mangle)]
fn android_main(app: slint::android::AndroidApp) {
    use std::cell::RefCell;
    use std::rc::Rc;

    use slint::android::android_activity::{MainEvent, PollEvent};

    type ResumeHook = Rc<RefCell<Option<app::SharedState>>>;

    platform::init_logging();
    crate::android::set_activity(app.activity_as_ptr());
    crate::android::init_media_stats();
    crate::android::init_thumbnails();
    crate::android::init_opener();
    crate::android::init_image_compressor();
    crate::platform::init_player();

    // The activity resumes after the user returns from the permission screen.
    // The event listener receives lifecycle events on the UI thread.
    let hook: ResumeHook = Rc::new(RefCell::new(None));
    let hook_for_listener = hook.clone();
    slint::android::init_with_event_listener(app, move |event| {
        match event {
            PollEvent::Main(MainEvent::Resume { .. }) => {
                if let Some(state) = hook_for_listener.borrow().as_ref() {
                    if let Ok(mut state) = state.try_borrow_mut() {
                        state.on_resume();
                    }
                }
            }
            PollEvent::Main(MainEvent::Stop) => {
                // Pause playback when the app truly leaves the foreground and
                // background playback has been turned off. `Pause` alone can
                // also fire for transient dialogs such as permission prompts.
                crate::platform::player_on_app_backgrounded();
            }
            _ => {}
        }
    })
    .expect("failed to initialize the Slint Android backend");

    match app::create_app() {
        Ok((window, state)) => {
            *hook.borrow_mut() = Some(state);
            if let Err(err) = window.run() {
                log::error!("Slint event loop ended with an error: {err}");
            }
        }
        Err(err) => log::error!("failed to create the main window: {err}"),
    }
}
