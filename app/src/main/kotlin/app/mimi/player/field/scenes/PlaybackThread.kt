package app.mimi.player.field.scenes

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import kotlin.math.*

internal fun DrawScope.playbackThread(scene: ShelfScene, fraction: Float, tension: Float, seconds: Float, lightInk: Boolean) {
    if (scene == ShelfScene.Native || size.width <= 14f * density || size.height < 1f) return
    val u = density
    val f = if (!fraction.isFinite() || fraction < 0f) -1f else min(fraction, 1f)
    val sec = if (seconds.isFinite()) seconds else 0f
    val s = StrandGeometry(7f * u, size.width - 7f * u, size.height / 2f, u, f, tension.coerceIn(0f, 1f), sec, lightInk)
    clipRect(0f, 0f, size.width, size.height) {
        when (scene) {
            ShelfScene.Wind -> wind(s)
            ShelfScene.Garden -> garden(s)
            ShelfScene.Table -> table(s)
            ShelfScene.Rail -> rail(s)
            ShelfScene.Tide -> tide(s)
            ShelfScene.Pixel -> pixel(s)
            ShelfScene.Native -> Unit
        }
    }
}

/** One frame of strip geometry and state. Progress x is exact; ambient motion is only ever perpendicular to it. */
private class StrandGeometry(val l: Float, val r: Float, val cy: Float, val u: Float, val f: Float, val t: Float, val sec: Float, val ink: Boolean) {
    val w = r - l
    val known = f >= 0f
    val ax = l + w * max(f, 0f)
    val shade = if (ink) Color(0xFF000000).copy(alpha = 0.45f) else Color(0xFF2E1E10).copy(alpha = 0.22f)
    val glint = Color(0xFFFFF8EC).copy(alpha = if (ink) 0.9f else 0.75f)
    /** Angle with an integer number of turns per 120 s, so the host wrap is seamless. */
    fun ph(turns: Int): Float = sec * THREAD_TAU * turns.toFloat() / 120f
    fun cycle(period: Float): Float { val c = sec / period; return c - floor(c) }
}

private class ThreadPaths {
    val main = Path()
    val detail = Path()
}
private val paths = ThreadLocal.withInitial { ThreadPaths() }

private inline fun DrawScope.halves(s: StrandGeometry, crossinline renderHalf: DrawScope.(Boolean) -> Unit) {
    if (!s.known) { renderHalf(false); return }
    clipRect(right = s.ax) { renderHalf(true) }
    clipRect(left = s.ax) { renderHalf(false) }
}

// ── Wind: vermilion silk braid between gold keepers, mizuhiki knot at progress ──
private fun DrawScope.wind(s: StrandGeometry) {
    val u = s.u
    val sag = (3.0f - 2.6f * s.t) * u
    val base = s.cy - 1.4f * u
    val head = s.cycle(8f) / 0.45f
    val amp = 0.7f * u * s.t
    val k = cosh(1.4f) - 1f
    fun yAt(p: Float): Float {
        val hang = 1f - (cosh(1.4f * (2f * p - 1f)) - 1f) / k
        val d = (p - head) / 0.07f
        val tremor = if (head < 1.25f) exp(-d * d) * 4f * p * (1f - p) * sin(p * 70f - s.ph(1200)) else 0f
        return base + sag * hang + amp * tremor
    }
    val path = paths.get()!!.main.apply { reset() }
    for (i in 0..64) { val p = i / 64f; if (i == 0) path.moveTo(s.l, yAt(p)) else path.lineTo(s.l + s.w * p, yAt(p)) }
    translate(0.9f * u, 2.3f * u) {
        drawPath(path, SUN_SHADOW.copy(alpha = if (s.ink) 0.30f else 0.12f), style = Stroke(3.2f * u, cap = StrokeCap.Round))
        drawPath(path, SUN_SHADOW.copy(alpha = if (s.ink) 0.40f else 0.20f), style = Stroke(1.2f * u, cap = StrokeCap.Round))
    }
    drawPath(path, s.shade.copy(alpha = s.shade.alpha * 0.5f), style = Stroke(2.5f * u, cap = StrokeCap.Round))
    val core = Stroke(1.35f * u, cap = StrokeCap.Round)
    val edge = Stroke(0.42f * u, pathEffect = PathEffect.dashPathEffect(floatArrayOf(1.1f * u, 0.8f * u), 0f))
    halves(s) { done ->
        drawPath(path, if (done) VERM else VERM_REST, style = core)
        translate(0f, 0.42f * u) { drawPath(path, VERM_DEEP.copy(alpha = 0.6f), style = Stroke(0.4f * u)) }
        translate(0f, -0.4f * u) { drawPath(path, VERM_LIT.copy(alpha = if (done) 0.9f else 0.4f), style = edge) }
    }
    keeper(s.l, base, s); keeper(s.r, base, s)
    if (!s.known) return
    val lo = max(0f, s.f - 0.01f); val hi = min(1f, s.f + 0.01f)
    mizuhiki(s.ax, yAt(s.f), atan((yAt(hi) - yAt(lo)) / (s.w * (hi - lo))) * THREAD_DEG, s)
}

private fun DrawScope.keeper(x: Float, y: Float, s: StrandGeometry) {
    val u = s.u
    drawRoundRect(s.shade, Offset(x - 1.0f * u, y - 1.2f * u), Size(3.0f * u, 4.2f * u), CornerRadius(1f * u))
    drawRoundRect(Brush.verticalGradient(GOLD_RAMP, y - 2f * u, y + 2f * u), Offset(x - 1.5f * u, y - 2f * u), Size(3f * u, 4f * u), CornerRadius(0.9f * u))
    drawLine(s.glint, Offset(x - 0.9f * u, y - 1.35f * u), Offset(x + 0.9f * u, y - 1.35f * u), 0.35f * u, StrokeCap.Round)
    drawLine(GOLD_LO, Offset(x - 1.5f * u, y + 0.3f * u), Offset(x + 1.5f * u, y + 0.3f * u), 0.3f * u)
}

private fun DrawScope.mizuhiki(x: Float, y: Float, tilt: Float, s: StrandGeometry) {
    val u = s.u
    rotate(tilt, Offset(x, y)) {
        translate(0.7f * u, 1.2f * u) { knot(x, y, u, s.shade, Color.Transparent) }
        knot(x, y, u, VERM, GOLD_HI)
        drawRoundRect(Brush.verticalGradient(GOLD_RAMP, y - 0.9f * u, y + 0.9f * u), Offset(x - 1.0f * u, y - 0.9f * u), Size(2.0f * u, 1.8f * u), CornerRadius(0.35f * u))
        drawLine(GOLD_LO, Offset(x - 0.6f * u, y - 0.9f * u), Offset(x + 0.1f * u, y + 0.9f * u), 0.25f * u)
        drawLine(GOLD_LO, Offset(x, y - 0.9f * u), Offset(x + 0.7f * u, y + 0.9f * u), 0.25f * u)
        drawLine(s.glint, Offset(x - 0.7f * u, y - 0.55f * u), Offset(x + 0.6f * u, y - 0.55f * u), 0.2f * u, StrokeCap.Round)
    }
}

/** Awaji-style knot: three doubled-cord loops with alternating over/under crossings and two tails. */
private fun DrawScope.knot(x: Float, y: Float, u: Float, cord: Color, thread: Color) {
    cordLoop(x - 2.3f * u, y + 0.3f * u, 2.5f * u, 1.55f * u, -16f, 0f, 360f, cord, thread, u)
    cordLoop(x, y - 1.55f * u, 1.45f * u, 2.0f * u, 0f, 0f, 360f, cord, thread, u)
    cordLoop(x + 2.3f * u, y + 0.3f * u, 2.5f * u, 1.55f * u, 16f, 0f, 360f, cord, thread, u)
    cordLoop(x - 2.3f * u, y + 0.3f * u, 2.5f * u, 1.55f * u, -16f, 0f, 40f, cord, thread, u)
    cordLoop(x, y - 1.55f * u, 1.45f * u, 2.0f * u, 0f, 105f, 50f, cord, thread, u)
    for (i in 0..1) {
        val sx = if (i == 0) -1f else 1f
        val a = Offset(x + 0.5f * sx * u, y + 0.8f * u); val b = Offset(x + 2.0f * sx * u, y + 4.0f * u)
        drawLine(cord, a, b, 1.0f * u, StrokeCap.Round)
        drawLine(thread, a, b, 0.3f * u, StrokeCap.Round)
    }
}

private fun DrawScope.cordLoop(cx: Float, cy: Float, rx: Float, ry: Float, deg: Float, start: Float, sweep: Float, cord: Color, thread: Color, u: Float) {
    rotate(deg, Offset(cx, cy)) {
        val i = 0.32f * u
        drawArc(cord, start, sweep, false, Offset(cx - rx, cy - ry), Size(rx * 2f, ry * 2f), style = Stroke(1.05f * u, cap = StrokeCap.Round))
        drawArc(thread, start, sweep, false, Offset(cx - rx + i, cy - ry + i), Size(rx * 2f - 2f * i, ry * 2f - 2f * i), style = Stroke(0.3f * u, cap = StrokeCap.Round))
    }
}

// ── Garden: moss rill with a floating five-petal sakura ──
private fun DrawScope.garden(s: StrandGeometry) {
    val u = s.u
    fun yAt(p: Float) = s.cy + 0.6f * u + (1.5f * sin(p * 17f + 0.6f) + 0.6f * sin(p * 43f + 2.1f)) * u
    val path = paths.get()!!.main.apply { reset() }
    for (i in 0..96) { val p = i / 96f; if (i == 0) path.moveTo(s.l, yAt(p)) else path.lineTo(s.l + s.w * p, yAt(p)) }
    translate(0.3f * u, 1.0f * u) { drawPath(path, MOSS_DEEP.copy(alpha = if (s.ink) 0.5f else 0.28f), style = Stroke(3.2f * u, cap = StrokeCap.Round)) }
    halves(s) { done ->
        drawPath(path, if (done) WATER else WATER_REST, style = Stroke(if (done) 1.4f * u else 0.9f * u, cap = StrokeCap.Round))
        if (done) translate(0f, -0.45f * u) { drawPath(path, s.glint.copy(alpha = 0.55f), style = Stroke(0.35f * u)) }
    }
    if (s.t > 0.01f) {
        val period = 16f * u
        val flow = period - (s.sec * 2f * u) % period
        drawPath(path, s.glint.copy(alpha = 0.5f * s.t), style = Stroke(0.6f * u, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(1.6f * u, 14.4f * u), flow)))
    }
    if (!s.known) return
    val by = yAt(s.f) + sin(s.ph(30)) * 0.35f * u * s.t
    val rip = s.cycle(4f)
    if (s.t > 0.01f) {
        val rr = (4.6f + rip * 4.2f) * u
        drawOval(s.glint.copy(alpha = 0.4f * (1f - rip) * s.t), Offset(s.ax - rr, by - rr * 0.42f), Size(rr * 2f, rr * 0.84f), style = Stroke(0.35f * u))
    }
    drawOval(s.glint.copy(alpha = 0.5f), Offset(s.ax + 2.2f * u, by + 1.7f * u), Size(3.4f * u, 0.7f * u))
    blossom(s.ax, by, (12f + 9f * sin(s.ph(8)) * s.t) / THREAD_DEG, s)
}

private fun DrawScope.blossom(x: Float, y: Float, rot: Float, s: StrandGeometry) {
    val u = s.u
    val p = paths.get()!!.detail.apply { reset() }
    for (i in 0..4) p.petal(x, y, rot + i * (THREAD_TAU / 5f) - THREAD_TAU / 4f, u, 0.72f)
    translate(0.6f * u, 1.1f * u) { drawPath(p, MOSS_DEEP.copy(alpha = if (s.ink) 0.45f else 0.25f)) }
    drawPath(p, Brush.radialGradient(SAKURA_RAMP, Offset(x, y), 4.4f * u))
    drawPath(p, SAKURA_EDGE.copy(alpha = 0.7f), style = Stroke(0.3f * u))
    for (i in 0..4) {
        val a = rot + i * (THREAD_TAU / 5f) - THREAD_TAU / 4f + THREAD_TAU / 10f
        val e = Offset(x + cos(a) * 1.5f * u, y + sin(a) * 1.5f * u * 0.72f)
        drawLine(SAKURA_EDGE, Offset(x, y), e, 0.22f * u)
        drawCircle(STAMEN, 0.32f * u, e)
    }
    drawCircle(SAKURA_HEART, 0.6f * u, Offset(x, y))
}

/** Notched cherry petal in local (along, side) units, squashed vertically so it lies flat on water. */
private fun Path.petal(cx: Float, cy: Float, th: Float, k: Float, squash: Float) {
    val c = cos(th); val sn = sin(th)
    fun x(a: Float, b: Float) = cx + (a * c - b * sn) * k
    fun y(a: Float, b: Float) = cy + (a * sn + b * c) * k * squash
    moveTo(x(0f, 0f), y(0f, 0f))
    cubicTo(x(1.2f, -1.7f), y(1.2f, -1.7f), x(3.4f, -1.9f), y(3.4f, -1.9f), x(4.1f, -0.8f), y(4.1f, -0.8f))
    lineTo(x(3.35f, 0f), y(3.35f, 0f))
    lineTo(x(4.1f, 0.8f), y(4.1f, 0.8f))
    cubicTo(x(3.4f, 1.9f), y(3.4f, 1.9f), x(1.2f, 1.7f), y(1.2f, 1.7f), x(0f, 0f), y(0f, 0f))
    close()
}

// ── Table: carved hinoki dial arc, etched index, copper cursor ──
private fun DrawScope.table(s: StrandGeometry) {
    val u = s.u; val rise = 3.2f * u; val yb = s.cy + 2.8f * u
    fun yAt(p: Float) = yb - rise * 4f * p * (1f - p)
    fun slope(p: Float) = -rise * 4f * (1f - 2f * p) / s.w
    val path = paths.get()!!.main.apply { reset() }
    for (i in 0..48) { val p = i / 48f; if (i == 0) path.moveTo(s.l, yAt(p)) else path.lineTo(s.l + s.w * p, yAt(p)) }
    translate(0f, 0.75f * u) { drawPath(path, s.glint.copy(alpha = 0.5f), style = Stroke(0.5f * u, cap = StrokeCap.Round)) }
    drawPath(path, HINOKI_DARK.copy(alpha = if (s.ink) 0.85f else 0.6f), style = Stroke(1.7f * u, cap = StrokeCap.Round))
    halves(s) { done -> drawPath(path, if (done) COPPER else HINOKI, style = Stroke(if (done) 0.85f * u else 0.6f * u, cap = StrokeCap.Round)) }
    val etch = HINOKI_DARK.copy(alpha = if (s.ink) 0.9f else 0.65f)
    for (i in 0..20) {
        val p = i / 20f; val x = s.l + s.w * p; val y = yAt(p)
        val sl = slope(p); val n = sqrt(1f + sl * sl); val nx = sl / n; val ny = -1f / n
        val o = 1.5f * u; val e = o + (if (i % 10 == 0) 3.0f else if (i % 5 == 0) 2.0f else 1.1f) * u
        drawLine(etch, Offset(x + nx * o, y + ny * o), Offset(x + nx * e, y + ny * e), 0.45f * u, StrokeCap.Round)
        drawLine(s.glint.copy(alpha = 0.4f), Offset(x + nx * o + 0.4f * u, y + ny * o + 0.3f * u), Offset(x + nx * e + 0.4f * u, y + ny * e + 0.3f * u), 0.28f * u, StrokeCap.Round)
        if (i % 5 == 0) drawCircle(etch, 0.55f * u, Offset(x + nx * (e + 0.9f * u), y + ny * (e + 0.9f * u)), style = Stroke(0.3f * u))
    }
    if (!s.known) return
    val x = s.ax; val ay = yAt(s.f)
    rotate(atan(slope(s.f)) * THREAD_DEG, Offset(x, ay)) {
        val c = paths.get()!!.detail.apply {
            reset(); moveTo(x, ay - 2.4f * u); lineTo(x + 1.5f * u, ay + 0.2f * u)
            cubicTo(x + 1.7f * u, ay + 2.6f * u, x + 0.9f * u, ay + 4.0f * u, x, ay + 4.2f * u)
            cubicTo(x - 0.9f * u, ay + 4.0f * u, x - 1.7f * u, ay + 2.6f * u, x - 1.5f * u, ay + 0.2f * u); close()
        }
        translate(0.6f * u, 0.8f * u) { drawPath(c, s.shade) }
        drawPath(c, Brush.horizontalGradient(COPPER_RAMP, x - 1.6f * u, x + 1.6f * u))
        drawPath(c, COPPER_DEEP, style = Stroke(0.3f * u))
        drawLine(s.glint.copy(alpha = 0.55f + 0.25f * s.t * sin(s.ph(15))), Offset(x - 0.55f * u, ay - 0.9f * u), Offset(x - 0.55f * u, ay + 2.8f * u), 0.3f * u, StrokeCap.Round)
        drawCircle(COPPER_DEEP, 0.6f * u, Offset(x, ay + 1.9f * u))
        drawCircle(s.glint.copy(alpha = 0.8f), 0.22f * u, Offset(x - 0.2f * u, ay + 1.7f * u))
    }
}

// ── Rail: twin inlaid satin-brass rails, machined clasp ──
private fun DrawScope.rail(s: StrandGeometry) {
    val u = s.u
    for (i in 0..1) {
        val y = s.cy + (i * 2 - 1) * 2.4f * u
        drawLine(s.shade, Offset(s.l, y + 0.55f * u), Offset(s.r, y + 0.55f * u), 1.5f * u)
        halves(s) { done -> drawLine(if (done) BRASS_LIT else BRASS_SATIN, Offset(s.l, y), Offset(s.r, y), 1.0f * u) }
        drawLine(s.glint.copy(alpha = 0.5f), Offset(s.l, y - 0.38f * u), Offset(s.r, y - 0.38f * u), 0.28f * u)
        if (s.t > 0.01f) {
            val c = s.cycle(10f) + i * 0.08f
            val sx = s.l - 16f * u + (s.w + 32f * u) * (c - floor(c))
            val a0 = max(s.l, sx - 14f * u); val a1 = min(s.r, sx + 14f * u)
            if (a1 > a0) drawLine(Brush.horizontalGradient(listOf(Color.Transparent, s.glint.copy(alpha = 0.6f * s.t), Color.Transparent), sx - 14f * u, sx + 14f * u), Offset(a0, y), Offset(a1, y), 0.9f * u)
        }
    }
    for (i in 0..1) {
        val ex = if (i == 0) s.l else s.r
        drawRoundRect(Brush.verticalGradient(BRASS_RAMP, s.cy - 3.6f * u, s.cy + 3.6f * u), Offset(ex - 0.9f * u, s.cy - 3.6f * u), Size(1.8f * u, 7.2f * u), CornerRadius(0.6f * u))
    }
    if (!s.known) return
    val x = s.ax; val hw = 3.0f * u; val top = s.cy - 4.4f * u; val body = Size(hw * 2f, 8.8f * u); val rr = CornerRadius(1.2f * u)
    drawRoundRect(s.shade, Offset(x - hw + 0.7f * u, top + 1.0f * u), body, rr)
    drawRoundRect(Brush.horizontalGradient(BRASS_RAMP, x - hw, x + hw), Offset(x - hw, top), body, rr)
    drawRoundRect(s.glint.copy(alpha = 0.45f + 0.2f * s.t * sin(s.ph(10))), Offset(x - hw + 0.5f * u, top + 0.5f * u), Size(hw * 2f - u, 7.8f * u), CornerRadius(0.8f * u), style = Stroke(0.3f * u))
    drawRoundRect(BRASS_DEEP, Offset(x - hw, top), body, rr, style = Stroke(0.3f * u))
    drawLine(BRASS_DEEP.copy(alpha = 0.6f), Offset(x, s.cy - 1.3f * u), Offset(x, s.cy + 1.3f * u), 0.25f * u)
    for (i in 0..1) {
        val c = Offset(x, s.cy + (i * 2 - 1) * 2.4f * u)
        drawCircle(BRASS_DEEP, 0.95f * u, c)
        drawCircle(BRASS_LIT, 0.7f * u, c)
        drawLine(BRASS_DEEP, Offset(c.x - 0.6f * u, c.y - 0.35f * u), Offset(c.x + 0.6f * u, c.y + 0.35f * u), 0.25f * u)
    }
}

// ── Tide: refracted caustic bends and a glass bubble ──
private fun DrawScope.tide(s: StrandGeometry) {
    val u = s.u; val amp = (0.7f + 0.3f * s.t) * u
    val a = paths.get()!!.main.apply { reset() }; val b = paths.get()!!.detail.apply { reset() }
    for (i in 0..72) {
        val p = i / 72f; val x = s.l + s.w * p
        val y1 = s.cy + amp * (1.3f * sin(p * 19f + s.ph(7)) + 0.5f * sin(p * 47f - s.ph(13)))
        val y2 = s.cy - 1.8f * u + amp * 0.8f * sin(p * 29f - s.ph(9) + 1.3f)
        if (i == 0) { a.moveTo(x, y1); b.moveTo(x, y2) } else { a.lineTo(x, y1); b.lineTo(x, y2) }
    }
    translate(0f, 0.6f * u) { drawPath(a, DEEP_SEA.copy(alpha = if (s.ink) 0.35f else 0.25f), style = Stroke(1.6f * u, cap = StrokeCap.Round)) }
    halves(s) { done ->
        drawPath(a, CYAN.copy(alpha = if (done) 0.22f else 0.08f), style = Stroke(2.6f * u, cap = StrokeCap.Round))
        drawPath(a, (if (done) CYAN_LIT else CYAN).copy(alpha = if (done) 0.95f else 0.45f), style = Stroke(if (done) 0.8f * u else 0.55f * u, cap = StrokeCap.Round))
        drawPath(b, CYAN.copy(alpha = if (done) 0.45f else 0.2f), style = Stroke(0.4f * u, cap = StrokeCap.Round))
    }
    if (!s.known) return
    val r = 3.5f * u; val x = s.ax; val y = s.cy + sin(s.ph(24)) * 0.5f * u * s.t; val c = Offset(x, y)
    drawCircle(DEEP_SEA.copy(alpha = if (s.ink) 0.35f else 0.28f), r + 0.45f * u, c, style = Stroke(0.5f * u))
    drawCircle(Brush.radialGradient(BUBBLE_RAMP, Offset(x + 0.6f * u, y + 0.8f * u), r * 1.05f), r, c)
    drawCircle(s.glint.copy(alpha = 0.7f), r, c, style = Stroke(0.35f * u))
    rotate(-30f, c) { drawOval(Color.White.copy(alpha = 0.9f), Offset(x - 1.9f * u, y - 2.5f * u), Size(1.9f * u, 0.9f * u)) }
    val ir = r - 0.7f * u
    drawArc(Color.White.copy(alpha = 0.45f), 20f, 70f, false, Offset(x - ir, y - ir), Size(ir * 2f, ir * 2f), style = Stroke(0.35f * u, cap = StrokeCap.Round))
    drawCircle(CYAN_LIT.copy(alpha = 0.6f), 0.3f * u, Offset(x + 1.6f * u, y + 1.5f * u))
    if (s.t < 0.01f) return
    val k = s.cycle(3f); val al = s.t * sin(k * THREAD_TAU / 2f)
    val bx = x + 1.3f * u + sin(k * THREAD_TAU) * 0.5f * u; val by = y - r - 0.6f * u - k * 2.6f * u
    drawCircle(s.glint.copy(alpha = 0.75f * al), 0.75f * u, Offset(bx, by), style = Stroke(0.25f * u))
    drawCircle(Color.White.copy(alpha = 0.9f * al), 0.22f * u, Offset(bx - 0.25f * u, by - 0.25f * u))
}

// ── Pixel: pixel-snapped scan cells and a crisp sprite heart ──
private fun DrawScope.pixel(s: StrandGeometry) {
    val u = s.u
    fun snap(v: Float) = v.roundToInt().toFloat()
    val cell = max(2f, snap(1.6f * u)); val gap = max(1f, snap(0.7f * u)); val pitch = cell + gap
    val n = floor((s.w + gap) / pitch).toInt()
    val x0 = snap(s.l + (s.w + gap - n * pitch) / 2f); val xe = x0 + n * pitch
    val xs = x0 + (if (s.known) (s.f * n).roundToInt() else 0) * pitch
    val yc = snap(s.cy - cell / 2f) + cell / 2f
    val hp = max(1f, snap(1.15f * u)); val sh = max(1f, snap(0.4f * u))
    val hx = snap(s.ax - 3.5f * hp); val hy = snap(s.cy - 3f * hp)
    val dash = PathEffect.dashPathEffect(floatArrayOf(cell, gap), 0f)
    val rest = if (s.ink) Color(0xFF6A7BA0).copy(alpha = 0.55f) else Color(0xFF26304D).copy(alpha = 0.42f)
    fun DrawScope.cells() {
        translate(sh, sh) { drawLine(s.shade, Offset(x0, yc), Offset(xe, yc), cell, pathEffect = dash) }
        drawLine(rest, Offset(xs, yc), Offset(xe, yc), cell, pathEffect = dash)
        if (xs <= x0) return
        drawLine(PIX_ON, Offset(x0, yc), Offset(xs, yc), cell, pathEffect = dash)
        if (s.t < 0.01f) return
        val sx = x0 - 24f * u + (xe - x0 + 48f * u) * s.cycle(6f)
        drawLine(Brush.horizontalGradient(listOf(Color.Transparent, PIX_SCAN.copy(alpha = 0.8f * s.t), Color.Transparent), sx - 18f * u, sx + 18f * u), Offset(x0, yc), Offset(xs, yc), cell, pathEffect = dash)
    }
    if (!s.known) { cells(); return }
    clipRect(hx - gap, hy - gap, hx + 7f * hp + gap + sh, hy + 6f * hp + gap + sh, ClipOp.Difference) { cells() }
    for (pass in 0..1) for (row in 0..5) for (col in 0..6) {
        if (((HEART[row] shr (6 - col)) and 1) == 0) continue
        val o = if (pass == 0) sh else 0f
        val c = when {
            pass == 0 -> s.shade
            col == 1 && (row == 1 || row == 2) -> HEART_HI
            row == 5 || (row >= 3 && col >= 4) -> HEART_DEEP
            else -> HEART_RED
        }
        drawRect(c, Offset(hx + col * hp + o, hy + row * hp + o), Size(hp, hp))
    }
}

private const val THREAD_TAU = 6.2831855f
private const val THREAD_DEG = 57.29578f
private val VERM = Color(0xFFD63F26)
private val VERM_REST = Color(0xFFA8503E)
private val VERM_DEEP = Color(0xFF7E1F12)
private val VERM_LIT = Color(0xFFFFA07A)
private val SUN_SHADOW = Color(0xFF4A2410)
private val GOLD_HI = Color(0xFFF7E3A4)
private val GOLD_LO = Color(0xFF8C6423)
private val GOLD_RAMP = listOf(GOLD_HI, Color(0xFFD2A64C), GOLD_LO)
private val MOSS_DEEP = Color(0xFF2C4A26)
private val WATER = Color(0xFFE4F5F1)
private val WATER_REST = Color(0xFFB7D3CB)
private val SAKURA_RAMP = listOf(Color(0xFFFFFBFB), Color(0xFFFBD9E1), Color(0xFFF2AFC1))
private val SAKURA_EDGE = Color(0xFFD9879C)
private val SAKURA_HEART = Color(0xFFC2456A)
private val STAMEN = Color(0xFFE9C46A)
private val HINOKI = Color(0xFFEAD3A8)
private val HINOKI_DARK = Color(0xFF5E3D1E)
private val COPPER = Color(0xFFC0703F)
private val COPPER_DEEP = Color(0xFF6E3516)
private val COPPER_RAMP = listOf(Color(0xFF8A4520), Color(0xFFF0B184), Color(0xFFC0703F), Color(0xFF7A3B1A))
private val BRASS_LIT = Color(0xFFE8C778)
private val BRASS_SATIN = Color(0xFFB59A5C)
private val BRASS_DEEP = Color(0xFF6B5324)
private val BRASS_RAMP = listOf(Color(0xFF8E7234), Color(0xFFF3DC9C), Color(0xFFC9A75A), Color(0xFF7D6229))
private val CYAN = Color(0xFF5FD8EA)
private val CYAN_LIT = Color(0xFFC8FAFF)
private val DEEP_SEA = Color(0xFF0B3340)
private val BUBBLE_RAMP = listOf(Color(0x00FFFFFF), Color(0x0FBFF6FF), Color(0x2E9FEFFF), Color(0x80FFFFFF))
private val PIX_ON = Color(0xFF47E6FF)
private val PIX_SCAN = Color(0xFFD8FBFF)
private val HEART_RED = Color(0xFFFF4D7A)
private val HEART_HI = Color(0xFFFFD1DE)
private val HEART_DEEP = Color(0xFFC4204F)
private val HEART = intArrayOf(0b0110110, 0b1111111, 0b1111111, 0b0111110, 0b0011100, 0b0001000)
