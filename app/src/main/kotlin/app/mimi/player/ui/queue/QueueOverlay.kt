package app.mimi.player.ui.queue

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.mimi.player.ui.press.PressColors
import app.mimi.player.ui.press.PressSpring
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.mixPressColor
import kotlin.math.abs
import kotlin.math.hypot

data class QueueTrack(
    val id: String,
    val title: String,
    val durationMs: Long = 0,
    val folder: String = "",
    val entryKey: String = id,
)

data class QueueModel(
    val key: String,
    val title: String,
    val tracks: List<QueueTrack>,
    val currentId: String? = null,
    val repeat: Int = 0,
    val sleepSecondsRemaining: Int = 0,
    val volume: Float = 1f,
    val playing: Boolean = false,
    val label: String = "${tracks.size} 首",
    val preparedTracks: PreparedQueueTracks? = null,
    val currentEntryKey: String? = null,
)

data class QueueActions(
    val onPlay: (String) -> Unit,
    val onRepeat: ((Int) -> Unit)? = null,
    val onSleep: (() -> Unit)? = null,
    val onAlbum: (() -> Unit)? = null,
    val onPlayAll: (() -> Unit)? = null,
    val onShuffle: (() -> Unit)? = null,
    val onVolume: ((Float) -> Unit)? = null,
)

/** Keep this mounted with the player's current queue so the first viewport is composed off the tap path. */
@Composable
fun QueueOverlay(
    state: QueueOverlayState,
    model: QueueModel?,
    actions: QueueActions,
    onCovered: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    interactive: Boolean = true,
    progress: () -> Float = { 0f },
    prepareTracks: suspend (List<QueueTrack>) -> PreparedQueueTracks = ::prepareQueueTracks,
    sleeve: @Composable (Modifier) -> Unit,
) {
    // A tap can precede both the model and the first measured viewport. Back cancels
    // that request without popping the player or letting the queue appear afterwards.
    BackHandler(enabled = interactive && state.handlesBack) { state.close() }
    if (model == null) return
    DisposableEffect(state, model.key) { onDispose { state.reset() } }
    QueueOverlayEffects(state, onCovered)
    Box(modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        key(model.key) {
            val ready = model.preparedTracks?.takeIf { it.source === model.tracks }
            val prepared by produceState(ready, QueueTrackSource(model.tracks), ready) {
                value = ready ?: prepareTracks(model.tracks)
            }
            val rows = ready ?: prepared
            if (rows != null) QueueIris(state, model, rows, actions, interactive, progress, sleeve)
        }
    }
}

@Composable
private fun QueueOverlayEffects(state: QueueOverlayState, onCovered: (Boolean) -> Unit) {
    val notifyCover by rememberUpdatedState(onCovered)
    val covered = state.coversViewport
    DisposableEffect(state, covered) {
        if (covered) notifyCover(true)
        onDispose { if (covered) notifyCover(false) }
    }
}

private class QueueTrackSource(private val tracks: List<QueueTrack>) {
    override fun equals(other: Any?) = other is QueueTrackSource && tracks === other.tracks
    override fun hashCode() = System.identityHashCode(tracks)
}

@Composable
private fun QueueIris(
    state: QueueOverlayState,
    model: QueueModel,
    tracks: PreparedQueueTracks,
    actions: QueueActions,
    interactive: Boolean,
    progress: () -> Float,
    sleeve: @Composable (Modifier) -> Unit,
) {
    var windowPosition by remember { mutableStateOf(Offset.Zero) }
    val colors = PressTheme.colors
    val glow = remember(colors) { queueGlowStops(colors) }
    BoxWithConstraints(
        Modifier.fillMaxSize().clipToBounds().onGloballyPositioned { windowPosition = it.positionInWindow() },
        contentAlignment = Alignment.Center,
    ) {
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val center = Offset(width / 2f, height / 2f)
        val diameter = minOf(width, height).coerceAtLeast(1)
        val dot = with(LocalDensity.current) { 5.dp.toPx() }
        val margin = with(LocalDensity.current) { 2.dp.toPx() }
        val dragShift = with(LocalDensity.current) { (520.dp / 1.4f).toPx() }
        val geometry by remember(state, width, height, margin) {
            derivedStateOf {
                val origin = state.originInWindow?.let { it - windowPosition } ?: Offset(center.x, height.toFloat())
                val radius = hypot(maxOf(origin.x, width - origin.x), maxOf(origin.y, height - origin.y)) + margin
                IrisGeometry(origin - center, radius)
            }
        }
        fun radius(): Float = dot + (geometry.radius - dot) * state.position
        fun scale(): Float {
            val clipped = if (state.coversViewport) geometry.radius else radius().coerceAtMost(geometry.radius)
            return 2f * clipped.coerceAtLeast(dot) / diameter
        }

        Box(
            Modifier.requiredSize(256.dp).graphicsLayer {
                if (state.isMoving && !state.coversViewport) {
                    val haloScale = (radius().coerceAtLeast(0f) * 1.12f + margin) / (size.width / 2f)
                    scaleX = haloScale
                    scaleY = haloScale
                    translationX = geometry.offset.x
                    translationY = geometry.offset.y
                    alpha = irisAlpha(state.position)
                } else {
                    alpha = 0f
                }
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }.drawWithCache {
                val brush = Brush.radialGradient(*glow, radius = size.width / 2f)
                onDrawBehind { drawCircle(brush) }
            },
        )
        Layout(
            modifier = Modifier.graphicsLayer {
                val scale = scale()
                scaleX = scale
                scaleY = scale
                translationX = geometry.offset.x
                // Keep the retained, transparent iris outside hit testing while it is closed.
                translationY = if (state.isActive) geometry.offset.y else height * 2f
                shape = CircleShape
                clip = !state.coversViewport
                alpha = if (state.coversViewport) 1f else irisAlpha(state.position)
                compositingStrategy = CompositingStrategy.ModulateAlpha
            },
            content = {
                Box(
                    Modifier.graphicsLayer {
                        val inverse = 1f / scale()
                        scaleX = inverse
                        scaleY = inverse
                        translationX = -geometry.offset.x * inverse
                        translationY = -geometry.offset.y * inverse
                    }.background(colors.canvas).semantics {
                        if (interactive && state.acceptsInput) paneTitle = "曲目列表" else hideFromAccessibility()
                    }.queueInputGate(state, interactive),
                ) {
                    QueuePage(
                        state, model, tracks, actions, interactive, progress, sleeve,
                        Modifier.fillMaxSize().graphicsLayer {
                            translationY = if (state.followsFinger) {
                                (1f - state.position).coerceAtLeast(0f) * dragShift
                            } else 0f
                        },
                    )
                }
            },
        ) { measurables, _ ->
            val page = measurables.single().measure(Constraints.fixed(width, height))
            layout(diameter, diameter) {
                page.place((diameter - width) / 2, (diameter - height) / 2)
            }
        }
    }
}

private fun Modifier.queueInputGate(state: QueueOverlayState, interactive: Boolean) = pointerInput(state, interactive) {
    // The gate opens without rebuilding the precomposed row and control input modifiers.
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (!interactive || !state.acceptsInput) event.changes.forEach { it.consume() }
        }
    }
}

private data class IrisGeometry(val offset: Offset, val radius: Float)
internal fun irisAlpha(position: Float) = (position * 12.5f).coerceIn(0f, 1f)

internal fun queueGlowStops(colors: PressColors): Array<Pair<Float, Color>> {
    val glow = if (colors.dark) mixPressColor(colors.paper, colors.ink, 0.38f)
        else mixPressColor(colors.paper, Color.White, 0.82f)
    return arrayOf(
        0f to glow, 0.88f to glow, 0.91f to glow.copy(alpha = 0.62f),
        0.945f to glow.copy(alpha = 0.30f), 0.975f to glow.copy(alpha = 0.09f), 1f to glow.copy(alpha = 0f),
    )
}

internal fun Modifier.queueHeaderDrag(state: QueueOverlayState, enabled: Boolean) =
    if (!enabled) this else pointerInput(state) {
        val travel = 520.dp.toPx()
        val slop = 8.dp.toPx()
        val horizontalSlop = 10.dp.toPx()
        val density = density
        val sampleTimes = LongArray(6)
        val samplePositions = FloatArray(sampleTimes.size)
        awaitEachGesture {
            val down = awaitFirstDown()
            sampleTimes[0] = down.uptimeMillis
            samplePositions[0] = 0f
            var latestSample = 0
            var sampleCount = 1
            var displacement = Offset.Zero
            var dragging = false
            try {
                while (true) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    if (change.isConsumed) break
                    if (!change.pressed) {
                        if (dragging) {
                            val earliestSample = (latestSample + sampleTimes.size + 1 - sampleCount) % sampleTimes.size
                            val elapsed = sampleTimes[latestSample] - sampleTimes[earliestSample]
                            val velocity = if (elapsed > 0L) {
                                (samplePositions[latestSample] - samplePositions[earliestSample]) * 1_000f / elapsed
                            } else 0f
                            state.release(displacement.y - slop, velocity, travel, density)
                            change.consume()
                        }
                        break
                    }
                    displacement += change.positionChange()
                    if (!dragging) {
                        if (abs(displacement.x) > horizontalSlop && abs(displacement.x) > abs(displacement.y)) break
                        if (displacement.y < slop) continue
                        dragging = state.beginDrag()
                        if (!dragging) break
                    }
                    latestSample = (latestSample + 1) % sampleTimes.size
                    sampleCount = (sampleCount + 1).coerceAtMost(sampleTimes.size)
                    sampleTimes[latestSample] = change.uptimeMillis
                    samplePositions[latestSample] = displacement.y
                    state.drag(displacement.y - slop, travel)
                    change.consume()
                }
            } finally {
                if (dragging) state.cancelDrag()
            }
        }
    }

internal val PaperFade get() = PressSpring.FadeEasing
internal fun entranceSpring(elapsed: Int) = PressSpring.CssEasing.transform(elapsed.toFloat() / PressSpring.CssDurationMillis)

internal fun Modifier.queueEntrance(state: QueueOverlayState, order: Int): Modifier = graphicsLayer {
    compositingStrategy = CompositingStrategy.ModulateAlpha
    val elapsed = (state.entranceMillis - order.coerceAtMost(14) * 26).coerceAtLeast(0)
    val leaving = PaperFade.transform(state.exitMillis / 120f)
    val opacity = PaperFade.transform((elapsed / 260f).coerceAtMost(1f))
    val spring = entranceSpring(elapsed)
    alpha = opacity * (1f - leaving)
    translationY = 10.dp.toPx() * (1f - spring * (1f - leaving))
}
