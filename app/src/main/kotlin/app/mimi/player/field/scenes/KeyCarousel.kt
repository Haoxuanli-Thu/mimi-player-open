package app.mimi.player.field.scenes

import kotlin.math.*

/**
 * Inner key bank of the candy CRT console: a 3x3 bank of jewel keys on a motorized roll.
 * Local frame: origin at bed center, +Z toward viewer, backing plate at z = 0.028.
 * Rows roll over the top and bottom edges around X and leave behind the board.
 */
internal object KeyCarousel {

    fun draw(s: Stage) = s.render()

    // Use the projected cap under the finger, including camera roll, tilt,
    // optical zoom and pan. The whole console (also the gutters) scrolls.
    fun projectedPitch(touch:Touch?,fallbackWidth:Double):Pair<Double,Double>{
        val q=touch?.quad ?:return Pair(fallbackWidth*.245,fallbackWidth*.209)
        val across=abs(q[3]-q[0]+q[6]-q[9])*.5 * COL_PITCH/KEY_W
        val down=abs(q[1]-q[10]+q[4]-q[7])*.5 * ROW_PITCH/KEY_H
        return Pair(across.coerceAtLeast(fallbackWidth*.12),down.coerceAtLeast(fallbackWidth*.105))
    }

    private const val COL_PITCH = 0.78
    private const val ROW_PITCH = 0.68
    private const val KEY_W = 0.70
    private const val KEY_H = 0.61
    private const val HW = 0.35
    private const val HH = 0.305
    private const val CORNER = 0.085
    private const val BEV = 0.028
    private const val BEV_H = 0.026
    private const val WALL_H = 0.062
    private const val BED_Z = 0.030
    private const val REST_TOP = 0.183
    private const val ROLL_TRAVEL = 0.62
    private const val ROLL_LIFT = 0.12
    private const val ROLL_SINK = 0.45
    private const val ROLL_TURN = PI * 0.45
    private const val SEG = 3
    private const val RIM = 4 * (SEG + 1)
    private const val ACCENT = 0xFF3D9A

    private val CANDY = intArrayOf(0x8FF5D2, 0xFF8CC6, 0xC3A6FF, 0xFFE57A)
    private val DEEP = intArrayOf(0x1E8F78, 0xC2337E, 0x6E4BD6, 0xC79A16)
    private val LEVEL_COS = doubleArrayOf(1.0, 0.7071067811865476, 0.0)
    private val LEVEL_SIN = doubleArrayOf(0.0, 0.7071067811865476, 1.0)

    private val RIM_COS = DoubleArray(RIM) { cos(rimAngle(it)) }
    private val RIM_SIN = DoubleArray(RIM) { sin(rimAngle(it)) }
    private val RIM_SX = DoubleArray(RIM) { val c = it / (SEG + 1); if (c == 0 || c == 3) 1.0 else -1.0 }
    private val RIM_SY = DoubleArray(RIM) { if (it / (SEG + 1) < 2) 1.0 else -1.0 }

    private fun rimAngle(i: Int): Double =
        (i / (SEG + 1)).toDouble() * PI * 0.5 + (i % (SEG + 1)).toDouble() * PI * 0.5 / SEG.toDouble()

    private fun rimPoint(i: Int, hw: Double, hh: Double, r: Double, z: Double): V {
        val k = i % RIM
        return V(RIM_SX[k] * (hw - r) + r * RIM_COS[k], RIM_SY[k] * (hh - r) + r * RIM_SIN[k], z)
    }

    private fun springIn(t: Double): Double {
        val u = t - 1.0
        return 1.0 + 2.2 * u * u * u + 1.2 * u * u
    }

    private fun iridescent(h: Double): Int {
        val x = (h - floor(h)) * 4.0
        val i = x.toInt().coerceIn(0, 3)
        return blend(CANDY[i], CANDY[(i + 1) % 4], x - i.toDouble())
    }

    private fun Stage.render() {
        val n = count
        if (n <= 0) return
        val emerge = smooth(0.22, 0.65, focus)
        if (emerge < 0.002) return
        val scroll = state.keyScroll
        val anchor = floor(scroll + 0.5).toInt()
        val base = floor(phase + 0.5).toInt()
        val current = offset(0)
        val pulse = state.pulse.coerceIn(0.0, 1.0)
        val held = state.pressed
        val opening = open.coerceIn(0.0, 1.0)
        for (row in -2..2) {
            val rel = (anchor + row).toDouble() - scroll
            val roll = (abs(rel) - 1.0).coerceAtLeast(0.0)
            if (roll >= 0.995) continue
            val side = if (rel < 0.0) 1.0 else -1.0
            val y = if (roll <= 0.0) -rel * ROW_PITCH else side * (ROW_PITCH + ROLL_TRAVEL * roll)
            val turn = -side * roll * ROLL_TURN
            val dz = ROLL_LIFT * sin(PI * roll) - ROLL_SINK * smooth(0.6, 1.0, roll)
            for (col in -1..1) {
                val raw = (anchor + row) * 3 + col
                if(n<9){
                    // Centre the small catalogue on the drum, not on the
                    // selected column, so an outer song never falls off row 3.
                    val first=(base-n/2).coerceIn(anchor*3-4,anchor*3+5-n)
                    if(raw !in first until first+n)continue
                }
                val song = ((raw % n) + n) % n
                val stagger = (abs(col).toDouble() + min(abs(rel), 1.0)) * 0.5
                val ek = (emerge * 1.45 - stagger * 0.45).coerceIn(0.0, 1.0)
                if (ek < 0.02) continue
                val x = col.toDouble() * COL_PITCH
                val sel = if (song == current) 1.0 else 0.0
                val press = if (held == song && roll < 0.2) 1.0 else 0.0
                val hot = max(press, sel * (0.45 + 0.55 * pulse))
                val sink = min(0.06, 0.03 * press + 0.05 * sel * opening + 0.01 * sel * pulse)
                val size = (1.0 - 0.5 * roll) * springIn(ek)
                val settle = 1.0 - ek
                val twist = if (col < 0) -0.7 else 0.7
                group(V(x, y, BED_Z + dz + 0.08 * settle), pitch = turn, roll = twist * settle, scale = size) {
                    keyBody(song, raw - base, col, sel, hot, sink, pulse)
                    if(focus>=PixelMotion.NEAR && abs(rel)<1.2 && ek>.6)
                        pickFace(V(.0,.0,REST_TOP-sink+.016),KEY_W,KEY_H,song)
                }
            }
        }
    }

    private fun Stage.keyBody(song: Int, d: Int, col: Int, sel: Double, hot: Double, sink: Double, pulse: Double) {
        val tone = song % CANDY.size
        val candy = CANDY[tone]
        val lit = (if (dark) 0.8 else 0.55) + 0.6 * hot
        val zTop = REST_TOP - sink
        val zRim = zTop - BEV_H
        val zLow = zRim - WALL_H
        val hue = time * 0.06 + col.toDouble() * 0.17 + song.toDouble() * 0.137
        val sheen = blend(blend(iridescent(hue), 0xffffff, 0.35), ACCENT, 0.7 * sel)

        // Carriage, backlit diffuser, switch housing.
        roundBlock(V(0.0, 0.0, 0.012), KEY_W + 0.04, KEY_H + 0.04, 0.024, 0.1, M(0x2A1638, metal = 0.35, rough = 0.38))
        panel(V(0.0, 0.0, 0.0262), KEY_W - 0.05, KEY_H - 0.05, M(candy, rough = 0.6, emission = 0.3 * lit, unlit = 0.25))
        glow(V(0.0, 0.0, 0.06), 0.44, candy, 0.06 * lit + 0.12 * hot)
        val ledColor = if (sel > 0.0) ACCENT else blend(candy, 0xffffff, 0.4)
        ellipsoid(V(0.0, 0.25, 0.032), 0.03, 0.012, 0.007, M(ledColor, emission = lit, unlit = 0.7, shadow = false))
        box(V(0.0, 0.0, 0.049), 0.30, 0.24, 0.05, M(0x4B2D68, metal = 0.25, rough = 0.3))

        // Cross stem follows the cap; springs compress with it.
        val stemTop = zTop - 0.004
        val stemMid = (stemTop + 0.074) * 0.5
        val stem = M(DEEP[tone], rough = 0.35)
        box(V(0.0, 0.0, stemMid), 0.13, 0.03, stemTop - 0.074, stem)
        box(V(0.0, 0.0, stemMid), 0.03, 0.13, stemTop - 0.074, stem)
        val coil = M(0xEDE6F7, metal = 0.9, rough = 0.22)
        val span = zTop - 0.012 - 0.03
        for (k in 0..1) {
            val sx = if (k == 0) -0.275 else 0.275
            for (c in 0..3) {
                val z = 0.03 + span * (c.toDouble() + 0.5) / 4.0
                ring(V(sx, 0.09, z), 0.03, 0.0055, coil, pitch = PI / 2 + 0.17)
            }
        }

        // Candy jewel cap: translucent skirt, two-layer molded quarter-round rim, clear crown.
        rimBand(0.0, zLow, 0.0, zRim, M(candy, alpha = 0.55, rough = 0.12, metal = 0.05, emission = 0.16 * lit))
        val lower = M(blend(candy, 0xffffff, 0.3), alpha = 0.5, rough = 0.05, metal = 0.15, emission = 0.1 * lit)
        val upper = M(sheen, alpha = 0.42 + 0.2 * sel, rough = 0.04, metal = 0.35, emission = 0.18 + 0.5 * sel * lit)
        for (k in 0..1) {
            rimBand(
                BEV * (1.0 - LEVEL_COS[k]), zRim + BEV_H * LEVEL_SIN[k],
                BEV * (1.0 - LEVEL_COS[k + 1]), zRim + BEV_H * LEVEL_SIN[k + 1],
                if (k == 0) lower else upper
            )
        }
        rimFan(zTop, M(blend(candy, 0xffffff, 0.55), alpha = 0.24, rough = 0.05, metal = 0.1, emission = 0.06 * lit))
        rod(
            V(-0.24, HH - 0.012, zRim + 0.014), V(0.2, HH - 0.012, zRim + 0.014), 0.004,
            M(0xffffff, alpha = 0.5, unlit = 1.0, shadow = false)
        )

        // Mini CD jewel case: dark tray, hinge, real cover, thin glass, travelling iridescent glint.
        val cx = 0.012
        val cy = 0.076
        box(V(cx - 0.017, cy, zTop + 0.006), 0.47, 0.438, 0.012, M(0x170F21, metal = 0.2, rough = 0.3))
        box(V(cx - 0.226, cy, zTop + 0.015), 0.018, 0.438, 0.006, M(0x3A2E4A, metal = 0.6, rough = 0.25))
        panel(V(cx, cy, zTop + 0.0135), 0.43, 0.43, M(0xffffff, art = art(d), rough = 0.66, unlit = 0.94 + 0.04 * hot))
        panel(V(cx + 0.002, cy, zTop + 0.02), 0.442, 0.432, M(0xd7e8ff, alpha = 0.062, rough = 0.095, metal = 0.26, shadow = false))
        val sweep = 0.1 * sin(time * 0.7 + song.toDouble() * 1.7)
        panel(
            V(cx + sweep, cy, zTop + 0.022), 0.034, 0.36,
            M(sheen, alpha = 0.065, emission = 0.22, unlit = 0.8, shadow = false), roll = 0.55
        )

        // Numbered title strip on the lower face.
        panel(V(0.0, -0.212, zTop + 0.014), 0.636, 0.135, M(0xffffff, art = inscription(song, 5), unlit = 1.0, shadow = false))
        if(sel>.5){
            val edge=M(0xfff4b1,unlit=.98,emission=.32,shadow=false)
            val dart=M(0xff235e,unlit=1.0,shadow=false)
            val z=zTop+.035
            for(k in listOf(-1,1)){
                val x=.313*k
                box(V(x, .059,z),.019,.431,.009,edge)
                box(V(.28*k,.276,z),.085,.018,.009,edge)
                box(V(.28*k,-.154,z),.085,.016,.009,edge)
            }
            box(V(.0,-.288,z),.615,.013,.01,edge)
            rod(V(-.285,.284,z),V(.285,.284,z),.009,edge)
            tri(V(-.34,.16,z),V(-.236,.080,z),V(-.34,.0,z),dart)
        }

        if (sel > 0.0) glow(V(cx, cy, zTop + 0.05), 0.5, ACCENT, 0.062 + 0.26 * pulse)
    }

    private fun Stage.rimBand(in0: Double, z0: Double, in1: Double, z1: Double, m: M) {
        val w0 = HW - in0
        val h0 = HH - in0
        val r0 = CORNER - in0
        val w1 = HW - in1
        val h1 = HH - in1
        val r1 = CORNER - in1
        for (i in 0 until RIM) {
            quad(
                rimPoint(i, w0, h0, r0, z0), rimPoint(i + 1, w0, h0, r0, z0),
                rimPoint(i + 1, w1, h1, r1, z1), rimPoint(i, w1, h1, r1, z1), m
            )
        }
    }

    private fun Stage.rimFan(z: Double, m: M) {
        val center = V(0.0, 0.0, z)
        val w = HW - BEV
        val h = HH - BEV
        val r = CORNER - BEV
        for (i in 0 until RIM) tri(center, rimPoint(i, w, h, r, z), rimPoint(i + 1, w, h, r, z), m)
    }

    private fun Stage.roundBlock(c: V, w: Double, h: Double, d: Double, r: Double, m: M) {
        box(c, w - 2.0 * r, h, d, m)
        box(c, w, h - 2.0 * r, d, m)
        for (i in 0..3) {
            val sx = if (i == 0 || i == 3) 1.0 else -1.0
            val sy = if (i < 2) 1.0 else -1.0
            cylinder(V(c.x + sx * (w * 0.5 - r), c.y + sy * (h * 0.5 - r), c.z), r, d, m, pitch = PI / 2)
        }
    }
}
