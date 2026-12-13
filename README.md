# Moonlight for Windows

A desktop music player for Windows built with **Kotlin** and **Compose Multiplatform**, featuring a **Spotify-identical desktop UI** powered by the full feature set of [Moonlight Android](https://github.com/ScellyP/Moon-light).

> See [IMPLEMENTATION_PLAN.md](IMPLEMENTATION_PLAN.md) for the complete multi-phase implementation roadmap (Stage 1: complete PC application; Stage 2: same-network Android ↔ Windows LAN sync).

## Credits & Acknowledgements
- **UI Design Reference**: [ComposeSpotifyDesktop](https://github.com/Gurupreet/ComposeSpotifyDesktop) by **Gurupreet** — referenced for Spotify Desktop Compose layout structure, surface colors, hover-play cards, tilted search cards, and collapsing detail headers.
- **Companion App**: [Moonlight Android](https://github.com/ScellyP/Moon-light) — authoritative specification for playback, round-based shuffle, BS.1770 loudness normalization, YouTube Music streaming/downloading, chapter splitting, podcasts, and portable storage formats.
- See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for full notices.

## Project Modules
- `core-model` — Shared data models, storage refs, settings, and `.moonlight` link schemas
- `core-library` — Library scanner, search, duplicate review, cover tinting, moon phase
- `core-audio` — Queue rounds, sleep timer, BS.1770 loudness meter, lossless MP3 trim, chapters
- `core-network` — YouTube Music browse/stream/sync, podcast feeds, Spotify embed import, updates
- `core-sync` — Same-network (LAN) discovery, TLS pairing, and manifest diff protocol (Stage 2)
- `desktop-audio-vlc` — Dual-player `vlcj` (`libvlc`) audio engine & Windows SMTC bridge
- `desktop-downloader` — `yt-dlp` & `ffmpeg` integration, download wizard, Skia cover fitting
- `app-desktop` — Compose Multiplatform Windows desktop UI & native distribution packaging

## Building & Running (Phase 0)

Prerequisites: **JDK 17+**

```powershell
# Run all unit tests
.\gradlew.bat test

# Launch the desktop app
.\gradlew.bat :app-desktop:run

# Build standalone Windows app image
.\gradlew.bat :app-desktop:createDistributable
```
