# KS Files — Feature Needs / Roadmap

This file lists features that are missing or incomplete and would make KS Files a
better file manager. `Future.md` documents what the app already has.

When a need from this file is implemented, add/update it in `Future.md` and mark
or remove it here.

## Top priorities

- [x] In-app video player with seek, play/pause, fullscreen, and basic on-screen controls (built-in VideoView player).
- [x] Recycle bin / Trash with restore and permanent-delete options.
- [x] File operation progress dialog with cancel for copy, move, delete, ZIP, and extract (pause not yet implemented).
- [x] Conflict resolution dialog for copy/move paste: overwrite, keep both, skip, apply to all.
- [ ] Storage volume support: internal storage, SD card, USB/OTG, free-space per volume, and safe eject.
- [x] Populate the Tools screen with useful utilities instead of the placeholder.
- [x] Grid/gallery view toggle in addition to list view.

## File management

- [x] Move files directly to another folder using a folder picker.
- [ ] Drag-and-drop or long-press drag selection in file lists.
- [ ] Range selection (select all between two items) and invert selection.
- [ ] Batch rename with numbering patterns and preview.
- [ ] Batch share multiple selected files/folders.
- [x] Copy path / copy name actions (copy URI not yet implemented).
- [ ] Undo for rename, move, delete, and other recent operations.
- [ ] Paste into a chosen destination folder instead of only the current folder.
- [x] Folder picker for extract destination, compress destination, and copy/move target.
- [ ] Empty-folder cleanup and bulk delete by filter.
- [ ] Show file extensions toggle and sort folders-first toggle.
- [ ] Per-folder sort/filter memory and view-mode memory.
- [ ] Symlink handling: open link target, show link indicator, avoid accidental loops.
- [ ] File permissions/metadata view and basic attributes where Android allows it.
- [ ] Checksum/hash viewer (MD5, SHA-1, SHA-256) for file verification.
- [ ] Compare two files or folders (size/hash/name differences).

## Archives

- [ ] Support additional archive formats: TAR, TAR.GZ/TGZ, GZ, BZ2, XZ, 7Z, and RAR (where feasible).
- [ ] Password-protected ZIP creation and extraction.
- [ ] Choose compression level and archive name.
- [ ] Edit archives: add, remove, rename entries inside a ZIP.
- [ ] Preview archive metadata before extracting (entry count, total size, ratio).
- [ ] Archive extraction progress with per-file status and cancel.
- [ ] Handle split/multipart archives if supported by the backend library.

## Home screen & navigation

- [ ] Show storage overview for each mounted volume, not only internal storage.
- [ ] Pinned/favorite quick-access section on Home.
- [ ] Recent section: support both files and folders, clear-recent action, and search history.
- [ ] Bookmark editor: reorder bookmarks, rename display labels, and move pages.
- [ ] Sidebar storage footer showing free/total space again with compact styling.
- [ ] Breadcrumb navigation with tappable folder segments and path copy.
- [ ] Quick jump to parent folder, root, Downloads, and Android folders.
- [ ] Optional tabs or dual-pane browsing for moving files between folders.
- [ ] Pull-to-refresh in browser and home screens.

## Search

- [ ] Search by extension, size range, date range, and file type from the search panel.
- [ ] Glob and regex search options for advanced users.
- [ ] Search history and saved searches.
- [ ] Search across all storage volumes.
- [ ] Index-backed fast search for large storage and background indexing.
- [ ] Search cancellation and partial-result updates while scanning.

## Previewers & viewers

- [ ] In-app video player with subtitles, playback speed, and rotation/fullscreen.
- [ ] PDF viewer with page navigation, zoom, and search.
- [ ] Office document preview (DOC/DOCX, XLS/XLSX, PPT/PPTX) or reliable external-open fallback.
- [ ] Image viewer with pinch zoom, pan, rotate, EXIF details, slideshow, and set-as-wallpaper.
- [ ] Audio player improvements: album art, playlists, queue management, and audio metadata.
- [ ] HTML/Markdown preview with optional rendered view.
- [ ] Font preview and basic binary/hex preview for small files.
- [ ] APK inspector: package name, version, permissions, icon, and install options before install.
- [ ] Preview for SVG, HEIC, RAW, and other common image formats where supported.

## Text & code editor

- [ ] Syntax highlighting for common languages.
- [ ] Line numbers and go-to-line.
- [ ] Encoding detection/selection (UTF-8, UTF-16, etc.) and line-ending selection.
- [ ] Autosave and crash-safe recovery for unsaved edits.
- [ ] Find options: case-sensitive, whole word, regex.
- [ ] Better large-file handling and warning before opening very large files.
- [ ] Auto-indent, tab/space settings, and bracket matching.
- [ ] Keyboard shortcuts and tablet keyboard support.

## Tools screen

- [ ] Storage analyzer: folder-size chart, largest files/folders, and cleanup suggestions (largest files implemented).
- [x] Duplicate file finder using size + hash comparison.
- [x] Large-file finder with size filter (fixed 50 MB threshold; age filter not yet).
- [x] Empty-folder finder and cleaner.
- [ ] APK manager: list APK files on storage (install/uninstall/share actions not yet).
- [ ] Archive manager / batch extract.
- [ ] Batch rename tool.
- [ ] File splitter/joiner.
- [ ] Checksum/hash calculator.
- [x] Cache cleaner (system/storage info screen not yet).
- [x] Image compressor with mode chooser (single image vs batch parallel), smart quality with target file sizes and automatic format/quality/resolution search, selectable output format (Auto/Original/JPEG/PNG/WebP), quality, resolution limit or custom size, replace-original option, recursive folder mode, advanced confirmation, Folder/Internal storage scope, type filter (All/JPG/PNG/WebP), automatic background batch compression, and RAM-capped parallel workers.

## Network & external storage

- [ ] SMB/CIFS and FTP/FTPS/SFTP/WebDAV support.
- [ ] Cloud storage integration or Android DocumentsProvider browsing.
- [ ] Local HTTP/FTP server to transfer files to/from a PC.
- [ ] Wi-Fi Direct / nearby device transfer if practical.
- [ ] Android Storage Access Framework support for restricted folders and SD-card write access.
- [ ] MTP/PTP awareness and external volume handling.

## Trash, safety & privacy

- [ ] Recycle bin/trash auto-purge age and size limit (restore/permanent delete implemented).
- [ ] Secure delete / shred option (where storage permits; explain SSD limitations).
- [ ] App lock with PIN/biometric authentication.
- [ ] Private vault / encrypted folder support.
- [ ] Password-protected archives and encrypted backups.
- [ ] Clear confirmation for destructive operations and a review list before batch delete.
- [ ] Optional hidden-file lock and independent vault visibility setting.

## Conflict handling & progress

- [ ] Replace the auto-unique-name-only behavior with a conflict chooser:
      overwrite, keep both, skip, rename, apply to all.
- [ ] Detailed progress sheet for background operations: current file, bytes, speed, ETA.
- [ ] Cancel/pause/resume for long operations.
- [ ] Operation queue with success/failure summary and retry.
- [ ] Clear logging for failed copy/move/delete/extract operations.
- [ ] Prevent duplicate concurrent operations on the same path.

## Android integration

- [x] Minecraft Bedrock packages (.mcpack, .mcaddon, .mcworld, .mctemplate, .mcskin, .modpkg) recognized with an Open in Minecraft action.
- [ ] Request and explain storage permissions with clearer per-Android-version guidance.
- [ ] Handle Android media store updates and scoped storage restrictions gracefully.
- [ ] Open system file picker / export files through SAF.
- [ ] Share multiple files at once via Android share sheet.
- [ ] Home-screen widgets / shortcuts for common folders.
- [ ] Android TV/D-pad and keyboard navigation.
- [ ] Proper handling of removable volumes, unmount/eject, and mount-change broadcasts.
- [ ] Foreground service for long copy/move operations so Android does not kill them.
- [ ] Maintain media notification actions and Bluetooth/headset controls for audio.
- [ ] Share/receive files via Android "Open with" and "Share to KS Files".

## Performance & reliability

- [ ] Cancellable directory scanning and search for very large folders.
- [ ] Streaming directory listing / incremental loading for huge folders.
- [ ] Thumbnail cache management: size limit, clear cache, regenerate.
- [ ] List virtualization verification and frame-drop profiling on low-end devices.
- [ ] Background operation recovery after process death.
- [ ] Graceful handling of permission loss, deleted files, and storage unmounting.
- [ ] Storage stats cache invalidation and progress reporting.
- [ ] Battery-aware handling for background scans and indexing.
- [ ] Crash/error log export for troubleshooting.

## UI/UX & accessibility

- [ ] Grid view / gallery view in addition to list view.
- [ ] List density options (compact, comfortable).
- [ ] Light theme, AMOLED-black theme, and accent color options.
- [ ] Custom app icon options.
- [ ] Follow system font scale and improve large-text layouts.
- [ ] TalkBack/content descriptions for icons, buttons, rows, and custom glyphs.
- [ ] Minimum touch-target audit and focus-visible states for keyboard/D-pad.
- [ ] Tablet and foldable responsive layout, landscape support, and multi-window polish.
- [ ] RTL layout support and localization/translations.
- [ ] Onboarding refresh explaining new features and permission changes.
- [ ] Settings screen with app preferences, defaults, cache controls, and about/licenses.

## Backup & settings

- [ ] Central Settings screen backed by persistent storage.
- [ ] Export/import bookmarks, recents, and preferences.
- [ ] Backup/restore app settings.
- [ ] Reset onboarding, clear caches, and reset preferences.
- [ ] Open-source license notices and privacy statement in About.
- [ ] Update check / release link in About.

## Testing & quality

- [ ] More unit tests for copy/move/duplicate conflicts, safe extraction, editor encodings, and filters.
- [ ] Instrumented/UI tests for navigation, multi-select, clipboard, dialogs, and back handling.
- [ ] Emulator/device test matrix across Android versions and storage permission modes.
- [ ] Performance tests with thousands of files and deeply nested folders.
- [ ] Release build verification with both arm64-v8a and x86_64 APKs.
