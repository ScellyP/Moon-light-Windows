# Moonlight Desktop (Spotify UI Edition) — Implementation Plan

> **Finalized Blueprint**: This document is the step-by-step implementation guide for building the new **Moonlight for Windows** desktop application at `S:\Projects\Moon-light-Windows` with a Spotify-identical Desktop UI, full feature parity with `Moon-light` Android (`v2.00.16`), and a sync-ready data layer for the subsequent combined Android + PC LAN sync phase.

---

## 1. Reference Projects, Credits & Licensing Boundaries

This design builds directly on three existing codebases in `S:\Projects`:

1. **Moonlight Android (`S:\Projects\Moon-light`, `v2.00.16`, `com.scell.moonlight`)** — The authoritative feature, behavior, and storage-format specification (Kotlin + Jetpack Compose).
2. **ComposeSpotifyDesktop (`S:\Projects\ComposeSpotifyDesktop`, by Gurupreet)** — Visual & structural UI reference for a Spotify Desktop clone in Kotlin + Compose for Desktop.
3. **Moonlight Windows v1 (`S:\Projects\Moon-light-Windows`, Electron `v1.2.0`, archived)** — Former compatibility reference (`lib/library.js`, `lib/downloader.js`, `shared/tint.js`, `shared/moon.js`) defining PC-to-Android path translation and `yt-dlp`/`ffmpeg` workflows.

### 1.1 Locked-In Architectural Decisions
1. **Project Location**: `S:\Projects\Moon-light-Windows` (cleared to a fresh directory for the new Kotlin + Compose Multiplatform Gradle project).
2. **Audio Engine**: Dual-player **`vlcj` (`libvlc` bundled)** — supports all Android audio formats (`mp3`, `m4a`, `aac`, `flac`, `ogg`, `opus`, `wav`) and `yt:` HTTPS streams, equal-power crossfade (`0–12s`), R128/ReplayGain loudness adjustment, playback speed (`0.75x–2.0x`), output device switching, plus Windows SMTC hardware media key integration and System Tray support.
3. **Default Theme**: Pure **Spotify Dark (`#000000` / `#121212` / `#181818` + `#1DB954` Spotify Green)** on first launch, with **Starfield & Comets**, **Dynamic Cover Tint**, **Custom Accent Color Wheel**, and **Light Mode** available in **Settings**.
4. **Development Sequencing**:
   - **Stage 1 (Phases 0–6)**: Build and verify the complete functional **PC application** first (with sync-ready canonical `ref` storage, `.deleted/` tombstones, and `song-edits.json` baked in from Day 1).
   - **Stage 2 (Phase 7)**: Once the PC app is complete, combine **Android (`Moon-light`) + PC (`Moon-light-Windows`)** development to build the bidirectional LAN sync protocol across both apps.

### 1.2 Attribution & Licensing Rules
- **Credit Gurupreet's `ComposeSpotifyDesktop`**: Add explicit credit and link (`https://github.com/Gurupreet/ComposeSpotifyDesktop`) in `README.md` and an in-app **Settings → About & Credits** dialog.
- **Clean-Room Re-implementation Requirement**: `ComposeSpotifyDesktop` currently contains **no `LICENSE` file** and targets an obsolete Compose Desktop pre-release (`0.2.0-build132`, Kotlin `1.4.20`). Many APIs used there (`androidx.compose.desktop.Window`, `savedInstanceState`, `LazyColumnForIndexed`, `LazyRowFor`, `ScrollableColumn`, `animate(...)`, `pointerMoveFilter`, `drawLayer`, `preferredSize`) are removed/deprecated in modern Compose Multiplatform.
  - **Rule**: Use `ComposeSpotifyDesktop` as a **visual, layout, and UX reference** and implement all components cleanly in modern **Compose Multiplatform**, unless an explicit license is obtained from Gurupreet.
- **Third-Party Notices**:
  - `ComposeSpotifyDesktop`'s `src/main/kotlin/utils/VerticalGrid.kt` and `src/main/kotlin/utils/ModifierExtentions.kt` originate from Google's `android/compose-samples` (**Jetsnack**, Apache-2.0). Include Apache-2.0 attribution if any adapted layout/modifier pattern is used.
  - **Do not bundle** `ComposeSpotifyDesktop/src/main/resources/` assets (`spotify.png`, `spotifydark.png`, or the 22 sample artist/album JPEGs). Replace all branding with Moonlight's own crescent/star brand assets and user-owned/streamed cover art.

---

## 2. Recommended Tech Stack & Module Architecture

Because both `ComposeSpotifyDesktop` and `Moon-light` Android are written in **Kotlin + Jetpack Compose**, building the new Windows app in **Kotlin + Compose Multiplatform (Desktop JVM)** enables direct reuse/porting of Android's pure-Kotlin business logic and UI paradigms without Electron overhead.

| Layer | Technology Choice | Rationale & Parity Role |
| :--- | :--- | :--- |
| **Language & Runtime** | Kotlin `2.x` on JVM `17` / `21` | Matches Android (`Java 17`), enables modern Compose Multiplatform & coroutines. |
| **UI Toolkit** | Compose Multiplatform Desktop (`compose.desktop.currentOs`, Material 3 + custom Spotify dark surfaces) | Direct modern successor to `ComposeSpotifyDesktop`; supports frameless custom title bar, keyboard shortcuts, drag-and-drop, right-click menus, and tray icon. |
| **Audio Engine** | **Dual-player `vlcj` (bundled `libvlc`)** | Plays all Android formats (`mp3`, `m4a`, `aac`, `flac`, `ogg`, `opus`, `wav`) + HTTPS streams (`yt:` URLs); supports two active players for equal-power crossfade (`0–12s`), per-track volume/gain, playback speed (`0.75x–2.0x`), and output device selection. |
| **OS Media Integration** | Windows SMTC bridge (JNI/JNA or lightweight native helper) + `java.awt.SystemTray` | Exposes track metadata, artwork, and hardware media keys (Play/Pause/Next/Prev) in the Windows Volume Flyout & lock screen, plus minimize-to-tray. |
| **Metadata & Tagging** | `jaudiotagger` | Reads/writes ID3v2 (`TIT2`, `APIC`, `WOAS`, `TXXX:MOONLIGHT_LUFS`, `TXXX:MOONLIGHT_TRUE_PEAK`, `TXXX:MOONLIGHT_ANALYSIS_VERSION`), VorbisComment, APEv2, and MP4 tags. |
| **Downloading & Media Ops** | Bundled/on-demand `yt-dlp.exe` + `ffmpeg.exe` / `ffprobe.exe` | Matches Android `SongDownloader`; handles downloads, chapter splitting, MP3 trimming/Xing headers, and PCM decode for R128 loudness measurement. |
| **Networking & LAN Sync** | `java.net.http.HttpClient` / OkHttp + `org.json` / `kotlinx.serialization` + **Ktor CIO** (for LAN sync server) + **JmDNS** | Outbound HTTPS for YTM/Podcasts/Spotify/Updates; embedded Ktor TLS server + mDNS for future LAN sync. |
| **Packaging & CI** | Compose `nativeDistributions` (`Msi`, `Exe` / `jpackage`) + GitHub Actions (`windows-latest`) | Produces self-contained Windows installer + portable ZIP/EXE without requiring user-installed Java. |

### Proposed Multi-Module Gradle Layout
```text
Moon-light-Windows/
├── build.gradle.kts / settings.gradle.kts
├── core-model/          # Pure Kotlin: Track, Playlist, AppSettings, SongEdits, SongNames, MoonlightFile
├── core-library/        # Pure Kotlin: Scanner, SongSearch, SongSimilarity, DuplicateReview, SongMemory, CoverTint, MoonPhase
├── core-audio/          # AudioEngine interface, PlayQueue (Fisher-Yates rounds), SleepTimer, LoudnessMeter (BS.1770), Mp3Trim, Chapters
├── core-network/        # YtMusicBrowse, YtMusicAuth, YtStream, YtSync, PodcastFeed, SpotifyImport, AppUpdate
├── core-sync/           # Future LAN Sync protocol: SyncManifest, DiffEngine, Ktor TLS server/client, mDNS discovery
├── desktop-audio-vlc/   # vlcj dual-player implementation, ReplayGain/LUFS applier, Windows SMTC bridge
├── desktop-downloader/  # yt-dlp / ffmpeg manager, download queue, chapter splitter, cover crop/fit (ThumbnailFit)
└── app-desktop/         # Compose Multiplatform Desktop UI (Spotify Desktop shell, views, theming, tray, packaging)
```

---

## 3. Spotify-Identical Desktop UI Architecture

Inspired directly by **Spotify Desktop** and **`ComposeSpotifyDesktop`** (`src/main/kotlin/main.kt`, `SpotifyHome.kt`, `SpotifySearchScreen.kt`, `SpotifyLibrary.kt`, `SpotifyDetailScreen.kt`), adapted for wide-screen multi-pane desktop ergonomics.

### 3.1 Color & Surface System
Adapt `ComposeSpotifyDesktop/src/main/kotlin/theme/colors.kt` to Spotify's layered desktop palette while supporting Moonlight's **Dynamic Cover Tint** (`dominantRgb` / `computeTint`), **Custom Accent Color**, and **Light Mode**:

- **Spotify Dark Base (Default)**:
  - Window / Outer Chrome Background: `#000000` (deep black frame around floating rounded panels, matching modern Spotify Desktop).
  - Elevated Panels (Sidebar, Main Content Card, Right Panel): `#121212` with `#181818` / `#242424` cards and `#2A2A2A` hover states (`graySurface` from `colors.kt`).
  - Player Bottom Bar: `#000000` or `#181818` subtle top border.
  - Primary Accent: `#1DB954` (`spotifyGreen` from `colors.kt`), overridden dynamically when `coverTint` or custom `accentColor` is enabled in Settings.
  - Text Hierarchy: `#FFFFFF` primary, `#B3B3B3` secondary, `#727272` muted.

### 3.2 Desktop Shell Layout (4-Zone Architecture)

```text
┌───────────────────────────────────────────────────────────────────────────────┐
│ [Moonlight]  [<] [>]   [  🔍 Search songs, artists, or @youtube...   ]   🌙 ⚙ ▬ ▢ ✕ │  <- Top Bar (48-56dp)
├───────────────┬───────────────────────────────────────────┬───────────────────┤
│               │                                           │                   │
│  Home         │   Main Content Viewport (Rounded Card)    │  Right Panel      │
│  Search       │   • Home (Greeting, Quick Grid, Shelves)  │  (Toggleable)     │
│  Your Library │   • Search & Browse (Local + @YTM)        │  • Now Playing    │
│  Podcasts     │   • Library (Playlists/Artists/Albums)    │    (Art, A-B,     │
│  Downloads    │   • Playlist / Album Detail               │     LUFS, YT link)│
│ ───────────── │   • Artist / YTM Browse                   │  • Queue (Up Next)│
│  CONSTELLATIONS│  • Downloads / Imports                   │  • Active Sync /  │
│  [+ Create]   │   • Podcasts / Settings / Credits         │    Downloads      │
│  ♥ Liked      │                                           │                   │
│  🕒 Recent    │                                           │                   │
│  🎵 Playlist 1│                                           │                   │
│  🎵 Playlist 2│                                           │                   │
├───────────────┴───────────────────────────────────────────┴───────────────────┤
│ [Art] Title / Artist ♥ +   |  🔀 ⏮ ▶ ⏭ 🔁   0:42 ━━━━●━━━━━━ 3:18  | 🎤 📋 ⏱ 🔊 ⛶ │  <- Bottom Bar (88dp)
└───────────────────────────────────────────────────────────────────────────────┘
```

#### Zone Details & `ComposeSpotifyDesktop` Mapping
1. **Top Navigation & Custom Frameless Window Title Bar**:
   - **Undecorated Window (`undecorated = true`)** replacing the bright native Windows title bar so the entire top chrome blends seamlessly in `#000000` with the Spotify Dark frame.
   - Left/Center draggable region (`WindowDraggableArea` + double-click to maximize/restore + optional dark border/resize grips) hosting the Moonlight icon, Back / Forward navigation history stack (supports mouse button 4/5 & `Alt+Left`/`Alt+Right`), and centered Spotify-style pill search input (`SpotifySearchBar` upgraded to a real `BasicTextField` that filters local library immediately or queries YouTube Music on `@`).
   - Right cluster: Live **Moon Phase badge** (click to trigger `"Scan the sky"` library rescan), **LAN Sync status pill** (Stage 2), **Settings gear**, and custom Windows-styled **Minimize / Maximize-Restore / Close** caption buttons (`#2A2A2A` hover, `#E81123` close hover).
2. **Left Sidebar (`240dp`–`320dp` resizable, `72dp` compact icon-only collapse mode)**:
   - Replaces `SpotifySideBar` (`250.dp` fixed in `main.kt`).
   - Primary navigation items (`Home`, `Search`, `Your Library`, `Podcasts`, `Downloads`—hideable via `downloadInDock`-equivalent setting).
   - `"Constellations"` (Playlists) header with `+` button (Create Playlist / Import `.moonlight` / Import Spotify) and filter/sort pill.
   - Scrollable list with cover thumbnails, song counts, active-playing green indicator, and right-click context menu (Play, Queue, Edit, Export `.moonlight`, Delete).
   - Virtual entries pinned at top: **All Songs**, **Liked Songs** (`@liked`), **Recently Played** (`@recent`).
3. **Main Content Viewport (Rounded `#121212` surface, `Crossfade` + backstack)**:
   - **Home**:
     - Dominant-color top gradient wash (`horizontalGradientBackground` / vertical fade inspired by `SpotifyHome.kt` + `Moonlight` cover tint).
     - Time-of-day greeting (`"Good evening, <userName>"`) + constellation/star library counts (`X Constellations · Y Stars`).
     - **6-tile Quick-Access Grid** (2×3 compact Spotify-style horizontal tiles with hover-play green button).
     - **Horizontal Shelves** (`SpotifyLaneItem` pattern with hover fade-in & scale-up circular green Play button):
       1. *Constellations* (playlists sorted by recent play)
       2. *Made for You* (All Songs, Liked, Recently Played)
       3. *Podcasts* (followed channel episodes)
       4. *YouTube Music Home* (`FEmusic_home` shelves when online)
   - **Search & Browse (`SpotifySearchScreen` pattern)**:
     - Filter chips: `All`, `Songs`, `Playlists`, `Artists`, `Albums`, `Genres`, `YouTube Music (@)`.
     - Recent searches (up to 3, persisted).
     - Local results using Android's `SongSearch` (accent-folding, Levenshtein typo tolerance, field-weighted ranking, match highlighting).
     - Online `@query` results showing `"Did you mean"`, Artists, and Songs, with click-through to full **Artist Browse** (Songs / Albums / Singles / Videos + pagination + bulk download).
     - Default empty-query state: `"Your Top Genres"` horizontal cards + responsive `"Browse All"` tilted-artwork grid (`SpotifySearchGridItem` pattern using responsive `LazyVerticalGrid(GridCells.Adaptive(180.dp))` instead of hardcoded 6 columns).
   - **Library (`SpotifyLibrary` modernized)**:
     - Interactive filter tabs (`Playlists`, `Artists`, `Albums`, `Genres`), Sort (`Added`, `Title`, `Artist`), Grid/List view switch, plus **Duplicate Review** banner/button.
   - **Playlist / Album / Virtual List Detail (`SpotifyDetailScreen` modernized)**:
     - Scroll-collapsing header (`TopAlbumInfoSection` + `AnimatedToolBar` pattern from `SpotifyDetailScreen.kt`) with dominant color extracted from playlist/album cover (`getDominantColor` / `dominantRgb`).
     - Action bar: Large circular green Play button, Shuffle toggle, In-list search filter (`Ctrl+F`), Multi-select toggle, Edit metadata/cover (with cropper), Export `.moonlight`, and Delete.
     - Table view: `#`, Cover + Title + Artist (with `"Not on this PC"` greyed state for missing refs), Album, Duration, Heart button, hover-play row button, drag-to-reorder handle (for user playlists), `Shift+Click`/`Ctrl+Click` multi-selection bar (`SelectionBar`), and right-click context menu (`Play next`, `Add to queue`, `Play on loop`, `Play similar songs`, `Add to playlist`, `Edit tags`, `Trim MP3`, `Reveal in Explorer`, `Share`, `Delete`).
   - **Downloads & Imports View**:
     - Android Download Wizard states (`Paste URLs` → `Downloading` → `Name/Edit` → `Assign Playlist` → `Chapter Split Choice` → `Complete`).
     - Active batch progress table (`Cancel all`, `Clear`, `"Edit song"` inline rename & cover crop while downloading).
     - Dedicated tabs/cards for **Spotify Embed Import** (`open.spotify.com/embed/...`), **`.moonlight` Import**, and **Tools (`yt-dlp` / `ffmpeg`) installer & updater**.
   - **Podcasts View**:
     - Follow YouTube channels (up to 10 via URL/`@handle`/`UC...`), background 30-min feed polling, episode progress bars, per-channel playback speed (`0.75x–2.0x`), retention policy (`Keep latest 0/3/5/10/20`), auto-download / mark-listened with 5s Undo snackbar.
   - **Settings & Credits View**:
     - Full parity with Android `SettingsScreen` + Desktop options (Library Root path picker, Starfield & Comets toggle, Theme: Dark/Light/Cover Tint/Custom Accent Color Wheel, Crossfade `0–12s`, Loudness Normalization mode/target/clipping/write-tags, Volume Guard & Pause-at-zero, Chapter Source retention, Share Mode, YTM Sign-in WebView/Browser + Playback/Like Sync, Batch `"Fit all covers"`, Duplicate Review, ZIP Backup & Restore, LAN Sync pairing, and **Credits & Licenses**).
4. **Right Side Panel (`300dp`–`360dp`, toggleable like modern Spotify Desktop)**:
   - Tabs: **Now Playing** (large cover art—double-click opens YouTube at `pos - 3s`; A-B Loop markers; Sleep Timer; LUFS/Peak badge; `"Play similar"`), **Up Next Queue** (active round + pending round, drag-to-reorder, remove), and **Activity / Sync**.
   - **Immersive Fullscreen Now Playing (`F11` or expand icon)**: Full-bleed dark canvas with Moonlight's optional animated **Starfield & Comets** (`Starfield.kt`) behind centered cover art and controls.
5. **Bottom Player Bar (`PlayerBottomBar` upgraded, `88dp`)**:
   - Left: `56dp` rounded cover art, Title + Artist (clickable), Like heart, `+` Add to Playlist.
   - Center: Shuffle (Fisher-Yates rounds), Previous, Play/Pause, Next, Repeat (`OFF` → `ALL` → `ONE`), interactive seek bar with `m:ss` timestamps and A-B loop range indicators.
   - Right: Now Playing panel toggle, Queue panel toggle, Sleep Timer menu (`Off / 15m / 30m / 60m / End of track`), Playback Speed / Loudness badge, Volume slider + Mute (`VolumeGuard` indicator if `0%`), Fullscreen toggle.

---

## 4. Android Feature Parity Matrix (`Moon-light v2.00.16` → Windows)

| Domain | Android (`Moon-light`) Features | Windows Desktop Implementation Plan |
| :--- | :--- | :--- |
| **Playback** | Local (`mp3, m4a, aac, flac, ogg, opus, wav`) + `yt:` streams, skip unplayable (`errorStreak`), resume position & queue state | Dual `vlcj` players + JSON resume state (`resume.json`); auto-skip on error. |
| **Queue & Shuffle** | Round-based Fisher-Yates shuffle (`PlayQueue.kt`), Repeat `OFF/ALL/ONE`, per-song loop, swipe/drag reorder | Port `PlayQueue.kt` directly to `core-audio`; drag-reorder + right-click `Play Next`/`Add to Queue`. |
| **Crossfade** | 0–12s equal-power (`sin`/`cos`), skipped on `Repeat.ONE`, A-B loop, end-of-track timer, or `yt:` streams | Dual `vlcj` players fading smoothly via coroutine volume ramp; identical skip rules. |
| **Loudness (R128)** | `off/track/album`, targets `-19/-14/-11 LUFS`, BS.1770 measurement + `ReplayGainReader` + `TXXX:MOONLIGHT_LUFS` MP3 writeback + clipping prevention | Port `LoudnessMeter` & `ReplayGainReader`; decode via `ffmpeg` PCM pipe; apply gain via `vlcj` volume/amplification; write tags via `jaudiotagger`. |
| **A-B Loop & Sleep Timer** | Mark A / B / Clear loop; `15/30/60m` with 20s fade-out + `End of track` | Port `SleepTimer` & `cycleLoop` logic to `core-audio`; display A/B pins on bottom seekbar. |
| **Volume Guard** | Refuse Play at 0% volume (`"Volume is 0"`), optional pause when muted | Check Windows mixer/app volume before `play()` + monitor volume slider/OS audio session. |
| **Library & Playlists** | `Songs/` + `Novel/Audio/`, tag cache, `;` multi-artist split, `song-edits.json` overlay, `user`/`folder`/`curated` playlists, `.deleted/` soft delete, custom cover + crop | Mirror `<root>/Songs`, `<root>/Audio`, `playlists/*.json`, `playlist-covers/`, `song-edits.json`; preserve unknown fields. |
| **Audio & Art Tools** | Lossless MP3 `Mp3Trim` + 7-day `.undo/`, `DuplicateReview` + merge (`Duplicates/`), `ThumbnailFit` smart letterbox crop (`512px` cache) + batch `"Fit all covers"` | Port `Mp3Trim` (pure byte/frame Kotlin!) + `DuplicateReview`; implement `ThumbnailFit` using Skia (`org.jetbrains.skia` bundled with Compose Desktop!). |
| **Search & YTM** | Local ranked typo-tolerant `SongSearch`, `@query` YTM `WEB_REMIX` search, Artist browse, `YtStream` (`ANDROID_VR` probe + `yt-dlp` fallback, 4h cache, prefetch 3), `RDAMVM` radio, optional YTM login & `YtSync` | Port `YtMusicBrowse`, `YtStream`, `YtMusicAuth`, `YtSync` to `core-network`; use embedded WebView2/browser login or cookie import for optional YTM sign-in. |
| **Downloads & Imports** | `yt-dlp` + `ffmpeg` (`160K` songs / `96K` chapters & podcasts), chapter splitting (`Chapters.kt`) + `ChapterSources/`, YouTube playlist import, Spotify Embed import (`open.spotify.com/embed`), `.moonlight` export/import | Bundle/auto-install `yt-dlp.exe` & `ffmpeg.exe`; port `Chapters`, `SpotifyImport`, `MoonlightFile`; support drag-and-drop URLs/files onto the window. |
| **Podcasts** | Up to 10 YouTube channels (`UULF` long-video feed), 30m background check, per-channel retention & `0.75x–2.0x` speed, resume position, notifications | Port `PodcastFeed` & `PodcastManager`; run background `ScheduledExecutorService`/coroutine ticker; Windows toast notifications (`SystemTray`). |
| **Backup & Theme** | Full portable ZIP backup/restore + `compose-settings.json` mirror; Starfield + Comets + Cover Tint + HSV Color Wheel | Port `BackupTool`, `CoverTint`, `MoonPhase`, and `Starfield` Canvas animation; include `song-edits.json` in PC ZIP backups too. |
| **Desktop Extras** | *(PC-specific enhancements)* | Multi-select (`Ctrl`/`Shift`), right-click menus, Explorer reveal, Recycle Bin delete, keyboard shortcuts, SMTC media keys, System Tray. |

---

## 5. Storage Layout & Two-Way Compatibility Contract

To guarantee seamless interoperability with **Moonlight Android**, use `<root>` (default `%USERPROFILE%\Music\Moonlight`, user-configurable) with the exact shared folder structure:

```text
<Moonlight Root>/
├── Songs/                  # Primary downloaded & synced audio files
├── Audio/                  # Optional copy of Android /Novel/Audio/<Folder>/ (read-only fallback)
├── Podcasts/<Channel>/     # Downloaded podcast episodes
├── ChapterSources/         # Optional full chapter-video source MP3s (<sha1>.mp3)
├── Duplicates/             # Songs moved aside during Duplicate Review
├── .undo/                  # 7-day MP3 trim backups
├── playlists/
│   ├── <id>.json           # format: "moonlight-playlist", version: 1 (canonical relative refs)
│   ├── <id>.json.bak       # Previous valid copy
│   └── .deleted/           # Soft-deleted playlists (tombstones for LAN sync!)
├── playlist-covers/        # Cropped custom playlist cover JPEGs
├── song-edits.json         # Non-destructive metadata overrides keyed by lowercase(filename)|size
├── favorites.txt           # Liked songs TSV (column 7 translated via phonePathToRef/refToPhonePath)
├── recents.txt             # Recently played TSV (max 100, column 7 translated)
├── compose-settings.json   # Portable settings & podcast channel subscriptions
└── tools/                  # Optional user-supplied yt-dlp.exe / ffmpeg.exe
```

> **Two Compatibility Gaps Identified in Codebase Research (Must Handle Explicitly)**:
> 1. **`favorites.txt` & `recents.txt` Paths**: Android's `SongMemory.kt` writes Android absolute paths (`/storage/emulated/0/...`) in column 7, whereas `playlists/*.json` use portable relative refs (`Songs/...`, `Audio/...`). Windows must translate via `phonePathToRef()` / `refToPhonePath()` when reading/writing those `.txt` files, and **always transmit canonical `ref`s** over the LAN sync protocol.
> 2. **Backup Completeness**: Android's `SongBackup.kt` omits `song-edits.json` from its `textNames` list. Windows ZIP backup/restore and LAN sync must explicitly include `song-edits.json`.

---

## 6. Future Same-Network (LAN) Sync Architecture (Stage 2)

Designing the data layer cleanly now avoids painful rewrites when combining Android + PC development for LAN sync.

### 6.1 Discovery & Secure Pairing
- **Zero-Config Discovery**:
  - Windows runs **JmDNS** advertising `_moonlight._tcp.local.` with TXT metadata (`deviceName`, `protocolVersion=1`, `deviceId`).
  - Android uses native `NsdManager` to discover Windows (or vice versa), with **manual IP:Port** and **QR Code** fallback if router AP isolation/multicast blocks mDNS.
- **TLS & Trust-On-First-Use (TOFU) Pairing**:
  - Android's `AndroidManifest.xml` enforces `android:usesCleartextTraffic="false"`. Therefore, LAN sync **must use HTTPS / WSS (TLS)** with a self-signed certificate pinned during pairing:
  - **Pairing Flow**: Windows displays a QR code (IP, port, cert SHA-256 fingerprint, one-time 6-digit PIN). Android scans or enters PIN → exchanges Ed25519/HMAC pairing token → both devices store the peer's `deviceId` + cert fingerprint.
- **Windows Firewall**: Installer/first-enable prompts cleanly for private-network inbound permission on the chosen sync port.

### 6.2 Canonical Identity & Sync Manifest
Every syncable entity maps to a platform-neutral **Sync Manifest** served over `GET /api/v1/manifest`:
- **Audio Files (`Songs/`, `Audio/`, `ChapterSources/`)**:
  - Identified by canonical `ref` (`"Songs/Track.mp3"`), `sizeBytes`, `mtimeMs`, and **`sha256`** (cached locally indexed by `path + size + mtime` so unchanged files aren't re-hashed).
  - Content-hash matching detects renames/moves without re-downloading large MP3/FLAC files.
- **Playlists (`playlists/*.json` + `playlist-covers/`)**:
  - Merged by `id` + `updatedAt` timestamp (with user conflict prompt if both sides edited since `lastSyncAt`).
  - Uses `playlists/.deleted/` tombstones (`deletedAt` timestamp) so deleting a playlist on one device doesn't cause the other device to re-upload it.
- **Metadata & Lists (`song-edits.json`, `favorites.txt`, `recents.txt`, `compose-settings.json`, `podcasts`)**:
  - `song-edits.json`: per-track-key merge.
  - `favorites.txt` & `recents.txt`: normalized to `ref` over the wire; set-union / timestamp-ordered merge (capped at 100 recents).
  - `podcasts`: channel list + `seen`/listened `videoId`s + playback position `pos` merged by latest timestamp.

### 6.3 Sync Execution & Safety Flow
1. **Dry-Run Diff & User Preview**: Before transferring bytes, show a Spotify-styled Sync Modal: *"Found Phone / Windows PC on Wi-Fi — +14 songs to PC, +3 songs to Phone, 2 playlist updates, 1 conflict"*.
2. **Resumable Chunked Transfer**: `GET /api/v1/file?ref=...` supporting HTTP `Range` headers and `POST /api/v1/file` streaming into `.staging/` with `sha256` verification before atomic move into `Songs/`.
3. **Safety Backups**: Snapshot overwritten playlists to `.json.bak` and keep a `sync-state.json` per paired `deviceId` (`lastSyncAt`, last known manifest hashes) to support true 3-way deletion detection.

---

## 7. Step-by-Step Implementation Plan

Follow these phases sequentially. Each phase ends with a concrete verification milestone.

### Phase 0: Repository Setup, Build & Credits Scaffolding
1. Initialize the Gradle Kotlin DSL multi-module project inside **`S:\Projects\Moon-light-Windows`** targeting **JVM 17**, **Kotlin 2.x**, and **Compose Multiplatform**. (Initialize git and reconnect remote if needed.)
2. Configure `compose.desktop.application` (`mainClass`, `nativeDistributions` for Windows `Msi` & `Exe`, Moonlight app icon).
3. Set up GitHub Actions workflow (`.github/workflows/build-windows.yml`) running unit tests + Windows installer packaging on `windows-latest`.
4. Add `README.md`, `LICENSE`, and `THIRD_PARTY_NOTICES.md` crediting **Gurupreet (`ComposeSpotifyDesktop`)** and **Android Compose Samples (`Jetsnack`, Apache-2.0)** if applicable.
- **Milestone**: Blank Compose window launches on Windows with custom Moonlight icon and passes CI build.

### Phase 1: Core Data Models & Storage Compatibility Layer (`core-model`, `core-library`)
1. Port Android pure-Kotlin models and utilities: `Track`, `SongNames` (`cleanFolder`, `cleanSongName`), `SongLibrary` (`playlists/*.json` + `.json.bak` + `.deleted/`), `SongEdits`, `MoonlightFile` (`.moonlight` format), `MoonPhase`, and `CoverTint` (`dominantRgb`, `computeTint`).
2. Implement `favorites.txt` and `recents.txt` parser/writer with `phonePathToRef()` / `refToPhonePath()` translation.
3. Implement `LibraryScanner` using `jaudiotagger` + incremental tag cache (`library-cache.json` keyed by `path + size + mtime`), `;` multi-artist splitting, `SongEdits` overlay, and `WatchService` folder watcher (debounced `1500ms`).
4. Implement `SongSearch` (accent folding, Levenshtein typo tolerance, field-weighted ranking) and `DuplicateReview` + `SongSimilarity`.
- **Milestone**: Automated JVM unit tests verify 100% round-trip compatibility reading/writing real `Moon-light` Android folders (`Songs/`, `Audio/`, `playlists/*.json`, `favorites.txt`, `recents.txt`, `song-edits.json`).

### Phase 2: Audio Engine & Playback Core (`core-audio`, `desktop-audio-vlc`)
1. Port `PlayQueue` (Fisher-Yates rounds, `Repeat` `OFF/ALL/ONE`, pending round persistence) and `SleepTimer` (`15/30/60m` with 20s fade + `End of track`).
2. Implement `AudioEngine` backed by **dual `vlcj` `AudioMediaPlayerComponent` instances** (`primary` & `crossfadeSpare`).
3. Implement equal-power crossfade (`0–12s` `sin`/`cos`), A-B loop ticker (`300ms`), playback speed (`0.75x–2.0x`), `VolumeGuard` (refuse play at `0%`, optional pause on mute), and `errorStreak` auto-skip.
4. Implement Windows **SMTC** (System Media Transport Controls) integration for hardware media keys & taskbar/lockscreen metadata + `SystemTray` minimize-to-tray.
5. Persist and restore playback resume state (`resume.json`: current track ID, position `ms`, queue order, shuffle/repeat state).
- **Milestone**: Headless/CLI test or minimal UI plays local MP3/FLAC/OPUS and HTTPS streams with smooth crossfade, A-B looping, and hardware media key response.

### Phase 3: Spotify-Identical Desktop UI Shell & Theme (`app-desktop`)
1. Build the **Theme Engine**: Spotify dark/light palettes (`#000000` / `#121212` / `#181818` / `#1DB954`), dynamic **Cover Tint** animation, custom **HSV Color Wheel** accent picker, and optional animated **Starfield & Comets** canvas (available in Settings).
2. Build the **4-Zone Frameless Window Shell**:
   - **Custom Frameless Title Bar (`undecorated = true`)** integrated directly into the `#000000` Top Bar (`WindowDraggableArea`, double-click maximize/restore, resize edges, Back/Forward history, centered Search Pill, Moon Phase + Scan badge, Settings button, and custom Minimize / Maximize / Close caption buttons matching `#000000` / `#2A2A2A` / `#E81123` hover).
   - Resizable/collapsible **Left Sidebar** (Nav tabs + `"Constellations"` playlist list with covers & context menu).
   - **Main Content Area** with smooth `Crossfade` & navigation backstack.
   - Toggleable **Right Panel** (Now Playing / Up Next Queue / Activity) + **Fullscreen Starfield Now Playing** overlay.
   - **Bottom Player Bar** (`88dp`) with track info, heart, add-to-playlist, Shuffle/Prev/Play/Next/Repeat, interactive seekbar with A-B pins, sleep timer, speed/LUFS indicator, and volume slider.
3. Implement global **Keyboard Shortcuts** (`Space`, `Ctrl+F`, `Ctrl+Left/Right/Up/Down`, `Left/Right` seek, `S/R/L/M/Q`, `Alt+Left/Right`, `F11`, `Esc`) and mouse back/forward buttons.
- **Milestone**: Interactive Spotify-identical desktop shell navigates all views, plays local library tracks, and updates dynamic cover tint & right queue panel smoothly.

### Phase 4: Library Views, Playlist Management, Search & Metadata Tools
1. Implement **Home Screen**: Top dominant-color gradient, greeting + Moon Phase, 6-tile Quick-Access Grid, and horizontal hover-play shelves (*Constellations*, *Made for You*, *Podcasts*).
2. Implement **Search Screen**: Instant local ranked results (`All/Songs/Playlists/Artists/Albums/Genres` chips), recent searches, `"Your Top Genres"` lane, and responsive tilted-art `"Browse All"` grid.
3. Implement **Library & Detail Screens**: Scroll-collapsing header (`SpotifyDetailScreen` UX), `Shift+Click` / `Ctrl+Click` multi-select action bar, drag-and-drop track reordering & drag-to-playlist, playlist create/edit/delete/cover-crop dialog (`ThumbnailFit` via Skia).
4. Implement **Song Context Menu & Tools**: Non-destructive `SongEdits` editor, `Mp3Trim` lossless cutter with 7-day `.undo/`, `DuplicateReview` resolution screen, batch `"Fit all covers"`, and Explorer reveal / Recycle Bin delete.
- **Milestone**: Every local library, playlist, search, edit, trim, and duplicate-merge workflow matches Android behavior.

### Phase 5: YouTube Music Streaming, Downloader, Imports & Podcasts (`core-network`, `desktop-downloader`)
1. Port `YtMusicBrowse` (`WEB_REMIX` search & `FEmusic_home`), `YtStream` (`ANDROID_VR` direct stream probe + 4h cache + 3-track queue prefetch), `YtMusicAuth`, and `YtSync`.
2. Wire `@query` online search in Search Bar, **Artist Browse** screen (Songs/Albums/Singles/Videos + pagination + bulk download), and `"Play similar songs"` (`RDAMVM`) radio.
3. Build **Tool Manager & Download Wizard**: Auto-install/update `yt-dlp.exe` and `ffmpeg.exe`, single/multi-URL paste wizard, chapter detection & splitting (`Chapters.kt` + `ChapterSources/`), `.moonlight` playlist import/export, and **Spotify Embed Import** (`SpotifyImport.kt`).
4. Build **Podcasts Hub**: Port `PodcastFeed` & `PodcastManager` (up to 10 YouTube channels, `UULF` long-video feed, 30m background check, per-channel speed & retention, listened stack, resume positions).
- **Milestone**: Streaming `@query` tracks, downloading YouTube songs/chapters/playlists, importing Spotify embeds, and polling podcasts all work end-to-end.

### Phase 6: Loudness Normalization (R128), Backup/Restore, Packaging & Polish
1. Port `LoudnessMeter` (BS.1770 / EBU R128 + cubic true-peak) & `ReplayGainReader`, using `ffmpeg` background worker to decode tracks into `loudness.tsv` and optionally write `MOONLIGHT_LUFS` / `MOONLIGHT_TRUE_PEAK` frames via `jaudiotagger`.
2. Port **Portable ZIP Backup & Restore** (`BackupTool` / `SongBackup`, plus `song-edits.json`) and `compose-settings.json` auto-mirroring.
3. Implement **In-App Updater** checking GitHub Releases (with SHA-256 verification) and **Startup Dialogs** (Welcome name prompt, What's New, Crash report recovery).
4. Profile startup time, 5,000+ track scrolling (`LazyColumn` keys & thumbnail LRU cache), and memory usage (`libvlc` cleanup on exit), and build signed/unsigned MSI & Portable EXE distributions on `windows-latest` CI.
- **Milestone**: Complete, standalone functional PC version of Moonlight with full feature parity with `Moon-light v2.00.16`, ready to enter combined Android + PC LAN sync development.

### Phase 7: Combined Android + PC Same-Network (LAN) Sync Project (`core-sync` + `Moon-light`)
*(Executed after the standalone PC version is complete and verified.)*
1. Build `core-sync` **Ktor CIO HTTPS/TLS server + client** and **JmDNS** service discovery (`_moonlight._tcp.local.`) in `Moon-light-Windows`.
2. Implement QR/PIN TOFU pairing, certificate fingerprint pinning, and `sync-state.json` tracking.
3. Implement `ManifestBuilder` (cached `sha256` per audio file, playlist `updatedAt` + `.deleted/` tombstones, normalized `favorites`/`recents` refs, `song-edits.json`, `podcasts`).
4. Build the **Sync UI** in Settings / Top Bar (Paired Devices list, Dry-Run Diff Preview dialog, live progress bar with cancel/resume, conflict resolution prompt).
5. Implement the matching `NsdManager` + HTTPS/TLS sync client/server module inside **`S:\Projects\Moon-light` (Android)** using the same `core-sync` protocol specification and update Android's `SongBackup` / `SongMemory` edge cases noted in Section 5.
- **Milestone**: Android and Windows devices on the same Wi-Fi pair via QR/PIN, preview diffs, and bidirectionally sync audio files, playlists, covers, favorites, recents, and edits without data loss or duplicate downloads.
