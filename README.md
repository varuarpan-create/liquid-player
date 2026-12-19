# Liquid Player

A premium AMOLED "liquid glass" video player for Android. Kotlin, Jetpack Compose, Media3 (ExoPlayer).
Two tabs only: Video and Playlist. No music features anywhere.

## Build

Requirements: Android Studio Ladybug or newer (AGP 8.7.3), JDK 17+.

```
./gradlew assembleRelease
```

APK output: `app/build/outputs/apk/release/app-release.apk`

The release build is signed with the fixed key in `keystore/liquidplayer-release.jks` (alias
`liquidplayer`, store and key password `liquidplayer`, APK Signature Scheme v2 + v3). Keep this
keystore in every future build so new versions install as an update over older ones.

Verified in this environment with JDK 21, Android SDK platform 35 and build-tools 35.0.0:
`BUILD SUCCESSFUL`. The app has not been installed on a phone or emulator, so runtime behaviour
(playback, gestures, PiP) is unverified on a real device.

## Install

```
adb install -r app/build/outputs/apk/release/app-release.apk
```

## Structure

```
app/src/main/java/com/liquidplayer/app/
  LiquidApp.kt              application, holds the stores
  MainActivity.kt           Compose host, accent theme
  Permissions.kt            READ_MEDIA_VIDEO / READ_EXTERNAL_STORAGE gate
  data/Models.kt            VideoItem, VideoFolder, enums (sort, filter, layout, resume, decoder)
  data/VideoRepository.kt   MediaStore scan + ContentObserver auto refresh
  data/ThumbnailLoader.kt   MediaStore thumbnails, LruCache, retriever fallback
  data/PlaybackStore.kt     per-uri position / speed / aspect / brightness, DataStore
  data/PlaylistStore.kt     playlists, DataStore
  data/SettingsStore.kt     all settings, DataStore
  data/MediaActions.kt      rename, delete (consent flow), share, open with, details
  ui/AppRoot.kt             nav host, permission gate, bottom bar
  ui/components/Glass.kt    glass card, pill, floating button, thumbnail, skeleton
  ui/library/*              library, folders, search, sort, filter, grid/list
  ui/playlist/*             playlists and playlist detail
  ui/settings/*             settings
  ui/player/PlayerActivity.kt  ExoPlayer engine, tracks, PiP, brightness, resume
  ui/player/PlayerUi.kt        player overlay, gestures, panels
```

## Player gestures

- single tap: show / hide controls, double tap left / right / middle: seek back / forward / play-pause
- long press: temporary boost to the configured long-press speed (default 2x)
- horizontal drag: scrub with a preview HUD, drag release seeks
- vertical drag: left half brightness, right half volume
- pinch: zoom 1x to 4x, tap the zoom pill to reset

## Notes and limits

- Version 2.0, versionCode 16. Settings > Decoder has Auto (default), Hardware and Software.
  Auto tries hardware first and falls back to software/VLC on codec or profile failure.
  Playback repair chain when a decode error happens
  (ERROR_CODE_DECODING_FAILED / DECODER_INIT_FAILED / DECODER_QUERY_FAILED / broken container):
  1. non-HEVC files are replayed with the software decoders (c2.android.*, omx.google.*) placed first
     while hardware decoders stay in the list,
  2. if that fails too (or at once for HEVC, which is routed from cached capability probes), the file
     is handed to the built-in LibVLC engine (hardware first, then LibVLC's own software decoders
     automatically).
  The error card only appears when both stages already failed, so Retry is not the first answer.
- The error card now also offers "Software decoder" and "Try VLC engine" as explicit actions, and the
  message names the codec and mime type that failed, for example "(c2.qti.hevc.decoder) · video/hevc".
- Settings > Decoder > Software is applied live, including to a video that is already open: the player
  rebuilds itself in place and keeps the position. Software mode keeps the hardware decoders as a last
  resort instead of dropping them, so files whose codec has no software decoder still play.
- LibVLC fallback details: MediaStore `content://` uris are opened as a real file descriptor and kept
  open for the session (LibVLC cannot reliably open a content:// location string), the video surface is
  attached only once the layout is in a window, and a failed engine init (missing native lib, unsupported
  ABI) is caught so the app stays on ExoPlayer with a message instead of crashing or going black.
- Decoder limits are physical. A codec the device has no hardware or software decoder for (some AV1,
  VP9 profile 2, 10-bit HEVC on older chips, 8K beyond the chip's limits) cannot be played by any of the
  three paths on that phone. LibVLC adds format support, not CPU power.
- Volume gestures change the system media stream (needs MODIFY_AUDIO_SETTINGS for the audio focus
  request). Brightness is per-window, not the system setting.
- Playback state is saved every 8 seconds, on pause, on stop and on destroy, so progress survives
  process death and reboots.
- Rename and delete use MediaStore, which asks for user consent on Android 11+.
- PiP needs Android 8+. Auto-enter PiP on home is used on Android 12+; older versions use onUserLeaveHint.
