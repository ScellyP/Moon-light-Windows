<div align="center">

# 🌙 Moonlight for Windows

**A Spotify-style music player for Windows, built with Kotlin and Compose Multiplatform with a moon-and-stars theme.**

Plays the music on your PC, streams and downloads songs from links or YouTube Music, follows podcast channels, and keeps playlists and songs automatically in sync with your Android phone over Wi-Fi.

![Platform](https://img.shields.io/badge/platform-Windows%2010%2F11-0078D4?logo=windows&logoColor=white)
![Kotlin](https://img.shields.io/badge/native-Kotlin%202.1-7F52FF?logo=kotlin&logoColor=white)
![Compose](https://img.shields.io/badge/UI-Compose%20Desktop-4285F4?logo=jetpackcompose&logoColor=white)
![Build](https://img.shields.io/badge/CI-GitHub%20Actions-2088FF?logo=githubactions&logoColor=white)
![AI-assisted](https://img.shields.io/badge/built%20with-AI%20assistance-8A2BE2)
![Status](https://img.shields.io/badge/status-testing%20%E2%80%A2%20may%20have%20bugs-orange)
![Version](https://img.shields.io/badge/version-v2.1.5-blueviolet)

[Download](https://github.com/ScellyP/Moon-light-Windows/releases) · [Features](#-features) · [Installation](#-installation) · [Phone Sync](#-phone-sync-android--windows) · [Building](#-building-from-source) · [AI disclosure](#-ai-disclosure)

</div>

---

> ⚠️ **Testing Notice:** Moonlight for Windows is still in **testing** and might have bugs. Always keep backups of your music and playlists if you are trying early builds.

## About

Moonlight for Windows is the desktop companion to **[Moonlight for Android](https://github.com/ScellyP/Moon-light)**. It brings Moonlight's playback, round-based shuffle, loudness normalisation, YouTube Music streaming/downloading, podcasts, and portable library folder layout to a Spotify-inspired Windows desktop interface.

It shares the same folder and playlist JSON format as the Android app so your playlists and songs stay compatible across both devices.

## Table of contents

- [Installation](#-installation)
- [Features](#-features)
- [Phone Sync (Android ↔ Windows)](#-phone-sync-android--windows)
- [Updating](#-updating)
- [Your data and song lists](#-your-data-and-song-lists)
- [Tech stack](#-tech-stack)
- [Project structure](#-project-structure)
- [Building from source](#-building-from-source)
- [Testing](#-testing)
- [Release process](#-release-process)
- [Known limitations](#-known-limitations)
- [Legal note](#-legal-note)
- [AI disclosure](#-ai-disclosure)
- [Credits](#-credits)

---

## 📦 Installation

1. Go to [**Releases**](https://github.com/ScellyP/Moon-light-Windows/releases) and download `Moonlight-X.Y.Z.msi` (or the `.exe` installer if `.msi` does not run on your Windows setup).
2. Run the installer and launch **Moonlight**.
3. By default, Moonlight uses `%USERPROFILE%\Music\Moonlight` as your music folder (you can change this anytime in **Settings**).

**Requirements:** Windows 10 or 11 (x64). Building from source requires **JDK 17+** (CI builds with JDK 21).

---

## ✨ Features

### Playback
- **FFmpeg-powered audio engine** with gapless pre-buffering, smooth seeking, and **crossfade** (1–12 seconds, off on repeat-one).
- **Windows media controls & tray**: integrates with Windows Media Session (`SMTC`) for media keys and lock-screen/flyout controls, plus a system tray icon.
- **Volume normalisation**: Off / Track / Album modes with Quiet (-19 LUFS), Normal (-14 LUFS), and Loud (-11 LUFS) targets, background BS.1770 loudness analysis (`LoudnessWorker`), optional loudness tags, ReplayGain fallback, and clipping prevention.
- **A-B repeat** to loop a section of a track.
- **Sleep timer** (stop after N minutes or after the current track) and **pause at zero volume**.
- **Resume support** across restarts.

### Library and organisation
- **Fast incremental library scan** (`LibraryScanner` + `library-cache.json`) with folder watcher (`LibraryWatcher`) for automatic updates when files change.
- **Custom & folder playlists**: create, rename, describe, drag-to-reorder, set/crop custom covers, and batch-pick playlists.
- **Liked songs** and **Recently played** (newest first).
- **Visible "up next" queue** with drag-to-reorder.
- **Shuffle in rounds**: every song plays once in random order before repeating, saved across restarts, with Off / All / One repeat modes.
- **Non-destructive song edits** (`song-edits.json`), **lossless MP3 trimming** with 7-day `.undo/` recovery, and **duplicate review** (`Duplicates/`).
- **Backup & sharing**: full portable `.zip` backup/restore, playlist `.zip` export, and `.moonlight` link-list export/import compatible with Android.

### Download songs & streaming
- **YouTube Music Home & streaming**: browse YouTube Music shelves, stream directly with background read-ahead buffering, and optionally sync plays and likes to your YouTube Music history.
- **YouTube Music search (`@xxx`)**: search artists, albums, singles, and tracks, and bulk-download selections.
- **Spotify playlist import**: paste a public Spotify playlist or album link in Settings to match and download tracks via YouTube Music.
- **Optional downloader (`yt-dlp` + `ffmpeg`)**: off by default; when enabled in Settings, Moonlight fetches `yt-dlp` and `ffmpeg` on demand into `<Moonlight Root>/tools/` and runs the download wizard with tag/cover embedding and chapter splitting.

### Podcasts
- **Podcast channels**: follow YouTube channels, auto-download new episodes (with retention limit), remember playback position, and set playback speed per channel.

### Look and feel
- **Spotify-style Compose Desktop UI** with custom title bar, collapsible left sidebar, right queue/lyrics/info panel, fullscreen Now Playing, and **Moon Phase badge**.
- **Light & dark themes**, **cover-art tinting**, **custom accent colour wheel**, and optional **starfield / twinkling stars / comets**.

---

## 📱 Phone Sync (Android ↔ Windows)

Moonlight for Windows pairs with **[Moonlight for Android](https://github.com/ScellyP/Moon-light)** over your local Wi-Fi using encrypted HTTPS and automatic local discovery (`mDNS`):

1. Turn on **Allow phone sync over Wi-Fi** in **Settings → Phone Sync** on your PC.
2. Optionally set **This PC's name** (and your phone's name on Android) right in Settings.
3. Click **Connect Phone** and scan the QR code (or enter the 6-digit code) in **Moonlight Android → Settings → Phone Sync**.
4. After connecting once, Moonlight automatically syncs your playlists (`playlists/*.json` and deletions) and downloads any missing songs referenced in those playlists between your PC and phone whenever both are on the same Wi-Fi.

---

## 🔄 Updating

Moonlight checks `ScellyP/Moon-light-Windows` GitHub Releases under **Settings → About and updates**. When a newer version is available, it downloads the `.msi` installer, verifies its size and SHA-256 checksum, and launches it (automatically falling back to the `.exe` installer if `.msi` isn't supported on your system).

---

## 🗂 Your data and song lists

Your library lives in `<Moonlight Root>` (default `%USERPROFILE%\Music\Moonlight`), matching Android's folder layout:

```text
Songs/                  downloaded and synced songs
Audio/                  optional copy of Android Novel/Audio/
Podcasts/               downloaded podcast episodes per channel
ChapterSources/         optional full audio kept for chapter playlists
Duplicates/             extra copies moved aside during duplicate review
playlists/              one readable JSON file per playlist (plus .bak and .deleted/)
playlist-covers/        custom cover images for playlists
song-edits.json         non-destructive title, artist, and album overrides
favorites.txt           liked songs (tab-separated)
recents.txt             recently played songs (tab-separated, up to 100)
compose-settings.json   portable settings mirror for Android compatibility
tools/                  optional on-demand yt-dlp.exe and ffmpeg.exe
```

App preferences, caches, and Phone Sync pairing credentials live in `%APPDATA%\Moonlight\`.

---

## 🧰 Tech stack

| Part | Technology |
| --- | --- |
| UI | **Compose Multiplatform Desktop** (`1.7.3`), Material 3 |
| Language / Runtime | **Kotlin 2.1.0**, JVM 17 target (JDK 21 in CI) |
| Audio | **JavaCPP FFmpeg (`7.1-1.5.11`)**, Java Sound, **JNA** (Windows SMTC & tray) |
| Tagging | **jaudiotagger (`3.0.1`)** |
| Phone Sync | **Ktor Netty (`3.0.3`)** with pinned PKCS12 TLS, **JmDNS (`3.6.5`)**, **ZXing (`3.5.4`)** |
| Build / CI | Gradle 8.7 (Kotlin DSL), **GitHub Actions** (`.msi` & `.exe` packaging) |

---

## 📁 Project structure

```text
Moon-light-windows/
├── core-model/             Shared models, MoonlightFile (.moonlight), chapters, ID3 helpers
├── core-library/           Scanner, SongLibrary, SongMemory, SongEdits, BackupManager, Search
├── core-audio/             PlayQueue, PlaybackController, SleepTimer, Loudness, MP3 trim
├── core-network/           YouTube Music browse/stream/sync, Podcasts, Spotify import, AppUpdater
├── core-sync/              Phone Sync server (Ktor TLS), mDNS, QR pairing, playlist/song sync
├── desktop-audio-vlc/      FFmpeg decoder/backend, HTTP stream buffer, Windows SMTC & tray
├── desktop-downloader/     yt-dlp / ffmpeg tool manager, DownloadEngine, LoudnessWorker
├── app-desktop/            Compose Desktop UI, state, settings, .msi / .exe packaging
├── .github/workflows/      build-windows.yml (tests, .msi/.exe build, GitHub Release)
├── IMPLEMENTATION_PLAN.md  Multi-phase architecture & parity notes
├── THIRD_PARTY_NOTICES.md  Design & companion app notices
└── README.md
```

---

## 🔨 Building from source

**Prerequisites:** **JDK 17+** on Windows.

```powershell
git clone https://github.com/ScellyP/Moon-light-Windows.git
cd Moon-light-Windows

# Run all unit & integration tests
.\gradlew.bat test

# Launch the desktop app
.\gradlew.bat :app-desktop:run

# Build standalone Windows app image and installers (.msi / .exe)
.\gradlew.bat :app-desktop:createDistributable :app-desktop:packageMsi :app-desktop:packageExe
```

---

## ✅ Testing

Automated unit and integration tests run across all modules via Gradle (`.\gradlew.bat test`) and in CI on `windows-latest` before packaging.

---

## 🚀 Release process

- Pushes to `main` or `v*` tags trigger `.github/workflows/build-windows.yml`.
- CI runs `.\gradlew.bat test`, builds `:app-desktop:packageMsi` and `:app-desktop:packageExe`, and publishes the installers to GitHub Releases using `moonlight.version` from `gradle.properties` and release notes from `app-desktop/src/main/resources/whats-new.txt`.

---

## ⚠️ Known limitations

- **Testing status:** Moonlight for Windows is still in active testing and may contain bugs.
- **Song edits:** Stored by file name and size, so renaming or replacing an audio file starts its metadata edits fresh.
- **Downloads & streaming:** Depend on `yt-dlp` working with external sites; sites change frequently.
- **Same-network Phone Sync:** Requires both your PC and phone to be on the same Wi-Fi network (and Windows Firewall must allow Moonlight on private networks if prompted).

---

## ⚖️ Legal note

The optional download feature is a general-purpose front end for [yt-dlp](https://github.com/yt-dlp/yt-dlp). Downloading content may violate a website's terms of service or copyright law depending on where you live and what you download. **Only download content you have the right to.** This project does not host or distribute any media and is not affiliated with any streaming service.

---

## 🤖 AI disclosure

This project was built **with AI assistance** as an extension of the Moonlight learning project:

| | |
| --- | --- |
| **Tools** | AI coding assistants used for architecture, Kotlin/Compose Desktop implementation, FFmpeg integration, and Phone Sync |
| **Documentation** | `README.md`, `IMPLEMENTATION_PLAN.md`, and code comments are primarily AI-assisted and reviewed by the owner |
| **Owner's role** | Defined features, UI/UX direction, tested builds on Windows and Android, reviewed diffs, and decided what shipped |
| **Accountability** | The repository owner is responsible for this project's content, accuracy, and fitness for purpose |

---

## 🙏 Credits

- **[Moonlight for Android](https://github.com/ScellyP/Moon-light)** — companion Android app and authoritative specification for playback, playlists, loudness normalisation, podcasts, YouTube Music integration, and storage layout.
- **[ComposeSpotifyDesktop](https://github.com/Gurupreet/ComposeSpotifyDesktop)** by **Gurupreet** — UI layout and design reference for the Spotify-style Compose Desktop interface.
- **[Jetpack Compose Samples (Jetsnack)](https://github.com/android/compose-samples)** by Google LLC — Apache-2.0 layout/modifier pattern reference.
- **[FFmpeg](https://ffmpeg.org)** (via [JavaCPP Presets](https://github.com/bytedeco/javacpp-presets)), **[jaudiotagger](https://bitbucket.org/ijabz/jaudiotagger)**, **[Ktor](https://ktor.io)**, **[JmDNS](https://github.com/jmdns/jmdns)**, **[ZXing](https://github.com/zxing/zxing)**, and **[yt-dlp](https://github.com/yt-dlp/yt-dlp)**.
- See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for full notices.

---

<div align="center">

Made by Chirag · If you like it, a ⭐ helps

</div>
