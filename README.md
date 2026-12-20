<p align="center"><img src="branding/mimi-icon.svg" width="96" alt="MIMI 图标"></p>

# MIMI 耳边

**中文** · [日本語](README.ja.md) · [English](README.en.md)

**把喜欢的声音，摆成一架唱片。**

MIMI 是一款 Android 音频播放器。滑过立体原声架，抽出今天想听的那张唱片。把手机横过来，它又成了桌上的小音响。窗外晴空万里，耳边照样可以下雨。

[下载 Android APK](https://github.com/Haoxuanli-Thu/mimi-player-open/releases/latest) · [场景图鉴](#场景图鉴) · [电脑资料库](desktop/README.md) · [从源码构建](#从源码构建)

![夏日潮汐的横屏桌面模式](docs/images/desk.webp)

## 有什么好玩的

- **翻翻原声架**。保留「素纸清音」与经典列表，另有六个立体主题。日出和月升跟着手机时间走，横过来就是桌面模式。
- **打理自己的曲库**。按文件夹整理音频，搜索、收藏、续播。电脑上的收藏也能通过 MIMI 资料库服务点播和下载。
- **给耳边添点天气**。自然雨、隔窗雨、石滩海浪、电风扇，装好就能听。
- **把最喜欢的一段多听一遍**。A–B 循环、倍速、歌词与字幕、定时暂停都在播放器里。

## 场景图鉴

同一张《海边电台》，换个地方听。点图可查看大图。

| 素纸清音 | 架前一席 | 盒中庭院 | 回环木轨 |
| :---: | :---: | :---: | :---: |
| <a href="docs/images/theme-native.webp"><img src="docs/images/theme-native.webp" width="164" alt="素纸清音立体原声架"></a> | <a href="docs/images/theme-table.webp"><img src="docs/images/theme-table.webp" width="164" alt="架前一席"></a> | <a href="docs/images/theme-garden.webp"><img src="docs/images/theme-garden.webp" width="164" alt="盒中庭院"></a> | <a href="docs/images/theme-rail.webp"><img src="docs/images/theme-rail.webp" width="164" alt="回环木轨"></a> |

| 风铃回廊 | 像素深处 | 夏日潮汐 | 经典列表 |
| :---: | :---: | :---: | :---: |
| <a href="docs/images/theme-wind.webp"><img src="docs/images/theme-wind.webp" width="164" alt="风铃回廊"></a> | <a href="docs/images/theme-pixel.webp"><img src="docs/images/theme-pixel.webp" width="164" alt="像素深处"></a> | <a href="docs/images/theme-tide.webp"><img src="docs/images/theme-tide.webp" width="164" alt="夏日潮汐"></a> | <a href="docs/images/theme-classic.webp"><img src="docs/images/theme-classic.webp" width="164" alt="经典列表中的原声专辑"></a> |

*截图来自 Android 模拟器，使用演示曲库。另可查看[雨声播放页](docs/images/player.webp)。*

## 开始听吧

1. 在 Android 13 或更新版本的 64 位 ARM 手机上安装 [最新 APK](https://github.com/Haoxuanli-Thu/mimi-player-open/releases/latest)。公开版可与原先的个人版并存。
2. 从「环境音」挑一段雨声试试。在「设置 → 隐藏空间」可创建自己的本地作品库并导入文件夹。
3. 想把电脑上的专辑摆上原声架，按 [电脑资料库指南](desktop/README.md) 整理原声目录，再从手机配对。

## 从源码构建

准备 JDK 17、Python 3、Android SDK Platform 36 与 Android Build Tools 36。在仓库根目录运行：

```sh
python tools/prepare-native-libs.py
./gradlew :app:assembleDebug
```

Windows 使用 `gradlew.bat`。Gradle 包装器负责下载 Gradle，准备脚本会下载并校验 LibVLC、FFmpegKit 与 libarchive。调试 APK 输出到 `app/build/outputs/apk/debug/`。项目使用 Kotlin、Java、Jetpack Compose 和自绘 3D 场景。运行 `./gradlew :app:testQaUnitTest` 可执行 Android 单元测试。

## 一起打磨

欢迎在 Issues 分享使用体验。遇到问题时，附上版本号、Android 版本和复现步骤。示例文件可以使用自行合成的音频。

MIMI 源码采用 [MIT 许可证](LICENSE)。第三方依赖、字体和音频的来源见 [第三方声明](THIRD_PARTY_NOTICES.md)与[环境音素材说明](app/src/main/assets/ambient/NOTICE.txt)。
