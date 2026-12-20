package app.mimi.player.field.scenes

import kotlin.math.*

private fun mm(c: Int, a: Double = 1.0, e: Double = 0.0, ro: Double = 0.42, me: Double = 0.0) = M(color = c, metal = me, rough = ro, alpha = a, emission = e, shadow = false)
private fun hs(seed: Int, i: Int): Double { val x = sin(seed * 12.9898 + i * 78.233) * 43758.5453; return x - floor(x) }
private fun fr(x: Double): Double = x - floor(x)
private fun fit(p: V): V {
    val y = p.y.coerceIn(-0.5, 0.5); val d = hypot(p.x, p.z)
    if (d < 1e-6) return V(0.0, y, 0.14)
    val k = d.coerceIn(0.14, 0.68) / d; return V(p.x * k, y, p.z * k)
}

internal fun Stage.chimeLife(variant: Int, seed: Int, r: Double, t: Double, night: Boolean) {
    if (!(r > 0.0) || !r.isFinite() || !t.isFinite()) return
    val tt = t + hs(seed, 1) * 37.0; val ph = hs(seed, 2) * TAU; val nf = Night.v
    group(V(0.0, 0.0, 0.0), scale = r) {
        when (variant.mod(12)) {
            0 -> goldfish(tt, ph, seed); 1 -> morningGlory(tt, ph, nf); 2 -> reeds(tt, ph, seed, nf); 3 -> maple(tt, seed)
            4 -> lotus(tt, ph, seed, nf); 5 -> hydrangea(tt, ph, seed); 6 -> sakura(tt, ph, seed)
            7 -> { jelly(fit(V(-0.12 + 0.05 * sin(tt * 0.23), 0.02 + 0.11 * sin(tt * 0.3 + ph), 0.31)), 1.0, tt, nf, 0xa9cdf7)
                   jelly(fit(V(0.2, 0.15 + 0.1 * sin(tt * 0.27 + ph + 2.0), 0.35)), 0.6, tt + 1.3, nf, 0xd3b8f5) }
            8 -> dragonflies(tt, ph); 9 -> hanabi(tt, seed, nf); 10 -> tsukimi(tt, ph, nf); else -> cranes(tt, ph, seed)
        }
    }
}

private fun Stage.fish(p: V, yaw: Double, roll: Double, t: Double, body: Int, spot: Int, fin: Int, s: Double) = group(p, yaw = yaw, roll = roll, scale = s) {
    val w = sin(t * 6.5); val fm = mm(fin, a = 0.58, ro = 0.3); val zs = doubleArrayOf(0.040, 0.042, 0.039, 0.033)
    ellipsoid(V(0.02, 0.0, 0.0), 0.075, 0.052, 0.04, mm(body, ro = 0.28)); ellipsoid(V(-0.045, 0.0, 0.0), 0.05, 0.04, 0.03, mm(body, ro = 0.3), yaw = w * 0.25)
    for (sd in intArrayOf(-1, 1)) {
        for (i in 0..3) ellipsoid(V(0.045 - i * 0.028, 0.012 * (i % 2) - 0.004, sd * zs[i]), 0.012, 0.009, 0.004, mm(spot, a = 0.85, ro = 0.22))
        ellipsoid(V(0.074, 0.015, sd * 0.026), 0.011, 0.011, 0.006, mm(0xfdf6e8, ro = 0.2)); ellipsoid(V(0.078, 0.016, sd * 0.03), 0.0055, 0.0055, 0.004, mm(0x15131a, ro = 0.08))
        tri(V(0.03, -0.022, sd * 0.03), V(-0.012, -0.055, sd * (0.05 + 0.018 * sin(t * 4.0 + sd))), V(0.004, -0.026, sd * 0.034), fm)
    }
    ellipsoid(V(0.094, -0.006, 0.0), 0.007, 0.006, 0.009, mm(0xf2a08a))
    tri(V(0.045, 0.048, 0.0), V(-0.035, 0.04, 0.0), V(-0.012, 0.088, w * 0.012), fm); tri(V(-0.03, -0.034, 0.0), V(-0.075, -0.062, w * 0.01), V(-0.065, -0.03, 0.0), fm)
    group(V(-0.088, 0.0, 0.0), yaw = w * 0.5) {
        val f1 = sin(t * 6.5 - 1.1) * 0.035; val f2 = sin(t * 6.5 - 1.9) * 0.05
        for (sd in intArrayOf(-1, 1)) { val m = V(-0.07, sd * 0.05, f1); val n = V(-0.05, sd * 0.008, f1 * 0.6); tri(V(0.0, 0.0, 0.0), m, n, fm); tri(m, V(-0.135, sd * 0.09, f2), n, fm) }
    }
}

private fun Stage.goldfish(t: Double, ph: Double, seed: Int) {
    for (i in 0..1) {
        val a = t * (0.42 + 0.09 * i) + ph + i * 2.6; val p = fit(V(0.27 * sin(a), 0.16 - 0.3 * i + 0.07 * sin(a * 1.6 + i), 0.32 + 0.07 * cos(a)))
        val yaw = atan2(0.07 * sin(a), 0.27 * cos(a)); val rl = 0.25 * cos(a * 1.6 + i)
        if (i == 0) fish(p, yaw, rl, t, 0xe8482c, 0xffb15a, 0xff8a5c, 1.38) else fish(p, yaw, rl, t + 0.7, 0xf6efe6, 0xe5452f, 0xfbe0d6, 1.11)
    }
    val g = mm(0x3f7d4e, a = 0.92)
    for (k in 0..1) { var b = V(-0.2 + 0.36 * k, -0.5, 0.27 + 0.05 * k); for (j in 1..3) { val n = V(b.x + 0.012 * j * sin(t * 0.9 + j * 0.8 + k), b.y + 0.07, b.z); rod(b, n, 0.008, g); b = n } }
    val bm = mm(0xe8f6ff, a = 0.32, ro = 0.05, me = 0.2)
    for (k in 0..4) { val u = fr(t * 0.12 + hs(seed, 10 + k)); val s = (0.007 + 0.004 * (k % 2)) * smooth(0.0, 0.08, u) * smooth(1.0, 0.85, u)
        if (s > 0.001) ellipsoid(fit(V(-0.1 + 0.08 * k + 0.015 * sin(t * 3.0 + k), -0.45 + u * 0.92, 0.37)), s, s, s, bm) }
}

private fun Stage.gloryFlower(c: V, rad: Double, yaw: Double, pitch: Double, t: Double, hue: Int) = group(c, yaw = yaw, pitch = pitch) {
    val zr = rad / 0.1; val pm = mm(hue, a = 0.82, ro = 0.28, e = 0.05); val im = mm(blend(hue, 0xffffff, 0.7), a = 0.9, ro = 0.3); val wm = mm(0xfbf8ff, a = 0.95, ro = 0.35)
    fun rim(k: Double, s: Double, z: Double): V { val a = k * TAU / 10.0 + 0.3; val w = 0.95 + 0.05 * cos(5.0 * (a - 0.3))
        return V(cos(a) * rad * s * w, sin(a) * rad * s * w, (z + 0.005 * s * sin(t * 1.4 + 5.0 * a)) * zr) }
    val th = V(0.0, 0.0, -0.07 * zr)
    for (k in 0 until 10) { val a = k.toDouble(); val b = a + 1.0
        quad(rim(a, 0.42, -0.025), rim(a, 1.0, 0.0), rim(b, 1.0, 0.0), rim(b, 0.42, -0.025), pm); tri(th, rim(a, 0.42, -0.025), rim(b, 0.42, -0.025), wm)
        if (k % 2 == 0) tri(rim(a - 0.22, 0.44, -0.021), rim(a, 0.96, 0.003), rim(a + 0.22, 0.44, -0.021), im) }
    ellipsoid(th, 0.02 * zr, 0.02 * zr, 0.03 * zr, mm(0x5f9446, ro = 0.5))
}

private fun Stage.morningGlory(t: Double, ph: Double, nf: Double) {
    val vm = mm(0x5d8a3c, ro = 0.5); val lm = mm(0x4e8f3f, a = 0.96, ro = 0.5)
    fun vp(u: Double) = V(-0.2 + 0.09 * sin(u * 7.0 + 0.25 * sin(t * 0.6 + ph)), -0.5 + u * 0.82, 0.3 + 0.05 * cos(u * 7.0))
    for (k in 0 until 7) rod(vp(k / 7.0), vp((k + 1) / 7.0), 0.008, vm)
    var q = vp(1.0); var ang = 0.3 * sin(t * 0.7 + ph)
    for (k in 1..6) { ang += 0.95; val n = q + V(cos(ang), sin(ang), 0.0) * (0.04 * (1.0 - k / 8.0)); rod(q, n, 0.0035, vm); q = n }
    for (i in 0..1) group(vp(0.26 + 0.34 * i), pitch = 0.2, roll = (if (i == 0) 0.95 else -1.0) + 0.12 * sin(t * 1.1 + i)) {
        val o = V(0.0, 0.0, 0.0); val tip = V(0.0, 0.13, 0.0)
        for (sd in intArrayOf(-1, 1)) { val lobe = V(sd * 0.075, 0.055, 0.008); tri(o, lobe, tip, lm); tri(o, V(sd * 0.045, -0.02, 0.0), lobe, lm) }
    }
    val h1 = blend(0x3d63e0, 0x2a3aa8, 0.35 * nf); val h2 = blend(0x8a52d6, 0x5a35a0, 0.35 * nf); val f1 = V(0.1, 0.14, 0.34); val f2 = V(-0.01, -0.2, 0.37)
    rod(vp(0.74), f1 - V(0.0, 0.0, 0.07), 0.005, vm); rod(vp(0.38), f2 - V(0.0, 0.0, 0.052), 0.005, vm)
    gloryFlower(f1, 0.1 * (1.0 + 0.03 * sin(t * 0.8)), 0.18 * sin(t * 0.5 + ph), -0.15 + 0.1 * sin(t * 0.6 + ph), t, h1)
    gloryFlower(f2, 0.075, 0.22 + 0.12 * sin(t * 0.55 + ph + 1.0), 0.12 * sin(t * 0.7 + ph), t + 2.0, h2)
    ellipsoid(vp(0.9) + V(0.045, 0.0, 0.01), 0.013, 0.038, 0.013, mm(blend(h2, 0xffffff, 0.3), a = 0.9), roll = -0.8 + 0.1 * sin(t * 0.9))
}

private fun Stage.reeds(t: Double, ph: Double, seed: Int, nf: Double) {
    val sm = mm(0x7c8f4a, ro = 0.6); val bm = mm(0x5c3b22, ro = 0.7); val lm = mm(0x6e8f45, a = 0.95, ro = 0.6)
    for (i in 0..2) {
        val x0 = -0.22 + 0.2 * i; val z0 = 0.3 + 0.04 * (i % 2); val hg = 0.62 + 0.15 * hs(seed, 20 + i); val sw = 0.045 * sin(t * 0.7 + i * 1.3 + ph)
        fun sp(u: Double) = V(x0 + sw * u * u, -0.5 + hg * u, z0)
        for (j in 0..2) rod(sp(j / 3.0), sp((j + 1) / 3.0), 0.007, sm)
        if (i != 1) ellipsoid(sp(0.92), 0.017, 0.055, 0.017, bm, roll = -2.6 * sw)
        for (sd in intArrayOf(-1, 1)) { val b = sp(0.06); val m = V(b.x + sd * 0.06 + sw * 0.4, b.y + 0.2, z0 + 0.015)
            quad(b, m, m + V(sd * 0.012, -0.004, 0.0), b + V(sd * 0.016, 0.0, 0.0), lm); tri(m, V(b.x + sd * 0.13 + sw * 0.8, b.y + 0.27, z0 + 0.025), m + V(sd * 0.012, -0.004, 0.0), lm) }
    }
    for (k in 0..5) {
        val h = hs(seed, 30 + k); val a = t * (0.18 + 0.1 * h) + h * TAU
        val p = fit(V(0.3 * sin(a * 1.3 + k), 0.05 + 0.32 * sin(a + k * 1.7), 0.34 + 0.07 * sin(a * 0.9 + k)))
        val b = smooth(0.25, 1.0, 0.5 + 0.5 * sin(t * (1.1 + 0.8 * h) + k * 2.1))
        ellipsoid(p, 0.011, 0.007, 0.007, mm(0x2b2620, ro = 0.5))
        ellipsoid(p + V(-0.009, -0.003, 0.0), 0.008, 0.007, 0.007, mm(blend(0x9aa86a, 0xeaff8a, b), e = 0.1 + (0.5 + 0.3 * nf) * b, ro = 0.3))
        glow(p, 0.04 + 0.035 * b, 0xd8ff7a, (0.12 + 0.18 * nf) * b)
    }
}

private fun Stage.maple(t: Double, seed: Int) {
    val ang = doubleArrayOf(0.0, 0.9, -0.9, 1.85, -1.85); val len = doubleArrayOf(1.0, 0.88, 0.88, 0.55, 0.55)
    for (i in 0..4) {
        val h = hs(seed, 40 + i); val u = fr(t * 0.04 * (0.8 + 0.4 * h) + h); val fade = smooth(0.0, 0.1, u) * smooth(1.0, 0.88, u); if (fade < 0.02) continue
        val p = fit(V(-0.26 + 0.13 * i + 0.07 * sin(t * 0.35 + h * 9.0), 0.46 - 0.92 * u, 0.26 + 0.12 * h + 0.03 * sin(t * 0.5 + i)))
        val col = blend(0xd2321f, 0xf29a2e, h * 0.8); val m = mm(col, ro = 0.45, e = 0.03); val vm = mm(blend(col, 0x7a1d12, 0.4), ro = 0.5)
        group(p, yaw = 0.8 * sin(t * 0.42 + h * 7.0), pitch = 0.55 * sin(t * 0.31 + i), roll = t * (0.25 + 0.2 * h) * (if (i % 2 == 0) 1.0 else -1.0) + h * TAU, scale = 0.11 * fade) {
            val o = V(0.0, -0.05, 0.0)
            for (k in 0..4) { val a = ang[k]; val l = len[k]; fun pt(da: Double, rr: Double) = V(-sin(a + da) * rr, cos(a + da) * rr - 0.05, 0.0)
                val tip = pt(0.0, l); tri(o, pt(0.2, 0.42 * l), tip, m); tri(o, tip, pt(-0.2, 0.42 * l), m); rod(o, tip + V(0.0, 0.0, 0.004), 0.012, vm) }
            rod(o, V(0.0, -0.42, 0.0), 0.02, vm)
        }
    }
}

private fun Stage.lotus(t: Double, ph: Double, seed: Int, nf: Double) {
    val pad = mm(0x4a8a4f, a = 0.92, ro = 0.4); val stem = mm(0x5b8a46, ro = 0.5); val op = 0.5 + 0.5 * sin(t * 0.35 + ph)
    ellipsoid(V(-0.12, -0.4, 0.3), 0.2, 0.012, 0.12, pad, roll = 0.03 * sin(t * 0.5)); ellipsoid(V(0.22, -0.43, 0.34), 0.1, 0.01, 0.07, pad)
    rod(V(0.02, -0.4, 0.31), V(0.03, -0.22, 0.33), 0.008, stem); rod(V(-0.2, -0.4, 0.3), V(-0.22, -0.08, 0.3), 0.006, stem)
    ellipsoid(V(-0.22, -0.04, 0.3), 0.025, 0.045, 0.025, mm(0xf3a1c2, a = 0.7, ro = 0.08, me = 0.15), roll = 0.08 * sin(t * 0.7))
    group(V(0.03, -0.21, 0.33), pitch = 0.25, roll = 0.05 * sin(t * 0.6)) {
        for (rg in 0..1) { val n = if (rg == 0) 8 else 6; val tilt = if (rg == 0) 0.75 + 0.25 * op else 0.3 + 0.15 * op; val l = if (rg == 0) 0.085 else 0.07
            val m = mm(if (rg == 0) 0xf3a1c2 else 0xfbd4e3, a = 0.62, ro = 0.06, me = 0.18, e = 0.04 + 0.04 * nf)
            for (k in 0 until n) group(V(0.0, 0.0, 0.0), yaw = k * TAU / n + rg * 0.4) { ellipsoid(V(0.0, l * cos(tilt), l * sin(tilt) + 0.012), 0.03, l, 0.01, m, pitch = tilt) } }
        cylinder(V(0.0, 0.035, 0.0), 0.024, 0.02, mm(0xd8cf63, ro = 0.5))
        for (k in 0..5) { val a = k * TAU / 6; ellipsoid(V(cos(a) * 0.032, 0.04, sin(a) * 0.032), 0.004, 0.012, 0.004, mm(0xf2c64a, e = 0.05), roll = -cos(a) * 0.5) }
    }
    val bm = mm(0xe4f5ff, a = 0.3, ro = 0.04, me = 0.25)
    for (k in 0..9) { val h = hs(seed, 50 + k); val u = fr(t * (0.07 + 0.05 * h) + h); val s = (0.006 + 0.012 * h) * smooth(0.0, 0.08, u) * smooth(1.0, 0.9, u)
        if (s > 0.001) ellipsoid(fit(V(-0.3 + 0.6 * hs(seed, 60 + k) + 0.02 * sin(t * 2.3 + k), -0.38 + u * 0.86, 0.27 + 0.14 * h)), s, s, s, bm) }
}

private fun Stage.hydrangea(t: Double, ph: Double, seed: Int) {
    val c = V(0.0, 0.08 + 0.012 * sin(t * 0.7 + ph), 0.3); val lm = mm(0x3f7a45, ro = 0.5); val season = 0.5 + 0.5 * sin(t * 0.06 + ph)
    rod(V(0.02, -0.5, 0.3), c, 0.012, mm(0x587a3e, ro = 0.6)); ellipsoid(c, 0.13, 0.13, 0.11, mm(0x4d6a8a, ro = 0.6))
    for (sd in intArrayOf(-1, 1)) ellipsoid(V(sd * 0.13, -0.17, 0.31), 0.11, 0.05, 0.012, lm, roll = sd * (0.5 + 0.05 * sin(t * 0.9 + sd)))
    for (k in 0 until 30) {
        val cz = 0.08 + 0.92 * (k + 0.5) / 30; val sr = sqrt(1.0 - cz * cz); val g = k * 2.39996; val d = V(sr * cos(g), sr * sin(g), cz); val p = c + d * 0.15
        val m = mm(blend(blend(0x6f8ee6, 0xa98ce4, 0.5 + 0.5 * d.x), 0xe9a3cb, season * (0.35 + 0.35 * d.y)), a = 0.92, ro = 0.38, e = 0.02)
        val yw = atan2(d.x, d.z); val pt = -asin(d.y); val rl = g + 0.15 * sin(t * 1.2 + k)
        ellipsoid(p, 0.033, 0.012, 0.005, m, yw, pt, rl); ellipsoid(p, 0.033, 0.012, 0.005, m, yw, pt, rl + PI / 2)
    }
    val dm = mm(0xdff0ff, a = 0.4, ro = 0.03, me = 0.2); val xs = doubleArrayOf(-0.28, 0.27, -0.21)
    for (k in 0..2) ellipsoid(fit(V(xs[k], 0.48 - fr(t * 0.3 + hs(seed, 70 + k)) * 0.95, 0.4)), 0.007, 0.013, 0.007, dm)
}

private fun Stage.sakura(t: Double, ph: Double, seed: Int) {
    val sw = 0.012 * sin(t * 0.6 + ph); val bm = mm(0x4e3329, ro = 0.75); val pm = mm(0xf8c8d6, a = 0.93, ro = 0.4, e = 0.03); val cm = mm(0xc94f72, ro = 0.5)
    val b = arrayOf(V(-0.42, 0.36, 0.3), V(-0.16, 0.26 + sw, 0.33), V(0.1, 0.31 + sw * 1.5, 0.32), V(0.32, 0.2 + sw * 2.0, 0.3)); val tw = V(-0.04, 0.08 + sw * 2.0, 0.34)
    for (k in 0..2) rod(b[k], b[k + 1], 0.016 - 0.003 * k, bm); rod(b[1], tw, 0.007, bm)
    ellipsoid(b[3] + V(0.04, 0.02, 0.01), 0.01, 0.016, 0.01, mm(0xe58aa6), roll = -0.6); ellipsoid(b[0] + V(0.06, 0.03, 0.02), 0.01, 0.016, 0.01, mm(0xe58aa6), roll = -0.3)
    val spots = arrayOf(b[1] + V(0.0, 0.03, 0.03), b[2] + V(0.0, -0.035, 0.03), b[3] + V(0.01, 0.0, 0.03), tw + V(0.0, -0.02, 0.02))
    for ((i, s) in spots.withIndex()) group(s, yaw = 0.25 * sin(t * 0.5 + i), pitch = 0.2 * cos(t * 0.45 + i), roll = i * 0.7) {
        val o = 1.0 + 0.05 * sin(t * 0.9 + i)
        for (k in 0..4) { val a = k * TAU / 5; ellipsoid(V(-sin(a) * 0.028 * o, cos(a) * 0.028 * o, 0.0), 0.02, 0.026, 0.005, pm, roll = a) }
        ellipsoid(V(0.0, 0.0, 0.006), 0.009, 0.009, 0.005, cm)
    }
    for (k in 0..7) { val h = hs(seed, 80 + k); val u = fr(t * (0.05 + 0.03 * h) + h); val s = smooth(0.0, 0.1, u) * smooth(1.0, 0.9, u)
        if (s > 0.02) ellipsoid(fit(V(-0.3 + 0.6 * hs(seed, 90 + k) + 0.06 * sin(t * 0.8 + k), 0.2 - u * 0.68, 0.26 + 0.16 * h)), 0.016 * s, 0.022 * s, 0.004, pm, yaw = t * (1.1 + h), pitch = t * 0.7 + k, roll = sin(t + k)) }
}

private fun Stage.jelly(c: V, s: Double, t: Double, nf: Double, hue: Int) = group(c, scale = s) {
    val p = 0.5 + 0.5 * sin(t * 2.1); val rx = 0.09 * (1.0 - 0.13 * p); val ry = 0.06 * (1.0 + 0.12 * p)
    ellipsoid(V(0.0, 0.02, 0.0), rx, ry, rx, mm(hue, a = 0.36, ro = 0.08, e = 0.08 + 0.12 * nf)); ellipsoid(V(0.0, 0.0, 0.0), rx * 1.04, 0.014, rx * 1.04, mm(blend(hue, 0xffffff, 0.4), a = 0.3, ro = 0.1))
    for (k in 0..3) { val a = k * TAU / 4 + 0.4; ellipsoid(V(cos(a) * rx * 0.35, 0.035, sin(a) * rx * 0.35), 0.016, 0.01, 0.016, mm(0xf3a6c8, a = 0.65, e = 0.05)) }
    val tm = mm(blend(hue, 0xffffff, 0.5), a = 0.5, ro = 0.2); val om = mm(0xf7dcea, a = 0.55, ro = 0.3)
    for (k in 0..5) { val a = k * TAU / 6; var q = V(cos(a) * rx * 0.92, -0.005, sin(a) * rx * 0.92)
        for (j in 1..4) { val n = q + V(0.012 * sin(t * 1.6 - j * 0.8 + k), -0.045 * (1.0 - 0.15 * p), 0.008 * cos(t * 1.3 - j + k)); rod(q, n, 0.003, tm); q = n } }
    for (k in 0..1) for (j in 0..3) ellipsoid(V((k * 2 - 1) * 0.012 + 0.014 * sin(t * 1.4 - j * 0.9 + k * 2), -0.03 - j * 0.035, 0.0), 0.012 - j * 0.0015, 0.02, 0.008, om, roll = 0.4 * sin(t * 1.4 - j + k))
}

private fun Stage.dragonfly(p: V, heading: Double, t: Double, body: Int, s: Double, amp: Double) = group(p, pitch = -0.6, roll = heading, scale = s) {
    val bm = mm(body, ro = 0.25, me = 0.35); val dm = mm(blend(body, 0x10141a, 0.5), ro = 0.3, me = 0.2); val wm = mm(0xeaf5ff, a = 0.26, ro = 0.08, me = 0.2)
    ellipsoid(V(0.0, 0.0, 0.0), 0.022, 0.016, 0.016, bm); ellipsoid(V(0.03, 0.0, 0.0), 0.012, 0.014, 0.012, bm)
    for (j in 0..6) ellipsoid(V(-0.032 - j * 0.023, 0.002 * j * sin(t * 1.2 - j * 0.4), 0.0), 0.013, 0.0062 - j * 0.0003, 0.0062 - j * 0.0003, if (j % 2 == 0) bm else dm)
    for (sd in intArrayOf(-1, 1)) {
        ellipsoid(V(0.037, sd * 0.011, 0.006), 0.009, 0.009, 0.009, mm(0x2b5a6a, ro = 0.1, me = 0.3))
        for (w in 0..1) { val f = amp * 0.03 * sin(t * 36.0 + w * 1.4 + sd); val x0 = 0.008 - w * 0.024
            quad(V(x0 + 0.012, sd * 0.01, 0.004), V(x0 + 0.02 - w * 0.008, sd * (0.16 - w * 0.01), f), V(x0 - 0.012 - w * 0.012, sd * (0.165 - w * 0.01), f), V(x0 - 0.01, sd * 0.012, 0.004), wm) }
    }
}

private fun Stage.dragonflies(t: Double, ph: Double) {
    val sw = 0.03 * sin(t * 0.8 + ph); val sm = mm(0x6f8a4a, ro = 0.6); val mid = V(0.23 + sw * 0.4, -0.26, 0.31); val tip = V(0.24 + sw, -0.03, 0.31)
    rod(V(0.22, -0.5, 0.31), mid, 0.007, sm); rod(mid, tip, 0.006, sm); tri(V(0.21, -0.49, 0.31), V(0.24, -0.49, 0.31), V(0.1 + sw, -0.2, 0.32), mm(0x7a9a50, a = 0.95, ro = 0.6))
    dragonfly(tip + V(0.0, 0.012, 0.012), 2.9 + 0.05 * sin(t * 0.5), t, 0xc8432b, 0.6, 0.15)
    val pts = arrayOf(V(-0.2, 0.2, 0.34), V(0.06, 0.3, 0.3), V(-0.06, -0.32, 0.36), V(-0.26, -0.08, 0.33))
    val cyc = t / 2.4 + ph; val i = floor(cyc).toInt(); val f = fr(cyc)
    fun hd(k: Int): Double { val a = pts[k.mod(4)]; val b = pts[(k + 1).mod(4)]; return atan2(b.y - a.y, b.x - a.x) }
    val d = hd(i) - hd(i - 1); val h = hd(i - 1) + atan2(sin(d), cos(d)) * smooth(0.0, 0.2, f)
    dragonfly(fit(mix(pts[i.mod(4)], pts[(i + 1).mod(4)], smooth(0.0, 0.5, f)) + V(0.012 * sin(t * 2.3), 0.01 * sin(t * 3.1), 0.0)), h, t, 0x2f8fb8, 0.85, 1.0)
    val q0 = fr((cyc - 1.5) / 4.0) * 9.6
    for (w in 0..1) { val q = q0 - w * 0.6; if (q < 0.0) continue; val al = 0.4 * (1.0 - smooth(0.0, 2.6, q)); if (al < 0.02) continue
        val rr = 0.02 + 0.05 * q; val rm = mm(0xdcecff, a = al, ro = 0.05, me = 0.2)
        for (k in 0 until 12) { val a0 = k * TAU / 12; val a1 = a0 + TAU / 12
            rod(V(-0.06 + cos(a0) * rr, -0.44, 0.36 + sin(a0) * rr * 0.8), V(-0.06 + cos(a1) * rr, -0.44, 0.36 + sin(a1) * rr * 0.8), 0.0025, rm) } }
}

private fun Stage.hanabi(t: Double, seed: Int, nf: Double) {
    val pal = intArrayOf(0xff8a5c, 0xffd36e, 0x8fd0ff, 0xff7fb8, 0xb9ff8a, 0xc9a2ff)
    for (b in 0..1) {
        val cyc = t / 3.6 + b * 0.5; val n = floor(cyc).toInt(); val tau = fr(cyc) * 3.6
        val h1 = hs(seed + n * 31, 100 + b); val h2 = hs(seed + n * 31, 110 + b); val c = V(-0.15 + 0.3 * h1, 0.06 + 0.16 * h2, 0.3 + 0.07 * b)
        if (tau < 0.7) { val hd = V(c.x, mix(-0.46, c.y, smooth(0.0, 0.7, tau)), c.z)
            rod(V(c.x + 0.004 * sin(t * 40.0), max(-0.48, hd.y - 0.09), c.z), hd, 0.003, mm(0xffe2a8, a = 0.6, e = 0.4)); glow(hd, 0.03, 0xffe2a0, 0.25 + 0.2 * nf); continue }
        val k = (tau - 0.7) / 2.9; val fade = 1.0 - smooth(0.45, 1.0, k); if (fade < 0.02) continue
        val rr = 0.19 * (1.0 - (1.0 - k).pow(3)); val drop = 0.07 * k * k; val col = pal[(n * 7 + b * 3 + seed).mod(pal.size)]
        val sm = mm(blend(col, 0xffffff, 0.3 * (1.0 - k)), a = 0.8 * fade, e = (0.4 + 0.3 * nf) * fade, ro = 0.3)
        val hm = mm(blend(col, 0xffffff, 0.5), a = fade, e = (0.5 + 0.3 * nf) * fade, ro = 0.3)
        val im = mm(pal[(n * 5 + b + seed + 2).mod(pal.size)], a = 0.9 * fade, e = (0.45 + 0.3 * nf) * fade, ro = 0.3)
        for (j in 0 until 14) { val a = j * TAU / 14 + h1 * 2.0; val d = V(cos(a), sin(a), 0.3 * sin(a * 3.0 + h2 * 6.0)); val head = c + d * rr - V(0.0, drop, 0.0)
            rod(c + d * (rr * 0.55) - V(0.0, drop * 0.6, 0.0), head, 0.0032, sm); ellipsoid(head, 0.0065, 0.0065, 0.0065, hm)
            if (j % 2 == 0) ellipsoid(c + d * (rr * 0.5) - V(0.0, drop * 0.8, 0.0), 0.006, 0.006, 0.006, im) }
        glow(c - V(0.0, drop, 0.0), 0.13 * fade, col, 0.1 * fade * (1.0 + nf))
    }
}

private fun Stage.tsukimi(t: Double, ph: Double, nf: Double) {
    val mc = V(0.12, 0.24, 0.24); val cr = mm(0xeedca8, ro = 0.7)
    cylinder(mc, 0.12, 0.01, mm(0xfff0c4, e = 0.25 + 0.2 * nf, ro = 0.6), pitch = PI / 2); glow(mc, 0.2, 0xfff1c8, 0.1 + 0.12 * nf)
    ellipsoid(mc + V(-0.03, 0.03, 0.006), 0.03, 0.022, 0.003, cr); ellipsoid(mc + V(0.04, -0.03, 0.006), 0.022, 0.018, 0.003, cr)
    ellipsoid(V(-0.02, -0.48, 0.34), 0.32, 0.015, 0.13, mm(blend(0x4f6b3d, 0x2c3d4a, 0.5 * nf), ro = 0.8))
    val gm = mm(0x9c9a5c, ro = 0.6); val pm = mm(0xeadfbe, a = 0.92, ro = 0.75); val xs = doubleArrayOf(-0.36, -0.3, 0.33, 0.38)
    for (k in 0..3) { val x0 = xs[k]; val z0 = 0.27 + 0.03 * (k % 2); val sw = 0.035 * sin(t * 0.9 + k * 1.1 + ph); val sg = sign(x0)
        val m = V(x0 + sw * 0.3, -0.25, z0); val tp = V(x0 + sw - 0.04 * sg, -0.04 - 0.05 * (k % 2), z0); rod(V(x0, -0.47, z0), m, 0.005, gm); rod(m, tp, 0.004, gm)
        ellipsoid(tp + V(-0.02 * sg, -0.03, 0.0), 0.012, 0.045, 0.012, pm, roll = sg * 0.5 + sw * 2.0); ellipsoid(tp + V(-0.035 * sg, -0.05, 0.004), 0.01, 0.035, 0.01, pm, roll = sg * 0.9 + sw * 2.0) }
    val wd = mm(0xc9a06a, ro = 0.6); val wm = mm(0xf8f5ef, ro = 0.7); val pk = mm(0xf0a8b0, ro = 0.5)
    box(V(0.24, -0.45, 0.34), 0.09, 0.03, 0.07, wd); ellipsoid(V(0.222, -0.417, 0.34), 0.018, 0.018, 0.018, wm); ellipsoid(V(0.258, -0.417, 0.34), 0.018, 0.018, 0.018, wm); ellipsoid(V(0.24, -0.388, 0.34), 0.018, 0.018, 0.018, wm)
    val cyc = t / 1.25 + ph; val hu = smooth(0.12, 0.72, fr(cyc)); val th = ph - (floor(cyc) + hu) * 0.32
    group(fit(V(-0.05 + 0.13 * cos(th), -0.465 + 0.065 * sin(PI * hu), 0.34 + 0.05 * sin(th))), yaw = atan2(0.05 * cos(th), 0.13 * sin(th)), roll = 0.28 * sin(TAU * hu)) {
        ellipsoid(V(0.0, 0.04, 0.0), 0.055, 0.04, 0.038, wm); ellipsoid(V(0.05, 0.075, 0.0), 0.03, 0.027, 0.026, wm)
        ellipsoid(V(-0.056, 0.05, 0.0), 0.015, 0.015, 0.015, wm); ellipsoid(V(0.08, 0.072, 0.0), 0.005, 0.004, 0.005, pk)
        for (sd in intArrayOf(-1, 1)) { val er = 0.3 + 0.12 * sin(t * 2.7 + sd)
            ellipsoid(V(0.04, 0.125, sd * 0.012), 0.009, 0.034, 0.012, wm, roll = er); ellipsoid(V(0.044, 0.127, sd * 0.017), 0.005, 0.026, 0.005, pk, roll = er)
            ellipsoid(V(0.068, 0.083, sd * 0.019), 0.005, 0.006, 0.004, mm(0xc0313a, ro = 0.15)); ellipsoid(V(-0.02, 0.006, sd * 0.024), 0.028, 0.008, 0.012, wm) }
    }
}

private fun Stage.crane(p: V, yaw: Double, t: Double, col: Int, s: Double) = group(p, yaw = yaw, pitch = 0.3, scale = s) {
    val a = mm(col, ro = 0.65); val b = mm(blend(col, 0xffffff, 0.25), ro = 0.65); val f = 0.25 + 0.55 * sin(t * 2.2)
    for (sd in intArrayOf(-1, 1)) {
        tri(V(0.055, -0.005, 0.0), V(-0.055, -0.005, 0.0), V(0.0, -0.045, sd * 0.014), if (sd < 0) a else b)
        tri(V(0.03, 0.0, sd * 0.006), V(0.055, -0.02, 0.0), V(0.15, 0.1, 0.0), b); tri(V(-0.03, 0.0, sd * 0.006), V(-0.055, -0.02, 0.0), V(-0.16, 0.11, 0.0), b)
        val tip = V(-0.03, 0.17 * sin(f), sd * 0.17 * cos(f)); val mid = V(0.0, 0.08 * sin(f * 0.6), sd * 0.08 * cos(f * 0.6)); val rf = V(0.04, 0.005, 0.0); val rb = V(-0.045, 0.005, 0.0)
        tri(rf, mid, tip, a); tri(rb, mid, tip, b); tri(rf, rb, mid, a)
    }
    tri(V(0.14, 0.09, 0.0), V(0.152, 0.106, 0.0), V(0.186, 0.074, 0.0), a)
}

private fun Stage.cranes(t: Double, ph: Double, seed: Int) {
    val cm = mm(0xfbf3e6, a = 0.92, ro = 0.85)
    for (k in 0..1) { val x = -0.42 + 0.84 * fr(t * 0.012 + hs(seed, 130 + k)); val f = smooth(-0.42, -0.3, x) * smooth(0.42, 0.3, x); if (f < 0.03) continue
        val c = V(x, if (k == 0) -0.4 else 0.41, 0.27)
        ellipsoid(c, 0.06 * f, 0.03 * f, 0.025 * f, cm); ellipsoid(c + V(0.05, -0.008, 0.0) * f, 0.04 * f, 0.022 * f, 0.02 * f, cm); ellipsoid(c + V(-0.03, 0.018, 0.0) * f, 0.035 * f, 0.025 * f, 0.02 * f, cm) }
    for (i in 0..1) { val a = t * (0.32 + 0.05 * i) + ph + i * PI
        val p = fit(V(0.24 * sin(a), 0.13 - 0.25 * i + 0.08 * sin(2.0 * a), 0.33 + 0.06 * cos(a)))
        crane(p, atan2(0.06 * sin(a), 0.24 * cos(a)), t + i * 1.7, if (i == 0) 0xd8473f else 0x3d5ca8, 0.9 - 0.15 * i) }
}
