package app.mimi.player.ui.player

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import app.mimi.player.ui.press.PressSpring
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

internal data class SpinReadout(val elapsedSeconds: Long, val deltaSeconds: Long)

@Stable
internal class PlayerStageState(val origin: PlayerFlightOrigin?, private val hidden: Boolean = false) {
    private var previousFrame = 0L
    private var px = 0f
    private var py = 0f
    private var vx = 0f
    private var vy = 0f
    private var touchTarget: Offset? = null
    private var spinAngle = origin?.discAngleDegrees ?: 0f
    private var spinGrab: Float? = null
    private var spinStartMs = 0L
    private var calm = 0f
    private var openingStarted = 0L
    var flightMotionMarked: Boolean = origin?.motionAlreadyMarked ?: true
    var flightEndMarked = false
    private val coverSpring = PlayerSpring()
    private val discSpring = PlayerSpring()
    private val sleeveSpring = PlayerSpring(target = 0.0, precision = .05)
    private var sleeveHeld = false
    private var flightFrameBefore = 0L
    private var revealStarted = Long.MIN_VALUE
    private val revealDisc = !hidden && origin != null && origin.discBoundsPx == null
    private var revealComplete = !revealDisc
    var revealProgress by mutableFloatStateOf(if (revealDisc) 0f else 1f)
        private set
    var revealAlpha by mutableFloatStateOf(if (revealDisc) 0f else 1f)
        private set
    val revealingDisc: Boolean get() = !revealComplete
    var sourceLeft = false
        private set
    val hasStartedFlight: Boolean get() = openingStarted != 0L
    var hasLaidOut = false
    var stageBounds by mutableStateOf(Rect.Zero)
    var geometry by mutableStateOf<PlayerStageGeometry?>(null)
        private set
    var flying by mutableStateOf(origin?.coverBoundsPx?.let { it.width > 0 && it.height > 0 } == true)
        private set
    private var skippedFlight = origin != null && !flying
    var coverProgress by mutableFloatStateOf(if (flying) 0f else 1f)
        private set
    var discProgress by mutableFloatStateOf(if (flying) 0f else 1f)
        private set
    var pitch by mutableFloatStateOf(0f)
        private set
    var yaw by mutableFloatStateOf(0f)
        private set
    var land by mutableFloatStateOf(0f)
        private set
    var waitAngle by mutableFloatStateOf(Float.NaN)
        private set
    var angle by mutableFloatStateOf(spinAngle)
        private set
    var sleeveOffset by mutableFloatStateOf(0f)
        private set
    var spinReadoutVisible by mutableStateOf(false)
        private set
    var spinReadout by mutableStateOf(SpinReadout(0L, 0L))
        private set
    var spinAtEdge = false
        private set

    fun rememberGeometry(roomPx: Int, widthPx: Int, density: Float) {
        if (roomPx > 0 && widthPx > 0) {
            val room = roomPx / density
            val width = widthPx / density
            geometry = if (hidden) hiddenStageGeometry(room, width) else playerStageGeometry(room, width)
        }
    }

    fun onFrame(frameNanos: Long, playing: Boolean, reduced: Boolean, waiting: Boolean = false, spin: Float = 1f): Boolean {
        waitAngle = if (!waiting) Float.NaN else if (reduced) -140f else (frameNanos % 1_000_000_000L) * 3.6e-7f
        val dt = if (previousFrame == 0L) 0f else ((frameNanos - previousFrame) / 1e9f).coerceIn(0f, .1f)
        previousFrame = frameNanos
        if (skippedFlight) {
            skippedFlight = false
            return true
        }
        if (flying) {
            if (stageBounds.width <= 0 || !hasLaidOut) return false
            if (openingStarted == 0L) {
                val sinceTakeoff = (frameNanos - (origin?.takeoffNanos ?: frameNanos)).coerceIn(0, 8_333_333L)
                openingStarted = frameNanos - sinceTakeoff
                flightFrameBefore = openingStarted
            }
            val flyDisc = origin?.discBoundsPx != null
            if (!reduced) {
                coverSpring.advance((frameNanos - flightFrameBefore) / 1e9)
                if (flyDisc) {
                    val discStart = openingStarted + DISC_FLIGHT_DELAY_MS * 1_000_000L
                    discSpring.advance((frameNanos - maxOf(discStart, flightFrameBefore)) / 1e9)
                }
                flightFrameBefore = frameNanos
                coverProgress = coverSpring.progress
                discProgress = discSpring.progress
                if (!coverSpring.isSettled || (flyDisc && !discSpring.isSettled)) return false
            }
            coverProgress = 1f
            discProgress = 1f
            flying = false
            if (revealDisc && !reduced) {
                revealStarted = frameNanos
            } else {
                revealProgress = 1f
                revealAlpha = 1f
                revealComplete = true
            }
            return true
        }
        updateReveal(frameNanos, reduced)
        if (!sleeveHeld && !sleeveSpring.isSettled) {
            if (reduced) sleeveSpring.release(0f, 0f) else sleeveSpring.advance(dt.toDouble())
            sleeveOffset = sleeveSpring.progress
        }
        if (!reduced && playing && spinGrab == null) {
            spinAngle = (spinAngle + 60f * dt * spin) % 360f
            angle = spinAngle
        }
        land = if (reduced) 1f else (land + dt / .34f).coerceAtMost(1f)
        val touch = touchTarget
        calm = (calm + dt * if (touch == null && playing && !reduced) .8f else -4f).coerceIn(0f, 1f)
        val t = frameNanos / 1e9
        val sway = if (reduced) 0f else calm
        val targetX = touch?.x ?: (-10f + 1.4f * sway * sin(t * (2 * PI / 11.5) + 1.3).toFloat())
        val targetY = touch?.y ?: (-18f + 2f * sway * sin(t * (2 * PI / 8.6)).toFloat())
        val k = if (touch == null) 120f else 360f
        val c = if (touch != null) 30f else if (reduced) 2f * sqrt(120f) else 11f
        val steps = ceil(dt * 240f).toInt().coerceAtLeast(1)
        val step = dt / steps
        repeat(steps) {
            vx += (k * (targetX - px) - c * vx) * step
            vy += (k * (targetY - py) - c * vy) * step
            px += vx * step
            py += vy * step
        }
        if (abs(px - pitch) > .001f) pitch = px
        if (abs(py - yaw) > .001f) yaw = py
        return false
    }

    fun pause() {
        previousFrame = 0L
    }

    fun flattenForCollapse() {
        px = 0f
        py = 0f
        vx = 0f
        vy = 0f
        pitch = 0f
        yaw = 0f
        land = 0f
        pause()
    }

    private fun updateReveal(frameNanos: Long, reduced: Boolean) {
        if (!revealingDisc) return
        if (revealStarted == Long.MIN_VALUE) revealStarted = frameNanos + 80_000_000L
        val elapsed = ((frameNanos - revealStarted) / 1_000_000f).coerceAtLeast(0f)
        val move = if (reduced) 1f else (elapsed / PressSpring.CssDurationMillis).coerceAtMost(1f)
        val fade = if (reduced) 1f else (elapsed / 178f).coerceAtMost(1f)
        revealProgress = PressSpring.CssEasing.transform(move)
        revealAlpha = PressSpring.FadeEasing.transform(fade)
        if (move == 1f) revealComplete = true
    }

    fun leaveSource(): Boolean {
        if (sourceLeft || coverProgress <= .08f) return false
        sourceLeft = true
        return true
    }

    fun tilt(deltaDp: Offset) {
        touchTarget = Offset(-10f - 22f * tanh(deltaDp.y / 95f), -18f + 22f * tanh(deltaDp.x / 95f))
    }

    fun holdSleeve(): Float {
        sleeveHeld = true
        return sleeveOffset
    }

    fun dragSleeve(origin: Float, dx: Float) {
        sleeveOffset = origin + dx * .45f
    }

    fun releaseSleeve(velocity: Float) {
        sleeveHeld = false
        sleeveSpring.release(sleeveOffset, velocity * .45f)
    }

    fun settleTilt(tapped: Boolean) {
        touchTarget = null
        if (tapped) {
            vx += 18f
            vy -= 46f
        }
    }

    fun beginSpin(point: Offset, positionMs: Long) {
        spinGrab = atan2(point.y, point.x)
        spinStartMs = positionMs
        spinAtEdge = false
    }

    fun spin(point: Offset, position: Double, duration: Long): Double {
        val current = atan2(point.y, point.x)
        val previous = spinGrab ?: return position
        spinGrab = current
        var delta = (current - previous) * (180f / PI.toFloat())
        if (delta > 180f) delta -= 360f
        else if (delta < -180f) delta += 360f
        val desired = position + delta / 360.0 * 30_000
        val target = desired.coerceIn(0.0, (duration - 1L).coerceAtLeast(0L).toDouble())
        spinAtEdge = target != desired
        spinAngle += ((target - position) * 360.0 / 30_000).toFloat()
        angle = spinAngle
        spinReadout = SpinReadout((target / 1000).roundToLong(), ((target - spinStartMs) / 1000).roundToLong())
        spinReadoutVisible = true
        return target
    }

    fun releaseSpin() {
        spinGrab = null
        spinReadoutVisible = false
    }

    fun sleeveBounds(density: Float): Rect {
        val box = geometry ?: return Rect.Zero
        return Rect(
            stageBounds.left + box.sleeveLeft * density,
            stageBounds.top + box.sleeveTop * density,
            stageBounds.left + (box.sleeveLeft + box.sleeveSize) * density,
            stageBounds.top + (box.sleeveTop + box.sleeveSize) * density,
        )
    }

    fun discBounds(density: Float): Rect {
        val box = geometry ?: return Rect.Zero
        val sleeve = sleeveBounds(density)
        val distance = 1100f / (1100f + box.depth + 3f)
        val left = stageBounds.left + box.discLeft * density
        val top = stageBounds.top + box.discTop * density
        val side = box.discSize * density * distance
        val x = sleeve.center.x + (left - sleeve.center.x) * distance
        val y = sleeve.center.y + (top - sleeve.center.y) * distance
        return Rect(x, y, x + side, y + side)
    }
}

internal fun flightBounds(from: Rect, to: Rect, progress: Float, origin: Offset): Rect = Rect(
    from.left + (to.left - from.left) * progress - origin.x,
    from.top + (to.top - from.top) * progress - origin.y,
    from.right + (to.right - from.right) * progress - origin.x,
    from.bottom + (to.bottom - from.bottom) * progress - origin.y,
)
