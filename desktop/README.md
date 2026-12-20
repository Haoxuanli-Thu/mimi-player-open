# MIMI 电脑资料库

准备 Node.js 22 或更新版本。在 Windows 启动 `Start-MIMI.cmd`，或在终端运行 `node server.cjs --setup`。首次启动时，选择用于同步作品的音频文件夹。

电脑和手机使用同一 Tailscale 网络时，Windows 可运行 `Start-MIMI.cmd --enable-remote` 配置 HTTPS。打开手机上的「设置 → 资料库 → 电脑资料库」，粘贴电脑显示的配对码。进入同一局域网后，MIMI 会尝试直连。电脑运行资料库服务时，手机可以点播或下载曲目。

## 原声架和环境音

在 Windows 的 `%LOCALAPPDATA%\MIMIRemote` 下，分别创建 `原声` 和 `环境音`。在其他系统上，目录位于 `~/MIMIRemote`。两个目录都应与首次选择的资料库目录分开。

```text
MIMIRemote/
├── 原声/
│   └── 海边电台/
│       ├── 01 晨雾.flac
│       └── cover.jpg
└── 环境音/
    └── 夜雨/
        └── 窗台.opus
```

每个子文件夹是一张专辑。支持 FLAC、MP3、AAC、M4A、WAV、OGG、Opus 和 WebA。可放入 `cover.jpg`、`cover.png` 或 `cover.webp`。FLAC 曲目的标题和时长会从文件读取。

`--setup` 可重新选择作品目录。可选的 FFmpeg 用于远程音质转换，通过 `PATH` 或 `MIMI_FFMPEG` 提供。开发时在此目录运行 `node --test *.test.cjs`。
