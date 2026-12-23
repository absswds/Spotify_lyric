<div align="center">

# Lyrics Card

Real-time synced Spotify lyrics in Android's native **MediaStyle notification**, **control-center card**, **lock screen**, and vendor **"island" capsules** — paired with an Apple Music / Lyricify-style player featuring word-by-word sweep and simultaneous duet, harmony, and chorus display. **No root, no modified Spotify.**

[![Release](https://img.shields.io/github/v/release/absswds/Spotify_lyric?style=flat-square&logo=github)](https://github.com/absswds/Spotify_lyric/releases)
[![Build](https://img.shields.io/github/actions/workflow/status/absswds/Spotify_lyric/android.yml?style=flat-square&logo=githubactions&label=build)](https://github.com/absswds/Spotify_lyric/actions/workflows/android.yml)
[![API](https://img.shields.io/badge/Android-API%2026%2B-3DDC84?style=flat-square&logo=android&logoColor=white)](https://developer.android.com/about/versions/oreo)
[![Spotify](https://img.shields.io/badge/Spotify-Android%20Remote-1DB954?style=flat-square&logo=spotify&logoColor=white)](https://developer.spotify.com/documentation/android)
[![License](https://img.shields.io/badge/License-Apache%202.0-blue?style=flat-square)](LICENSE)

**English** · [简体中文](README-zh.md) · [繁體中文](README-zh-TW.md) · [日本語](README-ja.md)

[Preview](#preview) · [Features](#features) · [Quick Start](#quick-start) · [Permissions](#permissions) · [FAQ](#faq--troubleshooting) · [Architecture](#architecture) · [Compliance](#content-sources--compliance)

</div>

---

> [!WARNING]
> **Copyright notice:** Unofficial sources (NetEase, QQ Music, Kugou) are for personal listening only—do not share, export, publish, or use cached lyrics commercially. See [Content Sources & Compliance](#content-sources--compliance) (not legal advice).

> [!IMPORTANT]
> **Playback control needs Spotify Premium:** [Play/skip/seek controls](https://developer.spotify.com/documentation/web-api/reference/skip-users-playback-to-next-track) only work for Premium accounts (Free mobile uses [Smart Shuffle](https://support.spotify.com/us/article/shuffle-play/) with [limited skips](https://support.spotify.com/us/article/your-premium-benefits/)), though lyrics still show.

---

## Preview

<p align="center">
  <img src="docs/images/player.gif" alt="Player" width="520">
</p>
<p align="center">
  <img src="docs/images/coloros-fluid-cloud.jpg" alt="ColorOS Fluid Cloud" width="420">
  <img src="docs/images/lockscreen-media-card.jpg" alt="Lock screen media card" width="260">
</p>

<p align="center">
  <sub>Song in the screenshots: <a href="https://www.jonathancoulton.com/2006/04/14/thing-a-week-29-code-monkey">Code Monkey</a> by Jonathan Coulton, licensed under <a href="https://creativecommons.org/licenses/by-nc/3.0/">CC BY-NC 3.0</a>; album art and lyrics belong to their rights holders.</sub>
</p>

> [!NOTE]
> Tested mainly on OPPO ColorOS, where the lock-screen island (锁屏岛) and Fluid Cloud (流体云) work best. The author only has a few ColorOS devices and can't test many ROMs — if it misbehaves on another vendor's OS (MIUI/HyperOS, OriginOS, MagicOS, One UI, etc.), please [open an issue](https://github.com/absswds/Spotify_lyric/issues) or send a PR.

---

## Features

### Live Media Surfaces

- **System-wide live lyrics**: Displays the current lyric line in the native MediaStyle notification, control-center media card, lock screen, and vendor "island" / capsule-style live activities that read media sessions.
- **Automatic top-slot reclaim**: When Spotify pushes its own session back to the top slot (track change, resume, playback moving back from another device, after another app's audio, or after Spotify restarts), the app takes the top slot back automatically.

### Immersive Lyric Player & Word-by-Word Vocal Sync

- **Word-by-word sweep with lift**: Smooth per-word sweep and lift animation when real word timing exists (TTML / YRC / QRC / KRC); clean whole-line highlight otherwise.
- **Simultaneous multi-track vocal layout**:
  - **Duet separation**: Lead singers are split cleanly onto opposite sides (left / right), never crowded onto the same side.
  - **Background vocals & harmonies**: Harmonies (e.g. TTML `x-bg`) appear in smaller type on the opposite side of their lead singer, highlighting in sync with the main line.
  - **Chorus / ensemble lines**: Group sections (`v1000` or chorus labels) center cleanly, with overlapping lines highlighted simultaneously.
- **Apple Music / Lyricify-inspired polish**: Mesh-gradient background sampled from cover art, distance blur and dimming, spring scrolling, intro countdown dots, mid-song interlude dots (gaps of 6 s or more), rolling blurred time digits, and marquee for long titles and albums.
- **Flexible layouts & customization**: Phone portrait, landscape (Lyricify-like left block with cover, title, translate and menu buttons, progress, and transport), tablet portrait, and split screen; adjustable cover size (slider in every layout), lyric line spacing, and an option to hide the "next track" line.

### Multi-Source Lyric Engine & Offsets

| Source | Notes |
|--------|-------|
| AMLL TTML DB | Exact match by Spotify track ID; word timing, duets, background vocals |
| NetEase Cloud Music | YRC word timing + translation |
| QQ Music | QRC word timing, LRC fallback + translation |
| Kugou | KRC word timing |
| LRCLIB | Default source |

- **Parallel consensus matching**: All sources are searched in parallel with early exit once a strong match is found. Candidates are scored on title / artist / duration and cross-checked for timing agreement; onboarding and Settings let you prefer word-by-word or line-by-line timing.
- **Quality guardrails & manual tools**: Low-confidence matches are suppressed (a wrong song is worse than no lyrics). Includes manual search / correction and manual `.lrc` import.
- **Granular offsets**: Saved per song and per lyric source (each source's timing adjusts separately), plus a global offset in Settings.

### Offline, Caching & Spotify Connect

- **Offline & consent-gated cache**: LRCLIB, AMLL, and manual lyrics are cached offline; unofficial sources stay in memory unless you consent in onboarding or Settings (never shared or exported). When App Remote can't connect, the app reads Spotify's MediaSession via [notification access](#permissions).
- **Staged playlist pre-caching**: Searches 3 tracks at a time using your word/line preference (including unofficial sources only if caching is allowed), skipping already-cached tracks. It runs in the background with a progress notification, so you can leave the screen.
- **Spotify Connect (other-device sync)**: Follows playback on other devices via the Spotify Web API (`user-read-playback-state`, one [extra authorization](#permissions)), with a toggle to pause/reclaim the media card and a sign-in that renews itself.
- **Battery friendly**: Releases wake lock when paused and stops the foreground service after 10 min paused.

### Translation, Chinese Script & Material 3

- **Line-by-line translation**: Displays translations shipped with lyrics (NetEase, QQ Music, TTML) or borrowed from another well-matched source with aligned timing. Other lines use Google Translate's web endpoint directly from your device when online, with on-device ML Kit as fallback (only when translation is enabled; ML Kit downloads a language pack on first use, possibly over mobile data).
- **Chinese script conversion**: In Chinese UI locales, choose in onboarding or Settings whether Traditional/Simplified conversion replaces lyrics in place or appears below them.
- **Material 3 & localization**: Light, dark, and follow-system themes with optional Android 12+ dynamic colour, onboarding guide, and 4 UI languages (Simplified Chinese, Traditional Chinese, English, Japanese).

> [!NOTE]
> **Known limits:**
> - **ColorOS only**: "Hans" may freeze the app a few seconds after Spotify pauses (not while following another device). While frozen it misses Spotify's resume and can't handle media-card buttons; opening the app thaws it.
> - **Spotify Premium**: Playback control through App Remote (skip, seek, etc.) requires Spotify Premium.
> - **Web API sign-in**: Spotify ends it after 6 months; open the app to sign in again. With an old Spotify app that lacks PKCE support, it still needs renewing every hour.

---

## Quick Start

### Download Prebuilt APK

Download the latest APK from [Releases](https://github.com/absswds/Spotify_lyric/releases).

The prebuilt APK uses the maintainer's Spotify app, which is in Spotify's development mode (**at most 5 allow-listed accounts** can use the Web API). For almost everyone, the prebuilt APK works **without** the Web API:

| Works with the prebuilt APK | Needs the Web API (allow-listed account, or your own build) |
|---|---|
| Synced lyrics in the player, notification, media card, lock screen, and capsules | Following and controlling playback on another device (Spotify Connect) |
| Playback control through the phone's Spotify (Premium) | Playlist lyric pre-caching |
| Lyric search, correction, offsets, translation, cache, offline mode | Fetching the next song's lyrics in advance |

For every feature, build the app with your own Client ID below—your own Spotify app has no such limit for your own account.

### First Run

1. Open the app and follow the onboarding guide ([notification permission](#permissions), [notification access](#permissions), Chinese script option, etc.).
2. Tap **Connect Spotify** and [authorize](#permissions) in Spotify.
3. Play any song. Lyrics appear in the player, the notification, and the media card.

<details>
<summary><b>Build from Source (All Features / Own Client ID)</b></summary>

#### Prerequisites

- **JDK 17**
- **Android SDK** (`compileSdk` 35, `minSdk` 26)
- **Spotify app** installed and signed in
- A Client ID from an app registered on the [Spotify Developer Dashboard](https://developer.spotify.com/dashboard)

#### Getting a Client ID

1. Open the [Spotify Developer Dashboard](https://developer.spotify.com/dashboard) and sign in.
2. Click **Create App** and fill in:

   | Field | Value |
   |-------|-------|
   | **App name** | Anything, e.g. "Lyrics Card" |
   | **App description** | e.g. "Personal lyrics display app" |
   | **Website** | Leave empty |
   | **Redirect URIs** | `spotifylyricsproxy://callback` (exact match, no trailing slash or spaces) |
   | **Android packages** | `com.example.spotifylyricsproxy` |
   | **Android SHA-1 fingerprint** | SHA-1 of the certificate that signs your APK (`./gradlew :app:signingReport`) |
   | **Which API/SDKs** | Tick **Android** and **Web API** (the Web API is used for other-device sync and playlists) |

3. Click **Save** and copy the **Client ID** at the top.

> Spotify verifies the package name and signing SHA-1. A debug APK built on another machine has a different key: installing over it fails with `INSTALL_FAILED_UPDATE_INCOMPATIBLE`, and Spotify rejects the connection. Register your release certificate's SHA-1 too before publishing. The Client ID is embedded in the APK and is not a secret, but don't commit it to a public repo.

#### Building from source

```bash
git clone https://github.com/absswds/Spotify_lyric.git
cd Spotify_lyric
cp local.properties.example local.properties
```

Edit `local.properties` (use forward slashes in `sdk.dir` on Windows):

```properties
sdk.dir=C:/Users/YourUser/AppData/Local/Android/Sdk
spotify.client.id=YOUR_SPOTIFY_CLIENT_ID
```

Build and install:

```bash
./gradlew testDebugUnitTest assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

> Without `spotify.client.id` the build still succeeds but bakes in `MISSING_CLIENT_ID`, and App Remote / auth silently fail. Close Android Studio before building from the command line.

</details>

### Permissions

| Permission / authorization | Why | Required? |
|----------------------------|-----|-----------|
| Notification permission (Android 13+) | Shows lyrics in the notification, media card, lock screen, and capsules | Required on Android 13+, or no lyrics appear in the notification |
| Spotify authorization (App Remote) | Connects to Spotify to read the current track and position and control playback | Required |
| Notification access | Offline mode: when App Remote can't connect, reads Spotify's own media session (track, artwork, controls); it does not read notification content | Optional |
| Spotify Web API authorization (`user-read-playback-state`) | Syncs playback on another device (Spotify Connect); requested once the first time you play elsewhere; the hourly token renews itself, and Spotify asks you to sign in again every 6 months | Optional |
| Battery optimization exemption | Makes the system less likely to kill the app in the background; see [Keeping it alive](#keeping-it-alive-in-the-background-vendor-roms) | Optional (recommended) |
| Auto-start / 关联启动 for Spotify (system settings) | Lets a force-stopped Spotify be woken; see [Keeping it alive](#keeping-it-alive-in-the-background-vendor-roms) | Optional, some vendor ROMs only |

### Keeping it alive in the background (vendor ROMs)

<details>
<summary><b>Click to expand vendor ROM background keep-alive steps (ColorOS, MIUI/HyperOS, OriginOS, MagicOS)</b></summary>

Many vendor ROMs aggressively kill background apps. If lyrics stop updating after a while:

1. **[Disable battery optimization](#permissions)**: Settings → Battery → this app → Don't optimize / allow full background activity (names vary by ROM).
2. **[Allow auto-start / 关联启动 for Spotify](#permissions)**: otherwise a force-stopped Spotify can't be woken. These vendor screens are signature-protected, so the app can only open the app-details page; you have to enable it yourself.
3. **Lock the app** in the recent-apps screen.

> [!NOTE]
> **ColorOS only**: Even with all of the above, ColorOS "Hans" may still freeze the app 5 to 20 s after Spotify pauses. Check with `adb logcat | grep OplusHans`; opening the app thaws it.

</details>

### FAQ / Troubleshooting

<details>
<summary><b>Click to expand common issues & fixes</b></summary>

| Symptom | Cause | Fix |
|---------|-------|-----|
| `MISSING_CLIENT_ID` in logs | `local.properties` not set up | Set `spotify.client.id` |
| Closes right after authorizing | Redirect URI mismatch | Make sure the Dashboard has `spotifylyricsproxy://callback` |
| Spotify rejects the connection / `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | Signing SHA-1 doesn't match the Dashboard | Register the current SHA-1, or uninstall the old build first |
| No lyrics in the notification | [Notification permission](#permissions) not granted | Enable it in system settings |
| Lyrics stop updating after a while | Background kill (or a Hans freeze on ColorOS) | See [Keeping it alive](#keeping-it-alive-in-the-background-vendor-roms); open the app |
| Lyrics stuck while playing on another device | [Web API not authorized](#permissions), or sign-in expired | Open the app to authorize again |
| Skip and other controls don't work | Not a Premium account | App Remote playback control needs Premium |
| No lyrics offline | No [notification access](#permissions), or the song was never cached | Grant notification access; offline shows cached lyrics only |
| "Low confidence", no lyrics shown | No candidate matched well enough | Search manually from the menu or import an `.lrc` |

</details>

---

## Update Log

- **2026-12** (**v2.0.1**): Improved multi-vocal lyric layout (duets split left/right, background vocals `x-bg` sit opposite their lead singer in smaller type, chorus/ensemble lines `v1000` and LRC group labels center cleanly, and fixed TTML tracks starting with `v1000` crowding `v1`/`v2` onto the same side); added a setting to show or hide the "next track" line on the player.
- **2026-12** (**v2.0.0**): Material 3 redesign with light/dark and dynamic colour; better translation, overlapping duets, and background vocals; more reliable QQ Music and Kugou search and faster playlist pre-caching; cover size slider; fixed lyrics freezing in the background and covers flickering.

<details>
<summary><b>Earlier releases (2026-07 – 2026-10)</b></summary>

- **2026-10**: Multi-page onboarding for lyric sources, word/line preference with animated examples, and caching. Unofficial sources (NetEase, QQ Music, Kugou) are on by default and can be disabled. Copyright notice appears before cache-related screens.
  - Settings can prefer word-by-word or line-by-line lyrics.
  - Fixed: stale lyrics when mobile data isn't allowed; missing candidates on the correction screen; offset residue after source changes; Spotify authorization error text; Kugou results cancelled too early; compound credit lines; doubled glyphs on wrapped word-timed lines.
- **2026-10**: Media card lyrics keep moving while another device plays; the media card is released when following is off and reclaimed when playback returns to the phone; fixed clipped apostrophes on wrapped lines.
- **2026-08**: Offline mode (reads Spotify's MediaSession via notification access); LRCLIB became the default source; Apple Music-style player, word-by-word lyrics, onboarding, media-card priority.
- **2026-07**: Initial release. App Remote connection, LRCLIB lyrics, Room cache, MediaSession, foreground notification, playlist pre-caching, lyric correction; manual `.lrc` import, translation target language, Japanese UI.

</details>

---

## Architecture

### Tech stack

| Component | Stack |
|-----------|-------|
| UI | Jetpack Compose + Material 3 |
| Architecture | MVVM + Repository |
| Database | Room |
| Network | Retrofit + OkHttp + Gson |
| Async | Kotlin Coroutines + Flow |
| Background | Foreground service + WorkManager |
| Images | Coil |
| Translation | Google Translate web endpoint when online; ML Kit (on-device translation and language ID) |
| Spotify | Spotify Android SDK (App Remote + Auth) + Web API |

<details>
<summary><b>Package structure & sync pipeline details</b></summary>

```text
app/src/main/java/com/example/spotifylyricsproxy/
├── core/                Settings and data models
├── database/            Room database, DAOs, entities
├── lyrics/              Search, parsing, matching, consensus, translation
│   ├── amll/  kugou/  lrclib/  netease/  qqmusic/   Lyric sources
├── mediasession/        MediaSession and media buttons
├── notification/        Foreground service and notification
├── playback/clock/      Playback position estimation
├── spotify/
│   ├── remote/          App Remote, system MediaSession fallback, other-device sync
│   ├── auth/            Sign-in, token storage and refresh
│   └── webapi/          Web API
├── ui/                  Compose UI (player, navigation, onboarding, settings, playlists, cache, theme)
├── util/                Connectivity
└── worker/              Playlist lyric pre-caching
```

- **One pipeline, two consumers**: `LyricsForegroundService` owns lyric sync (clock, `updatePosition()`, searching on track change) and publishes the notification and media session. `PlaybackViewModel` reads the same `LyricsRepository` (providers in `LyricsSearcher`, database in `LyricsCacheStore`) for the UI and doesn't drive sync.
- **Playback state**: `SpotifyRemoteRepository` combines three `PlaybackSource`s: App Remote, Spotify's system MediaSession as fallback, and the Web API while another device plays (`ConnectDeviceFollower`).
- **Lyric formats**: TTML, YRC, LRC, and others share one text field; `LrcParser` detects the format from the content, so a new format needs no database change.
- **Media-card priority**: The system puts the session that most recently transitioned into playing at the top. About 1.2 s after Spotify changes track or resumes, `MediaSessionController` briefly flips the lyric session to paused and back to playing so it returns to the top.
- **Other-device keep-alive & polling**: While following Spotify Connect (`GET /v1/me/player`), the app polls every 5 s (backing off up to 2 min when idle, and stopping UI polling in the background) and plays an inaudible audio stream without audio focus so ColorOS does not freeze the silent phone.

</details>

---

## Credits

This project uses or draws on the following projects. Thanks to their authors.

| Project | Used for | License |
|---------|----------|---------|
| [Lyricify-Lyrics-Helper](https://github.com/WXRIW/Lyricify-Lyrics-Helper) | NetEase, QQ Music, and Kugou request parameters, and QRC/KRC decryption and parsing: `QrcDecrypter.kt`, `QrcConverter.kt`, and `KrcDecoder.kt` are ported from it, and each file names its source | Apache-2.0 |
| [AMLL TTML DB](https://github.com/amll-dev/amll-ttml-db) | Word-timed TTML lyrics looked up by Spotify track ID | Contributors' own work CC0-1.0; lyric text belongs to its rights holders |
| [LRCLIB](https://lrclib.net) | Default line-synced lyric source | Free public API |
| Apple Music, Lyricify | Visual and motion design reference for the player (countdown dots, blur, rolling time); no code used | — |
| [Spotify Android SDK](https://developer.spotify.com/documentation/android) / [Web API](https://developer.spotify.com/documentation/web-api) | Playback state, playback control, playlists | Spotify Developer Terms |
| [Google Translate](https://translate.google.com) web endpoint | Online lyric translation, requested directly from your device (undocumented endpoint) | Google Terms of Service |
| [Google ML Kit](https://developers.google.com/ml-kit) | On-device language identification and translation | ML Kit terms |
| AndroidX / Jetpack Compose, Room, WorkManager, OkHttp, Retrofit, Gson, Coil | UI, database, networking | Their own open-source licenses (mostly Apache-2.0) |

More detail: [`docs/ATTRIBUTION_AND_COMPLIANCE.md`](docs/ATTRIBUTION_AND_COMPLIANCE.md).

## Content Sources & Compliance

> [!NOTE]
> Project documentation, **not legal advice**.

This repository's [Apache-2.0](LICENSE) license covers code, configuration, and documentation only. Lyrics (including translations), artwork, and metadata remain the property of their rights holders.

| Source | Nature | Cache policy |
|--------|--------|--------------|
| AMLL TTML DB | Public community database on GitHub; contributors' timing work is CC0-1.0, lyric text still belongs to rights holders | Cached |
| LRCLIB | Public free API, no key | Cached |
| NetEase / QQ Music / Kugou | Undocumented, non-public endpoints; availability is not authorization | Session memory only unless you consent to local caching; never proxied, mirrored, or exported |
| Musixmatch | Not used: full / synced lyrics require a paid commercial license; the free tier only gives 30% of lyrics | — |
| Spotify private lyric API | Not used | — |

**Personal study and research use**: In China, Article 24(1) of the Copyright Law allows using a published work for personal study, research, or appreciation, and many jurisdictions have similar private-use / fair-use exceptions. This lowers the risk of personal use, but it:

- does **not** cover redistributing lyrics;
- does **not** override the providers' terms of service.

Anyone distributing builds (public APK, store listing, paid offering, server features) should first read [Attribution, Content Sources, and Compliance](docs/ATTRIBUTION_AND_COMPLIANCE.md).

---

## Disclaimer

**This project is not affiliated with Spotify AB and is not an official Spotify product.**

- The app plays no music; all playback is handled by the Spotify app. While following another device it plays an inaudible stream only to stay unfrozen.
- It does not modify the Spotify APK or call private Spotify APIs.
- It does not collect or upload listening history; caches stay on your own device. Lyric searches send the track details to the lyric sources, and while translation is on, lyric lines are sent to Google Translate.
- Users must follow the Spotify Developer Terms and each lyric source's terms.

---

## Contributing

1. Fork this repository
2. Create a feature branch (`git checkout -b feature/amazing-feature`)
3. Commit your changes (`git commit -m 'Add amazing feature'`)
4. Push the branch (`git push origin feature/amazing-feature`)
5. Open a Pull Request

New UI strings go into all 4 `strings.xml` locales; new lyric sources or protocol references must be recorded with their license in the [compliance doc](docs/ATTRIBUTION_AND_COMPLIANCE.md).

---

## License

Code is licensed under the [Apache License 2.0](LICENSE).
