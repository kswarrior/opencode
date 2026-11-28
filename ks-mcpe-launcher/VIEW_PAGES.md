# View pages (screens) of KS MCPE Launcher

## KS custom UI (app/source/ui-src)
- **LoadingActivity** (`ks_activity_loading`) — splash with animated progress bar; prepares then opens HomeActivity.
- **HomeActivity** (`ks_activity_home`) — main home: 3D skin viewer, skin import, emotes, account sign-in menu, launch/content/mods buttons.
- **LaunchingActivity** (`ks_activity_launching`) — launch screen: checks Minecraft install + engine, starts game, shows logs/status.

## LeviLauncher engine screens (org.levimc.launcher.ui.*)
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

## KS custom dialogs/layouts
- `ks_sign_in_dialog`, `ks_account_menu`, `ks_account_row` — sign-in options, account popup, account row.
