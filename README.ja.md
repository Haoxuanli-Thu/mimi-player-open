<p align="center"><img src="branding/mimi-icon.svg" width="96" alt="MIMI のアイコン"></p>

# MIMI 耳边

[中文](README.md) · **日本語** · [English](README.en.md)

**お気に入りの音を、レコード棚に並べよう。**

MIMI は Android 向けのオーディオプレーヤーです。立体のレコード棚から今日の一枚を選んで、スマートフォンを横にすれば机の上の小さなプレーヤーに。外は晴れていても、耳もとには雨を降らせられます。

[Android APK をダウンロード](https://github.com/Haoxuanli-Thu/mimi-player-open/releases/latest) · [テーマギャラリー](#テーマギャラリー) · [PC ライブラリの設定（中国語）](desktop/README.md) · [ビルド手順](#ソースからビルド)

![「夏日潮汐」の横画面デスクモード](docs/images/desk.webp)

## MIMI でできること

- **レコード棚をめくる。** 標準の棚、クラシックなリスト、6 種類の立体テーマを選べます。テーマの空は端末の時刻に合わせて移り変わります。端末を横にすればデスクモードへ。
- **自分のライブラリを整える。** フォルダーごとの整理、曲の検索、お気に入り、前回の続きからの再生に対応。PC ライブラリからの再生やダウンロードもできます。
- **部屋に音を添える。** 雨、窓越しの雨、波、扇風機の音を収録しています。
- **好きなところをもう一度。** A–B リピート、再生速度の調整、歌詞と字幕、スリープタイマーを備えています。

## テーマギャラリー

同じアルバム『海辺のラジオ』を、違う風景で。画像をクリックすると拡大できます。

| 素紙清音（標準の棚） | 架前一席（棚の前の一席） | 盒中庭院（箱の中の庭） | 回环木轨（木のレール） |
| :---: | :---: | :---: | :---: |
| <a href="docs/images/theme-native.webp"><img src="docs/images/theme-native.webp" width="164" alt="標準の立体レコード棚"></a> | <a href="docs/images/theme-table.webp"><img src="docs/images/theme-table.webp" width="164" alt="棚の前の一席"></a> | <a href="docs/images/theme-garden.webp"><img src="docs/images/theme-garden.webp" width="164" alt="箱の中の庭"></a> | <a href="docs/images/theme-rail.webp"><img src="docs/images/theme-rail.webp" width="164" alt="木のレール"></a> |

| 风铃回廊（風鈴の回廊） | 像素深处（ピクセルの奥） | 夏日潮汐（夏の潮） | クラシックリスト |
| :---: | :---: | :---: | :---: |
| <a href="docs/images/theme-wind.webp"><img src="docs/images/theme-wind.webp" width="164" alt="風鈴の回廊"></a> | <a href="docs/images/theme-pixel.webp"><img src="docs/images/theme-pixel.webp" width="164" alt="ピクセルの奥"></a> | <a href="docs/images/theme-tide.webp"><img src="docs/images/theme-tide.webp" width="164" alt="夏の潮"></a> | <a href="docs/images/theme-classic.webp"><img src="docs/images/theme-classic.webp" width="164" alt="クラシックリストのアルバム一覧"></a> |

*画像はサンプルライブラリを表示した Android エミュレーターで撮影しました。[雨音の再生画面](docs/images/player.webp)もご覧いただけます。*

## さっそく聴いてみよう

1. Android 13 以上の ARM64 端末に [最新 APK](https://github.com/Haoxuanli-Thu/mimi-player-open/releases/latest) をインストールします。公開版は従来の個人版と併用できます。
2. 「环境音」から雨音を選んでみましょう。「设置 → 隐藏空间」から端末内の音源フォルダーを取り込めます。
3. PC のアルバムをレコード棚に並べるには、[PC ライブラリの手順](desktop/README.md)に従って音源をまとめ、スマートフォンをペアリングします。

## ソースからビルド

JDK 17、Python 3、Android SDK Platform 36、Android Build Tools 36 を用意し、リポジトリのルートで実行します。

```sh
python tools/prepare-native-libs.py
./gradlew :app:assembleDebug
```

Windows では `gradlew.bat` を使います。準備スクリプトは LibVLC、FFmpegKit、libarchive を取得して検証します。APK の出力先は `app/build/outputs/apk/debug/` です。MIMI は Kotlin、Java、Jetpack Compose、独自の 3D 描画を使っています。単体テストは `./gradlew :app:testQaUnitTest` で実行できます。

機能の提案や不具合報告は Issues へ。バージョン、Android のバージョン、再現手順を添えてください。

MIMI のソースコードは [MIT ライセンス](LICENSE)です。依存関係と音源の出典は[第三者の著作物に関する表示](THIRD_PARTY_NOTICES.md)と[環境音のクレジット](app/src/main/assets/ambient/NOTICE.txt)をご覧ください。
