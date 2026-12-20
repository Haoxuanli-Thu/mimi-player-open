package app.mimi.player.field.scenes

import kotlin.math.*

/**
 * WhiteStrings: a suspended, asymmetric ebon harp on a midnight opera stage.
 * Far view shows receding ranks of work frames that slide with lane.
 * Near view shows five living track strings, positioned by d - spin so phase stays continuous.
 * Open view: neighbours recede, the selected tuning pin becomes a star, and the camera rises along the wire.
 */
internal class WhiteStrings : Study {
    private var lastT = -1.0
    private var lastPhase = 0.0
    private var vel = 0.0   // smoothed phase velocity (songs/s): bow and tremble while sliding
    private var late = 0.0  // lagged pulse: delayed light answer at the pin

    private val craft = HarpCraft()
    private val silver = M(0xcdd1da, metal = .71, rough = .27, emission = .082)
    private val pearl = M(0xeeeade, metal = .21, rough = .28, emission = .079)
    private val muted = M(0xc8ced9, metal = .21, rough = .35, emission = .095, unlit = .76, shadow = false)
    private val spark = M(0xffffff, emission = .96, unlit = .93, shadow = false)
    private val fanned = doubleArrayOf(-1.965, -1.965, -1.199, -1.884, -1.12, -.434, -.434)
    private var bowLag = .0
    private var tailLag = .0

    override fun draw(s: Stage) { s.render() }

    private fun t01(x: Double) = (x + 1.95) / 3.9

    private fun Stage.render() {
        val dt = if (lastT < 0.0) 0.0 else (time - lastT).coerceIn(0.0, 0.1)
        if (dt > 0.0) {
            val delta = phase - lastPhase
            val travel = delta - round(delta / count) * count
            vel += ((travel / dt).coerceIn(-16.0, 16.0) - vel) * min(1.0, dt * 7.0)
            bowLag += ((vel * .14).coerceIn(-.94, .94) - bowLag) * min(1.0, dt * 6.4)
            tailLag += (bowLag - tailLag) * min(1.0, dt * 3.75)
            late += (state.pulse - late) * min(1.0, dt * 2.4)
        }
        lastT = time
        lastPhase = phase
        val answer = (late * smooth(0.75, 0.1, state.pulse) * 1.7).coerceIn(0.0, 1.0)
        val f = smooth(0.0, 1.0, focus)
        val o = smooth(0.0, 1.0, open) * f
        val fv = smooth(0.35, 0.9, focus)

        backdrop(if (dark) 0x02040c else 0x0a1430, if (dark) 0x0b1836 else 0x1b2d58, 0.012)
        fog(0x060d22, 22.0, 62.0)
        light(V(-0.45, 0.85, 0.6), blend(0xf1efff, 0xffe2b4, answer), 1.0 + 0.45 * answer + 0.2 * o, 0.3)

        val hx = -spin * SP
        val ty = craft.neckY(hx) - .75
        val swoop = sin(PI * f)
        val drift = V(.0, .033 * sin(time * .4) * o, .0)
        val eye = mix(mix(V(1.64, 2.44, 20.56), V(2.68, .245, 10.31), f),
            V(hx + 1.30, ty - .865, 5.52), o) + V(.874 * swoop, .69 * swoop, .0) + drift
        val tgt = mix(mix(V(.0, .33, -.72), V(-.172, .334, .12), f),
            V(hx + .032, ty, craft.neckZ(hx) + .106), o)
        camera(eye, tgt, mix(46.0, 41.0, o), -.027 - .064 * f - .049 * o + .045 * swoop)

        // The concert stage is rendered around this camera by the ambient pass.

        val base = floor(lane + 0.5)
        val u = lane - base
        val n = max(1, games)
        for (k in -3..3) {
            val rel = k - u
            if (!hasWork(k) || abs(rel) > 3.3 || (k != 0 && f > 0.97)) continue
            val g = ((base.toInt() + k) % n + n) % n
            val ar = abs(rel)
            val foreground = smooth(.95, .0, ar)
            val part = smooth(.0, .67, f) * (1 - foreground)
            val pos = V(rel * (4.52 - .628 * ar - .181 * ar * ar) - .555 * ar + sign(rel) * part * 9.3,
                ar * 1.63 + .647 * ar * ar + rel * .23, -4.2 * ar - rel * rel * 1.22 - part * 13.0)
            val yaw = -rel * .207 + if (k == 0) .0 else .047 * sin(time * .23 + k * 1.3)
            val scale = mix(.716 + .037 * sin(g * 5.9), 1.0, foreground)
            group(pos, yaw = yaw, roll = .031 * sin(rel * 2.11), scale = scale) {
                val hero = k == 0
                val major = ar < 1.7
                craft.instrument(this, major, hero, if (hero) bowLag else .0, if (hero) tailLag else .0)
                if (f < .67) {
                    pickGame(V(.0, .85, .0), 1.83, g)
                    pickGame(V(-1.28, 1.81, .0), .99, g)
                }
                if (hero) strings(fv, o, answer) else chorus(g, major)
                val sign = if (hero) 1 - smooth(.221, .61, f) else 1.0
                if (sign > .018) craft.work(this, g, if (hero) 2.14 else 2.47, sign)
            }
        }
    }

    /** The whole work is strung in the distance. In the close view its outer
     * ranks draw together beyond the five accessible strings on the same harp. */
    private fun Stage.chorus(g: Int, major: Boolean) {
        val n = size(g).coerceAtMost(121)
        val mat = muted.copy(alpha = if (major) .742 else .586)
        for (i in 0 until n) {
            val x = ((i + .5) / n - .5) * 3.507
            val a = craft.foot(x)
            val b = craft.pin(x)
            filament(a, b, if (n > 75) .0086 else .0136, mat)
            if (major && (i % 4 == 0 || n <= 32)) {
                ellipsoid(b, .027, .035, .027, pearl)
                ellipsoid(a, .023, .022, .02, silver)
            }
        }
    }

    /** A distant cylindrical wire can flicker as each facet projects to
     * less than a pixel. Render its projected silhouette with reduced coverage
     * instead, preserving the total light of each length of real string. */
    private fun Stage.filament(a: V, b: V, width: Double, style: M) {
        val x = dir(V(1.0, .0, .0))
        val y = dir(V(.0, 1.0, .0))
        val z = dir(V(.0, .0, 1.0))
        val scale = x.length()
        val pixel = 2 * view.depth(pos((a + b) * .5)) / (view.h * view.proj[5] * scale)
        val normal = (view.towards cross dir(b - a)).norm()
        val right = V(normal dot x, normal dot y, normal dot z) / scale
        val diameter = max(width, pixel * 1.81)
        val edge = right * (diameter * .50)
        val alpha = style.alpha * (width / diameter).coerceIn(.428, 1.0)
        quad(a - edge, b - edge, b + edge, a + edge, style.copy(alpha = alpha))
    }

    private fun Stage.strings(fv: Double, o: Double, answer: Double) {
        val pulse = state.pulse
        val held = state.pressed
        val bow = (vel * .05).coerceIn(-.14, .14)
        val tremble = .012 * min(abs(vel), 2.0)
        val crowd = smooth(.0, .338, abs(spin))
        // Only the central five strings can be hit. The rest indicate density at a
        // bounded spacing, even when an entire library is in a single work.
        val visible=count.coerceAtMost(121)
        for (d in -(visible / 2) until visible - visible / 2) {
            val r = d - spin
            val distance = abs(r)
            val farX = r * 3.561 / visible
            val closeX = sign(r) * (SP * min(distance, 2.267) + .289 *
                ((distance - 2.267) / max(.01,visible * .5 - 2.267)).coerceIn(.0, 1.0))
            val x = mix(farX, closeX, fv)
            val w = smooth(2.497, 2.072, distance)
            val near = 1.0 - smooth(.0, .75, distance)
            val back = o * (1.0 - near)
            val foot = craft.foot(x)
            val pin = craft.pin(x)
            if (w < .014) {
                val width = mix(if (count > 75) .0042 else .0074, .0041, fv)
                val opacity = mix(.799, mix(.224, .103, smooth(28.0, 105.0, count.toDouble())), fv) * (1 - .88 * o)
                filament(foot, pin, 2.0 * width, muted.copy(alpha = opacity))
                if (fv < .8 || d % 4 == 0) {
                    val rr = mix(min(.028, 1.38 / count), .012, fv)
                    ellipsoid(pin, rr, rr * 1.174, rr, silver)
                    ellipsoid(foot, rr * .884, rr * .884, rr * .884, pearl)
                }
                continue
            }

            val hit = held == offset(d)
            val amp = (.085 * pulse * near + (if (hit) .05 else .0) + tremble) * w * fv
            val om = 8.0 + 5.0 * t01(x)
            val ph = time * om + offset(d) * 1.7
            fun at(s: Double): V {
                val e = sin(PI * s)
                val dx = amp * (e * sin(ph) + .3 * sin(TAU * s) * sin(ph * 2.03)) + bow * e * fv
                return mix(foot, pin, s) + V(dx, .0, -.346 * e * back)
            }
            val energy = (.3 + .45 * near * fv + 4.0 * amp + .25 * answer * near) * (1.0 - .6 * back) * w
            val wire = M(0xf7f2e6, .278, .264, mix(.78, 1.0, w) * (1 - .68 * back),
                emission = min(.921, energy), unlit = .29, shadow = false)
            val strand = muted.copy(alpha = (.57 + .26 * near) * w * fv * (1 - back))
            var prev = foot
            var lastPair = foot
            for (i in 1..SEG) {
                val u = i.toDouble() / SEG
                val p = at(u)
                rod(prev, p, mix(.0064, .008 + .0035 * near, fv), wire)
                if (fv > .011) {
                    val spread = .022 + .015 * near
                    val twin = p + V(spread * sin(PI * u), .0, -.016 * sin(TAU * u))
                    filament(lastPair, twin, .0063, strand)
                    lastPair = twin
                }
                prev = p
            }
            val head = craft.post(this, pin, foot, mix(min(.34, 9.0 / count), 1.0, fv) * w *
                (1 - .739 * back), near, -.31 * r + .04 * vel, o)
            if (fv > .49 && w > .45 && o < .49) {
                for (i in 0..10) pick(at(.029 + .094 * i), .217, offset(d))
            }
            if ((held < 0 && d == 0) || hit) {
                val a = smooth(.0, .065, pulse)
                if (a > .01) {
                    val sp = at(smooth(1.0, .375, pulse))
                    glow(sp, .161, 0xffecd3, .88 * a)
                    ellipsoid(sp, .014, .027, .014, spark)
                }
                val response = max(answer, smooth(.706, .414, pulse) * smooth(.0, .29, pulse))
                glow(head, .121 + .287 * o + .139 * response, 0xe6deff,
                    .094 * fv + .061 * o + .132 * response)
                val strength = (.78 * smooth(.216, .903, o) + .72 * response).coerceIn(.0, 1.0)
                if (strength > .01) lightPoint(head, strength, o)
            }
            val visibility = fv * w * (1 - smooth(.018, .298, back))
            if (visibility > .032) {
                val j = (floor(r).toInt() + 3).coerceIn(0, 5)
                val y = mix(fanned[j], fanned[j + 1], smooth(.0, 1.0, r - floor(r)))
                val heldUp = if (hit) .033 else .0
                val tx = mix(x, .644 * r + .079 * near + .014 * bowLag, smooth(.05, .674, fv))
                val ty = mix(foot.y - .824 + .079 * r - .403 * near, y, smooth(.08, .91, fv))
                val tz = .497 + .181 * near - .034 * distance
                val rest = V(tx, ty + heldUp + .013 * sin(time * 1.7 + d), tz)
                val bring = smooth(.192, .933, o) * near
                val tp = mix(rest, V(x + .144, craft.neckY(x) - 1.579, .876), bring)
                val width = mix((.586 + .116 * near) * (1.0 - .285 * crowd) * visibility, .502, bring)
                val origin = at(.528 * bring) + V(.0, .0, .063 * (1 - bring))
                if (bring > .035) {
                    cylinder(origin, .017 * bring, .083 * bring, silver)
                    ring(origin, .022 * bring, .005 * bring, pearl)
                }
                val roll = .051 + .043 * r + .019 * sin(time * 1.11 + .67 * r) + .034 * bowLag
                craft.label(this, tp, origin, width, offset(d), near, roll, visibility)
            }
        }
    }

    /** Cold diffraction from the metal pin, with a soft tapered foot on each ray. */
    private fun Stage.lightPoint(p: V, e: Double, o: Double) {
        val tilt = -.17 + .014 * sin(.73 * time)
        val flash = .88 + .12 * cos(time * 4.07)
        val reach = (.146 + .276 * o) * (.65 + .51 * e) * flash
        val source = p + V(.0, .0, .003)
        for (i in 0..3) {
            val a = i * PI / 2.0 + tilt
            val dir = V(sin(a), cos(a), .0) * (if (i % 2 == 0) reach else reach * .627)
            val side = V(cos(a), -sin(a), .0)
            val flare = spark.copy(alpha = e * .207, color = 0xc7caff)
            tri(source - side * .019, source + side * .019, source + dir * .45, flare)
            for (h in 0..11) {
                val u = h / 12.0
                val v = (h + 1) / 12.0
                val b = side * (.00124 + .011 * (1 - u).pow(5))
                val c = side * (.00124 + .011 * (1 - v).pow(5))
                val p0 = source + dir * u
                val p1 = source + dir * v
                quad(p0 - b, p0 + b, p1 + c, p1 - c,
                    spark.copy(alpha = e * smooth(1.0, .147, u)))
            }
        }
        glow(source, .072, 0xe6dcff, .482 * e)
        glow(source, .316, 0x8e92fa, .151 * e)
    }

    private companion object {
        const val SP = .657
        const val SEG = 19
    }
}
