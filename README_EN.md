<p align="center">
  <img src="app/src/main/res/mipmap-xxhdpi/ic_launcher.png" width="112" alt="Smartisan Music icon" />
</p>

<h1 align="center">Smartisan Music Revived</h1>

<p align="center">
  <a href="https://kotlinlang.org"><img src="https://img.shields.io/badge/Kotlin-2.4.0-7F52FF?logo=kotlin" alt="Kotlin 2.4.0" /></a>
  <a href="https://developer.android.com/build"><img src="https://img.shields.io/badge/AGP-9.2.1-3DDC84?logo=android" alt="AGP 9.2.1" /></a>
  <a href="https://developer.android.com/about/versions/oreo/android-8.1"><img src="https://img.shields.io/badge/minSdk-27-3DDC84?logo=android" alt="minSdk 27" /></a>
  <a href="https://developer.android.com/media/media3"><img src="https://img.shields.io/badge/Media3-1.10.1-4285F4?logo=android" alt="Media3 1.10.1" /></a>
</p>

<p align="center">
  <a href="README.md">中文</a> · English
</p>

Smartisan never saw itself as a company concerned with visuals alone. A beautiful interface was only the beginning; a product still had to solve real problems. Design, functionality, and interaction were meant to feel coherent—easy to understand on first use, yet rich enough to reveal small surprises over time. The “artisan” in Smartisan was not about placing a polished skin over a product, but about caring for every touch, response, and pause.

Smartisan Music is one of the clearest expressions of that idea. Its turntable, tonearm, scratching, and vinyl crackle make digital music feel tangible, while songs, albums, and the library remain calm and legible. The physical playfulness should never come at the expense of playback or organization; what deserves to be preserved is the balance between texture, order, and utility.

Smartisan OS has left the stage, so this project uses Smartisan Music 8.1.0 as its visual and interaction reference and rebuilds it with a modern Android stack. The interface is built entirely with Jetpack Compose and custom Smartisan components, preserving the original drawables, NinePatch assets, selectors, visual language, and layout proportions. Media scanning, background playback, queues, favorites, playlists, and persistence are rebuilt entirely on public Android APIs. The local side reads and plays audio stored on the device with no built-in content catalog; online music connects to third-party public sources only when the user opts in (see below), and the app itself operates no account system or media distribution service.

> **Current version: 1.4.57 (versionCode 121)** · signed `CN=Chuizi Music`. Installers are on [Releases](https://github.com/ODDSTEP/SmartisanMusic-Revived/releases). Online source repo: [chuizi-music-sources](https://github.com/ODDSTEP/chuizi-music-sources). Dev stats (auto-fetched by "Support developer"): [smartisan-music-dev-stats](https://github.com/ODDSTEP/smartisan-music-dev-stats); development history: [smartisan-music-dev-history](https://github.com/ODDSTEP/smartisan-music-dev-history).
>
> This project was forked from an open-source reference project (whose release was **0.3.0**). Two documents describe "how we differ from upstream" from different angles — please don't confuse them:
> - **[EVOLUTION.md](EVOLUTION.md)** — our **evolution / net additions since upstream 0.3.0**: what we built on top of that starting point (hi-res audio stack, USB DAC exclusivity, DSD/BASS transcoding, diagnostics module, metadata governance, etc.).
> - **[CHANGELOG.md](CHANGELOG.md)** / [full changelog](docs/锤子音乐-完整更新日志.md) — our **own version-by-version history** (what changed in each 1.4.x release).

## Improvements over the original

- **Compose UI**: The app shell, library, search, favorites, playlists, settings, and playback screen use Compose. Screens are organized by feature, with shared Smartisan components for resource drawing, title bars, lists, and gestures.
- **Natural interface motion**: Album and artist grids reveal items in sequence, covers shrink into list rows, and dragged items make room with spring animations. Hierarchical navigation keeps the title bar stationary while staging its icons and sliding content horizontally. Full-screen pages such as settings slide vertically as a whole; panels and the sleep timer wheel use Compose animations, retaining the existing visual language and interactions.
- **Modern local playback architecture**: Media3 `MediaLibraryService`, ExoPlayer, and MediaSession power background and lock-screen playback, media notifications, headset and Bluetooth controls, and queue and position recovery after process restarts.
- **Rebuilt local library**: MediaStore indexes songs and provides song, album, artist, genre, and folder views, along with library exclusions, rescanning, sorting, filtering, and an alphabetical sidebar.
- **Rebuilt favorites and playlists**: The original favorites and user-created playlists are retained, with persistence and play statistics reimplemented in Room. The queue, current item, and playback position are saved and restored as well.
- **Expanded playback screen**: Embedded lyrics, a sleep timer, and a reorderable queue complement the original turntable and controls.
- **New personalization options**: Custom artist separators, reorderable and pinnable bottom navigation, switchable Home screen icons, and lightweight sound effects are added. The yellow vinyl icon from realme UI 7.0 Music is the default, with color and monochrome layers adapted to Android's adaptive-icon specification, while the original icon remains available. Sound effects include several presets and a custom equalizer curve.
- **Refined turntable interaction**: Tonearm dragging, vinyl rotation, scratching, crackle audio, and playback-state transitions are reimplemented for modern touch handling, lifecycles, and frame timing.
- **Richer library actions**: Multi-select, swipe actions, playlist insertion, audio-file sharing, and version-appropriate MediaStore deletion authorization are supported. Audio can also be opened directly from file managers and other apps.
- **Android 8.1 and later support**: Separate compatibility paths cover legacy and scoped storage, system bars, gesture navigation, display cutouts, WindowInsets, and standard back handling without replacing the original visual language.
- **Modern data architecture**: Room, DataStore, Coroutines, and StateFlow manage the library, favorites, playlists, settings, and playback state without private Smartisan OS services or system-signature capabilities.
- **New online music**: The original is a purely local player. This project adds bundled Bilibili and NetEase native sources, QR-code and Cookie login, online search, playlists and favorites, timed subtitle lyrics, an online playback bridge with stream caching, and a Lazer-compatible community plugin market (see "Online music" below).
- **Removed legacy baggage**: Business code is written in Kotlin and retains only the resources and public APIs required by the current implementation. The original background services, databases, and settings migrations are not carried forward.
- **Theme selection**: Supports system-following, light, and dark modes through a Compose page that reproduces the existing radio-style settings layout. Visuals remain resource-driven through `values-night` and same-name `drawable-night` variants. The original 8.1.0 had no dark mode, so the night visuals are this project's own design: the charcoal palette comes from the sibling Smartisan Weather revival (page `#25282D`, title bar `#292C31`, cards `#34373C`), and the night bitmaps are generated from the original assets by `tools/generate_night_drawables.py` (proportional darkening or white-out with alpha and nine-patch markers preserved; safe to re-run). The red and blue brand accents are shared by both themes.

## Current features

- Local audio permission flow, scanning, reindexing, and library folder exclusions
- Song, album, artist, genre, and folder browsing, with gallery-style album artwork previews
- Sorting, filtering, alphabetical navigation, blue list tap feedback, button press feedback, list multi-select with blue highlights, and swipe actions
- Favorites, user-created playlists, and play statistics
- System-following, light, and dark themes with a charcoal night palette
- Background playback, media notifications, and headset and Bluetooth controls
- Sequential, shuffle, repeat-one, and repeat-all playback modes
- Expandable queue, drag-to-reorder, and queue and position recovery
- Vinyl turntable, draggable tonearm, scratching, and crackle audio
- Static, line-synchronized, and word-timed lyrics embedded in audio files
- Original, Bass, Clear, Vocal, Rock, and custom sound profiles
- Sleep timer and system music volume control
- External audio opening, audio-file sharing, and MediaStore-backed media deletion
- Custom artist separators, bottom-navigation order and pinned items, and switchable app icons
- "Settings → Support developer" shows reproducible development statistics, seeded from bundled data and refreshed from a public repository on demand (no user data is collected or uploaded)
- **Online music** (see dedicated section): bundled Bilibili and NetEase native sources, QR-code or Cookie login, online search, playlists and favorites, timed subtitle lyrics, add-to-queue playback, plus a Lazer-compatible community plugin market

## Online music

Beyond local playback, the app offers full **online music** capabilities, entered from "More → Online music". Native sources (Bilibili, NetEase) are written in Kotlin and ship with the app — no download from a market is needed. A Lazer-compatible community Lua plugin market is also available.

- **Two native sources**: Bilibili and NetEase Cloud Music, both with search, QR-code login (or Cookie paste), playlists, favorites, online streaming, and favorites management (add / edit / delete).
- **Timed subtitle lyrics**: when playing a Bilibili video, its subtitle `from` timestamps are converted to `[mm:ss.xx]` and highlighted line-by-line on the full player, matching Bilibili's "listen to video" feature; videos without subtitles still play, just without lyrics.
- **Online lyrics pipeline**: online tracks automatically resolve their source to fetch lyrics, sharing the same line-by-line / word-by-word renderer as embedded local lyrics.
- **Online playback bridge**: concurrent stream fetching with order-preserving mapping, stale-request dropping, explicit errors instead of silently skipping songs, and in-place replacement when adding to the queue — fixes "tap A, play B" and "added to queue but queue is empty".
- **Stream cache**: online audio streams are cached on disk so repeat plays don't re-fetch.
- **Plugin market**: lists Lazer-compatible community Lua plugins; native source code can be viewed in-app through `SourceRepoPage`'s embedded WebView instead of an external browser.
- **Online accounts**: QR-code login (zxing-generated with polling) or Cookie paste; credentials are stored locally only and never uploaded.

> Online sources depend on third-party public APIs and can be affected by platform risk controls and network conditions. With no account and rate-limited APIs in the sandbox, there was no real-device online playback verification this round; actual behavior is subject to user on-device feedback. The app bundles no music content.

## Local media and permissions

**Local playback and library functions are fully offline**: no songs, artwork, lyrics or library metadata are ever uploaded, and scanning, playback, lyrics, effects and USB exclusivity do not need a network. Only two features need network access, both user-initiated: ① the "Online music" page when using online sources / plugins, and ② the "Settings → Support developer" page reading a **public development-stats JSON** (falling back to bundled data on failure). The app collects no user data, has no accounts, analytics or telemetry; online login credentials are stored locally only. The manifest includes `INTERNET` since 1.4.56.

- Android 13 and later use `READ_MEDIA_AUDIO` to read device audio. Android 8.1 through Android 12 use the version-limited `READ_EXTERNAL_STORAGE` permission.
- `FOREGROUND_SERVICE_MEDIA_PLAYBACK` is used only to keep user-initiated playback and its media notification active in the background.
- `INTERNET` is used only for the two features above; no network request is made while those pages are closed.
- `MODIFY_AUDIO_SETTINGS` supports playback effects and system music volume control, while `VIBRATE` provides interaction feedback.
- For song deletion, Android 11 and later use the system batch confirmation flow, while Android 10 grants access per file. Android 8.1 and Android 9 request `WRITE_EXTERNAL_STORAGE` only after the user confirms deletion, then delete through MediaStore.
- The app does not request modify-system-settings, location, camera, microphone, contacts, SMS, overlay, or accessibility permissions.

## Screenshots

> Real-device screenshots from v1.4.56 (1080×2400, light theme), showing the vinyl playback screen, line-by-line highlighted lyrics, and the albums library grid. Provided from an actual device — not code-rendered previews.

<p align="center">
  <img src="docs/images/screenshot-playback.jpg" width="200" alt="Smartisan Music playback screen" />
  <img src="docs/images/screenshot-lyrics.jpg" width="200" alt="Smartisan Music lyrics screen" />
  <img src="docs/images/screenshot-albums.jpg" width="200" alt="Smartisan Music albums screen" />
</p>

Album artwork, artist information, and music content visible in screenshots remain the property of their respective rights holders and are shown only to demonstrate the interface.

## Tech stack

| Category | Technology |
| --- | --- |
| Build | Android Gradle Plugin `9.2.1`, Gradle `9.4.1`, JDK 21 (Java 11 bytecode) |
| Language | Kotlin `2.4.0` |
| UI | Jetpack Compose, custom Smartisan components, Drawable / NinePatch rendering |
| Playback | Media3 `1.10.1`, ExoPlayer, MediaLibraryService, MediaSession |
| State | Lifecycle, StateFlow, Coroutines, Hilt `2.61` (dependency injection) |
| Storage | Room `2.8.4`, DataStore `1.2.1`, MediaStore |
| Online sources | OkHttp `4.12.0`, zxing `3.5.3` (QR login), LuaJ `3.0.1` (Lazer-compatible plugin runtime) |
| SDK | `minSdk 27` / `targetSdk 36` / `compileSdk 37` |

See [UI architecture](docs/ui-architecture.md) for package boundaries, shared components, and state ownership.

## Build

Install JDK 21 and the Android SDK, then run:

```bash
./gradlew testDebugUnitTest assembleDebug lintDebug
```

The debug APK is written to `app/build/outputs/apk/debug/` and needs no signing.

**Release build (bring your own signing key)**: this repository contains no key or password. Prepare your own JKS keystore and provide it through environment variables, otherwise the signing step will fail on purpose:

```bash
export SMARTISAN_KEYSTORE=/path/to/your/release.jks
export SMARTISAN_STORE_PASS=<keystore password>
export SMARTISAN_KEY_ALIAS=<key alias>
export SMARTISAN_KEY_PASS=<key password>
./gradlew assembleRelease
```

The release APK is written to `app/build/outputs/apk/release/` as `ChuiziMusic-<versionName>.apk`. The version is defined in [app/build.gradle.kts](app/build.gradle.kts). Your own key only signs your local builds and is unrelated to any upstream release.

Build Compose UI tests with `./gradlew assembleDebugAndroidTest`; this does not run them on a device. More material is in [docs](docs/) (user guide, full changelog, UI architecture, Compose migration notes).

## License

This project is licensed under [GPL-3.0](LICENSE). Third-party artwork (original Smartisan resources, the realme icon, etc.) is not relicensed under this license and remains the property of its respective rights holders; see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) and the disclaimer below.

## Acknowledgments

Thanks to [People-11](https://github.com/People-11/) for [SmartisanOS_APP_Port](https://github.com/People-11/SmartisanOS_APP_Port/). This project used its `Music_8.1.0.apk` as a reverse-engineering reference for original resources, page hierarchy, visual details, animation timing, and interaction behavior.

People-11's work allows the original app to continue running on non-Smartisan devices. This project instead rebuilds media scanning, playback services, the library, queues, and persistence, using modern public Android APIs for system integration while preserving the original design language.

Implementation and debugging also drew on the following open-source projects and public references (each remains under its own license):

**Original resources and reference**

- [SmartisanOS_APP_Port](https://github.com/People-11/SmartisanOS_APP_Port) (People-11) — original `Music_8.1.0.apk` for reverse-engineering resources, hierarchy, visuals and animation timing.

**Audio chain and USB DAC (ideas only; implementation is our own)**

- [yuHIFI](https://github.com/jasyu666/yuHIFI) — Android bit-perfect USB player; its "do not trust device-reported capabilities, verify by readback" finding shaped our DAC capability probe and false-positive guard.
- [sylvakru's USB DAC adaptation guide](https://github.com/7tattoo/sylvakru/blob/main/docs/dac-adaptation-guide.md) — exclusivity / DoP / Native DSD and the `readbackVerified` criterion.
- [libsamplerate](https://github.com/libsndfile/libsamplerate) — resampling reference; version 0.2.2 source is vendored at `app/src/main/cpp/truesample/third_party/libsamplerate/` under its BSD license.
- [androidx/media](https://github.com/androidx/media) — upstream of Media3 / ExoPlayer; issue #3407 (`hasPendingData()` stuck false after position wrap) drove our frame-count fix.

**Online source compatibility**

- [Lazer](https://github.com/Sunrise-codes/Lazer) — reference for Bilibili favorites / online-source plugin behavior; the community plugin page stays Lazer-compatible while native sources ship as bundled Kotlin.

**UI / color / testing**

- [md3e-frontend accessibility notes](https://github.com/pipster439/md3e-frontend/blob/main/references/accessibility.md) — reference for the dark-mode contrast and color consistency spec.
- [Roborazzi](https://github.com/takahirom/roborazzi) — used during development to render Compose UI on the JVM (Robolectric Native Graphics) as a no-device fallback; the screenshots shown above are from a real device.

These projects are used under their respective licenses; the app code is an independent implementation (with the explicitly vendored libsamplerate, whose BSD notice is retained).

## Disclaimer

This project is not affiliated with ByteDance, Smartisan Technology, realme, OPPO, or any rights holder associated with their products. It is an unofficial recreation driven by personal interest.

- Smartisan OS, related trademarks, visual designs, and original assets remain the intellectual property of their respective rights holders.
- The optional yellow vinyl icon is sourced from the default realme UI 7.0 UXIcon resources and is included solely for visual preservation and homage. Its artwork and related rights remain with their original rights holders and are not relicensed under this project's license. See `THIRD_PARTY_NOTICES.md` for provenance and file hashes.
- This project provides no music content. Users are responsible for ensuring that audio stored on their devices is obtained and used in accordance with applicable law and rights-holder requirements.
