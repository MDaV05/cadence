<div align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="media/hero-dark.svg" />
    <source media="(prefers-color-scheme: light)" srcset="media/hero-light.svg" />
    <img src="media/hero-dark.svg" alt="Cadence — Freedom of sources for your music library" width="880" />
  </picture>

  <br /><br />

  <a href="https://github.com/MDaV05/cadence/releases"><img src="https://img.shields.io/github/v/release/MDaV05/cadence?style=flat-square&color=6B4EE8" alt="GitHub release" /></a>
  <a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/MDaV05/cadence"><img src="https://img.shields.io/badge/Get_it_on-Obtainium-3A7AFE?style=flat-square&logo=android&logoColor=white" alt="Get it on Obtainium" /></a>
  <a href="https://developer.android.com/about/versions/oreo"><img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android 8.0+" /></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPLv3-4B5563?style=flat-square" alt="License: GPL v3" /></a>

  <br /><br />

  [In Motion](#in-motion) · [Screens](#screens) · [Skins](#skins) · [Features](#features) · [Sources](#supported-sources) · [Quick Start](#quick-start) · [Build](#build-from-source) · [Support](#support)
</div>

---

## In Motion

<table>
  <tr>
    <td width="245" valign="top" align="center">
      <img src="media/demo.gif" alt="Cadence live demo: toggling Subsonic and Local sources, opening Now Playing, and following synced lyrics" width="220" />
    </td>
    <td valign="top">
      <h3>One library across every place your music lives</h3>
      <p>
        Most players force a choice between local files and a single streaming backend. <strong>Cadence</strong> merges your phone's storage, self-hosted music servers, and messaging channels into one fast, offline-ready library.
      </p>
      <ul>
        <li><strong>Switch sources on the fly</strong> — Toggle <strong>Local</strong> and connected servers right under the library tabs, or pick <em>Local only</em>, <em>Server only</em>, or <em>Local + server</em> in settings.</li>
        <li><strong>Keep everything offline-ready</strong> — Pin tracks, albums, or playlists for offline playback, backed by an LRU stream cache so streamed songs replay without network.</li>
        <li><strong>Player built around the artwork</strong> — Dynamic color extraction adapts Now Playing to each cover, paired with timestamped lyrics and six switchable UI skins.</li>
      </ul>
      <p>
        <kbd>Android 8.0+</kbd> <kbd>Jetpack Compose</kbd> <kbd>Media3</kbd> <kbd>Room</kbd> <kbd>FOSS / GPL-3.0</kbd>
      </p>
      <p>
        <a href="https://mdav05.github.io/cadence/"><strong>Interactive Theme Explorer</strong></a> ·
        <a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/MDaV05/cadence"><strong>Install via Obtainium</strong></a> ·
        <a href="https://github.com/MDaV05/cadence/releases"><strong>Download Latest APK</strong></a>
      </p>
    </td>
  </tr>
</table>

---

## Screens

<div align="center">
  <table>
    <tr>
      <td align="center" width="25%">
        <img src="media/library.png" alt="Unified Library with interactive source switcher" width="188" />
        <br /><br />
        <strong>Unified Library</strong>
        <br />
        <sub>Live source chips &amp; docked mini player</sub>
      </td>
      <td align="center" width="25%">
        <img src="media/now-playing.png" alt="Now Playing with dynamic album-art palette" width="188" />
        <br /><br />
        <strong>Now Playing</strong>
        <br />
        <sub>Dynamic cover palette &amp; lyric preview</sub>
      </td>
      <td align="center" width="25%">
        <img src="media/lyrics.png" alt="Full-screen synced lyrics" width="188" />
        <br /><br />
        <strong>Synced Lyrics</strong>
        <br />
        <sub>Embedded tags, server lyrics &amp; LRCLIB</sub>
      </td>
      <td align="center" width="25%">
        <img src="media/analog-turntable.png" alt="Analog turntable skin" width="188" />
        <br /><br />
        <strong>Analog Skin</strong>
        <br />
        <sub>Spinning vinyl layout &amp; serif display</sub>
      </td>
    </tr>
  </table>
</div>

---

## Skins

Six curated presets reshape accent colors, typography, corner geometry, and player layout — or build your own in **Settings → Appearance → `+ New theme`**. Click any card to preview its screenshots interactively:

<div align="center">
  <table>
    <tr>
      <td align="center" width="16.6%">
        <a href="https://mdav05.github.io/cadence/#iris">
          <picture>
            <source media="(prefers-color-scheme: dark)" srcset="media/skin-iris-dark.svg" />
            <source media="(prefers-color-scheme: light)" srcset="media/skin-iris-light.svg" />
            <img src="media/skin-iris-dark.svg" alt="Iris theme — Standard" width="136" />
          </picture>
        </a>
      </td>
      <td align="center" width="16.6%">
        <a href="https://mdav05.github.io/cadence/#spotify">
          <picture>
            <source media="(prefers-color-scheme: dark)" srcset="media/skin-spotify-dark.svg" />
            <source media="(prefers-color-scheme: light)" srcset="media/skin-spotify-light.svg" />
            <img src="media/skin-spotify-dark.svg" alt="Spotify theme — Outfit · Pill" width="136" />
          </picture>
        </a>
      </td>
      <td align="center" width="16.6%">
        <a href="https://mdav05.github.io/cadence/#applemusic">
          <picture>
            <source media="(prefers-color-scheme: dark)" srcset="media/skin-applemusic-dark.svg" />
            <source media="(prefers-color-scheme: light)" srcset="media/skin-applemusic-light.svg" />
            <img src="media/skin-applemusic-dark.svg" alt="Apple Music theme — Sans · Apple" width="136" />
          </picture>
        </a>
      </td>
      <td align="center" width="16.6%">
        <a href="https://mdav05.github.io/cadence/#analog">
          <picture>
            <source media="(prefers-color-scheme: dark)" srcset="media/skin-analog-dark.svg" />
            <source media="(prefers-color-scheme: light)" srcset="media/skin-analog-light.svg" />
            <img src="media/skin-analog-dark.svg" alt="Analog theme — Fraunces · Vinyl" width="136" />
          </picture>
        </a>
      </td>
      <td align="center" width="16.6%">
        <a href="https://mdav05.github.io/cadence/#studio">
          <picture>
            <source media="(prefers-color-scheme: dark)" srcset="media/skin-studio-dark.svg" />
            <source media="(prefers-color-scheme: light)" srcset="media/skin-studio-light.svg" />
            <img src="media/skin-studio-dark.svg" alt="Studio theme — Mono · Sharp" width="136" />
          </picture>
        </a>
      </td>
      <td align="center" width="16.6%">
        <a href="https://mdav05.github.io/cadence/#nocturne">
          <picture>
            <source media="(prefers-color-scheme: dark)" srcset="media/skin-nocturne-dark.svg" />
            <source media="(prefers-color-scheme: light)" srcset="media/skin-nocturne-light.svg" />
            <img src="media/skin-nocturne-dark.svg" alt="Nocturne theme — Fraunces · Pill" width="136" />
          </picture>
        </a>
      </td>
    </tr>
  </table>
</div>

---

## Features

- **Unified albums & artists** — Group tracks under the same album and artist across local storage and remote servers, with instant per-source offline filtering.
- **Downloaded tracks join local** — Offline downloads carry a downloaded badge and automatically participate in local-only browsing, shuffle, and search.
- **Audio tuning & queue control** — Gapless playback, ReplayGain normalization, 5-band equalizer + bass boost, drag-to-reorder queue, *Play next*, sleep timer, home screen widgets, and Android Auto.
- **Rich & editable metadata** — Synced lyrics (Subsonic/OpenSubsonic servers, embedded MP3/FLAC/MP4 tags, and LRCLIB), Wikipedia artist bios & images, MusicBrainz cover art, and an in-app metadata & artwork editor.
- **Scrobbling & personal mixes** — ListenBrainz scrobbling with an offline queue, custom-cover playlists, and smart mixes.

---

## Supported Sources

| Source | Notes | Status |
| :--- | :--- | :--- |
| **Local storage** | Device audio via MediaStore (`MP3`, `FLAC`, `M4A`, `OGG`, …) | Tested |
| **Subsonic / OpenSubsonic** | Navidrome, Gonic, Airsonic, Ampache | Tested |
| **Telegram** | Audio synced from chats & channels | Tested |
| **Jellyfin** | Self-hosted media server | Implemented (untested) |
| **Emby** | Self-hosted media server | Implemented (untested) |
| **Plex** | Plex Media Server (token / link auth) | Implemented (untested) |
| **Bale** | `bale.ai` bot & channel music (incremental sync) | Implemented (untested) |

---

## Quick Start

1. **Install Cadence**
   - **Recommended:** Add via **[Obtainium](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/MDaV05/cadence)** (optional APK regex: `cadence-.*-release\.apk`).
   - **Manual:** Grab the latest `cadence-<version>-release.apk` (and optional `.sha256` checksum) from [GitHub Releases](https://github.com/MDaV05/cadence/releases).
2. **Add your music**
   - **Local music:** Grant audio permission in **Library** and your tracks appear immediately.
   - **Remote servers:** Open **Settings → Server → `+ Add server`**, choose a source, and tap **`Save & sync`** (or `Save & test` / Plex link).
3. **Pick a library mode** in **Settings → Server** (*Local files only*, *Server (API) only*, or *Local + server*).

---

## Build From Source

Requirements: **JDK 17+**, **Android SDK** (`compileSdk 36`, `minSdk 26` / Android 8.0).

Cadence defines two `distribution` product flavors:
- **`github`** — includes the in-app GitHub release self-updater and Firebase Crashlytics.
- **`fdroid`** — omits both the self-updater and Firebase/Google Services for pure FOSS builds (builds without `google-services.json`).

<details>
<summary><strong>Gradle build, test commands &amp; technical notes</strong></summary>

```bash
git clone https://github.com/MDaV05/cadence.git
cd cadence
chmod +x gradlew

# GitHub flavor (self-updater + Crashlytics)
./gradlew assembleGithubDebug
# -> app/build/outputs/apk/github/debug/app-github-debug.apk

# F-Droid flavor (pure FOSS, no self-updater or Crashlytics)
./gradlew assembleFdroidDebug
# -> app/build/outputs/apk/fdroid/debug/app-fdroid-debug.apk

# Build both debug flavors
./gradlew assembleDebug
```

**Unit tests** (specify the flavor explicitly; `:app:testDebugUnitTest` is ambiguous across flavors):

```bash
./gradlew :app:testGithubDebugUnitTest
./gradlew :app:testFdroidDebugUnitTest
```

**Technical notes:**
- `github` sets `BuildConfig.ENABLE_UPDATER = true` (`app/src/github/AndroidManifest.xml`) and applies `google-services` + `firebase-crashlytics`; `fdroid` sets `BuildConfig.ENABLE_UPDATER = false`.
- `BaleSource` (`ServerType.BALE`) uses the Bale Bot API `getUpdates`, which only returns recent unconfirmed updates within a 100-update window; Cadence appends new tracks incrementally on each sync.

</details>

---

## Contributing

If you think a feature is needed, get to work!

1. Issues and pull requests are welcome on the [issue tracker](https://github.com/MDaV05/cadence/issues/new). Use lowercase conventional commit prefixes (`feat:`, `fix:`, `ui:`, `data:`, `sec:`, `build:`, `docs:`, `chore:`) matching existing history. By contributing, you agree your work lands under GPL v3.0.
2. Or fork the repo and make Cadence your own.

## Support

- **Bugs & questions:** [Open an issue](https://github.com/MDaV05/cadence/issues/new). In the app, **Settings → About → Copy debug info** generates a paste-ready, secret-free diagnostic summary.
- **Direct contact:** [Telegram (@MDaV05)](https://t.me/MDaV05).

## License

[GNU General Public License v3.0](LICENSE) — free to use, share, and modify; derivatives must stay open under the same terms.

## Donate

If Cadence is useful to you, crypto donations are welcome:

- **BNB Smart Chain:** `0x57Ff65FB4b773F15BdfB507086facd28d8D7d049`
- **Bitcoin:** `bc1qeepyu36y79jw0nn4fyrkhppuppsdgvc6svxu36`
