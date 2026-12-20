package app.mimi.player.ui.shell

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import app.mimi.player.core.Cue
import app.mimi.player.core.Kind
import app.mimi.player.core.MediaCore
import app.mimi.player.core.MimiCore
import app.mimi.player.core.OfflineStatus
import app.mimi.player.core.Track
import app.mimi.player.core.subtitleSelection
import app.mimi.player.ui.copy.Copy
import app.mimi.player.ui.subtitles.CaptionSearch
import app.mimi.player.ui.subtitles.Generation
import app.mimi.player.ui.subtitles.SubtitleSheets
import app.mimi.player.ui.subtitles.seekCaption
import app.mimi.player.ui.catalog.editCatalog
import app.mimi.player.ui.catalog.editClassification
import app.mimi.player.ui.catalog.trackInfo
import app.mimi.player.ui.player.HiddenPlayer
import app.mimi.player.ui.player.HiddenPlayerActions
import app.mimi.player.ui.player.HiddenPlayerModel
import app.mimi.player.ui.player.HiddenPlayerTab
import app.mimi.player.ui.player.PlayerActions
import app.mimi.player.ui.player.PlayerCaptionStatus
import app.mimi.player.ui.press.PressPrint
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.SleevePrint
import app.mimi.player.ui.public.HiddenLibraryUi
import app.mimi.player.ui.public.HiddenWorkPage
import app.mimi.player.ui.public.HiddenWorkSelection
import app.mimi.player.ui.public.hiddenCatalogNumber
import app.mimi.player.ui.public.hiddenTrackTitle
import app.mimi.player.ui.public.hiddenWorkTitle
import app.mimi.player.ui.queue.PaperSheetHost
import app.mimi.player.ui.queue.PlayOptionsActions
import app.mimi.player.ui.queue.PlayOptionsModel
import app.mimi.player.ui.queue.PlayOptionsSheet
import app.mimi.player.ui.queue.PlaybackSpeedSheet
import app.mimi.player.ui.queue.QueueActions
import app.mimi.player.ui.queue.QueueModel
import app.mimi.player.ui.queue.QueueOverlay
import app.mimi.player.ui.queue.RepeatModeSheet
import app.mimi.player.ui.queue.SubtitlePreference
import app.mimi.player.ui.queue.SubtitlePreferencesSheet
import app.mimi.player.ui.queue.WorkMenuActions
import app.mimi.player.ui.queue.WorkMenuOffline
import app.mimi.player.ui.queue.WorkMenuSheet
import app.mimi.player.ui.queue.paperSheetBackdrop
import app.mimi.player.ui.queue.queueClock
import app.mimi.player.ui.queue.rememberPaperSheetState
import app.mimi.player.ui.queue.rememberQueueOverlayState
import kotlin.math.roundToLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun MimiScreenScope.HiddenReader(
    core: MimiCore,
    library: HiddenLibraryUi,
    workId: String,
    initialTrackId: String?,
    followCaptions: MutableState<Boolean>,
    locateTrack: Boolean = false,
) {
    val playback = library.playback
    val playingTrack = remember(playback, workId) {
        playback.map { it.takeIf { it.workId == workId }?.trackId }.distinctUntilChanged()
    }
    val activeTrack by playingTrack.collectAsState(playback.value.takeIf { it.workId == workId }?.trackId)
    val entryTrack = remember(entry.id, workId) { activeTrack }
    var selectedTrack by rememberSaveable(entry.id, workId) { mutableStateOf(initialTrackId ?: activeTrack) }
    var followsTransport by rememberSaveable(entry.id, workId) {
        mutableStateOf(initialTrackId == null || initialTrackId == entryTrack)
    }
    LaunchedEffect(activeTrack) {
        val selected = activeTrack ?: return@LaunchedEffect
        if (selected != entryTrack) followsTransport = true
        if (followsTransport) selectedTrack = selected
    }
    HiddenWorkPage(
        library = library,
        workId = workId,
        initialTrackId = initialTrackId,
        selectedTrackId = selectedTrack,
        artworkPrefetchAllowed = interactive && !pageTransitionRunning.value,
    ) { selection ->
        PressTheme(dark = PressTheme.colors.dark, tint = selection.tint) {
            app.mimi.player.field.scenes.ScenePlayer {
                NativeHiddenPlayer(core, selection, locateTrack, followCaptions)
            }
        }
    }
}

@Composable
internal fun MimiScreenScope.NativeHiddenPlayer(
    core: MimiCore,
    selection: HiddenWorkSelection,
    locateTrack: Boolean,
    captionFollow: MutableState<Boolean>,
) {
    val (work, track, index, coverImage) = selection
    val albumTitle = hiddenWorkTitle(work)
    val model = modelFor(work, index, coverImage)?.copy(
        title = hiddenTrackTitle(track),
        album = albumTitle,
        albumTitle = albumTitle,
        catalogNumber = hiddenCatalogNumber(work),
    ) ?: return
    val playback = core.playback
    val commands = rememberCoroutineScope()
    val context = LocalContext.current
    val covered by cover.isCovered.collectAsState()
    val preferences by core.settings.preferences.collectAsState()
    val liveControls = remember(playback, work.id, track.id) {
        playback.state.map { QueueControls(it, it.playRequested && it.workId == work.id && it.trackId == track.id) }.distinctUntilChanged()
    }
    val controls by liveControls.collectAsState(playback.state.value.let {
        QueueControls(it, it.playRequested && it.workId == work.id && it.trackId == track.id)
    })
    val queueSource = remember(work.id, work.tracks) { PlayerQueueSource(work.tracks) }
    var captionedTracks by remember(queueSource) { mutableIntStateOf(0) }
    val queue = rememberQueueOverlayState()
    var located by rememberSaveable(entry.id) { mutableStateOf(false) }
    val paper = rememberPaperSheetState()
    val queueCover = rememberOverlayCover()
    val paperCover = rememberOverlayCover()
    val fieldCover = app.mimi.player.ui.player.LocalDiscHandoff.current?.workId == work.id
    var reader by rememberSaveable(entry.id) {
        mutableStateOf(if (fieldCover) HiddenPlayerTab.Cover else null)
    }
    var followCaptions by captionFollow
    var retry by remember(entry.id, track.id) { mutableIntStateOf(0) }
    var captionFocus by rememberSaveable(entry.id, track.id) { mutableStateOf(false) }
    var fullscreen by rememberSaveable(entry.id) { mutableStateOf(false) }
    val video by key(work.id, track.id) {
        produceState<Boolean?>(null, core) {
            withFrameNanos { }
            value = core.media.hasTrackVideo(work.id, track.id)
        }
    }
    val videoAvailable = video == true || (fullscreen && video == null)
    val tab = reader ?: if (videoAvailable) HiddenPlayerTab.Video else HiddenPlayerTab.Captions
    val captions = rememberHiddenCaptions(core, work.id, track, covered, retry)
    val liveTrack by rememberUpdatedState(track)
    val liveWork by rememberUpdatedState(work)
    val liveCues by rememberUpdatedState(captions.cues)
    val hasCues by rememberUpdatedState(captions.cues.isNotEmpty())
    fun subtitleSheets() = SubtitleSheets(core, paper)
    val importIssueCount by rememberUpdatedState(work.importIssueCount)
    val readerInteractive = interactive && !covered && !queue.isActive && !paper.isActive
    BackHandler(enabled = readerInteractive && (fullscreen || captionFocus)) {
        if (fullscreen) fullscreen = false else captionFocus = false
    }
    LaunchedEffect(tab, video, interactive) {
        if (tab != HiddenPlayerTab.Captions) captionFocus = false
        if (!interactive || tab != HiddenPlayerTab.Video || video == false) fullscreen = false
    }
    HiddenVideoFullscreenEffect(core.media, work.id, track.id, fullscreen) { failure ->
        fullscreen = false
        Toast.makeText(context, failure.localizedMessage ?: "当前曲目无法全屏播放", Toast.LENGTH_SHORT).show()
    }
    DisposableEffect(cover) {
        cover.setCovering(true)
        onDispose { cover.setCovering(false) }
    }

    LaunchedEffect(queueSource) { queueSource.prepare() }
    LaunchedEffect(core.media, queueSource) {
        withFrameNanos { }
        captionedTracks = core.media.cachedWorkFacts(work.id)?.captionedTracks ?: 0
        core.media.index.filter { it.done }.map { it.token }.distinctUntilChanged().collectLatest {
            captionedTracks = core.media.cachedWorkFacts(work.id)?.captionedTracks ?: 0
        }
    }
    LaunchedEffect(locateTrack, queue) {
        if (locateTrack && !located) {
            located = true
            queue.open()
        }
    }
    LaunchedEffect(playback, work.id, track.id) {
        val live = playback.state.value
        if (live.workId != work.id || live.trackId != track.id) playback.prepare(work.id, track.id)
    }

    fun sheetCommand(action: suspend () -> Unit) {
        commands.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Toast.makeText(context, failure.localizedMessage ?: "操作失败", Toast.LENGTH_SHORT).show()
            }
        }
    }
    val sleepSheet: @Composable () -> Unit = {
        val timer by liveControls.collectAsState(QueueControls(playback.state.value))
        WorkSleepTimerSheet(work, timer) { minutes ->
            sheetCommand {
                playback.setSleep(minutes)
                paper.dismiss()
            }
        }
    }
    val openSleep = { paper.show("睡眠定时", content = sleepSheet) }
    val sleeve: @Composable (Modifier) -> Unit = { modifier ->
        if (coverImage != null) Image(coverImage, null, modifier, contentScale = ContentScale.Crop)
        else SleevePrint(
            kind = PressPrint.forWork(work.id, model.albumTitle, work.catalog.number),
            glyph = PressPrint.firstGlyph(model.albumTitle),
            modifier = modifier,
        )
    }
    val playFromQueue: (String) -> Unit = { id ->
        queue.close()
        commands.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { playback.play(work.id, id) }
    }
    val workLabel = { "${work.tracks.size} 轨 · ${if (captionedTracks == 0) "无字幕" else "字幕 $captionedTracks"}" }
    fun openOptions() {
        val backLabel = "返回播放选项"
        paper.show("播放选项") {
            val source = liveTrack
            val params = remember(playback) {
                playback.state.map { state ->
                    PlayOptionsPlayback(state.speed, state.abA, state.abB, state.workId, state.trackId, state.durationMs > 0)
                }.distinctUntilChanged()
            }
            val playbackOptions by params.collectAsState(
                playback.state.value.let { PlayOptionsPlayback(it.speed, it.abA, it.abB, it.workId, it.trackId, it.durationMs > 0) },
            )
            val versions = remember(source.subtitles, source.selectedSubtitle) {
                source.subtitles.map { SubtitlePreference(it.id, it.title.ifBlank { it.language.ifBlank { it.id } }) }.let {
                    if (source.selectedSubtitle == "embedded" && it.none { entry -> entry.id == "embedded" }) {
                        it + SubtitlePreference("embedded", "内嵌字幕")
                    } else it
                }
            }
            val selected = source.subtitleSelection().ifBlank { "off" }
            val readyToLoop = playbackOptions.canLoop && playbackOptions.workId == work.id && playbackOptions.trackId == source.id
            fun calibrate(delay: Double) {
                sheetCommand { core.subtitles.setPreference(work.id, source.id, selected, (delay * 10).roundToLong() / 10.0) }
            }
            PlayOptionsSheet(
                model = PlayOptionsModel(
                    speed = playbackOptions.speed,
                    repeat = controls.repeat.index,
                    sleepSecondsRemaining = controls.sleepSeconds,
                    subtitleName = versions.firstOrNull { it.id == selected }?.label ?: "关闭字幕",
                    subtitleDelaySeconds = source.subtitleDelaySeconds.toFloat(),
                    hasCues = hasCues,
                    followsCaptions = followCaptions,
                    loopStartMillis = playbackOptions.start.takeIf { readyToLoop && it >= 0 },
                    loopEndMillis = playbackOptions.end.takeIf { readyToLoop && it >= 0 },
                    loopAvailable = readyToLoop,
                ),
                actions = PlayOptionsActions(
                    onSpeed = {
                        paper.push("播放速度", backLabel) {
                            PlaybackSpeedSheet(playbackOptions.speed) { speed ->
                                sheetCommand {
                                    playback.setSpeed(speed)
                                    paper.dismiss()
                                }
                            }
                        }
                    },
                    onRepeat = {
                        paper.push("循环方式", backLabel) {
                            RepeatModeSheet(controls.repeat.index) { repeat ->
                                sheetCommand {
                                    playback.setRepeat(repeatFromIndex(repeat))
                                    paper.dismiss()
                                }
                            }
                        }
                    },
                    onSleep = { paper.push("睡眠定时", backLabel, sleepSheet) },
                    onTrackInfo = {
                        paper.trackInfo(core, work.id, source.id) { liveWork.track(source.id) }
                    },
                    onEditTrack = { paper.editCatalog(core.library, liveWork, source) },
                    onSubtitle = {
                        paper.push("字幕版本", backLabel) {
                            SubtitlePreferencesSheet(versions, selected) { id ->
                                sheetCommand {
                                    core.subtitles.setPreference(work.id, source.id, id, source.subtitleDelaySeconds)
                                    paper.dismiss()
                                }
                            }
                        }
                    },
                    onGenerateSubtitles = { subtitleSheets().generate(Generation(liveWork, source, false)) },
                    onSubtitleJobs = { subtitleSheets().list() },
                    onSearchSubtitles = {
                        val cues = liveCues
                        paper.push(Copy.Sheets.searchSubtitles, backLabel) {
                            CaptionSearch(cues) { cue ->
                                paper.close()
                                sheetCommand { playback.seekCaption(work.id, source, cue) }
                            }
                        }
                    },
                    onFollow = { followCaptions = it },
                    onDelay = { calibrate(source.subtitleDelaySeconds + it) },
                    onResetDelay = { calibrate(0.0) },
                    onLoop = { sheetCommand { playback.markAB() } },
                ),
            )
        }
    }
    fun finishWork() {
        paper.close()
        if (navigator.state.value.top == entry) navigator.back()
    }
    fun openWorkMenu() {
        paper.show("作品选项") {
            val classification by core.library.classification.collectAsState()
            val issues = importIssueCount
            val remote = core.remote
            var offlineStatus by remember(work.id) { mutableStateOf<OfflineStatus?>(null) }
            var downloading by remember(work.id) { mutableStateOf(false) }
            LaunchedEffect(remote, work.id, work.remote) {
                if (!work.remote) return@LaunchedEffect
                sheetCommand { offlineStatus = remote.workStatus(work.id) }
                remote.downloads.collect { event ->
                    if (event.workId != work.id) return@collect
                    val status = event.status
                    if (status != null) offlineStatus = status
                    else if (event.trackIds.isNotEmpty()) {
                        offlineStatus = offlineStatus?.let {
                            it.copy(offlineTrackIds = (it.offlineTrackIds + event.trackIds).distinct())
                        }
                    }
                    if (status != null || event.error.isNotEmpty()) {
                        if (downloading) {
                            Toast.makeText(context, event.error.ifEmpty { "作品已离线" }, Toast.LENGTH_SHORT).show()
                        }
                        downloading = false
                    }
                }
            }
            WorkMenuSheet(
                workTitle = albumTitle,
                workLabel = remember(work) {
                    val duration = queueClock(work.tracks.sumOf { it.durationMs })
                    "${work.tracks.size} 轨 · $duration · ${if (work.remote) "远程" else "本地"}"
                },
                importIssueCount = issues,
                remoteRefresh = work.remote && work.remoteOnly,
                offline = offlineStatus?.let { status ->
                    WorkMenuOffline(
                        total = status.total,
                        available = status.offlineTrackIds.size,
                        seriesAuto = status.auto.takeIf { work.remoteSeries },
                        onDownload = {
                            if (!downloading) {
                                downloading = true
                                sheetCommand {
                                    try {
                                        remote.download(work.id)
                                        if (downloading) {
                                            Toast.makeText(context, "正在下载作品…", Toast.LENGTH_SHORT).show()
                                        }
                                    } catch (error: Exception) {
                                        downloading = false
                                        throw error
                                    }
                                }
                            }
                        },
                        onDelete = {
                            sheetCommand {
                                offlineStatus = remote.deleteOffline(work.id)
                                Toast.makeText(context, "已删除离线文件，之后在线播放", Toast.LENGTH_SHORT).show()
                            }
                        },
                        onToggleSeries = {
                            sheetCommand {
                                val updated = remote.toggleSeries(work.id)
                                offlineStatus = updated
                                val notice = if (updated.auto) "已开启本系列新作自动离线 · Wi-Fi 下下载"
                                    else "已关闭本系列自动离线"
                                Toast.makeText(context, notice, Toast.LENGTH_SHORT).show()
                            }
                        },
                        downloadEnabled = !downloading,
                        directory = status.directory,
                    )
                },
                sleeve = sleeve,
                actions = WorkMenuActions(
                    onClassification = if (work.id in classification.editable && classification.facets.isNotEmpty()) {
                        { paper.editClassification(core.library, liveWork) }
                    } else null,
                    onCatalogEdit = { paper.editCatalog(core.library, liveWork) },
                    onRefresh = {
                        sheetCommand {
                            core.library.refresh(work.id)
                            paper.close()
                        }
                    },
                    onGenerateSubtitles = { subtitleSheets().generate(Generation(liveWork, liveTrack, true)) },
                    onRestoreToPublic = if (work.kind == Kind.ASMR) null else ({
                        sheetCommand {
                            core.hidden.restore(work.id)
                            finishWork()
                        }
                    }),
                    onImportIssues = if (work.importIssues.isNotEmpty()) ({
                        paper.show("导入提示") { app.mimi.player.ui.public.ImportIssuesSheet(work.importIssues) }
                    }) else null,
                    onRemove = {
                        sheetCommand {
                            core.library.remove(work.id)
                            finishWork()
                        }
                    },
                ),
            )
        }
    }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().paperSheetBackdrop(paper)) {
            HiddenPlayer(
                model = HiddenPlayerModel(
                    track = model,
                    captions = captions.cues,
                    captionStatus = captions.status,
                    captionDelayMs = (track.subtitleDelaySeconds * 1000.0).roundToLong(),
                    captionScale = preferences.captionSize / 20f,
                    followCaptions = followCaptions,
                    captionFocus = captionFocus,
                    videoAvailable = videoAvailable,
                    videoFullscreen = fullscreen,
                    captionError = captions.error,
                ),
                playback = playback.state,
                tab = tab,
                actions = HiddenPlayerActions(
                    deck = PlayerActions(
                        onClose = { if (navigator.state.value.top == entry) navigator.back() },
                        onQueue = { queue.open(it.center) },
                        onAlbum = { navigator.back() },
                        onFavorite = { commands.launch { core.library.favorite(work.id) } },
                        onToggle = {
                            commands.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                                val live = playback.state.value
                                if (live.workId == work.id && live.trackId == track.id) playback.toggle()
                                else playback.play(work.id, track.id, work.resume?.takeIf { it.trackId == track.id }?.positionMs ?: 0L)
                            }
                        },
                        onPrevious = {
                            work.tracks.getOrNull(index - 1)?.let { commands.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { playback.play(work.id, it.id) } }
                        },
                        onNext = {
                            work.tracks.getOrNull(index + 1)?.let { commands.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { playback.play(work.id, it.id) } }
                        },
                        onSeek = { position ->
                            commands.launch {
                                val live = playback.state.value
                                if (live.workId == work.id && live.trackId == track.id) playback.seekTo(position)
                                else playback.play(work.id, track.id, position)
                            }
                        },
                        onRepeat = ::openOptions,
                        onSleep = { openSleep() },
                    ),
                    onTab = { reader = it },
                    onOptions = ::openOptions,
                    onWorkMenu = ::openWorkMenu,
                    onFullscreenVideo = if (videoAvailable) ({ fullscreen = !fullscreen }) else null,
                    onGenerateCaptions = { subtitleSheets().generate(Generation(work, track, false)) },
                    onRetryCaptions = { retry++ },
                    onToggleCaptionFocus = { captionFocus = !captionFocus },
                ),
                modifier = Modifier.hidePlayerUnderQueue(queue),
                covered = covered,
                windowInsets = windowInsets,
                media = core.media,
                interactive = readerInteractive,
            )
            QueueOverlay(
                state = queue,
                model = QueueModel(
                    key = work.id,
                    title = model.albumTitle,
                    tracks = queueSource.tracks,
                    currentId = track.id,
                    repeat = controls.repeat.index,
                    sleepSecondsRemaining = controls.sleepSeconds,
                    volume = controls.volume,
                    playing = controls.playing,
                    label = workLabel(),
                    preparedTracks = queueSource.preparedTracks,
                ),
                actions = QueueActions(
                    onPlay = playFromQueue,
                    onRepeat = { requested -> commands.launch { playback.setRepeat(repeatFromIndex(requested)) } },
                    onSleep = openSleep,
                    onPlayAll = { work.tracks.firstOrNull()?.id?.let(playFromQueue) },
                    onShuffle = { work.tracks.randomOrNull()?.id?.let(playFromQueue) },
                ),
                onCovered = queueCover::setCovering,
                interactive = interactive && !paper.isActive,
                progress = {
                    val state = playback.state.value
                    if (state.workId == work.id && state.trackId == track.id && state.durationMs > 0) {
                        (state.positionMs.toDouble() / state.durationMs).toFloat()
                    } else 0f
                },
                sleeve = sleeve,
            )
        }
        PaperSheetHost(
            paper,
            modifier = if (interactive) Modifier else InactiveSurface,
            backEnabled = interactive,
            onCovered = paperCover::setCovering,
        )
    }
}

@Composable
internal fun HiddenVideoFullscreenEffect(
    media: MediaCore,
    workId: String,
    trackId: String,
    enabled: Boolean,
    onFailure: (Exception) -> Unit,
) {
    val requested by rememberUpdatedState(enabled)
    val currentTrack by rememberUpdatedState(trackId)
    val reportFailure by rememberUpdatedState(onFailure)
    LaunchedEffect(media, workId) {
        snapshotFlow { requested }.collectLatest { fullscreen ->
            if (!fullscreen) return@collectLatest
            val enteredTrack = currentTrack
            try {
                media.fullscreen(workId, enteredTrack, true)
                awaitCancellation()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                reportFailure(failure)
            } finally {
                withContext(NonCancellable) { runCatching { media.fullscreen(workId, enteredTrack, false) } }
            }
        }
    }
}

private data class PlayOptionsPlayback(
    val speed: Float,
    val start: Long,
    val end: Long,
    val workId: String,
    val trackId: String,
    val canLoop: Boolean,
)

internal suspend fun MediaCore.hasTrackVideo(workId: String, trackId: String): Boolean = try {
    val facts = cachedWorkFacts(workId)
    (facts == null || facts.hasVideo || facts.hasUnknown) && probeVideo(workId, trackId) > 0
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    false
}

private data class HiddenCaptions(
    val status: PlayerCaptionStatus,
    val cues: List<Cue> = emptyList(),
    val error: String? = null,
)

@Composable
private fun rememberHiddenCaptions(core: MimiCore, workId: String, track: Track, covered: Boolean, retry: Int): HiddenCaptions {
    val selected = track.subtitleSelection()
    val initial = when {
        selected == "off" || selected == "embedded" -> PlayerCaptionStatus.Disabled
        selected.isBlank() -> PlayerCaptionStatus.Missing
        else -> PlayerCaptionStatus.Loading
    }
    return key(workId, track.id, selected, initial) {
        val result by produceState(HiddenCaptions(initial), core, covered, retry) {
            if (initial != PlayerCaptionStatus.Loading || covered) return@produceState
            value = try {
                val read = core.subtitles.read(workId, track.id, selected)
                HiddenCaptions(PlayerCaptionStatus.Ready, read.cues)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                HiddenCaptions(PlayerCaptionStatus.Error, error = error.message)
            }
        }
        result
    }
}
