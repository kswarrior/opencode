# KS Portal Changelog

All notable changes to **KS Portal** are documented in this file. The newest release appears first.

## 1.0.5 — 2026-12-28

### Fixed

- **Launch loading screen** — the **KS Portal** loader now appears only once when the app is opened. Creating a new tab or returning home from a website no longer replays the loading screen.

### Platform

- Version: **1.0.5** (versionCode 61)
- Package: `com.ks.android.portal`
- Language: Pure Java using the Android framework only
- Minimum Android: 5.0 (API 21)
- Target Android: 15 (API 35)
- Engine: Android System WebView

## 1.0.4 — 2026-12-28

### Changed

- **Opening loading screen** — replaced the heart-rate splash with the red-themed sliced text loader. The loading text now reads **KS Portal** and the underline bar has been removed, matching the home portal's red accent palette.

### Platform

- Version: **1.0.4** (versionCode 60)
- Package: `com.ks.android.portal`
- Language: Pure Java using the Android framework only
- Minimum Android: 5.0 (API 21)
- Target Android: 15 (API 35)
- Engine: Android System WebView

## 1.0.3 — 2026-12-28

### Changed

- **Update security** — downloaded update APKs are now checked against the app package name, minimum version and the exact signing certificate of the installed app before the install confirmation opens.
- **Install confirmation** — after an update download finishes, KS Portal now asks for confirmation before opening the system installer.
- **App picker** — the Open With picker now builds its list from launcher apps exposed through scoped package visibility instead of requesting the broad `QUERY_ALL_PACKAGES` permission.
- **Sign-in save bridge** — saved-login prompts no longer pass credentials through an exposed JavaScript interface; the internal page-to-app message now uses a same-origin validated prompt channel.

### Platform

- Version: **1.0.3** (versionCode 59)
- Package: `com.ks.android.portal`
- Language: Pure Java using the Android framework only
- Minimum Android: 5.0 (API 21)
- Target Android: 15 (API 35)
- Engine: Android System WebView

## 1.0.2 — 2026-12-28

### Changed

- **Input fields** — every text input now uses the portal search bar's three-color gradient underline (`#FF1F1F → #B40000 → #3D0000`) along the bottom edge instead of a flat red line.
- **Red-bordered buttons** — all small and large buttons, grouped button rows, and the floating toolbar toggle now use the same three-color gradient border edge.

### Platform

- Version: **1.0.2** (versionCode 58)
- Package: `com.ks.android.portal`
- Language: Pure Java using the Android framework only
- Minimum Android: 5.0 (API 21)
- Target Android: 15 (API 35)
- Engine: Android System WebView

## 1.0.1 — 2026-12-28

### Changed

- **Input fields** — every text input now uses the same clean underline style as the Tabs group editor: transparent background, square corners, and a red bottom line.
- **Dialog and menu buttons** — confirmations and menus with OK, Cancel, Create, Save, Delete, and similar actions now use the same grouped octagon buttons as the Tabs group editor, with matching icons and labels.
- **Menus** — action sheets use compact icon-only octagon rows, half-height full-width labeled buttons, and consistent headers; redundant Close buttons and preview sections were removed.
- **Tabs group editor** — added a 30-color palette, custom hex color entry with preview, more built-in icons, a custom SVG icon field with live preview, and horizontally scrolling icon and color pickers.
- **Customize pages** — sliders use a red style with dark red tracks and octagon thumbs; the bottom navigation dock and floating toolbar toggle use octagon shapes.
- **Layout polish** — more compact home cards, browser toolbar, URL bar, find bar, and dock; notifications and menu cards follow the same glass style.
- **About and updates** — About now lives on the home portal, and the update page shows formatted Markdown release notes from the changelog.

### Fixed

- **Toolbar Desktop/Mobile site toggle** — the selected mode now updates the WebView user agent and screen width before reloading, and desktop/mobile layout is shared across `www.`, `m.`, and `mobile.` addresses of the same site.
- **Menus showing nothing** — the shared dialog scroll container now becomes visible whenever a dialog has action buttons, menu grids, or body content.
- **Download menus** — restored Open with, Open, Redownload, Info, Rename, Share, Copy URL, Delete, and status-specific download actions.
- **Downloaded APK logos, thumbnails, and favicons** — real icons and original preview colors are preserved inside octagon frames, with completed-row size tags aligned on the right.
- **Customize page checkboxes** — checkboxes now stay visible when unchecked and can be toggled back on.
- **Home loading animation** — the heart-rate loader now plays its full animation on every device.

### Platform

- Version: **1.0.1** (versionCode 57)
- Package: `com.ks.android.portal`
- Language: Pure Java using the Android framework only
- Minimum Android: 5.0 (API 21)
- Target Android: 15 (API 35)
- Engine: Android System WebView

## 1.0.0 — 2026-12-27

### Highlights

- **Automatic update checks** — KS Portal checks the official release manifest when the app opens and refreshes it when the app returns to the foreground.
- **Home screen update indicator** — the top-right update icon is gray while checking, glows yellow when a newer version is available, and turns green when you are running the latest version.
- **Dedicated update page** — see your installed version, the current update status, download progress, and the complete release notes in one place.
- **Update, Reinstall and Check for updates** — install a newer release, reinstall the current release, or run a fresh update check at any time.
- **Verified update downloads** — update APKs are downloaded with progress reporting and checked against the SHA-256 hash published in the release manifest before the installer opens.
- **Complete changelog** — release notes are served from `release/changelog.md` and rendered as formatted Markdown inside the update page.

### Browsing

- Fast home portal with a combined search and address bar, editable top sites, bookmarks, and recent pages.
- Native tabs with tab groups, private tabs, and session restore.
- Find in page, QR scanning, AI Mode with multiple assistants, and per-site settings.
- Downloads screen with search, open, share, rename, delete, retry, pause, resume, and custom download folders.
- Video downloader with page detection, stream quality selection, and direct or HLS downloads.

### Reading and tools

- Read aloud with system text-to-speech, voice and speed controls.
- Reader typography, auto-scroll, night dimming, and focus mode.
- Page notes and highlights, unit conversion, clean share links, tab sharing, screenshots, and copied page text.
- Optional developer tools for page source, console logs, custom CSS, JavaScript, and User-Agent controls.

### Privacy and security

- Private tabs that stay out of history and recents, with downloads and notes restricted for privacy.
- App lock and private tab lock using the device screen lock.
- Do Not Track, Safe Browsing, secure connections, unsafe download warnings, and clear browsing data.
- Ad blocker with built-in protection, downloadable filter lists, custom rules, site exceptions, and statistics.
- Tracking parameter removal and clean link sharing.

### Personalization

- Custom home, downloads, settings, and inner-page backgrounds.
- Home layout controls, page styles, dialog styles, toolbar options, and navigation gestures.
- Dark glass interface built for comfortable everyday browsing.

### Platform

- Version: **1.0.0** (versionCode 5)
- Package: `com.ks.android.portal`
- Language: Pure Java using the Android framework only
- Minimum Android: 5.0 (API 21)
- Target Android: 15 (API 35)
- Engine: Android System WebView

---

Made with care by **KS Warrior**.
