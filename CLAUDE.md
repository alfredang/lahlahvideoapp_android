# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

LahLah Video for Android is a native video editor: a timeline with split, trim, speed, transitions, looks, text, stickers, music and `.srt` captions, exported as MP4 in 720p, 1080p or 4K. Kotlin 2.0, Jetpack Compose, Material 3, kotlinx.serialization, OpenGL ES 3 with MediaCodec, single `:app` module. No backend and no account: projects and media live in the app's files folder. It is the companion of the LahLah Video desktop and iPhone app at `../../iOS/lahlahvideoapp` (Tauri, React, TypeScript; the iPhone build is in its `ios/` folder). Always write "LahLah" with two capital Ls.

## Identity (never change)

- applicationId and namespace are both `sg.com.tertiarycourses.lahlahvideo`.
- Publishes on the corporate Google Play account only. `scripts/play_release.py` uses the shared service account key at `~/.config/tertiary/play-publisher.json` (override with `SUPPLY_JSON_KEY`).

## Commands

```bash
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
export ANDROID_HOME="$HOME/Library/Android/sdk"
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest                          # CoreTest: timeline, hand-off, .srt, theme default
./gradlew :app:testDebugUnitTest --tests "sg.com.tertiarycourses.lahlahvideo.CoreTest.srt"
./gradlew :app:connectedDebugAndroidTest                  # RenderTest and EditorTest on every connected device
./gradlew :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=sg.com.tertiarycourses.lahlahvideo.RenderTest
./gradlew :app:lintDebug
./gradlew :app:bundleRelease                              # signed AAB, needs keystore.properties
python3 scripts/play_release.py --track production --dry-run   # validate; run again without --dry-run to publish
python3 scripts/play_release.py --status
```

`play_release.py` flags: `--track` (default `production`), `--aab`, `--dry-run`, `--status`, `--skip-listing`, `--skip-bundle` (listing only), `--release-status` (default `completed`; `draft` for an app never published before). In one Play edit it sets the listing text from `store/listing.json`, replaces the icon, feature graphic and `store/screenshots/*`, uploads the AAB and stages the release. It stops if the AAB versionCode differs from `app/build.gradle.kts`.

## Architecture

Source is in `app/src/main/java/sg/com/tertiarycourses/lahlahvideo/`, in three layers.

- `core/` is pure Kotlin with no Android imports, and is what `CoreTest` covers. `Models.kt` is the `lahlah-project/1` model. `ProjectOps.kt` holds the timeline rules as extension functions on an immutable `Project`: every edit returns a new project, and the main track is magnetic (clips sit end to end and overlap only by their transition). `Handoff.kt` reads `lahlah-edit/1` hand-off files and `.srt` captions.
- `render/` draws and encodes. `FramePainter` is the one OpenGL painter used by both the live preview (`Preview`, on its own `lahlah-preview` handler thread) and the export (`Exporter`, through `Stage`), so the preview and the saved file match. `VideoSource` wraps MediaExtractor and MediaCodec per file. `Sound` decodes each file once to 48 kHz stereo PCM in `cacheDir/sound`, and that cache feeds both preview and export; in preview the sound is the clock the picture follows. `MediaFiles` owns storage: `files/projects/<id>.lahlah` and `files/media/<file>`. Imported media is copied in. `Demo` draws and synthesises the built-in demo project on the phone.
- `ui/` is Compose. `AppModel` (an `AndroidViewModel` declared in `MainActivity.kt`) holds the project list, the selected tab, the theme and at most one open `EditorModel`. `AppRoot` shows `HomeScreen` (Create, Videos, Settings tabs) when `editor` is null and `EditorScreen` otherwise; there is no Navigation library. `EditorModel` holds the open project, selection, undo and redo stacks, and autosave. `Importer` opens `.lahlah` projects and `lahlah-edit.json` files or folders.
- `MainActivity` is `singleTask` and handles `ACTION_VIEW` (JSON project or hand-off), `ACTION_SEND` and `ACTION_SEND_MULTIPLE` (videos and photos shared from the gallery become a new project).

`core/` and parts of `render/` are ports of the desktop app: `Models.kt` from `src/lib/types.ts`, `ProjectOps.kt` from `src/lib/project.ts`, `Handoff.kt` from `src/lib/handoff.ts`, `Raster.kt` from `src/lib/raster.ts`, `Demo.kt` from `src/lib/demo.ts`, and the dark and clip colours in `ui/Theme.kt` from `src/styles/tokens.css`.

Config and signing: `local.properties` holds `sdk.dir`. Release signing is read from `keystore.properties` (keys `storeFile`, `storePassword`, `keyAlias`, `keyPassword`; `storeFile` is resolved from the repo root), and the keystore is in `keystore/`. Both are gitignored. There are no API keys and no custom BuildConfig fields.

## Gotchas

- The `lahlah-project/1` and `lahlah-edit/1` formats are shared with the desktop and iPhone apps. Never rename a serialized field or enum entry (the enums are lowercase on purpose). Change the format in all apps together.
- Release notes are the bullets of the top `CHANGELOG.md` entry, cut at 495 characters. The `### Play submission` section of an entry is an internal record and is left out, so keep it last in the entry.
- `store/listing.json` is the listing text source. The script deletes every Play listing language other than the one in that file.
- The release build is minified and resource-shrunk. `app/proguard-rules.pro` is empty because kotlinx.serialization ships its own rules.
- Debug builds only: `adb shell am start -n sg.com.tertiarycourses.lahlahvideo/.MainActivity --ez demo true` opens the demo straight away, for screenshots and checks.
- `EditorTest.storeScreens` takes the five store screenshots and writes them as `store-N-*.png` to the app's external files folder on the device. UI tests find nodes by test tag (`demo`, `timeline`, `done`, `tool-Text`, `theme-Light` and so on), so keep the tags when changing screens.
- Instrumented tests export real videos and check pixels. Give the emulator at least four cores (README). Espresso is pinned to 3.7.0 because older versions do not run on Android 16.
- Light is the default theme until the user picks another (`Appearance`, stored in the `settings` SharedPreferences, covered by `CoreTest.themeIsLightUntilChosen` and `EditorTest.tabsAndTheme`). Light uses the LahLah Ember palette shared by the LahLah phone apps.
- `INTERNET` is declared only to fetch clips that a hand-off file names by `https` link. `Importer` treats any other `src` as a file beside the JSON.
- minSdk is 26 and the manifest requires OpenGL ES 3.0.
- Features that exist only in the desktop app are listed in `README.md` under "Not in this version".
