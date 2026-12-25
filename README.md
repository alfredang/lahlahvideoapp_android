# LahLah Video for Android

Cut the clips on your phone into a finished video: trim, caption, add music and looks, then export.

A native Android video editor by Tertiary Infotech Academy, and the companion of [LahLah Video for Mac, Windows and iPhone](https://github.com/alfredang/LahLahVideo). All four apps read the same project files.

![Kotlin](https://img.shields.io/badge/Kotlin-2.0-7F52FF?logo=kotlin&logoColor=white)
![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?logo=jetpackcompose&logoColor=white)
![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)

<p align="center">
  <img src="store/screenshots/1-editor.png" alt="The editor: player, timeline and tools" width="19%">
  <img src="store/screenshots/2-text.png" alt="Text styles" width="19%">
  <img src="store/screenshots/3-looks.png" alt="Looks" width="19%">
  <img src="store/screenshots/4-stickers.png" alt="Stickers" width="19%">
  <img src="store/screenshots/5-export.png" alt="Export in 720p, 1080p or 4K" width="19%">
</p>

## What it does

- **Timeline:** split, trim, reorder, duplicate, speed, volume, fades, overlays, undo and redo
- **Style:** 14 transitions, 7 looks, 7 text styles, 24 stickers
- **Sound:** music and voice-over from your files; music dips under the voice
- **Captions:** import an `.srt` file
- **Shapes:** 9:16, 16:9, 1:1 and 4:5, exported in 720p, 1080p or 4K
- **Files:** opens `.lahlah` projects and `lahlah-edit.json` hand-off files
- **Theme:** light (the default), dark or system, under Settings
- **Private:** no account, no ads, no data collected

Not in this version (the desktop app has them): recording a voice-over, automatic captions, the AI assistant, the Check tab, shot-order import, episodes, cover, end credits, and posting to YouTube, TikTok or Instagram.

**Status, 26 December 2026:** version 1.1 has been sent to Google Play and is waiting for review. It is not on the store yet.

## Build

Needs Android Studio, or JDK 17 and the Android SDK.

```bash
./gradlew :app:assembleDebug                 # debug app
./gradlew :app:testDebugUnitTest             # timeline, hand-off and .srt tests
./gradlew :app:connectedDebugAndroidTest     # exports real videos and checks the pixels, then drives the whole app
./gradlew :app:bundleRelease                 # signed AAB; needs keystore.properties (never committed)
```

`connectedDebugAndroidTest` runs on every connected device. Give the emulator at least four cores.

## How it is built

| Folder | What is there |
|---|---|
| `core/` | The data model, pure timeline operations, and the hand-off and `.srt` readers |
| `render/` | One OpenGL painter for both the preview and the export, the video decoders, the sound mixer and the exporter |
| `ui/` | Jetpack Compose screens: the Create, Videos and Settings tabs, editor, timeline and panels |

The formats `lahlah-project/1` and `lahlah-edit/1` are shared with the other apps, so field names must not change.

## Release

`CHANGELOG.md` holds the Play release notes. `scripts/play_release.py --dry-run` checks a release, and without the flag it publishes one.

[Privacy](https://www.tertiaryinfotech.com/privacy) · [Terms](https://www.tertiaryinfotech.com/terms)

© 2026 Tertiary Infotech Academy Pte Ltd
