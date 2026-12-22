# Liquid Player

A premium AMOLED "liquid glass" video player for Android. Kotlin, Jetpack Compose, Media3
(ExoPlayer) with an embedded LibVLC engine. Video only: no music features and no playlist tab.

Version 2.6, versionCode 23. Package `com.liquidplayer.app`. `minSdk 24`, `compileSdk 35`,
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
signing (never use that for publishing) and `assembleRelease` prints a clear warning that the
APK is debug-signed. For CI, set `lp.require.release.signing=true` in `local.properties` or
`LP_REQUIRE_RELEASE_SIGNING=true` in the environment: `assembleRelease` then fails when the
release key or password is missing instead of producing a debug-signed release APK.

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
  data/PlaybackStore.kt     per-uri position/speed/aspect/brightness/subDelay/boost, async DataStore writes, 300-entry cap
  data/SettingsStore.kt     all settings, DataStore
  data/VaultStore.kt        private folder hidden-uri list + PIN hash (DataStore)
  data/MediaActions.kt      rename, delete (consent flow), share, open with, details
  ui/AppRoot.kt             nav host, permission gate
  ui/components/Glass.kt    glass card, pill, floating button, thumbnail
  ui/library/*              video library, folders, search, sort, filter, grid/list
  ui/settings/*             settings (POST_NOTIFICATIONS is requested here on Android 13+)
  ui/vault/PrivateFolderScreen.kt  private folder: BiometricPrompt + PIN fallback
  ui/player/PlayerActivity.kt          playback wiring and lifecycle (under 1,200 lines)
  ui/player/PlaybackEngineCoordinator.kt  engine routing, watchdogs, stall/first-frame guards
  ui/player/ResumeController.kt           resume target gating and backwards-save guard
  ui/player/FrameCapture.kt               PixelCopy screenshot capture (API 24-35)
  ui/player/SleepAndLoopController.kt     sleep timer countdown + A-B repeat
  ui/player/SubtitleManager.kt            embedded tracks, external subtitles, async delay shift
  ui/player/PlayerWindowController.kt     immersive mode, brightness, volume, aspect, PiP
  ui/player/PlayerActionsFactory.kt       PlayerActions wiring for the activity
  ui/player/PlayerListener.kt             ExoPlayer listener callbacks
  ui/player/PlayerDiagnostics.kt          decode error text and automatic repair
  ui/player/PlayerErrorActions.kt         error-card actions and read checks
  ui/player/PlayerLauncher.kt             PlayerActivity intent builders
  ui/player/PlayerScreen.kt               Compose player surface host + resume dialog
  ui/player/VlcEngine.kt                  LibVLC engine (hardware first, one software fallback)
  ui/player/AudioEffects.kt               LoudnessEnhancer boost + 5-band Equalizer
  ui/player/ExternalSubtitles.kt          subtitle mime detection and delay-shifted copies
  ui/player/PlaybackService.kt            MediaSessionService for audio-only background play
  ui/player/PlayerUi.kt                   player overlay, gestures, HUD, transport controls
  ui/player/PlayerPanels.kt               speed/aspect/tracks/audio/tools panels
```

## Player gestures

- single tap: show / hide controls
- double tap left / right / middle: seek back / forward / play-pause; repeated taps in the
  same direction accumulate and show a live `+10s / +20s / +30s` indicator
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
  so audio continues with the screen off or in another app. On Android 13+ turning it on asks
  for `POST_NOTIFICATIONS`; if denied the setting still works and audio plays without the
  notification card. The service persists position + uri into `PlaybackStore` every 5 seconds
  and in `onDestroy()`, handles `ACTION_STOP`, and closes cleanly from Recents when not playing.
- Private folder: long-press a video > "Hide in private folder". Open it from the lock button
  in the library header. Access is protected by `BiometricPrompt` when available, with a
  4-digit PIN (set on first use) as fallback. Hidden videos never appear in the library,
  counts, folders or Continue Watching. Long-press inside the private folder to unhide.
- Per-video subtitle delay and volume boost are saved in `PlaybackEntry` and restored when
  the file resumes.
- Continue Watching row at the top of the library shows the most recent unfinished videos with
  their progress bars, plus a Folders jump button and a draggable fast-scroll rail.

## v2.6 changelog

Startup speed for large HEVC files:

- ExoPlayer now uses hardware decoders first with Media3 decoder fallback enabled; software is the fallback. The black-screen watchdog and LibVLC handoff stay.
- MKV HEVC files are detected by a container header probe on `Dispatchers.IO`, cached per URI. Unknown profile is treated as "try ExoPlayer".
- Per-file engine memory: the working engine and decoder are saved by URI + size + modified time, so the next open skips a failing ExoPlayer attempt or uses the decoder that worked.
- ExoPlayer gets the resume position in `setMediaItems(items, start, resumeMs)` before `prepare()` instead of seeking after READY. Resume protection and the Ask mode stay.
- LibVLC initial resume uses `:start-time` and a fast pending seek only when `:start-time` did not land. The slow precise seek is kept for user seeks only.
- Startup timing logs under the `PlayerTiming` tag: tap, activity created, prepare, READY, first frame.

## v2.5 changelog

- Exact seek: new "Exact Seek (Frame-Accurate)" setting (default ON), persisted in DataStore.
  LibVLC now seeks with `setTime(target, fast = !exactSeekEnabled)` and `:no-avcodec-fast`,
  so backward and forward seeks decode to the exact second instead of snapping to a keyframe.
- Seekbar snap-back fix: a user scrub holds the seekbar at the target (`isUserSeeking` gate)
  until LibVLC reports a position within 1 second, with a 1.5 second safety timeout. The
  resume point is saved right after the seek lands.
- Smart auto-orientation on video launch: real video width, height and rotation metadata are
  read via `MediaMetadataRetriever` (90/270 degree rotation swaps width and height).
  Landscape videos open in sensor-landscape, vertical videos open in portrait.
- Premium pitch-black and glowing-orange glass theme: AMOLED black canvas with orange
  ambient glow, frosted glass cards, pills and icon buttons, orange accent tokens
  (`#FF6B00` / `#FF8800`), glowing progress lines with a thumb dot, and frosted "Resume at"
  and folder count pills.
- Tap feedback on every interactive element via `Modifier.glowAndVibrateOnTap()`: orange
  glow burst halo, damped micro-shake and tilt, 0.96 press dip, and a light haptic click.
- Player activity keeps portrait and landscape rotation without restarting playback
  (`configChanges` covers orientation, screenSize, keyboardHidden) and stays immersive.

## v2.4 changelog

- Private folder: `FLAG_SECURE` blocks screenshots and the Recents preview while it is open;
  the vault locks again when the app goes to the background.
- Smart resume: saved points at or past 95% of the video duration restart from 0.
- Subtitle styling: color (White, Yellow, Cyan, Green), text edge (None, Outline, Drop shadow)
  and background opacity (0-100%) settings, applied to ExoPlayer subtitles.
- Fixed ASS subtitle delay shifting for standard `Dialogue:` lines.
- Added JVM unit tests for resume decisions and subtitle time shifting, plus a GitHub Actions
  CI workflow that runs unit tests and builds the debug APK.

## v2.2 changelog (previous)

- `PlaybackService`: starts with `ContextCompat.startForegroundService`, handles `ACTION_STOP`
  (stops playback and removes the foreground notification), pauses/stops in `onTaskRemoved`
  when not playing, and persists position + uri to `PlaybackStore` periodically and in
  `onDestroy()` so progress survives OS process death.
- Android 13+: "Audio-only background play" requests `POST_NOTIFICATIONS` at runtime only when
  the toggle is switched on and only when permission is not yet granted; denial is handled
  without crashing.
- `ExternalSubtitles`: one deterministic shifted file per source subtitle
  (`<hash>.shifted.<ext>`) overwritten on each delay change; shifted copies are capped at
  10 files / 5 MB in `cacheDir/subs`. Delay shifting runs on `Dispatchers.IO` and the player
  item is rebound on the main thread when the file is ready, so dragging delay never stalls
  frames.
- Release signing safety: `assembleRelease` logs a clear warning when `hasReleaseSigning` is
  false; `lp.require.release.signing=true` / `LP_REQUIRE_RELEASE_SIGNING=true` makes the
  release build fail when signing secrets are missing.
- `PlayerActivity.kt` slimmed from 2,369 to under 1,200 lines by extracting `FrameCapture`,
  `SleepAndLoopController`, `SubtitleManager`, `PlayerWindowController`, `PlayerActionsFactory`,
  `PlayerListener`, `PlayerDiagnostics`, `PlayerErrorActions`, `PlayerLauncher` and
  `PlayerScreen`. Behavior is unchanged.
- New: Private folder (hidden vault) with `androidx.biometric:biometric` BiometricPrompt and
  PIN fallback.
- New: cumulative double-tap seek indicator (`+10s`, `+20s`, `+30s`).
- New: persistent per-video `subDelaySec` and `volumeBoostPct` in `PlaybackEntry`.
- New: Continue Watching row for unfinished videos with progress bars, folder jump button and
  fast-scroll rail in the library.
- `MainActivity` now extends `FragmentActivity` (needed by BiometricPrompt); ProGuard keeps
  BiometricPrompt and the new helper classes.
- Dependencies: added `androidx.biometric:biometric:1.1.0`. Media3 stays at 1.5.1, LibVLC 3.6.5.

### Needs verification on a real device

These items could not be checked on a device or emulator in the build environment:

- Android 13+ POST_NOTIFICATIONS prompt when enabling background audio (grant and deny paths).
- Background playback notification, `ACTION_STOP`, Recents swipe behavior and progress restore
  after the OS kills the process.
- BiometricPrompt unlock and PIN setup/unlock on a device with and without enrolled biometrics.
- Subtitle delay shifting on large `.srt`/`.ass` files while dragging delay (check for frame
  drops and that only one shifted copy per subtitle remains in `cacheDir/subs`).
- Cumulative double-tap seek indicator, private folder hide/unhide, Continue Watching row,
  fast-scroll rail and folder jump on different screen sizes.
- Restoring per-video subtitle delay and volume boost after closing and reopening a video.

## Notes and limits

- ExoPlayer runs hardware decoders first with Media3 decoder fallback enabled, so software
  is the fallback. A per-file saved result (URI + size + modified time) can ask for software
  or route the file straight to LibVLC next time. LibVLC tries hardware decoding first when
  allowed and falls back once to software at the current position on error.
- Repair chain on decode failure / no first frame / stall: ExoPlayer ->
  embedded LibVLC -> error card with Retry, VLC engine and Open externally.
- MKV HEVC is detected by a container header probe on `Dispatchers.IO` (cached per URI);
  an unknown profile is treated as "try ExoPlayer". ExoPlayer gets the resume position in
  `setMediaItems(items, start, resumeMs)` before `prepare()`.
- MediaStore `content://` files are opened through a real file descriptor in LibVLC and kept
  open for the session. External subtitles are copied to the cache for LibVLC.
- Decoder limits are physical. A codec with no decoder on the device (some AV1, VP9 profile
  2, 10-bit HEVC on old chips) cannot play on that phone with any engine.
- Playback state saves are asynchronous on `Dispatchers.IO` (Mutex serialized), so pause /
  stop / destroy never block the main thread. History keeps the newest 300 entries.
- Rename and delete use MediaStore, which asks for user consent on Android 11+.
- PiP needs Android 8+.

## v2.1 changelog (previous)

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
