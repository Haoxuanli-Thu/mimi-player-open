package app.mimi.player.field.scenes

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Two-finger classifier for a projected elliptical turntable: old-telephone dialing versus pinch.
 *
 * Contacts are un-projected into unit-disk space, u = (x - cx) / rx and v = (y - cy) / ry.
 * Angles and distances therefore describe the real turntable, not the foreshortened ellipse.
 *
 * Each pointer is tracked on its own. The caller keeps the pointer order stable. A pointer's
 * angle is unwrapped on every update, so crossing ±π, or the fingers crossing each other, never
 * makes the dial jump. Contacts near the hub have no usable angle. Their contribution fades in
 * smoothly with radius, so a centre anchor plus a rim finger dials cleanly.
 *
 * Coordinates are display pixels with y pointing down.
 * [turn] is in radians, clockwise positive, and is non-zero only while [mode] is TURN. It
 * includes the dead-zone travel, so the dial catches up with the finger when the mode locks.
 * [span] is the raw change in screen distance between the fingers and is always kept current.
 */
internal class DialGesture(cx: Double, cy: Double, rx: Double, ry: Double) {

    enum class Mode { PENDING, TURN, PINCH }

    private val ox = cx
    private val oy = cy
    private val ax = rx.coerceAtLeast(1.0)
    private val ay = ry.coerceAtLeast(1.0)
    private val slopPx = ax * SLOP
    private val evidence = SLOP * EVIDENCE

    var mode: Mode = Mode.PENDING
        private set
    var turn: Double = 0.0
        private set
    var span: Double = 0.0
        private set
    var mayTurn: Boolean = false
        private set

    private val first = Contact()
    private val second = Contact()
    private var screenDist0 = 0.0
    private var diskDist0 = 0.0

    fun begin(x1: Double, y1: Double, x2: Double, y2: Double, canTurn: Boolean) {
        first.reset(x1, y1)
        second.reset(x2, y2)
        screenDist0 = hypot(x1 - x2, y1 - y2)
        diskDist0 = diskDist(x1, y1, x2, y2)
        mode = Mode.PENDING
        turn = 0.0
        span = 0.0
        mayTurn = canTurn && first.r <= RIM && second.r <= RIM && max(first.r, second.r) > HUB_OUT
    }

    fun update(x1: Double, y1: Double, x2: Double, y2: Double): Mode {
        if (!(x1 + y1 + x2 + y2).isFinite()) return mode
        first.track(x1, y1)
        second.track(x2, y2)
        span = hypot(x1 - x2, y1 - y2) - screenDist0
        if (mode == Mode.PENDING) mode = classify(x1, y1, x2, y2)
        turn = if (mode == Mode.TURN) blend(first.acc, second.acc) else 0.0
        return mode
    }

    /** Dead zone first, then intent ratios. An opening spread needs stronger arc evidence. */
    private fun classify(x1: Double, y1: Double, x2: Double, y2: Double): Mode {
        val moved = max(first.travel(x1, y1), second.travel(x2, y2))
        if (moved < slopPx) return Mode.PENDING
        if (!mayTurn) return Mode.PINCH
        val dist = diskDist(x1, y1, x2, y2)
        val opening = dist > diskDist0
        val arc = abs(blend(first.arc(), second.arc()))
        val radial = abs(dist - diskDist0)
        val turnRatio = if (opening) OPEN_RATIO else CLOSE_RATIO
        return when {
            arc >= evidence && arc >= radial * turnRatio -> Mode.TURN
            radial >= evidence && radial >= arc * PINCH_RATIO -> Mode.PINCH
            moved < slopPx * FORCE -> Mode.PENDING
            arc >= evidence && arc >= radial && !opening -> Mode.TURN
            else -> Mode.PINCH
        }
    }

    private fun diskDist(x1: Double, y1: Double, x2: Double, y2: Double): Double =
        hypot((x1 - x2) / ax, (y1 - y2) / ay)

    /**
     * Combines the two contacts' motion, weighting each by its own magnitude.
     * - Equal and aligned motion returns the shared value.
     * - A stationary partner contributes nothing.
     * - Opposing motion cancels.
     * The result is continuous in both inputs.
     */
    private fun blend(a: Double, b: Double): Double {
        val weight = abs(a) + abs(b)
        return if (weight < 1.0e-9) 0.0 else (a * abs(a) + b * abs(b)) / weight
    }

    private fun wrap(delta: Double): Double = when {
        delta > PI -> delta - TAU
        delta < -PI -> delta + TAU
        else -> delta
    }

    private inner class Contact {
        var r = 0.0
            private set
        var acc = 0.0
            private set
        private var sx = 0.0
        private var sy = 0.0
        private var last = 0.0

        fun reset(x: Double, y: Double) {
            sx = x
            sy = y
            acc = 0.0
            last = locate(x, y)
        }

        fun track(x: Double, y: Double) {
            val angle = locate(x, y)
            val hubWeight = ((r - HUB_IN) / (HUB_OUT - HUB_IN)).coerceIn(0.0, 1.0)
            acc += hubWeight * wrap(angle - last).coerceIn(-MAX_STEP, MAX_STEP)
            last = angle
        }

        fun travel(x: Double, y: Double): Double = hypot(x - sx, y - sy)

        fun arc(): Double = acc * min(r, 1.0)

        private fun locate(x: Double, y: Double): Double {
            val u = (x - ox) / ax
            val v = (y - oy) / ay
            r = hypot(u, v)
            return atan2(v, u)
        }
    }

    private companion object {
        const val TAU = 2.0 * PI
        const val SLOP = 0.045          // dead zone, as a fraction of rx in screen pixels
        const val EVIDENCE = 0.6        // minimum evidence, as a fraction of the slop, disk units
        const val FORCE = 3.0           // forced decision once travel reaches this many slops
        const val HUB_IN = 0.10         // below this radius a contact's angle is ignored
        const val HUB_OUT = 0.26        // at or above this radius the angle has full weight
        const val RIM = 1.12            // tolerance beyond the rim that still counts as "on disk"
        const val MAX_STEP = 0.6        // maximum radians a contact may add per update (glitch clamp)
        const val OPEN_RATIO = 1.35     // arc vs radial needed for TURN while fingers spread
        const val CLOSE_RATIO = 1.1     // arc vs radial needed for TURN while fingers close
        const val PINCH_RATIO = 1.6     // radial vs arc needed for PINCH
    }
}
