package app.mimi.player.ui.queue

import android.os.Trace
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.unbufferedDragInput
import app.mimi.player.ui.press.PressSurface
import app.mimi.player.ui.press.pressSurface
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlin.math.roundToInt

private val RowHeight = 52.dp
private val RepeatLabels = listOf("顺序", "列表", "单曲")
private val RepeatValues = listOf(0, 2, 1)
private val WaveEase = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)

@Composable
internal fun QueuePage(
    state: QueueOverlayState,
    model: QueueModel,
    tracks: PreparedQueueTracks,
    actions: QueueActions,
    enabled: Boolean,
    progress: () -> Float,
    sleeve: @Composable (Modifier) -> Unit,
    modifier: Modifier,
) {
    val spacing = PressTheme.spacing
    val typography = PressTheme.typography
    val colors = PressTheme.colors
    val density = LocalDensity.current
    var folders by remember { mutableStateOf(false) }
    var folder by remember { mutableStateOf("") }
    LaunchedEffect(state) {
        snapshotFlow { state.isActive }.collect { active ->
            if (!active) {
                folders = false
                folder = ""
            }
        }
    }
    val rows = if (folders) tracks.folder(folder) else tracks.all
    val entries = rows.entries
    val currentIndex = rows.currentIndex(model.currentId, model.currentEntryKey)
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (currentIndex - 5).coerceAtLeast(0))
    val scrollTrace = remember(list) { QueueScrollTrace() }
    LaunchedEffect(list, scrollTrace) {
        snapshotFlow { scrollTrace.recording && !list.isScrollInProgress }.collectLatest { idle ->
            if (idle) {
                // A drag can briefly release the list before its fling takes over.
                withFrameNanos { }
                if (!list.isScrollInProgress) scrollTrace.finish()
            }
        }
    }
    val scrollTarget = remember { QueueScrollTarget() }
    var stagedRows by remember(list) { mutableStateOf(IntRange.EMPTY) }
    LaunchedEffect(state, rows, currentIndex, density) {
        suspend fun align(viewport: Int) {
            val centeredOffset = with(density) { ((viewport - RowHeight.toPx()) / 2f).roundToInt() }
            if (currentIndex >= 0) list.scrollToItem(currentIndex, -centeredOffset.coerceAtLeast(0))
            else list.scrollToItem(0)
            if (!state.isActive) {
                stagedRows = list.visibleQueueRows()
                state.markPrepared()
            }
        }
        val listChanged = scrollTarget.rows !== rows
        scrollTarget.rows = rows
        if (listChanged && state.isActive) {
            align(snapshotFlow { list.layoutInfo.viewportSize.height }.first { it > 0 })
        }
        snapshotFlow { if (state.isActive) 0 else list.layoutInfo.viewportSize.height }
            .collectLatest { viewport -> if (viewport > 0) align(viewport) }
    }

    Column(modifier) {
        Column(Modifier.queueHeaderDrag(state, enabled)) {
            Box(
                Modifier.fillMaxWidth().queueEntrance(state, 0)
                    .padding(start = spacing.chromeMargin, top = 10.dp),
            ) {
                QueueRoundButton(
                    QueueIcon.Close, "关闭", enabled, state::close,
                    modifier = Modifier.testTag("mimi.queue.close"),
                    responseTraceTag = "mimi:queue-close:press",
                )
            }
            val albumClick = actions.onAlbum
            Row(
                Modifier.fillMaxWidth().queueEntrance(state, 0)
                    .padding(horizontal = spacing.margin, vertical = spacing.s3)
                    .queueClick(enabled && albumClick != null) { albumClick?.invoke() },
                horizontalArrangement = Arrangement.spacedBy(spacing.s4),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(width = 125.dp, height = 88.dp)) {
                    QueueDisc(model.key, Modifier.offset(x = 37.dp))
                    val radius = PressTheme.radii.sleeve
                    sleeve(Modifier.size(88.dp).pressSurface(PressSurface.Sleeve, radius).clip(RoundedCornerShape(radius)))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(spacing.s2)) {
                    QueueText(model.label, style = typography.label, color = colors.sec)
                    val longTitle = model.title.length > 16
                    val style = if (longTitle) typography.section.copy(
                        lineHeight = typography.section.fontSize * 1.3f,
                    ) else typography.title
                    QueueText(model.title, style = style, color = colors.ink,
                        maxLines = if (longTitle) 4 else 3, overflow = TextOverflow.Ellipsis)
                }
            }
            if (actions.onPlayAll != null || actions.onShuffle != null) {
                Row(
                    Modifier.fillMaxWidth().queueEntrance(state, 0)
                        .padding(horizontal = spacing.margin, vertical = spacing.s3),
                    horizontalArrangement = Arrangement.spacedBy(spacing.s3),
                ) {
                    actions.onPlayAll?.let { playAll ->
                        QueuePill("播放全部", { state.close(); playAll() }, QueueIcon.PlayAll, ink = true, small = true, inputEnabled = enabled)
                    }
                    actions.onShuffle?.let { shuffle ->
                        QueuePill("随机", { state.close(); shuffle() }, QueueIcon.Shuffle, small = true, inputEnabled = enabled)
                    }
                }
            }
            if (tracks.hasFolders) {
                QueueSegment(
                    listOf("全部曲目", "按文件夹"), if (folders) 1 else 0,
                    onSelect = { folders = it == 1; folder = "" }, enabled = enabled,
                    modifier = Modifier.fillMaxWidth().queueEntrance(state, 1)
                        .padding(start = spacing.margin, end = spacing.margin, bottom = spacing.s3),
                    equal = true,
                    selectedFace = PressSurface.SegmentThumbSleeve,
                )
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f).unbufferedDragInput()
                .testTag("mimi.queue.tracks").nestedScroll(scrollTrace)
                .padding(horizontal = spacing.margin)
                .drawWithCache {
                    val fade = spacing.s3.toPx().coerceAtMost(size.height / 2f)
                    val clear = colors.canvas.copy(alpha = 0f)
                    val topMask = Brush.verticalGradient(listOf(Color.Transparent, Color.Black), endY = fade)
                    val bottom = Brush.verticalGradient(listOf(clear, colors.canvas), startY = size.height - fade, endY = size.height)
                    val edge = Size(size.width, fade)
                    val topBounds = Rect(Offset.Zero, edge)
                    val layerPaint = Paint()
                    onDrawWithContent listContent@{
                        if (list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0) {
                            drawContent()
                        } else {
                            clipRect(top = fade) { this@listContent.drawContent() }
                            // Fade the rows without painting over the sleeve's light beneath them.
                            clipRect(bottom = fade) {
                                drawIntoCanvas { it.saveLayer(topBounds, layerPaint) }
                                this@listContent.drawContent()
                                drawRect(topMask, size = edge, blendMode = BlendMode.DstIn)
                                drawIntoCanvas { it.restore() }
                            }
                        }
                        drawRect(bottom, topLeft = Offset(0f, size.height - fade), size = edge)
                    }
                },
            state = list,
            userScrollEnabled = enabled,
            contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = spacing.s3),
        ) {
            itemsIndexed(entries, key = { _, entry -> entry.key }, contentType = { _, entry -> entry.kind }) { index, entry ->
                val item = if (index in stagedRows) {
                    Modifier.queueEntrance(state, 2 + index - stagedRows.first)
                } else Modifier
                when (entry) {
                    is TrackEntry -> {
                        val current = index == currentIndex
                        val ticks = current && model.playing && enabled && remember(state, list, index) {
                            derivedStateOf { state.acceptsInput && list.isQueueRowVisible(index) }
                        }.value
                        QueueTrackRow(
                            entry, current, !folders, ticks, progress,
                            { state.close(); actions.onPlay(entry.track.id) }, enabled, index != entries.lastIndex, item,
                        )
                    }
                    is FolderEntry -> Row(
                        item.fillMaxWidth().heightIn(min = RowHeight)
                            .queueRule(index != entries.lastIndex).queueClick(enabled) { folder = entry.path },
                        verticalAlignment = Alignment.CenterVertically,
                    ) { QueueText(entry.name, style = typography.row, color = colors.ink) }
                    is QueuePath -> Row(
                        item.fillMaxWidth().heightIn(min = RowHeight).offset(x = -spacing.s3),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        QueueRoundButton(QueueIcon.Back, "返回上级", enabled && entry.path.isNotEmpty(), {
                            folder = entry.path.substringBeforeLast('/', "")
                        }, bare = true)
                        QueueText(if (entry.path.isEmpty()) "作品根目录" else "${entry.path}/", color = colors.sec, style = typography.meta,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }

        Column(
            Modifier.fillMaxWidth().queueEntrance(state, 3).queueRule(top = true)
                .padding(start = spacing.margin, end = spacing.margin, top = spacing.s3,
                    bottom = spacing.s5),
            verticalArrangement = Arrangement.spacedBy(spacing.s3),
        ) {
            actions.onVolume?.let { QueueVolume(model.volume, it, enabled) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                QueueSegment(
                    RepeatLabels, RepeatValues.indexOf(model.repeat).coerceAtLeast(0),
                    onSelect = { actions.onRepeat?.invoke(RepeatValues[it]) },
                    enabled = enabled && actions.onRepeat != null,
                    selectedFace = PressSurface.SegmentThumbSleeve,
                )
                val sleeping = model.sleepSecondsRemaining > 0
                QueuePill(
                    if (sleeping) "${(model.sleepSecondsRemaining + 59) / 60} 分钟" else "睡眠定时",
                    { actions.onSleep?.invoke() }, QueueIcon.Moon, ink = sleeping, small = true,
                    inputEnabled = enabled,
                    enabled = actions.onSleep != null,
                )
            }
        }
    }
}

private class QueueScrollTarget(var rows: QueueRows? = null)

private class QueueScrollTrace : NestedScrollConnection {
    var recording by mutableStateOf(false)
        private set

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (consumed.y != 0f && !recording && Trace.isEnabled()) {
            recording = true
            queueTrace("mimi:queue-track-scroll:motion")
        }
        return Offset.Zero
    }

    fun finish() {
        recording = false
        queueTrace("mimi:queue-track-scroll:end")
    }
}

private fun LazyListState.visibleQueueRows(): IntRange {
    val rows = layoutInfo.visibleItemsInfo
    return if (rows.isEmpty()) IntRange.EMPTY else rows.first().index..rows.last().index
}

private fun LazyListState.isQueueRowVisible(index: Int): Boolean {
    val viewport = layoutInfo
    return viewport.visibleItemsInfo.any {
        it.index == index && it.offset < viewport.viewportEndOffset && it.offset + it.size > viewport.viewportStartOffset
    }
}

@Composable
private fun QueueTrackRow(
    entry: TrackEntry,
    current: Boolean,
    showFolder: Boolean,
    playing: Boolean,
    progress: () -> Float,
    onClick: () -> Unit,
    enabled: Boolean,
    separator: Boolean,
    modifier: Modifier,
) {
    val colors = PressTheme.colors
    val type = PressTheme.typography
    val tint = queueTrackTint()
    val timeColor = if (current) tint else colors.sec
    val titleColor = if (current) tint else colors.ink
    val meta = showFolder && entry.folder.isNotEmpty()
    val playback = if (current && playing) rememberQueuePlaybackFrame(progress) else null
    Box(
        modifier.fillMaxWidth().heightIn(min = RowHeight).queueRule(separator)
            .queueClick(enabled, onClick).semantics { if (current) selected = true },
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = RowHeight).padding(top = 8.dp, bottom = if (current) 20.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(Modifier.width(24.dp), contentAlignment = Alignment.CenterStart) {
                if (current) QueueWave(tint, playback)
                else QueueText(
                    entry.number, Modifier.wrapContentWidth(Alignment.Start, unbounded = true),
                    style = type.time, color = timeColor, maxLines = 1,
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                QueueText(entry.track.title, style = type.row, color = titleColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (meta) QueueText(entry.folder, style = type.meta, color = colors.sec, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            QueueText(entry.duration, style = type.time, color = timeColor, maxLines = 1)
        }
        if (current) QueuePlayedTicks(
            playback, progress, colors.ink.copy(alpha = 0.22f), tint,
            Modifier.align(Alignment.BottomStart).padding(start = 40.dp, bottom = 6.dp).fillMaxWidth().height(6.dp),
        )
    }
}

private class QueuePlaybackFrame {
    var phase by mutableFloatStateOf(0f)
    var fraction by mutableFloatStateOf(Float.NaN)
}

@Composable
private fun rememberQueuePlaybackFrame(progress: () -> Float): QueuePlaybackFrame {
    val sample by rememberUpdatedState(progress)
    val frame = remember { QueuePlaybackFrame() }
    LaunchedEffect(frame) {
        // The visible row owns its display clock while the covered player's clock is paused.
        val start = withInfiniteAnimationFrameNanos { it }
        while (true) withInfiniteAnimationFrameNanos { timestamp ->
            frame.phase = ((timestamp - start) % 900_000_000L) / 900_000_000f
            frame.fraction = sample()
        }
    }
    return frame
}

@Composable
private fun QueuePlayedTicks(
    frame: QueuePlaybackFrame?,
    progress: () -> Float,
    unplayed: Color,
    tint: Color,
    modifier: Modifier,
) {
    val sample by rememberUpdatedState(progress)
    Box(modifier.drawWithCache {
        val width = 1.6.dp.toPx()
        val step = 5.dp.toPx()
        // These disjoint bars batch as rectangles. A multi-contour path needs a stencil
        // pass for both the base and the clipped progress during the row entrance.
        fun DrawScope.ticks(color: Color, end: Float) {
            var x = 0f
            while (x < end) {
                drawRect(color, Offset(x, 0f), Size(width.coerceAtMost(size.width - x), size.height))
                x += step
            }
        }
        onDrawBehind {
            val fraction = frame?.fraction ?: Float.NaN
            val played = size.width * (if (fraction.isNaN()) sample() else fraction).coerceIn(0f, 1f)
            ticks(unplayed, size.width)
            if (played > 0f) clipRect(right = played) { ticks(tint, played) }
        }
    })
}

@Composable
private fun QueueWave(color: Color, animation: QueuePlaybackFrame?) {
    Canvas(Modifier.size(12.5.dp, 12.dp)) {
        val phase = animation?.phase
        val width = 2.dp.toPx()
        for (index in 0..3) {
            val shift = when (index) { 1 -> 1f / 3f; 2 -> 2f / 3f; 3 -> 1f / 6f; else -> 0f }
            val p = phase?.let { (it + shift) % 1f }
            val stretch = if (p == null) 0.4f else 0.4f + 0.6f * WaveEase.transform(1f - kotlin.math.abs(2f * p - 1f))
            val height = size.height * stretch
            drawRoundRect(color, Offset(index * 3.5.dp.toPx(), (size.height - height) / 2),
                Size(width, height), CornerRadius(width / 2f, width * stretch / 2f))
        }
    }
}

@Composable
private fun QueueVolume(volume: Float, onVolume: (Float) -> Unit, enabled: Boolean) {
    val colors = PressTheme.colors
    val commit by rememberUpdatedState(onVolume)
    var adjustment by remember { mutableFloatStateOf(Float.NaN) }
    var pending by remember { mutableFloatStateOf(Float.NaN) }
    val currentVolume by rememberUpdatedState(volume.coerceIn(0f, 1f))
    fun displayed(): Float = when {
        !adjustment.isNaN() -> adjustment
        !pending.isNaN() -> pending
        else -> currentVolume
    }
    LaunchedEffect(volume) { pending = Float.NaN }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        QueueGlyph(QueueIcon.Sound, colors.sec, 20.dp)
        BoxWithConstraints(
            Modifier.weight(1f).height(30.dp).semantics {
                contentDescription = "音量"
                progressBarRangeInfo = ProgressBarRangeInfo(displayed(), 0f..1f, 99)
                if (enabled) setProgress { commit(it.coerceIn(0f, 1f)); true }
            }.then(if (!enabled) Modifier else Modifier.pointerInput(Unit) {
                val thumbRadius = 11.dp.toPx()
                fun position(x: Float) = (((x - thumbRadius) / (size.width - 2f * thumbRadius).coerceAtLeast(1f))
                    .coerceIn(0f, 1f) * 100).roundToInt() / 100f
                awaitEachGesture {
                    val down = awaitFirstDown()
                    adjustment = position(down.position.x)
                    down.consume()
                    try {
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (change.isConsumed) break
                            adjustment = position(change.position.x)
                            change.consume()
                            if (!change.pressed) {
                                pending = adjustment
                                commit(adjustment)
                                break
                            }
                        }
                    } finally {
                        adjustment = Float.NaN
                    }
                }
            }),
        ) {
            val track = Modifier.align(Alignment.Center).fillMaxWidth().height(6.dp)
            Box(track.pressSurface(PressSurface.ChipPressed))
            Box(track.drawWithContent {
                clipRect(right = size.width * displayed()) { this@drawWithContent.drawContent() }
            }.pressSurface(PressSurface.InkSunk))
            val travel = (maxWidth - 22.dp).coerceAtLeast(0.dp)
            Box(Modifier.align(Alignment.CenterStart).size(22.dp)
                .graphicsLayer { translationX = travel.toPx() * displayed() }
                .pressSurface(PressSurface.Paper))
        }
    }
}

@Composable
internal fun Modifier.queueClick(enabled: Boolean, onClick: () -> Unit): Modifier = if (enabled) clickable(
    interactionSource = remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClick = onClick,
) else this

@Composable
internal fun Modifier.queueRule(
    visible: Boolean = true,
    top: Boolean = false,
    insetStart: androidx.compose.ui.unit.Dp = 0.dp,
    thickness: androidx.compose.ui.unit.Dp = 0.6.dp,
): Modifier {
    val color = PressTheme.colors.hair
    return if (!visible) this else drawBehind {
        val line = thickness.toPx()
        val x = insetStart.toPx().coerceAtMost(size.width)
        drawRect(color, Offset(x, if (top) 0f else size.height - line), Size(size.width - x, line))
    }
}

internal fun queueClock(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1_000
    val minute = (seconds / 60 % 60).toString().padStart(2, '0')
    val second = (seconds % 60).toString().padStart(2, '0')
    return if (seconds >= 3600) "${seconds / 3600}:$minute:$second" else "$minute:$second"
}
