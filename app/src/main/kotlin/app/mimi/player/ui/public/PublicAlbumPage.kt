package app.mimi.player.ui.public

import android.graphics.Typeface
import android.icu.text.BreakIterator
import android.os.SystemClock
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import android.os.Trace
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.mimi.player.ui.press.PressDisc
import app.mimi.player.ui.press.PressPaperGrain
import app.mimi.player.ui.press.PressPill
import app.mimi.player.ui.press.PressPrint
import app.mimi.player.ui.press.PressSpring
import app.mimi.player.ui.press.PressText
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.PressType
import app.mimi.player.ui.press.pressHash
import app.mimi.player.ui.press.renderSleevePrint
import app.mimi.player.ui.press.unbufferedDragInput
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private val AlbumArtWidth = 156.dp
private val AlbumDiscSize = 116.dp
private val AlbumPull = 44.dp
private val PlayerFlightCoverSize = 352.dp
private const val AlbumHeadKey = "album-head"

@Composable
fun PublicAlbumPage(
    album: PublicAlbum,
    playback: PublicPlayback,
    covers: PublicCoverCache,
    onAction: (PublicAction) -> Unit,
    onPlay: suspend (PublicPlayRequest) -> Boolean,
    modifier: Modifier = Modifier,
    onCoverAnchorChanged: (AlbumCoverAnchor?) -> Unit = {},
    onCoverAnchorProvider: ((() -> AlbumCoverAnchor?)?) -> Unit = {},
    artworkPrefetchAllowed: Boolean = true,
    hideFlightSource: Boolean = false,
    topInset: Dp = 0.dp,
    bottomInset: Dp = 0.dp,
    entranceFrom: AlbumCoverAnchor? = null,
    onEntranceFinished: () -> Unit = {},
    onTrackPress: ((String) -> () -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val invokePlay by rememberUpdatedState(onPlay)
    val beginPress by rememberUpdatedState(onTrackPress)
    val dispatch by rememberUpdatedState(onAction)
    val publishAnchor by rememberUpdatedState(onCoverAnchorChanged)
    val publishProvider by rememberUpdatedState(onCoverAnchorProvider)
    val sourceHidden by rememberUpdatedState(hideFlightSource)
    val spacing = PressTheme.spacing
    val list = rememberLazyListState()
    val density = LocalDensity.current
    val coverSizePx = with(density) { AlbumCoverSize.roundToPx() }
    val flightSizePx = with(density) { PlayerFlightCoverSize.roundToPx() }
    val pullPx = with(density) { AlbumPull.toPx() }
    val tuckPx = with(density) { AlbumDiscTuck.toPx() }
    val request = coverRequest(album, coverSizePx)
    val flightRequest = coverRequest(album, flightSizePx)
    val pull = remember(album.id) { Animatable(0f) }
    val placement = remember(album.id) { AlbumPlacement(album.id) }
    val entrance = rememberAlbumEntrance(album.id, entranceFrom, onEntranceFinished)
    val allowPrefetch = artworkPrefetchAllowed && !entrance.running
    var launchingPlayer by remember(album.id) { mutableStateOf(false) }
    val trackId = playback.trackId.takeIf { playback.albumId == album.id }
    val active = trackId != null && playback.playing
    val rotation = rememberDiscRotation(active && artworkPrefetchAllowed)
    val tint = publicTint(album)
    val image by covers.observe(request, allowSizeFallback = true)
    val flightImage by covers.observe(flightRequest)
    val colors = PressTheme.colors
    val serif = PressTheme.resources?.serif ?: Typeface.SERIF
    val printSizePx = with(density) { PublicSleevePrintSize.roundToPx() }
    val printImage by key(album.id, album.displayTitle, request, tint, colors, serif, printSizePx) {
        produceState<ImageBitmap?>(null, allowPrefetch, launchingPlayer) {
            if (!album.printsSleeve || !allowPrefetch || launchingPlayer) return@produceState
            snapshotFlow { list.isScrollInProgress }.collectLatest { scrolling ->
                if (!scrolling && value == null) {
                    val print = renderSleevePrint(
                        PressPrint.forWork(album.id, album.displayTitle),
                        PressPrint.firstGlyph(album.displayTitle),
                        printSizePx, colors, tint, serif,
                    )
                    withContext(Dispatchers.Default) { print.asAndroidBitmap().prepareToDraw() }
                    value = print
                }
            }
        }
    }
    val transitionCover = flightImage ?: image ?: printImage
    val capture: () -> AlbumCoverAnchor? = remember(placement, pull, rotation, pullPx, tuckPx, list, entrance) {
        {
            if (list.layoutInfo.visibleItemsInfo.any { it.key == AlbumHeadKey }) {
                placement.capture(
                    discAngle = rotation.value,
                    discOffset = pull.value * pullPx + (1f - entrance.disc.value) * tuckPx,
                    discVisible = entrance.discOpacity.value > 0f,
                )
            } else null
        }
    }

    DisposableEffect(placement, capture) {
        publishProvider(capture)
        onDispose {
            publishProvider(null)
            publishAnchor(null)
        }
    }
    SideEffect {
        placement.image = transitionCover
        placement.coverIsPrint = transitionCover != null && transitionCover === printImage
        placement.publish(publishAnchor, capture)
    }
    LaunchedEffect(request, flightRequest, list, allowPrefetch, launchingPlayer) {
        if (request == null || !allowPrefetch || launchingPlayer) return@LaunchedEffect
        snapshotFlow { list.isScrollInProgress }.collectLatest { scrolling ->
            if (!scrolling) covers.prefetch(listOfNotNull(request, flightRequest))
        }
    }

    fun play(track: String, resume: Boolean) {
        if (launchingPlayer) return
        launchingPlayer = true
        scope.launch {
            try {
                var motionTraced = false
                val needleStarted = SystemClock.uptimeMillis()
                val ready = coroutineScope {
                    val playbackReady = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                        invokePlay(PublicPlayRequest(album.id, track, resume))
                    }
                    if (capture()?.discBoundsInWindowPx != null) {
                        val before = pull.value
                        pull.animateTo(1f, tween(PressSpring.CssDurationMillis, easing = PressSpring.CssEasing)) {
                            if (!motionTraced && value != before) {
                                Trace.beginSection("mimi:album-to-player:motion")
                                Trace.endSection()
                                motionTraced = true
                            }
                        }
                    }
                    playbackReady.await()
                }
                if (ready) {
                    dispatch(PublicAction.OpenPlayer(capture()?.copy(motionAlreadyMarked = motionTraced)))
                    if (motionTraced) {
                        // The player takes over the extended pressing. A pull without a flight
                        // retracts 3.5 seconds after the legacy needle animation began.
                        val remaining = (3_500L - (SystemClock.uptimeMillis() - needleStarted)).coerceAtLeast(0L)
                        withTimeoutOrNull(remaining) { snapshotFlow { sourceHidden }.first { it } }
                        pull.animateTo(0f, tween(PressSpring.CssDurationMillis, easing = PressSpring.CssEasing))
                    } else pull.snapTo(0f)
                } else {
                    pull.snapTo(0f)
                }
            } finally {
                launchingPlayer = false
            }
        }
    }

    Box(modifier.fillMaxSize().onGloballyPositioned { if (entrance.source != null) entrance.stage = it }) {
        if (PressTheme.colors.dark) {
            PressPaperGrain(Modifier.matchParentSize())
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize().unbufferedDragInput().traceTrackScroll(list, "album-track-scroll")
                .publicQaTag("mimi.public.album.tracks"),
            state = list,
            contentPadding = PaddingValues(
                start = spacing.margin,
                end = spacing.margin,
                top = topInset + PressTheme.sizes.roundButton + 20.dp,
                bottom = PressTheme.sizes.tabsClear(bottomInset) + spacing.s3,
            ),
        ) {
            item(key = AlbumHeadKey, contentType = "head") {
                DisposableEffect(placement) {
                    onDispose {
                        placement.coverBounds = null
                        placement.discBounds = null
                        placement.publish(publishAnchor, capture)
                    }
                }
                AlbumHead(album, Modifier.padding(top = spacing.s2)) {
                    Box(Modifier.size(AlbumArtWidth, AlbumCoverSize)) {
                        Box(
                            Modifier.offset(x = 40.dp, y = 6.dp).size(AlbumDiscSize)
                                .onGloballyPositioned {
                                    placement.discBounds = it.artworkWindowBounds()
                                    placement.publish(publishAnchor, capture)
                                }
                                .graphicsLayer {
                                    translationX = pull.value * pullPx + (1f - entrance.disc.value) * tuckPx
                                    alpha = if (hideFlightSource) 0f else entrance.discOpacity.value
                                },
                        ) {
                            PressDisc(
                                size = AlbumDiscSize, tint = tint, label = false,
                                seed = pressHash(album.id),
                                rotation = { rotation.value },
                                isolateBlend = true,
                            )
                        }
                        PublicSleeve(
                            album, image, Modifier.size(AlbumCoverSize)
                                .graphicsLayer { alpha = if (hideFlightSource || entrance.source != null) 0f else 1f }
                                .onGloballyPositioned {
                                    placement.coverBounds = it.artworkWindowBounds()
                                    if (entrance.source != null) entrance.destination = placement.coverBounds
                                    placement.publish(publishAnchor, capture)
                                },
                        )
                    }
                }
            }
            if (album.tracks.isEmpty()) {
                item(key = "album-empty", contentType = "empty") { PublicEmpty("暂无曲目") }
            } else {
                item(key = "album-actions", contentType = "actions") {
                    AlbumActions(
                        active = active,
                        canResume = trackId != null || (album.kind == PublicAlbumKind.Ost && album.resumeTrackId != null),
                        canShuffle = album.tracks.size > 1,
                        modifier = Modifier.padding(top = spacing.s5, bottom = spacing.s2),
                        onPrimary = {
                            if (active) dispatch(PublicAction.TogglePlayback)
                            else album.availableTrack(playback)?.let { play(it, resume = true) }
                        },
                        onShuffle = { play(album.tracks.random().id, resume = false) },
                    )
                }
                itemsIndexed(album.tracks, key = { _, track -> "album-track:${track.id}" }, contentType = { _, _ -> "track" }) { index, track ->
                    PublicTrackRow(
                        track, index + 1, track.id == trackId, active && artworkPrefetchAllowed,
                        tint, index != album.tracks.lastIndex,
                        modifier = if (album.remote && track.id != trackId) {
                            Modifier.pointerInput(album.id, track.id) {
                                awaitEachGesture {
                                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                    val cancel = beginPress?.invoke(track.id)
                                    var released = false
                                    try {
                                        released = waitForUpOrCancellation(PointerEventPass.Initial) != null
                                    } finally {
                                        if (!released) cancel?.invoke()
                                    }
                                }
                            }
                        } else Modifier,
                    ) {
                        play(track.id, resume = true)
                    }
                }
            }
        }
        PublicTopBar(topInset, "返回", { dispatch(PublicAction.Back) }) {
            PublicRound(
                PublicIcon.Heart,
                if (album.favorite) "取消收藏" else "收藏专辑",
                color = if (album.favorite) tint.tint else Color.Unspecified,
                filled = album.favorite,
                iconSize = 22.dp,
            ) { dispatch(PublicAction.ToggleFavorite(album.id)) }
            if (album.remote) PublicRound(PublicIcon.Download, "离线下载") {
                dispatch(PublicAction.AlbumOffline(album.id))
            }
            PublicRound(PublicIcon.More, "更多") { dispatch(PublicAction.AlbumMore(album.id)) }
        }
        AlbumCoverFlight(entrance)
    }
}
@Composable
private fun AlbumHead(album: PublicAlbum, modifier: Modifier, artwork: @Composable () -> Unit) {
    val spacing = PressTheme.spacing
    val textMeasurer = rememberTextMeasurer()
    val title = album.displayTitle
    val titleStyle = PressTheme.typography.title
    val total = remember(album.tracks) { album.totalDuration() }
    val count = if (album.tracks.isEmpty()) "" else album.trackCount()
    val label = if (total > 0) "$count · ${publicDuration(total)}" else count
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val density = LocalDensity.current
        val narrowColumnPx = with(density) { (maxWidth - AlbumArtWidth - spacing.s4).roundToPx().coerceAtLeast(1) }
        val fullColumnPx = with(density) { maxWidth.roundToPx().coerceAtLeast(1) }
        val narrowLayout = remember(textMeasurer, title, titleStyle, narrowColumnPx) {
            textMeasurer.measure(title, style = titleStyle, constraints = Constraints(maxWidth = narrowColumnPx), maxLines = 4)
        }
        val longTitle = narrowLayout.lineCount > 3
        val displayedTitle = remember(textMeasurer, title, titleStyle, narrowLayout, fullColumnPx) {
            val width = if (longTitle) fullColumnPx else narrowColumnPx
            val layout = if (longTitle) textMeasurer.measure(title, style = titleStyle, constraints = Constraints(maxWidth = width))
            else narrowLayout
            prettyAlbumTitle(title, layout, textMeasurer, titleStyle, width)
        }
        val titleText: @Composable () -> Unit = {
            PressText(displayedTitle, PressType.Title, Modifier.semantics {
                heading()
                if (displayedTitle != title) text = AnnotatedString(title)
            })
        }
        if (longTitle) {
            Column(verticalArrangement = Arrangement.spacedBy(spacing.s4)) {
                Row(horizontalArrangement = Arrangement.spacedBy(spacing.s4), verticalAlignment = Alignment.Bottom) {
                    artwork()
                    if (label.isNotEmpty()) PressText(label, PressType.Label, Modifier.weight(1f))
                }
                titleText()
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(spacing.s4), verticalAlignment = Alignment.Bottom) {
                artwork()
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(spacing.s2)) {
                    if (label.isNotEmpty()) PressText(label, PressType.Label)
                    titleText()
                }
            }
        }
    }
}

/** Match the legacy title's pretty wrapping by moving one unbroken unit onto an orphaned final line. */
private fun prettyAlbumTitle(
    title: String,
    layout: TextLayoutResult,
    measurer: TextMeasurer,
    style: TextStyle,
    width: Int,
): String {
    val lastLine = layout.lineCount - 1
    if (lastLine < 1) return title
    val start = layout.getLineStart(lastLine)
    val end = layout.getLineEnd(lastLine, visibleEnd = true)
    val preceding = title.getOrNull(start - 1)
    if (start == end || preceding == '\r' || preceding == '\n') return title
    val breaks = BreakIterator.getLineInstance(Locale.SIMPLIFIED_CHINESE).apply { setText(title) }
    val next = breaks.following(start)
    if (next != BreakIterator.DONE && next < end) return title
    val split = breaks.preceding(start)
    if (split <= layout.getLineStart(lastLine - 1)) return title
    val tail = title.substring(split).trimStart()
    if (measurer.measure(tail, style = style, constraints = Constraints(maxWidth = width), maxLines = 2).lineCount != 1) {
        return title
    }
    return title.substring(0, split).trimEnd() + "\n" + tail
}

@Composable
private fun AlbumActions(
    active: Boolean,
    canResume: Boolean,
    canShuffle: Boolean,
    modifier: Modifier,
    onPrimary: () -> Unit,
    onShuffle: () -> Unit,
) {
    val label = when {
        active -> "暂停"
        canResume -> "继续播放"
        else -> "播放全部"
    }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(PressTheme.spacing.s3)) {
        PressPill(
            label, onPrimary, ink = true,
            responseTraceTag = if (active) null else "mimi:album-to-player:press",
        ) { color, _ ->
            PublicGlyph(if (active) PublicIcon.Pause else PublicIcon.Play, color, 12.dp)
        }
        if (canShuffle) PressPill("随机", onShuffle, icon = { color, size -> PublicGlyph(PublicIcon.Shuffle, color, size) })
    }
}

private class AlbumPlacement(albumId: String) {
    private val key = AlbumCoverAnchor.key(albumId)
    private var lastAnchor: AlbumCoverAnchor? = null
    var coverBounds: Rect? = null
    var discBounds: Rect? = null
    var image: ImageBitmap? = null
    var coverIsPrint: Boolean = false

    fun capture(discAngle: Float, discOffset: Float, discVisible: Boolean): AlbumCoverAnchor? {
        val bounds = coverBounds ?: return null
        val disc = discBounds?.takeIf { discVisible }?.translate(Offset(discOffset, 0f))
        return AlbumCoverAnchor(key, bounds, image, disc, discAngle, coverIsPrint = coverIsPrint)
    }

    fun publish(onChange: (AlbumCoverAnchor?) -> Unit, capture: () -> AlbumCoverAnchor?) {
        val anchor = capture()
        if (anchor?.copy(discAngleDegrees = 0f) == lastAnchor?.copy(discAngleDegrees = 0f)) return
        lastAnchor = anchor
        onChange(anchor)
    }
}
