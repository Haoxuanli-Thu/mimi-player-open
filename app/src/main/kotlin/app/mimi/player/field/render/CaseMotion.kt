package app.mimi.player.field.render

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil

/**
 * One spring per property of the jewel-case trip: pick up, face me, open, play.
 * Response is the undamped period in seconds; damping is the ratio. A command only moves targets, at the
 * per-phase offsets below, so a reverse, an interruption or a handover always keeps the current velocity.
 * Constants match the O1 reference prototype (MIMI-3.1.0-CD盒开启.html) one for one.
 */
internal enum class CasePhase(val response: Double, val damping: Double, val openAt: Double, val closeAt: Double, val directAt: Double) {
    Lift(.30, .80, 0.0, .56, 0.0),
    Retreat(.50, 1.0, 0.0, .56, 0.0),
    Turn(.48, .86, .05, .46, 0.0),
    Lid(.42, .68, .32, .36, 0.0),
    Shift(.44, .92, .32, .36, 0.0),
    Raised(.32, .72, .46, .18, .04),
    Spin(.80, 1.0, .46, .04, 0.0),
    Flight(.50, .86, .62, 0.0, .10),
    Sleeve(.52, .86, .60, .02, .10),
    Recede(.46, 1.0, .66, .04, .10),
    Reveal(.34, 1.0, .68, .10, .06),
    Chrome(.42, .86, .76, 0.0, .16),
}

private val PHASES = CasePhase.entries.toTypedArray()

internal class CaseMotion(direct: Boolean = false, private val reduced: Boolean = false, delay: Float = 0f) {
    private val n = PHASES.size
    private val x = DoubleArray(n)
    private val v = DoubleArray(n)
    private val goal = DoubleArray(n)
    private val k = DoubleArray(n)
    private val c = DoubleArray(n)
    private val at = DoubleArray(n)      // pending target switch time, NaN when none
    private val next = DoubleArray(n)
    private var clock = 0.0

    var closing = false
        private set
    /** True from the frame the latch released. Play and the Tick haptic belong to that frame only. */
    var committed = false
        private set

    init {
        for (i in 0 until n) {
            val p = PHASES[i]
            val r = if (reduced && p >= CasePhase.Reveal) REDUCED_RESPONSE else p.response
            val d = if (reduced && p >= CasePhase.Reveal) 1.0 else p.damping
            val w = 2 * PI / r
            k[i] = w * w
            c[i] = 2 * d * w
        }
        plan(if (direct) Plan.Direct else Plan.Open, 1.0, 1.0, delay.toDouble())
    }

    val lift get() = x[CasePhase.Lift.ordinal].toFloat()
    val retreat get() = x[CasePhase.Retreat.ordinal].toFloat()
    val turn get() = x[CasePhase.Turn.ordinal].toFloat()
    val lid get() = x[CasePhase.Lid.ordinal].toFloat()
    val lidDegrees get() = lid * LID_DEGREES
    val shift get() = x[CasePhase.Shift.ordinal].toFloat()
    val raised get() = x[CasePhase.Raised.ordinal].toFloat()
    /** Fraction of the player's turntable rate. */
    val spin get() = x[CasePhase.Spin.ordinal].toFloat()
    // Ease the final sub-percent onto the measured quad. The first reverse frame
    // remains on the player, and neither surface changes opacity during the swap.
    private fun arrival(phase: CasePhase): Float {
        val value = x[phase.ordinal].toFloat()
        val t = ((value - .97f) / .022f).coerceIn(0f, 1f)
        return value + (1f - value) * t * t * (3f - 2f * t)
    }
    val flight get() = arrival(CasePhase.Flight)
    val reveal get() = x[CasePhase.Reveal.ordinal].toFloat().coerceIn(0f, 1f)
    val chrome get() = x[CasePhase.Chrome.ordinal].toFloat()
    val sleeve get() = arrival(CasePhase.Sleeve)
    val recede get() = x[CasePhase.Recede.ordinal].toFloat()
    val seatPress get() = (CaseMaterial.DISC_LIFT * raised).coerceIn(-.004f, 0f)

    // Exactly one painter owns both opaque elements, in either direction.
    val landing get() = if (flight >= .999f && sleeve >= .999f) 1f else 0f

    /** The disc is on its way to the player: taps on other cases are ignored. */
    val flying get() = !closing && goal[CasePhase.Flight.ordinal] > 0.0
    val settled: Boolean get() {
        for (i in 0 until n) {
            if (!at[i].isNaN()) return false
            // Spin is a turntable rate, not a pose: the player keeps turning the disc, so landing never waits for it.
            if (i != CasePhase.Spin.ordinal && (abs(x[i] - goal[i]) > SETTLE_X || abs(v[i]) > SETTLE_V)) return false
        }
        return true
    }
    val opened get() = !closing && settled
    val closed get() = closing && settled

    /** Back, or the first half of a handover (old case at HANDOVER_SCALE of the return offsets). */
    fun reverse(handover: Boolean = false) {
        if (closing) return
        closing = true
        plan(Plan.Close, 0.0, if (handover) HANDOVER_SCALE else 1.0, 0.0)
    }

    /** The same case tapped again on its way back. */
    fun reopen() {
        if (!closing) return
        closing = false
        plan(Plan.Open, 1.0, 1.0, 0.0)
    }

    /** Returns true exactly once: the frame the lid passes the latch. Deterministic at any refresh rate. */
    fun advance(seconds: Float, discReady: Boolean = true): Boolean {
        if (seconds <= 0f) return false
        val steps = ceil(seconds / SUBSTEP - 1e-6).toInt().coerceAtLeast(1)
        val h = seconds.toDouble() / steps
        var play = false
        repeat(steps) {
            clock += h
            // Waiting for the disc: once the first disc stage is due, hold all of them together, keeping their stagger.
            var hold = false
            if (!discReady && !closing) for (i in 0 until n) if (PHASES[i] >= CasePhase.Lid && !at[i].isNaN() && at[i] <= clock + 1e-9) hold = true
            for (i in 0 until n) {
                if (hold && PHASES[i] >= CasePhase.Lid && !at[i].isNaN()) at[i] += h
                val due = at[i]
                if (due.isNaN() || due > clock + 1e-9) continue
                at[i] = Double.NaN
                goal[i] = next[i]
                if (reduced && PHASES[i] < CasePhase.Reveal) { x[i] = goal[i]; v[i] = 0.0 }
            }
            for (i in 0 until n) {
                v[i] += (-k[i] * (x[i] - goal[i]) - c[i] * v[i]) * h
                x[i] += v[i] * h
                if (PHASES[i] == CasePhase.Lid && abs(x[i] - goal[i]) < SETTLE_X && abs(v[i]) < SETTLE_V) {
                    x[i] = goal[i]
                    v[i] = 0.0
                }
                if (x[i] < 0.0 && (PHASES[i] == CasePhase.Lift || PHASES[i] == CasePhase.Lid)) {
                    x[i] = 0.0
                    if (v[i] < 0.0) v[i] = if (PHASES[i] == CasePhase.Lid) -v[i] * .25 else 0.0
                }
            }
            if (!closing && !committed && (x[CasePhase.Lid.ordinal] >= COMMIT_LID ||
                    reduced && x[CasePhase.Flight.ordinal] > 0.0)) {
                committed = true
                play = true
            }
        }
        return play
    }

    private enum class Plan { Open, Close, Direct }

    private fun plan(plan: Plan, target: Double, scale: Double, delay: Double) {
        for (i in 0 until n) {
            val p = PHASES[i]
            val offset = when (plan) { Plan.Open -> p.openAt; Plan.Close -> p.closeAt; Plan.Direct -> p.directAt }
            var due = clock + delay + offset * scale
            if (reduced && p < CasePhase.Reveal) {
                if (target > 0 && p <= CasePhase.Shift) { at[i] = Double.NaN; continue }
                // Spatial values jump; on the way back they wait until the page has faded out.
                due = clock + if (target > 0) 0.0 else CasePhase.Reveal.closeAt * scale + REDUCED_RESPONSE * 1.2
            } else if (reduced && target > 0) {
                due = clock + delay + if (p == CasePhase.Chrome) REDUCED_CHROME_LAG else 0.0
            }
            at[i] = due
            next[i] = target
        }
    }

    companion object {
        const val LID_DEGREES = 135f
        /** Lid fraction where the latch releases (13.2°): Play plus PressHaptic.Tick. */
        const val COMMIT_LID = 13.2 / LID_DEGREES
        const val HANDOVER_SCALE = .5
        /** The new case starts this long after the old one turns back. */
        const val HANDOVER_DELAY = .06f
        const val REDUCED_RESPONSE = .24
        const val REDUCED_CHROME_LAG = .05
        const val SUBSTEP = .001
        private const val SETTLE_X = 5e-4
        private const val SETTLE_V = 5e-3

        /** The opening as it stands this many seconds after the tap. For warm-up and captures. */
        fun sampled(seconds: Float) = CaseMotion().also { it.advance(seconds) }
    }
}
