package app.mimi.player.ui.queue

import android.os.Trace
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.TargetBasedAnimation
import androidx.compose.animation.core.VectorConverter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import app.mimi.player.ui.press.PressSpring
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private const val DragSpan = 0.7f
private const val CloseDistance = 0.45f
private const val CloseVelocity = 900f // dp/s, matching 0.9 CSS px/ms
private const val RevealThreshold = 0.7f
private const val EntranceDuration = PressSpring.CssDurationMillis + 14 * 26

@Composable
fun rememberQueueOverlayState(): QueueOverlayState {
    PreloadQueueIcons()
    val scope = rememberCoroutineScope()
    return remember(scope) { QueueOverlayState(scope) }
}

@Stable
class QueueOverlayState internal constructor(private val scope: CoroutineScope) {
    private enum class Phase { Closed, Opening, Open, Dragging, Closing }
    private class PendingOpen(val origin: Offset?)

    private var phase by mutableStateOf(Phase.Closed)
    private var pendingOpen by mutableStateOf<PendingOpen?>(null)
    var isPrepared by mutableStateOf(false)
        private set
    internal var originInWindow by mutableStateOf<Offset?>(null)
        private set
    internal var position by mutableFloatStateOf(0f)
        private set
    /** Read from the layer behind the iris to elide drawing while paper fills the viewport. */
    var coversViewport by mutableStateOf(false)
        private set
    internal var followsFinger by mutableStateOf(false)
        private set
    internal var entranceMillis by mutableIntStateOf(0)
        private set
    internal var exitMillis by mutableIntStateOf(120)
        private set
    private var velocity = 0f
    private var contentShowing = false
    private var motion: Job? = null
    private var entrance: Job? = null
    private var exit: Job? = null

    val isActive: Boolean get() = phase != Phase.Closed
    internal val handlesBack: Boolean get() = isActive || pendingOpen != null
    internal val isMoving get() = phase != Phase.Open && phase != Phase.Closed
    internal val acceptsInput by derivedStateOf {
        phase == Phase.Open || phase == Phase.Dragging || (phase == Phase.Opening && entranceMillis > 0)
    }
    private val reducedMotion get() = scope.coroutineContext[MotionDurationScale]?.scaleFactor == 0f

    /** The trigger center in window pixels. A null origin opens from bottom center. */
    fun open(originInWindow: Offset? = null) {
        if (phase != Phase.Closed && phase != Phase.Closing) return
        if (phase == Phase.Closed) {
            if (!isPrepared) {
                pendingOpen = PendingOpen(originInWindow)
                return
            }
            this.originInWindow = originInWindow?.takeIf { it.x.isFinite() && it.y.isFinite() }
            entranceMillis = 0
            exitMillis = 120
            exit?.cancel()
            contentShowing = false
        }
        move(opening = true)
    }

    fun close() {
        pendingOpen = null
        if (phase == Phase.Closed || phase == Phase.Closing) return
        move(opening = false)
    }

    internal fun markPrepared() {
        isPrepared = true
        val request = pendingOpen
        pendingOpen = null
        if (request != null) open(request.origin)
    }

    internal fun reset() {
        isPrepared = false
        pendingOpen = null
        motion?.cancel()
        entrance?.cancel()
        exit?.cancel()
        settle(opening = false)
    }

    internal fun beginDrag(): Boolean {
        if (phase != Phase.Open && phase != Phase.Opening) return false
        motion?.cancel()
        phase = Phase.Dragging
        velocity = 0f
        followsFinger = true
        coversViewport = false
        return true
    }

    internal fun drag(distance: Float, travel: Float) {
        if (phase != Phase.Dragging) return
        position = 1f - DragSpan * distance.coerceAtLeast(0f) / travel
    }

    internal fun release(distance: Float, pxPerSecond: Float, travel: Float, density: Float) {
        if (phase != Phase.Dragging) return
        val closes = distance > travel * CloseDistance || pxPerSecond > CloseVelocity * density
        move(opening = !closes, initialVelocity = -DragSpan * pxPerSecond / travel)
    }

    internal fun cancelDrag() {
        if (phase == Phase.Dragging) move(opening = true, initialVelocity = 0f)
    }

    private fun move(opening: Boolean, initialVelocity: Float = velocity) {
        motion?.cancel()
        phase = if (opening) Phase.Opening else Phase.Closing
        if (!opening) {
            coversViewport = false
            fadeContent()
        }
        if (reducedMotion || (!opening && position <= 0f)) {
            settle(opening)
            return
        }
        val tapNanos = System.nanoTime()
        val spring = TargetBasedAnimation(
            PressSpring.spec(visibilityThreshold = 0.0004f), Float.VectorConverter,
            position, if (opening) 1f else 0f, AnimationVector1D(initialVelocity),
        )
        motion = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val route = if (opening) "player-to-queue" else "queue-close"
            var frame = withFrameNanos { it }
            // A test clock has a different epoch. In both clocks the first displayed frame advances the spring.
            val firstElapsed = (frame - tapNanos).coerceIn(1_000_000L, 8_333_333L)
            val start = frame - firstElapsed
            queueTrace("mimi:$route:motion")
            while (true) {
                val scale = scope.coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
                if (scale == 0f) break
                val elapsed = ((frame - start).toDouble() / scale).toLong()
                val value = spring.getValueFromNanos(elapsed)
                position = value
                velocity = spring.getVelocityVectorFromNanos(elapsed).value
                if (opening) {
                    if (value >= RevealThreshold) revealContent(frame)
                    if (value >= 1f) coversViewport = true
                } else if (value <= 0f) {
                    break
                }
                if (elapsed >= spring.durationNanos) break
                frame = withFrameNanos { it }
            }
            settle(opening)
            if (opening) entrance?.join()
            queueTrace("mimi:$route:end")
        }
    }

    private fun settle(opening: Boolean) {
        position = if (opening) 1f else 0f
        velocity = 0f
        coversViewport = opening
        followsFinger = false
        phase = if (opening) Phase.Open else Phase.Closed
        if (opening) revealContent()
    }

    private fun revealContent(frameNanos: Long? = null) {
        if (contentShowing) return
        contentShowing = true
        exit?.cancel()
        val leaving = exitMillis
        if (entranceMillis == 0 || reducedMotion || leaving == 0) {
            exitMillis = 0
        } else {
            exit = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                frameMillis(leaving, frameNanos) { exitMillis = leaving - it }
            }
        }
        if (reducedMotion) {
            entranceMillis = EntranceDuration
        } else if (entranceMillis < EntranceDuration) {
            entrance = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                val initial = entranceMillis
                frameMillis(EntranceDuration - initial, frameNanos) { entranceMillis = initial + it }
            }
        }
    }

    private fun fadeContent() {
        contentShowing = false
        entrance?.cancel()
        if (exitMillis == 120) return
        exit?.cancel()
        exit = scope.launch {
            val initial = exitMillis
            frameMillis(120 - initial) { exitMillis = initial + it }
        }
    }
}

internal fun queueTrace(marker: String) {
    if (!Trace.isEnabled()) return
    Trace.beginSection(marker)
    Trace.endSection()
}

internal suspend fun frameMillis(duration: Int, startNanos: Long? = null, update: (Int) -> Unit) {
    val start = startNanos ?: withFrameNanos { it }
    var elapsed = 0
    while (elapsed < duration) {
        elapsed = withFrameNanos { ((it - start) / 1_000_000.0).roundToInt().coerceAtMost(duration) }
        update(elapsed)
    }
}
