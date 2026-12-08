# Changelog

## 0.19.1

- **Now Playing UI & Skip Stability**:
  - **Spotify layout**: centered the `"PLAYING FROM ALBUM"` header cleanly against the album cover with a balanced top-bar spacer, scaled cover art to the viewport width (`<= 350dp`), and balanced vertical spacing down to the bottom inset so there is no dead bottom void (`NowPlayingScreen`).
  - **Skip & metadata stability**: retained the resolved track state and dynamic album-art accent across track transitions with smooth 250ms backdrop color animation, kept Like/Download slots anchored, fixed single-line title/lyric truncation with fixed-height album/artist/lyric slots across Standard/Iris and Turntable skins, and kept the play/pause button active during transient `STATE_BUFFERING` (`NowPlayingScreen`, `ExternalAudio`, `PlayerConnection`).
- **"Open with" Audio Playback**:
  - Registered `android.intent.action.VIEW` intent filters (`content` / `file` schemes, `audio/*` and `ogg`/`flac`/`itunes` MIME types) on `MainActivity` so Cadence appears in the system app chooser for audio files (`AndroidManifest.xml`).
  - Added `ExternalAudio` URI/metadata extraction (`OpenableColumns.DISPLAY_NAME`, `MediaMetadataRetriever` title/artist/album/embedded art) queued via `StartupCommandBuffer` (`PlayerConnection.playExternalItem`) so cold and warm launches jump straight to `NowPlayingScreen` and render embedded cover art (`MainActivity`, `AppNav`, `NowPlayingScreen`).
- **Docs & CI**:
  - Replaced the floated `In Motion` demo GIF in `README.md` with a 2-column table so bullet markers no longer overlap the frame, and updated `.github/workflows/release.yml` to a valid `actions/checkout` SHA (`v4.3.1`).

## 0.19.0

- **"Nocturne" theme**: warm brass accent on aged paper (light) and
  charred walnut (dark), Fraunces serif display type, pill-shaped
  controls. The first brass-on-black look in the built-in set.
- **Build, Release & Flavors**:
  - Scoped `google-services` and `firebase-crashlytics` plugins and dependencies to `github` builds so `fdroid` builds stay pure FOSS, dropped Firebase Analytics, included `github` in aggregate `lint` and `test` tasks, and updated the local fallback `versionName` to `0.19.0` (`app/build.gradle.kts`, `CadenceApp`).
  - Added `.sha256` checksum generation and upload alongside release APKs in `.github/workflows/release.yml`, and added 1-tap Obtainium support in `README.md`.
- **Security & Network Hardening**:
  - Hardened the `github` self-updater with app-private APK staging (`filesDir/updates`), signing certificate and package verification, trusted GitHub HTTPS redirect checks, SemVer-aware tag comparison, and reactive `UpdateDownloadState` progress and failure reporting (`UpdateChecker`, `CadenceApp`, `AppNav`, `AboutTab`).
  - Blocked automatic `https://` to `http://` secondary URL failover unless explicitly opted in via the `Allow HTTP fallback` toggle (`ServerUrls`, `Prefs`, `AddServerSheet`).
  - Isolated widget transport broadcasts in an unexported `WidgetActionReceiver`, guarded `Release notes` links to `https://`, and made external `startActivity` launches fail safely (`AndroidManifest.xml`, `Screens`).
  - Hardened `TelegramStreamProxy` HTTP header bounds, exception handling, byte-range clamping, and socket lifecycle; replaced API 33 `InputStream.readNBytes` with API 26-safe `MetadataHttpClient.readBounded`.
- **Sources, Sync, Downloads & Room Database**:
  - Propagated HTTP/JSON errors out of `EmbyLikeSource`, `PlexSource`, and `SubsonicSource`, improved artist metadata parsing, resolved `PlexSource.downloadUrl()` directly from track `Part` metadata, and pruned dead `search()` / server `scan()` stubs.
  - Hardened `BaleSource` with on-demand `getFile` resolution (30-minute TTL cache), URL-encoded query parameters, same-origin redirect guards, incremental append/merge sync without deleting tracks outside the 100-update `getUpdates` window, and clearer setup defaults/validation.
  - Fixed `TelegramManager` startup retries, error propagation, uncapped chat/audio pagination, bounded async queue handling, and `TelegramSource` cold-start readiness guards.
  - Fixed `DownloadWorker` drain-lock races, retry backoff, and transcode metadata persistence; cleaned orphan `RUNNING` download rows on startup; and added reactive mode-filtered `LibraryRepository` flows.
  - Gated `LocalSource` `GENRE` queries on API 30+ and preserved `trackNumber`; added dual-URL failover, track relinking across `albumKey` moves, ReplayGain skip stamps, audio permission guards, `SyncWorker` retry/cancellation handling, and orphan `lyrics` / `track_art_override` / cover file cleanup.
- **Playback, UI, Theme & Widgets**:
  - Cleaned `FallbackDataSource`, made `StreamCache` clear/rebuild safe, opted into Media3 `@UnstableApi`, fixed playback retry loops, `onDestroy` state/art cleanup, ReplayGain + fade coordination, listen timer, startup queue handling, and `MainActivity` `MEDIA_PLAY_FROM_SEARCH` intent registration.
  - Fixed WCAG `onPrimary` and light-mode skin accents, dark-mode `outline` / `outlineVariant` contrast, `Fraunces` optical size, system bar polarity preservation on `NowPlayingScreen`, scrimmed album art backdrop, `SeekBar` / pager / `mediaId` keys, and Apple skin `"View album"` `albumNorm` navigation.
  - Added adaptive `NavigationRail` (`>= 840dp`) and reactive `UpdatePopup` download UI (`AppNav`), reactive mode-aware `HomeScreen` shelves with live hour-tick greeting clock, lazy `LibraryScreen` tabs with reactive album covers and host-scoped Snackbars, `rememberSaveable` UI/dialog state, bottom FAB clearance in `PlaylistScreens` with background cover deletion, and `48dp` touch targets and `Role.Switch` `toggleable` semantics across download badges, Smart Mixes, Liked Songs, and Settings.
  - Fixed home screen widget layout (`WidgetActionReceiver`, `PlayerWidget`, `LargePlayerWidget`), placeholder/badge contrast, density-scaled rounded art, `goAsync()` timeout safety, and lifecycle cleanup.

## 0.18.0

- **Downloads v2**:
  - Persistent download queue backed by Room schema v18 (`MIGRATION_17_18` adds `totalBytes`, `enqueuedAt`, `priority`, `attempts`, `batchId`, and `nextAttemptAt` on `downloads`, plus `sizeBytes` on `tracks`).
  - Single drain-loop `DownloadWorker` with queue reordering, pause/resume/cancel controls, per-row retry backoff (`15s` / `1m` / `5m`), per-source pacing (`1s` Telegram/Bale, `250ms` others), and byte-weighted progress scoped to the active batch.
  - Foreground download progress notification (Pause/Resume and Cancel all actions) and completion summary notice linking directly to Downloads.
  - Failure triage grouped by cause (`Connection problem`, `Sign-in expired`, `Server error`, `Track removed or moved`, `Not enough space`, `Download failed`) with one-action fixes per group, global download chip above the mini player, tappable per-track download badges across views, storage forecasts, and one-shot Wi-Fi/metered download prompts.
- **Smart Playlists**:
  - Five local rule-based presets capped at 100 tracks each: **Most played**, **Recently added**, **Recently played**, **Never played**, and **Offline ready**.
- **Subsonic & Embedded Lyrics**:
  - Subsonic / OpenSubsonic server lyrics (`getLyricsBySongId` synced and plain, plus legacy `getLyrics` fallback), requesting with raw remote song IDs and a one-shot repair pass.
  - Local embedded lyrics parsing (`LyricsTagReader`) for MP3 ID3v2.3/v2.4 `USLT` (including UTF-16 descriptors), FLAC `VORBIS_COMMENT` `LYRICS=`, and MP4/M4A `©lyr` atoms.
- **Playback & Home Polish**:
  - Added an **End of track** sleep timer option, end-of-track listen gating, and tappable home download badges.

## 0.17.5

- **Network Failover Fixes**:
  - Alternate URLs are now actually tried during sync, ping, and playback instead of being replaced by the cached active URL.
  - The active URL is forgotten when the network changes, so returning to Wi-Fi re-probes the LAN address instead of retrying the public one.
  - Downloads switch to the alternate URL after a connection failure and retry.

## 0.17.4

- **Cross-Source Library Deduplication**:
  - Songs, search, album, artist, liked, and home-shelf lists now merge the same recording from local storage and remote servers instead of showing duplicates.
  - Local files and downloaded copies are preferred for playback; play counts, favorites, track numbers, and artwork metadata are combined.
  - Library, album, and liked counts now count unique tracks, and starring a merged track updates every source that has it.

## 0.17.3

- **Modern Home Screen Widgets**:
  - **Compact Player Bar (4x1 / 4x2)**: Sleek, responsive bar widget featuring rounded album art, bold track title, artist name, and modern playback controls (previous, play/pause, next).
  - **Large Showcase Player Card (4x2 / 3x3)**: Premium card widget showcasing prominent album cover art, track info, branded Cadence badge, and spacious touch-friendly transport buttons.
  - **Album Art & Artwork Pipeline**: Direct integration with Coil image loader with automatic software bitmap decoding and safe anti-aliased corner rounding, staying safely below Android's RemoteViews Binder memory limits.
  - **One-Tap App Launch**: Tapping the widget body, album art, or title smoothly launches Cadence directly into Now Playing.
  - **Modern Android 12+ (API 31+) Compatibility**: Exported provider declarations, responsive target cell width/height metadata, and immutable pending intents ensuring full compatibility with modern home screen launchers.

## 0.17.2

- **Metadata Architecture Modernization & Hardening**:
  - **Unified `MetadataHttpClient`**: Consolidated external HTTP logic across LRCLIB, Wikipedia, MusicBrainz, and ListenBrainz into a single resilient, memory-safe client.
  - **Memory DOS Protection**: Strict 2MB stream bounding (`readNBytes(2MB)`) enforced on lyrics fetching, eliminating potential out-of-memory risks from malformed or excessive upstream payloads.
  - **RFC 3986 URL Encoding**: Standardized `%20` query and path encoding to resolve intermittent search misses on lyrics and metadata providers.
  - **MusicBrainz Rate Limiting**: Built-in thread-safe rate limiter enforcing the mandatory $\ge 1000\text{ms}$ delay between outbound MusicBrainz API calls, avoiding HTTP 503 IP bans during background metadata syncs.
  - **Persistent Offline Album Art**: Resolved Cover Art Archive URLs are now stored directly in Room (`artPath` on `AlbumEntity`), eliminating duplicate network requests on app restarts and ensuring instant offline cover rendering.
  - **Cleaner Test Suite**: Added deterministic socket-level unit tests for metadata HTTP redirection, bounding, and rate-limiting while purging obsolete live-network tests.

## 0.17.1

- **Interactive Library Source Switcher**:
  - Modern horizontal filter bar right beneath library tabs replaces the legacy static offline button.
  - One-tap toggle for Local files and individual remote servers with smooth animations and haptic feedback.
  - Single-source guard ensures at least one source remains active at all times.
  - Long-press menu on server chips to switch between "All Content (Online + Offline)" and "Downloaded Only" with a badge indicator.
- **Download Hardening & Audio Integrity Sniffing**:
  - Room migration v17 adds persistent `errorText` tracking for download diagnostics.
  - Pre-flight header sniffing (first 4KB) verifies downloaded content is genuine audio, rejecting server HTML/auth error bodies before saving.
  - Exponential backoff retry logic and queue repair mechanisms for interrupted downloads.
- **Search Reversion**:
  - Removed experimental online search (YouTube Music & SoundCloud) to preserve native library search speed and reliability.

## 0.17.0

- **Universal Online Search (YouTube Music & SoundCloud)**:
  - Search beyond your local library across YouTube Music (InnerTube) and SoundCloud concurrently.
  - Direct tap-to-stream playback with instant audio resolution.
  - Save online tracks into custom playlists or download them directly to local disk for offline playback.
  - Quick filter chips to toggle between All sources, YouTube Music, and SoundCloud.
- **Interactive Library Source Switcher**:
  - Modern horizontal filter bar right beneath library tabs replaces the legacy static offline button.
  - One-tap toggle for Local files and individual remote servers with smooth animations and haptic feedback.
  - Single-source guard ensures at least one source remains active at all times.
  - Long-press menu on server chips to switch between "All Content (Online + Offline)" and "Downloaded Only" with a badge indicator.
- **Download Hardening & Audio Integrity Sniffing**:
  - Room migration v17 adds persistent `errorText` tracking for download diagnostics.
