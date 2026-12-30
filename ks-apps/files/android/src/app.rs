//! Application controller: connects the Slint UI to the filesystem backend and
//! the platform bridge.

use std::cell::RefCell;
use std::collections::{HashMap, HashSet};
use std::path::{Path, PathBuf};
use std::rc::{Rc, Weak};
use std::sync::atomic::{AtomicBool, AtomicU64, AtomicUsize, Ordering};
use std::sync::{mpsc, Arc, Mutex, OnceLock};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use slint::{ComponentHandle, Image, Model, ModelRc, SharedString, VecModel};

use crate::archive;
use crate::files::{self, FileEntry, PreviewKind, SortKey};
use crate::platform::{self, PermissionState};
use crate::{AppWindow, BookmarkItem, DetailRow, FileItem, GridRow, PickerItem, RecentItem, ToolItem, TrashItem};

const MAX_RECENT_ITEMS: usize = 20;
const LOADING_DELAY: Duration = Duration::from_millis(500);

const ORIGIN_ALL_FILES: i32 = 0;
const ORIGIN_DOWNLOADS: i32 = 1;
const ORIGIN_ROOT: i32 = 2;
const ORIGIN_ANDROID: i32 = 3;

pub type SharedState = Rc<RefCell<State>>;

/// Location inside a ZIP archive being browsed as a read-only folder.
#[derive(Clone, Debug, PartialEq, Eq)]
struct ArchiveView {
    /// Physical path to the `.zip` file (possibly an extracted nested zip).
    path: PathBuf,
    /// Folder path inside the archive, using `/` separators. Empty at root.
    inner_dir: String,
    /// Nice display name for the archive (the original file name).
    display_name: String,
    /// Breadcrumb text shown before the archive name.
    display_prefix: String,
}

/// Browser history entry: either a real folder or a folder inside an archive.
#[derive(Clone, Debug, PartialEq, Eq)]
enum BrowseLocation {
    Dir(PathBuf),
    Archive(ArchiveView),
}

/// Background work needed to finish the action-sheet header details.
enum DetailComputation {
    Folder,
    ArchiveFolder { archive: PathBuf, inner: String },
    Image { description: String, size_text: String },
    ArchiveImage {
        archive: PathBuf,
        inner: String,
        description: String,
        size_text: String,
    },
}

/// Result of a background directory listing.
struct ListResult {
    generation: u64,
    result: Result<Vec<FileEntry>, String>,
}

/// Files held on the internal copy/cut clipboard.
#[derive(Clone, Debug)]
struct Clipboard {
    paths: Vec<PathBuf>,
    cut: bool,
}

struct PendingPaste {
    clip: Clipboard,
    dest: PathBuf,
    conflicts: Vec<PathBuf>,
    index: usize,
    choices: HashMap<PathBuf, i32>,
    apply_all: Option<i32>,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum FileOpKind {
    Delete,
    PasteCopy,
    PasteCut,
    Duplicate,
    Compress,
    Extract,
}

/// Result of a background file operation (delete, paste, duplicate, archive).
struct FileOpResult {
    kind: FileOpKind,
    result: Result<String, String>,
    /// Paths that no longer exist and should be pruned from bookmarks/recent.
    removed: Vec<PathBuf>,
    /// Cut-clipboard sources consumed by a successful paste.
    clipboard_consumed: Vec<PathBuf>,
}

#[derive(Default)]
struct OpProgress {
    title: String,
    detail: String,
    fraction: f32,
    active: bool,
}

struct ToolRowData {
    title: String,
    subtitle: String,
    path: String,
}

struct ToolScanResult {
    kind: i32,
    title: String,
    subtitle: String,
    rows: Vec<ToolRowData>,
    action_label: String,
    empty_text: String,
}

/// Snapshot of the search/filter settings used by a background view update.
#[derive(Clone)]
struct FilterParams {
    query: String,
    content_query: String,
    recursive_search: bool,
    filter: i32,
    size_filter: i32,
    date_filter: i32,
    size_bounds: Option<SizeBounds>,
    time_bounds: Option<TimeBounds>,
    show_hidden: bool,
    sort: SortKey,
    current_dir: PathBuf,
    /// Physical archive path and inner folder when searching inside a ZIP.
    archive_path: Option<PathBuf>,
    archive_inner: String,
}

/// Result of filtering/searching a folder in the background.
struct ViewResult {
    generation: u64,
    filtered: Vec<FileEntry>,
    recursive_search: bool,
    count_text: String,
}

pub struct State {
    window: Rc<AppWindow>,
    root: PathBuf,
    downloads: PathBuf,
    permission: PermissionState,

    screen: i32,
    browser_root: PathBuf,
    current_dir: PathBuf,
    /// Set while the browser is showing an archive's virtual folder tree.
    archive: Option<ArchiveView>,
    back_stack: Vec<BrowseLocation>,
    forward_stack: Vec<BrowseLocation>,
    browser_origin: i32,
    /// True when the current browser location is read-only (e.g. system root or archive).
    read_only: bool,
    /// All entries of the current folder.
    entries: Vec<FileEntry>,
    /// Entries currently shown (after search filtering).
    visible: Vec<FileEntry>,
    sort: SortKey,
    search: String,
    search_content: String,
    search_recursive: bool,
    search_content_mode: bool,
    filter: i32,
    size_filter: i32,
    date_filter: i32,
    custom_size: String,
    custom_time: String,
    show_hidden: bool,
    bookmarks: Vec<PathBuf>,
    /// Files explicitly opened/created in the app (persisted with timestamps).
    recent: Vec<platform::RecentEntry>,
    /// Recently modified files found by the background storage scan.
    recent_modified: Vec<platform::RecentEntry>,
    last_recent_scan: Option<Instant>,
    recent_scan_running: Arc<AtomicBool>,
    pending_recent_scan: Arc<Mutex<Option<Vec<platform::RecentEntry>>>>,
    recent_timer: slint::Timer,
    viewer_return_screen: i32,
    viewer_entry: Option<FileEntry>,
    viewer_read_only: bool,

    // Background music player state.
    music_return_screen: i32,
    music_timer: slint::Timer,
    music_timer_running: bool,
    music_start_grace: Option<Instant>,
    /// Friendly archive folder shown instead of the extraction cache path.
    music_archive_folder: Option<String>,

    // In-app text editor state.
    editor_return_screen: i32,
    editor_path: Option<PathBuf>,
    editor_dir: PathBuf,
    editor_name: String,
    editor_text: String,
    editor_saved_text: String,
    editor_has_bom: bool,
    editor_line_ending: files::LineEnding,
    editor_read_only: bool,
    editor_find_start: usize,
    editor_match: Option<(usize, usize)>,
    editor_overwrite_path: Option<PathBuf>,

    selected: Option<FileEntry>,
    rename_target: Option<PathBuf>,
    delete_targets: Vec<PathBuf>,
    delete_permanent: bool,
    delete_trash_ids: Vec<String>,
    /// Multi-selection mode in the browser.
    selection_mode: bool,
    selection: HashSet<PathBuf>,
    clipboard: Option<Clipboard>,
    pending_conflict: Option<PendingPaste>,
    /// Folder picker state (screen 9): mode 0 move, 1 extract, 2 compress, 3 pick one image.
    picker_mode: i32,
    picker_dir: PathBuf,
    picker_target: Option<PathBuf>,
    picker_stack: Vec<PathBuf>,
    /// Image compressor state (screen 10).
    compressor_return_screen: i32,
    compressor_source: Option<PathBuf>,
    compressor_folder: bool,

    /// Last known category sizes (loaded from disk cache at startup).
    category_cache: Arc<Mutex<Option<files::CategorySizes>>>,
    /// Prevents overlapping background category scans.
    category_scan_running: Arc<AtomicBool>,

    /// True while the directory listing itself is being read off-thread.
    listing_in_progress: bool,
    /// True while either listing or filtering/searching is running.
    browser_busy: bool,
    /// Most recent background listing result (guarded by `LIST_GENERATION`).
    pending_list: Arc<Mutex<Option<ListResult>>>,
    /// Most recent background filtered view (guarded by `FILTER_GENERATION`).
    pending_filter: Arc<Mutex<Option<ViewResult>>>,
    /// Polls background browser work on the UI thread while it is running.
    list_timer: slint::Timer,
    /// Background file-operation state so large copies/deletes never block the UI.
    op_in_progress: bool,
    pending_op: Arc<Mutex<Option<FileOpResult>>>,
    op_timer: slint::Timer,
    op_cancel: Arc<AtomicBool>,
    op_progress: Arc<Mutex<OpProgress>>,
    op_progress_visible: bool,
    /// Tools scanner state (screen 8 results).
    tool_kind: i32,
    tool_running: bool,
    pending_tool: Arc<Mutex<Option<ToolScanResult>>>,
    tool_timer: slint::Timer,
    /// Keys of all actions currently in progress. Shared with worker threads
    /// so they can mark completion without touching the UI thread.
    loading_active: Arc<Mutex<HashSet<&'static str>>>,
    loading_started: Option<Instant>,
    loading_visible: bool,
    loading_timer_running: bool,
    loading_timer: slint::Timer,
    /// Weak handle used by the timer callback to reach this state.
    self_ref: Option<Weak<RefCell<State>>>,
}

/// Creates the window, wires all callbacks and loads the initial state.
/// Returns the state so platform hooks (Android resume events) can call into it.
pub fn create_app() -> Result<(Rc<AppWindow>, SharedState), slint::PlatformError> {
    let window = Rc::new(AppWindow::new()?);
    let state = Rc::new(RefCell::new(State::new(window.clone())));
    state.borrow_mut().self_ref = Some(Rc::downgrade(&state));
    wire_callbacks(&window, &state);
    state.borrow_mut().init();
    Ok((window, state))
}

impl State {
    fn new(window: Rc<AppWindow>) -> Self {
        let root = platform::storage_root();
        let downloads = platform::downloads_dir();
        let cached_categories = platform::load_category_cache();
        Self {
            window,
            root,
            downloads,
            permission: PermissionState::Granted,
            screen: 0,
            browser_root: PathBuf::new(),
            current_dir: PathBuf::new(),
            archive: None,
            back_stack: Vec::new(),
            forward_stack: Vec::new(),
            browser_origin: ORIGIN_ALL_FILES,
            read_only: false,
            entries: Vec::new(),
            visible: Vec::new(),
            sort: SortKey::Name,
            search: String::new(),
            search_content: String::new(),
            search_recursive: false,
            search_content_mode: false,
            filter: 0,
            size_filter: 0,
            date_filter: 0,
            custom_size: String::new(),
            custom_time: String::new(),
            show_hidden: false,
            bookmarks: Vec::new(),
            recent: Vec::new(),
            recent_modified: Vec::new(),
            last_recent_scan: None,
            recent_scan_running: Arc::new(AtomicBool::new(false)),
            pending_recent_scan: Arc::new(Mutex::new(None)),
            recent_timer: slint::Timer::default(),
            viewer_return_screen: 1,
            viewer_entry: None,
            viewer_read_only: false,
            music_return_screen: 1,
            music_timer: slint::Timer::default(),
            music_timer_running: false,
            music_start_grace: None,
            music_archive_folder: None,
            editor_return_screen: 1,
            editor_path: None,
            editor_dir: PathBuf::new(),
            editor_name: String::new(),
            editor_text: String::new(),
            editor_saved_text: String::new(),
            editor_has_bom: false,
            editor_line_ending: files::LineEnding::Lf,
            editor_read_only: false,
            editor_find_start: 0,
            editor_match: None,
            editor_overwrite_path: None,
            selected: None,
            rename_target: None,
            delete_targets: Vec::new(),
            delete_permanent: false,
            delete_trash_ids: Vec::new(),
            selection_mode: false,
            selection: HashSet::new(),
            clipboard: None,
            pending_conflict: None,
            picker_mode: 0,
            picker_dir: PathBuf::new(),
            picker_target: None,
            picker_stack: Vec::new(),
            compressor_return_screen: 1,
            compressor_source: None,
            compressor_folder: false,
            category_cache: Arc::new(Mutex::new(cached_categories)),
            category_scan_running: Arc::new(AtomicBool::new(false)),
            listing_in_progress: false,
            browser_busy: false,
            pending_list: Arc::new(Mutex::new(None)),
            pending_filter: Arc::new(Mutex::new(None)),
            list_timer: slint::Timer::default(),
            op_in_progress: false,
            pending_op: Arc::new(Mutex::new(None)),
            op_timer: slint::Timer::default(),
            op_cancel: Arc::new(AtomicBool::new(false)),
            op_progress: Arc::new(Mutex::new(OpProgress::default())),
            op_progress_visible: false,
            tool_kind: 0,
            tool_running: false,
            pending_tool: Arc::new(Mutex::new(None)),
            tool_timer: slint::Timer::default(),
            loading_active: Arc::new(Mutex::new(HashSet::new())),
            loading_started: None,
            loading_visible: false,
            loading_timer_running: false,
            loading_timer: slint::Timer::default(),
            self_ref: None,
        }
    }

    fn init(&mut self) {
        self.window.set_app_version(env!("CARGO_PKG_VERSION").into());
        self.sort = platform::load_sort_key();
        self.window.set_sort_mode(self.sort.index());
        self.show_hidden = platform::load_show_hidden();
        self.window.set_show_hidden(self.show_hidden);
        self.window.set_grid_view(platform::load_grid_view());
        self.bookmarks = platform::load_bookmarks();
        self.sync_bookmarks_ui();
        self.recent = platform::load_recent();
        self.prune_recent();
        self.sync_player_state();
        if self.window.get_music_active() {
            self.start_music_timer();
        }
        self.refresh_permission();
        let first_launch = !platform::load_onboarding_done();
        self.window.set_onboarding_open(first_launch);
        if !first_launch {
            self.refresh_home_stats();
        }
    }

    // ------------------------------------------------------------ permissions

    fn refresh_permission(&mut self) {
        self.permission = platform::permission_state();
        self.window.set_permission_state(match self.permission {
            PermissionState::Granted => 0,
            PermissionState::AllFilesSettings => 1,
            PermissionState::RuntimePermission => 2,
        });
    }

    fn finish_onboarding(&mut self) {
        platform::save_onboarding_done();
        self.window.set_onboarding_open(false);
        self.go_home();
    }

    fn grant_permission(&mut self) {
        self.refresh_permission();
        if self.permission == PermissionState::Granted {
            self.finish_onboarding();
            return;
        }
        if let Err(err) = platform::request_permission() {
            self.toast(err);
        }
    }

    /// Called whenever the Android activity resumes (also after returning from
    /// the all-files-access settings page or the runtime permission dialog).
    pub fn on_resume(&mut self) {
        let previous = self.permission;
        self.refresh_permission();
        if self.window.get_onboarding_open() {
            // Only advance automatically when the user just granted access from
            // the onboarding button flow. If permission was already granted,
            // keep the welcome page visible until the button is tapped.
            if previous != PermissionState::Granted
                && self.permission == PermissionState::Granted
            {
                self.finish_onboarding();
            }
            return;
        }
        if self.screen == 1 && self.permission == PermissionState::Granted {
            self.reload_list();
        }
        if previous != PermissionState::Granted && self.permission == PermissionState::Granted {
            self.toast("Storage access granted");
        }
        self.refresh_home_stats();
        self.poll_music();
        if self.window.get_music_active() || self.screen == 4 {
            self.start_music_timer();
        }
    }

    // ---------------------------------------------------------------- home

    fn refresh_home_stats(&mut self) {
        let mut used_ratio = 0.0_f32;
        match files::storage_stats(&self.root) {
            Some(stats) if stats.total > 0 => {
                let ratio = stats.used_ratio();
                used_ratio = ratio;
                self.window.set_storage_used_text(files::format_size(stats.used).into());
                self.window.set_storage_total_text(files::format_size(stats.total).into());
                self.window.set_storage_free_text(files::format_size(stats.available).into());
                self.window.set_storage_ratio(ratio);
                self.window
                    .set_storage_percent_text(format!("{}%", (ratio * 100.0).round() as i32).into());
                self.window.set_storage_level(storage_level(ratio));
            }
            _ => {
                self.window.set_storage_used_text("—".into());
                self.window.set_storage_total_text("—".into());
                self.window.set_storage_free_text("—".into());
                self.window.set_storage_ratio(0.0);
                self.window.set_storage_percent_text("—".into());
                self.window.set_storage_level(0);
            }
        }

        let downloads_summary = if self.permission != PermissionState::Granted {
            "Storage access needed".to_string()
        } else {
            match files::count_children(&self.downloads) {
                Some(0) => "No files yet".to_string(),
                Some(1) => "1 item".to_string(),
                Some(n) => format!("{n} items"),
                None => "Tap to open".to_string(),
            }
        };
        self.window.set_downloads_summary(downloads_summary.into());

        // Show cached category values immediately; otherwise show the skeleton
        // until the background scan completes.
        if self.permission == PermissionState::Granted {
            let cached = self.category_cache.lock().ok().and_then(|guard| *guard);
            if let Some(sizes) = cached {
                apply_category_sizes(&self.window, sizes, used_ratio);
                self.window.set_category_loading(false);
            } else {
                apply_category_sizes(&self.window, files::CategorySizes::default(), used_ratio);
                self.window.set_category_loading(true);
            }
            self.start_category_scan(used_ratio);
            self.start_recent_scan();
        } else {
            self.window.set_category_loading(false);
            apply_category_sizes(&self.window, files::CategorySizes::default(), used_ratio);
        }
    }

    fn start_category_scan(&mut self, used_ratio: f32) {
        if self.category_scan_running.swap(true, Ordering::SeqCst) {
            return;
        }
        let root = self.root.clone();
        let weak = self.window.as_weak();
        let cache = self.category_cache.clone();
        let running = self.category_scan_running.clone();
        std::thread::spawn(move || {
            let started = Instant::now();
            let sizes = platform::media_category_sizes()
                .map(|[images, videos, audio, files]| files::CategorySizes {
                    images,
                    videos,
                    audio,
                    files,
                })
                .filter(|sizes| sizes.total() > 0)
                .unwrap_or_else(|| files::scan_category_sizes(&root));
            log::info!("Category stats updated in {:?}", started.elapsed());
            if let Ok(mut guard) = cache.lock() {
                *guard = Some(sizes);
            }
            platform::save_category_cache(sizes);

            let running_for_callback = running.clone();
            let result = slint::invoke_from_event_loop(move || {
                if let Some(window) = weak.upgrade() {
                    apply_category_sizes(&window, sizes, used_ratio);
                    window.set_category_loading(false);
                }
                running_for_callback.store(false, Ordering::SeqCst);
            });
            if result.is_err() {
                running.store(false, Ordering::SeqCst);
            }
        });
    }

    fn start_recent_scan(&mut self) {
        if self.permission != PermissionState::Granted || self.recent_scan_running.load(Ordering::SeqCst) {
            return;
        }
        let now = Instant::now();
        if let Some(last) = self.last_recent_scan {
            if now.duration_since(last) < Duration::from_secs(4) {
                return;
            }
        }
        self.last_recent_scan = Some(now);
        if self.recent_scan_running.swap(true, Ordering::SeqCst) {
            return;
        }
        let root = self.root.clone();
        let pending = self.pending_recent_scan.clone();
        let running = self.recent_scan_running.clone();
        std::thread::spawn(move || {
            let paths = files::scan_recent_files(&root, MAX_RECENT_ITEMS * 2);
            let entries: Vec<platform::RecentEntry> = paths
                .into_iter()
                .filter_map(|path| {
                    let meta = std::fs::metadata(&path).ok()?;
                    if !meta.is_file() {
                        return None;
                    }
                    let time = meta
                        .modified()
                        .ok()
                        .and_then(|time| time.duration_since(UNIX_EPOCH).ok())
                        .map(|duration| duration.as_secs())
                        .unwrap_or(0);
                    Some(platform::RecentEntry { path, time })
                })
                .collect();
            if let Ok(mut guard) = pending.lock() {
                *guard = Some(entries);
            }
            running.store(false, Ordering::SeqCst);
        });
        let Some(weak) = self.self_ref.clone() else {
            return;
        };
        self.recent_timer.start(
            slint::TimerMode::Repeated,
            Duration::from_millis(120),
            move || {
                if let Some(state) = weak.upgrade() {
                    state.borrow_mut().poll_recent_scan();
                }
            },
        );
    }

    fn poll_recent_scan(&mut self) {
        let pending = self
            .pending_recent_scan
            .lock()
            .ok()
            .and_then(|mut guard| guard.take());
        if let Some(entries) = pending {
            self.recent_modified = entries;
            self.recent_timer.stop();
            self.sync_recent_ui();
            return;
        }
        if !self.recent_scan_running.load(Ordering::SeqCst) {
            let pending = self
                .pending_recent_scan
                .lock()
                .ok()
                .and_then(|mut guard| guard.take());
            if let Some(entries) = pending {
                self.recent_modified = entries;
                self.sync_recent_ui();
            }
            self.recent_timer.stop();
        }
    }

    fn go_home(&mut self) {
        self.cancel_browser_tasks();
        self.archive = None;
        self.screen = 0;
        self.hide_loading_indicator();
        self.window.set_screen(0);
        self.window.set_sidebar_open(false);
        self.window.set_search_open(false);
        self.window.set_quick_create_open(false);
        self.window.set_browser_menu_open(false);
        self.window.set_bookmark_panel_open(false);
        self.window.set_browser_read_only(false);
        self.exit_selection_mode();
        self.back_stack.clear();
        self.forward_stack.clear();
        self.window.set_browser_can_back(false);
        self.window.set_browser_can_forward(false);
        self.prune_recent();
        self.refresh_home_stats();
    }

    fn go_tools(&mut self) {
        self.cancel_browser_tasks();
        self.archive = None;
        self.screen = 5;
        self.hide_loading_indicator();
        self.window.set_screen(5);
        self.window.set_sidebar_open(false);
        self.window.set_search_open(false);
        self.window.set_quick_create_open(false);
        self.window.set_browser_menu_open(false);
        self.window.set_bookmark_panel_open(false);
        self.exit_selection_mode();
    }

    fn go_about(&mut self) {
        self.cancel_browser_tasks();
        self.archive = None;
        self.screen = 6;
        self.hide_loading_indicator();
        self.window.set_screen(6);
        self.window.set_sidebar_open(false);
        self.window.set_search_open(false);
        self.window.set_quick_create_open(false);
        self.window.set_browser_menu_open(false);
        self.window.set_bookmark_panel_open(false);
        self.exit_selection_mode();
    }

    // ---------------------------------------------------------------- trash

    fn refresh_trash_ui(&mut self) {
        let items = files::list_trash(&platform::trash_dir());
        let total: u64 = items.iter().fold(0u64, |acc, item| acc.saturating_add(item.size));
        let summary = if items.is_empty() {
            "Trash is empty".to_string()
        } else {
            let noun = if items.len() == 1 { "item" } else { "items" };
            format!("{} {noun} · {}", items.len(), files::format_size(total))
        };
        let ui_items: Vec<TrashItem> = items
            .iter()
            .map(|item| {
                let meta = if item.is_dir {
                    format!("{} · Folder", files::format_timestamp(item.deleted_at))
                } else {
                    format!(
                        "{} · {}",
                        files::format_timestamp(item.deleted_at),
                        files::format_size(item.size)
                    )
                };
                TrashItem {
                    id: item.id.clone().into(),
                    name: item.name.clone().into(),
                    original_path: item.original_path.to_string_lossy().into_owned().into(),
                    meta_text: meta.into(),
                    is_dir: item.is_dir,
                }
            })
            .collect();
        self.window.set_trash_items(ModelRc::new(VecModel::from(ui_items)));
        self.window.set_trash_summary(summary.into());
    }

    fn go_trash(&mut self) {
        self.cancel_browser_tasks();
        self.archive = None;
        self.screen = 7;
        self.hide_loading_indicator();
        self.window.set_screen(7);
        self.window.set_sidebar_open(false);
        self.window.set_search_open(false);
        self.window.set_quick_create_open(false);
        self.window.set_browser_menu_open(false);
        self.window.set_bookmark_panel_open(false);
        self.exit_selection_mode();
        self.refresh_trash_ui();
    }

    fn restore_trash(&mut self, id: String) {
        match files::restore_from_trash(&platform::trash_dir(), &id) {
            Ok(path) => {
                let name = path
                    .file_name()
                    .map(|n| n.to_string_lossy().into_owned())
                    .unwrap_or_else(|| path.to_string_lossy().into_owned());
                self.refresh_trash_ui();
                self.refresh_home_stats();
                self.toast(format!("Restored \"{name}\""));
            }
            Err(err) => {
                self.toast(err);
                self.refresh_trash_ui();
            }
        }
    }

    fn delete_trash_item(&mut self, id: String) {
        if self.op_in_progress {
            self.toast("Please wait, another file operation is in progress");
            return;
        }
        self.show_permanent_delete_dialog(vec![id]);
    }

    fn empty_trash(&mut self) {
        let ids: Vec<String> = files::list_trash(&platform::trash_dir())
            .into_iter()
            .map(|item| item.id)
            .collect();
        if ids.is_empty() {
            self.toast("Trash is already empty");
            return;
        }
        if self.op_in_progress {
            self.toast("Please wait, another file operation is in progress");
            return;
        }
        self.show_permanent_delete_dialog(ids);
    }

    // ---------------------------------------------------------------- tools

    fn spawn_tool_task<F>(
        &mut self,
        kind: i32,
        title: &str,
        action_label: &str,
        empty_text: &str,
        work: F,
    ) where
        F: FnOnce() -> (String, Vec<ToolRowData>) + Send + 'static,
    {
        if self.tool_running {
            self.toast("Please wait, a scan is already running");
            return;
        }
        self.tool_running = true;
        self.tool_kind = kind;
        self.begin_loading("tool");
        self.toast("Scanning storage…");
        let pending = self.pending_tool.clone();
        let kind_value = kind;
        let title_value = title.to_string();
        let action_value = action_label.to_string();
        let empty_value = empty_text.to_string();
        std::thread::spawn(move || {
            let (subtitle, rows) = work();
            if let Ok(mut guard) = pending.lock() {
                *guard = Some(ToolScanResult {
                    kind: kind_value,
                    title: title_value,
                    subtitle,
                    rows,
                    action_label: action_value,
                    empty_text: empty_value,
                });
            }
        });
        let Some(weak) = self.self_ref.clone() else {
            return;
        };
        self.tool_timer.start(
            slint::TimerMode::Repeated,
            Duration::from_millis(32),
            move || {
                if let Some(state) = weak.upgrade() {
                    state.borrow_mut().poll_tool_result();
                }
            },
        );
    }

    fn poll_tool_result(&mut self) {
        let result = self.pending_tool.lock().ok().and_then(|mut guard| guard.take());
        let Some(result) = result else {
            return;
        };
        self.tool_running = false;
        self.tool_timer.stop();
        self.end_loading("tool");
        self.tool_kind = result.kind;
        let action_visible = !result.action_label.is_empty() && !result.rows.is_empty();
        let ui_rows: Vec<ToolItem> = result
            .rows
            .into_iter()
            .map(|row| ToolItem {
                title: row.title.into(),
                subtitle: row.subtitle.into(),
                path: row.path.into(),
            })
            .collect();
        self.window.set_tools_title(result.title.into());
        self.window.set_tools_subtitle(result.subtitle.into());
        self.window.set_tools_empty_text(result.empty_text.into());
        self.window.set_tools_action_label(result.action_label.into());
        self.window.set_tools_action_visible(action_visible);
        self.window.set_tools_items(ModelRc::new(VecModel::from(ui_rows)));
        self.screen = 8;
        self.window.set_screen(8);
        self.window.set_sidebar_open(false);
        self.exit_selection_mode();
        self.stop_music_ui_if_needed();
    }

    fn stop_music_ui_if_needed(&mut self) {}

    fn tools_back(&mut self) {
        if self.tool_running {
            self.toast("Scan is still running…");
            return;
        }
        self.go_tools();
    }

    fn run_tool(&mut self, id: i32) {
        let root = self.root.clone();
        match id {
            0 => {
                let root_scan = root.clone();
                self.spawn_tool_task(
                    0,
                    "Storage analyzer",
                    "",
                    "No large files found",
                    move || {
                        let files = files::find_largest_files(&root_scan, 1024 * 1024, 100);
                        let total: u64 = files.iter().map(|(_, size)| *size).sum();
                        let rows: Vec<ToolRowData> = files
                            .into_iter()
                            .map(|(path, size)| {
                                let title = path
                                    .file_name()
                                    .map(|n| n.to_string_lossy().into_owned())
                                    .unwrap_or_else(|| path.to_string_lossy().into_owned());
                                let parent = path
                                    .parent()
                                    .map(|p| p.to_string_lossy().into_owned())
                                    .unwrap_or_default();
                                ToolRowData {
                                    title,
                                    subtitle: format!("{} · {parent}", files::format_size(size)),
                                    path: parent,
                                }
                            })
                            .collect();
                        let subtitle = format!(
                            "Top {} files ≥ 1 MB · {} total",
                            rows.len(),
                            files::format_size(total)
                        );
                        (subtitle, rows)
                    },
                );
            }
            1 => {
                let root_scan = root.clone();
                self.spawn_tool_task(
                    1,
                    "Duplicate finder",
                    "",
                    "No duplicate files found",
                    move || {
                        let groups = files::find_duplicate_files(&root_scan, 100);
                        let wasted: u64 = groups
                            .iter()
                            .map(|group| group.size.saturating_mul((group.files.len() as u64).saturating_sub(1)))
                            .sum();
                        let mut rows = Vec::new();
                        for group in &groups {
                            for path in &group.files {
                                let title = path
                                    .file_name()
                                    .map(|n| n.to_string_lossy().into_owned())
                                    .unwrap_or_else(|| path.to_string_lossy().into_owned());
                                let parent = path
                                    .parent()
                                    .map(|p| p.to_string_lossy().into_owned())
                                    .unwrap_or_default();
                                rows.push(ToolRowData {
                                    title,
                                    subtitle: format!(
                                        "{} · {parent}",
                                        files::format_size(group.size)
                                    ),
                                    path: parent,
                                });
                            }
                        }
                        let subtitle = format!(
                            "{} duplicate groups · {} reclaimable",
                            groups.len(),
                            files::format_size(wasted)
                        );
                        (subtitle, rows)
                    },
                );
            }
            2 => {
                let root_scan = root.clone();
                self.spawn_tool_task(
                    2,
                    "Large files",
                    "",
                    "No files larger than 50 MB",
                    move || {
                        let files = files::find_largest_files(&root_scan, files::LARGE_FILE_BYTES, 100);
                        let total: u64 = files.iter().map(|(_, size)| *size).sum();
                        let rows: Vec<ToolRowData> = files
                            .into_iter()
                            .map(|(path, size)| {
                                let title = path
                                    .file_name()
                                    .map(|n| n.to_string_lossy().into_owned())
                                    .unwrap_or_else(|| path.to_string_lossy().into_owned());
                                let parent = path
                                    .parent()
                                    .map(|p| p.to_string_lossy().into_owned())
                                    .unwrap_or_default();
                                ToolRowData {
                                    title,
                                    subtitle: format!("{} · {parent}", files::format_size(size)),
                                    path: parent,
                                }
                            })
                            .collect();
                        let subtitle = format!(
                            "{} files larger than 50 MB · {} total",
                            rows.len(),
                            files::format_size(total)
                        );
                        (subtitle, rows)
                    },
                );
            }
            3 => {
                let root_scan = root.clone();
                self.spawn_tool_task(
                    3,
                    "Empty folders",
                    "Delete all empty folders",
                    "No empty folders found",
                    move || {
                        let dirs = files::find_empty_dirs(&root_scan, 200);
                        let rows: Vec<ToolRowData> = dirs
                            .into_iter()
                            .map(|path| {
                                let title = path
                                    .file_name()
                                    .map(|n| n.to_string_lossy().into_owned())
                                    .unwrap_or_else(|| path.to_string_lossy().into_owned());
                                let display = path.to_string_lossy().into_owned();
                                ToolRowData {
                                    title,
                                    subtitle: display.clone(),
                                    path: display,
                                }
                            })
                            .collect::<Vec<_>>();
                        let subtitle = format!("{} empty folders found", rows.len());
                        (subtitle, rows)
                    },
                );
            }
            4 => {
                let root_scan = root.clone();
                self.spawn_tool_task(
                    4,
                    "APK manager",
                    "",
                    "No APK files found",
                    move || {
                        let apks = files::find_apk_files(&root_scan, 200);
                        let total: u64 = apks.iter().map(|(_, size)| *size).sum();
                        let rows = apks
                            .into_iter()
                            .map(|(path, size)| {
                                let title = path
                                    .file_name()
                                    .map(|n| n.to_string_lossy().into_owned())
                                    .unwrap_or_else(|| path.to_string_lossy().into_owned());
                                let parent = path
                                    .parent()
                                    .map(|p| p.to_string_lossy().into_owned())
                                    .unwrap_or_default();
                                ToolRowData {
                                    title,
                                    subtitle: format!("{} · {parent}", files::format_size(size)),
                                    path: parent,
                                }
                            })
                            .collect::<Vec<_>>();
                        let subtitle = format!(
                            "{} APK files · {} total",
                            rows.len(),
                            files::format_size(total)
                        );
                        (subtitle, rows)
                    },
                );
            }
            5 => {
                self.spawn_tool_task(
                    5,
                    "Clear caches",
                    "",
                    "Caches cleared",
                    move || {
                        let subtitle = match platform::clear_caches() {
                            Ok(removed) => format!(
                                "Removed {} from thumbnail and archive preview caches.",
                                files::format_size(removed)
                            ),
                            Err(err) => format!("Couldn't clear caches: {err}"),
                        };
                        (subtitle, Vec::new())
                    },
                );
            }
            6 => {
                self.open_compressor_home();
            }
            _ => {}
        }
    }

    fn tools_action(&mut self) {
        if self.tool_kind != 3 || self.tool_running {
            return;
        }
        let root_scan = self.root.clone();
        self.spawn_tool_task(
            3,
            "Empty folders",
            "Delete all empty folders",
            "No empty folders found",
            move || {
                let removed = match files::clean_empty_dirs(&root_scan) {
                    Ok(count) => count,
                    Err(err) => {
                        return (format!("Couldn't clean empty folders: {err}"), Vec::new());
                    }
                };
                let dirs = files::find_empty_dirs(&root_scan, 200);
                let rows = dirs
                    .into_iter()
                    .map(|path| {
                        let title = path
                            .file_name()
                            .map(|n| n.to_string_lossy().into_owned())
                            .unwrap_or_else(|| path.to_string_lossy().into_owned());
                        let display = path.to_string_lossy().into_owned();
                        ToolRowData {
                            title,
                            subtitle: display.clone(),
                            path: display,
                        }
                    })
                    .collect::<Vec<_>>();
                let subtitle = format!(
                    "Removed {removed} empty folders · {} remaining",
                    rows.len()
                );
                (subtitle, rows)
            },
        );
    }

    fn tools_open_item(&mut self, path_text: String) {
        let path = PathBuf::from(&path_text);
        if !path.is_dir() {
            self.toast("Folder no longer exists");
            return;
        }
        let origin = self.origin_for_path(&path);
        self.open_browser_at(path, origin);
    }

    // ------------------------------------------------------ image compressor

    fn open_compressor_home(&mut self) {
        self.close_action_sheet();
        self.cancel_browser_tasks();
        self.archive = None;
        self.screen = 11;
        self.hide_loading_indicator();
        self.window.set_screen(11);
        self.window.set_sidebar_open(false);
        self.window.set_search_open(false);
        self.window.set_quick_create_open(false);
        self.window.set_browser_menu_open(false);
        self.window.set_bookmark_panel_open(false);
        self.exit_selection_mode();
    }

    fn compressor_home_back(&mut self) {
        if self.op_in_progress {
            self.toast("Compression is still running…");
            return;
        }
        self.go_tools();
    }

    fn compressor_pick_single(&mut self) {
        if self.op_in_progress {
            self.toast("Please wait, another file operation is in progress");
            return;
        }
        self.picker_mode = 3;
        self.picker_target = None;
        self.picker_stack.clear();
        self.picker_dir = self.root.clone();
        self.screen = 9;
        self.window.set_screen(9);
        self.window.set_sidebar_open(false);
        self.window.set_search_open(false);
        self.window.set_browser_menu_open(false);
        self.window.set_bookmark_panel_open(false);
        self.window.set_picker_title("Select an image".into());
        self.window.set_picker_action_label("".into());
        self.window
            .set_picker_empty_text("No images in this folder".into());
        self.window
            .set_picker_hint("Tap an image to compress it".into());
        self.refresh_picker_ui();
    }

    fn compressor_open_batch(&mut self) {
        if self.op_in_progress {
            self.toast("Please wait, another file operation is in progress");
            return;
        }
        self.open_compressor(self.root.clone(), true, 11);
        // Batch parallel mode is explicitly chosen by the user, so open the
        // advanced background controls with Internal storage and max workers.
        self.window.set_compressor_advanced(true);
        self.window.set_compressor_scope(1);
        self.window.set_compressor_type_filter(0);
        let max_workers = self.window.get_compressor_max_workers().max(1);
        self.window
            .set_compressor_workers(max_workers.to_string().into());
    }

    fn open_compressor(&mut self, source: PathBuf, folder_mode: bool, return_screen: i32) {
        self.close_action_sheet();
        if self.op_in_progress {
            self.toast("Please wait, another file operation is in progress");
            return;
        }
        let title = if folder_mode && source == self.root {
            "Internal storage".to_string()
        } else {
            source
                .file_name()
                .map(|name| name.to_string_lossy().into_owned())
                .unwrap_or_else(|| "Internal storage".to_string())
        };
        let detail = if folder_mode {
            format!("Folder · {}", source.to_string_lossy())
        } else {
            let size = std::fs::metadata(&source).map(|meta| meta.len()).unwrap_or(0);
            format!(
                "{} · {}",
                files::file_description(&title),
                files::format_size(size)
            )
        };
        self.compressor_return_screen = return_screen;
        self.compressor_source = Some(source);
        self.compressor_folder = folder_mode;
        self.window.set_compressor_source_title(title.into());
        self.window.set_compressor_source_detail(detail.into());
        self.window.set_compressor_folder_mode(folder_mode);
        self.window.set_compressor_advanced(false);
        self.window.set_compressor_confirm_open(false);
        self.window.set_compressor_scope(0);
        self.window.set_compressor_type_filter(0);
        self.window.set_compressor_start_confirm_open(false);
        self.sync_compressor_ram_limit();
        self.screen = 10;
        self.window.set_screen(10);
        self.window.set_sidebar_open(false);
        self.window.set_search_open(false);
        self.window.set_quick_create_open(false);
        self.window.set_browser_menu_open(false);
        self.window.set_bookmark_panel_open(false);
        self.exit_selection_mode();
        self.hide_loading_indicator();
    }

    fn action_compress_image(&mut self) {
        self.close_action_sheet();
        if self.block_if_read_only() {
            return;
        }
        let Some(selected) = self.selected.clone() else {
            return;
        };
        if selected.is_dir || !files::is_compressible_image(&selected.name) {
            self.toast("Select an image to compress");
            return;
        }
        if self.archive.is_some() {
            self.toast("Images inside archives must be extracted first");
            return;
        }
        self.open_compressor(selected.path, false, 1);
    }

    fn sync_compressor_ram_limit(&mut self) {
        let ram = platform::total_ram_bytes();
        let fallback = 4 * 1024 * 1024 * 1024u64;
        let max_workers = files::max_image_workers(ram.unwrap_or(fallback));
        let label = match ram {
            Some(bytes) => format!("{} RAM", files::format_size(bytes)),
            None => "RAM unknown".to_string(),
        };
        self.window.set_compressor_max_workers(max_workers as i32);
        self.window.set_compressor_ram_label(label.into());
        self.window.set_compressor_workers(max_workers.to_string().into());
    }

    fn compressor_advanced_request(&mut self) {
        self.window.set_compressor_confirm_open(true);
    }

    fn compressor_advanced_confirm(&mut self) {
        self.window.set_compressor_confirm_open(false);
        self.window.set_compressor_advanced(true);
        let max_workers = self.window.get_compressor_max_workers().max(1);
        self.window
            .set_compressor_workers(max_workers.to_string().into());
    }

    fn compressor_advanced_cancel(&mut self) {
        self.window.set_compressor_confirm_open(false);
    }

    fn compressor_workers_edited(&mut self, value: String) {
        let max_workers = self.window.get_compressor_max_workers().max(1) as usize;
        if let Ok(parsed) = value.trim().parse::<usize>() {
            if parsed > max_workers {
                self.window
                    .set_compressor_workers(max_workers.to_string().into());
            }
        }
    }

    fn compressor_back(&mut self) {
        if self.window.get_compressor_start_confirm_open() {
            self.window.set_compressor_start_confirm_open(false);
            return;
        }
        if self.window.get_compressor_confirm_open() {
            self.window.set_compressor_confirm_open(false);
            return;
        }
        if self.op_in_progress {
            self.toast("Compression is still running…");
            return;
        }
        self.compressor_source = None;
        match self.compressor_return_screen {
            11 => self.open_compressor_home(),
            5 => self.go_tools(),
            _ => {
                self.screen = 1;
                self.window.set_screen(1);
                self.refresh_browser();
            }
        }
    }

    fn compressor_start(&mut self) {
        self.compressor_start_inner(false);
    }

    fn compressor_start_confirmed(&mut self) {
        self.window.set_compressor_start_confirm_open(false);
        self.compressor_start_inner(true);
    }

    fn compressor_start_cancel(&mut self) {
        self.window.set_compressor_start_confirm_open(false);
    }

    fn compressor_start_inner(&mut self, confirmed: bool) {
        if self.op_in_progress {
            self.toast("Please wait, another file operation is in progress");
            return;
        }
        let Some(mut source) = self.compressor_source.clone() else {
            self.toast("No image selected");
            return;
        };
        let mut folder_mode = self.compressor_folder;
        if !source.exists() {
            self.toast("Source no longer exists");
            return;
        }
        if !folder_mode && std::fs::metadata(&source).map(|m| m.is_dir()).unwrap_or(false) {
            self.toast("Source is not an image");
            return;
        }

        let raw_format_choice = self.window.get_compressor_format();
        let smart = self.window.get_compressor_smart();
        // Smart mode with Original selected uses the best auto format (WebP).
        let format_choice = if smart && raw_format_choice == 0 {
            4
        } else {
            raw_format_choice
        };
        let quality = self.window.get_compressor_quality().clamp(1, 100);
        let target_kb = self.window.get_compressor_target_kb().clamp(50, 10_240);
        let target_bytes = if smart {
            (target_kb as u64) * 1024
        } else {
            0
        };
        let max_dim_choice = self.window.get_compressor_max_dim();
        let max_dim = if max_dim_choice == -1 {
            let text = self.window.get_compressor_custom_dim();
            match text.trim().parse::<i32>() {
                Ok(value) if (1..=100_000).contains(&value) => value,
                _ => {
                    self.toast("Enter a valid max resolution between 1 and 100000 px");
                    return;
                }
            }
        } else {
            max_dim_choice.max(0)
        };
        let replace = self.window.get_compressor_replace();
        let mut recursive = self.window.get_compressor_recursive();

        let advanced = self.window.get_compressor_advanced();
        let type_filter = if advanced {
            self.window.get_compressor_type_filter()
        } else {
            0
        };
        let workers = if advanced {
            let max_workers = self.window.get_compressor_max_workers().max(1) as usize;
            let text = self.window.get_compressor_workers();
            match text.trim().parse::<usize>() {
                Ok(value) if value >= 1 => {
                    let clamped = value.min(max_workers);
                    if clamped != value {
                        self.window
                            .set_compressor_workers(clamped.to_string().into());
                        self.toast(format!(
                            "Parallel workers locked to phone RAM limit ({max_workers})"
                        ));
                    }
                    clamped
                }
                _ => {
                    self.toast(format!(
                        "Enter a worker count between 1 and {max_workers}"
                    ));
                    return;
                }
            }
        } else {
            1
        };

        if advanced {
            if self.window.get_compressor_scope() == 1 {
                // Internal storage: always scan the whole phone recursively.
                source = self.root.clone();
                folder_mode = true;
                recursive = true;
            } else if !folder_mode {
                // Folder scope for a single-image entry compresses that image's
                // folder and subfolders.
                if let Some(parent) = source.parent() {
                    source = parent.to_path_buf();
                    folder_mode = true;
                    recursive = true;
                }
            }
        }

        if !confirmed && (advanced || replace) {
            let scope_text = if advanced {
                if self.window.get_compressor_scope() == 1 {
                    "Internal storage".to_string()
                } else {
                    format!("Folder · {}", source.to_string_lossy())
                }
            } else if folder_mode {
                format!("Folder · {}", source.to_string_lossy())
            } else {
                format!(
                    "Selected image · {}",
                    source
                        .file_name()
                        .map(|name| name.to_string_lossy().into_owned())
                        .unwrap_or_else(|| "image".to_string())
                )
            };
            let filter_text = match type_filter {
                1 => "JPG only",
                2 => "PNG only",
                3 => "WebP only",
                _ => "All images",
            };
            let replace_text = if replace {
                "Matching originals will be replaced"
            } else {
                "Compressed copies will be saved next to originals (extra storage needed)"
            };
            let free_text = files::storage_stats(&source)
                .map(|stats| format!(" Free space: {}.", files::format_size(stats.available)))
                .unwrap_or_default();
            let smart_text = if target_bytes > 0 {
                format!(" Smart target: {target_kb} KB.")
            } else {
                String::new()
            };
            let summary = if advanced {
                format!(
                    "Scope: {scope_text}. Images: {filter_text}. Parallel workers: {workers}.{smart_text} {replace_text}.{free_text}"
                )
            } else {
                format!("{scope_text}.{smart_text} {replace_text}.{free_text}")
            };
            self.window.set_compressor_start_summary(summary.into());
            self.window
                .set_compressor_start_confirm_label(if replace { "Overwrite & start" } else { "Start" }.into());
            self.window.set_compressor_start_danger(replace);
            self.window.set_compressor_start_confirm_open(true);
            return;
        }
        self.window.set_compressor_start_confirm_open(false);

        self.op_in_progress = true;
        self.begin_loading("fileop");
        self.begin_op_progress("Compressing images", if folder_mode { 1 } else { 1 });
        let pending = self.pending_op.clone();
        let cancel = self.op_cancel.clone();
        let progress = self.op_progress.clone();
        std::thread::spawn(move || {
            let result = run_image_compression(
                source,
                folder_mode,
                format_choice,
                quality,
                max_dim,
                replace,
                recursive,
                type_filter,
                workers,
                target_bytes,
                &cancel,
                &progress,
            );
            if let Ok(mut guard) = pending.lock() {
                *guard = Some(FileOpResult {
                    kind: FileOpKind::Compress,
                    result,
                    removed: Vec::new(),
                    clipboard_consumed: Vec::new(),
                });
            }
        });
        self.start_op_timer();
    }

    // ---------------------------------------------------------- folder picker

    fn picker_open_mode(&mut self, mode: i32) {
        self.close_action_sheet();
        let Some(selected) = self.selected.clone() else {
            return;
        };
        if self.op_in_progress {
            self.toast("Please wait, another file operation is in progress");
            return;
        }
        if mode != 0 && self.block_if_read_only() {
            return;
        }
        self.picker_mode = mode;
        self.picker_target = Some(selected.path);
        self.picker_stack.clear();
        self.picker_dir = self.current_dir.clone();
        self.screen = 9;
        self.window.set_screen(9);
        self.window.set_sidebar_open(false);
        self.window.set_search_open(false);
        self.window.set_browser_menu_open(false);
        self.window.set_bookmark_panel_open(false);
        let (title, action) = match mode {
            0 => ("Move to folder", "Move here"),
            1 => ("Extract to folder", "Extract here"),
            _ => ("Compress into folder", "Compress here"),
        };
        self.window.set_picker_title(title.into());
        self.window.set_picker_action_label(action.into());
        self.window.set_picker_empty_text("No subfolders".into());
        self.window.set_picker_hint("".into());
        self.refresh_picker_ui();
    }

    fn refresh_picker_ui(&mut self) {
        let dir = self.picker_dir.clone();
        let image_mode = self.picker_mode == 3;
        let items: Vec<PickerItem> = match files::list_dir(&dir, SortKey::Name) {
            Ok(entries) => entries
                .into_iter()
                .filter(|entry| !entry.name.starts_with('.'))
                .filter_map(|entry| {
                    if entry.is_dir {
                        Some(PickerItem {
                            name: entry.name.into(),
                            path: entry.path.to_string_lossy().into_owned().into(),
                            is_dir: true,
                            detail: "".into(),
                        })
                    } else if image_mode && files::is_compressible_image(&entry.name) {
                        Some(PickerItem {
                            name: entry.name.into(),
                            path: entry.path.to_string_lossy().into_owned().into(),
                            is_dir: false,
                            detail: files::format_size(entry.size).into(),
                        })
                    } else {
                        None
                    }
                })
                .collect(),
            Err(_) => Vec::new(),
        };
        self.window.set_picker_items(ModelRc::new(VecModel::from(items)));
        self.window
            .set_picker_path(dir.to_string_lossy().into_owned().into());
    }

    fn picker_back(&mut self) {
        if let Some(parent) = self.picker_stack.pop() {
            self.picker_dir = parent;
            self.refresh_picker_ui();
        } else {
            self.picker_cancel();
        }
    }

    fn picker_open_dir(&mut self, path_text: String) {
        let path = PathBuf::from(&path_text);
        if path.is_dir() {
            self.picker_stack.push(self.picker_dir.clone());
            self.picker_dir = path;
            self.refresh_picker_ui();
            return;
        }
        if self.picker_mode == 3 && path.is_file() {
            let name = path
                .file_name()
                .map(|n| n.to_string_lossy().into_owned())
                .unwrap_or_default();
            if files::is_compressible_image(&name) {
                if self.op_in_progress {
                    self.toast("Please wait, another file operation is in progress");
                    return;
                }
                self.picker_target = None;
                self.picker_stack.clear();
                self.open_compressor(path, false, 11);
                return;
            }
            self.toast("Select a supported image file");
            return;
        }
        self.toast("Folder no longer exists");
        self.refresh_picker_ui();
    }

    fn picker_cancel(&mut self) {
        self.picker_target = None;
        self.picker_stack.clear();
        if self.picker_mode == 3 {
            self.open_compressor_home();
        } else {
            self.go_back_to_browser_after_picker();
        }
    }

    fn go_back_to_browser_after_picker(&mut self) {
        self.screen = 1;
        self.window.set_screen(1);
        self.refresh_browser();
    }

    fn picker_choose(&mut self) {
        let Some(target) = self.picker_target.clone() else {
            self.picker_cancel();
            return;
        };
        let dest = self.picker_dir.clone();
        let mode = self.picker_mode;
        if self.op_in_progress {
            self.toast("Please wait, another file operation is in progress");
            return;
        }
        if mode == 0 {
            if target.parent() == Some(dest.as_path()) {
                self.picker_cancel();
                self.toast("Already in this folder");
                return;
            }
            if target.is_dir() && dest.starts_with(&target) {
                self.toast("Can't move a folder into itself");
                return;
            }
            self.picker_target = None;
            let name = target
                .file_name()
                .map(|n| n.to_string_lossy().into_owned())
                .unwrap_or_else(|| target.to_string_lossy().into_owned());
            self.go_back_to_browser_after_picker();
            self.op_in_progress = true;
            self.begin_loading("fileop");
            self.begin_op_progress("Moving item", 1);
            let pending = self.pending_op.clone();
            std::thread::spawn(move || {
                let result = match files::move_entry_to(&target, &dest) {
                    Ok(_) => Ok(format!("Moved \"{name}\"")),
                    Err(err) => Err(err),
                };
                if let Ok(mut guard) = pending.lock() {
                    *guard = Some(FileOpResult {
                        kind: FileOpKind::PasteCut,
                        result,
                        removed: Vec::new(),
                        clipboard_consumed: Vec::new(),
                    });
                }
            });
            self.start_op_timer();
            return;
        }
        if mode == 1 {
            self.picker_target = None;
            let archive_path = target.clone();
            let file_name = target
                .file_name()
                .map(|n| n.to_string_lossy().into_owned())
                .unwrap_or_else(|| "Extracted".to_string());
            let stem = Path::new(&file_name)
                .file_stem()
                .map(|s| s.to_string_lossy().into_owned())
                .filter(|s| !s.is_empty())
                .unwrap_or_else(|| "Extracted".to_string());
            self.go_back_to_browser_after_picker();
            self.op_in_progress = true;
            self.begin_loading("fileop");
            self.begin_op_progress("Extracting ZIP", 1);
            let pending = self.pending_op.clone();
            std::thread::spawn(move || {
                let dest_dir = files::unique_path(&dest, &stem, true);
                let dest_name = dest_dir
                    .file_name()
                    .map(|n| n.to_string_lossy().into_owned())
                    .unwrap_or_else(|| stem.clone());
                let result = match archive::extract_all(&archive_path, &dest_dir) {
                    Ok(count) => {
                        let noun = if count == 1 { "file" } else { "files" };
                        Ok(format!("Extracted {count} {noun} to \"{dest_name}\""))
                    }
                    Err(err) => {
                        let _ = std::fs::remove_dir_all(&dest_dir);
                        Err(err)
                    }
                };
                if let Ok(mut guard) = pending.lock() {
                    *guard = Some(FileOpResult {
                        kind: FileOpKind::Extract,
                        result,
                        removed: Vec::new(),
                        clipboard_consumed: Vec::new(),
                    });
                }
            });
            self.start_op_timer();
            return;
        }
        // Compress into chosen folder
        self.picker_target = None;
        let source = target.clone();
        let file_name = target
            .file_name()
            .map(|n| n.to_string_lossy().into_owned())
            .unwrap_or_else(|| "Archive".to_string());
        let stem = if target.is_dir() {
            file_name
        } else {
            Path::new(&file_name)
                .file_stem()
                .map(|s| s.to_string_lossy().into_owned())
                .filter(|s| !s.is_empty())
                .unwrap_or_else(|| "Archive".to_string())
        };
        self.go_back_to_browser_after_picker();
        self.op_in_progress = true;
        self.begin_loading("fileop");
        self.begin_op_progress("Compressing to ZIP", 1);
        let pending = self.pending_op.clone();
        std::thread::spawn(move || {
            let target_zip = files::unique_path(&dest, &format!("{stem}.zip"), false);
            let target_name = target_zip
                .file_name()
                .map(|n| n.to_string_lossy().into_owned())
                .unwrap_or_else(|| "archive.zip".to_string());
            let result = match archive::create_zip(&[source], &target_zip) {
                Ok(_) => Ok(format!("Compressed to \"{target_name}\"")),
                Err(err) => {
                    let _ = std::fs::remove_file(&target_zip);
                    Err(err)
                }
            };
            if let Ok(mut guard) = pending.lock() {
                *guard = Some(FileOpResult {
                    kind: FileOpKind::Compress,
                    result,
                    removed: Vec::new(),
                    clipboard_consumed: Vec::new(),
                });
            }
        });
        self.start_op_timer();
    }

    // ------------------------------------------------------------- browsing

    fn open_browser(&mut self, downloads_origin: bool) {
        if downloads_origin {
            self.open_browser_at(self.downloads.clone(), ORIGIN_DOWNLOADS);
        } else {
            self.open_browser_at(self.root.clone(), ORIGIN_ALL_FILES);
        }
    }

    fn open_root_folder(&mut self) {
        self.open_browser_at(PathBuf::from("/"), ORIGIN_ROOT);
    }

    fn open_android_folder(&mut self) {
        let path = self.root.join("Android");
        if let Err(err) = std::fs::metadata(&path) {
            if err.kind() == std::io::ErrorKind::NotFound {
                self.toast("Android folder not found");
                return;
            }
        }
        self.open_browser_at(path, ORIGIN_ANDROID);
    }

    fn origin_for_path(&self, path: &Path) -> i32 {
        if path.starts_with(&self.downloads) {
            ORIGIN_DOWNLOADS
        } else if path.starts_with(&self.root) {
            ORIGIN_ALL_FILES
        } else {
            ORIGIN_ROOT
        }
    }

    fn open_browser_at(&mut self, path: PathBuf, origin: i32) {
        self.refresh_permission();
        self.archive = None;
        self.browser_origin = origin;
        self.read_only = origin == ORIGIN_ROOT || !path.starts_with(&self.root);
        self.browser_root = match origin {
            ORIGIN_DOWNLOADS => self.downloads.clone(),
            ORIGIN_ROOT => PathBuf::from("/"),
            ORIGIN_ANDROID => self.root.join("Android"),
            _ => self.root.clone(),
        };
        self.screen = 1;
        self.window.set_screen(1);
        self.window.set_browser_origin(origin);
        self.window.set_browser_read_only(self.read_only);
        self.window.set_sidebar_open(false);
        self.search.clear();
        self.search_content.clear();
        self.window.set_search_content_query("".into());
        self.filter = 0;
        self.size_filter = 0;
        self.date_filter = 0;
        self.custom_size.clear();
        self.custom_time.clear();
        self.window.set_filter_mode(0);
        self.window.set_size_filter_mode(0);
        self.window.set_date_filter_mode(0);
        self.window.set_custom_size_query("".into());
        self.window.set_custom_time_query("".into());
        self.window.set_sort_dropdown_open(false);
        self.window.set_search_query("".into());
        self.window.set_search_open(false);
        self.window.set_quick_create_open(false);
        self.window.set_quick_create_value("".into());
        self.window.set_quick_create_error("".into());
        self.window.set_browser_menu_open(false);
        self.window.set_bookmark_panel_open(false);
        self.exit_selection_mode();
        self.back_stack.clear();
        self.forward_stack.clear();
        self.window.set_browser_can_back(false);
        self.window.set_browser_can_forward(false);
        self.entries.clear();
        self.visible.clear();
        self.window.set_entries(ModelRc::new(VecModel::from(Vec::<FileItem>::new())));
        sync_grid_rows_from_window(&self.window);

        if self.permission != PermissionState::Granted {
            self.cancel_browser_tasks();
            self.current_dir = path;
            self.window.set_entries(ModelRc::new(VecModel::from(Vec::<FileItem>::new())));
        sync_grid_rows_from_window(&self.window);
            self.window.set_entry_count_text("".into());
            self.update_location_props();
            self.toast("Storage access needed");
            return;
        }

        if !path.starts_with(&self.browser_root) {
            self.browser_root = path.clone();
        }
        self.current_dir = path;
        self.reload_list();
    }

    fn current_location(&self) -> BrowseLocation {
        match &self.archive {
            Some(view) => BrowseLocation::Archive(view.clone()),
            None => BrowseLocation::Dir(self.current_dir.clone()),
        }
    }

    fn physical_read_only(&self, path: &Path) -> bool {
        self.browser_origin == ORIGIN_ROOT || !path.starts_with(&self.root)
    }

    fn physical_path_text(&self, dir: &Path) -> String {
        if dir == Path::new("/") {
            "Read-only · /".to_string()
        } else if self.physical_read_only(dir) && !dir.starts_with(&self.root) {
            format!("Read-only · {}", dir.to_string_lossy())
        } else if let Ok(relative) = dir.strip_prefix(&self.root) {
            if relative.as_os_str().is_empty() {
                "Internal storage".to_string()
            } else {
                let parts: Vec<String> = relative
                    .components()
                    .map(|c| c.as_os_str().to_string_lossy().into_owned())
                    .collect();
                format!("Internal storage / {}", parts.join(" / "))
            }
        } else {
            dir.to_string_lossy().into_owned()
        }
    }

    fn archive_path_text(&self, archive: &ArchiveView) -> String {
        let mut text = archive.display_prefix.clone();
        if !text.is_empty() {
            text.push_str(" / ");
        }
        text.push_str(&archive.display_name);
        let inner = archive.inner_dir.trim_matches('/');
        if !inner.is_empty() {
            let parts: Vec<&str> = inner.split('/').collect();
            text.push_str(" / ");
            text.push_str(&parts.join(" / "));
        }
        text
    }

    fn current_path_text(&self) -> String {
        match &self.archive {
            Some(archive) => self.archive_path_text(archive),
            None => self.physical_path_text(&self.current_dir),
        }
    }

    fn navigate_to(&mut self, path: PathBuf) {
        if self.archive.is_none() && path == self.current_dir {
            return;
        }
        let current = self.current_location();
        self.back_stack.push(current);
        self.forward_stack.clear();
        self.navigate_to_raw(path);
    }

    fn navigate_archive_inner(&mut self, inner_dir: String) {
        let Some(archive) = self.archive.clone() else {
            return;
        };
        if archive.inner_dir == inner_dir {
            return;
        }
        let current = self.current_location();
        self.back_stack.push(current);
        self.forward_stack.clear();
        self.navigate_archive_raw(ArchiveView {
            inner_dir,
            ..archive
        });
    }

    fn navigate_to_raw(&mut self, path: PathBuf) {
        self.archive = None;
        self.read_only = self.physical_read_only(&path);
        self.window.set_browser_read_only(self.read_only);
        self.current_dir = path;
        self.clear_and_reload_browser();
    }

    fn navigate_archive_raw(&mut self, archive: ArchiveView) {
        self.archive = Some(archive);
        self.read_only = true;
        self.window.set_browser_read_only(true);
        self.clear_and_reload_browser();
    }

    fn clear_and_reload_browser(&mut self) {
        self.search.clear();
        self.search_content.clear();
        self.window.set_search_query("".into());
        self.window.set_search_content_query("".into());
        self.window.set_search_open(false);
        self.window.set_quick_create_open(false);
        self.window.set_quick_create_error("".into());
        self.window.set_browser_menu_open(false);
        self.window.set_bookmark_panel_open(false);
        self.exit_selection_mode();
        // Clear the previous folder right away so the new location feels instant;
        // the loading bar stays visible until the background read completes.
        self.entries.clear();
        self.visible.clear();
        self.window.set_entries(ModelRc::new(VecModel::from(Vec::<FileItem>::new())));
        sync_grid_rows_from_window(&self.window);
        self.window.set_entry_count_text("".into());
        self.sync_browser_navigation();
        self.update_location_props();
        self.reload_list();
    }

    fn restore_location(&mut self, location: BrowseLocation) {
        match location {
            BrowseLocation::Dir(path) => self.navigate_to_raw(path),
            BrowseLocation::Archive(view) => self.navigate_archive_raw(view),
        }
    }

    fn enter_archive(&mut self, archive_path: PathBuf, display_name: String) {
        let parent = archive_path
            .parent()
            .map(Path::to_path_buf)
            .unwrap_or_else(|| PathBuf::from("/"));
        if self.screen != 1
            || self.archive.is_some()
            || self.current_dir != parent
            || self.permission != PermissionState::Granted
        {
            let origin = self.origin_for_path(&parent);
            self.open_browser_at(parent, origin);
        }
        if self.permission != PermissionState::Granted {
            self.toast("Storage access needed");
            return;
        }
        let current = self.current_location();
        self.back_stack.push(current);
        self.forward_stack.clear();
        let display_prefix = self.physical_path_text(&self.current_dir);
        self.navigate_archive_raw(ArchiveView {
            path: archive_path,
            inner_dir: String::new(),
            display_name,
            display_prefix,
        });
    }

    fn open_nested_archive(&mut self, entry: &FileEntry, parent_archive: &ArchiveView) {
        let inner_file = archive::join_inner(&parent_archive.inner_dir, &entry.name);
        let dest = platform::archive_cache_entry_path(&parent_archive.path, &inner_file);
        if let Err(err) = archive::extract_entry(&parent_archive.path, &inner_file, &dest) {
            self.toast(err);
            return;
        }
        let display_prefix = self.current_path_text();
        let current = self.current_location();
        self.back_stack.push(current);
        self.forward_stack.clear();
        self.navigate_archive_raw(ArchiveView {
            path: dest,
            inner_dir: String::new(),
            display_name: entry.name.clone(),
            display_prefix,
        });
    }

    fn cancel_browser_tasks(&mut self) {
        LIST_GENERATION.fetch_add(1, Ordering::SeqCst);
        FILTER_GENERATION.fetch_add(1, Ordering::SeqCst);
        self.listing_in_progress = false;
        self.browser_busy = false;
        self.window.set_browser_loading(false);
        self.list_timer.stop();
        self.end_loading("list");
        self.end_loading("filter");
    }

    fn set_browser_loading(&mut self, loading: bool) {
        let was_busy = self.browser_busy;
        self.browser_busy = loading;
        if loading {
            if !was_busy {
                self.window.set_loading_bar_shift(false);
                self.start_browser_timer();
            }
            self.window.set_browser_loading(true);
        } else {
            self.window.set_browser_loading(false);
            if !self.listing_in_progress {
                self.list_timer.stop();
            }
        }
    }

    fn reload_list(&mut self) {
        if self.permission != PermissionState::Granted {
            self.cancel_browser_tasks();
            return;
        }
        let generation = LIST_GENERATION.fetch_add(1, Ordering::SeqCst) + 1;
        // Any older search/filter result is no longer valid for the new listing.
        FILTER_GENERATION.fetch_add(1, Ordering::SeqCst);
        self.listing_in_progress = true;
        self.begin_loading("list");
        self.set_browser_loading(true);

        let dir = self.current_dir.clone();
        let archive_view = self.archive.clone();
        let downloads = self.downloads.clone();
        let sort = self.sort;
        let pending = self.pending_list.clone();
        std::thread::spawn(move || {
            let result = if let Some(view) = archive_view {
                archive::list_dir(&view.path, &view.inner_dir, sort)
            } else {
                let mut result = files::list_dir(&dir, sort);
                // The public Download folder is missing on a few fresh devices; create it.
                if result.is_err() && dir == downloads {
                    if std::fs::create_dir_all(&dir).is_ok() {
                        result = files::list_dir(&dir, sort);
                    }
                }
                result
            };
            if let Ok(mut guard) = pending.lock() {
                let should_store = guard
                    .as_ref()
                    .map(|current: &ListResult| generation >= current.generation)
                    .unwrap_or(true);
                if should_store {
                    *guard = Some(ListResult { generation, result });
                }
            }
        });
    }

    fn start_browser_timer(&mut self) {
        let Some(weak) = self.self_ref.clone() else {
            return;
        };
        self.list_timer.start(
            slint::TimerMode::Repeated,
            Duration::from_millis(16),
            move || {
                if let Some(state) = weak.upgrade() {
                    state.borrow_mut().poll_browser_tasks();
                }
            },
        );
    }

    fn poll_browser_tasks(&mut self) {
        self.poll_list_result();
        self.poll_filter_result();
        if !self.browser_busy && !self.listing_in_progress {
            self.list_timer.stop();
        }
    }

    fn poll_list_result(&mut self) {
        let current_generation = LIST_GENERATION.load(Ordering::SeqCst);
        let result = {
            let Ok(mut guard) = self.pending_list.lock() else {
                return;
            };
            match guard.as_ref() {
                Some(entry) if entry.generation == current_generation => guard.take(),
                Some(entry) if entry.generation < current_generation => {
                    // Drop stale work and keep waiting for the newer listing.
                    guard.take();
                    None
                }
                _ => None,
            }
        };
        let Some(result) = result else {
            return;
        };

        self.listing_in_progress = false;
        match result.result {
            Ok(entries) => {
                self.entries = entries;
            }
            Err(err) => {
                self.entries.clear();
                self.toast(err);
            }
        }
        bump_thumbnail_generation();
        // Filtering/searching runs in the background too, with the loading
        // indicator staying active until the new rows are handed to the UI.
        self.start_filter_task_internal();
        self.end_loading("list");
    }

    fn filter_params(&self) -> FilterParams {
        let query = self.search.trim().to_lowercase();
        let content_query = if self.search_content_mode {
            self.search_content.trim().to_lowercase()
        } else {
            String::new()
        };
        let recursive_search = self.archive.is_none()
            && self.search_recursive
            && (!query.is_empty() || !content_query.is_empty());
        FilterParams {
            query,
            content_query,
            recursive_search,
            filter: self.filter,
            size_filter: self.size_filter,
            date_filter: self.date_filter,
            size_bounds: if self.size_filter == 4 {
                parse_custom_size(&self.custom_size)
            } else {
                None
            },
            time_bounds: if self.date_filter == 5 {
                parse_custom_time(&self.custom_time)
            } else {
                None
            },
            show_hidden: self.show_hidden,
            sort: self.sort,
            current_dir: self.current_dir.clone(),
            archive_path: self.archive.as_ref().map(|view| view.path.clone()),
            archive_inner: self
                .archive
                .as_ref()
                .map(|view| view.inner_dir.clone())
                .unwrap_or_default(),
        }
    }

    fn start_filter_task(&mut self) {
        if self.screen != 1 || self.permission != PermissionState::Granted {
            return;
        }
        if self.listing_in_progress {
            // The listing worker will filter using the latest settings as soon
            // as it finishes, so the loading bar stays active in the meantime.
            self.set_browser_loading(true);
            return;
        }
        self.start_filter_task_internal();
    }

    fn start_filter_task_internal(&mut self) {
        let generation = FILTER_GENERATION.fetch_add(1, Ordering::SeqCst) + 1;
        self.begin_loading("filter");
        self.set_browser_loading(true);
        let entries = self.entries.clone();
        let params = self.filter_params();
        let pending = self.pending_filter.clone();
        std::thread::spawn(move || {
            let filtered = compute_filtered(&entries, &params);
            let count = filtered.len();
            let total = entries.len();
            let simple_view = params.query.is_empty()
                && params.content_query.is_empty()
                && params.filter == 0
                && params.size_filter == 0
                && params.date_filter == 0;
            let count_text = if simple_view {
                format!("{count} {}", if count == 1 { "item" } else { "items" })
            } else {
                format!("{count} of {total} items")
            };
            let result = ViewResult {
                generation,
                filtered,
                recursive_search: params.recursive_search,
                count_text,
            };
            if let Ok(mut guard) = pending.lock() {
                let should_store = guard
                    .as_ref()
                    .map(|current: &ViewResult| generation >= current.generation)
                    .unwrap_or(true);
                if should_store {
                    *guard = Some(result);
                }
            }
        });
    }

    fn poll_filter_result(&mut self) {
        let current_generation = FILTER_GENERATION.load(Ordering::SeqCst);
        let result = {
            let Ok(mut guard) = self.pending_filter.lock() else {
                return;
            };
            match guard.as_ref() {
                Some(entry) if entry.generation == current_generation => guard.take(),
                Some(entry) if entry.generation < current_generation => {
                    guard.take();
                    None
                }
                _ => None,
            }
        };
        let Some(result) = result else {
            return;
        };
        if self.listing_in_progress {
            return;
        }
        self.apply_view_result(result);
        self.set_browser_loading(false);
        self.end_loading("filter");
    }

    fn apply_view_result(&mut self, result: ViewResult) {
        let filtered = result.filtered;
        let recursive_search = result.recursive_search;
        let mut items: Vec<FileItem> = Vec::with_capacity(filtered.len());
        for entry in &filtered {
            let kind = files::file_kind(&entry.name, entry.is_dir);
            let (icon, icon_color) = file_visual(kind);
            if self.archive.is_none() {
                queue_thumbnail(&self.window, entry);
            }
            let location_text = if recursive_search {
                entry
                    .path
                    .parent()
                    .and_then(|parent| parent.strip_prefix(&self.current_dir).ok())
                    .map(|relative| relative.to_string_lossy().into_owned())
                    .unwrap_or_default()
            } else {
                String::new()
            };
            items.push(FileItem {
                name: entry.name.clone().into(),
                path: entry.path.to_string_lossy().into_owned().into(),
                is_dir: entry.is_dir,
                icon: icon.into(),
                icon_color,
                has_thumb: false,
                thumbnail: Image::default(),
                show_play: kind == "VID",
                // Reading subfolders just to count children made large folders
                // slow to open, so list rows use a fixed folder label instead.
                size_text: if entry.is_dir {
                    "Folder".into()
                } else {
                    entry.size_text().into()
                },
                date_text: entry.date_text().into(),
                location_text: location_text.into(),
                selected: self.selection_mode && self.selection.contains(&entry.path),
            });
        }

        {
            let index_map = THUMB_ROW_INDEX.get_or_init(|| Mutex::new(HashMap::new()));
            if let Ok(mut map) = index_map.lock() {
                map.clear();
                for (index, entry) in filtered.iter().enumerate() {
                    map.insert(entry.path.clone(), index);
                }
            }
        }

        self.window.set_entries(ModelRc::new(VecModel::from(items)));
        sync_grid_rows_from_window(&self.window);
        self.window.set_entry_count_text(result.count_text.into());
        self.visible = filtered;
        self.sync_selection_ui();
    }

    fn update_location_props(&mut self) {
        if let Some(archive) = self.archive.clone() {
            let path_text = self.archive_path_text(&archive);
            let inner = archive.inner_dir.trim_matches('/');
            let title = if inner.is_empty() {
                archive.display_name.clone()
            } else {
                inner
                    .rsplit('/')
                    .next()
                    .unwrap_or(archive.display_name.as_str())
                    .to_string()
            };
            self.window.set_browser_title(title.into());
            self.window.set_browser_path(path_text.into());
            self.window.set_current_bookmarked(false);
            return;
        }

        let path_text = self.physical_path_text(&self.current_dir);

        let title = if self.current_dir == self.root {
            if self.browser_origin == ORIGIN_DOWNLOADS { "Downloads".to_string() } else { "All Files".to_string() }
        } else if self.browser_origin == ORIGIN_DOWNLOADS && self.current_dir == self.downloads {
            "Downloads".to_string()
        } else if self.current_dir == Path::new("/") {
            "Root".to_string()
        } else if self.browser_origin == ORIGIN_ANDROID && self.current_dir == self.root.join("Android") {
            "Android".to_string()
        } else {
            self.current_dir
                .file_name()
                .map(|n| n.to_string_lossy().into_owned())
                .unwrap_or_else(|| "Internal storage".to_string())
        };

        self.window.set_browser_title(title.into());
        self.window.set_browser_path(path_text.into());
        self.window.set_current_bookmarked(self.bookmarks.contains(&self.current_dir));
    }

    // ----------------------------------------------------- selection & clipboard

    fn sync_selection_ui(&mut self) {
        let mode = self.selection_mode;
        let selection = &self.selection;
        let model = self.window.get_entries();
        for index in 0..model.row_count() {
            if let Some(mut item) = model.row_data(index) {
                let wanted = mode && selection.contains(Path::new(item.path.as_str()));
                if item.selected != wanted {
                    item.selected = wanted;
                    model.set_row_data(index, item);
                }
            }
        }
        sync_grid_rows_from_window(&self.window);
        let count = if mode { self.selection.len() } else { 0 };
        let all_selected = mode
            && !self.visible.is_empty()
            && self.visible.iter().all(|entry| self.selection.contains(&entry.path));
        self.window.set_selection_mode(mode);
        self.window.set_selected_count(count as i32);
        self.window.set_selection_has_items(count > 0);
        self.window.set_all_selected(all_selected);
    }

    fn exit_selection_mode(&mut self) {
        let was_active = self.selection_mode || !self.selection.is_empty();
        self.selection_mode = false;
        self.selection.clear();
        if was_active {
            self.sync_selection_ui();
        } else {
            self.window.set_selection_mode(false);
            self.window.set_selected_count(0);
            self.window.set_selection_has_items(false);
            self.window.set_all_selected(false);
        }
    }

    fn toggle_selection_mode(&mut self) {
        if self.screen != 1 {
            return;
        }
        if self.selection_mode {
            self.exit_selection_mode();
            return;
        }
        self.window.set_browser_menu_open(false);
        self.window.set_bookmark_panel_open(false);
        self.window.set_search_open(false);
        self.window.set_quick_create_open(false);
        self.window.set_sort_dropdown_open(false);
        self.selection_mode = true;
        self.selection.clear();
        self.sync_selection_ui();
    }

    fn toggle_select_index(&mut self, index: i32) {
        let Some(entry) = self.visible.get(index as usize).cloned() else {
            return;
        };
        if !self.selection_mode {
            self.selection_mode = true;
        }
        if !self.selection.remove(&entry.path) {
            self.selection.insert(entry.path);
        }
        self.sync_selection_ui();
    }

    fn select_all_visible(&mut self) {
        if !self.selection_mode {
            return;
        }
        let all_selected = !self.visible.is_empty()
            && self.visible.iter().all(|entry| self.selection.contains(&entry.path));
        if all_selected {
            self.selection.clear();
        } else {
            self.selection = self.visible.iter().map(|entry| entry.path.clone()).collect();
        }
        self.sync_selection_ui();
    }

    fn sync_clipboard_ui(&self) {
        let active = self
            .clipboard
            .as_ref()
            .map(|clip| !clip.paths.is_empty())
            .unwrap_or(false);
        self.window.set_clipboard_active(active);
        let label = match &self.clipboard {
            Some(clip) if !clip.paths.is_empty() => {
                let noun = if clip.paths.len() == 1 { "item" } else { "items" };
                if clip.cut {
                    format!("{} {noun} cut", clip.paths.len())
                } else {
                    format!("{} {noun} copied", clip.paths.len())
                }
            }
            _ => String::new(),
        };
        self.window.set_clipboard_label(label.into());
    }

    fn set_clipboard(&mut self, paths: Vec<PathBuf>, cut: bool) {
        let mut unique: Vec<PathBuf> = Vec::new();
        for path in paths {
            if !unique.contains(&path) {
                unique.push(path);
            }
        }
        if unique.is_empty() {
            return;
        }
        let count = unique.len();
        let noun = if count == 1 { "item" } else { "items" };
        self.clipboard = Some(Clipboard { paths: unique, cut });
        self.exit_selection_mode();
        self.sync_clipboard_ui();
        if cut {
            self.toast(format!("{count} {noun} cut — paste to move"));
        } else {
            self.toast(format!("{count} {noun} copied"));
        }
    }

    fn clear_clipboard(&mut self) {
        self.clipboard = None;
        self.sync_clipboard_ui();
    }

    fn selected_paths_for_action(&self) -> Vec<PathBuf> {
        if self.selection_mode && !self.selection.is_empty() {
            self.visible
                .iter()
                .filter(|entry| self.selection.contains(&entry.path))
                .map(|entry| entry.path.clone())
                .collect()
        } else if let Some(entry) = &self.selected {
            vec![entry.path.clone()]
        } else {
            Vec::new()
        }
    }

    fn copy_paths_to_clipboard(&mut self, paths: Vec<PathBuf>, cut: bool) {
        if paths.is_empty() {
            return;
        }
        if self.archive.is_some() {
            self.toast("Extract files from the archive before copying them");
            return;
        }
        if cut && self.block_if_read_only() {
            return;
        }
        self.set_clipboard(paths, cut);
    }

    fn action_select(&mut self) {
        self.close_action_sheet();
        let Some(entry) = self.selected.clone() else {
            return;
        };
        self.selection_mode = true;
        self.selection.clear();
        self.selection.insert(entry.path);
        self.window.set_browser_menu_open(false);
        self.window.set_bookmark_panel_open(false);
        self.window.set_search_open(false);
        self.window.set_quick_create_open(false);
        self.window.set_sort_dropdown_open(false);
        self.sync_selection_ui();
    }

    fn action_copy(&mut self) {
        self.close_action_sheet();
        let Some(entry) = self.selected.clone() else {
            return;
        };
        self.copy_paths_to_clipboard(vec![entry.path], false);
    }

    fn copy_text_to_clipboard(&mut self, text: &str, label: &str) {
        match platform::copy_to_clipboard(text) {
            Ok(()) => self.toast(format!("{label} copied")),
            Err(err) => self.toast(err),
        }
    }

    fn action_copy_path(&mut self) {
        self.close_action_sheet();
        let Some(entry) = self.selected.clone() else {
            return;
        };
        let path = entry.path.to_string_lossy().into_owned();
        self.copy_text_to_clipboard(&path, "Path");
    }

    fn action_copy_name(&mut self) {
        self.close_action_sheet();
        let Some(entry) = self.selected.clone() else {
            return;
        };
        let name = entry.name.clone();
        self.copy_text_to_clipboard(&name, "Name");
    }

    fn action_cut(&mut self) {
        self.close_action_sheet();
        let Some(entry) = self.selected.clone() else {
            return;
        };
        self.copy_paths_to_clipboard(vec![entry.path], true);
    }

    fn selection_copy(&mut self) {
        let paths = self.selected_paths_for_action();
        self.copy_paths_to_clipboard(paths, false);
    }

    fn selection_cut(&mut self) {
        let paths = self.selected_paths_for_action();
        self.copy_paths_to_clipboard(paths, true);
    }

    fn start_clipboard_paste(&mut self) {
        let Some(clip) = self.clipboard.clone() else {
            return;
        };
        if clip.paths.is_empty() {
            return;
        }
        if self.screen != 1 {
            return;
        }
        if self.archive.is_some() {
            self.toast("Can't paste into an archive");
            return;
        }
        if self.read_only {
            self.toast("This folder is read-only");
            return;
        }
        if self.op_in_progress {
            self.toast("Please wait, another file operation is in progress");
            return;
        }
        let dest = self.current_dir.clone();
        let mut conflicts: Vec<PathBuf> = Vec::new();
        for src in &clip.paths {
            // Copy/move within the same folder never overwrites itself.
            if src.parent() == Some(dest.as_path()) {
                continue;
            }
            let Some(name) = src.file_name() else {
                continue;
            };
            if std::fs::symlink_metadata(dest.join(name)).is_ok() {
                conflicts.push(src.clone());
            }
        }
        if conflicts.is_empty() {
            self.run_clipboard_paste(clip, dest, HashMap::new(), 1);
            return;
        }
        let first = conflicts[0].clone();
        let name = first
            .file_name()
            .map(|n| n.to_string_lossy().into_owned())
            .unwrap_or_else(|| first.to_string_lossy().into_owned());
        self.window.set_conflict_name(name.into());
        self.window.set_conflict_detail(
            format!(
                "{} item{} already exist{} in this folder. Choose what to do.",
                conflicts.len(),
                if conflicts.len() == 1 { "" } else { "s" },
                if conflicts.len() == 1 { "s" } else { "" }
            )
            .into(),
        );
        self.window.set_conflict_apply_all(false);
        self.window.set_conflict_open(true);
        self.pending_conflict = Some(PendingPaste {
            clip,
            dest,
            conflicts,
            index: 0,
            choices: HashMap::new(),
            apply_all: None,
        });
    }

    fn resolve_conflict(&mut self, choice: i32) {
        let action = choice.clamp(0, 2);
        let Some(mut pending) = self.pending_conflict.take() else {
            self.window.set_conflict_open(false);
            return;
        };
        if self.window.get_conflict_apply_all() {
            pending.apply_all = Some(action);
            self.finish_conflict_paste(pending);
            return;
        }
        if let Some(path) = pending.conflicts.get(pending.index).cloned() {
            pending.choices.insert(path, action);
        }
        pending.index += 1;
        if pending.index >= pending.conflicts.len() {
            self.finish_conflict_paste(pending);
            return;
        }
        let path = pending.conflicts[pending.index].clone();
        let name = path
            .file_name()
            .map(|n| n.to_string_lossy().into_owned())
            .unwrap_or_else(|| path.to_string_lossy().into_owned());
        self.window.set_conflict_name(name.into());
        self.window.set_conflict_detail(
            format!(
                "Conflict {} of {}. {} item{} already exist{} in this folder.",
                pending.index + 1,
                pending.conflicts.len(),
                pending.conflicts.len(),
                if pending.conflicts.len() == 1 { "" } else { "s" },
                if pending.conflicts.len() == 1 { "s" } else { "" }
            )
            .into(),
        );
        self.window.set_conflict_apply_all(false);
        self.window.set_conflict_open(true);
        self.pending_conflict = Some(pending);
    }

    fn finish_conflict_paste(&mut self, pending: PendingPaste) {
        self.window.set_conflict_open(false);
        self.window.set_conflict_apply_all(false);
        self.run_clipboard_paste(
            pending.clip,
            pending.dest,
            pending.choices,
            pending.apply_all.unwrap_or(1),
        );
    }

    fn cancel_conflict(&mut self) {
        self.pending_conflict = None;
        self.window.set_conflict_open(false);
        self.window.set_conflict_apply_all(false);
        self.toast("Paste cancelled");
    }

    fn run_clipboard_paste(
        &mut self,
        clip: Clipboard,
        dest: PathBuf,
        choices: HashMap<PathBuf, i32>,
        apply_all: i32,
    ) {
        let cut = clip.cut;
        let kind = if cut { FileOpKind::PasteCut } else { FileOpKind::PasteCopy };
        self.op_in_progress = true;
        self.begin_loading("fileop");
        self.begin_op_progress(if cut { "Moving items" } else { "Copying items" }, clip.paths.len());
        let pending = self.pending_op.clone();
        let progress = self.op_progress.clone();
        let cancel = self.op_cancel.clone();
        std::thread::spawn(move || {
            let total = clip.paths.len();
            let mut completed = 0usize;
            let mut skipped = 0usize;
            let mut errors: Vec<String> = Vec::new();
            let mut removed = Vec::new();
            let mut consumed = Vec::new();
            let mut cancelled = false;
            for (index, src) in clip.paths.iter().enumerate() {
                if cancel.load(Ordering::SeqCst) {
                    cancelled = true;
                    break;
                }
                let name = src
                    .file_name()
                    .map(|n| n.to_string_lossy().into_owned())
                    .unwrap_or_else(|| src.to_string_lossy().to_string());
                if let Ok(mut state) = progress.lock() {
                    state.detail = format!("{} of {} · {name}", index + 1, total);
                    state.fraction = index as f32 / total as f32;
                }
                let action = choices.get(src).copied().unwrap_or(apply_all);
                let same_folder = src.parent() == Some(dest.as_path());
                let target = match src.file_name() {
                    Some(file_name) => dest.join(file_name),
                    None => dest.clone(),
                };
                if action == 2 && !same_folder && src != &target {
                    skipped += 1;
                    if let Ok(mut state) = progress.lock() {
                        state.fraction = (index + 1) as f32 / total as f32;
                    }
                    continue;
                }
                if action == 0 && !same_folder && src != &target
                    && std::fs::symlink_metadata(&target).is_ok()
                {
                    if let Err(err) = files::delete_entry(&target) {
                        errors.push(err);
                        continue;
                    }
                }
                let result = if cut {
                    files::move_entry_to(src, &dest)
                } else {
                    files::copy_entry_to(src, &dest)
                };
                match result {
                    Ok(_) => {
                        completed += 1;
                        if cut {
                            consumed.push(src.clone());
                            if !src.exists() {
                                removed.push(src.clone());
                            }
                        }
                    }
                    Err(err) => errors.push(err),
                }
                if let Ok(mut state) = progress.lock() {
                    state.fraction = (index + 1) as f32 / total as f32;
                }
            }
            if cancel.load(Ordering::SeqCst) {
                cancelled = true;
            }
            let noun = if completed == 1 { "item" } else { "items" };
            let verb = if cut { "Moved" } else { "Pasted" };
            let skip_note = if skipped > 0 {
                format!(", skipped {skipped}")
            } else {
                String::new()
            };
            let result = if cancelled {
                if completed > 0 {
                    Ok(format!("Cancelled after {verb} {completed} {noun}{skip_note}"))
                } else {
                    Err("Operation cancelled".to_string())
                }
            } else if errors.is_empty() {
                if completed == 0 && skipped > 0 {
                    Ok(format!("Skipped {skipped} existing item{}", if skipped == 1 { "" } else { "s" }))
                } else {
                    Ok(format!("{verb} {completed} {noun}{skip_note}"))
                }
            } else if completed == 0 && skipped > 0 {
                Ok(format!("Skipped {skipped} existing; {}", errors[0]))
            } else if completed == 0 {
                Err(errors
                    .into_iter()
                    .next()
                    .unwrap_or_else(|| "Couldn't paste items".to_string()))
            } else {
                Ok(format!("{verb} {completed} {noun}{skip_note}; {}", errors[0]))
            };
            if let Ok(mut guard) = pending.lock() {
                *guard = Some(FileOpResult {
                    kind,
                    result,
                    removed,
                    clipboard_consumed: consumed,
                });
            }
        });
        self.start_op_timer();
    }

    fn action_duplicate(&mut self) {
        self.close_action_sheet();
        if self.block_if_read_only() {
            return;
        }
        let Some(selected) = self.selected.clone() else {
            return;
        };
        if self.op_in_progress {
            self.toast("Please wait, another file operation is in progress");
            return;
        }
        self.op_in_progress = true;
        self.begin_loading("fileop");
        self.begin_op_progress("Duplicating item", 1);
        let path = selected.path.clone();
        let pending = self.pending_op.clone();
        std::thread::spawn(move || {
            let result = files::duplicate_entry(&path).map(|target| {
                let name = target
                    .file_name()
                    .map(|n| n.to_string_lossy().into_owned())
                    .unwrap_or_else(|| target.to_string_lossy().into_owned());
                format!("Duplicated as \"{name}\"")
            });
            if let Ok(mut guard) = pending.lock() {
                *guard = Some(FileOpResult {
                    kind: FileOpKind::Duplicate,
                    result,
                    removed: Vec::new(),
                    clipboard_consumed: Vec::new(),
                });
            }
        });
        self.start_op_timer();
    }

    fn action_compress(&mut self) {
        self.close_action_sheet();
        if self.block_if_read_only() {
            return;
        }
        let Some(selected) = self.selected.clone() else {
            return;
        };
        if self.op_in_progress {
            self.toast("Please wait, another file operation is in progress");
            return;
        }
        let parent = selected
            .path
            .parent()
            .map(Path::to_path_buf)
            .unwrap_or_else(|| self.current_dir.clone());
        let stem = if selected.is_dir {
            selected.name.clone()
        } else {
            Path::new(&selected.name)
                .file_stem()
                .map(|stem| stem.to_string_lossy().into_owned())
                .filter(|stem| !stem.is_empty())
                .unwrap_or_else(|| selected.name.clone())
        };
        let target = files::unique_path(&parent, &format!("{stem}.zip"), false);
        let target_name = target
            .file_name()
            .map(|name| name.to_string_lossy().into_owned())
            .unwrap_or_else(|| "archive.zip".to_string());
        self.op_in_progress = true;
        self.begin_loading("fileop");
        self.begin_op_progress("Compressing to ZIP", 1);
        let source = selected.path.clone();
        let pending = self.pending_op.clone();
        std::thread::spawn(move || {
            let result = match archive::create_zip(&[source], &target) {
                Ok(_) => Ok(format!("Compressed to \"{target_name}\"")),
                Err(err) => {
                    let _ = std::fs::remove_file(&target);
                    Err(err)
                }
            };
            if let Ok(mut guard) = pending.lock() {
                *guard = Some(FileOpResult {
                    kind: FileOpKind::Compress,
                    result,
                    removed: Vec::new(),
                    clipboard_consumed: Vec::new(),
                });
            }
        });
        self.start_op_timer();
    }

    fn action_extract(&mut self) {
        self.close_action_sheet();
        if self.block_if_read_only() {
            return;
        }
        let Some(selected) = self.selected.clone() else {
            return;
        };
        if selected.is_dir || !archive::is_zip_name(&selected.name) {
            self.toast("Select a ZIP archive to extract");
            return;
        }
        if self.op_in_progress {
            self.toast("Please wait, another file operation is in progress");
            return;
        }
        let parent = selected
            .path
            .parent()
            .map(Path::to_path_buf)
            .unwrap_or_else(|| self.current_dir.clone());
        let stem = Path::new(&selected.name)
            .file_stem()
            .map(|stem| stem.to_string_lossy().into_owned())
            .filter(|stem| !stem.is_empty())
            .unwrap_or_else(|| "Extracted".to_string());
        let dest = files::unique_path(&parent, &stem, true);
        let dest_name = dest
            .file_name()
            .map(|name| name.to_string_lossy().into_owned())
            .unwrap_or_else(|| stem.clone());
        self.op_in_progress = true;
        self.begin_loading("fileop");
        self.begin_op_progress("Extracting ZIP", 1);
        let archive_path = selected.path.clone();
        let pending = self.pending_op.clone();
        std::thread::spawn(move || {
            let result = match archive::extract_all(&archive_path, &dest) {
                Ok(count) => {
                    let noun = if count == 1 { "file" } else { "files" };
                    Ok(format!("Extracted {count} {noun} to \"{dest_name}\""))
                }
                Err(err) => {
                    let _ = std::fs::remove_dir_all(&dest);
                    Err(err)
                }
            };
            if let Ok(mut guard) = pending.lock() {
                *guard = Some(FileOpResult {
                    kind: FileOpKind::Extract,
                    result,
                    removed: Vec::new(),
                    clipboard_consumed: Vec::new(),
                });
            }
        });
        self.start_op_timer();
    }

    fn selection_delete(&mut self) {
        let targets = self.selected_paths_for_action();
        if targets.is_empty() {
            return;
        }
        if self.block_if_read_only() {
            return;
        }
        if self.op_in_progress {
            self.toast("Please wait, another file operation is in progress");
            return;
        }
        self.delete_targets = targets;
        self.show_delete_dialog();
    }

    fn show_delete_dialog(&mut self) {
        let count = self.delete_targets.len();
        if count == 0 {
            return;
        }
        self.delete_permanent = false;
        self.delete_trash_ids.clear();
        if count == 1 {
            let path = &self.delete_targets[0];
            let name = path
                .file_name()
                .map(|name| name.to_string_lossy().into_owned())
                .unwrap_or_else(|| path.to_string_lossy().into_owned());
            let is_dir = std::fs::metadata(path).map(|meta| meta.is_dir()).unwrap_or(false);
            self.window
                .set_delete_title(if is_dir { "Move folder to Trash?" } else { "Move file to Trash?" }.into());
            self.window.set_delete_name_text(format!("\"{name}\"").into());
            self.window.set_delete_message(
                if is_dir {
                    "This folder and everything inside it will be moved to Trash. You can restore it later."
                } else {
                    "This file will be moved to Trash. You can restore it later."
                }
                .into(),
            );
        } else {
            self.window.set_delete_title("Move items to Trash?".into());
            self.window.set_delete_name_text(format!("{count} selected items").into());
            self.window.set_delete_message(
                "These items and everything inside any selected folders will be moved to Trash. You can restore them later."
                    .into(),
            );
        }
        self.window.set_delete_confirm_label("Move to Trash".into());
        self.window.set_delete_open(true);
    }

    fn show_permanent_delete_dialog(&mut self, ids: Vec<String>) {
        if ids.is_empty() {
            return;
        }
        self.delete_permanent = true;
        self.delete_targets.clear();
        self.delete_trash_ids = ids;
        let count = self.delete_trash_ids.len();
        if count == 1 {
            let name = files::list_trash(&platform::trash_dir())
                .into_iter()
                .find(|item| item.id == self.delete_trash_ids[0])
                .map(|item| item.name)
                .unwrap_or_else(|| "this item".to_string());
            self.window.set_delete_title("Delete permanently?".into());
            self.window.set_delete_name_text(format!("\"{name}\"").into());
            self.window.set_delete_message(
                "This item will be permanently deleted from Trash. This can't be undone.".into(),
            );
        } else {
            self.window.set_delete_title("Empty Trash?".into());
            self.window.set_delete_name_text(format!("{count} items").into());
            self.window.set_delete_message(
                "Everything in Trash will be permanently deleted. This can't be undone.".into(),
            );
        }
        self.window.set_delete_confirm_label("Delete forever".into());
        self.window.set_delete_open(true);
    }

    fn begin_op_progress(&mut self, title: &str, total: usize) {
        if let Ok(mut progress) = self.op_progress.lock() {
            progress.title = title.to_string();
            progress.detail = if total > 1 {
                format!("Preparing {total} items…")
            } else {
                "Working…".to_string()
            };
            progress.fraction = if total > 1 { 0.0 } else { -1.0 };
            progress.active = true;
        }
        self.op_cancel.store(false, Ordering::SeqCst);
        self.op_progress_visible = true;
        self.sync_op_progress_ui();
    }

    fn sync_op_progress_ui(&mut self) {
        let visible = self.op_progress_visible;
        self.window.set_op_progress_visible(visible);
        if !visible {
            return;
        }
        if let Ok(progress) = self.op_progress.lock() {
            self.window.set_op_progress_title(progress.title.clone().into());
            self.window.set_op_progress_detail(progress.detail.clone().into());
            self.window.set_op_progress_fraction(progress.fraction);
        }
    }

    fn finish_op_progress(&mut self) {
        if let Ok(mut progress) = self.op_progress.lock() {
            progress.active = false;
        }
        self.op_cancel.store(false, Ordering::SeqCst);
        if self.op_progress_visible {
            self.op_progress_visible = false;
            self.window.set_op_progress_visible(false);
        }
    }

    fn cancel_operation(&mut self) {
        if !self.op_in_progress {
            return;
        }
        self.op_cancel.store(true, Ordering::SeqCst);
        if let Ok(mut progress) = self.op_progress.lock() {
            if progress.active {
                progress.detail = "Cancelling…".to_string();
            }
        }
        self.sync_op_progress_ui();
    }

    fn start_op_timer(&mut self) {
        let Some(weak) = self.self_ref.clone() else {
            return;
        };
        self.op_timer.start(
            slint::TimerMode::Repeated,
            Duration::from_millis(32),
            move || {
                if let Some(state) = weak.upgrade() {
                    state.borrow_mut().poll_op_result();
                }
            },
        );
    }

    fn poll_op_result(&mut self) {
        self.sync_op_progress_ui();
        let pending = self.pending_op.lock().ok().and_then(|mut guard| guard.take());
        let Some(result) = pending else {
            return;
        };
        self.op_in_progress = false;
        self.op_timer.stop();
        self.finish_op_progress();
        self.end_loading("fileop");

        let clipboard_before = self.clipboard.as_ref().map(|clip| clip.paths.clone());
        if let Some(clip) = self.clipboard.as_mut() {
            clip.paths
                .retain(|path| !result.clipboard_consumed.contains(path));
            if !result.removed.is_empty() {
                clip.paths.retain(|path| {
                    !result
                        .removed
                        .iter()
                        .any(|removed| path == removed || path.starts_with(removed))
                });
            }
            if clip.paths.is_empty() {
                self.clipboard = None;
            }
        }
        if self.clipboard.as_ref().map(|clip| clip.paths.clone()) != clipboard_before {
            self.sync_clipboard_ui();
        }

        for removed in &result.removed {
            let before = self.bookmarks.len();
            self.bookmarks
                .retain(|item| item != removed && !item.starts_with(removed));
            if self.bookmarks.len() != before {
                platform::save_bookmarks(&self.bookmarks);
                self.sync_bookmarks_ui();
            }
            let recent_before = self.recent.len() + self.recent_modified.len();
            for list in [&mut self.recent, &mut self.recent_modified] {
                list.retain(|item| item.path != *removed && !item.path.starts_with(removed));
            }
            if self.recent.len() + self.recent_modified.len() != recent_before {
                platform::save_recent(&self.recent);
                self.sync_recent_ui();
            }
            self.selection.retain(|path| path != removed && !path.starts_with(removed));
            if self
                .selected
                .as_ref()
                .map(|selected| selected.path == *removed || selected.path.starts_with(removed))
                .unwrap_or(false)
            {
                self.selected = None;
            }
            let viewing_deleted = self.screen == 2
                && self
                    .viewer_entry
                    .as_ref()
                    .map(|viewer| {
                        viewer.path == *removed || viewer.path.starts_with(removed)
                    })
                    .unwrap_or(false);
            if viewing_deleted {
                self.viewer_back();
            }
        }
        if !result.removed.is_empty() {
            self.sync_selection_ui();
        }

        if self.screen == 7 {
            self.refresh_trash_ui();
        }
        match result.result {
            Ok(message) => {
                if self.screen == 1 || self.screen == 10 {
                    self.reload_list();
                }
                self.refresh_home_stats();
                self.toast(message);
            }
            Err(err) => {
                if self.screen == 1 || self.screen == 10 {
                    self.reload_list();
                }
                self.refresh_home_stats();
                self.toast(err);
            }
        }
        let _ = result.kind;
    }

    fn block_if_read_only(&mut self) -> bool {
        let locked = if self.screen == 2 {
            self.viewer_read_only
        } else if self.screen == 1 {
            self.read_only
        } else if self.screen == 3 {
            self.editor_read_only
        } else {
            false
        };
        if locked {
            let message = if self.archive.is_some() {
                "Files inside archives are read-only"
            } else {
                "Root folder is read-only"
            };
            self.toast(message);
            true
        } else {
            false
        }
    }

    fn bookmark_label(&self, path: &Path) -> (String, String) {
        let name = if path == self.root {
            "Internal storage".to_string()
        } else {
            path.file_name()
                .map(|n| n.to_string_lossy().into_owned())
                .unwrap_or_else(|| path.to_string_lossy().into_owned())
        };
        let subtitle = if let Ok(relative) = path.strip_prefix(&self.root) {
            if relative.as_os_str().is_empty() {
                "Internal storage".to_string()
            } else {
                let parts: Vec<String> = relative
                    .components()
                    .map(|c| c.as_os_str().to_string_lossy().into_owned())
                    .collect();
                format!("Internal storage / {}", parts.join(" / "))
            }
        } else {
            path.to_string_lossy().into_owned()
        };
        (name, subtitle)
    }

    fn sync_bookmarks_ui(&self) {
        let items: Vec<BookmarkItem> = self
            .bookmarks
            .iter()
            .map(|path| {
                let (name, subtitle) = self.bookmark_label(path);
                BookmarkItem {
                    name: name.into(),
                    path: path.to_string_lossy().into_owned().into(),
                    subtitle: subtitle.into(),
                }
            })
            .collect();
        self.window.set_bookmarks(ModelRc::new(VecModel::from(items)));
        self.window
            .set_current_bookmarked(self.archive.is_none() && self.bookmarks.contains(&self.current_dir));
        let selected_bookmarked = self
            .selected
            .as_ref()
            .map(|entry| {
                self.archive.is_none() && entry.is_dir && self.bookmarks.contains(&entry.path)
            })
            .unwrap_or(false);
        self.window.set_selected_bookmarked(selected_bookmarked);
    }

    fn toggle_bookmark(&mut self) {
        if self.archive.is_some() {
            self.toast("Folders inside archives can't be bookmarked");
            return;
        }
        let path = self.current_dir.clone();
        if let Some(position) = self.bookmarks.iter().position(|item| item == &path) {
            self.bookmarks.remove(position);
            self.toast("Bookmark removed");
        } else {
            self.bookmarks.push(path);
            self.toast("Folder bookmarked");
        }
        platform::save_bookmarks(&self.bookmarks);
        self.sync_bookmarks_ui();
    }

    fn remove_bookmark(&mut self, path_text: String) {
        let path = PathBuf::from(path_text);
        let before = self.bookmarks.len();
        self.bookmarks.retain(|item| item != &path);
        if self.bookmarks.len() != before {
            platform::save_bookmarks(&self.bookmarks);
            self.sync_bookmarks_ui();
            self.toast("Bookmark removed");
        }
    }

    fn open_bookmark(&mut self, path_text: String) {
        let path = PathBuf::from(path_text);
        let origin = self.origin_for_path(&path);
        self.open_browser_at(path, origin);
    }

    fn action_bookmark(&mut self) {
        self.close_action_sheet();
        if self.archive.is_some() {
            self.toast("Folders inside archives can't be bookmarked");
            return;
        }
        let Some(entry) = self.selected.clone() else {
            return;
        };
        if !entry.is_dir {
            return;
        }
        if let Some(position) = self.bookmarks.iter().position(|item| item == &entry.path) {
            self.bookmarks.remove(position);
            self.toast("Bookmark removed");
        } else {
            self.bookmarks.push(entry.path.clone());
            self.toast("Folder bookmarked");
        }
        platform::save_bookmarks(&self.bookmarks);
        self.sync_bookmarks_ui();
    }

    fn sync_recent_ui(&self) {
        // Recent only shows files (never folders). Combine files opened in the
        // app with files downloaded or edited recently anywhere in storage.
        let mut merged: HashMap<PathBuf, u64> = HashMap::new();
        for item in &self.recent {
            let Ok(meta) = std::fs::metadata(&item.path) else {
                continue;
            };
            if !meta.is_file() {
                continue;
            }
            let modified = meta
                .modified()
                .ok()
                .and_then(|time| time.duration_since(UNIX_EPOCH).ok())
                .map(|duration| duration.as_secs())
                .unwrap_or(0);
            let time = item.time.max(modified);
            merged
                .entry(item.path.clone())
                .and_modify(|existing| *existing = (*existing).max(time))
                .or_insert(time);
        }
        for item in &self.recent_modified {
            let Ok(meta) = std::fs::metadata(&item.path) else {
                continue;
            };
            if !meta.is_file() {
                continue;
            }
            let time = meta
                .modified()
                .ok()
                .and_then(|time| time.duration_since(UNIX_EPOCH).ok())
                .map(|duration| duration.as_secs())
                .unwrap_or(item.time);
            merged
                .entry(item.path.clone())
                .and_modify(|existing| *existing = (*existing).max(time))
                .or_insert(time);
        }
        let mut candidates: Vec<(PathBuf, u64)> = merged.into_iter().collect();
        candidates.sort_by(|a, b| b.1.cmp(&a.1).then_with(|| a.0.cmp(&b.0)));
        candidates.truncate(MAX_RECENT_ITEMS);

        let mut items: Vec<RecentItem> = Vec::new();
        for (path, _) in candidates {
            let Ok(meta) = std::fs::metadata(&path) else {
                continue;
            };
            if !meta.is_file() {
                continue;
            }
            let name = path
                .file_name()
                .map(|n| n.to_string_lossy().into_owned())
                .unwrap_or_else(|| path.to_string_lossy().into_owned());
            let kind = files::file_kind(&name, false);
            let (icon, icon_color) = file_visual(kind);
            let type_label = match kind {
                "APK" => "APK",
                "IMG" => "IMG",
                "VID" => "VID",
                "AUD" => "AUD",
                "PDF" => "PDF",
                "DOC" => "DOC",
                "XLS" => "XLS",
                "PPT" => "PPT",
                "TXT" => "TXT",
                "CODE" => "CODE",
                "ZIP" => "ZIP",
                "BOOK" => "BOOK",
                "FONT" => "FONT",
                _ => "FILE",
            };
            let subtitle = format!(
                "{} · {}",
                files::file_description(&name),
                files::format_size(meta.len())
            );
            items.push(RecentItem {
                name: name.into(),
                path: path.to_string_lossy().into_owned().into(),
                subtitle: subtitle.into(),
                type_label: type_label.into(),
                is_dir: false,
                icon: icon.into(),
                icon_color,
            });
        }
        self.window.set_recent_items(ModelRc::new(VecModel::from(items)));
    }

    fn prune_recent(&mut self) {
        let before = self.recent.len();
        self.recent.retain(|item| {
            std::fs::metadata(&item.path)
                .map(|meta| meta.is_file())
                .unwrap_or(false)
        });
        if self.recent.len() != before {
            platform::save_recent(&self.recent);
        }
        self.sync_recent_ui();
    }

    fn record_recent(&mut self, path: &Path) {
        // Files extracted from an archive are throw-away cache copies; showing
        // them in Recent would point at app-private storage.
        if platform::is_archive_cache_path(path) {
            return;
        }
        let Ok(meta) = std::fs::metadata(path) else {
            return;
        };
        if !meta.is_file() {
            return;
        }
        self.recent.retain(|item| item.path.as_path() != path);
        self.recent.insert(
            0,
            platform::RecentEntry {
                path: path.to_path_buf(),
                time: now_epoch_secs(),
            },
        );
        self.recent.truncate(MAX_RECENT_ITEMS);
        platform::save_recent(&self.recent);
        self.sync_recent_ui();
    }

    fn open_recent(&mut self, path_text: String) {
        let path = PathBuf::from(path_text);
        let Ok(meta) = std::fs::metadata(&path) else {
            self.recent.retain(|item| item.path.as_path() != path.as_path());
            self.recent_modified
                .retain(|item| item.path.as_path() != path.as_path());
            platform::save_recent(&self.recent);
            self.sync_recent_ui();
            self.toast("Item no longer exists");
            return;
        };
        if meta.is_dir() {
            self.recent.retain(|item| item.path.as_path() != path.as_path());
            platform::save_recent(&self.recent);
            self.sync_recent_ui();
            let origin = self.origin_for_path(&path);
            self.open_browser_at(path, origin);
        } else {
            let name = path
                .file_name()
                .map(|n| n.to_string_lossy().into_owned())
                .unwrap_or_default();
            let modified = meta
                .modified()
                .ok()
                .and_then(|time| time.duration_since(UNIX_EPOCH).ok())
                .map(|duration| duration.as_secs());
            let entry = FileEntry {
                name,
                path: path.clone(),
                is_dir: false,
                size: meta.len(),
                modified,
            };
            self.open_entry(&entry);
        }
    }

    fn file_entry_for_path(&self, path_text: &str) -> Option<FileEntry> {
        let path = PathBuf::from(path_text);
        let meta = std::fs::metadata(&path).ok()?;
        if !meta.is_file() {
            return None;
        }
        let name = path
            .file_name()
            .map(|n| n.to_string_lossy().into_owned())
            .unwrap_or_default();
        let modified = meta
            .modified()
            .ok()
            .and_then(|time| time.duration_since(UNIX_EPOCH).ok())
            .map(|duration| duration.as_secs());
        Some(FileEntry {
            name,
            path,
            is_dir: false,
            size: meta.len(),
            modified,
        })
    }

    fn open_recent_location(&mut self, path_text: String) {
        let path = PathBuf::from(path_text);
        let Some(parent) = path.parent() else {
            self.toast("Folder no longer exists");
            return;
        };
        let parent = if parent.as_os_str().is_empty() {
            PathBuf::from("/")
        } else {
            parent.to_path_buf()
        };
        if !parent.is_dir() {
            self.toast("Folder no longer exists");
            return;
        }
        let origin = self.origin_for_path(&parent);
        self.open_browser_at(parent, origin);
    }

    fn share_recent(&mut self, path_text: String) {
        let Some(entry) = self.file_entry_for_path(&path_text) else {
            self.toast("File no longer exists");
            self.prune_recent();
            return;
        };
        let mime = files::mime_for_name(&entry.name);
        if let Err(err) = platform::share_file(&entry.path, mime) {
            self.toast(err);
        }
    }

    fn rename_recent(&mut self, path_text: String) {
        let Some(entry) = self.file_entry_for_path(&path_text) else {
            self.toast("File no longer exists");
            self.prune_recent();
            return;
        };
        self.selected = Some(entry.clone());
        self.rename_target = Some(entry.path);
        self.window.set_selected_name(entry.name.clone().into());
        self.window.set_selected_is_dir(false);
        self.window.set_rename_value(entry.name.into());
        self.window.set_rename_error("".into());
        self.window.set_rename_open(true);
    }

    fn delete_recent(&mut self, path_text: String) {
        let Some(entry) = self.file_entry_for_path(&path_text) else {
            self.toast("File no longer exists");
            self.prune_recent();
            return;
        };
        if self.op_in_progress {
            self.toast("Please wait, another file operation is in progress");
            return;
        }
        self.selected = Some(entry.clone());
        self.delete_targets = vec![entry.path];
        self.show_delete_dialog();
    }

    fn sync_browser_navigation(&self) {
        let can_back = self.archive.is_some()
            || !self.back_stack.is_empty()
            || (self.current_dir != self.browser_root
                && self
                    .current_dir
                    .parent()
                    .map(|parent| parent.starts_with(&self.browser_root))
                    .unwrap_or(false));
        self.window.set_browser_can_back(can_back);
        self.window.set_browser_can_forward(!self.forward_stack.is_empty());
    }

    fn browser_home(&mut self) {
        if self.screen != 1 {
            return;
        }
        self.exit_selection_mode();
        let root = self.browser_root.clone();
        if self.archive.is_some() || self.current_dir != root {
            self.navigate_to(root);
        } else {
            self.window.set_browser_menu_open(false);
            self.window.set_sort_dropdown_open(false);
            self.window.set_bookmark_panel_open(false);
            self.window.set_search_open(false);
            self.window.set_quick_create_open(false);
        }
    }

    fn browser_back(&mut self) {
        if self.screen != 1 {
            return;
        }
        if self.selection_mode {
            self.exit_selection_mode();
            return;
        }
        if let Some(previous) = self.back_stack.pop() {
            let current = self.current_location();
            self.forward_stack.push(current);
            self.restore_location(previous);
            return;
        }
        if let Some(archive) = self.archive.clone() {
            if let Some(parent) = archive::parent_inner(&archive.inner_dir) {
                let current = self.current_location();
                self.forward_stack.push(current);
                self.navigate_archive_raw(ArchiveView {
                    inner_dir: parent,
                    ..archive
                });
                return;
            }
            let fallback = archive
                .path
                .parent()
                .map(Path::to_path_buf)
                .unwrap_or_else(|| PathBuf::from("/"));
            if fallback.starts_with(&self.browser_root) {
                let current = self.current_location();
                self.forward_stack.push(current);
                self.navigate_to_raw(fallback);
            }
            return;
        }
        if self.current_dir == self.browser_root {
            return;
        }
        let parent = match self.current_dir.parent() {
            Some(parent) if parent.starts_with(&self.browser_root) => Some(parent.to_path_buf()),
            _ => None,
        };
        if let Some(parent) = parent {
            let current = self.current_location();
            self.forward_stack.push(current);
            self.navigate_to_raw(parent);
        }
    }

    fn browser_back_or_home(&mut self) {
        if self.archive.is_none()
            && self.current_dir == self.browser_root
            && self.back_stack.is_empty()
        {
            self.go_home();
        } else {
            self.browser_back();
        }
    }

    fn browser_forward(&mut self) {
        if self.screen != 1 {
            return;
        }
        if let Some(next) = self.forward_stack.pop() {
            let current = self.current_location();
            self.back_stack.push(current);
            self.restore_location(next);
        }
    }

    fn entry_clicked(&mut self, index: i32) {
        self.window.set_browser_menu_open(false);
        self.window.set_bookmark_panel_open(false);
        if self.selection_mode {
            self.toggle_select_index(index);
            return;
        }
        let Some(entry) = self.visible.get(index as usize).cloned() else {
            return;
        };
        if let Some(archive) = self.archive.clone() {
            if entry.is_dir {
                let inner_dir = archive::join_inner(&archive.inner_dir, &entry.name);
                self.navigate_archive_inner(inner_dir);
            } else {
                self.open_entry(&entry);
            }
            return;
        }
        if entry.is_dir {
            self.navigate_to(entry.path);
        } else {
            self.open_entry(&entry);
        }
    }

    fn entry_menu(&mut self, index: i32) {
        self.window.set_browser_menu_open(false);
        self.window.set_bookmark_panel_open(false);
        if self.selection_mode {
            self.toggle_select_index(index);
            return;
        }
        let Some(entry) = self.visible.get(index as usize).cloned() else {
            return;
        };
        self.selected = Some(entry.clone());
        let kind = files::file_kind(&entry.name, entry.is_dir);
        let (icon, icon_color) = file_visual(kind);
        let initial_subtitle = if entry.is_dir {
            String::new()
        } else {
            entry_card_subtitle(&entry)
        };
        self.window.set_selected_name(entry.name.clone().into());
        self.window.set_selected_path(entry.path.to_string_lossy().into_owned().into());
        self.window.set_selected_icon(icon.into());
        self.window.set_selected_icon_color(icon_color);
        self.window.set_selected_subtitle(initial_subtitle.into());
        self.window.set_selected_subtitle_loading(entry.is_dir);
        self.window.set_selected_is_dir(entry.is_dir);
        self.window
            .set_selected_is_zip(!entry.is_dir && archive::is_zip_name(&entry.name));
        self.window
            .set_selected_is_minecraft(!entry.is_dir && files::is_minecraft_file(&entry.name));
        self.window
            .set_selected_is_image(!entry.is_dir && files::is_compressible_image(&entry.name));
        self.window.set_selected_show_play(kind == "VID");
        self.window.set_selected_has_thumb(false);
        self.window.set_selected_thumbnail(Image::default());
        if self.archive.is_none() {
            queue_thumbnail(&self.window, &entry);
        }
        self.window.set_selected_bookmarked(
            self.archive.is_none() && entry.is_dir && self.bookmarks.contains(&entry.path),
        );

        // Build the static rows immediately and let the slow values (recursive
        // folder size, image dimensions) fill in from a background thread.
        let computation = self.populate_detail_rows(&entry);
        let generation = DETAIL_GENERATION.fetch_add(1, Ordering::SeqCst) + 1;
        self.window.set_action_sheet_open(true);
        self.window.set_detail_loading(computation.is_some());

        let Some(computation) = computation else {
            self.end_loading("detail");
            return;
        };
        self.begin_loading("detail");
        let path = entry.path.clone();
        let path_text = entry.path.to_string_lossy().into_owned();
        let weak = self.window.as_weak();
        let loading = self.loading_active.clone();
        match computation {
            DetailComputation::Folder => {
                std::thread::spawn(move || {
                    let cancelled = || DETAIL_GENERATION.load(Ordering::Relaxed) != generation;
                    let summary = files::folder_summary_cancellable(&path, &cancelled);
                    let subtitle = summary
                        .as_ref()
                        .map(format_folder_summary)
                        .unwrap_or_else(|| "Folder".to_string());
                    let callback_loading = loading.clone();
                    let result = slint::invoke_from_event_loop(move || {
                        if DETAIL_GENERATION.load(Ordering::SeqCst) == generation {
                            if let Some(window) = weak.upgrade() {
                                if window.get_action_sheet_open()
                                    && window.get_selected_path().as_str() == path_text.as_str()
                                {
                                    window.set_selected_subtitle(subtitle.into());
                                    window.set_selected_subtitle_loading(false);
                                    window.set_detail_loading(false);
                                }
                            }
                            mark_loading_done(&callback_loading, "detail");
                        }
                    });
                    if result.is_err() && DETAIL_GENERATION.load(Ordering::SeqCst) == generation {
                        mark_loading_done(&loading, "detail");
                    }
                });
            }
            DetailComputation::ArchiveFolder { archive, inner } => {
                std::thread::spawn(move || {
                    let cancelled = || DETAIL_GENERATION.load(Ordering::Relaxed) != generation;
                    let summary = archive::folder_summary(&archive, &inner)
                        .filter(|_| !cancelled());
                    let subtitle = summary
                        .as_ref()
                        .map(format_folder_summary)
                        .unwrap_or_else(|| "Folder".to_string());
                    let callback_loading = loading.clone();
                    let result = slint::invoke_from_event_loop(move || {
                        if DETAIL_GENERATION.load(Ordering::SeqCst) == generation {
                            if let Some(window) = weak.upgrade() {
                                if window.get_action_sheet_open()
                                    && window.get_selected_path().as_str() == path_text.as_str()
                                {
                                    window.set_selected_subtitle(subtitle.into());
                                    window.set_selected_subtitle_loading(false);
                                    window.set_detail_loading(false);
                                }
                            }
                            mark_loading_done(&callback_loading, "detail");
                        }
                    });
                    if result.is_err() && DETAIL_GENERATION.load(Ordering::SeqCst) == generation {
                        mark_loading_done(&loading, "detail");
                    }
                });
            }
            DetailComputation::Image { description, size_text } => {
                std::thread::spawn(move || {
                    let dims = files::image_dimensions(&path);
                    if DETAIL_GENERATION.load(Ordering::Relaxed) != generation {
                        return;
                    }
                    let subtitle = match dims {
                        Some((width, height)) => {
                            format!("{description} · {width} × {height} · {size_text}")
                        }
                        None => format!("{description} · {size_text}"),
                    };
                    let callback_loading = loading.clone();
                    let result = slint::invoke_from_event_loop(move || {
                        if DETAIL_GENERATION.load(Ordering::SeqCst) == generation {
                            if let Some(window) = weak.upgrade() {
                                if window.get_action_sheet_open()
                                    && window.get_selected_path().as_str() == path_text.as_str()
                                {
                                    window.set_selected_subtitle(subtitle.into());
                                    window.set_detail_loading(false);
                                }
                            }
                            mark_loading_done(&callback_loading, "detail");
                        }
                    });
                    if result.is_err() && DETAIL_GENERATION.load(Ordering::SeqCst) == generation {
                        mark_loading_done(&loading, "detail");
                    }
                });
            }
            DetailComputation::ArchiveImage {
                archive,
                inner,
                description,
                size_text,
            } => {
                std::thread::spawn(move || {
                    let dest = platform::archive_cache_entry_path(&archive, &inner);
                    let dims = if archive::extract_entry(&archive, &inner, &dest).is_ok() {
                        files::image_dimensions(&dest)
                    } else {
                        None
                    };
                    if DETAIL_GENERATION.load(Ordering::Relaxed) != generation {
                        return;
                    }
                    let subtitle = match dims {
                        Some((width, height)) => {
                            format!("{description} · {width} × {height} · {size_text}")
                        }
                        None => format!("{description} · {size_text}"),
                    };
                    let callback_loading = loading.clone();
                    let result = slint::invoke_from_event_loop(move || {
                        if DETAIL_GENERATION.load(Ordering::SeqCst) == generation {
                            if let Some(window) = weak.upgrade() {
                                if window.get_action_sheet_open()
                                    && window.get_selected_path().as_str() == path_text.as_str()
                                {
                                    window.set_selected_subtitle(subtitle.into());
                                    window.set_detail_loading(false);
                                }
                            }
                            mark_loading_done(&callback_loading, "detail");
                        }
                    });
                    if result.is_err() && DETAIL_GENERATION.load(Ordering::SeqCst) == generation {
                        mark_loading_done(&loading, "detail");
                    }
                });
            }
        }
    }

    // ------------------------------------------------------------ file actions

    fn extract_archive_entry(&mut self, entry: &FileEntry) -> Option<FileEntry> {
        let Some(archive) = self.archive.clone() else {
            return Some(entry.clone());
        };
        let inner_file = archive::join_inner(&archive.inner_dir, &entry.name);
        let dest = platform::archive_cache_entry_path(&archive.path, &inner_file);
        if let Err(err) = archive::extract_entry(&archive.path, &inner_file, &dest) {
            self.toast(err);
            return None;
        }
        Some(FileEntry {
            name: entry.name.clone(),
            path: dest,
            is_dir: false,
            size: entry.size,
            modified: entry.modified,
        })
    }

    fn open_archive_entry(&mut self, entry: &FileEntry) {
        let Some(extracted) = self.extract_archive_entry(entry) else {
            return;
        };
        self.open_extracted_entry(&extracted);
    }

    fn open_entry(&mut self, entry: &FileEntry) {
        if !entry.is_dir && archive::is_zip_name(&entry.name) {
            if let Some(parent_archive) = self.archive.clone() {
                self.open_nested_archive(entry, &parent_archive);
            } else {
                self.enter_archive(entry.path.clone(), entry.name.clone());
            }
            return;
        }
        if self.archive.is_some() {
            self.open_archive_entry(entry);
            return;
        }
        self.open_extracted_entry(entry);
    }

    fn open_extracted_entry(&mut self, entry: &FileEntry) {
        if !entry.is_dir && files::is_audio_file(&entry.name) {
            if platform::is_archive_cache_path(&entry.path) {
                let folder = self.current_path_text();
                self.open_music_entry_with_queue(
                    entry,
                    vec![entry.path.clone()],
                    Some(folder),
                );
            } else {
                self.open_music_entry(entry);
            }
            return;
        }
        if !entry.is_dir && files::file_kind(&entry.name, false) == "VID" {
            let mime = files::mime_for_name(&entry.name);
            match platform::open_video(&entry.path, mime) {
                Ok(()) => {
                    self.record_recent(&entry.path);
                }
                Err(err) => {
                    self.toast(err);
                }
            }
            return;
        }
        if !entry.is_dir && files::is_minecraft_file(&entry.name) {
            match platform::open_in_minecraft(&entry.path) {
                Ok(()) => {
                    self.record_recent(&entry.path);
                }
                Err(err) => {
                    self.toast(err);
                }
            }
            return;
        }
        let preview = files::preview_kind(&entry.name);
        if preview == PreviewKind::None {
            // Known document/media/archive types are handed to the system
            // (APK -> package installer, PDF -> PDF viewer, ...). Unknown
            // types stay on the current screen and report it in the toast.
            self.open_externally(entry);
            return;
        }

        let kind = files::file_kind(&entry.name, false);
        let (icon, icon_color) = file_visual(kind);
        let type_label = files::type_label(&entry.name, false);
        if self.screen != 2 {
            self.viewer_return_screen = self.screen;
            self.viewer_read_only = if self.screen == 1 {
                self.read_only
            } else {
                !entry.path.starts_with(&self.root) && !platform::is_archive_cache_path(&entry.path)
            };
        }
        self.viewer_entry = Some(entry.clone());
        self.window.set_viewer_menu_open(false);
        self.window.set_viewer_read_only(self.viewer_read_only);
        self.window.set_viewer_editable(
            !self.viewer_read_only && files::is_text_editable(&entry.name, entry.size),
        );
        self.window.set_viewer_title(entry.name.clone().into());
        self.window.set_viewer_icon(icon.into());
        self.window.set_viewer_icon_color(icon_color);
        self.window.set_viewer_type_label(type_label.into());
        self.window.set_viewer_text("".into());
        self.window.set_viewer_image(Image::default());
        self.window.set_viewer_message("".into());

        let icon_note = format!(
            "{} · {}",
            files::format_size(entry.size),
            entry.date_text()
        );

        match preview {
            PreviewKind::Text => match files::read_text_preview(&entry.path, files::MAX_TEXT_PREVIEW_BYTES)
            {
                Ok(preview) => {
                    let note = if preview.truncated {
                        format!(
                            "Preview truncated — showing the first {} of {}",
                            files::format_size(files::MAX_TEXT_PREVIEW_BYTES),
                            files::format_size(entry.size)
                        )
                    } else {
                        String::new()
                    };
                    self.window.set_viewer_kind(0);
                    self.window.set_viewer_text(preview.text.into());
                    self.window.set_viewer_note(note.into());
                }
                Err(_) => {
                    self.window.set_viewer_kind(2);
                    self.window.set_viewer_note(icon_note.into());
                }
            },
            PreviewKind::Image => match Image::load_from_path(&entry.path) {
                Ok(image) => {
                    let note = format!("{} · {}", entry.size_text(), entry.date_text());
                    self.window.set_viewer_kind(1);
                    self.window.set_viewer_image(image);
                    self.window.set_viewer_note(note.into());
                }
                Err(_) => {
                    self.window.set_viewer_kind(2);
                    self.window.set_viewer_note(icon_note.into());
                }
            },
            PreviewKind::None => unreachable!(),
        }
        self.record_recent(&entry.path);
        self.screen = 2;
        self.window.set_screen(2);
    }

    // --------------------------------------------------------- music player

    fn audio_queue_for(&self, entry: &FileEntry) -> Vec<PathBuf> {
        let parent = entry.path.parent().unwrap_or_else(|| Path::new("/"));
        let mut paths: Vec<PathBuf> = Vec::new();
        if parent == self.current_dir && !self.entries.is_empty() {
            for item in &self.entries {
                if !item.is_dir && files::is_audio_file(&item.name) {
                    paths.push(item.path.clone());
                }
            }
        } else if let Ok(entries) = files::list_dir(parent, self.sort) {
            for item in entries {
                if !item.is_dir && files::is_audio_file(&item.name) {
                    paths.push(item.path);
                }
            }
        }
        if !paths.iter().any(|path| path == &entry.path) {
            paths.push(entry.path.clone());
        }
        paths
    }

    fn open_music_entry(&mut self, entry: &FileEntry) {
        let queue = self.audio_queue_for(entry);
        self.open_music_entry_with_queue(entry, queue, None);
    }

    fn open_music_entry_with_queue(
        &mut self,
        entry: &FileEntry,
        queue: Vec<PathBuf>,
        folder_override: Option<String>,
    ) {
        if queue.is_empty() {
            self.toast("No playable audio files");
            return;
        }
        let index = queue
            .iter()
            .position(|path| path == &entry.path)
            .unwrap_or(0);
        if self.screen != 4 {
            self.music_return_screen = self.screen;
        }
        let title = if entry.name.is_empty() {
            "Audio".to_string()
        } else {
            entry.name.clone()
        };
        let folder = folder_override.unwrap_or_else(|| {
            entry
                .path
                .parent()
                .map(|path| path.to_string_lossy().into_owned())
                .unwrap_or_default()
        });
        self.music_archive_folder = if platform::is_archive_cache_path(&entry.path) {
            Some(folder.clone())
        } else {
            None
        };
        self.window.set_music_active(true);
        self.window.set_music_loading(true);
        self.window.set_music_playing(false);
        self.window.set_music_title(title.into());
        self.window.set_music_artist("".into());
        self.window
            .set_music_path(entry.path.to_string_lossy().into_owned().into());
        self.window.set_music_folder(folder.into());
        self.window.set_music_index(index as i32);
        self.window.set_music_count(queue.len() as i32);
        self.window.set_music_position_ms(0);
        self.window.set_music_duration_ms(0);
        self.window.set_music_progress(0.0);
        self.window.set_music_position_text("0:00".into());
        self.window.set_music_duration_text("0:00".into());
        match platform::player_start(&queue, index) {
            Ok(()) => {
                self.music_start_grace = Some(Instant::now() + Duration::from_millis(1500));
                self.record_recent(&entry.path);
                self.screen = 4;
                self.window.set_screen(4);
                self.window.set_sidebar_open(false);
                self.start_music_timer();
            }
            Err(err) => {
                self.music_archive_folder = None;
                self.window.set_music_active(false);
                self.window.set_music_loading(false);
                self.toast(err);
            }
        }
    }

    fn open_music_screen(&mut self) {
        if !self.window.get_music_active() {
            self.toast("Nothing playing");
            return;
        }
        if self.screen != 4 {
            self.music_return_screen = self.screen;
        }
        self.screen = 4;
        self.window.set_screen(4);
        self.window.set_sidebar_open(false);
        self.start_music_timer();
    }

    fn music_back(&mut self) {
        if self.screen != 4 {
            return;
        }
        let target = if self.music_return_screen == 4 {
            1
        } else {
            self.music_return_screen
        };
        self.screen = target;
        self.window.set_screen(target);
        if target == 0 {
            self.prune_recent();
        }
    }

    fn music_toggle(&mut self) {
        if !self.window.get_music_loading() {
            let playing = self.window.get_music_playing();
            self.window.set_music_playing(!playing);
        }
        platform::player_toggle();
    }

    fn music_next(&mut self) {
        self.window.set_music_loading(true);
        self.window.set_music_playing(false);
        platform::player_next();
    }

    fn music_previous(&mut self) {
        self.window.set_music_loading(true);
        self.window.set_music_playing(false);
        platform::player_previous();
    }

    fn music_seek(&mut self, progress: f32) {
        let fraction = progress.clamp(0.0, 1.0);
        let duration = self.window.get_music_duration_ms().max(0);
        let position = (duration as f32 * fraction).round() as i32;
        self.window.set_music_position_ms(position);
        self.window.set_music_progress(fraction);
        self.window
            .set_music_position_text(format_audio_time(position).into());
        platform::player_seek_to(position);
    }

    fn music_toggle_shuffle(&mut self) {
        let enabled = !self.window.get_music_shuffle();
        self.window.set_music_shuffle(enabled);
        platform::player_set_shuffle(enabled);
        self.toast(if enabled { "Shuffle on" } else { "Shuffle off" });
    }

    fn music_cycle_loop(&mut self) {
        let next = (self.window.get_music_loop_mode() + 1) % 3;
        self.window.set_music_loop_mode(next);
        platform::player_set_loop_mode(next);
        let label = match next {
            1 => "Repeat all",
            2 => "Repeat one",
            _ => "Repeat off",
        };
        self.toast(label);
    }

    fn music_toggle_background(&mut self) {
        let enabled = !self.window.get_music_background();
        self.window.set_music_background(enabled);
        platform::player_set_background(enabled);
        self.toast(if enabled {
            "Background playback on"
        } else {
            "Background playback off"
        });
    }

    fn music_stop(&mut self) {
        self.music_start_grace = None;
        self.window.set_music_active(false);
        self.window.set_music_playing(false);
        self.window.set_music_loading(false);
        platform::player_stop();
        if self.screen == 4 {
            self.music_back();
        }
    }

    fn start_music_timer(&mut self) {
        if self.music_timer_running {
            return;
        }
        let Some(weak) = self.self_ref.clone() else {
            return;
        };
        self.music_timer_running = true;
        self.music_timer.start(
            slint::TimerMode::Repeated,
            Duration::from_millis(250),
            move || {
                if let Some(state) = weak.upgrade() {
                    state.borrow_mut().poll_music();
                }
            },
        );
    }

    fn stop_music_timer(&mut self) {
        self.music_timer.stop();
        self.music_timer_running = false;
    }

    fn sync_player_state(&mut self) {
        let state = platform::player_state();
        self.apply_player_state(&state);
    }

    fn apply_music_prefs(&mut self, state: &platform::PlayerState) {
        self.window.set_music_loop_mode(state.loop_mode);
        self.window.set_music_shuffle(state.shuffle);
        self.window.set_music_background(state.background);
    }

    fn apply_player_state(&mut self, state: &platform::PlayerState) {
        self.apply_music_prefs(state);
        let active = state.status != 0 && state.count > 0;
        self.window.set_music_active(active);
        if !active {
            self.window.set_music_playing(false);
            self.window.set_music_loading(false);
            self.window.set_music_title("".into());
            self.window.set_music_artist("".into());
            self.window.set_music_path("".into());
            self.window.set_music_folder("".into());
            self.window.set_music_index(0);
            self.window.set_music_count(0);
            self.window.set_music_position_ms(0);
            self.window.set_music_duration_ms(0);
            self.window.set_music_progress(0.0);
            self.window.set_music_position_text("0:00".into());
            self.window.set_music_duration_text("0:00".into());
            return;
        }
        let fallback_title = Path::new(&state.path)
            .file_name()
            .map(|name| name.to_string_lossy().into_owned())
            .filter(|name| !name.is_empty())
            .unwrap_or_else(|| "Audio".to_string());
        let title = if state.title.trim().is_empty() {
            fallback_title
        } else {
            state.title.clone()
        };
        let artist = if state.artist.trim().is_empty() {
            "Unknown artist".to_string()
        } else {
            state.artist.clone()
        };
        let folder = if platform::is_archive_cache_path(Path::new(&state.path)) {
            self.music_archive_folder.clone().unwrap_or_else(|| {
                if state.folder.trim().is_empty() {
                    Path::new(&state.path)
                        .parent()
                        .map(|path| path.to_string_lossy().into_owned())
                        .unwrap_or_default()
                } else {
                    state.folder.clone()
                }
            })
        } else if state.folder.trim().is_empty() {
            Path::new(&state.path)
                .parent()
                .map(|path| path.to_string_lossy().into_owned())
                .unwrap_or_default()
        } else {
            state.folder.clone()
        };
        let duration = state.duration_ms.max(0);
        let position = state.position_ms.max(0);
        let position = if duration > 0 {
            position.min(duration)
        } else {
            position
        };
        let progress = if duration > 0 {
            (position as f32 / duration as f32).clamp(0.0, 1.0)
        } else {
            0.0
        };
        self.window.set_music_title(title.into());
        self.window.set_music_artist(artist.into());
        self.window.set_music_path(state.path.clone().into());
        self.window.set_music_folder(folder.into());
        self.window.set_music_playing(state.status == 2);
        self.window.set_music_loading(state.status == 1);
        self.window.set_music_index(state.index);
        self.window.set_music_count(state.count);
        self.window.set_music_position_ms(position);
        self.window.set_music_duration_ms(duration);
        self.window.set_music_progress(progress);
        self.window
            .set_music_position_text(format_audio_time(position).into());
        self.window
            .set_music_duration_text(format_audio_time(duration).into());
    }

    fn poll_music(&mut self) {
        if let Some(err) = platform::player_take_error() {
            self.toast(err);
        }
        let state = platform::player_state();
        let in_grace = state.status == 0
            && self
                .music_start_grace
                .map(|until| Instant::now() < until)
                .unwrap_or(false);
        if in_grace {
            self.apply_music_prefs(&state);
        } else {
            self.music_start_grace = None;
            self.apply_player_state(&state);
        }
        let active = self.window.get_music_active();
        if !active && !in_grace && self.screen == 4 {
            // Playback ended from the notification/headset while the player
            // screen was open: return to the screen the user came from.
            self.music_back();
        }
        if !active && self.screen != 4 && self.music_timer_running {
            self.stop_music_timer();
        }
    }

    fn open_externally(&mut self, entry: &FileEntry) -> bool {
        let Some(mime) = files::open_mime_for_name(&entry.name) else {
            self.toast("Unknown file type");
            return false;
        };
        match platform::open_file(&entry.path, mime) {
            Ok(()) => {
                self.record_recent(&entry.path);
                true
            }
            Err(err) => {
                self.toast(err);
                false
            }
        }
    }

    fn close_action_sheet(&mut self) {
        DETAIL_GENERATION.fetch_add(1, Ordering::SeqCst);
        self.window.set_action_sheet_open(false);
        self.window.set_detail_loading(false);
        self.window.set_selected_subtitle_loading(false);
        self.end_loading("detail");
    }

    fn action_open(&mut self) {
        self.close_action_sheet();
        let Some(entry) = self.selected.clone() else {
            return;
        };
        if entry.is_dir {
            if let Some(archive) = self.archive.clone() {
                let inner_dir = archive::join_inner(&archive.inner_dir, &entry.name);
                self.navigate_archive_inner(inner_dir);
            } else {
                self.navigate_to(entry.path);
            }
        } else {
            self.open_entry(&entry);
        }
    }

    fn action_open_with(&mut self) {
        self.close_action_sheet();
        let Some(selected) = self.selected.clone() else {
            return;
        };
        if selected.is_dir {
            return;
        }
        let Some(mime) = files::open_mime_for_name(&selected.name) else {
            self.toast("Unknown file type");
            return;
        };
        let Some(entry) = self.extract_archive_entry(&selected) else {
            return;
        };
        if let Err(err) = platform::open_file_with(&entry.path, mime) {
            self.toast(err);
        }
    }

    fn action_open_in_minecraft(&mut self) {
        self.close_action_sheet();
        let Some(selected) = self.selected.clone() else {
            return;
        };
        if selected.is_dir || !files::is_minecraft_file(&selected.name) {
            self.toast("Not a Minecraft package");
            return;
        }
        let Some(entry) = self.extract_archive_entry(&selected) else {
            return;
        };
        match platform::open_in_minecraft(&entry.path) {
            Ok(()) => {
                self.record_recent(&entry.path);
            }
            Err(err) => {
                self.toast(err);
            }
        }
    }

    fn action_share(&mut self) {
        self.close_action_sheet();
        let Some(selected) = self.selected.clone() else {
            return;
        };
        if selected.is_dir {
            return;
        }
        let mime = files::mime_for_name(&selected.name);
        let Some(entry) = self.extract_archive_entry(&selected) else {
            return;
        };
        if let Err(err) = platform::share_file(&entry.path, mime) {
            self.toast(err);
        }
    }

    fn action_rename(&mut self) {
        self.close_action_sheet();
        if self.block_if_read_only() {
            return;
        }
        let Some(entry) = self.selected.clone() else {
            return;
        };
        self.rename_target = Some(entry.path.clone());
        self.window.set_selected_name(entry.name.clone().into());
        self.window.set_rename_value(entry.name.clone().into());
        self.window.set_rename_error("".into());
        self.window.set_rename_open(true);
    }

    fn action_delete(&mut self) {
        self.close_action_sheet();
        if self.block_if_read_only() {
            return;
        }
        if self.op_in_progress {
            self.toast("Please wait, another file operation is in progress");
            return;
        }
        let Some(entry) = self.selected.clone() else {
            return;
        };
        self.delete_targets = vec![entry.path];
        self.show_delete_dialog();
    }

    fn populate_detail_rows(&self, entry: &FileEntry) -> Option<DetailComputation> {
        let mut rows: Vec<DetailRow> = Vec::new();
        let mut computation = None;
        rows.push(DetailRow {
            label: "Type".into(),
            value: files::type_label(&entry.name, entry.is_dir).into(),
            loading: false,
        });
        if entry.is_dir {
            computation = Some(match &self.archive {
                Some(archive) => DetailComputation::ArchiveFolder {
                    archive: archive.path.clone(),
                    inner: archive::join_inner(&archive.inner_dir, &entry.name),
                },
                None => DetailComputation::Folder,
            });
        } else {
            rows.push(DetailRow {
                label: "Size".into(),
                value: format!("{} ({} bytes)", files::format_size(entry.size), entry.size).into(),
                loading: false,
            });
            if files::file_kind(&entry.name, false) == "IMG" {
                let description = files::file_description(&entry.name);
                let size_text = files::format_size(entry.size);
                computation = Some(match &self.archive {
                    Some(archive) => DetailComputation::ArchiveImage {
                        archive: archive.path.clone(),
                        inner: archive::join_inner(&archive.inner_dir, &entry.name),
                        description,
                        size_text,
                    },
                    None => DetailComputation::Image { description, size_text },
                });
            }
        }
        rows.push(DetailRow {
            label: "Modified".into(),
            value: entry.date_text().into(),
            loading: false,
        });
        rows.push(DetailRow {
            label: "Full path".into(),
            value: entry.path.to_string_lossy().into_owned().into(),
            loading: false,
        });
        self.window.set_detail_rows(ModelRc::new(VecModel::from(rows)));
        computation
    }

    fn confirm_rename(&mut self, value: String) {
        if self.block_if_read_only() {
            self.window.set_rename_open(false);
            return;
        }
        let Some(target) = self.rename_target.clone() else {
            self.window.set_rename_open(false);
            return;
        };
        match files::rename_entry(&target, &value) {
            Ok(new_path) => {
                let new_name = new_path
                    .file_name()
                    .map(|n| n.to_string_lossy().into_owned())
                    .unwrap_or(value);
                self.window.set_rename_open(false);
                self.window.set_rename_error("".into());
                self.rename_target = None;
                if let Some(position) = self.bookmarks.iter().position(|item| item == &target) {
                    self.bookmarks[position] = new_path.clone();
                    platform::save_bookmarks(&self.bookmarks);
                    self.sync_bookmarks_ui();
                }
                let mut recent_changed = false;
                for list in [&mut self.recent, &mut self.recent_modified] {
                    for item in list {
                        let updated = if item.path == target {
                            Some(new_path.clone())
                        } else {
                            item.path
                                .strip_prefix(&target)
                                .ok()
                                .map(|relative| new_path.join(relative))
                        };
                        if let Some(updated) = updated {
                            item.path = updated;
                            recent_changed = true;
                        }
                    }
                }
                if recent_changed {
                    platform::save_recent(&self.recent);
                    self.sync_recent_ui();
                }
                let mut clipboard_changed = false;
                if let Some(clip) = self.clipboard.as_mut() {
                    for path in &mut clip.paths {
                        let updated = if *path == target {
                            Some(new_path.clone())
                        } else {
                            path.strip_prefix(&target)
                                .ok()
                                .map(|relative| new_path.join(relative))
                        };
                        if let Some(updated) = updated {
                            *path = updated;
                            clipboard_changed = true;
                        }
                    }
                }
                if clipboard_changed {
                    self.sync_clipboard_ui();
                }
                let mut viewer_renamed = false;
                let mut viewer_size = 0;
                if let Some(viewer) = self.viewer_entry.as_mut() {
                    if viewer.path == target {
                        viewer.path = new_path.clone();
                        viewer.name = new_name.clone();
                        viewer_size = viewer.size;
                        viewer_renamed = true;
                    }
                }
                if viewer_renamed && self.screen == 2 {
                    let kind = files::file_kind(&new_name, false);
                    let (icon, icon_color) = file_visual(kind);
                    self.window.set_viewer_title(new_name.clone().into());
                    self.window.set_viewer_icon(icon.into());
                    self.window.set_viewer_icon_color(icon_color);
                    self.window.set_viewer_type_label(files::type_label(&new_name, false).into());
                    self.window.set_viewer_editable(
                        !self.viewer_read_only
                            && files::is_text_editable(&new_name, viewer_size),
                    );
                }
                if self.screen == 1 {
                    self.reload_list();
                }
                self.refresh_home_stats();
                self.toast(format!("Renamed to \"{new_name}\""));
            }
            Err(err) => {
                self.window.set_rename_error(err.into());
            }
        }
    }

    fn confirm_delete(&mut self) {
        self.window.set_delete_open(false);
        if self.delete_permanent {
            let ids = std::mem::take(&mut self.delete_trash_ids);
            self.delete_permanent = false;
            if ids.is_empty() {
                return;
            }
            if self.op_in_progress {
                self.toast("Please wait, another file operation is in progress");
                self.refresh_trash_ui();
                return;
            }
            let count = ids.len();
            self.op_in_progress = true;
            self.begin_loading("fileop");
            self.begin_op_progress("Deleting permanently", count);
            let pending = self.pending_op.clone();
            let progress = self.op_progress.clone();
            let cancel = self.op_cancel.clone();
            let trash_dir = platform::trash_dir();
            std::thread::spawn(move || {
                let mut deleted = 0usize;
                let mut errors: Vec<String> = Vec::new();
                let mut cancelled = false;
                for (index, id) in ids.iter().enumerate() {
                    if cancel.load(Ordering::SeqCst) {
                        cancelled = true;
                        break;
                    }
                    if let Ok(mut state) = progress.lock() {
                        state.detail = format!("{} of {}", index + 1, count);
                        state.fraction = index as f32 / count as f32;
                    }
                    match files::delete_trash_item(&trash_dir, id) {
                        Ok(()) => deleted += 1,
                        Err(err) => errors.push(err),
                    }
                    if let Ok(mut state) = progress.lock() {
                        state.fraction = (index + 1) as f32 / count as f32;
                    }
                }
                if cancel.load(Ordering::SeqCst) {
                    cancelled = true;
                }
                let result = if cancelled {
                    if deleted > 0 {
                        Ok(format!("Cancelled after permanently deleting {deleted} items"))
                    } else {
                        Err("Operation cancelled".to_string())
                    }
                } else if errors.is_empty() {
                    let noun = if deleted == 1 { "item" } else { "items" };
                    Ok(format!("Permanently deleted {deleted} {noun}"))
                } else if deleted == 0 {
                    Err(errors
                        .into_iter()
                        .next()
                        .unwrap_or_else(|| "Couldn't delete items".to_string()))
                } else {
                    Ok(format!("Permanently deleted {deleted} items; {}", errors[0]))
                };
                if let Ok(mut guard) = pending.lock() {
                    *guard = Some(FileOpResult {
                        kind: FileOpKind::Delete,
                        result,
                        removed: Vec::new(),
                        clipboard_consumed: Vec::new(),
                    });
                }
            });
            self.start_op_timer();
            return;
        }
        self.delete_permanent = false;
        self.delete_trash_ids.clear();
        if self.block_if_read_only() {
            self.delete_targets.clear();
            return;
        }
        let targets = if !self.delete_targets.is_empty() {
            std::mem::take(&mut self.delete_targets)
        } else if let Some(entry) = self.selected.clone() {
            vec![entry.path]
        } else {
            Vec::new()
        };
        if targets.is_empty() {
            return;
        }
        if self.op_in_progress {
            self.toast("Please wait, another file operation is in progress");
            return;
        }
        self.exit_selection_mode();
        let single_name = if targets.len() == 1 {
            targets[0]
                .file_name()
                .map(|n| n.to_string_lossy().into_owned())
                .unwrap_or_else(|| targets[0].to_string_lossy().into_owned())
        } else {
            String::new()
        };
        let count = targets.len();
        self.op_in_progress = true;
        self.begin_loading("fileop");
        self.begin_op_progress("Moving to Trash", count);

        let pending = self.pending_op.clone();
        let progress = self.op_progress.clone();
        let cancel = self.op_cancel.clone();
        let trash_dir = platform::trash_dir();
        std::thread::spawn(move || {
            let mut removed = Vec::new();
            let mut errors: Vec<String> = Vec::new();
            let mut cancelled = false;
            for (index, path) in targets.iter().enumerate() {
                if cancel.load(Ordering::SeqCst) {
                    cancelled = true;
                    break;
                }
                let name = path
                    .file_name()
                    .map(|n| n.to_string_lossy().into_owned())
                    .unwrap_or_else(|| path.to_string_lossy().into_owned());
                if let Ok(mut state) = progress.lock() {
                    state.detail = format!("{} of {} · {name}", index + 1, count);
                    state.fraction = index as f32 / count as f32;
                }
                match files::move_to_trash(path, &trash_dir) {
                    Ok(_) => removed.push(path.clone()),
                    Err(err) => errors.push(err),
                }
                if let Ok(mut state) = progress.lock() {
                    state.fraction = (index + 1) as f32 / count as f32;
                }
            }
            if cancel.load(Ordering::SeqCst) {
                cancelled = true;
            }
            let moved = removed.len();
            let result = if cancelled {
                if moved > 0 {
                    Ok(format!("Cancelled after moving {moved} items to Trash"))
                } else {
                    Err("Operation cancelled".to_string())
                }
            } else if errors.is_empty() {
                if count == 1 {
                    Ok(format!("Moved \"{single_name}\" to Trash"))
                } else {
                    Ok(format!("Moved {moved} items to Trash"))
                }
            } else if removed.is_empty() {
                Err(errors
                    .into_iter()
                    .next()
                    .unwrap_or_else(|| "Couldn't move items to Trash".to_string()))
            } else {
                Ok(format!("Moved {moved} items to Trash; {}", errors[0]))
            };
            if let Ok(mut guard) = pending.lock() {
                *guard = Some(FileOpResult {
                    kind: FileOpKind::Delete,
                    result,
                    removed,
                    clipboard_consumed: Vec::new(),
                });
            }
        });
        self.start_op_timer();
    }

    fn open_new_folder(&mut self) {
        self.window.set_browser_menu_open(false);
        if self.block_if_read_only() {
            return;
        }
        let suggestion = files::suggest_new_folder_name(&self.current_dir);
        self.window.set_new_folder_value(suggestion.into());
        self.window.set_new_folder_error("".into());
        self.window.set_new_folder_open(true);
    }

    fn confirm_new_folder(&mut self, value: String) {
        if self.block_if_read_only() {
            self.window.set_new_folder_open(false);
            return;
        }
        match files::create_folder(&self.current_dir, &value) {
            Ok(new_path) => {
                let name = new_path
                    .file_name()
                    .map(|n| n.to_string_lossy().into_owned())
                    .unwrap_or(value);
                self.window.set_new_folder_open(false);
                self.window.set_new_folder_error("".into());
                self.reload_list();
                self.refresh_home_stats();
                self.toast(format!("Created \"{name}\""));
            }
            Err(err) => {
                self.window.set_new_folder_error(err.into());
            }
        }
    }

    fn toggle_grid_view(&mut self) {
        let next = !self.window.get_grid_view();
        self.window.set_grid_view(next);
        platform::save_grid_view(next);
    }

    fn set_sort(&mut self, mode: i32) {
        self.sort = SortKey::from_index(mode);
        platform::save_sort_key(self.sort);
        self.window.set_sort_mode(self.sort.index());
        if self.screen == 1 && self.permission == PermissionState::Granted {
            self.reload_list();
        }
    }

    fn set_filter(&mut self, mode: i32) {
        self.filter = mode.clamp(0, 6);
        self.window.set_filter_mode(self.filter);
        self.start_filter_task();
    }

    fn set_size_filter(&mut self, mode: i32) {
        self.size_filter = mode.clamp(0, 4);
        self.window.set_size_filter_mode(self.size_filter);
        self.start_filter_task();
    }

    fn set_date_filter(&mut self, mode: i32) {
        self.date_filter = mode.clamp(0, 5);
        self.window.set_date_filter_mode(self.date_filter);
        self.start_filter_task();
    }

    fn custom_size_edited(&mut self, text: String) {
        self.custom_size = text;
        self.start_filter_task();
    }

    fn custom_time_edited(&mut self, text: String) {
        self.custom_time = text;
        self.start_filter_task();
    }

    fn set_show_hidden(&mut self, show: bool) {
        self.show_hidden = show;
        platform::save_show_hidden(show);
        self.window.set_show_hidden(show);
        self.start_filter_task();
    }

    fn create_quick_file(&mut self, value: String) {
        if self.block_if_read_only() {
            self.window.set_quick_create_open(false);
            return;
        }
        let result = files::create_file(&self.current_dir, &value);
        self.finish_quick_create(result);
    }

    fn create_quick_folder(&mut self, value: String) {
        if self.block_if_read_only() {
            self.window.set_quick_create_open(false);
            return;
        }
        let result = files::create_folder(&self.current_dir, &value);
        self.finish_quick_create(result);
    }

    fn finish_quick_create(&mut self, result: Result<PathBuf, String>) {
        match result {
            Ok(new_path) => {
                let name = new_path
                    .file_name()
                    .map(|n| n.to_string_lossy().into_owned())
                    .unwrap_or_default();
                self.window.set_quick_create_open(false);
                self.window.set_quick_create_value("".into());
                self.window.set_quick_create_error("".into());
                let mut open_editor = false;
                if new_path.is_file() {
                    self.record_recent(&new_path);
                    if files::is_text_editable(&name, std::fs::metadata(&new_path).map(|m| m.len()).unwrap_or(0)) {
                        open_editor = true;
                    }
                }
                self.reload_list();
                self.refresh_home_stats();
                self.toast(format!("Created \"{name}\""));
                if open_editor {
                    if let Some(entry) = file_entry_from_path(&new_path) {
                        let read_only = self.screen == 1 && self.read_only;
                        self.editor_open_entry(&entry, 1, read_only);
                    }
                }
            }
            Err(err) => {
                self.window.set_quick_create_error(err.into());
            }
        }
    }

    fn refresh_browser(&mut self) {
        self.window.set_browser_menu_open(false);
        self.window.set_bookmark_panel_open(false);
        if self.screen == 1 && self.permission == PermissionState::Granted {
            self.reload_list();
        }
        self.refresh_home_stats();
    }

    /// Called on each keystroke: just store the text so typing stays instant.
    /// The search only runs when the Search button is tapped (or Enter is pressed).
    fn search_edited(&mut self, text: String) {
        self.search = text;
    }

    fn set_search_recursive(&mut self, value: bool) {
        self.search_recursive = value;
        self.window.set_search_recursive(value);
    }

    fn set_search_content_mode(&mut self, value: bool) {
        self.search_content_mode = value;
        self.window.set_search_content_mode(value);
        if !value {
            self.search_content.clear();
            self.window.set_search_content_query("".into());
        }
    }

    fn search_content_edited(&mut self, text: String) {
        self.search_content = text;
    }

    fn run_search(&mut self) {
        if self.screen != 1 || self.permission != PermissionState::Granted {
            return;
        }
        // Sync from the UI in case an edit event has not been delivered yet.
        self.search = self.window.get_search_query().to_string();
        self.search_content = self.window.get_search_content_query().to_string();
        self.start_filter_task();
    }

    fn clear_viewer_preview(&mut self) {
        self.viewer_entry = None;
        self.viewer_read_only = false;
        self.window.set_viewer_menu_open(false);
        self.window.set_viewer_read_only(false);
        self.window.set_viewer_editable(false);
        self.window.set_viewer_title("".into());
        self.window.set_viewer_kind(0);
        self.window.set_viewer_image(Image::default());
        self.window.set_viewer_text("".into());
        self.window.set_viewer_note("".into());
        self.window.set_viewer_message("".into());
        self.window.set_viewer_icon("".into());
        self.window.set_viewer_type_label("".into());
    }

    fn viewer_back(&mut self) {
        if self.screen != 2 {
            return;
        }
        let target = if self.viewer_return_screen == 0 { 0 } else { 1 };
        self.screen = target;
        self.window.set_screen(target);
        self.clear_viewer_preview();
        if target == 0 {
            self.prune_recent();
        }
    }

    fn viewer_open(&mut self) {
        self.window.set_viewer_menu_open(false);
        let Some(entry) = self.viewer_entry.clone() else {
            return;
        };
        self.open_externally(&entry);
    }

    fn viewer_open_with(&mut self) {
        self.window.set_viewer_menu_open(false);
        let Some(entry) = self.viewer_entry.clone() else {
            return;
        };
        let Some(mime) = files::open_mime_for_name(&entry.name) else {
            self.toast("Unknown file type");
            return;
        };
        if let Err(err) = platform::open_file_with(&entry.path, mime) {
            self.toast(err);
        }
    }

    fn viewer_share(&mut self) {
        self.window.set_viewer_menu_open(false);
        let Some(entry) = self.viewer_entry.clone() else {
            return;
        };
        let mime = files::mime_for_name(&entry.name);
        if let Err(err) = platform::share_file(&entry.path, mime) {
            self.toast(err);
        }
    }

    fn viewer_open_location(&mut self) {
        self.window.set_viewer_menu_open(false);
        let Some(entry) = self.viewer_entry.clone() else {
            return;
        };
        if platform::is_archive_cache_path(&entry.path) {
            // The file lives inside the archive folder we already have open.
            self.clear_viewer_preview();
            self.screen = 1;
            self.window.set_screen(1);
            return;
        }
        let Some(parent) = entry.path.parent() else {
            self.toast("Folder no longer exists");
            return;
        };
        let parent = if parent.as_os_str().is_empty() {
            PathBuf::from("/")
        } else {
            parent.to_path_buf()
        };
        if !parent.is_dir() {
            self.toast("Folder no longer exists");
            return;
        }
        let origin = self.origin_for_path(&parent);
        self.clear_viewer_preview();
        self.open_browser_at(parent, origin);
    }

    fn viewer_rename(&mut self) {
        self.window.set_viewer_menu_open(false);
        if self.block_if_read_only() {
            return;
        }
        let Some(entry) = self.viewer_entry.clone() else {
            return;
        };
        self.selected = Some(entry.clone());
        self.rename_target = Some(entry.path.clone());
        self.window.set_selected_name(entry.name.clone().into());
        self.window.set_selected_is_dir(false);
        self.window.set_rename_value(entry.name.into());
        self.window.set_rename_error("".into());
        self.window.set_rename_open(true);
    }

    fn viewer_delete(&mut self) {
        self.window.set_viewer_menu_open(false);
        if self.block_if_read_only() {
            return;
        }
        if self.op_in_progress {
            self.toast("Please wait, another file operation is in progress");
            return;
        }
        let Some(entry) = self.viewer_entry.clone() else {
            return;
        };
        self.selected = Some(entry.clone());
        self.delete_targets = vec![entry.path];
        self.show_delete_dialog();
    }

    // --------------------------------------------------------------- editor

    fn editor_open_entry(&mut self, entry: &FileEntry, return_screen: i32, read_only: bool) {
        if read_only {
            let message = if self.archive.is_some() {
                "Files inside archives are read-only"
            } else {
                "Root folder is read-only"
            };
            self.toast(message);
            return;
        }
        if entry.is_dir || !files::is_text_editable(&entry.name, entry.size) {
            self.toast("This file can't be edited as text");
            return;
        }
        let editable = match files::read_text_file(&entry.path, files::MAX_EDITABLE_TEXT_BYTES) {
            Ok(editable) => editable,
            Err(err) => {
                self.toast(err);
                return;
            }
        };
        let folder = entry
            .path
            .parent()
            .map(|parent| parent.to_string_lossy().into_owned())
            .unwrap_or_default();
        self.editor_return_screen = if return_screen == 2 {
            2
        } else if return_screen == 1 {
            1
        } else {
            0
        };
        self.editor_path = Some(entry.path.clone());
        self.editor_dir = entry.path.parent().map(Path::to_path_buf).unwrap_or_default();
        self.editor_name = entry.name.clone();
        self.editor_text = editable.text.clone();
        self.editor_saved_text = editable.text.clone();
        self.editor_has_bom = editable.has_bom;
        self.editor_line_ending = editable.line_ending;
        self.editor_read_only = read_only;
        self.editor_find_start = 0;
        self.editor_match = None;
        self.editor_overwrite_path = None;

        self.window.set_editor_name(entry.name.clone().into());
        self.window.set_editor_folder(folder.into());
        self.window.set_editor_text(editable.text.into());
        self.window.set_editor_read_only(read_only);
        self.window.set_editor_dirty(false);
        self.window.set_editor_find_open(false);
        self.window.set_editor_find_query("".into());
        self.window.set_editor_replace_query("".into());
        self.window.set_editor_find_status("".into());
        self.window.set_editor_menu_open(false);
        self.window.set_editor_save_as_open(false);
        self.window.set_editor_save_as_value(entry.name.clone().into());
        self.window.set_editor_save_as_error("".into());
        self.window.set_editor_overwrite_open(false);
        self.window.set_editor_overwrite_name("".into());
        self.window.set_editor_discard_open(false);
        self.window.set_editor_word_wrap(true);
        self.window.set_editor_font_size(14.0);
        self.update_editor_stats();

        self.screen = 3;
        self.window.set_screen(3);
        self.window.invoke_text_focus();
    }

    fn update_editor_stats(&self) {
        let dirty = !self.editor_read_only && self.editor_text != self.editor_saved_text;
        self.window.set_editor_dirty(dirty);
        self.window.set_editor_stats(editor_stats_text(&self.editor_text).into());
    }

    fn sync_editor_text(&mut self) {
        self.editor_text = self.window.get_editor_text().to_string();
    }

    fn clear_editor_ui(&mut self) {
        self.editor_path = None;
        self.editor_dir = PathBuf::new();
        self.editor_name.clear();
        self.editor_text.clear();
        self.editor_saved_text.clear();
        self.editor_find_start = 0;
        self.editor_match = None;
        self.editor_overwrite_path = None;
        self.window.set_editor_text("".into());
        self.window.set_editor_name("".into());
        self.window.set_editor_folder("".into());
        self.window.set_editor_dirty(false);
        self.window.set_editor_read_only(false);
        self.window.set_editor_stats("".into());
        self.window.set_editor_menu_open(false);
        self.window.set_editor_find_open(false);
        self.window.set_editor_find_query("".into());
        self.window.set_editor_replace_query("".into());
        self.window.set_editor_find_status("".into());
        self.window.set_editor_save_as_open(false);
        self.window.set_editor_save_as_error("".into());
        self.window.set_editor_overwrite_open(false);
        self.window.set_editor_discard_open(false);
    }

    fn editor_changed(&mut self, text: String) {
        self.editor_text = text;
        self.editor_match = None;
        self.editor_find_start = 0;
        self.window.set_editor_find_status("".into());
        self.update_editor_stats();
    }

    fn editor_back(&mut self) {
        if self.screen != 3 {
            return;
        }
        self.window.set_editor_menu_open(false);
        self.sync_editor_text();
        if !self.editor_read_only && self.editor_text != self.editor_saved_text {
            self.window.set_editor_discard_open(true);
        } else {
            self.editor_close();
        }
    }

    fn editor_close(&mut self) {
        if self.screen != 3 {
            return;
        }
        let target = self.editor_return_screen;
        self.clear_editor_ui();
        if target == 2 {
            if let Some(entry) = self
                .viewer_entry
                .clone()
                .and_then(|viewer| file_entry_from_path(&viewer.path))
            {
                self.screen = 2;
                self.window.set_screen(2);
                self.open_entry(&entry);
            } else {
                self.screen = 2;
                self.window.set_screen(2);
                self.viewer_back();
            }
        } else if target == 1 {
            self.screen = 1;
            self.window.set_screen(1);
            self.reload_list();
            self.refresh_home_stats();
        } else {
            self.go_home();
        }
    }

    fn editor_cancel_discard(&mut self) {
        self.window.set_editor_discard_open(false);
        self.window.invoke_text_focus();
    }

    fn editor_discard(&mut self) {
        self.window.set_editor_discard_open(false);
        self.editor_close();
    }

    fn editor_save_and_close(&mut self) {
        self.window.set_editor_discard_open(false);
        if self.editor_read_only {
            self.editor_close();
            return;
        }
        if self.editor_path.is_none() {
            self.editor_open_save_as();
            return;
        }
        if self.editor_do_save() {
            self.editor_close();
        }
    }

    fn editor_save(&mut self) {
        self.window.set_editor_menu_open(false);
        let _ = self.editor_do_save();
    }

    fn editor_do_save(&mut self) -> bool {
        if self.screen != 3 {
            return false;
        }
        if self.editor_read_only {
            self.toast("Root folder is read-only");
            return false;
        }
        self.sync_editor_text();
        let Some(path) = self.editor_path.clone() else {
            self.editor_open_save_as();
            return false;
        };
        let text = self.editor_text.clone();
        match files::write_text_file(&path, &text, self.editor_has_bom, self.editor_line_ending) {
            Ok(_) => {
                self.editor_saved_text = text;
                self.editor_match = None;
                self.editor_find_start = 0;
                self.update_editor_stats();
                self.record_recent(&path);
                self.update_editor_viewer_entry(&path);
                self.refresh_list_for_saved_file(&path);
                self.refresh_home_stats();
                self.window.set_editor_folder(
                    path.parent()
                        .map(|parent| parent.to_string_lossy().into_owned())
                        .unwrap_or_default()
                        .into(),
                );
                self.toast(format!("Saved \"{}\"", self.editor_name));
                true
            }
            Err(err) => {
                self.toast(err);
                false
            }
        }
    }

    fn refresh_list_for_saved_file(&mut self, path: &Path) {
        let Some(parent) = path.parent() else {
            return;
        };
        if parent == self.current_dir && self.permission == PermissionState::Granted {
            self.reload_list();
        }
    }

    fn update_editor_viewer_entry(&mut self, path: &Path) {
        if self.editor_return_screen != 2 {
            return;
        }
        let Some(entry) = file_entry_from_path(path) else {
            return;
        };
        if let Some(viewer) = self.viewer_entry.as_mut() {
            viewer.name = entry.name;
            viewer.path = entry.path;
            viewer.size = entry.size;
            viewer.modified = entry.modified;
        }
    }

    fn editor_open_save_as(&mut self) {
        self.window.set_editor_menu_open(false);
        if self.editor_read_only {
            self.toast("Root folder is read-only");
            return;
        }
        self.sync_editor_text();
        let name = if self.editor_name.is_empty() {
            suggested_untitled_file(&self.editor_dir)
        } else {
            self.editor_name.clone()
        };
        self.window.set_editor_save_as_value(name.into());
        self.window.set_editor_save_as_error("".into());
        self.window.set_editor_save_as_open(true);
    }

    fn editor_cancel_save_as(&mut self) {
        self.window.set_editor_save_as_open(false);
        self.window.set_editor_save_as_error("".into());
        self.window.invoke_text_focus();
    }

    fn editor_confirm_save_as(&mut self, value: String) {
        if self.editor_read_only {
            self.editor_cancel_save_as();
            self.toast("Root folder is read-only");
            return;
        }
        let name = match files::validate_name(&value) {
            Ok(name) => name.to_string(),
            Err(err) => {
                self.window.set_editor_save_as_error(err.into());
                return;
            }
        };
        if self.editor_dir.as_os_str().is_empty() {
            if let Some(parent) = self.editor_path.as_ref().and_then(|path| path.parent()) {
                self.editor_dir = parent.to_path_buf();
            }
        }
        let target = self.editor_dir.join(&name);
        if self.editor_path.as_deref() == Some(target.as_path()) {
            self.editor_cancel_save_as();
            let _ = self.editor_do_save();
            return;
        }
        match std::fs::symlink_metadata(&target) {
            Ok(meta) => {
                if meta.is_dir() {
                    self.window
                        .set_editor_save_as_error("A folder with that name already exists".into());
                    return;
                }
                self.editor_overwrite_path = Some(target);
                self.window.set_editor_save_as_open(false);
                self.window.set_editor_save_as_error("".into());
                self.window.set_editor_overwrite_name(name.into());
                self.window.set_editor_overwrite_open(true);
            }
            Err(_) => {
                self.perform_editor_save_as(&target, &name);
            }
        }
    }

    fn editor_cancel_overwrite(&mut self) {
        self.editor_overwrite_path = None;
        self.window.set_editor_overwrite_open(false);
        self.window.set_editor_overwrite_name("".into());
        self.window.invoke_text_focus();
    }

    fn editor_confirm_overwrite(&mut self) {
        let Some(target) = self.editor_overwrite_path.take() else {
            self.editor_cancel_overwrite();
            return;
        };
        let name = target
            .file_name()
            .map(|name| name.to_string_lossy().into_owned())
            .unwrap_or_default();
        self.window.set_editor_overwrite_open(false);
        self.window.set_editor_overwrite_name("".into());
        self.perform_editor_save_as(&target, &name);
    }

    fn perform_editor_save_as(&mut self, target: &Path, name: &str) {
        self.sync_editor_text();
        let text = self.editor_text.clone();
        match files::write_text_file(target, &text, self.editor_has_bom, self.editor_line_ending) {
            Ok(_) => {
                self.editor_path = Some(target.to_path_buf());
                self.editor_dir = target.parent().map(Path::to_path_buf).unwrap_or_default();
                self.editor_name = name.to_string();
                self.editor_saved_text = text;
                self.editor_match = None;
                self.editor_find_start = 0;
                self.editor_overwrite_path = None;
                self.window.set_editor_save_as_open(false);
                self.window.set_editor_save_as_error("".into());
                self.window.set_editor_name(name.to_string().into());
                self.window.set_editor_folder(
                    target
                        .parent()
                        .map(|parent| parent.to_string_lossy().into_owned())
                        .unwrap_or_default()
                        .into(),
                );
                self.update_editor_stats();
                self.record_recent(target);
                self.update_editor_viewer_entry(target);
                self.refresh_list_for_saved_file(target);
                self.refresh_home_stats();
                self.toast(format!("Saved as \"{name}\""));
            }
            Err(err) => {
                if self.window.get_editor_save_as_open() {
                    self.window.set_editor_save_as_error(err.into());
                } else {
                    self.toast(err);
                }
            }
        }
    }

    fn editor_undo(&mut self) {
        if self.editor_read_only {
            return;
        }
        self.window.invoke_text_undo();
        self.after_editor_programmatic_change();
    }

    fn editor_redo(&mut self) {
        if self.editor_read_only {
            return;
        }
        self.window.invoke_text_redo();
        self.after_editor_programmatic_change();
    }

    fn after_editor_programmatic_change(&mut self) {
        self.editor_text = self.window.get_editor_text().to_string();
        self.editor_match = None;
        self.editor_find_start = 0;
        self.update_editor_stats();
    }

    fn editor_select_all(&mut self) {
        self.window.invoke_text_select_all();
        self.window.invoke_text_focus();
    }

    fn editor_cut(&mut self) {
        if self.editor_read_only {
            return;
        }
        self.window.invoke_text_cut();
        self.after_editor_programmatic_change();
        self.window.invoke_text_focus();
    }

    fn editor_copy(&mut self) {
        self.window.invoke_text_copy();
        self.window.invoke_text_focus();
    }

    fn editor_paste(&mut self) {
        if self.editor_read_only {
            return;
        }
        self.window.invoke_text_paste();
        self.after_editor_programmatic_change();
        self.window.invoke_text_focus();
    }

    fn editor_find_query_edited(&mut self, _query: String) {
        self.editor_match = None;
        self.editor_find_start = 0;
        self.window.set_editor_find_status("".into());
    }

    fn editor_close_find(&mut self) {
        self.window.set_editor_find_open(false);
        self.window.set_editor_find_status("".into());
        self.editor_match = None;
        self.editor_find_start = 0;
        self.window.invoke_text_focus();
    }

    fn editor_find(&mut self, backward: bool) {
        if self.screen != 3 {
            return;
        }
        self.sync_editor_text();
        let query = self.window.get_editor_find_query().to_string();
        if query.is_empty() {
            self.window
                .set_editor_find_status("Enter text to find".into());
            return;
        }
        let total = count_text_matches(&self.editor_text, &query);
        if total == 0 {
            self.editor_match = None;
            self.window.set_editor_find_status("No matches".into());
            return;
        }
        let found = if backward {
            let from = self
                .editor_match
                .map(|(start, _)| start)
                .unwrap_or(self.editor_text.len());
            find_text_backward(&self.editor_text, &query, from)
                .or_else(|| find_text_backward(&self.editor_text, &query, self.editor_text.len()))
        } else {
            let from = self
                .editor_match
                .map(|(_, end)| end)
                .unwrap_or(self.editor_find_start);
            find_text_forward(&self.editor_text, &query, from)
                .or_else(|| find_text_forward(&self.editor_text, &query, 0))
        };
        let Some((start, end)) = found else {
            self.editor_match = None;
            self.window.set_editor_find_status("No matches".into());
            return;
        };
        self.editor_match = Some((start, end));
        self.editor_find_start = end;
        let index = count_text_matches(&self.editor_text[..start], &query) + 1;
        let line = count_lines_before(&self.editor_text, start);
        self.window
            .set_editor_find_status(format!("{index} of {total}").into());
        self.window
            .invoke_text_select(start as i32, end as i32, line as i32);
    }

    fn editor_replace_next(&mut self) {
        if self.screen != 3 || self.editor_read_only {
            return;
        }
        self.sync_editor_text();
        let query = self.window.get_editor_find_query().to_string();
        let replacement = self.window.get_editor_replace_query().to_string();
        if query.is_empty() {
            self.window
                .set_editor_find_status("Enter text to find".into());
            return;
        }
        let total = count_text_matches(&self.editor_text, &query);
        if total == 0 {
            self.editor_match = None;
            self.window.set_editor_find_status("No matches".into());
            return;
        }
        let found = self
            .editor_match
            .filter(|(start, end)| {
                *end <= self.editor_text.len()
                    && ascii_case_eq(&self.editor_text[*start..*end], &query)
            })
            .or_else(|| find_text_forward(&self.editor_text, &query, self.editor_find_start))
            .or_else(|| find_text_forward(&self.editor_text, &query, 0));
        let Some((start, end)) = found else {
            self.editor_match = None;
            self.window.set_editor_find_status("No matches".into());
            return;
        };
        let mut new_text = String::with_capacity(self.editor_text.len() + replacement.len());
        new_text.push_str(&self.editor_text[..start]);
        new_text.push_str(&replacement);
        new_text.push_str(&self.editor_text[end..]);
        let new_end = start + replacement.len();
        let line = count_lines_before(&new_text, start);
        self.apply_editor_text(new_text);
        self.editor_match = None;
        self.editor_find_start = new_end;
        self.window
            .set_editor_find_status(format!("Replaced 1 of {total}").into());
        self.window
            .invoke_text_select(start as i32, new_end as i32, line as i32);
    }

    fn editor_replace_all(&mut self) {
        if self.screen != 3 || self.editor_read_only {
            return;
        }
        self.sync_editor_text();
        let query = self.window.get_editor_find_query().to_string();
        let replacement = self.window.get_editor_replace_query().to_string();
        if query.is_empty() {
            self.window
                .set_editor_find_status("Enter text to find".into());
            return;
        }
        let (new_text, count) = replace_all_text(&self.editor_text, &query, &replacement);
        if count == 0 {
            self.editor_match = None;
            self.window.set_editor_find_status("No matches".into());
            return;
        }
        self.apply_editor_text(new_text);
        self.editor_match = None;
        self.editor_find_start = 0;
        let noun = if count == 1 { "match" } else { "matches" };
        self.window
            .set_editor_find_status(format!("Replaced {count} {noun}").into());
    }

    fn apply_editor_text(&mut self, text: String) {
        self.editor_text = text.clone();
        self.window.set_editor_text(text.into());
        self.update_editor_stats();
    }

    fn viewer_edit(&mut self) {
        self.window.set_viewer_menu_open(false);
        if self.screen != 2 {
            return;
        }
        let read_only = self.viewer_read_only;
        let Some(entry) = self.viewer_entry.clone() else {
            return;
        };
        self.editor_open_entry(&entry, 2, read_only);
    }

    fn toast(&mut self, message: impl Into<SharedString>) {
        self.window.set_toast_text(message.into());
        self.window.set_toast_visible(true);
    }

    // ------------------------------------------------------- loading indicator

    /// Registers a long-running action. The top bar stays hidden until the
    /// action has been active for at least 500 ms.
    fn begin_loading(&mut self, key: &'static str) {
        let first = match self.loading_active.lock() {
            Ok(mut active) => {
                active.insert(key);
                active.len() == 1
            }
            Err(_) => false,
        };
        if first {
            self.loading_started = Some(Instant::now());
        }
        if !self.loading_timer_running {
            let Some(weak) = self.self_ref.clone() else {
                return;
            };
            self.loading_timer_running = true;
            self.loading_timer.start(
                slint::TimerMode::Repeated,
                Duration::from_millis(16),
                move || {
                    if let Some(state) = weak.upgrade() {
                        state.borrow_mut().poll_loading();
                    }
                },
            );
        }
    }

    /// Marks an action finished from the UI thread.
    fn end_loading(&mut self, key: &'static str) {
        let empty = match self.loading_active.lock() {
            Ok(mut active) => {
                active.remove(key);
                active.is_empty()
            }
            Err(_) => true,
        };
        if empty {
            self.stop_loading_indicator();
        }
    }

    fn hide_loading_indicator(&mut self) {
        if self.loading_visible {
            self.loading_visible = false;
            self.window.set_loading_visible(false);
        }
    }

    /// Stops the timer and hides the bar immediately once nothing is active.
    fn stop_loading_indicator(&mut self) {
        self.loading_timer.stop();
        self.loading_timer_running = false;
        self.loading_started = None;
        self.hide_loading_indicator();
    }

    fn poll_loading(&mut self) {
        let empty = self
            .loading_active
            .lock()
            .map(|active| active.is_empty())
            .unwrap_or(true);
        if empty {
            self.stop_loading_indicator();
            return;
        }
        // The home screen never shows the global loading bar. Background
        // home scans are intentionally not tracked as loading actions.
        if self.screen == 0 {
            self.hide_loading_indicator();
            return;
        }
        if self.loading_visible {
            return;
        }
        let started = *self.loading_started.get_or_insert_with(Instant::now);
        if started.elapsed() >= LOADING_DELAY {
            self.loading_visible = true;
            self.window.set_loading_bar_shift(false);
            self.window.set_loading_visible(true);
        }
    }

    /// Handles the hardware back key. Returns true when the event was consumed.
    fn handle_back(&mut self) -> bool {
        if self.window.get_editor_save_as_open() {
            self.editor_cancel_save_as();
            return true;
        }
        if self.window.get_editor_overwrite_open() {
            self.editor_cancel_overwrite();
            return true;
        }
        if self.window.get_editor_discard_open() {
            self.editor_cancel_discard();
            return true;
        }
        if self.window.get_editor_menu_open() {
            self.window.set_editor_menu_open(false);
            return true;
        }
        if self.screen == 3 && self.window.get_editor_find_open() {
            self.editor_close_find();
            return true;
        }
        if self.window.get_conflict_open() {
            self.cancel_conflict();
            return true;
        }
        if self.window.get_compressor_start_confirm_open() {
            self.compressor_start_cancel();
            return true;
        }
        if self.window.get_compressor_confirm_open() {
            self.compressor_advanced_cancel();
            return true;
        }
        if self.window.get_rename_open() {
            self.window.set_rename_open(false);
            self.window.set_rename_error("".into());
            return true;
        }
        if self.window.get_new_folder_open() {
            self.window.set_new_folder_open(false);
            self.window.set_new_folder_error("".into());
            return true;
        }
        if self.window.get_delete_open() {
            self.window.set_delete_open(false);
            self.delete_targets.clear();
            self.delete_trash_ids.clear();
            self.delete_permanent = false;
            return true;
        }
        if self.screen == 1 && self.selection_mode {
            self.exit_selection_mode();
            return true;
        }
        if self.window.get_viewer_menu_open() {
            self.window.set_viewer_menu_open(false);
            return true;
        }
        if self.window.get_recent_menu_open() {
            self.window.set_recent_menu_open(false);
            self.window.set_recent_menu_path("".into());
            self.window.set_recent_menu_name("".into());
            return true;
        }
        if self.window.get_all_bookmarks_open() {
            self.window.set_all_bookmarks_open(false);
            return true;
        }
        if self.window.get_bookmark_delete_open() {
            self.window.set_bookmark_delete_open(false);
            self.window.set_bookmark_menu_path("".into());
            self.window.set_bookmark_menu_name("".into());
            return true;
        }
        if self.window.get_bookmark_menu_open() {
            self.window.set_bookmark_menu_open(false);
            return true;
        }
        if self.window.get_action_sheet_open() {
            self.close_action_sheet();
            return true;
        }
        if self.window.get_browser_menu_open() {
            self.window.set_browser_menu_open(false);
            return true;
        }
        if self.window.get_bookmark_panel_open() {
            self.window.set_bookmark_panel_open(false);
            return true;
        }
        if self.window.get_quick_create_open() {
            self.window.set_quick_create_open(false);
            self.window.set_quick_create_value("".into());
            self.window.set_quick_create_error("".into());
            return true;
        }
        if self.window.get_search_open() {
            self.window.set_search_open(false);
            self.search.clear();
            self.search_content.clear();
            self.window.set_search_query("".into());
            self.window.set_search_content_query("".into());
            self.start_filter_task();
            return true;
        }
        if self.window.get_sidebar_open() {
            self.window.set_sidebar_open(false);
            return true;
        }
        match self.screen {
            4 => {
                self.music_back();
                true
            }
            3 => {
                self.editor_back();
                true
            }
            2 => {
                self.viewer_back();
                true
            }
            1 => {
                self.browser_back_or_home();
                true
            }
            5 => {
                self.go_home();
                true
            }
            6 => {
                self.go_home();
                true
            }
            7 => {
                self.go_home();
                true
            }
            8 => {
                self.tools_back();
                true
            }
            9 => {
                self.picker_back();
                true
            }
            10 => {
                self.compressor_back();
                true
            }
            11 => {
                self.compressor_home_back();
                true
            }
            _ => false,
        }
    }
}

/// Walks subfolders for recursive search. Runs on a background thread for view
/// updates so a huge tree never blocks the UI.
fn collect_recursive_entries(dir: &Path, sort: SortKey, show_hidden: bool) -> Vec<FileEntry> {
    const MAX_SEARCH_ENTRIES: usize = 5000;
    let mut result: Vec<FileEntry> = Vec::new();
    let mut stack: Vec<PathBuf> = vec![dir.to_path_buf()];
    while let Some(current) = stack.pop() {
        if result.len() >= MAX_SEARCH_ENTRIES {
            break;
        }
        let Ok(entries) = files::list_dir(&current, sort) else {
            continue;
        };
        for entry in entries.into_iter().rev() {
            if result.len() >= MAX_SEARCH_ENTRIES {
                break;
            }
            if !show_hidden && entry.name.starts_with('.') {
                continue;
            }
            let descend = entry.is_dir
                && !std::fs::symlink_metadata(&entry.path)
                    .map(|meta| meta.file_type().is_symlink())
                    .unwrap_or(false);
            let is_dir = entry.is_dir;
            let path = entry.path.clone();
            result.push(entry);
            if descend && is_dir {
                stack.push(path);
            }
        }
    }
    result
}

/// Applies the current search and filter settings to a folder snapshot.
fn compute_filtered(base_entries: &[FileEntry], params: &FilterParams) -> Vec<FileEntry> {
    let recursive_entries = if params.recursive_search {
        Some(collect_recursive_entries(
            &params.current_dir,
            params.sort,
            params.show_hidden,
        ))
    } else {
        None
    };
    let entries: &[FileEntry] = recursive_entries
        .as_deref()
        .unwrap_or(base_entries);
    let mut filtered: Vec<FileEntry> = Vec::new();
    let mut content_checked = 0usize;
    const MAX_CONTENT_SEARCH_FILES: usize = 2000;
    for entry in entries {
        if !params.show_hidden && entry.name.starts_with('.') {
            continue;
        }
        if !params.query.is_empty() && !entry.name.to_lowercase().contains(&params.query) {
            continue;
        }
        if !matches_filter(entry, params.filter)
            || !matches_size_filter(entry, params.size_filter, params.size_bounds)
            || !matches_date_filter(entry, params.date_filter, params.time_bounds)
        {
            continue;
        }
        if !params.content_query.is_empty() {
            if entry.is_dir || content_checked >= MAX_CONTENT_SEARCH_FILES {
                continue;
            }
            content_checked += 1;
            let contains = if let Some(archive_path) = &params.archive_path {
                archive::entry_contains_text(
                    archive_path,
                    &archive::join_inner(&params.archive_inner, &entry.name),
                    &params.content_query,
                )
            } else {
                file_contains_text(entry, &params.content_query)
            };
            if !contains {
                continue;
            }
        }
        filtered.push(entry.clone());
    }
    if params.recursive_search {
        files::sort_entries(&mut filtered, params.sort);
    }
    filtered
}

/// Case-insensitive text search inside a file (bounded to keep searches responsive).
fn file_contains_text(entry: &FileEntry, needle: &str) -> bool {
    const MAX_CONTENT_SEARCH_BYTES: u64 = 1024 * 1024;
    match files::read_text_preview(&entry.path, MAX_CONTENT_SEARCH_BYTES) {
        Ok(preview) => preview.text.to_lowercase().contains(needle),
        Err(_) => false,
    }
}

#[derive(Clone, Copy, Debug, Default)]
struct SizeBounds {
    min: Option<u64>,
    max: Option<u64>,
}

#[derive(Clone, Copy, Debug, Default)]
struct TimeBounds {
    after: Option<u64>,
    before: Option<u64>,
}

fn now_epoch_secs() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|duration| duration.as_secs())
        .unwrap_or(0)
}

fn parse_size_number(part: &str) -> Option<u64> {
    let compact: String = part
        .chars()
        .filter(|c| !c.is_whitespace())
        .collect::<String>()
        .to_lowercase();
    if compact.is_empty() {
        return None;
    }
    let split = compact
        .find(|c: char| !(c.is_ascii_digit() || c == '.'))
        .unwrap_or(compact.len());
    let (number, unit) = compact.split_at(split);
    let value: f64 = number.parse().ok()?;
    if !value.is_finite() || value < 0.0 {
        return None;
    }
    let multiplier: f64 = match unit {
        "" | "m" | "mb" => 1024.0 * 1024.0,
        "b" => 1.0,
        "k" | "kb" => 1024.0,
        "g" | "gb" => 1024.0 * 1024.0 * 1024.0,
        "t" | "tb" => 1024.0_f64.powi(4),
        _ => return None,
    };
    let bytes = (value * multiplier).round();
    if bytes < 0.0 || bytes > u64::MAX as f64 {
        return None;
    }
    Some(bytes as u64)
}

fn parse_custom_size(text: &str) -> Option<SizeBounds> {
    let trimmed = text.trim().to_lowercase();
    if trimmed.is_empty() {
        return None;
    }
    let compact: String = trimmed.chars().filter(|c| !c.is_whitespace()).collect();
    if let Some((left, right)) = compact.split_once("..").or_else(|| compact.split_once('-')) {
        let right_value = parse_size_number(right)?;
        let left_value = parse_size_number(left).or_else(|| {
            let right_unit: String = right
                .trim_start_matches(|c: char| c.is_ascii_digit() || c == '.')
                .to_string();
            if right_unit.is_empty() {
                parse_size_number(&format!("{left}mb"))
            } else {
                parse_size_number(&format!("{left}{right_unit}"))
            }
        })?;
        let (min, max) = if left_value <= right_value {
            (left_value, right_value)
        } else {
            (right_value, left_value)
        };
        return Some(SizeBounds { min: Some(min), max: Some(max) });
    }
    if let Some(rest) = compact.strip_prefix(">=").or_else(|| compact.strip_prefix('>')) {
        return Some(SizeBounds { min: Some(parse_size_number(rest)?), max: None });
    }
    if let Some(rest) = compact.strip_prefix("<=").or_else(|| compact.strip_prefix('<')) {
        return Some(SizeBounds { min: None, max: Some(parse_size_number(rest)?) });
    }
    if let Some(rest) = compact.strip_prefix('=') {
        let value = parse_size_number(rest)?;
        return Some(SizeBounds { min: Some(value), max: Some(value) });
    }
    if let Some(rest) = compact.strip_suffix('+') {
        return Some(SizeBounds { min: Some(parse_size_number(rest)?), max: None });
    }
    Some(SizeBounds { min: Some(parse_size_number(&compact)?), max: None })
}

fn days_from_civil(year: i64, month: u32, day: u32) -> Option<i64> {
    if month == 0 || month > 12 || day == 0 {
        return None;
    }
    let leap = (year % 4 == 0 && year % 100 != 0) || year % 400 == 0;
    let days_in_month = match month {
        1 | 3 | 5 | 7 | 8 | 10 | 12 => 31,
        4 | 6 | 9 | 11 => 30,
        2 => {
            if leap {
                29
            } else {
                28
            }
        }
        _ => return None,
    };
    if day > days_in_month {
        return None;
    }
    let y = year - if month <= 2 { 1 } else { 0 };
    let era = if y >= 0 { y } else { y - 399 } / 400;
    let yoe = y - era * 400;
    let mp = month as i64 + if month > 2 { -3 } else { 9 };
    let doy = (153 * mp + 2) / 5 + day as i64 - 1;
    let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    Some(era * 146097 + doe - 719468)
}

fn parse_iso_day(text: &str) -> Option<(u64, u64)> {
    let parts: Vec<&str> = text.split('-').collect();
    if parts.len() != 3 {
        return None;
    }
    let year: i64 = parts[0].parse().ok()?;
    let month: u32 = parts[1].parse().ok()?;
    let day: u32 = parts[2].parse().ok()?;
    if year < 1970 || year > 9999 {
        return None;
    }
    let days = days_from_civil(year, month, day)?;
    if days < 0 {
        return None;
    }
    let start = (days as u64) * 86_400;
    Some((start, start + 86_399))
}

fn parse_duration_secs(text: &str) -> Option<u64> {
    if text.is_empty() {
        return None;
    }
    let split = text
        .find(|c: char| c.is_ascii_alphabetic())
        .unwrap_or(text.len());
    let (number, unit) = text.split_at(split);
    let value: f64 = number.parse().ok()?;
    if !value.is_finite() || value < 0.0 {
        return None;
    }
    let multiplier: f64 = match unit {
        "" | "d" | "day" | "days" => 86_400.0,
        "h" | "hr" | "hour" | "hours" => 3_600.0,
        "min" | "mins" | "minute" | "minutes" => 60.0,
        "s" | "sec" | "secs" | "second" | "seconds" => 1.0,
        "w" | "week" | "weeks" => 7.0 * 86_400.0,
        "mo" | "month" | "months" => 30.0 * 86_400.0,
        "y" | "yr" | "year" | "years" => 365.0 * 86_400.0,
        _ => return None,
    };
    let seconds = (value * multiplier).round();
    if seconds < 0.0 || seconds > u64::MAX as f64 {
        return None;
    }
    Some(seconds as u64)
}

fn parse_custom_time(text: &str) -> Option<TimeBounds> {
    let lower = text.trim().to_lowercase();
    if lower.is_empty() {
        return None;
    }
    let compact: String = lower.chars().filter(|c| !c.is_whitespace()).collect();
    if compact.is_empty() {
        return None;
    }
    if let Some((left, right)) = compact.split_once("..") {
        let (_, left_end) = parse_iso_day(left)?;
        let (right_start, _) = parse_iso_day(right)?;
        return Some(TimeBounds { after: Some(left_end - 86_399), before: Some(right_start + 86_399) });
    }
    let mut mode = "within";
    let mut body = compact.as_str();
    for (prefix, prefix_mode) in [
        (">=", "after"),
        (">", "after"),
        ("<=", "before"),
        ("<", "before"),
        ("olderthan", "before"),
        ("older", "before"),
        ("before", "before"),
        ("after", "after"),
        ("newerthan", "after"),
        ("newer", "after"),
        ("within", "within"),
        ("last", "within"),
    ] {
        if let Some(rest) = body.strip_prefix(prefix) {
            if !rest.is_empty() {
                mode = prefix_mode;
                body = rest;
                break;
            }
        }
    }
    if let Some((start, end)) = parse_iso_day(body) {
        return match mode {
            "after" => Some(TimeBounds { after: Some(start), before: None }),
            "before" => Some(TimeBounds { after: None, before: Some(end) }),
            _ => Some(TimeBounds { after: Some(start), before: Some(end) }),
        };
    }
    if let Some(cutoff) = parse_duration_secs(body) {
        let threshold = now_epoch_secs().saturating_sub(cutoff);
        return match mode {
            "before" => Some(TimeBounds { after: None, before: Some(threshold) }),
            _ => Some(TimeBounds { after: Some(threshold), before: None }),
        };
    }
    None
}

/// Applies the Options panel size filter to a directory entry.
fn matches_size_filter(entry: &FileEntry, filter: i32, custom: Option<SizeBounds>) -> bool {
    if filter <= 0 {
        return true;
    }
    if entry.is_dir {
        return false;
    }
    if filter == 4 {
        let Some(bounds) = custom else {
            return true;
        };
        if let Some(min) = bounds.min {
            if entry.size < min {
                return false;
            }
        }
        if let Some(max) = bounds.max {
            if entry.size > max {
                return false;
            }
        }
        return true;
    }
    const KB: u64 = 1024;
    const MB: u64 = 1024 * KB;
    match filter {
        1 => entry.size < 100 * KB,
        2 => entry.size >= 100 * KB && entry.size < 10 * MB,
        3 => entry.size >= 10 * MB,
        _ => true,
    }
}

/// Applies the Options panel time/date filter to a directory entry.
fn matches_date_filter(entry: &FileEntry, filter: i32, custom: Option<TimeBounds>) -> bool {
    if filter <= 0 {
        return true;
    }
    let Some(modified) = entry.modified else {
        return false;
    };
    if filter == 5 {
        let Some(bounds) = custom else {
            return true;
        };
        if let Some(after) = bounds.after {
            if modified < after {
                return false;
            }
        }
        if let Some(before) = bounds.before {
            if modified > before {
                return false;
            }
        }
        return true;
    }
    let age = now_epoch_secs().saturating_sub(modified);
    match filter {
        1 => age < 24 * 60 * 60,
        2 => age < 7 * 24 * 60 * 60,
        3 => age < 30 * 24 * 60 * 60,
        4 => age < 365 * 24 * 60 * 60,
        _ => true,
    }
}

/// Applies the bottom-bar file type filter to a directory entry.
fn matches_filter(entry: &FileEntry, filter: i32) -> bool {
    match filter {
        1 => entry.is_dir,
        2 => !entry.is_dir,
        3 => !entry.is_dir && files::file_kind(&entry.name, false) == "IMG",
        4 => !entry.is_dir && files::file_kind(&entry.name, false) == "VID",
        5 => !entry.is_dir && files::file_kind(&entry.name, false) == "AUD",
        6 => {
            !entry.is_dir
                && matches!(
                    files::file_kind(&entry.name, false),
                    "PDF" | "DOC" | "XLS" | "PPT" | "TXT" | "CODE" | "BOOK"
                )
        }
        _ => true,
    }
}

// ------------------------------------------------------------- thumbnails

const THUMB_MAX_SIZE: i32 = 128;

struct ThumbJob {
    path: PathBuf,
    out_path: PathBuf,
    generation: u64,
    weak: slint::Weak<AppWindow>,
    /// True when the output already exists and only needs decoding in the UI.
    cached: bool,
}

static THUMB_GENERATION: AtomicU64 = AtomicU64::new(0);
static DETAIL_GENERATION: AtomicU64 = AtomicU64::new(0);
static LIST_GENERATION: AtomicU64 = AtomicU64::new(0);
static FILTER_GENERATION: AtomicU64 = AtomicU64::new(0);
static THUMB_TX: OnceLock<mpsc::Sender<ThumbJob>> = OnceLock::new();
static THUMB_PENDING: OnceLock<Mutex<HashSet<PathBuf>>> = OnceLock::new();
static THUMB_MISSING: OnceLock<Mutex<HashSet<PathBuf>>> = OnceLock::new();
static THUMB_ROW_INDEX: OnceLock<Mutex<HashMap<PathBuf, usize>>> = OnceLock::new();

/// Invalidates queued thumbnail work when the folder listing changes.
fn bump_thumbnail_generation() {
    THUMB_GENERATION.fetch_add(1, Ordering::SeqCst);
    if let Some(pending) = THUMB_PENDING.get() {
        if let Ok(mut set) = pending.lock() {
            set.clear();
        }
    }
}

fn thumbnail_sender() -> &'static mpsc::Sender<ThumbJob> {
    THUMB_TX.get_or_init(|| {
        let (tx, rx) = mpsc::channel::<ThumbJob>();
        std::thread::spawn(move || {
            // Keep thumbnail decoding at a lower priority so scrolling stays responsive.
            #[cfg(unix)]
            unsafe {
                libc::setpriority(libc::PRIO_PROCESS, 0, 10);
            }
            while let Ok(job) = rx.recv() {
                if job.generation == THUMB_GENERATION.load(Ordering::SeqCst) {
                    let generated = job.cached
                        || platform::generate_thumbnail(&job.path, &job.out_path, THUMB_MAX_SIZE);
                    if generated {
                        let path = job.path.clone();
                        let out_path = job.out_path.clone();
                        let weak = job.weak.clone();
                        let _ = slint::invoke_from_event_loop(move || {
                            if let Some(window) = weak.upgrade() {
                                if let Ok(image) = Image::load_from_path(&out_path) {
                                    update_thumbnail_in_ui(&window, &path, image);
                                }
                            }
                        });
                    } else if let Some(missing) = THUMB_MISSING.get() {
                        if let Ok(mut set) = missing.lock() {
                            set.insert(job.out_path.clone());
                        }
                    }
                    if job.cached {
                        // Pace cached decodes so a folder with many thumbnails
                        // does not flood the UI event loop all at once.
                        std::thread::sleep(Duration::from_millis(6));
                    }
                }
                if let Some(pending) = THUMB_PENDING.get() {
                    if let Ok(mut set) = pending.lock() {
                        set.remove(&job.path);
                    }
                }
            }
        });
        tx
    })
}

/// Whether a file kind can carry its own icon, cover art or preview frame.
fn thumbnail_supported(kind: &str) -> bool {
    matches!(
        kind,
        "IMG" | "VID" | "APK" | "AUD" | "PDF" | "DOC" | "XLS" | "PPT" | "BOOK"
    )
}

/// Queues a thumbnail load/generation for an entry that carries its own
/// icon/cover. The row shows its glyph icon until the background worker posts
/// the decoded image back to the UI. Failed attempts are remembered for this
/// session so folders full of files without artwork do not retry on every
/// reload.
fn queue_thumbnail(window: &AppWindow, entry: &FileEntry) {
    let kind = files::file_kind(&entry.name, entry.is_dir);
    if !thumbnail_supported(kind) {
        return;
    }
    let out_path = platform::thumbnail_path(&entry.path, entry.modified, entry.size);
    // Check whether the cached file exists without decoding it here: decoding
    // many cached thumbnails synchronously would stall opening a large folder.
    let cached = out_path.is_file();
    if !cached {
        if let Some(missing) = THUMB_MISSING.get() {
            if let Ok(set) = missing.lock() {
                if set.contains(&out_path) {
                    return;
                }
            }
        }
    }
    let pending = THUMB_PENDING.get_or_init(|| Mutex::new(HashSet::new()));
    let inserted = pending
        .lock()
        .map(|mut set| set.insert(entry.path.clone()))
        .unwrap_or(false);
    if !inserted {
        return;
    }
    let job = ThumbJob {
        path: entry.path.clone(),
        out_path,
        generation: THUMB_GENERATION.load(Ordering::SeqCst),
        weak: window.as_weak(),
        cached,
    };
    if thumbnail_sender().send(job).is_err() {
        if let Ok(mut set) = pending.lock() {
            set.remove(&entry.path);
        }
    }
}

/// Rebuilds the two-column grid row model from the flat entry model.
fn sync_grid_rows_from_window(window: &AppWindow) {
    let model = window.get_entries();
    let count = model.row_count();
    let mut rows: Vec<GridRow> = Vec::with_capacity((count + 1) / 2);
    let mut index = 0usize;
    while index < count {
        let Some(left) = model.row_data(index) else {
            index += 1;
            continue;
        };
        let has_right = index + 1 < count;
        let right = if has_right {
            model.row_data(index + 1).unwrap_or_else(|| left.clone())
        } else {
            left.clone()
        };
        rows.push(GridRow {
            left,
            right,
            has_right,
            left_index: index as i32,
            right_index: (index + 1) as i32,
        });
        index += 2;
    }
    window.set_grid_rows(ModelRc::new(VecModel::from(rows)));
}

/// Applies a finished thumbnail to the matching list row and open action sheet.
fn update_thumbnail_in_ui(window: &AppWindow, path: &Path, image: Image) {
    let path_text = path.to_string_lossy();
    let index = THUMB_ROW_INDEX
        .get()
        .and_then(|map| map.lock().ok()?.get(path).copied());
    if let Some(index) = index {
        let model = window.get_entries();
        if let Some(mut item) = model.row_data(index) {
            if item.path.as_str() == path_text.as_ref() && !item.has_thumb {
                item.has_thumb = true;
                item.thumbnail = image.clone();
                model.set_row_data(index, item);
            }
        }
    }
    sync_grid_rows_from_window(window);
    if window.get_selected_path().as_str() == path_text.as_ref() {
        window.set_selected_has_thumb(true);
        window.set_selected_thumbnail(image);
    }
}

/// Formats a folder's contents summary for the selected-item card and details.
fn format_folder_summary(summary: &files::FolderSummary) -> String {
    if summary.folders == 0 && summary.files == 0 {
        return "Empty folder".to_string();
    }
    let mut parts: Vec<String> = Vec::new();
    if summary.folders > 0 {
        let label = if summary.folders == 1 { "folder" } else { "folders" };
        parts.push(format!("{} {label}", summary.folders));
    }
    if summary.files > 0 {
        let label = if summary.files == 1 { "file" } else { "files" };
        parts.push(format!("{} {label}", summary.files));
    }
    if summary.total_size > 0 {
        let approx = if summary.complete { "" } else { "~" };
        parts.push(format!("{approx}{}", files::format_size(summary.total_size)));
    }
    parts.join(" · ")
}

fn file_entry_from_path(path: &Path) -> Option<FileEntry> {
    let meta = std::fs::metadata(path).ok()?;
    if !meta.is_file() {
        return None;
    }
    let name = path.file_name()?.to_string_lossy().into_owned();
    let modified = meta
        .modified()
        .ok()
        .and_then(|time| time.duration_since(UNIX_EPOCH).ok())
        .map(|duration| duration.as_secs());
    Some(FileEntry {
        name,
        path: path.to_path_buf(),
        is_dir: false,
        size: meta.len(),
        modified,
    })
}

fn suggested_untitled_file(dir: &Path) -> String {
    let base = "untitled.txt";
    if std::fs::symlink_metadata(dir.join(base)).is_err() {
        return base.to_string();
    }
    for n in 2..10_000 {
        let candidate = format!("untitled ({n}).txt");
        if std::fs::symlink_metadata(dir.join(&candidate)).is_err() {
            return candidate;
        }
    }
    base.to_string()
}

fn editor_stats_text(text: &str) -> String {
    let lines = text.matches('\n').count() + 1;
    let words = text.split_whitespace().count();
    let chars = text.chars().count();
    let line_noun = if lines == 1 { "line" } else { "lines" };
    let word_noun = if words == 1 { "word" } else { "words" };
    let char_noun = if chars == 1 { "char" } else { "chars" };
    format!("{lines} {line_noun} · {words} {word_noun} · {chars} {char_noun}")
}

fn count_lines_before(text: &str, byte_offset: usize) -> usize {
    let end = byte_offset.min(text.len());
    text.as_bytes()[..end].iter().filter(|&&b| b == b'\n').count()
}

fn ascii_case_eq(a: &str, b: &str) -> bool {
    a.to_ascii_lowercase() == b.to_ascii_lowercase()
}

fn find_text_forward(text: &str, query: &str, from: usize) -> Option<(usize, usize)> {
    if query.is_empty() {
        return None;
    }
    let hay = text.to_ascii_lowercase();
    let needle = query.to_ascii_lowercase();
    let mut start = from.min(text.len());
    while start < text.len() && !text.is_char_boundary(start) {
        start += 1;
    }
    hay.get(start..)?.find(&needle).map(|rel| {
        let start = start + rel;
        (start, start + needle.len())
    })
}

fn find_text_backward(text: &str, query: &str, from: usize) -> Option<(usize, usize)> {
    if query.is_empty() {
        return None;
    }
    let hay = text.to_ascii_lowercase();
    let needle = query.to_ascii_lowercase();
    let mut end = from.min(text.len());
    while end > 0 && !text.is_char_boundary(end) {
        end -= 1;
    }
    hay.get(..end)?
        .rfind(&needle)
        .map(|start| (start, start + needle.len()))
}

fn count_text_matches(text: &str, query: &str) -> usize {
    if query.is_empty() {
        return 0;
    }
    let hay = text.to_ascii_lowercase();
    let needle = query.to_ascii_lowercase();
    let mut count = 0;
    let mut pos = 0;
    while pos < hay.len() {
        let Some(rel) = hay[pos..].find(&needle) else {
            break;
        };
        let start = pos + rel;
        count += 1;
        pos = start + needle.len();
    }
    count
}

fn replace_all_text(text: &str, query: &str, replacement: &str) -> (String, usize) {
    if query.is_empty() {
        return (text.to_string(), 0);
    }
    let hay = text.to_ascii_lowercase();
    let needle = query.to_ascii_lowercase();
    let mut result = String::with_capacity(text.len());
    let mut last = 0;
    let mut search = 0;
    let mut count = 0;
    while search < hay.len() {
        let Some(rel) = hay[search..].find(&needle) else {
            break;
        };
        let start = search + rel;
        let end = start + needle.len();
        result.push_str(&text[last..start]);
        result.push_str(replacement);
        last = end;
        search = end;
        count += 1;
    }
    result.push_str(&text[last..]);
    (result, count)
}

/// Builds the immediate subtitle shown on the action sheet card. Image
/// Builds the immediate subtitle shown on the action sheet card. Image
/// dimensions and recursive folder summaries are filled in asynchronously.
fn entry_card_subtitle(entry: &FileEntry) -> String {
    if entry.is_dir {
        return "Folder".to_string();
    }
    format!("{} · {}", files::file_description(&entry.name), files::format_size(entry.size))
}

/// Maps a file kind to its list icon path and accent color.
fn format_audio_time(ms: i32) -> String {
    let total = (ms.max(0) / 1000) as u64;
    let hours = total / 3600;
    let minutes = (total % 3600) / 60;
    let seconds = total % 60;
    if hours > 0 {
        format!("{hours}:{minutes:02}:{seconds:02}")
    } else {
        format!("{minutes}:{seconds:02}")
    }
}

fn file_visual(kind: &str) -> (&'static str, slint::Color) {
    const FOLDER: &str = "M 3 7 C 3 5.9 3.9 5 5 5 L 9.5 5 L 11.5 7.5 L 19 7.5 C 20.1 7.5 21 8.4 21 9.5 L 21 18 C 21 19.1 20.1 20 19 20 L 5 20 C 3.9 20 3 19.1 3 18 Z";
    const IMAGE: &str = "M 4 5 L 20 5 L 20 19 L 4 19 Z M 4.5 16.5 L 9.5 11.5 L 13 15 L 15.5 12.5 L 19.5 16.5 M 16 7.5 A 1.5 1.5 0 1 1 16 10.5 A 1.5 1.5 0 1 1 16 7.5 Z";
    const VIDEO: &str = "M 4 7 C 4 6.2 4.7 5.5 5.5 5.5 L 14 5.5 C 14.8 5.5 15.5 6.2 15.5 7 L 15.5 17 C 15.5 17.8 14.8 18.5 14 18.5 L 5.5 18.5 C 4.7 18.5 4 17.8 4 17 Z M 15.5 10.5 L 20 8 L 20 16 L 15.5 13.5 Z";
    const AUDIO: &str = "M 9 18 V 6 L 19 4 V 16 M 9 18 A 2.5 2.5 0 1 1 4 18 A 2.5 2.5 0 1 1 9 18 M 19 16 A 2.5 2.5 0 1 1 14 16 A 2.5 2.5 0 1 1 19 16";
    const DOCUMENT: &str = "M 6 3 L 14 3 L 19 8 L 19 21 L 6 21 Z M 14 3 L 14 8 L 19 8 M 9 13 L 16 13 M 9 17 L 15 17";
    const TEXT: &str = "M 6 3 L 14 3 L 19 8 L 19 21 L 6 21 Z M 14 3 L 14 8 L 19 8 M 9 12 L 16 12 M 9 15.5 L 16 15.5 M 9 19 L 13 19";
    const SPREADSHEET: &str = "M 4 5 L 20 5 L 20 19 L 4 19 Z M 4 10 L 20 10 M 4 14.5 L 20 14.5 M 9.5 5 L 9.5 19 M 15 5 L 15 19";
    const PRESENTATION: &str = "M 4 5 L 20 5 L 20 17 L 4 17 Z M 12 17 L 12 20 M 8 20 L 16 20 M 7.5 13.5 L 10.5 10.5 L 13 12.5 L 16.5 8.5";
    const CODE: &str = "M 9 7 L 4 12 L 9 17 M 15 7 L 20 12 L 15 17 M 13.5 5 L 10.5 19";
    const ARCHIVE: &str = "M 4 8 L 12 4 L 20 8 L 20 18 L 12 22 L 4 18 Z M 4 8 L 12 11.5 L 20 8 M 12 11.5 L 12 22";
    const MINECRAFT: &str = "M 12 3 L 20 7.5 L 20 16.5 L 12 21 L 4 16.5 L 4 7.5 Z M 12 3 L 12 12 M 4 7.5 L 12 12 L 20 7.5";
    const ANDROID_APP: &str = "M 5 11 C 5 8.8 6.8 7 9 7 L 15 7 C 17.2 7 19 8.8 19 11 L 19 18 C 19 19.1 18.1 20 17 20 L 7 20 C 5.9 20 5 19.1 5 18 Z M 7.5 4.5 L 9 6.5 M 16.5 4.5 L 15 6.5 M 9 12.5 L 9 13.5 M 15 12.5 L 15 13.5";
    const BOOK: &str = "M 12 6 C 10 4.5 7.5 4 4.5 4.5 L 4.5 18.5 C 7.5 18 10 18.5 12 20 C 14 18.5 16.5 18 19.5 18.5 L 19.5 4.5 C 16.5 4 14 4.5 12 6 Z M 12 6 L 12 20";
    const FONT: &str = "M 5 20 L 11 4 L 13 4 L 19 20 M 7.5 14 L 16.5 14 M 4 20 L 8 20 M 16 20 L 20 20";
    const GENERIC: &str = "M 6 3 L 14 3 L 19 8 L 19 21 L 6 21 Z M 14 3 L 14 8 L 19 8 M 9 13 L 16 13 M 9 17 L 14 17";

    let color = |r, g, b| slint::Color::from_rgb_u8(r, g, b);
    match kind {
        "DIR" => (FOLDER, color(255, 200, 87)),
        "IMG" => (IMAGE, color(77, 163, 255)),
        "VID" => (VIDEO, color(176, 124, 255)),
        "AUD" => (AUDIO, color(255, 179, 71)),
        "PDF" => (DOCUMENT, color(255, 111, 111)),
        "DOC" => (DOCUMENT, color(107, 182, 255)),
        "XLS" => (SPREADSHEET, color(79, 209, 139)),
        "PPT" => (PRESENTATION, color(255, 158, 100)),
        "TXT" => (TEXT, color(100, 216, 203)),
        "CODE" => (CODE, color(126, 186, 255)),
        "ZIP" => (ARCHIVE, color(214, 178, 107)),
        "MC" => (MINECRAFT, color(101, 195, 79)),
        "APK" => (ANDROID_APP, color(61, 220, 132)),
        "BOOK" => (BOOK, color(240, 168, 104)),
        "FONT" => (FONT, color(196, 154, 255)),
        _ => (GENERIC, color(160, 168, 180)),
    }
}

/// Marks a background loading key as finished. The UI-thread poll timer notices
/// the empty set on its next tick and stops/hides the indicator.
fn mark_loading_done(active: &Arc<Mutex<HashSet<&'static str>>>, key: &'static str) {
    if let Ok(mut active) = active.lock() {
        active.remove(key);
    }
}

fn apply_category_sizes(window: &AppWindow, sizes: files::CategorySizes, used_ratio: f32) {
    window.set_image_size_text(files::format_size(sizes.images).into());
    window.set_video_size_text(files::format_size(sizes.videos).into());
    window.set_audio_size_text(files::format_size(sizes.audio).into());
    window.set_files_size_text(files::format_size(sizes.files).into());

    let used = used_ratio.clamp(0.0, 1.0) as f64;
    let total = sizes.total();
    let mut start = 0.0_f64;

    // Category segments together occupy the used fraction of the ring, split in
    // proportion to each category's size.
    if total > 0 && used > 0.0 {
        let total = total as f64;
        let mut segment = |value: u64| -> String {
            let span = value as f64 / total * used;
            let path = ring_arc_commands(start, start + span);
            start += span;
            path
        };
        window.set_ring_images_commands(segment(sizes.images).into());
        window.set_ring_videos_commands(segment(sizes.videos).into());
        window.set_ring_audio_commands(segment(sizes.audio).into());
        window.set_ring_files_commands(segment(sizes.files).into());
    } else {
        window.set_ring_images_commands("".into());
        window.set_ring_videos_commands("".into());
        window.set_ring_audio_commands("".into());
        window.set_ring_files_commands("".into());
    }

    // Remaining part of the ring is empty/free space. When no categories have
    // been scanned yet, draw the free fraction directly.
    let free_start = if total > 0 { start } else { used };
    window.set_ring_free_commands(ring_arc_commands(free_start, 1.0).into());
}

/// 0 = green (plenty free), 1 = yellow (getting full), 2 = red (almost full).
fn storage_level(ratio: f32) -> i32 {
    if ratio < 0.70 {
        0
    } else if ratio < 0.90 {
        1
    } else {
        2
    }
}

/// SVG path for a circular arc in a 100x100 viewbox, starting at the top and
/// moving clockwise from `start` to `end` (fractions of a full turn).
fn ring_arc_commands(start: f64, end: f64) -> String {
    let start = start.clamp(0.0, 1.0);
    let end = end.clamp(start, 1.0);
    let span = end - start;
    if span <= 0.0005 {
        return String::new();
    }
    let point = |fraction: f64| -> (f64, f64) {
        let angle = fraction * std::f64::consts::TAU;
        (
            50.0 + 40.0 * angle.sin(),
            50.0 - 40.0 * angle.cos(),
        )
    };
    if span >= 0.9995 {
        return "M 50 10 A 40 40 0 1 1 50 90 A 40 40 0 1 1 50 10".to_string();
    }
    let (sx, sy) = point(start);
    let (ex, ey) = point(end);
    let large_arc = if span > 0.5 { 1 } else { 0 };
    format!("M {sx:.2} {sy:.2} A 40 40 0 {large_arc} 1 {ex:.2} {ey:.2}")
}

#[derive(Default)]
struct ImageBatchStats {
    compressed: usize,
    failed: usize,
    before_total: u64,
    after_total: u64,
    first_error: Option<String>,
    processed: usize,
}

/// Compresses one image or every matching image in a folder, updating shared
/// progress state for the UI thread. Runs on worker threads.
#[allow(clippy::too_many_arguments)]
fn run_image_compression(
    source: PathBuf,
    folder_mode: bool,
    format_choice: i32,
    quality: i32,
    max_dim: i32,
    replace: bool,
    recursive: bool,
    type_filter: i32,
    workers: usize,
    target_bytes: u64,
    cancel: &AtomicBool,
    progress: &Arc<Mutex<OpProgress>>,
) -> Result<String, String> {
    let mut images = if folder_mode {
        files::collect_images(&source, recursive, 20_000)
    } else {
        vec![source]
    };
    if type_filter != 0 {
        images.retain(|path| {
            path.file_name()
                .map(|name| {
                    files::image_matches_type_filter(&name.to_string_lossy(), type_filter)
                })
                .unwrap_or(false)
        });
    }
    if images.is_empty() {
        return Err(if type_filter != 0 {
            "No matching images found to compress".to_string()
        } else {
            "No images found to compress".to_string()
        });
    }
    let total = images.len();
    let worker_count = workers.max(1).min(total);
    if let Ok(mut p) = progress.lock() {
        p.title = if folder_mode {
            "Compressing images".to_string()
        } else {
            "Compressing image".to_string()
        };
        p.detail = if worker_count > 1 {
            format!("Preparing {total} images · {worker_count} parallel workers…")
        } else {
            format!("Preparing {total} {}…", if total == 1 { "image" } else { "images" })
        };
        p.fraction = 0.0;
    }

    let stats = Mutex::new(ImageBatchStats::default());
    let reserved: Mutex<HashSet<PathBuf>> = Mutex::new(HashSet::new());
    let next_index = AtomicUsize::new(0);
    let cancelled = AtomicBool::new(false);

    std::thread::scope(|scope| {
        for _ in 0..worker_count {
            let stats = &stats;
            let reserved = &reserved;
            let next_index = &next_index;
            let cancelled = &cancelled;
            let images = &images;
            scope.spawn(move || loop {
                if cancel.load(Ordering::SeqCst) {
                    cancelled.store(true, Ordering::SeqCst);
                    break;
                }
                let index = next_index.fetch_add(1, Ordering::SeqCst);
                if index >= total {
                    break;
                }
                let path = &images[index];
                let name = path
                    .file_name()
                    .map(|n| n.to_string_lossy().into_owned())
                    .unwrap_or_else(|| "image".to_string());
                if let Ok(mut p) = progress.lock() {
                    let done = stats.lock().map(|s| s.processed).unwrap_or(0);
                    p.detail = if worker_count > 1 {
                        format!("{name} · {done} of {total} done · {worker_count} workers")
                    } else {
                        format!("{name} · {} of {total}", done + 1)
                    };
                }

                let before = std::fs::metadata(path).map(|m| m.len()).unwrap_or(0);
                let (mut target, replaces, code) =
                    files::image_output_plan(path, format_choice, replace);
                if !replaces {
                    // Avoid two source images (for example photo.jpg and photo.png)
                    // writing the same compressed output path within one batch.
                    if let Ok(mut guard) = reserved.lock() {
                        while guard.contains(&target) {
                            let parent =
                                target.parent().map(Path::to_path_buf).unwrap_or_default();
                            let stem = target
                                .file_stem()
                                .map(|s| s.to_string_lossy().into_owned())
                                .unwrap_or_else(|| "image".to_string());
                            let ext = target
                                .extension()
                                .map(|e| e.to_string_lossy().into_owned())
                                .unwrap_or_else(|| "jpg".to_string());
                            target = files::unique_path(&parent, &format!("{stem}_1.{ext}"), false);
                        }
                        guard.insert(target.clone());
                    }
                }

                let mut succeeded = false;
                let mut error = None;
                match platform::compress_image(
                    path,
                    &target,
                    code,
                    quality,
                    max_dim,
                    target_bytes,
                ) {
                    Ok(()) => {
                        if replaces {
                            match std::fs::rename(&target, path) {
                                Ok(()) => succeeded = true,
                                Err(err) => {
                                    let _ = std::fs::remove_file(&target);
                                    error = Some(format!("Couldn't replace original: {err}"));
                                }
                            }
                        } else {
                            succeeded = true;
                        }
                    }
                    Err(err) => {
                        if replaces {
                            let _ = std::fs::remove_file(&target);
                        }
                        error = Some(err);
                    }
                }

                let (processed, fraction) = {
                    let mut s = match stats.lock() {
                        Ok(guard) => guard,
                        Err(poisoned) => poisoned.into_inner(),
                    };
                    if succeeded {
                        s.compressed += 1;
                        s.before_total = s.before_total.saturating_add(before);
                        let output_path = if replaces { path.as_path() } else { target.as_path() };
                        let after =
                            std::fs::metadata(output_path).map(|m| m.len()).unwrap_or(0);
                        s.after_total = s.after_total.saturating_add(after);
                    } else {
                        s.failed += 1;
                        if s.first_error.is_none() {
                            s.first_error = error;
                        }
                    }
                    s.processed += 1;
                    (s.processed, s.processed as f32 / total as f32)
                };
                if let Ok(mut p) = progress.lock() {
                    p.fraction = fraction;
                    p.detail = if worker_count > 1 {
                        format!(
                            "{name} · {processed} of {total} · {worker_count} workers"
                        )
                    } else {
                        format!("{name} · {processed} of {total}")
                    };
                }
            });
        }
    });

    let stats = match stats.into_inner() {
        Ok(stats) => stats,
        Err(poisoned) => poisoned.into_inner(),
    };
    if cancelled.load(Ordering::SeqCst) {
        return Ok(format!(
            "Cancelled after compressing {} of {total} images",
            stats.compressed
        ));
    }

    if stats.failed == total {
        return Err(match stats.first_error {
            Some(err) => format!("Couldn't compress image: {err}"),
            None => "Couldn't compress images".to_string(),
        });
    }

    let saved = stats.before_total.saturating_sub(stats.after_total);
    let percent = if stats.before_total > 0 {
        (saved as f64 / stats.before_total as f64 * 100.0).round() as u64
    } else {
        0
    };
    let noun = if stats.compressed == 1 { "image" } else { "images" };
    let mut summary = format!(
        "Compressed {} {noun} · {} → {} ({}% smaller)",
        stats.compressed,
        files::format_size(stats.before_total),
        files::format_size(stats.after_total),
        percent
    );
    if worker_count > 1 {
        summary.push_str(&format!(" · {worker_count} workers"));
    }
    if stats.failed > 0 {
        summary.push_str(&format!(" · {} failed", stats.failed));
    }
    Ok(summary)
}

fn wire_callbacks(window: &AppWindow, state: &SharedState) {
    macro_rules! on_arg {
        ($setter:ident, $method:ident, $ty:ty) => {{
            let state = state.clone();
            window.$setter(move |value: $ty| {
                state.borrow_mut().$method(value);
            });
        }};
    }
    macro_rules! on_str {
        ($setter:ident, $method:ident) => {{
            let state = state.clone();
            window.$setter(move |value: SharedString| {
                state.borrow_mut().$method(value.to_string());
            });
        }};
    }

    let s = state.clone();
    window.on_open_sidebar(move || s.borrow_mut().window.set_sidebar_open(true));
    let s = state.clone();
    window.on_close_sidebar(move || s.borrow_mut().window.set_sidebar_open(false));
    let s = state.clone();
    window.on_nav_home(move || s.borrow_mut().go_home());
    let s = state.clone();
    window.on_nav_all_files(move || s.borrow_mut().open_browser(false));
    let s = state.clone();
    window.on_nav_downloads(move || s.borrow_mut().open_browser(true));
    let s = state.clone();
    window.on_nav_tools(move || s.borrow_mut().go_tools());
    let s = state.clone();
    window.on_nav_about(move || s.borrow_mut().go_about());
    let s = state.clone();
    window.on_nav_root(move || s.borrow_mut().open_root_folder());
    let s = state.clone();
    window.on_nav_android(move || s.borrow_mut().open_android_folder());
    let s = state.clone();
    window.on_read_only_blocked(move || {
        s.borrow_mut().block_if_read_only();
    });
    let s = state.clone();
    window.on_browser_home(move || s.borrow_mut().browser_home());
    let s = state.clone();
    window.on_browser_back(move || s.borrow_mut().browser_back());
    let s = state.clone();
    window.on_browser_forward(move || s.borrow_mut().browser_forward());
    on_arg!(on_entry_clicked, entry_clicked, i32);
    on_arg!(on_entry_menu, entry_menu, i32);
    let s = state.clone();
    window.on_close_action_sheet(move || s.borrow_mut().close_action_sheet());
    let s = state.clone();
    window.on_action_open(move || s.borrow_mut().action_open());
    let s = state.clone();
    window.on_action_open_with(move || s.borrow_mut().action_open_with());
    let s = state.clone();
    window.on_action_open_in_minecraft(move || {
        s.borrow_mut().action_open_in_minecraft()
    });
    let s = state.clone();
    window.on_action_bookmark(move || s.borrow_mut().action_bookmark());
    let s = state.clone();
    window.on_toggle_bookmark(move || s.borrow_mut().toggle_bookmark());
    let s = state.clone();
    window.on_open_bookmark(move |path| s.borrow_mut().open_bookmark(path.to_string()));
    let s = state.clone();
    window.on_remove_bookmark(move |path| s.borrow_mut().remove_bookmark(path.to_string()));
    let s = state.clone();
    window.on_open_recent(move |path| s.borrow_mut().open_recent(path.to_string()));
    let s = state.clone();
    window.on_open_recent_location(move |path| {
        s.borrow_mut().open_recent_location(path.to_string());
    });
    let s = state.clone();
    window.on_share_recent(move |path| s.borrow_mut().share_recent(path.to_string()));
    let s = state.clone();
    window.on_rename_recent(move |path| s.borrow_mut().rename_recent(path.to_string()));
    let s = state.clone();
    window.on_delete_recent(move |path| s.borrow_mut().delete_recent(path.to_string()));
    let s = state.clone();
    window.on_action_share(move || s.borrow_mut().action_share());
    let s = state.clone();
    window.on_action_rename(move || s.borrow_mut().action_rename());
    let s = state.clone();
    window.on_action_delete(move || s.borrow_mut().action_delete());
    let s = state.clone();
    window.on_action_select(move || s.borrow_mut().action_select());
    let s = state.clone();
    window.on_action_copy_path(move || s.borrow_mut().action_copy_path());
    let s = state.clone();
    window.on_action_copy_name(move || s.borrow_mut().action_copy_name());
    let s = state.clone();
    window.on_action_move_to(move || s.borrow_mut().picker_open_mode(0));
    let s = state.clone();
    window.on_action_extract_to(move || s.borrow_mut().picker_open_mode(1));
    let s = state.clone();
    window.on_action_compress_to(move || s.borrow_mut().picker_open_mode(2));
    let s = state.clone();
    window.on_picker_back(move || s.borrow_mut().picker_back());
    on_str!(on_picker_open, picker_open_dir);
    let s = state.clone();
    window.on_picker_choose(move || s.borrow_mut().picker_choose());
    let s = state.clone();
    window.on_picker_cancel(move || s.borrow_mut().picker_cancel());
    let s = state.clone();
    window.on_action_copy(move || s.borrow_mut().action_copy());
    let s = state.clone();
    window.on_action_cut(move || s.borrow_mut().action_cut());
    let s = state.clone();
    window.on_action_duplicate(move || s.borrow_mut().action_duplicate());
    let s = state.clone();
    window.on_action_compress(move || s.borrow_mut().action_compress());
    let s = state.clone();
    window.on_action_compress_image(move || s.borrow_mut().action_compress_image());
    let s = state.clone();
    window.on_compressor_home_back(move || s.borrow_mut().compressor_home_back());
    let s = state.clone();
    window.on_compressor_pick_single(move || s.borrow_mut().compressor_pick_single());
    let s = state.clone();
    window.on_compressor_open_batch(move || s.borrow_mut().compressor_open_batch());
    let s = state.clone();
    window.on_compressor_back(move || s.borrow_mut().compressor_back());
    let s = state.clone();
    window.on_compressor_start(move || s.borrow_mut().compressor_start());
    let s = state.clone();
    window.on_compressor_advanced_request(move || {
        s.borrow_mut().compressor_advanced_request()
    });
    let s = state.clone();
    window.on_compressor_advanced_confirm(move || {
        s.borrow_mut().compressor_advanced_confirm()
    });
    let s = state.clone();
    window.on_compressor_advanced_cancel(move || {
        s.borrow_mut().compressor_advanced_cancel()
    });
    let s = state.clone();
    window.on_compressor_workers_edited(move |value: SharedString| {
        s.borrow_mut().compressor_workers_edited(value.to_string())
    });
    let s = state.clone();
    window.on_compressor_start_confirm(move || {
        s.borrow_mut().compressor_start_confirmed()
    });
    let s = state.clone();
    window.on_compressor_start_cancel(move || s.borrow_mut().compressor_start_cancel());
    let s = state.clone();
    window.on_action_extract(move || s.borrow_mut().action_extract());
    let s = state.clone();
    window.on_toggle_selection(move || s.borrow_mut().toggle_selection_mode());
    let s = state.clone();
    window.on_exit_selection(move || s.borrow_mut().exit_selection_mode());
    let s = state.clone();
    window.on_select_all(move || s.borrow_mut().select_all_visible());
    let s = state.clone();
    window.on_selection_copy(move || s.borrow_mut().selection_copy());
    let s = state.clone();
    window.on_selection_cut(move || s.borrow_mut().selection_cut());
    let s = state.clone();
    window.on_selection_delete(move || s.borrow_mut().selection_delete());
    let s = state.clone();
    window.on_paste_clipboard(move || s.borrow_mut().start_clipboard_paste());
    let s = state.clone();
    window.on_clear_clipboard(move || s.borrow_mut().clear_clipboard());
    on_str!(on_confirm_rename, confirm_rename);
    let s = state.clone();
    window.on_confirm_delete(move || s.borrow_mut().confirm_delete());
    let s = state.clone();
    window.on_open_new_folder(move || s.borrow_mut().open_new_folder());
    on_str!(on_confirm_new_folder, confirm_new_folder);
    on_arg!(on_set_sort, set_sort, i32);
    on_arg!(on_set_filter, set_filter, i32);
    on_arg!(on_set_size_filter, set_size_filter, i32);
    on_arg!(on_set_date_filter, set_date_filter, i32);
    on_str!(on_custom_size_edited, custom_size_edited);
    on_str!(on_custom_time_edited, custom_time_edited);
    let s = state.clone();
    window.on_set_hidden_files(move |value: bool| {
        s.borrow_mut().set_show_hidden(value);
    });
    let s = state.clone();
    window.on_toggle_grid_view(move || s.borrow_mut().toggle_grid_view());
    let s = state.clone();
    window.on_refresh(move || s.borrow_mut().refresh_browser());
    on_str!(on_search_edited, search_edited);
    let s = state.clone();
    window.on_run_search(move || s.borrow_mut().run_search());
    let s = state.clone();
    window.on_set_search_recursive(move |value: bool| {
        s.borrow_mut().set_search_recursive(value);
    });
    let s = state.clone();
    window.on_set_search_content_mode(move |value: bool| {
        s.borrow_mut().set_search_content_mode(value);
    });
    on_str!(on_search_content_edited, search_content_edited);
    on_str!(on_create_quick_file, create_quick_file);
    on_str!(on_create_quick_folder, create_quick_folder);
    let s = state.clone();
    window.on_onboarding_grant(move || s.borrow_mut().grant_permission());
    let s = state.clone();
    window.on_viewer_back(move || s.borrow_mut().viewer_back());
    let s = state.clone();
    window.on_viewer_open(move || s.borrow_mut().viewer_open());
    let s = state.clone();
    window.on_viewer_open_with(move || s.borrow_mut().viewer_open_with());
    let s = state.clone();
    window.on_viewer_open_location(move || s.borrow_mut().viewer_open_location());
    let s = state.clone();
    window.on_viewer_share(move || s.borrow_mut().viewer_share());
    let s = state.clone();
    window.on_viewer_rename(move || s.borrow_mut().viewer_rename());
    let s = state.clone();
    window.on_viewer_delete(move || s.borrow_mut().viewer_delete());
    let s = state.clone();
    window.on_viewer_edit(move || s.borrow_mut().viewer_edit());
    on_str!(on_editor_changed, editor_changed);
    let s = state.clone();
    window.on_editor_back(move || s.borrow_mut().editor_back());
    let s = state.clone();
    window.on_editor_save(move || s.borrow_mut().editor_save());
    let s = state.clone();
    window.on_editor_save_as(move || s.borrow_mut().editor_open_save_as());
    on_str!(on_editor_confirm_save_as, editor_confirm_save_as);
    let s = state.clone();
    window.on_editor_cancel_save_as(move || s.borrow_mut().editor_cancel_save_as());
    let s = state.clone();
    window.on_editor_confirm_overwrite(move || s.borrow_mut().editor_confirm_overwrite());
    let s = state.clone();
    window.on_editor_cancel_overwrite(move || s.borrow_mut().editor_cancel_overwrite());
    let s = state.clone();
    window.on_editor_discard(move || s.borrow_mut().editor_discard());
    let s = state.clone();
    window.on_editor_save_and_close(move || s.borrow_mut().editor_save_and_close());
    let s = state.clone();
    window.on_editor_cancel_discard(move || s.borrow_mut().editor_cancel_discard());
    let s = state.clone();
    window.on_editor_undo(move || s.borrow_mut().editor_undo());
    let s = state.clone();
    window.on_editor_redo(move || s.borrow_mut().editor_redo());
    let s = state.clone();
    window.on_editor_select_all(move || s.borrow_mut().editor_select_all());
    let s = state.clone();
    window.on_editor_cut(move || s.borrow_mut().editor_cut());
    let s = state.clone();
    window.on_editor_copy(move || s.borrow_mut().editor_copy());
    let s = state.clone();
    window.on_editor_paste(move || s.borrow_mut().editor_paste());
    on_str!(on_editor_find_query_edited, editor_find_query_edited);
    let s = state.clone();
    window.on_editor_find_next(move || s.borrow_mut().editor_find(false));
    let s = state.clone();
    window.on_editor_find_prev(move || s.borrow_mut().editor_find(true));
    let s = state.clone();
    window.on_editor_replace_next(move || s.borrow_mut().editor_replace_next());
    let s = state.clone();
    window.on_editor_replace_all(move || s.borrow_mut().editor_replace_all());
    let s = state.clone();
    window.on_editor_close_find(move || s.borrow_mut().editor_close_find());
    let s = state.clone();
    window.on_music_open(move || s.borrow_mut().open_music_screen());
    let s = state.clone();
    window.on_music_back(move || s.borrow_mut().music_back());
    let s = state.clone();
    window.on_music_toggle(move || s.borrow_mut().music_toggle());
    let s = state.clone();
    window.on_music_next(move || s.borrow_mut().music_next());
    let s = state.clone();
    window.on_music_previous(move || s.borrow_mut().music_previous());
    let s = state.clone();
    window.on_music_seek(move |value: f32| s.borrow_mut().music_seek(value));
    let s = state.clone();
    window.on_music_toggle_shuffle(move || s.borrow_mut().music_toggle_shuffle());
    let s = state.clone();
    window.on_music_cycle_loop(move || s.borrow_mut().music_cycle_loop());
    let s = state.clone();
    window.on_music_toggle_background(move || s.borrow_mut().music_toggle_background());
    let s = state.clone();
    window.on_music_stop(move || s.borrow_mut().music_stop());
    let s = state.clone();
    window.on_nav_trash(move || s.borrow_mut().go_trash());
    let s = state.clone();
    window.on_trash_back(move || s.borrow_mut().go_home());
    on_str!(on_restore_trash, restore_trash);
    on_str!(on_delete_trash, delete_trash_item);
    let s = state.clone();
    window.on_empty_trash(move || s.borrow_mut().empty_trash());
    on_arg!(on_run_tool, run_tool, i32);
    let s = state.clone();
    window.on_tools_back(move || s.borrow_mut().tools_back());
    let s = state.clone();
    window.on_tools_action(move || s.borrow_mut().tools_action());
    on_str!(on_tools_open_item, tools_open_item);
    on_arg!(on_resolve_conflict, resolve_conflict, i32);
    let s = state.clone();
    window.on_cancel_conflict(move || s.borrow_mut().cancel_conflict());
    let s = state.clone();
    window.on_cancel_operation(move || s.borrow_mut().cancel_operation());
    let s = state.clone();
    window.on_handle_back(move || s.borrow_mut().handle_back());
}
