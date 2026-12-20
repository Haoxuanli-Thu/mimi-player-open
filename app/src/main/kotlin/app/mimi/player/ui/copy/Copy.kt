package app.mimi.player.ui.copy

/**
 * User-visible copy from the vinyl UI at commit 39eeedf.
 * Constants are the source text. Functions keep the source pieces and the spaces around each hole.
 * Sticker-only strings are omitted, and so are the hidden-space pages and the tools screens.
 * press-whitehole.js draws the white-hole transition and has no user-visible Chinese; the page it reveals is Queue.
 */
object Copy {
    object Shell {
        /** app.js:1020 */
        const val tabOst = "原声"

        /** app.js:1020 */
        const val tabAmbient = "环境音"

        /** app.js:1020 */
        const val tabFavorites = "收藏"

        /** app.js:1086 */
        const val nowPlaying = "正在播放"

        /** app.js:1072 */
        fun nowPlayingNamed(name: String) = "正在播放：${name}"

        /** index.html:47 */
        const val mainNav = "主导航"

        /** index.html:62 */
        const val close = "关闭"

        /** app.js:423 */
        const val noticeTimeout = "操作超时，请重试"

        /** app.js:779 */
        const val noticeImporting = "正在导入作品…"

        /** app.js:788 */
        const val noticeRefreshed = "已刷新作品"

        /** app.js:800 */
        fun importedWorks(count: String) = "已导入 ${count} 部作品"

        /** app.js:803 */
        const val noticeFailed = "操作失败"
    }

    object Public {
        /** public-listening.js:1383 */
        const val shelfOst = "原声架"

        /** public-listening.js:1383 */
        const val shelfAmbient = "环境音"

        /** public-listening.js:1383 */
        const val shelfFavorites = "收藏"

        /** public-listening.js:1386 */
        const val searchOst = "搜索原声"

        /** public-listening.js:1386 */
        const val searchAmbient = "搜索环境音"

        /** public-listening.js:1386 */
        const val searchFavorites = "搜索收藏"

        /** public-listening.js:1411 */
        const val search = "搜索"

        /** public-listening.js:1412 */
        const val settings = "设置"

        /** public-listening.js:1419 */
        const val clearSearch = "清除搜索"

        /** public-listening.js:1422 */
        const val searchResults = "搜索结果"

        /** public-listening.js:1424 */
        const val browseMode = "原声浏览方式"

        /** public-listening.js:1592 */
        fun byGame(count: String) = "按游戏 ${count}"

        /** public-listening.js:1592 */
        fun allAlbums(count: String) = "全部专辑 ${count}"

        /** public-listening.js:1592 */
        fun favoritesCount(count: String) = "收藏 ${count}"

        /** public-listening.js:1509 */
        const val noMatchingFavorites = "没有匹配的收藏"

        /** public-listening.js:1509 */
        const val noMatchingTracks = "没有匹配的曲目或专辑"

        /** public-listening.js:1616 */
        const val noFavorites = "还没有收藏"

        /** public-listening.js:1617 */
        const val browseOst = "浏览原声"

        /** public-listening.js:1617 */
        const val browseAmbient = "浏览环境音"

        /** public-listening.js:1619 */
        const val noFavoriteOst = "还没有收藏的原声"

        /** public-listening.js:1621 */
        const val noAmbient = "暂无环境音"

        /** public-listening.js:1621 */
        const val noGames = "暂无游戏原声"

        /** public-listening.js:1622 */
        const val connectRemote = "连接远程资料库"

        /** public-listening.js:1532 */
        const val searchTracks = "曲目"

        /** public-listening.js:1571 */
        fun gameShelfMeta(albums: String, tracks: String) = "$albums 张专辑 · $tracks 首"

        /** public-listening.js:1651 */
        const val switchToList = "切换为列表"

        /** public-listening.js:1651 */
        const val switchToField = "切换为唱片阵列"

        /** public-listening.js:1682 */
        const val fieldAmbient = "环境音"

        /** public-listening.js:1695 */
        fun fieldAlbums(count: String) = "${count} 张专辑"

        /** public-listening.js:1716 */
        const val fieldKindAmbient = "环境音"

        /** public-listening.js:1716 */
        const val fieldKindGame = "游戏"

        /** public-listening.js:1716 */
        const val fieldKindAlbum = "专辑"

        /** public-listening.js:1716 */
        const val openAlbum = "打开专辑"

        /** public-listening.js:1819 */
        const val recent = "最近常听"

        /** public-listening.js:1820 */
        const val chain = "连播"

        /** public-listening.js:1824 */
        fun playTitle(title: String) = "播放 ${title}"

        /** app.js:514 */
        const val loadMore = "加载更多"

        /** public-listening.js:100 */
        const val fallbackAmbient = "环境音"

        /** public-listening.js:100 */
        const val fallbackAlbum = "原声专辑"

        /** public-listening.js:1552 */
        fun tileLabel(title: String, meta: String) = "$title，$meta"

        /** app.js:466 */
        fun coverAlt(title: String) = "${title}封面"

        /** public-listening.js:1179 */
        fun count(n: String, ambient: Boolean) = "$n " + if (ambient) "段" else "首"

        /** press-field.js:1981 */
        const val switchAlbum = "切换专辑"

        /** press-field.js:1990 */
        const val fieldPlay = "播放"

        /** press-field.js:2056 */
        const val fieldPause = "暂停"

        /** press-field.js:2056 */
        fun fieldPlayTitle(title: String) = "播放 ${title}"

        /** press-field.js:1993 */
        const val fieldOverview = "俯瞰全部"

        /** press-field.js:1991 */
        const val fieldOpen = "打开专辑"

        /** press-field.js:2024 */
        const val fieldKindFallback = "专辑"

        /** press-field.js:2030 */
        fun fieldSub(name: String) = " · ${name}"

        /** public-listening.js:1838 */
        fun gameCount(albums: String, tracks: String, duration: String = "") =
            listOf("${albums} 张专辑", "${tracks} 首", duration).filter { it.isNotEmpty() }.joinToString(" · ")

        /** public-listening.js:1840 */
        const val backToShelf = "返回原声架"

    }

    object Album {
        /** public-listening.js:1901 */
        const val back = "返回"

        /** public-listening.js:1903 */
        const val unfavorite = "取消收藏"

        /** public-listening.js:1903 */
        const val favorite = "收藏专辑"

        /** public-listening.js:1904 */
        const val offline = "离线下载"

        /** public-listening.js:1905 */
        const val more = "更多"

        /** public-listening.js:1880 */
        const val pause = "暂停"

        /** public-listening.js:1880 */
        const val resume = "继续播放"

        /** public-listening.js:1880 */
        const val playAll = "播放全部"

        /** public-listening.js:1920 */
        const val shuffle = "随机"

        /** public-listening.js:1927 */
        const val noTracks = "暂无曲目"

        /** public-listening.js:1961 */
        const val restart = "从头播放"

        /** public-listening.js:1962 */
        const val unfavoriteMenu = "取消收藏"

        /** public-listening.js:1962 */
        const val favoriteMenu = "收藏专辑"

        /** public-listening.js:1963 */
        const val offlineMenu = "离线下载"
    }

    object Player {
        /** public-listening.js:2109 */
        const val collapse = "收起"

        /** public-listening.js:2110 */
        fun trackIndex(index: String, total: String) = "第 $index / $total 首"

        /** public-listening.js:2111 */
        const val queueAndMore = "曲目与更多"

        /** public-listening.js:2117 */
        fun viewAlbum(name: String) = "查看专辑：$name"

        /** public-listening.js:2117 */
        fun viewList(name: String) = "查看列表：$name"

        /** public-listening.js:2118 */
        const val unfavorite = "取消收藏"

        /** public-listening.js:2118 */
        const val favorite = "收藏专辑"

        /** public-listening.js:2124 */
        const val seek = "播放进度"

        /** public-listening.js:2132 */
        const val repeat = "循环方式"

        /** public-listening.js:2474 */
        fun repeatNamed(name: String) = "循环方式：${name}"

        /** public-listening.js:2133 */
        const val previous = "上一首"

        /** public-listening.js:2134 */
        const val play = "播放"

        /** public-listening.js:2135 */
        const val next = "下一首"

        /** public-listening.js:2466 */
        const val pause = "暂停"

        /** public-listening.js:2136 */
        const val sleep = "睡眠定时"

        /** public-listening.js:582 */
        fun sleepMinutes(minutes: String) = "${minutes}分"

        /** public-listening.js:2067 */
        fun upNext(name: String) = "下一首 · ${name}"

        /** public-listening.js:2141 */
        const val sheetTitle = "正在播放"

        /** press-spectrum.js:182 */
        const val showSpectrum = "显示频谱"

        /** press-spectrum.js:280 */
        const val spectrumDenied = "没有频谱权限，可在系统设置里允许 MIMI 使用麦克风权限后再开启"
    }

    object Queue {
        /** press-queue.js:47 */
        const val sequential = "顺序"

        /** press-queue.js:47 */
        const val list = "列表"

        /** press-queue.js:47 */
        const val single = "单曲"

        /** press-queue.js:63 */
        fun sleepMinutes(minutes: String) = "${minutes} 分钟"

        /** press-queue.js:63 */
        const val sleep = "睡眠定时"

        /** press-queue.js:91 */
        const val up = "返回上级"

        /** press-queue.js:91 */
        const val root = "作品根目录"

        /** press-queue.js:127 */
        const val volume = "音量"

        /** press-queue.js:132 */
        const val playAll = "播放全部"

        /** press-queue.js:133 */
        const val shuffle = "随机"

        /** press-queue.js:136 */
        const val repeat = "循环方式"

        /** press-queue.js:154 */
        const val trackList = "曲目列表"

        /** press-queue.js:170 */
        const val close = "关闭"

        /** press-queue.js:176 */
        const val grouping = "曲目分组"

        /** press-queue.js:176 */
        const val allTracks = "全部曲目"

        /** press-queue.js:176 */
        const val byFolder = "按文件夹"

        /** public-listening.js:2320 */
        fun count(n: String, ambient: Boolean) = "$n " + if (ambient) "段" else "首"
    }

    object Sheets {
        /** press-sheets.js:32 */
        const val speed = "速度"

        /** press-sheets.js:33 */
        const val repeat = "循环"

        /** press-sheets.js:34 */
        const val timer = "定时"

        /** press-sheets.js:32 */
        fun speedValue(speed: String) = "${speed}×"

        /** press-sheets.js:36 */
        const val trackSection = "曲目"

        /** press-sheets.js:36 */
        const val trackInfo = "曲目信息"

        /** press-sheets.js:37 */
        const val editTrackName = "编辑曲目显示名"

        /** press-sheets.js:38 */
        const val subtitles = "字幕"

        /** press-sheets.js:38 */
        const val subtitleVersion = "字幕版本"

        /** press-sheets.js:39 */
        const val generateZh = "生成中文字幕"

        /** press-sheets.js:40 */
        const val subtitleJobs = "字幕任务"

        /** press-sheets.js:41 */
        const val searchSubtitles = "搜索字幕"

        /** press-sheets.js:42 */
        const val follow = "自动跟随"

        /** press-sheets.js:43 */
        const val subtitleSync = "字幕校时"

        /** press-sheets.js:44 */
        const val earlierHalf = "提前 0.5 秒"

        /** press-sheets.js:44 */
        const val reset = "重置"

        /** press-sheets.js:44 */
        const val laterHalf = "延后 0.5 秒"

        /** press-sheets.js:45 */
        const val loopSection = "片段循环"

        /** press-sheets.js:45 */
        const val abLoop = "A-B 循环"

        /** press-sheets.js:28 */
        const val setStart = "设置起点"

        /** press-sheets.js:28 */
        const val setEnd = "设置终点"

        /** press-sheets.js:28 */
        const val clearLoop = "清除循环"

        /** press-sheets.js:23 */
        fun delayLater(delay: String) = "延后 ${delay} 秒"

        /** press-sheets.js:23 */
        fun delayEarlier(delay: String) = "提前 ${delay} 秒"

        /** press-sheets.js:23 */
        const val delaySynced = "同步"

        /** press-sheets.js:97 */
        const val unitMinute = "分钟"

        /** press-sheets.js:100 */
        const val durationLabel = "定时时长（分钟）"

        /** press-sheets.js:105 */
        fun preset(minutes: String) = "${minutes}分"

        /** press-sheets.js:107 */
        const val stopTimer = "关闭定时"

        /** press-sheets.js:126 */
        const val stopsAfter = "后停止播放"

        /** press-sheets.js:131 */
        fun sleepAction(active: Boolean, minutes: String) =
            (if (active) "重新定时 · " else "开始定时 · ") + minutes + " 分钟"

        /** app.js:2441 */
        const val optionsTitle = "播放选项"

        /** app.js:2431 */
        const val subtitleEmbeddedValue = "视频内嵌字幕"

        /** app.js:2433 */
        const val subtitleOffValue = "关闭"

        /** app.js:2436 */
        const val subtitleGeneratedValue = "中文 · 自动生成"

        /** app.js:2438 */
        const val noSubtitles = "无字幕"

        /** app.js:2117 */
        const val speedTitle = "播放速度"

        /** app.js:2123 */
        const val repeatTitle = "循环方式"

        /** app.js:2134 */
        const val sleepTitle = "睡眠定时"

        /** app.js:2143 */
        const val subtitleTitle = "字幕版本"

        /** app.js:2125 */
        const val repeatSequential = "顺序播放"

        /** app.js:2126 */
        const val repeatList = "列表循环"

        /** app.js:2127 */
        const val repeatSingle = "单曲循环"

        /** app.js:2147 */
        const val generatedZh = "中文 · 自动生成"

        /** app.js:2149 */
        const val embeddedSubtitles = "视频内嵌字幕"

        /** app.js:2150 */
        const val subtitlesOff = "关闭字幕"

        /** app.js:2161 */
        const val backToOptions = "返回播放选项"

        /** app.js:2161 */
        const val backToPlayer = "返回正在播放"

        /** app.js:2161 */
        const val close = "关闭"

        /** app.js:2357 */
        const val back = "返回"

        /** public-listening.js:941 */
        const val offlineTitle = "离线下载"

        /** public-listening.js:2550 */
        const val offlineProgress = "专辑离线进度"

        /** public-listening.js:2553 */
        const val downloadedCount = "已下载（首）"

        /** public-listening.js:2554 */
        const val pendingCount = "待下载（首）"

        /** public-listening.js:2556 */
        const val downloadAlbum = "下载此专辑"

        /** public-listening.js:2557 */
        const val deleteOffline = "删除离线文件"

        /** public-listening.js:2559 */
        const val downloadDetails = "曲目下载明细"

        /** public-listening.js:896 */
        const val downloaded = "已下载"

        /** public-listening.js:896 */
        const val pending = "待下载"

        /** public-listening.js:913 */
        const val downloading = "正在下载"

        /** public-listening.js:913 */
        const val noTracks = "暂无曲目"

        /** public-listening.js:913 */
        const val progress = "离线进度"

        /** public-listening.js:913 */
        const val allDownloaded = "全部已下载"

        /** public-listening.js:920 */
        const val downloadBusy = "下载中…"

        /** public-listening.js:920 */
        const val retryDownload = "重试下载"

        /** public-listening.js:1066 */
        const val confirmDelete = "再点一次确认删除"

        /** public-listening.js:1080 */
        const val deletedOffline = "已删除离线文件，之后在线播放"
    }

    object Settings {
        /** app.js:1804 */
        const val title = "设置"

        /** app.js:1715 */
        const val back = "返回"

        /** app.js:1674 */
        const val enterHidden = "进入隐藏空间"

        /** app.js:1674 */
        const val lockHidden = "锁定隐藏空间"

        /** app.js:1863 */
        const val hiddenSpace = "隐藏空间"

        /** app.js:1817 */
        const val appearance = "外观"

        /** app.js:1817 */
        const val theme = "主题"

        /** app.js:65 */
        const val themeSmart = "智能入夜"

        /** app.js:65 */
        const val themeLight = "浅色"

        /** app.js:65 */
        const val themeDark = "深色"

        /** app.js:1818 */
        const val uiStyle = "界面风格"

        /** app.js:66 */
        const val vinyl = "黑胶暖纸"

        /** app.js:1778 */
        const val libraryStyle = "曲库样式"

        /** app.js:1767 */
        const val libraryField = "立体"

        /** app.js:1767 */
        const val libraryClassic = "经典"

        /** app.js:1819 */
        const val clickSounds = "点击音效"

        /** app.js:1820 */
        const val playback = "播放"

        /** app.js:1652 */
        const val playbackSpeed = "播放速度"

        /** app.js:1653 */
        const val repeatMode = "循环方式"

        /** app.js:1647 */
        fun speedValue(speed: String) = "${speed}×"

        /** app.js:1648 */
        const val repeatSequential = "顺序播放"

        /** app.js:1648 */
        const val repeatList = "列表循环"

        /** app.js:1648 */
        const val repeatSingle = "单曲循环"

        /** app.js:1821 */
        const val library = "资料库"

        /** app.js:1821 */
        const val devices = "设备与线路"

        /** app.js:1827 */
        const val connected = "已连接"

        /** app.js:1688 */
        const val offline = "离线内容"

        /** app.js:1681 */
        const val none = "无"

        /** app.js:1682 */
        fun gigabytes(value: String) = "${value} GB"

        /** app.js:1683 */
        fun megabytes(value: String) = "${value} MB"

        /** app.js:1696 */
        fun offlineUsage(size: String, works: String) = "$size · $works 部"

        /** app.js:1708 */
        const val downloaded = "已下载"

        /** app.js:1709 */
        const val works = "作品"

        /** app.js:1709 */
        fun worksCount(count: String) = "${count} 部"

        /** app.js:1711 */
        const val deleteAll = "全部删除"

        /** app.js:2729 */
        const val confirmDelete = "再点一次确认删除"

        /** app.js:2736 */
        const val deletedAll = "已删除全部离线内容"

        /** app.js:1795 */
        const val about = "关于"

        /** app.js:1795 */
        const val licenses = "开源组件"

        /** third-party.js:1 */
        const val licenseGpl = "GNU GPL v3（LGPL v3 引用）"

        /** third-party.js:1 */
        const val licenseFfmpegNotice = "FFmpegKit 第三方声明"

        /** third-party.js:1 */
        const val licenseUpstream = "原始许可声明"

        /** remote-library.js:5 */
        const val routeLan = "局域网"

        /** remote-library.js:20 */
        const val routeInUse = "使用中"

        /** remote-library.js:31 */
        const val status = "状态"

        /** remote-library.js:31 */
        const val unpaired = "未配对"

        /** remote-library.js:32 */
        const val server = "服务器"

        /** remote-library.js:33 */
        const val lastSync = "上次同步"

        /** remote-library.js:37 */
        const val routes = "线路"

        fun qualityValue(kbps: Int) = when (kbps) {
            320 -> "高 · 320"
            192 -> "标准 · 192"
            128 -> "流畅 · 128"
            else -> "原音质"
        }

        /** remote-library.js:38 */
        const val pair = "配对"

        /** remote-library.js:38 */
        const val pairCode = "资料库配对码"

        /** remote-library.js:40 */
        const val syncNow = "立即同步"

        /** remote-library.js:41 */
        const val repair = "重新配对"

        /** remote-library.js:41 */
        const val connectLibrary = "连接资料库"

        /** remote-library.js:87 */
        const val noticeIndexPending = "索引已更新，部分下载待继续"

        /** remote-library.js:87 */
        const val noticeSynced = "同步完成"

        /** remote-library.js:126 */
        const val noticeSyncing = "正在同步资料库…"

        /** remote-library.js:161 */
        const val noticeRemoteConnected = "已连接远程资料库"
    }
}
