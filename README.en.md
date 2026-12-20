<p align="center"><img src="branding/mimi-icon.svg" width="96" alt="MIMI icon"></p>

# MIMI 耳边

[中文](README.md) · [日本語](README.ja.md) · **English**

**Give your favorite sounds a record shelf of their own.**

MIMI is an audio player for Android. Flip through a 3D shelf and pull out today’s record. Turn your phone sideways and it becomes a little desk player. Even on a sunny day, you can have rain in your headphones.

[Download the Android APK](https://github.com/Haoxuanli-Thu/mimi-player-open/releases/latest) · [Theme gallery](#theme-gallery) · [PC library setup (Chinese)](desktop/README.md) · [Build from source](#build-from-source)

![Summer Tide in landscape desk mode](docs/images/desk.webp)

## What’s inside?

- **A shelf you can explore.** Choose the original shelf, the classic list, or one of six 3D themes. The sky shifts with your phone’s local time. Rotate your phone for desk mode.
- **A collection of your own.** Organize files by folder, search, save favorites, and pick up where you left off. Stream or download from the MIMI library service on your computer.
- **A little weather.** Start with rain, rain heard through a window, pebble-beach waves, or an electric fan.
- **That one part, on repeat.** Set an A–B loop, adjust playback speed, follow lyrics or subtitles, and let the sleep timer pause playback.

## Theme gallery

One album, *Seaside Radio*, in seven different settings. Select an image for a closer look.

| Original Shelf | A Seat by the Shelf | Garden in a Box | Wooden Loop |
| :---: | :---: | :---: | :---: |
| <a href="docs/images/theme-native.webp"><img src="docs/images/theme-native.webp" width="164" alt="Original 3D record shelf"></a> | <a href="docs/images/theme-table.webp"><img src="docs/images/theme-table.webp" width="164" alt="A Seat by the Shelf"></a> | <a href="docs/images/theme-garden.webp"><img src="docs/images/theme-garden.webp" width="164" alt="Garden in a Box"></a> | <a href="docs/images/theme-rail.webp"><img src="docs/images/theme-rail.webp" width="164" alt="Wooden Loop"></a> |

| Wind Chime Walk | Pixel Depths | Summer Tide | Classic List |
| :---: | :---: | :---: | :---: |
| <a href="docs/images/theme-wind.webp"><img src="docs/images/theme-wind.webp" width="164" alt="Wind Chime Walk"></a> | <a href="docs/images/theme-pixel.webp"><img src="docs/images/theme-pixel.webp" width="164" alt="Pixel Depths"></a> | <a href="docs/images/theme-tide.webp"><img src="docs/images/theme-tide.webp" width="164" alt="Summer Tide"></a> | <a href="docs/images/theme-classic.webp"><img src="docs/images/theme-classic.webp" width="164" alt="Soundtrack albums in the classic list"></a> |

*Captured on an Android emulator with a sample library. See also the [rain playback screen](docs/images/player.webp).*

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
