# Product

<!-- impeccable:product-schema 1 -->

## Platform

android (with static web showcase in `site/`)

## Stack

static HTML/CSS/JS (`site/`, zero-build, deployed via GitHub Pages)

## Users

Android listeners who keep music across local device files, self-hosted servers (Subsonic/OpenSubsonic, Jellyfin, Emby, Plex), and messaging channels (Telegram, Bale), and want one fast, customizable offline-capable player.

## Product Purpose

Cadence unifies local audio and remote music sources into one library with gapless Media3 playback, offline caching, synced lyrics, editable metadata, and six switchable UI skins. The `site/` showcase lets prospective users interactively inspect every theme and screen before installing.

## Positioning

Freedom of music sources without giving up native Android speed, offline reliability, or visual personalization (6 distinct skins that change typography, corner radii, and Now Playing layouts—like Analog's spinning turntable).

## Capabilities and Constraints

- 6 built-in themes in `Theme.kt`: `Iris`, `Spotify`, `Apple Music`, `Analog`, `Studio`, `Nocturne`, plus custom user themes.
- Tested sources: Local storage, Subsonic/OpenSubsonic, Telegram. Implemented (untested): Jellyfin, Emby, Plex, Bale.
- Two distribution flavors: `github` (self-updater + Crashlytics) and `fdroid` (pure FOSS).
- `README.md` on GitHub strips scripts/styles, so interactive theme switching lives in `site/` (GitHub Pages) linked from `README.md`.

## Brand Commitments

- Name: Cadence (`com.cadence.music`), GPL-3.0 licensed.
- Signature icon: `#E8EDF2` eighth-note glyph on `#101418` squircle; brand Iris violet (`#6B4EE8` light / `#9D8BFF` dark).
- Honest labeling: distinguish tested sources from implemented/untested sources; never invent fake metrics or testimonials.
