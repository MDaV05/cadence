# Cadence

A light, fast, native Android music player for your own library — freedom of sources for your music library.

[![GitHub release](https://img.shields.io/github/v/release/MDaV05/cadence)](https://github.com/MDaV05/cadence/releases) [![Get it on Obtainium](https://img.shields.io/badge/Get_it_on-Obtainium-3A7AFE?logo=android&logoColor=white)](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/MDaV05/cadence) [![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)

## Features

- **Multi-source streaming** — local files, Subsonic (Navidrome, Gonic, Airsonic…), Jellyfin, Emby, Plex, Telegram, and Bale (`BaleSource` / `ServerType.BALE`, `bale.ai` bot & channel music; Bot API `getUpdates` only returns recent unconfirmed updates within a 100-update window, which Cadence appends incrementally on sync)
  (**only Telegram and Subsonic are tested thus far**)
- **Interactive source switcher** — Toggle local files and remote servers dynamically right under library tabs, with fast per-server offline filtering
- **Three library modes** — local files only, remote servers only, or unified hybrid
- **Unified library** — sync your songs under their album and artist, even if they're from multiple sources
- **Offline first** — per-track/album/playlist downloads, plus an LRU stream cache so streamed songs replay without network
- **Downloaded tracks join the local set** — shown with a downloaded badge and included in local browsing, offline-only mode, shuffle, and search
- **Full queue control** — play next, add to queue, drag-reorder, repeat, shuffle
- **Sound tuning** — ReplayGain normalization, 5-band equalizer + bass boost, gapless playback
- **Rich metadata** — synced lyrics (LRCLIB, Subsonic/OpenSubsonic servers, and embedded MP3/FLAC/MP4 tags), artist bios and images (Wikipedia), MusicBrainz-backed art
- **Editable metadata** — change or add song, album, or artist metadata, from names to pictures
- **Scrobbling** — ListenBrainz with offline queue
- **Personal** — playlists with custom covers, smart playlists & mixes, themes, sleep timer, widgets, Android Auto

## Quick Start

1. Install via **[Obtainium](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/MDaV05/cadence)** (or add `https://github.com/MDaV05/cadence` directly in Obtainium; optional APK filter `cadence-.*-release\.apk`), or grab the latest `cadence-<version>-release.apk` (and optional `.sha256` checksum) from the [releases page](https://github.com/MDaV05/cadence/releases).
2. Open the app:
   - **Local music** — grant audio access in Library and you're done.
   - **Server music** — Settings → Server → `+ Add server` → choose Subsonic, Jellyfin, Emby, Plex, Telegram, or Bale → `Save & sync` (or `Save & test` / Plex link).
3. Pick a library mode in Settings → Server (`Local files only` / `Server (API) only` / `Local + server`).

## Build From Source

Requirements: JDK 17, Android SDK (`compileSdk 36`, `minSdk 26`).

Cadence defines two `distribution` product flavors:
- **`github`** — includes the in-app GitHub release self-updater (`BuildConfig.ENABLE_UPDATER = true`, `app/src/github/AndroidManifest.xml`) and Firebase Crashlytics (`google-services` + `firebase-crashlytics` plugins).
- **`fdroid`** — omits both the self-updater (`BuildConfig.ENABLE_UPDATER = false`) and Firebase/Google Services for pure FOSS builds.

```bash
git clone https://github.com/MDaV05/cadence.git
cd cadence
chmod +x gradlew

# GitHub flavor (self-updater + Crashlytics)
./gradlew assembleGithubDebug
# APK lands in app/build/outputs/apk/github/debug/app-github-debug.apk

# F-Droid flavor (pure FOSS, no self-updater or Crashlytics)
./gradlew assembleFdroidDebug
# APK lands in app/build/outputs/apk/fdroid/debug/app-fdroid-debug.apk
```

Running `./gradlew assembleDebug` builds both debug flavors into `app/build/outputs/apk/{github,fdroid}/debug/`.

Tests (specify the flavor explicitly; `:app:testDebugUnitTest` is ambiguous across flavors):

```bash
./gradlew :app:testGithubDebugUnitTest
./gradlew :app:testFdroidDebugUnitTest
```

## Contributing

If you think a feature is needed, get to work! 
1. Issues and pull requests are welcome — [issue tracker](https://github.com/MDaV05/cadence/issues/new). Lowercase conventional messages (`feat:`, `fix:`, `ui:`, `data:`, `sec:`, `build:`, `docs:`, `chore:`), matching existing history. By contributing, you agree your work lands under the project's license below.
2. Create your own fork and change the app to your liking!
   
## License

[GNU General Public License v3.0](LICENSE) — free to use, share, and modify; derivatives must stay open under the same terms.

## Support

Questions or bug reports: [open an issue](https://github.com/MDaV05/cadence/issues/new).  
The About tab → "Copy debug info" produces a paste-ready, secret-free summary to attach.  
For direct communications, reach me through [Telegram](https://t.me/MDaV05).

## Donate

If Cadence is useful to you, crypto donations are welcome:

- **BNB Smart Chain:** `0x57Ff65FB4b773F15BdfB507086facd28d8D7d049`
- **Bitcoin:** `bc1qeepyu36y79jw0nn4fyrkhppuppsdgvc6svxu36`
