package app.mimi.player.field.scenes

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/** Dependency-free numerical regression suite for [DialGesture]; runs on a plain JVM. */
class DialGestureTest {
    private val TAU = 2.0 * PI
    private val TOL = 0.08 // radians, multi-finger movement
    private val PX = 0.5   // pixels, raw span bookkeeping
    private val failures = ArrayList<String>()
    private var checks = 0
    private var trajectories = 0

    private class Dev(val name: String, val cx: Double, val cy: Double, val rx: Double, val ry: Double) {
        fun gesture() = DialGesture(cx, cy, rx, ry)
    }

    private val flat = Dev("flat", 636.0, 1300.0, 500.0, 500.0)
    private val oblique = Dev("oblique", 636.0, 1250.0, 520.0, 190.0)
    private val devices = listOf(flat, oblique)

    private fun expect(ok: Boolean, what: String) {
        checks++
        runCatching { check(ok) { what } }.onFailure { failures += it.message ?: what }
    }

    private fun on(d: Dev, t: Double, s: Double, p: DoubleArray, i: Int) {
        p[i] = d.cx + s * d.rx * cos(t)
        p[i + 1] = d.cy + s * d.ry * sin(t)
    }

    /** Two contacts opposed through the hub, sweeping [sw] while scaling radius from [s0] to [s1]. */
    private fun opposed(d: Dev, t0: Double, sw: Double, s0: Double = 1.0, s1: Double = s0): (Double, DoubleArray) -> Unit =
        { u, p ->
            val s = s0 + (s1 - s0) * u
            on(d, t0 + sw * u, s, p, 0)
            on(d, t0 + PI + sw * u, s, p, 2)
        }

    private fun frames(sweep: Double) = max(16, ceil(abs(sweep) / 0.05).toInt())
    private fun sep(p: DoubleArray, o: Int) = hypot(p[o + 2] - p[o], p[o + 3] - p[o + 1])
    private fun detent(turn: Double, step: Double = TAU / 5.0) = (turn / step).roundToInt()

    /** Feeds one trajectory, asserting reset on begin and that the first decided mode never changes. */
    private fun drive(
        label: String, g: DialGesture, n: Int, canTurn: Boolean, seed: Int, jitter: Double,
        frame: (Double, DoubleArray) -> Unit,
    ): DoubleArray {
        trajectories++
        val rnd = Random(seed)
        val p = DoubleArray(4)
        frame(0.0, p)
        val first = p.copyOf()
        g.begin(p[0], p[1], p[2], p[3], canTurn)
        expect(g.mode == DialGesture.Mode.PENDING && abs(g.turn) < 1e-9 && abs(g.span) < 1e-9, "$label: begin resets state")
        var locked: DialGesture.Mode? = null
        for (i in 1..n) {
            frame(i.toDouble() / n.toDouble(), p)
            for (k in 0 until 4) p[k] += (rnd.nextDouble() * 2.0 - 1.0) * jitter
            val m = g.update(p[0], p[1], p[2], p[3])
            expect(m == g.mode, "$label: update() result mirrors .mode at frame $i")
            val held = locked
            if (held == null) {
                if (m != DialGesture.Mode.PENDING) locked = m
            } else if (m != held) {
                expect(false, "$label: $held lock broke at frame $i -> $m")
                break
            }
        }
        return first + p
    }

    private fun turned(label: String, g: DialGesture, want: Double) {
        expect(g.mayTurn, "$label: contacts may turn")
        expect(g.mode == DialGesture.Mode.TURN, "$label: expected TURN, got ${g.mode}")
        expect(abs(g.turn - want) < TOL, "$label: turn %.4f vs %.4f".format(g.turn, want))
    }

    private fun pinched(label: String, g: DialGesture, r: DoubleArray) {
        val want = sep(r, 4) - sep(r, 0)
        expect(g.mode == DialGesture.Mode.PINCH, "$label: expected PINCH, got ${g.mode}")
        expect(abs(g.span - want) < PX, "$label: span %.3f vs raw %.3f".format(g.span, want))
    }

    @org.junit.Test
    fun dialAndPinchTrajectories() {
        var seed = 7001
        // Opposed rim contacts through ±π, both directions, incl. full and double revolutions.
        // Endpoints sit on multiples of π/2, where screen and plate angles agree on oblique devices.
        val sweeps = doubleArrayOf(0.5 * PI, -1.5 * PI, 2.0 * PI, -2.0 * PI, 2.5 * PI, -4.0 * PI)
        for (d in devices) for (t0 in doubleArrayOf(0.0, 0.5 * PI)) for (sw in sweeps) {
            val label = "opposed ${d.name} t0=%.2f sweep=%.2f".format(t0, sw)
            val g = d.gesture()
            drive(label, g, frames(sw), true, seed++, 1.5, opposed(d, t0, sw))
            turned(label, g, sw)
            expect(detent(g.turn) == detent(sw), "$label: TAU/5 detent ${detent(g.turn)} != ${detent(sw)}")
        }
        // Pivot finger resting near the exact hub, other finger sweeping the rim.
        for (d in devices) for (sw in doubleArrayOf(PI, -2.0 * PI, 1.5 * PI)) {
            val label = "pivot ${d.name} sweep=%.2f".format(sw)
            val g = d.gesture()
            drive(label, g, frames(sw), true, seed++, 1.0) { u, p ->
                p[0] = d.cx + 4.0
                p[1] = d.cy - 3.0
                on(d, 0.5 * PI + sw * u, 1.0, p, 2)
            }
            turned(label, g, sw)
        }
        // Same-side arcs crossing the ±π seam on a flat plate.
        for ((t0, sw) in listOf(2.5 to 1.2, -2.2 to -1.3, 2.9 to -0.9)) {
            val label = "same-side t0=$t0 sweep=$sw"
            val g = flat.gesture()
            drive(label, g, frames(sw), true, seed++, 1.0) { u, p ->
                on(flat, t0 + sw * u, 1.0, p, 0)
                on(flat, t0 + 0.7 + sw * u, 1.0, p, 2)
            }
            turned(label, g, sw)
        }
        // Resting fingers with limited jitter must not commit.
        for (d in devices) {
            val label = "jitter ${d.name}"
            val g = d.gesture()
            drive(label, g, 40, true, seed++, 1.5, opposed(d, 0.3, 0.0))
            expect(g.mode == DialGesture.Mode.PENDING, "$label: stays PENDING, got ${g.mode}")
            expect(abs(g.turn) < TOL, "$label: no drift, turn ${g.turn}")
        }
        // Symmetric radial pinch on the dial, spreading and closing.
        for (d in devices) for ((s0, s1) in listOf(0.3 to 0.9, 0.9 to 0.35)) {
            val label = "pinch-on ${d.name} $s0->$s1"
            val g = d.gesture()
            pinched(label, g, drive(label, g, 48, true, seed++, 0.8, opposed(d, 0.6, 0.0, s0, s1)))
        }
        // Symmetric pinch entirely below the dial.
        for (d in devices) for ((h0, h1) in listOf(120.0 to 360.0, 380.0 to 140.0)) {
            val label = "pinch-off ${d.name} $h0->$h1"
            val g = d.gesture()
            val r = drive(label, g, 48, true, seed++, 0.8) { u, p ->
                val h = h0 + (h1 - h0) * u
                p[0] = d.cx - h; p[1] = 2150.0; p[2] = d.cx + h; p[3] = 2150.0
            }
            expect(!g.mayTurn, "$label: off-dial contacts cannot turn")
            pinched(label, g, r)
        }
        // Handoffs: committed turn ignores later radial spread; committed pinch ignores later rotation.
        for (d in devices) {
            val a = "turn->spread ${d.name}"
            val g = d.gesture()
            drive(a, g, 90, true, seed++, 1.0) { u, p ->
                if (u < 0.6) opposed(d, 0.0, 0.5 * PI)(u / 0.6, p)
                else opposed(d, 0.5 * PI, 0.0, 1.0, 1.5)((u - 0.6) / 0.4, p)
            }
            turned(a, g, 0.5 * PI)
            val b = "pinch->rotate ${d.name}"
            val h = d.gesture()
            val r = drive(b, h, 90, true, seed++, 1.0) { u, p ->
                if (u < 0.5) opposed(d, 0.0, 0.0, 0.3, 0.8)(u / 0.5, p)
                else opposed(d, 0.0, 0.5 * PI, 0.8)((u - 0.5) / 0.5, p)
            }
            pinched(b, h, r)
        }
        // Far view: turning disabled even for a perfect rim rotation.
        for (d in devices) {
            val label = "far-view ${d.name}"
            val g = d.gesture()
            drive(label, g, frames(PI), false, seed++, 1.0, opposed(d, 0.0, PI))
            expect(!g.mayTurn, "$label: mayTurn false")
            expect(g.mode != DialGesture.Mode.TURN, "$label: never TURN")
        }
        // Repeated begin on one instance: no carry-over of lock, turn, span or permission.
        val g = flat.gesture()
        drive("reuse#1", g, frames(TAU), true, seed++, 1.0, opposed(flat, 0.0, TAU))
        turned("reuse#1", g, TAU)
        pinched("reuse#2", g, drive("reuse#2", g, 48, true, seed++, 0.8, opposed(flat, 1.1, 0.0, 0.4, 0.9)))
        drive("reuse#3", g, frames(0.5 * PI), true, seed++, 1.0, opposed(flat, 0.5 * PI, -0.5 * PI))
        turned("reuse#3", g, -0.5 * PI)
        drive("reuse#4", g, frames(PI), false, seed++, 1.0, opposed(flat, 0.0, PI))
        expect(!g.mayTurn && g.mode != DialGesture.Mode.TURN, "reuse#4: far view honoured after reuse")

        println("DialSpec: $trajectories trajectories, $checks checks, ${failures.size} failures")
        failures.forEach { println("  FAIL $it") }
        check(failures.isEmpty()) { "${failures.size} DialSpec failure(s)" }
    }
}
