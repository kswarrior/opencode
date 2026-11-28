# View pages (screens) of KS MCPE Launcher

All engine pages are styled with the **KS page design** (see "KS design system"
below): black gradient backgrounds, white primary text, letter-spaced labels,
`sans-serif-medium` headings, rounded 12–14dp cards/buttons, no uppercase text.

## KS custom UI (app/source/ui-src)
- **LoadingActivity** (`ks_activity_loading`) — splash with animated progress bar; prepares then opens HomeActivity.
- **HomeActivity** (`ks_activity_home`) — main home: 3D skin viewer, skin import, emotes, account sign-in menu, launch/content/mods buttons.
- **LaunchingActivity** (`ks_activity_launching`) — launch screen: checks Minecraft install + engine, starts game, shows logs/status.

## LeviLauncher engine screens (org.levimc.launcher.ui.*) — KS styled
Page-level styling comes from the shared `res/values` tokens, so every screen
below renders in the KS look without per-page layouts:
- **SplashActivity** (`activity_splash`) — engine splash/branding (legacy, kept for engine entry).
- **ContentManagementActivity** (`activity_content_management`) — content hub (worlds, packs, servers, screenshots).
- **ContentListActivity** (`activity_content_list`) — browsable list of content items.
- **ContentDetailsActivity** (`activity_content_details`) — details/actions for one content item.
- **WorldEditorActivity** (`activity_world_editor`) — edit world (NBT/level) settings.
- **OptionsEditorActivity** (`activity_options_editor`) — edit Minecraft options.txt properties.
- **CustomFlatWorldActivity** (`activity_custom_flat_world`) — configure flat world block layers.
- **InstancesActivity** (`activity_instances`) — manage game instances/versions.
- **InstanceSettingsActivity** (`activity_instance_settings`) — per-instance settings/icons.
- **SettingsActivity** (`activity_settings`) — app-wide settings.
- **AccountsActivity** (`activity_accounts`) — manage Microsoft/Google accounts.
- **GameDownloadActivity** (`activity_game_download`) — download/select game versions.
- **GoogleLoginActivity** (`activity_google_login`) — Google sign-in via WebView.
- **MsftLoginActivity** (`activity_msft_login`) — Microsoft sign-in (device/web code).
- **ModsFullscreenActivity** (`activity_mods_fullscreen`) — mods manager.
- **ExternalModsActivity** (`activity_external_mods`) — browse/install external mods.
- **ModDetailActivity** (`activity_mod_detail`) — mod details page.
- **ModConfigActivity** (`activity_mod_config`) — configure a mod.
- **CurseForgeActivity** (`activity_curseforge`) — CurseForge content browser.
- **PackagesActivity** (`activity_packages`) — package manager (browse/installed).
- **PackageActivity** (`activity_package`) — single package details.
- **IntentHandler** — routes deep links/file intents (zip/mcworld/etc.) to import or Minecraft.
- **CrashActivity** (`activity_crash`) — crash reporter with share/back.

## Minecraft core screens
- **MinecraftLoadingActivity** (`activity_minecraft_loading`) — Minecraft loading screen.
- **MinecraftActivity** — in-game Minecraft view (native).
- **LauncherRestartActivity** — restart/recovery after crash.

## Removed pages
- ~~MainActivity~~, ~~QuickLaunchActivity~~, ~~AboutActivity~~, ~~NewsActivity~~ and
  the news notification service were removed (crash sources / unused legacy UI).

## KS design system
Applied to every page above through shared tokens, so new screens inherit it too.

**Colors** (`res/values/ks_colors.xml`, `res/values/colors.xml`)
- Surfaces: `background #FF000000`, `surface #FF0A0A0A`, `ui_default #FF161616`, `divider/outline #242424 / #3A3A3A`.
- Text: `text_primary/on_surface #FFFFFFFF`, `text_secondary #8C8C8C`, `on_surface_variant #B3B3B3`.
- Accent: `primary #FFFFFF` with `on_primary #FF000000`; danger/warning deliberately monochrome (white), matching the KS look.
- Backgrounds: `ks_bg_page.xml` — black gradient (gray_850 → gray_900 → black) used as `windowBackground` for `Base.Theme.FullScreen` / `AppFullScreenTheme` and page roots.

**Typography** (`res/values/styles.xml`, `TextAppearance.Levi.*`, `settings_*`)
- Headings `sans-serif-medium`, normal weight, `letterSpacing` 0.06–0.10; labels 0.14–0.18.
- No `textAllCaps` anywhere in app layouts.
- Body 13sp / captions 11–12sp, section titles 13sp, page titles 20sp.

**Components** (`Widget.Levi.*`, `res/drawable/bg_ui_*`)
- Buttons: 14dp corners, 0 elevation, medium weight, 0.12 tracking; primary = white fill + black text, secondary = transparent + 1dp `ks_gray_600` stroke.
- Cards: 12dp corners, `ui_card_surface` fill, 1dp `ui_card_stroke` outline.
- Tags/strips/icon chips: 8–12dp rounded, dark fill + 1dp stroke; accent tags = white fill.
- Inputs: 12dp corners, dark fill, white 1.5dp focus ring.
- Nav bar items: medium weight, 0.10 tracking, black chrome.

## KS custom dialogs/layouts
- `ks_sign_in_dialog`, `ks_account_menu`, `ks_account_row` — sign-in options, account popup, account row.