<p align="center"><img src="branding/mimi-icon.svg" width="96" alt="MIMI icon"></p>

# MIMI 耳边

[中文](README.md) · [日本語](README.ja.md) · **English**

**Give your favorite sounds a record shelf of their own.**

MIMI is an audio player for Android. Flip through a 3D shelf and pull out today’s record. Turn your phone sideways and it becomes a little desk player. Even on a sunny day, you can have rain in your headphones.

[Download the Android APK](https://github.com/Haoxuanli-Thu/mimi-player-open/releases/latest) · [PC library setup (Chinese)](desktop/README.md) · [Build from source](#build-from-source)

![MIMI record shelf in landscape desk mode](docs/images/desk.webp)

| 3D record shelf | Ambient player |
| --- | --- |
| <img src="docs/images/shelf.webp" width="280" alt="3D record shelf in portrait mode"> | <img src="docs/images/player.webp" width="280" alt="Rain sounds on the playback screen"> |

*Captured on an Android emulator with a sample library.*

## What’s inside?

- **A shelf you can explore.** Choose the original shelf, the classic list, or one of six 3D themes. The sky shifts with your phone’s local time. Rotate your phone for desk mode.
- **A collection of your own.** Organize files by folder, search, save favorites, and pick up where you left off. Stream or download from the MIMI library service on your computer.
- **A little weather.** Start with rain, rain heard through a window, pebble-beach waves, or an electric fan.
- **That one part, on repeat.** Set an A–B loop, adjust playback speed, follow lyrics or subtitles, and let the sleep timer pause playback.

## Start listening

1. Install the [latest APK](https://github.com/Haoxuanli-Thu/mimi-player-open/releases/latest) on an ARM64 device running Android 13 or newer. The public build can sit alongside the earlier personal edition.
2. Try a rain track under 「环境音」 (Ambient). To import your own folders, set up a local collection under 「设置 → 隐藏空间」 (Settings → Private Library).
3. To fill the record shelf from your computer, follow the [PC library guide](desktop/README.md), then pair your phone.

## Build from source

Install JDK 17, Python 3, Android SDK Platform 36, and Android Build Tools 36. From the repository root, run the following commands.

```sh
python tools/prepare-native-libs.py
./gradlew :app:assembleDebug
```

Use `gradlew.bat` on Windows. The preparation script downloads and checks LibVLC, FFmpegKit, and libarchive. The APK appears under `app/build/outputs/apk/debug/`. MIMI uses Kotlin, Java, Jetpack Compose, and a custom 3D renderer. Run `./gradlew :app:testQaUnitTest` for the Android unit tests.

Ideas and bug reports are welcome in Issues. Include the app version, Android version, and steps to reproduce.

MIMI source is available under the [MIT License](LICENSE). See the [third-party notices](THIRD_PARTY_NOTICES.md) and [ambient audio credits](app/src/main/assets/ambient/NOTICE.txt) for dependency and media attributions.
