package app.mimi.player.ui.player

import android.content.ClipData
import android.os.SystemClock
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mimi.player.core.Cue
import app.mimi.player.ui.press.PressPill
import app.mimi.player.ui.press.PressSpring
import app.mimi.player.ui.press.PressStyledText
import app.mimi.player.ui.press.PressTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

private fun Cue.copyText(): String = listOf(original, text).filter(String::isNotBlank).joinToString("\n")

enum class PlayerCaptionStatus { Ready, Loading, Disabled, Missing, Error }

internal class PlayerCaptionTimeline(private val cues: List<Cue>) {
    private val latestEnd = LongArray(cues.size).apply {
        var end = Long.MIN_VALUE
        for (i in cues.indices) {
            end = maxOf(end, cues[i].endMs)
            this[i] = end
        }
    }

    fun activeAt(millis: Long, keepLast: Boolean): Int {
        val boundary = cues.binarySearchBy(millis) { it.startMs }.let { if (it < 0) -it - 2 else it }
        if (boundary < 0) return -1
        var last = boundary
        while (last < cues.lastIndex && cues[last + 1].startMs <= millis) last++
        for (index in last downTo 0) {
            if (latestEnd[index] <= millis) break
            if (cues[index].endMs > millis) return index
        }
        return if (keepLast) last else -1
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PlayerCaptions(
    cues: List<Cue>,
    status: PlayerCaptionStatus,
    error: String?,
    clock: PlayerClock,
    shiftMs: Long,
    scale: Float,
    follows: Boolean,
    covered: Boolean,
    onSeek: (Long) -> Unit,
    onGenerate: (() -> Unit)?,
    onRetry: (() -> Unit)?,
    onCopy: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onToggleFocus: (() -> Unit)? = null,
) {
    val colors = PressTheme.colors
    val type = PressTheme.typography
    val spacing = PressTheme.spacing
    val clipboard = LocalClipboard.current
    val clipboardScope = rememberCoroutineScope()
    if (status != PlayerCaptionStatus.Ready || cues.isEmpty()) {
        val message = when (status) {
            PlayerCaptionStatus.Error -> error ?: "读取字幕失败"
            PlayerCaptionStatus.Disabled -> "字幕已关闭"
            PlayerCaptionStatus.Loading -> "正在读取字幕…"
            else -> "此曲目无字幕"
        }
        Box(modifier, contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                PressStyledText(message, style = type.section.copy(textAlign = TextAlign.Center))
                if (status == PlayerCaptionStatus.Error && onRetry != null) {
                    PressPill("重新载入", onRetry, Modifier.padding(top = spacing.s4), small = true)
                } else if (status == PlayerCaptionStatus.Missing && onGenerate != null) {
                    PressPill("生成中文字幕", onGenerate, Modifier.padding(top = spacing.s4), ink = true, small = true)
                }
            }
        }
        return
    }

    val timeline = remember(cues) { PlayerCaptionTimeline(cues) }
    val active by remember(timeline, clock, shiftMs) { derivedStateOf { timeline.activeAt(clock.position - shiftMs, true) } }
    val list = rememberLazyListState()
    val density = LocalDensity.current
    var lastBrowse by remember(cues) { mutableLongStateOf(0L) }
    var browsing by remember(cues) { mutableStateOf(false) }
    LaunchedEffect(list, cues) {
        list.interactionSource.interactions.collectLatest { interaction ->
            when (interaction) {
                is DragInteraction.Start -> browsing = true
                is DragInteraction.Stop, is DragInteraction.Cancel -> {
                    snapshotFlow { list.isScrollInProgress }.first { !it }
                    lastBrowse = SystemClock.elapsedRealtimeNanos()
                    browsing = false
                }
                else -> Unit
            }
        }
    }
    val toggleFocus by rememberUpdatedState(onToggleFocus)
    val backgroundTap = if (onToggleFocus == null || covered) Modifier else Modifier.pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown()
            val up = waitForUpOrCancellation() ?: return@awaitEachGesture
            up.consume()
            toggleFocus?.invoke()
        }
    }
    BoxWithConstraints(modifier.then(backgroundTap)) {
        val center = with(density) { (maxHeight.value * .4f).dp.roundToPx() }
        val top = maxHeight * .30f
        val tail = maxHeight * .52f
        LaunchedEffect(active, follows, covered, cues, center, browsing, lastBrowse) {
            if (covered || !follows || active < 0 || browsing) return@LaunchedEffect
            val remaining = 3_000L - (SystemClock.elapsedRealtimeNanos() - lastBrowse) / 1_000_000L
            if (lastBrowse != 0L && remaining > 0L) delay(remaining)
            if (list.isScrollInProgress) return@LaunchedEffect
            val item = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == active }
            if (item == null) {
                list.animateScrollToItem(active, with(density) { (top + 26.dp).roundToPx() } - center)
                return@LaunchedEffect
            }
            list.scroll {
                var frame = withFrameNanos { it }
                val started = frame
                while (true) {
                    val target = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == active } ?: break
                    val distance = target.offset - list.layoutInfo.viewportStartOffset + target.size / 2f - center
                    if (abs(distance) <= .5f && frame - started >= 520_000_000L) break
                    val time = withFrameNanos { it }
                    val deltaMs = ((time - frame) / 1_000_000f).coerceIn(0f, 64f)
                    frame = time
                    val desired = distance * (1f - exp(-deltaMs / 130f))
                    val consumed = scrollBy(desired)
                    if (frame - started >= 520_000_000L && abs(consumed) < .001f) break
                }
            }
        }
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithCache {
                    val mask = Brush.verticalGradient(0f to Color.Transparent, .12f to Color.Black, .82f to Color.Black, 1f to Color.Transparent)
                    onDrawWithContent {
                        drawContent()
                        drawRect(mask, blendMode = BlendMode.DstIn)
                    }
                },
            contentPadding = PaddingValues(start = spacing.margin, top = top, end = spacing.margin, bottom = tail),
        ) {
            itemsIndexed(cues, key = { _, cue -> cue.id }) { index, cue ->
                val focused = active == index
                val opacity by animateFloatAsState(
                    if (focused) 1f else if (active >= 0 && kotlin.math.abs(active - index) == 1) .5f else .28f,
                    tween(400, easing = PressSpring.FadeEasing),
                    label = "caption opacity",
                )
                val textSize by animateFloatAsState(
                    if (focused) 24f * scale else 19f * scale,
                    tween(400, easing = PressSpring.FadeEasing),
                    label = "caption emphasis",
                )
                Column(
                    Modifier.fillMaxWidth()
                        .graphicsLayer { alpha = opacity }
                        .combinedClickable(
                            onClick = {
                                lastBrowse = 0L
                                clock.seek(cue.startMs + shiftMs, onSeek)
                            },
                            onLongClickLabel = "复制字幕",
                            onLongClick = {
                                lastBrowse = SystemClock.elapsedRealtimeNanos()
                                clipboardScope.launch {
                                    clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("字幕", cue.copyText())))
                                    onCopy?.invoke()
                                }
                            },
                        )
                        .padding(vertical = spacing.s3),
                ) {
                    cue.original.takeIf(String::isNotBlank)?.let {
                        BasicText(it, style = type.meta.copy(fontSize = (13.5f * scale).sp, lineHeight = (20.25f * scale).sp))
                    }
                    if (cue.text.isNotBlank()) {
                        BasicText(
                            cue.text, Modifier.padding(top = 2.dp),
                            style = type.section.copy(fontSize = textSize.sp, lineHeight = (textSize * if (focused) 1.4f else 1.45f).sp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun CaptionMarks(cues: List<Cue>, shiftMs: Long, clock: PlayerClock) {
    val tint = PressTheme.tint.tint
    val duration = clock.duration
    val marks = remember(cues, shiftMs, duration) {
        val marked = BooleanArray(49)
        if (duration <= 0L) emptyList() else cues.mapNotNull { cue ->
            val position = cue.startMs + shiftMs
            if (position !in 0L..duration) return@mapNotNull null
            val fraction = position.toFloat() / duration
            val bucket = (fraction * 48).roundToInt()
            if (marked[bucket]) return@mapNotNull null
            marked[bucket] = true
            position to fraction
        }
    }
    val current by remember(marks, clock) {
        derivedStateOf { marks.indexOfLast { it.first <= clock.position } }
    }
    Canvas(Modifier.fillMaxWidth().height(8.dp)) {
        val dot = 2.5.dp.toPx()
        marks.forEachIndexed { index, mark ->
            drawCircle(tint, if (index == current) dot * 1.5f else dot, Offset(size.width * mark.second, dot))
        }
    }
}
