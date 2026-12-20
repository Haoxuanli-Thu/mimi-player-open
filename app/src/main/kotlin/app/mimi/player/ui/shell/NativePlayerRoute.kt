package app.mimi.player.ui.shell

import android.os.SystemClock
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import app.mimi.player.core.Kind
import app.mimi.player.core.MimiCore
import app.mimi.player.core.PlaybackState
import app.mimi.player.core.RepeatMode
import app.mimi.player.core.Work
import app.mimi.player.ui.player.PlayerActions
import app.mimi.player.ui.player.PlayerFlightOrigin
import app.mimi.player.ui.player.PlayerModel
import app.mimi.player.ui.player.PlayerSpectrumSample
import app.mimi.player.ui.player.PublicPlayer
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.PressPrint
import app.mimi.player.ui.press.SleevePrint
import app.mimi.player.ui.public.PublicPlayRequest
import app.mimi.player.ui.public.playPublic
import app.mimi.player.ui.queue.PaperSheetHost
import app.mimi.player.ui.queue.PaperSheetState
import app.mimi.player.ui.queue.PaperSheetStyle
import app.mimi.player.ui.queue.QueueActions
import app.mimi.player.ui.queue.QueueModel
import app.mimi.player.ui.queue.QueueOverlay
import app.mimi.player.ui.queue.QueueOverlayState
import app.mimi.player.ui.queue.RepeatModeSheet
import app.mimi.player.ui.queue.SleepTimerSheet
import app.mimi.player.ui.queue.paperSheetBackdrop
import app.mimi.player.ui.queue.rememberPaperSheetState
import app.mimi.player.ui.queue.rememberQueueOverlayState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.NonCancellable

internal class PlayerDeckInput(
    val model: PlayerModel,
    val windowInsets: WindowInsets,
    val actions: PlayerActions,
    val modifier: Modifier = Modifier,
    val flight: PlayerFlightOrigin? = null,
    val covered: Boolean = true,
    val spectrum: StateFlow<PlayerSpectrumSample?>? = null,
    val collapseOrigin: ((String) -> PlayerFlightOrigin?)? = null,
)

/** One deck per public session. Move the measured controls out of the album when
 * its needle finishes instead of constructing the whole player on that frame. */
internal class PublicPlayerDeck(playback: StateFlow<PlaybackState>) {
    val content = movableContentOf<PlayerDeckInput> { input ->
        PublicPlayer(
            input.model, playback, input.actions, input.modifier, input.flight,
            input.covered, input.windowInsets, input.spectrum, input.collapseOrigin,
        )
    }

    @Composable
    fun Prepare(model: PlayerModel, insets: WindowInsets) {
        // Measure but never place, draw, or hit-test the paused deck. The live route
        // supplies the actual actions, flight origin and spectrum on transfer.
        Layout(
            content = { content(PlayerDeckInput(model, insets, InertPlayerActions)) },
            modifier = Modifier.clearAndSetSemantics { },
        ) { children, constraints ->
            children.single().measure(constraints)
            layout(constraints.minWidth, constraints.minHeight) { }
        }
    }
}

private val InertPlayerActions = PlayerActions(
    onClose = {}, onQueue = {}, onAlbum = {}, onFavorite = {}, onToggle = {},
    onPrevious = {}, onNext = {}, onSeek = {}, onRepeat = {}, onSleep = {},
)

@Composable
internal fun MimiScreenScope.NativePublicPlayer(
    core: MimiCore,
    deck: PublicPlayerDeck,
    work: Work,
    model: PlayerModel,
    queueSource: PlayerQueueSource,
    origin: PlayerFlightOrigin?,
    choiceSheet: PaperSheetState,
    collapseOrigin: (String) -> PlayerFlightOrigin?,
    onClose: () -> Unit,
    onCollapseSettled: () -> Unit,
    onAlbum: () -> Unit,
    onFlightStarted: () -> Unit,
    onFlightProgress: (Float) -> Unit,
    onFlightFinished: () -> Unit,
) {
    val standby = entry.id == CASE_PARKED_ID
    val commands = rememberCoroutineScope()
    val playback = core.playback
    fun matches(sample: PlaybackState) = sample.workId == work.id && sample.trackId == model.trackId
    val controls = remember(playback, work.id, model.trackId) {
        playback.state.map { QueueControls(it, it.playRequested && matches(it)) }.distinctUntilChanged()
    }
    val live by controls.collectAsState(playback.state.value.let { QueueControls(it, it.playRequested && matches(it)) })
    val covered by cover.isCovered.collectAsState()
    val canUseSpectrum by core.media.spectrumPermission.collectAsState()
    val spectrum = remember(core, commands, work.id, model.trackId) {
        core.media.spectrum.map { levels ->
            PlayerSpectrumSample(
                FloatArray(levels.size) { index -> (levels[index] / 100f).coerceIn(0f, 1f) },
                SystemClock.elapsedRealtimeNanos(),
            )
        }.flowOn(Dispatchers.Default).stateIn(commands, SharingStarted.WhileSubscribed(0), null)
    }
    val handoff = app.mimi.player.ui.player.LocalDiscHandoff.current
    val presenting = handoff != null && LocalCaseFlight.current?.trip?.handoff === handoff
    // The visible case deck starts receiving actual levels while its controls rise.
    // Its navigation entry becomes interactive only after all springs have settled.
    val sampleSpectrum = canUseSpectrum && !covered &&
        (interactive || (standby && presenting && handoff?.controlsVisible == true))
    LaunchedEffect(core, sampleSpectrum) {
        if (!sampleSpectrum) return@LaunchedEffect
        try {
            core.media.setSpectrum(true)
            awaitCancellation()
        } finally {
            withContext(NonCancellable) { core.media.setSpectrum(false) }
        }
    }
    DisposableEffect(cover, origin, standby) {
        if (!standby && origin == null) cover.setCovering(true, opaque = true)
        onDispose { cover.setCovering(false) }
    }

    val queue = rememberQueueOverlayState()
    val paper = rememberPaperSheetState()
    val queueCover = rememberOverlayCover()
    val sheetCover = rememberOverlayCover()
    // A second case may replace this one before the lid opens. Keep the lazy queue
    // off that frame. QueueOverlay can accept open/back before its first measurement.
    val caseDeck = standby || presenting
    var queueReady by remember(origin, caseDeck) { mutableStateOf(origin == null && !caseDeck) }
    var flightSettled by remember(origin) { mutableStateOf(origin == null) }
    val collapseProgress = remember(origin) { mutableFloatStateOf(0f) }
    LaunchedEffect(origin, flightSettled) {
        if (origin != null && flightSettled) {
            repeat(2) { withFrameNanos { } }
            queueReady = true
        }
    }
    val firstPlayerDraw = remember(work.id, origin) { MotionTrace("public-player") }
    val queueModel = if (queueReady && !standby) QueueModel(
        key = work.id,
        title = model.albumTitle,
        tracks = queueSource.tracks,
        currentId = model.trackId,
        repeat = live.repeat.index,
        sleepSecondsRemaining = live.sleepSeconds,
        volume = live.volume,
        playing = live.playing,
        label = "${queueSource.tracks.size} ${if (work.kind == Kind.AMBIENT) "段" else "首"}",
        preparedTracks = queueSource.preparedTracks,
    ) else null
    fun showSleep(host: PaperSheetState) {
        host.show("睡眠定时", PaperSheetStyle.PublicPlayback, "返回正在播放") {
            val timer by controls.collectAsState(QueueControls(playback.state.value))
            WorkSleepTimerSheet(work, timer) { minutes ->
                commands.launch {
                    playback.setSleep(minutes)
                    host.dismiss()
                }
            }
        }
    }
    val showRepeat = {
        choiceSheet.show("循环方式", PaperSheetStyle.PublicPlayback, "返回正在播放") {
            val repeat by controls.collectAsState(QueueControls(playback.state.value))
            RepeatModeSheet(repeat.repeat.index) { requested ->
                commands.launch {
                    playback.setRepeat(repeatFromIndex(requested))
                    choiceSheet.dismiss()
                }
            }
        }
    }
    // The standby deck and the visible player share action identity. Route callbacks still
    // follow the current navigation entry when the field case is promoted to the live player.
    val closePlayer by rememberUpdatedState(onClose)
    val settled by rememberUpdatedState(onCollapseSettled)
    val album by rememberUpdatedState(onAlbum)
    val start by rememberUpdatedState(onFlightStarted)
    val advance by rememberUpdatedState(onFlightProgress)
    val finish by rememberUpdatedState(onFlightFinished)
    val deckActions = remember(core, commands, work.id, model.trackId, origin, caseDeck, canUseSpectrum, cover, choiceSheet) {
        PlayerActions(
            onClose = {
                if (collapseProgress.floatValue == 1f) settled()
                closePlayer()
            },
            onQueue = {
                queueReady = true
                queue.open(it.center)
            },
            onAlbum = { album() },
            onFavorite = { commands.launch { core.library.favorite(work.id) } },
            onToggle = {
                commands.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                    if (matches(playback.state.value)) playback.toggle()
                    else core.playPublic(PublicPlayRequest(work.id, model.trackId, resume = true))
                }
            },
            onPrevious = { commands.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { playback.previous() } },
            onNext = { commands.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { playback.next() } },
            onSeek = { ms -> commands.launch { if (matches(playback.state.value)) playback.seekTo(ms) } },
            onRepeat = showRepeat,
            onSleep = { showSleep(choiceSheet) },
            onEnableSpectrum = if (canUseSpectrum) null else ({
                commands.launch { core.media.setSpectrum(true, ask = true) }
            }),
            onFlightStarted = { start() },
            onFlightProgress = { advance(it) },
            onFlightFinished = {
                cover.setCovering(true, opaque = true)
                finish()
                flightSettled = true
            },
            onCollapseProgress = { progress ->
                collapseProgress.floatValue = progress
                cover.setCovering(progress == 0f, opaque = true)
                advance(1f - progress)
            },
        )
    }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (choiceSheet.isActive) 0f else 1f }.drawWithContent {
        drawContent()
        firstPlayerDraw.changed("first-draw")
    }) {
        Box(Modifier.fillMaxSize().paperSheetBackdrop(paper)) {
            deck.content(PlayerDeckInput(
                model = model,
                actions = deckActions,
                modifier = Modifier.hidePlayerUnderQueue(queue),
                flight = origin,
                covered = (standby && !presenting) || covered,
                windowInsets = windowInsets,
                spectrum = spectrum,
                collapseOrigin = collapseOrigin,
            ))
            QueueOverlay(
                state = queue,
                model = queueModel,
                prepareTracks = { queueSource.prepare() },
                actions = QueueActions(
                    onPlay = { track ->
                        queue.close()
                        commands.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { playback.play(work.id, track) }
                    },
                    onRepeat = { requested -> commands.launch { playback.setRepeat(repeatFromIndex(requested)) } },
                    onSleep = { showSleep(paper) },
                    onAlbum = onAlbum,
                    onVolume = { volume -> commands.launch { playback.setVolume(volume) } },
                ),
                onCovered = queueCover::setCovering,
                interactive = interactive && !paper.isActive,
                progress = {
                    val sample = playback.state.value
                    val duration = if (matches(sample)) sample.durationMs.takeIf { it > 0 } ?: model.durationMs else 0L
                    if (duration > 0) (sample.positionMs.toDouble() / duration).toFloat() else 0f
                },
                sleeve = { modifier ->
                    if (model.cover != null) {
                        Image(model.cover, null, modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    } else {
                        SleevePrint(
                            kind = PressPrint.forWork(work.id, model.albumTitle, work.catalog.number),
                            glyph = PressPrint.firstGlyph(model.albumTitle),
                            modifier = modifier,
                        )
                    }
                },
            )
        }
        PaperSheetHost(paper, onCovered = sheetCover::setCovering)
    }
}

internal fun Modifier.hidePlayerUnderQueue(queue: QueueOverlayState): Modifier = graphicsLayer {
    alpha = if (queue.coversViewport) 0f else 1f
    compositingStrategy = CompositingStrategy.ModulateAlpha
}

/** The timer uses the work's preset or ID, even when the sheet host is outside the player theme. */
@Composable
internal fun WorkSleepTimerSheet(work: Work, timer: QueueControls, onSetMinutes: (Int) -> Unit) {
    PressTheme(dark = PressTheme.colors.dark, tint = work.pressingTint()) {
        SleepTimerSheet(
            lastMinutes = timer.sleepMinutes.takeIf { it > 0 } ?: 30,
            remainingSeconds = timer.sleepSeconds,
            configuredMinutes = timer.sleepMinutes,
            onSetMinutes = onSetMinutes,
        )
    }
}

internal data class QueueControls(
    val repeat: RepeatMode,
    val sleepSeconds: Int,
    val sleepMinutes: Int,
    val volume: Float,
    val playing: Boolean,
) {
    constructor(sample: PlaybackState, playing: Boolean = sample.playRequested) : this(
        sample.repeat,
        ((maxOf(0L, sample.sleepUntilMs - System.currentTimeMillis()) + 999L) / 1000L).toInt(),
        sample.sleepMinutes,
        sample.volume,
        playing,
    )
}

internal val RepeatMode.index: Int
    get() = when (this) {
        RepeatMode.OFF -> 0
        RepeatMode.ONE -> 1
        RepeatMode.ALL -> 2
    }

internal fun repeatFromIndex(index: Int): RepeatMode = when (index) {
    1 -> RepeatMode.ONE
    2 -> RepeatMode.ALL
    else -> RepeatMode.OFF
}
