package app.mimi.player.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import app.mimi.player.ui.copy.Copy
import app.mimi.player.ui.press.PressHaptic
import app.mimi.player.ui.press.PressSpring
import app.mimi.player.ui.press.rememberPressHaptics
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlin.math.floor
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

private const val GROOVE_COUNT = 89
private val grooveWidth = 1.6.dp

private data class ScrubGroove(val height: Int, val minute: Boolean)

private fun groovePattern(duration: Long, minuteTicks: Boolean): List<ScrubGroove> {
    var seed = if (minuteTicks) 89L else 90L
    var previous = -1L
    return List(GROOVE_COUNT) { index ->
        val minute = if (duration > 0) (index.toDouble() / GROOVE_COUNT * duration / 60_000).toLong() else 0L
        val isMinute = minuteTicks && (index == 0 || (duration > 0 && minute > previous))
        previous = minute
        if (isMinute) ScrubGroove(26, true) else {
            seed = seed * 16807L % 2147483647L
            ScrubGroove(8 + ((seed - 1L) * 13.0 / 2147483646L).roundToInt(), false)
        }
    }
}

internal class ScrubMagnifier {
    private val heights = FloatArray(GROOVE_COUNT)
    private val from = FloatArray(GROOVE_COUNT)
    private val targets = FloatArray(GROOVE_COUNT)
    private val started = LongArray(GROOVE_COUNT) { -1L }
    private var lastCursor = Float.NaN
    private var lastStep = 0f
    private var lastInset = 0f
    private var lastDensity = 0f
    var needsFrames by mutableStateOf(false)
        private set

    fun extra(index: Int): Float = heights[index]

    fun update(cursor: Float, step: Float, inset: Float, density: Float, frameNanos: () -> Long) {
        val moved = cursor.toBits() != lastCursor.toBits() || step != lastStep || inset != lastInset || density != lastDensity
        if (!moved && !needsFrames) return
        val now = frameNanos()
        lastCursor = cursor
        lastStep = step
        lastInset = inset
        lastDensity = density
        var running = false
        for (index in heights.indices) {
            val start = started[index]
            if (start >= 0L) {
                val progress = ((now - start) / 120_000_000f).coerceIn(0f, 1f)
                heights[index] = from[index] + (targets[index] - from[index]) * PressSpring.FadeEasing.transform(progress)
                if (progress == 1f) started[index] = -1L
            }
            if (moved) {
                val distance = (index * step + inset - cursor) / density
                // Beyond this radius the legacy one-decimal-pixel target rounds to zero.
                val target = if (abs(distance) < 85f) (100 * exp(-distance * distance / (2 * 26f * 26f))).roundToInt() / 10f else 0f
                if (target != targets[index]) {
                    from[index] = heights[index]
                    targets[index] = target
                    started[index] = now
                }
            }
            running = running || started[index] >= 0L
        }
        needsFrames = running
    }
}

@Composable
internal fun PlayerProgress(
    clock: PlayerClock,
    ink: Color,
    tint: Color,
    deepTint: Color,
    paper: Color,
    onSeek: (Long) -> Unit,
    frameNanos: () -> Long,
    reduced: () -> Boolean,
    modifier: Modifier = Modifier,
    minuteTicks: Boolean = true,
) {
    val seek by rememberUpdatedState(onSeek)
    val grooves = remember(clock.duration, minuteTicks) { groovePattern(clock.duration, minuteTicks) }
    val minutes by rememberUpdatedState(remember(grooves) { grooves.indices.filter { grooves[it].minute }.toIntArray() })
    val haptics = rememberPressHaptics()
    val magnifier = remember { ScrubMagnifier() }
    var finger by remember { mutableFloatStateOf(Float.NaN) }
    val playedGrooves by remember(clock) { derivedStateOf { (clock.fraction() * GROOVE_COUNT).let { kotlin.math.ceil(it).toInt() } } }
    val accessibilityProgress by remember(clock) { derivedStateOf { floor(clock.fraction() * 100f) / 100f } }
    var width by remember { mutableIntStateOf(0) }
    val scale = LocalDensity.current.density
    val rows = (30f * scale).roundToInt()
    val printWidth = width
    val print = if (LocalCaseDeck.current) {
        rememberCaseInk(printWidth, rows * 2, scale, grooves, deepTint, ink) { canvas ->
            val pen = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            val stroke = grooveWidth.value * scale
            val step = (printWidth - stroke) / (GROOVE_COUNT - 1)
            for (row in 0..1) grooves.forEachIndexed { index, groove ->
                val h = groove.height * scale
                val x = index * step
                val y = row * rows + (rows - h) * .5f
                pen.color = (if (row == 1) deepTint else ink.copy(alpha = if (groove.minute) .45f else .26f)).toArgb()
                canvas.drawRoundRect(x, y, x + stroke, y + h, stroke * .5f, stroke * .5f, pen)
            }
        }
    } else null
    val radius = with(LocalDensity.current) { 10.dp.toPx() }
    Box(
        modifier
            .fillMaxWidth()
            .height(30.dp)
            .onSizeChanged { width = it.width }
            .semantics {
                contentDescription = Copy.Player.seek
                progressBarRangeInfo = ProgressBarRangeInfo(accessibilityProgress, 0f..1f)
                setProgress { fraction ->
                    clock.seek((clock.duration.toDouble() * fraction).toLong(), seek)
                    true
                }
            }
            .pointerInput(clock) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = true)
                    if (clock.duration <= 0 || size.width <= 0) return@awaitEachGesture
                    clock.beginSeek(down.position.x / size.width)
                    finger = down.position.x
                    val stroke = grooveWidth.toPx()
                    val step = (size.width - stroke) / (GROOVE_COUNT - 1)
                    down.consume()
                    var committed = false
                    try {
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (change.isConsumed) break
                            val x = change.position.x
                            for (index in minutes) {
                                val center = index * step + stroke / 2f
                                if ((finger - center) * (x - center) < 0f) haptics.perform(PressHaptic.Tick)
                            }
                            finger = x
                            clock.dragSeek(x / size.width)
                            change.consume()
                            if (!change.pressed) {
                                committed = true
                                clock.finishSeek(seek)
                                break
                            }
                        }
                    } finally {
                        finger = Float.NaN
                        if (!committed) clock.cancelSeek()
                    }
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = grooveWidth.toPx()
            val step = (size.width - stroke) / (GROOVE_COUNT - 1)
            magnifier.update(if (reduced()) Float.NaN else finger, step, stroke / 2f, density, frameNanos)
            val image = print?.value
            if (image != null && !finger.isFinite() && !magnifier.needsFrames &&
                image.width == size.width.toInt() && image.height == size.height.toInt() * 2) {
                // Split between strokes, so partially transparent edges are never double-painted.
                val cut = (playedGrooves * step - (step - stroke) * .5f).coerceIn(0f, size.width)
                drawIntoCanvas { target ->
                    val canvas = target.nativeCanvas
                    if (cut < size.width) {
                        canvas.save()
                        canvas.clipRect(cut, 0f, size.width, size.height)
                        canvas.drawBitmap(image, 0f, 0f, null)
                        canvas.restore()
                    }
                    if (cut > 0f) {
                        canvas.save()
                        canvas.clipRect(0f, 0f, cut, size.height)
                        canvas.drawBitmap(image, 0f, -size.height, null)
                        canvas.restore()
                    }
                }
                return@Canvas
            }
            val normalColor = ink.copy(alpha = .26f)
            val minuteColor = ink.copy(alpha = .45f)
            grooves.forEachIndexed { index, groove ->
                val height = (groove.height + magnifier.extra(index)).dp.toPx()
                drawRoundRect(
                    color = if (index < playedGrooves) deepTint else if (groove.minute) minuteColor else normalColor,
                    topLeft = Offset(index * step, (size.height - height) / 2f),
                    size = Size(stroke, height),
                    cornerRadius = CornerRadius(stroke / 2f),
                )
            }
        }
        Box(
            Modifier.align(Alignment.CenterStart)
                .size(20.dp)
                .graphicsLayer { translationX = clock.fraction() * width - radius }
                .background(tint.copy(alpha = .7f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(8.dp).background(paper, CircleShape))
        }
    }
}

internal fun clockMinutes(milliseconds: Long): String {
    val seconds = milliseconds.coerceAtLeast(0) / 1000L
    return (seconds / 60L).toString().padStart(2, '0') + ":" + (seconds % 60L).toString().padStart(2, '0')
}
