# KS Files — Features

> This file is the single source of truth for features currently available in KS Files.
> Whenever a feature is added, removed, or changed, update this file in the same change.
> See `.opencode/skills/feature-docs/SKILL.md` for the maintenance rules.

KS Files is a local Android file manager built with Rust and Slint.

## Onboarding & permissions

- First-launch onboarding screen with the KS Files logo, app intro, and feature highlights.
- Storage permission flow using `MANAGE_EXTERNAL_STORAGE` on Android 11+ with legacy storage support for older Android versions.
- Permission state detection, permission request, and resume/refresh after granting access.
- Onboarding completion is remembered.

## Home screen

- Storage overview card with a circular usage gauge and color-coded segments for images, videos, music/audio, other files, and free space.
- Storage category legend with sizes and loading skeleton while statistics are calculated.
- **Highlighted** section with cards for All Files and Root (read-only).
- **Bookmarks** section with one line of bookmark cards (two per row) and horizontal scrolling for additional bookmarks, plus an All button in the heading that opens a full scrollable list of all bookmarks.
- Bookmark cards show location subtitles and a long-press menu for removing bookmarks with confirmation; the All bookmarks sheet also offers a 3-dot menu per bookmark.
- **Recent** section with a horizontally scrollable row, two cards visible on typical phone widths, showing recently opened files.
- Recent cards open the file and include a 3-dot menu with Open location, Open, Share, Rename, and Delete.
- **Utilities** section below Recent with two-column cards for Storage analyzer, Duplicate finder, Large files, Empty folders, APK manager, and Clear caches.
- Toast notifications for actions and results, with auto-hide progress indicator.
- Global top loading bar for long-running operations.

## Sidebar & navigation

- Slide-out sidebar drawer with dimmed backdrop and swipe/tap-to-close behavior.
- Branded sidebar header with the KS Files logo and app version.
- Navigation items: Home, All Files, Downloads, Tools, Trash, and About KS Files.
- Hardware/software Back handling closes the sidebar, dialogs, sheets, menus, viewer, editor, and music screens in priority order.

## File browser

### Navigation

- Browse Internal storage, Downloads, Root (`/`, read-only), Android storage, and any subfolder.
- Back, Home, and Forward navigation controls.
- Breadcrumb/current path display and browser title.
- Browser refresh.
- Read-only guards for Root and ZIP archive contents with clear feedback.

### File list

- Folder-first listing with names, sizes, dates, and location context.
- File-type icons and color accents for folders, documents, images, videos, audio, archives, Minecraft packages, APKs, code, and other files.
- List view and two-column grid/gallery view toggle with preview cards, selection checkboxes, and per-item menus (view choice persisted).
- Image, video, and GIF thumbnails in list and grid rows, including video play badge.
- Background thumbnail generation with caching.
- Selection highlight and multi-select check indicators.
- Tap a row to open; use the row 3-dot button for item actions.

### Search

- Expandable search panel above the bottom bar.
- Search current folder or recursively search subfolders.
- File-name search.
- Optional search inside file contents, including text inside supported files and ZIP entries.
- Search loading, empty, and result states.

### Sort, filter & view options

- Sort by Name (A–Z), Newest, and Largest.
- File type filters: All, Folders, Files, Images, Videos, Audio, and Docs.
- Size filters: Any, under 100 KB, 100 KB–10 MB, over 10 MB, and custom size expressions (for example `>5MB` or `1MB-10MB`).
- Date filters: Any, Today, Week, Month, Year, and custom time expressions (for example `7d`, `24h`, or `2026-01-01`).
- Toggle to show or hide hidden files.
- Sort and hidden-file preferences are persisted.

### Clipboard & multi-select

- Multi-select mode with All/None selection and Done action.
- Selection action bar with Copy, Cut, Delete, and Done.
- Clipboard bar showing copied/cut item count with Paste and Clear actions.
- Paste supports copy and move operations in the background with a conflict dialog (Overwrite, Keep both, Skip, and Apply to all).
- Duplicate files/folders with conflict-safe naming.
- Recursive folder copy/move support with background processing.
- Cancelable operation progress dialog with item counts and progress bar for paste, move, delete, permanent trash deletion, duplicate, ZIP create, and ZIP extract.

### File operations

- Create new file and create new folder from the quick-create panel.
- Rename with validation and conflict detection.
- Delete moves files/folders to Trash with confirmation and a cancelable operation dialog; permanent deletion is available from Trash.
- Folder picker for Move to…, Extract to…, and Compress to… destinations, with breadcrumb path and subfolder browsing.
- Copy path and copy name actions to the Android clipboard.
- Share files using Android share targets.
- Open files with the default app or choose another app via Open with.
- Open containing location.
- Duplicate.
- Compress selected files/folders to ZIP.
- Extract ZIP archives to a folder.
- Copy/cut/paste/move and delete operations run in the background with loading feedback.
- File existence/conflict handling avoids overwriting by generating unique names.

### Archives

- Browse `.zip` files as read-only folders without extracting the whole archive.
- Navigate folders inside ZIP archives and open nested ZIP archives.
- Extract individual entries on demand into app-private cache for preview/open.
- Extract complete archives to a destination folder via the folder picker.
- Archive contents support folder summaries, metadata, search, and content search.
- Safe path validation prevents ZIP-slip/unsafe entry extraction.

### Bookmarks & recents

- Bookmark the current folder from the Bookmark panel.
- Remove bookmarks and confirm removal.
- Open bookmarks from the home screen or bookmark panel.
- Track recently opened files with persistence and pruning of missing entries.
- Recent file actions: Open location, Open, Share, Rename, Delete.

### Item action sheet & details

- Per-item action sheet with Open, Bookmark/Remove bookmark (folders), Open with, Open in Minecraft (for Minecraft packages), Select, Copy, Copy path, Copy name, Cut, Duplicate, Compress to ZIP, Compress image… (images), Compress to…, Extract ZIP, Extract to…, Move to…, Delete, Rename, and Share.
- File-type-aware MIME types for Open / Open with, including Minecraft Bedrock package extensions: `.mcpack`, `.mcaddon`, `.mcworld`, `.mctemplate`, `.mcskin`, `.modpkg`, `.mcproject`, and `.mcedit`.
- Details view with file/folder type description, size, location, modification date, image dimensions when available, and recursive folder summary.

## File viewer

- Preview text files and code with syntax-neutral plain text display.
- Preview images.
- Preview audio by opening the built-in music player.
- Play videos in the built-in fullscreen video player with play/pause, seek, and media controls (Android VideoView).
- Unsupported files show a large file-type icon with an explanatory note.
- Viewer menu with Edit (for editable text files), Open location, Open, Open with, Share, Rename, and Delete.
- Open ZIP entries directly after safe extraction.

## Text & code editor

- Open editable text/code files with line-ending preservation.
- Multi-line text editing with word wrap toggle.
- Unsaved-change indicator and status bar with line/character stats.
- Save, Save as, overwrite confirmation, and unsaved-changes dialog with Cancel, Discard, and Save.
- Undo and Redo.
- Select all, Cut, Copy, Paste.
- Find and replace panel with Find next, Find previous, Replace next, and Replace all.
- Read-only mode for non-editable files and read-only locations.
- Editor keyboard avoidance and focused find/replace controls.

## Music player

- Built-in audio player screen with track title, artist, folder, artwork placeholder, seek bar, and position/duration timestamps.
- Queue built from audio files in the current folder.
- Play/pause, next, previous, seek, shuffle, repeat/loop modes, and Stop playback.
- Background playback support with Android foreground media service and media controls.
- Persistent mini player across screens while music is active.
- Music preferences and playback state synchronized with the Android player.
- Error reporting through toast notifications.

## Tools

- The Tools page exposes Image compressor; Storage analyzer, Duplicate finder, Large files, Empty folders, APK manager, and Clear caches are launched from the Home Utilities cards.
- Storage analyzer: top largest files ≥ 1 MB with sizes and locations (up to 100 results).
- Duplicate finder: identifies identical files by size and SHA-256 hash and reports reclaimable space.
- Large-file finder: lists files larger than 50 MB.
- Empty-folder finder and cleaner with a Delete all empty folders action.
- APK manager: lists .apk files on internal storage with sizes and locations.
- Image compressor: the Image compressor tool opens a mode chooser with two cards — Select one image (an in-app image picker that browses storage folders and opens compression for the chosen image) and Compress many at a time (batch parallel mode).
- Image compressor: compress a single image or all images in internal storage (optionally including subfolders) with selectable output format (Auto, Original, JPEG, PNG, WebP), quality slider when Smart quality is off, maximum resolution presets (Original, 4K, 2560, 1920, 1280) or a custom pixel limit, replace-original or save-a-compressed-copy behavior, EXIF orientation handling, metadata stripping, background progress, and cancel support.
- Image compressor smart quality: enabled by default with target-size presets (100 KB, 200 KB, 300 KB, 500 KB, 1 MB), automatic WebP output for Auto format, and automatic quality/resolution search that keeps the highest possible quality under the target and never makes the output larger than the original.
- Image compressor advanced options: confirmation before enabling, a second start confirmation summarizing the batch (with an overwrite warning when Replace original is on), background batch compression, Folder or Internal storage scope, All/JPG/PNG/WebP image-type filter, and parallel worker count with a custom input locked to a conservative phone-RAM-based safe maximum. Batch parallel mode opens these advanced controls with Internal storage scope and the maximum safe worker count preselected.
- Cache cleaner: removes app thumbnail and archive preview caches.
- Tool results can open the containing folder in the browser, and scans run in the background with toast feedback.

## About screen

- About page with app logo, app name, version, description, and technology credit.

## Android integration

- Native Android storage access and permission handling.
- External file open, Open with, and share via content provider URIs.
- APK installation flow through the Android package installer.
- Built-in fullscreen video player backed by a native Android VideoView activity.
- Minecraft Bedrock integration: Minecraft packages are recognized as their own file type, content URIs preserve the original filename/extension for Minecraft's intent filters, and "Open" / "Open in Minecraft" launch Minecraft directly (`com.mojang.minecraftpe`).
- Android system clipboard integration for Copy path / Copy name.
- Native Android bitmap image compression (JPEG, PNG, WebP) via the image compressor helper.
- Audio background playback service with notification/media controls.
- Hardware/software Back key handling via Android integration.
- Safe-area/cutout and keyboard insets handling.

## Persistence & caching

- Persistent settings for onboarding completion, sort mode, hidden-file visibility, list/grid view mode, bookmarks, recent files, and music preferences.
- Cached storage category sizes.
- Cached file thumbnails.
- App-private archive extraction cache.
- App-private Trash directory with hex-encoded metadata and restore/permanent delete support.

## Branding & UI

- Dark black-and-white theme with rounded cards, custom glyph icons, and responsive phone layout.
- New KS Files app logo used for the Android launcher icon, app header, sidebar header, onboarding, and About page.
- Sidebar cards use compact 8px corner radius.
- Toast notifications and loading indicators for operation feedback.
- Empty, loading, and skeleton states where applicable.

## Build & release

- Android APK build script builds arm64-v8a and x86_64 native libraries, packages resources/manifest, and signs the release APK.
- Unit tests cover file operations, editor read/write, image dimensions, archive browsing/extraction/creation, archive safety, filters, and formatting.


## Trash

- Delete action moves files and folders to an app-private Trash with metadata (original path, size, deletion time, folder flag).
- Trash screen in the sidebar lists deleted items with original path and deletion details.
- Restore items to their original location (using conflict-safe naming if needed).
- Permanently delete individual Trash items or empty the entire Trash with confirmation.
- Trash operations run in the background with progress and cancel support where applicable.
