# Liquid Player

A premium AMOLED "liquid glass" video player for Android. Kotlin, Jetpack Compose, Media3
(ExoPlayer) with an embedded LibVLC engine. Video only: no music features and no playlist tab.

Version 2.1, versionCode 19. Package `com.liquidplayer.app`. `minSdk 24`, `compileSdk 35`,
`targetSdk 35`.

## Build

Requirements: Android Studio Ladybug or newer (AGP 8.7.3), JDK 17+. Android SDK platform 35
and build-tools 35.0.0 must be installed.

```
./gradlew assembleRelease
```

Release outputs (ABI splits + universal APK):

```
app/build/outputs/apk/release/app-arm64-v8a-release.apk
app/build/outputs/apk/release/app-armeabi-v7a-release.apk
app/build/outputs/apk/release/app-universal-release.apk
```

Release builds use R8 (`isMinifyEnabled = true`, `isShrinkResources = true`). Rules in
`app/proguard-rules.pro` keep Media3/MediaSession, LibVLC JNI, Compose, DataStore models and
the app components.

### Signing credentials

The fixed update key stays at `keystore/liquidplayer-release.jks` (alias `liquidplayer`), so
every future build installs as an update over v2.0. Passwords are NOT stored in tracked Gradle
files. Supply them in the untracked `local.properties`:

```
lp.keystore.file=keystore/liquidplayer-release.jks
lp.key.alias=liquidplayer
lp.store.password=<store password>
lp.key.password=<key password>
```

or through environment variables: `LP_KEYSTORE_FILE`, `LP_KEY_ALIAS`, `LP_STORE_PASSWORD`,
`LP_KEY_PASSWORD`. When no credentials are found, a local release build falls back to debug
signing (never use that for publishing).

## Install

```
adb install -r app/build/outputs/apk/release/app-universal-release.apk
```

## Structure

```
app/src/main/java/com/liquidplayer/app/
  LiquidApp.kt              application, holds the stores
  MainActivity.kt           Compose host, accent theme
  Permissions.kt            READ_MEDIA_VIDEO / READ_EXTERNAL_STORAGE gate
  data/Models.kt            VideoItem, VideoFolder, enums (sort, filter, layout, resume)
  data/VideoRepository.kt   MediaStore scan (API 29-safe projection), 400 ms debounced observer
  data/ThumbnailLoader.kt   memory LruCache + 50 MB disk cache (cacheDir/thumbs)
  data/PlaybackStore.kt     per-uri position/speed/aspect/brightness, async DataStore writes, 300-entry cap
  data/SettingsStore.kt     all settings, DataStore
  data/MediaActions.kt      rename, delete (consent flow), share, open with, details
  ui/AppRoot.kt             nav host, permission gate
  ui/components/Glass.kt    glass card, pill, floating button, thumbnail
  ui/library/*              video library, folders, search, sort, filter, grid/list
  ui/settings/*             settings
  ui/player/PlayerActivity.kt          activity lifecycle, window, PiP, Compose host
  ui/player/PlaybackEngineCoordinator.kt  engine routing, watchdogs, stall/first-frame guards
  ui/player/ResumeController.kt           resume target gating and backwards-save guard
  ui/player/VlcEngine.kt                  LibVLC engine (hardware first, one software fallback)
  ui/player/AudioEffects.kt               LoudnessEnhancer boost + 5-band Equalizer
  ui/player/ExternalSubtitles.kt          subtitle mime detection and delay-shifted copies
  ui/player/PlaybackService.kt            MediaSessionService for audio-only background play
  ui/player/PlayerUi.kt                   player overlay, gestures, HUD, transport controls
  ui/player/PlayerPanels.kt               speed/aspect/tracks/audio/tools panels
```

## Player gestures

- single tap: show / hide controls
- double tap left / right / middle: seek back / forward / play-pause
- long press: temporary boost to the configured long-press speed (default 2x)
- horizontal drag: scrub with a preview HUD, drag release seeks
- vertical drag: default left half = media volume, right half = screen brightness.
  Settings > Gestures > "Swap brightness & volume sides" flips this (left = brightness,
  right = volume). The gesture HUD labels follow the actual action.
- pinch: zoom 1x to 4x, tap the zoom pill to reset

## Features

- Subtitle panel: embedded tracks, "Add subtitle" (`.srt`, `.vtt`, `.ass`), delay from -5.0s
  to +5.0s in 0.1s steps, font size Small / Normal / Large / Huge.
- Audio panel: volume boost 100%-200% via `LoudnessEnhancer`, 5-band `Equalizer` with
  Normal, Bass Boost, Vocal / Dialogue, Cinema and Custom presets. Both are guarded and
  released with the player; effects attach to the active ExoPlayer audio session.
- Tools panel: Sleep Timer (Off, 15m, 30m, 45m, 60m, End of video) with remaining time, and
  A-B repeat (Set A, Set B, Loop ON/OFF, Clear).
- Screenshot button: captures the current video frame with `PixelCopy` and saves it to
  `Pictures/LiquidPlayer` through MediaStore (Android 10+). Android 7-9 asks for storage
  permission once and saves to the same folder.
- Settings > Playback in background: "Audio-only background play" starts a Media3
  `MediaSessionService` with a playback notification when the player leaves the foreground,
  so audio continues with the screen off or in another app.

## Notes and limits

- ExoPlayer always runs software decoders first (`c2.android.*`, `omx.google.*` before
  hardware as a last resort). LibVLC tries hardware decoding first when allowed and falls
  back once to software at the current position on error.
- Repair chain on decode failure / no first frame / stall: ExoPlayer software-first ->
  embedded LibVLC -> error card with Retry, VLC engine and Open externally.
- MediaStore `content://` files are opened through a real file descriptor in LibVLC and kept
  open for the session. External subtitles are copied to the cache for LibVLC.
- Decoder limits are physical. A codec with no decoder on the device (some AV1, VP9 profile
  2, 10-bit HEVC on old chips) cannot play on that phone with any engine.
- Playback state saves are asynchronous on `Dispatchers.IO` (Mutex serialized), so pause /
  stop / destroy never block the main thread. History keeps the newest 300 entries.
- Rename and delete use MediaStore, which asks for user consent on Android 11+.
- PiP needs Android 8+.

## v2.1 changelog

- Fixed crash on Android 7-9: `RELATIVE_PATH` is only queried on Android 10+ and read safely.
- Settings library count is now reactive and updates right after a rescan.
- LibVLC decoding control: hardware first, one automatic software fallback preserving position.
- Gesture side swap setting; README updated for the video-only architecture and v2.1.
- MediaStore observer debounced by 400 ms.
- Removed main-thread blocking writes from PlaybackStore; capped history at 300 entries.
- Persistent 50 MB thumbnail disk cache keyed by URI, last-modified and width.
- Release build: R8 minify + resource shrink, signing secrets moved out of Gradle, ABI splits.
- Media3 updated to 1.5.1.
- Extracted PlaybackEngineCoordinator and ResumeController from PlayerActivity.
- New: external subtitles with delay and size, volume boost and 5-band equalizer, sleep timer,
  A-B repeat, frame screenshots, audio-only background playback.
