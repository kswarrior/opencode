# View pages (screens) of KS MCPL

The current app (`app/source`, version `2.0.0`) is a fresh start that keeps
only the **KS Start screen UI** from the previous hybrid launcher. It has no
LeviLauncher engine, native libraries, or engine pages. The full 1.0.15
hybrid is archived under `app/old` for reference and is not built by
`app/build.sh`.

All pages use the **KS page design** (see "KS design system" below): black
gradient backgrounds, white primary text, letter-spaced labels,
`sans-serif-medium` headings, rounded 12–14dp cards/buttons, no uppercase
text.

## KS Start screens (app/source/ui-src)
- **LoadingActivity** (`ks_activity_loading`) — splash with animated progress
  bar; opens HomeActivity when the animation completes.
- **HomeActivity** (`ks_activity_home`) — main home: 3D skin viewer, skin
  import, emotes, account area, installation status pill, and dynamic primary
  action. A missing game shows GET MINECRAFT, a verified install shows LAUNCH,
  and a blocked install shows REVIEW.
- **LaunchingActivity** (`ks_activity_launching`) — verifies the installed
  `com.mojang.minecraftpe` package, then starts its own launcher activity with
  a plain Android intent. The log records the installer, signing certificate
  digest, verification mode, ABI, and handoff timing. It does not load or host
  the game runtime; Minecraft runs in its own process.
- **InstallationActivity** (`ks_activity_installation`) — single-installation
  details: package, version/build, device/game ABI, installer, launchability,
  signing-certificate digest, and Play/certificate-continuity status.
- **StorageActivity** (`ks_activity_storage`) — KS-owned worlds, add-ons, and
  backups. Imports/exports use the Android document picker; backups are
  `.ksbackup` ZIPs of the KS library only.

The home page keeps the full visual layout. CONTENT opens the worlds library,
MODS opens the add-ons library, INSTANCES opens installation details, and
SETTINGS opens a settings dialog. Minecraft must be installed by Google Play
(`com.android.vending`) and pass certificate continuity against the local Play
record; no build-time official certificate pin is bundled. Sideloaded copies
are intentionally blocked. The account area remains visible, but sign-in shows
an unavailable message because the archived engine's account classes are not
bundled. Skin import, emote playback, and the 3D preview are local features.

## Archived hybrid (app/old/source)
The previous app shipped the LeviLauncher 1.7.1 engine plus all engine pages
(Content, Worlds, Options, Instances, Settings, Accounts, Mods, CurseForge,
Packages, Crash, Minecraft loading/game) styled with the KS design system.
Those pages live only in the archive now.

## KS design system
Applied to every page above through shared tokens.

**Colors** (`res/values/ks_colors.xml`)
- Surfaces: `ks_black #FF000000`, `ks_gray_900 #FF0A0A0A`, `ks_gray_850 #FF0F0F0F`, `ks_gray_800 #FF161616`, `ks_gray_700 #FF242424`, `ks_gray_600 #FF3A3A3A`.
- Text: `ks_white #FFFFFFFF`, `ks_gray_300 #FFB3B3B3`, `ks_gray_400 #FF8C8C8C`, `ks_gray_500 #FF666666`.
- Backgrounds: `ks_bg_home.xml` — black gradient with soft radial glow;
  `ks_bg_page.xml` in the archive for engine pages.

**Typography** (`res/values/ks_styles.xml` and layout text attributes)
- Headings `sans-serif-medium`, normal weight, `letterSpacing` 0.06–0.10; labels 0.14–0.24.
- No uppercase transformation; the strings themselves are uppercase.

**Components** (`res/drawable/ks_*`)
- Buttons: 14dp corners, 0 elevation, medium weight, 0.12 tracking; primary = white fill + black text, secondary = transparent + 1dp `ks_gray_600` stroke.
- Cards: 12dp corners, dark fill, 1dp stroke.
- Tags/strips/icon chips: 8–12dp rounded, dark fill + 1dp stroke.
- Nav bar items: medium weight, 0.10 tracking, black chrome.

## KS custom dialogs/layouts
- `ks_sign_in_dialog`, `ks_account_menu`, `ks_account_row` — sign-in options,
  account popup, account row.
