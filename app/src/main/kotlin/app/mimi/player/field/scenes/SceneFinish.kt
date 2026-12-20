package app.mimi.player.field.scenes

import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import kotlin.math.cos
import kotlin.math.sin

private fun ink(n: Boolean, vararg c: Long) =
    SceneInk(n, Color(c[0]), Color(c[1]), Color(c[2]), Color(c[3]), Color(c[4]), Color(c[5]), Color(c[6]))

internal fun sceneInk(scene: ShelfScene, dark: Boolean): SceneInk = when (scene) {
    ShelfScene.Table -> if (dark) ink(true, 0xFF150C0A, 0xFF251512, 0xFFF4E8D5, 0xFFB9A389, 0xFFE5512F, 0xFF4A3025, 0xFFC0934F)
    else ink(false, 0xFFEEE1C7, 0xFFF9F1E0, 0xFF2A1D13, 0xFF6A5540, 0xFFBF331B, 0xFFCDB792, 0xFF93703A)
    ShelfScene.Garden -> if (dark) ink(true, 0xFF0E1611, 0xFF19231C, 0xFFE9EEDF, 0xFFA2AF9D, 0xFF93ADDA, 0xFF2D3A30, 0xFF82B06A)
    else ink(false, 0xFFEDEFE2, 0xFFFBF8EE, 0xFF1E2921, 0xFF59675A, 0xFF2C4A7C, 0xFFC7CCB4, 0xFF587F44)
    ShelfScene.Rail -> if (dark) ink(true, 0xFF140E0A, 0xFF241912, 0xFFF2E7D7, 0xFFB49C82, 0xFFDDB666, 0xFF45311F, 0xFFC99A45)
    else ink(true, 0xFF1D140E, 0xFF2D2017, 0xFFF4EADB, 0xFFBCA58B, 0xFFE2BD6E, 0xFF4E3826, 0xFFCFA14C)
    ShelfScene.Wind -> if (dark) ink(true, 0xFF0D1323, 0xFF172039, 0xFFECEAF4, 0xFFA3A9C4, 0xFFE55B3F, 0xFF2B3555, 0xFF8F82DA)
    else ink(false, 0xFFF3EEE2, 0xFFFFFBF3, 0xFF1A2241, 0xFF5B6380, 0xFFC4321E, 0xFFD3C9B5, 0xFF3A4C9E)
    ShelfScene.Pixel -> if (dark) ink(true, 0xFF140A29, 0xFF221042, 0xFFF5EEFF, 0xFFB9A7DA, 0xFF26E3D2, 0xFF3C2470, 0xFFFF4F8E)
    else ink(true, 0xFF1A0E35, 0xFF2A1550, 0xFFF7F1FF, 0xFFC2B1E2, 0xFF2BEAD8, 0xFF452A7C, 0xFFFF5C96)
    ShelfScene.Tide -> if (dark) ink(true, 0xFF041C28, 0xFF0A2C3A, 0xFFE2F7F5, 0xFF8EBEC4, 0xFF3FD8D0, 0xFF184455, 0xFFDDB65E)
    else ink(false, 0xFFDDF4F2, 0xFFF6FDFC, 0xFF0A3240, 0xFF3C6C76, 0xFF0A8796, 0xFFA9D6D6, 0xFFB98E34)
    else -> if (dark) ink(true, 0xFF121214, 0xFF1E1E22, 0xFFEDEDF0, 0xFFA2A2AA, 0xFF8AB4F8, 0xFF2E2E34, 0xFFC8A8F0)
    else ink(false, 0xFFF4F3F0, 0xFFFFFFFF, 0xFF1B1B1F, 0xFF62626A, 0xFF2F5FD0, 0xFFDCDBD6, 0xFF7A52C0)
}

@Composable
internal fun SceneFinish(scene: ShelfScene, paint: SceneInk, player: Boolean, modifier: Modifier = Modifier) {
    Spacer(modifier.drawWithCache {
        val path = Path()
        onDrawBehind {
            if (size.width > 1f && size.height > 1f && (player || scene==ShelfScene.Pixel)) when (scene) {
                ShelfScene.Table -> table(paint, player)
                ShelfScene.Garden -> garden(paint, player)
                ShelfScene.Rail -> rail(paint, player)
                ShelfScene.Wind -> wind(paint, player, path)
                ShelfScene.Pixel -> pixel(paint, player)
                ShelfScene.Tide -> tide(paint, player, path)
                else -> Unit
            }
        }
    })
}

private val DrawScope.unit: Float get() = size.width / 424f
private val DrawScope.disc: Offset get() = Offset(size.width / 2f, size.height * 0.50f)
private val DrawScope.rad: Float get() = minOf(size.width * .425f, size.height * .418f)
private val SceneInk.paper: Color get() = if (night) ink.fade(0.82f) else face
private val SceneInk.glint: Color get() = if (night) ink else Color.White
private fun Color.fade(v: Float) = copy(alpha = alpha * v)
private fun polar(c: Offset, r: Float, deg: Float): Offset {
    val t = Math.toRadians(deg.toDouble())
    return Offset(c.x + r * cos(t).toFloat(), c.y + r * sin(t).toFloat())
}
private fun DrawScope.ring(c: Color, o: Offset, r: Float, w: Float) = drawCircle(c, r, o, style = Stroke(w))

private fun DrawScope.table(p: SceneInk, player: Boolean) {
    val u = unit; val w = size.width; val h = size.height
    if (player) {
        val c = disc; val r = rad
        drawCircle(Brush.radialGradient(listOf(p.detail.fade(0.2f), p.detail.fade(0f)), c, r * 1.32f), r * 1.32f, c)
        dial(c, r * 1.03f, r * 1.13f, 0f, p, u)
        bronze(Offset(24f * u, h * 0.79f), p, u); bronze(Offset(w - 24f * u, h * 0.79f), p, u)
    } else {
        for (i in 0..4) {
            val x = (3f + i * 3.4f) * u
            drawLine(p.line.fade(0.7f - i * 0.12f), Offset(x, h * 0.14f), Offset(x, h * 0.84f), 0.6f * u)
        }
        dial(Offset(w + 30f * u, h * 0.5f), 32f * u, 70f * u, 120f, p, u)
        bronze(Offset(22f * u, h * 0.8f), p, u)
    }
}

private fun DrawScope.dial(c: Offset, inner: Float, outer: Float, turn: Float, p: SceneInk, u: Float) {
    drawCircle(p.face.fade(if (p.night) 0.4f else 0.6f), outer, c)
    for (i in 0..3) ring(p.detail.fade(0.62f - i * 0.12f), c, inner + (outer - inner) * i / 3f, (1.3f - i * 0.25f) * u)
    for (i in 0 until 72) {
        val major = i % 6 == 0
        drawLine(p.detail.fade(if (major) 0.6f else 0.26f), polar(c, outer + 3f * u, i * 5f), polar(c, outer + (if (major) 10f else 6f) * u, i * 5f), 0.8f * u)
    }
    val mid = (inner + outer) / 2f; val hole = (outer - inner) * 0.3f
    for (i in 0 until 10) {
        val o = polar(c, mid, turn + 92f + i * 29f)
        drawCircle(p.ground.fade(0.55f), hole, o); ring(p.detail.fade(0.6f), o, hole, 0.9f * u)
    }
    val tip = polar(c, outer + 13f * u, turn + 60f)
    drawLine(p.accent, polar(c, mid, turn + 60f), tip, 2.6f * u, StrokeCap.Round)
    drawCircle(p.accent, 2.4f * u, tip)
}

private fun DrawScope.bronze(o: Offset, p: SceneInk, u: Float) {
    for (i in 1..3) ring(p.detail.fade(0.75f - i * 0.15f), o, i * 3.6f * u, 0.9f * u)
    drawCircle(p.accent, 1.4f * u, o)
}

private val LEAF = floatArrayOf(-12f, -3f, -25f, -20f, 6f, 35f, -31f, -2f, -15f, -41f, 9f, 40f, -50f, 4f, -35f, -59f, 13f, 20f, -25f, -9f, -65f)

private fun DrawScope.garden(p: SceneInk, player: Boolean) {
    val u = unit; val w = size.width; val h = size.height
    if (player) {
        for (i in 1..6) ring(p.line.fade(0.8f - i * 0.11f), disc, rad + i * 7f * u, 0.8f * u)
        branch(Offset(w, h * 0.13f), p, u); slips(Offset(20f * u, h * 0.115f), p, u)
        stone(Offset(30f * u, h * 0.77f), p, u); ripples(Offset(w - 44f * u, h * 0.75f), p, u)
    } else {
        branch(Offset(w, h * 0.14f), p, u); slips(Offset(15f * u, h * 0.14f), p, u)
        stone(Offset(18f * u, h * 0.8f), p, u); ripples(Offset(w - 20f * u, h * 0.6f), p, u)
    }
}

private fun DrawScope.branch(o: Offset, p: SceneInk, u: Float) {
    val elbow = o + Offset(-34f * u, 2f * u)
    drawCircle(p.detail.fade(0.12f), 20f * u, elbow)
    drawLine(p.quiet.fade(0.55f), o, elbow, 1.5f * u, StrokeCap.Round)
    drawLine(p.quiet.fade(0.5f), elbow, o + Offset(-62f * u, 12f * u), 1f * u, StrokeCap.Round)
    for (i in LEAF.indices step 3) {
        val at = o + Offset(LEAF[i] * u, LEAF[i + 1] * u)
        rotate(LEAF[i + 2], at) { drawOval(p.detail.fade(if (i % 2 == 0) 0.6f else 0.85f), at - Offset(5f * u, 2.2f * u), Size(10f * u, 4.4f * u)) }
    }
}

private fun DrawScope.slips(o: Offset, p: SceneInk, u: Float) {
    for (k in 0..1) {
        val top = o + Offset(k * 13f * u, k * 10f * u); val tag = top + Offset(0f, 12f * u)
        drawLine(p.quiet.fade(0.55f), top, tag, 0.6f * u)
        rotate(if (k == 0) -4f else 3f, top) {
            drawRect(p.paper, tag - Offset(4.5f * u, 0f), Size(9f * u, 26f * u))
            drawRect(p.line, tag - Offset(4.5f * u, 0f), Size(9f * u, 26f * u), style = Stroke(0.6f * u))
            if (k == 0) drawOval(p.detail.fade(0.8f), tag + Offset(-2.2f * u, 14f * u), Size(4.4f * u, 7f * u))
            else drawLine(p.accent.fade(0.8f), tag + Offset(0f, 6f * u), tag + Offset(0f, 20f * u), 0.9f * u)
        }
    }
}

private fun DrawScope.stone(o: Offset, p: SceneInk, u: Float) {
    val m = p.detail
    drawOval(p.quiet.fade(0.3f), o - Offset(14f * u, 8f * u), Size(30f * u, 17f * u))
    drawOval(p.glint.fade(0.12f), o - Offset(9f * u, 7f * u), Size(16f * u, 4f * u))
    drawOval(m.fade(0.55f), o + Offset(-18f * u, 4f * u), Size(22f * u, 10f * u))
    drawOval(m.fade(0.4f), o + Offset(2f * u, 5f * u), Size(18f * u, 8f * u))
    drawOval(m.fade(0.7f), o + Offset(-10f * u, -9f * u), Size(13f * u, 6f * u))
    for (i in 0..4) drawCircle(m.fade(0.6f), 0.9f * u, o + Offset((-14f + i * 7f) * u, (11f + (i % 2) * 2f) * u))
}

private fun DrawScope.ripples(o: Offset, p: SceneInk, u: Float) {
    for (i in 0..2) {
        val rx = (7f + i * 8f) * u; val ry = rx * 0.36f
        drawOval(p.accent.fade(0.5f - i * 0.14f), o - Offset(rx, ry), Size(rx * 2f, ry * 2f), style = Stroke(0.8f * u))
    }
    rotate(-20f, o) { drawOval(p.detail.fade(0.8f), o + Offset(-12f * u, -6f * u), Size(8f * u, 3.6f * u)) }
}

private fun DrawScope.rail(p: SceneInk, player: Boolean) {
    val u = unit; val w = size.width; val h = size.height
    if (player) {
        val c = disc; val r = rad; val y0 = c.y - r - 26f * u; val y1 = c.y + r + 26f * u
        ring(p.line, c, r + 9f * u, 6f * u); ring(p.detail.fade(0.75f), c, r + 9f * u, 0.7f * u)
        track(Offset(40f * u, y0), Offset(w - 40f * u, y0), Offset(0f, -5f * u), p, u)
        track(Offset(40f * u, y1), Offset(w - 40f * u, y1), Offset(0f, 5f * u), p, u)
        bend(Offset(24f * u, y0), 180f, p, u); bend(Offset(w - 56f * u, y0), 270f, p, u)
        bend(Offset(24f * u, y1 - 32f * u), 90f, p, u); bend(Offset(w - 56f * u, y1 - 32f * u), 0f, p, u)
        for (x in floatArrayOf(24f * u, w - 24f * u)) { screw(Offset(x, y0 + 16f * u), p, u); screw(Offset(x, y1 - 16f * u), p, u) }
        plate(Offset(w / 2f, y0), false, p, u); plate(Offset(w / 2f, y1), false, p, u)
    } else {
        val y0 = h * 0.13f; val y1 = h * 0.84f
        track(Offset(12f * u, y0 + 16f * u), Offset(12f * u, y1 - 16f * u), Offset(5f * u, 0f), p, u)
        track(Offset(w - 12f * u, y0 + 16f * u), Offset(w - 12f * u, y1 - 16f * u), Offset(-5f * u, 0f), p, u)
        bend(Offset(12f * u, y0), 180f, p, u); bend(Offset(w - 44f * u, y0), 270f, p, u)
        bend(Offset(12f * u, y1 - 32f * u), 90f, p, u); bend(Offset(w - 44f * u, y1 - 32f * u), 0f, p, u)
        for (x in floatArrayOf(28f * u, w - 28f * u)) { screw(Offset(x, y0), p, u); screw(Offset(x, y1), p, u) }
        plate(Offset(12f * u, h * 0.38f), true, p, u); plate(Offset(w - 12f * u, h * 0.6f), true, p, u)
    }
}

private fun DrawScope.track(a: Offset, b: Offset, inlay: Offset, p: SceneInk, u: Float) {
    drawLine(p.line, a, b, 5f * u, StrokeCap.Round)
    drawLine(p.accent.fade(0.8f), a, b, 1.3f * u)
    drawLine(p.detail.fade(0.55f), a + inlay, b + inlay, 0.6f * u)
    val d = b - a; val n = Offset(-d.y, d.x) / d.getDistance() * 3.4f * u
    for (q in floatArrayOf(0.004f, 0.02f, 0.98f, 0.996f)) { val m = a + d * q; drawLine(p.detail.fade(0.7f), m - n, m + n, 0.6f * u) }
}

private fun DrawScope.bend(tl: Offset, start: Float, p: SceneInk, u: Float) {
    val s = Size(32f * u, 32f * u)
    drawArc(p.line, start, 90f, false, tl, s, style = Stroke(5f * u, cap = StrokeCap.Round))
    drawArc(p.accent.fade(0.8f), start, 90f, false, tl, s, style = Stroke(1.3f * u))
}

private fun DrawScope.screw(o: Offset, p: SceneInk, u: Float) {
    drawCircle(p.accent, 2.6f * u, o); ring(p.ground.fade(0.5f), o, 2.6f * u, 0.5f * u)
    drawLine(p.ground.fade(0.7f), o + Offset(-1.6f * u, 1f * u), o + Offset(1.6f * u, -1f * u), 0.6f * u)
}

private fun DrawScope.plate(o: Offset, vertical: Boolean, p: SceneInk, u: Float) {
    val s = if (vertical) Size(8f * u, 26f * u) else Size(26f * u, 8f * u)
    val tl = o - Offset(s.width / 2f, s.height / 2f); val cr = CornerRadius(1.5f * u)
    drawRoundRect(p.detail.fade(0.85f), tl, s, cr)
    drawRoundRect(p.ground.fade(0.4f), tl, s, cr, style = Stroke(0.5f * u))
    val d = if (vertical) Offset(0f, 8f * u) else Offset(8f * u, 0f)
    screw(o - d, p, u); screw(o + d, p, u)
}

private fun DrawScope.wind(p: SceneInk, player: Boolean, path: Path) {
    val u = unit; val w = size.width; val h = size.height; val y = h * 0.118f
    for (s in floatArrayOf(0f, w * 0.76f)) {
        drawLine(p.quiet.fade(0.4f), Offset(s, y), Offset(s + w * 0.24f, y), 2.6f * u)
        drawLine(p.quiet.fade(0.16f), Offset(s, y + 3.5f * u), Offset(s + w * 0.24f, y + 3.5f * u), 0.8f * u)
    }
    if (player) {
        chime(Offset(w * 0.09f, y), 24f * u, p, u, path); chime(Offset(w * 0.2f, y), 10f * u, p, u, path)
        chime(Offset(w * 0.88f, y), 17f * u, p, u, path)
        ring(p.detail.fade(0.12f), disc, rad + 14f * u, 12f * u); ring(p.detail.fade(0.3f), disc, rad + 22f * u, 0.6f * u)
        glories(Offset(0f, h * 0.78f), 1f, p, u); glories(Offset(w, h * 0.8f), -1f, p, u)
    } else {
        chime(Offset(w * 0.075f, y), 26f * u, p, u, path); chime(Offset(w * 0.925f, y), 12f * u, p, u, path)
        glories(Offset(w, h * 0.79f), -1f, p, u)
    }
}

private fun DrawScope.chime(top: Offset, drop: Float, p: SceneInk, u: Float, path: Path) {
    val x = top.x; val y = top.y + drop; val bw = 9f * u; val bh = 13f * u; val k = top.y + 6f * u
    drawLine(p.quiet.fade(0.7f), top, Offset(x, y), 0.6f * u)
    drawCircle(p.accent, 1.7f * u, Offset(x - 1.2f * u, k - u)); drawCircle(p.accent, 1.7f * u, Offset(x + 1.2f * u, k - u))
    drawLine(p.accent, Offset(x, k), Offset(x - 2.5f * u, k + 4f * u), 0.7f * u)
    drawLine(p.accent, Offset(x, k), Offset(x + 2.5f * u, k + 4f * u), 0.7f * u)
    path.reset(); path.moveTo(x - bw, y + bh)
    path.cubicTo(x - bw, y + bh * 0.15f, x - bw * 0.5f, y, x, y)
    path.cubicTo(x + bw * 0.5f, y, x + bw, y + bh * 0.15f, x + bw, y + bh); path.close()
    drawPath(path, Brush.verticalGradient(listOf(p.detail.fade(0.12f), p.detail.fade(0.32f)), y, y + bh))
    drawPath(path, p.detail.fade(0.65f), style = Stroke(0.7f * u))
    drawArc(p.accent.fade(0.7f), 200f, 140f, false, Offset(x - 3f * u, y + 5f * u), Size(6f * u, 5f * u), style = Stroke(0.8f * u))
    drawLine(p.glint.fade(0.55f), Offset(x - bw * 0.45f, y + bh * 0.3f), Offset(x - bw * 0.62f, y + bh * 0.82f), 0.9f * u, StrokeCap.Round)
    val tag = y + bh + 9f * u
    drawLine(p.quiet.fade(0.6f), Offset(x, y + bh * 0.4f), Offset(x, tag), 0.5f * u)
    drawCircle(p.quiet.fade(0.8f), 1.1f * u, Offset(x, y + bh + 1.5f * u))
    drawRect(p.paper, Offset(x - 3.4f * u, tag), Size(6.8f * u, 22f * u))
    drawRect(p.line, Offset(x - 3.4f * u, tag), Size(6.8f * u, 22f * u), style = Stroke(0.5f * u))
    drawLine(p.detail.fade(0.6f), Offset(x, tag + 5f * u), Offset(x, tag + 17f * u), 0.6f * u)
}

private fun DrawScope.glories(o: Offset, dir: Float, p: SceneInk, u: Float) {
    val vine = p.quiet.fade(0.45f); val knee = o + Offset(dir * 18f * u, -30f * u)
    drawLine(vine, o, knee, 0.8f * u); drawLine(vine, knee, o + Offset(dir * 8f * u, -58f * u), 0.7f * u)
    for (k in 0..2) {
        val at = o + Offset(dir * (8f + k * 7f) * u, -(14f + k * 15f) * u)
        rotate(dir * (30f - k * 25f), at) { drawOval(vine, at - Offset(5f * u, 2.6f * u), Size(10f * u, 5.2f * u)) }
    }
    glory(o + Offset(dir * 26f * u, -8f * u), 6.5f * u, p, u); glory(o + Offset(dir * 20f * u, -36f * u), 5f * u, p, u)
    drawOval(p.detail.fade(0.7f), o + Offset(dir * 8f * u - 1.8f * u, -64f * u), Size(3.6f * u, 7f * u))
}

private fun DrawScope.glory(c: Offset, r: Float, p: SceneInk, u: Float) {
    drawCircle(p.detail.fade(0.8f), r, c)
    for (i in 0 until 5) drawLine(p.paper.fade(0.55f), c, polar(c, r * 0.95f, i * 72f - 90f), 0.5f * u)
    drawCircle(p.paper, r * 0.3f, c)
}

private val HEART = intArrayOf(0b0110110, 0b1111111, 0b1111111, 0b0111110, 0b0011100, 0b0001000)
private val PIXEL_STEPS = intArrayOf(0, 0, 1, 0, 2, 0, 3, 0, 0, 1, 0, 2, 0, 3, 1, 1)
private val STARS = floatArrayOf(0.06f, 0.17f, 0.93f, 0.15f, 0.22f, 0.14f, 0.05f, 0.71f, 0.9f, 0.69f, 0.12f, 0.78f)

private fun DrawScope.pixel(p: SceneInk, player: Boolean) {
    val u = unit; val w = size.width; val h = size.height; val px = 3f * u
    for (i in STARS.indices step 2) star(Offset(w * STARS[i], h * STARS[i + 1]), px * if (i % 4 == 0) 1f else 0.7f, if (i % 4 == 0) p.accent.fade(0.8f) else p.ink.fade(0.6f))
    for (k in 0..3) steps(Offset(if (k % 2 == 0) 6f * u else w - 6f * u, if (k < 2) h * 0.125f else h * 0.845f), if (k % 2 == 0) 1 else -1, if (k < 2) 1 else -1, px, p.detail.fade(0.85f))
    if (player) {
        crt(p, u); heart(Offset(w - 40f * u, disc.y + rad + 34f * u), 2.6f * u, p)
        return
    }
    val x0 = 10f * u; val x1 = 24f * u; val y0 = h * 0.2f; val y1 = h * 0.78f
    drawLine(p.line, Offset(x0, y0), Offset(x0, y1), u); drawLine(p.line, Offset(x1, y0), Offset(x1, y1), u)
    for (i in 0..5) {
        val y = y0 + (y1 - y0) * (0.08f + i * 0.15f)
        drawRect((if (i % 2 == 0) p.accent else p.detail).fade(0.85f), Offset(x0 + 2f * u, y), Size(x1 - x0 - 4f * u, 4f * u))
        drawRect(p.glint.fade(0.5f), Offset(x0 + 2f * u, y), Size(x1 - x0 - 4f * u, 0.8f * u))
    }
    drawLine(p.accent, Offset(6f * u, y1), Offset(28f * u, y1), 1.6f * u)
    for (row in 0 until 14) for (col in 0..2) {
        val on = (col * 7 + row * 3) % 5 < 2
        drawRect((if (on) p.accent else p.line).fade(if (on) 0.75f else 0.6f), Offset(w - 22f * u + col * 4.5f * u, h * 0.32f + row * 4.5f * u), Size(3.2f * u, 3.2f * u))
    }
    heart(Offset(w - 30f * u, h * 0.72f), 2.6f * u, p)
}

private fun DrawScope.crt(p: SceneInk, u: Float) {
    val c = disc; val r = rad; val cr = CornerRadius(28f * u)
    val tl = Offset(size.width * 0.035f, c.y - r - 22f * u); val s = Size(size.width * 0.93f, 2f * r + 44f * u)
    val otl = tl - Offset(4f * u, 4f * u); val os = Size(s.width + 8f * u, s.height + 8f * u)
    drawRoundRect(p.ground.fade(0.9f), otl, os, CornerRadius(32f * u))
    drawRoundRect(p.line, otl, os, CornerRadius(32f * u), style = Stroke(1.6f * u))
    drawRoundRect(p.face.fade(0.78f), tl, s, cr)
    drawRoundRect(Brush.radialGradient(listOf(p.accent.fade(0.2f), p.accent.fade(0f)), c, r * 1.15f), tl, s, cr)
    var y = tl.y + 12f * u
    while (y < tl.y + s.height - 12f * u) {
        drawLine(p.ground.fade(0.4f), Offset(tl.x + 6f * u, y), Offset(tl.x + s.width - 6f * u, y), 0.7f * u); y += 3f * u
    }
    drawLine(p.ink.fade(0.22f), Offset(tl.x + cr.x, tl.y + u), Offset(tl.x + s.width - cr.x, tl.y + u), 1.4f * u)
    drawLine(p.ground.fade(0.7f), Offset(tl.x + cr.x, tl.y + s.height - u), Offset(tl.x + s.width - cr.x, tl.y + s.height - u), 1.6f * u)
    drawRoundRect(p.detail.fade(0.35f), tl, s, cr, style = Stroke(u))
}

private fun DrawScope.star(o: Offset, px: Float, c: Color) {
    drawRect(c, Offset(o.x - px * 1.5f, o.y - px / 2f), Size(px * 3f, px))
    drawRect(c, Offset(o.x - px / 2f, o.y - px * 1.5f), Size(px, px * 3f))
}

private fun DrawScope.steps(at: Offset, dx: Int, dy: Int, px: Float, c: Color) {
    for (i in PIXEL_STEPS.indices step 2) {
        val x = if (dx > 0) at.x + PIXEL_STEPS[i] * px else at.x - (PIXEL_STEPS[i] + 1) * px
        val y = if (dy > 0) at.y + PIXEL_STEPS[i + 1] * px else at.y - (PIXEL_STEPS[i + 1] + 1) * px
        drawRect(c, Offset(x, y), Size(px, px))
    }
}

private fun DrawScope.heart(o: Offset, px: Float, p: SceneInk) {
    for (row in HEART.indices) for (col in 0..6) if ((HEART[row] shr (6 - col)) and 1 == 1)
        drawRect(p.detail, Offset(o.x + col * px, o.y + row * px), Size(px, px))
    drawRect(p.glint.fade(0.8f), Offset(o.x + px, o.y + px), Size(px, px))
}

private val BUB = floatArrayOf(0f, 0f, 2.8f, 7f, -15f, 1.7f, -3f, -28f, 3.6f, 8f, -43f, 1.3f, 1f, -56f, 2.3f)

private fun DrawScope.tide(p: SceneInk, player: Boolean, path: Path) {
    val u = unit; val w = size.width; val h = size.height; val g = p.glint
    if (player) {
        val c = disc; val r = rad
        shaft(w * 0.5f, w * 0.56f, w * 0.28f, w * 0.44f, c.y, g, path)
        shaft(w * 0.62f, w * 0.65f, w * 0.58f, w * 0.68f, c.y, g, path)
        shaft(w * 0.72f, w * 0.79f, w * 0.8f, w * 0.97f, c.y, g, path)
        for (i in 0..2) ring(p.accent.fade(0.34f - i * 0.1f), c, r + (34f + i * 9f) * u, 0.8f * u)
        keyArc(c, r, p, u)
        bubbles(Offset(16f * u, h * 0.6f), p, u); bubbles(Offset(w - 18f * u, h * 0.34f), p, u)
        porthole(Offset(26f * u, h * 0.17f), p, u)
    } else {
        shaft(w * 0.8f, w * 0.85f, w * 0.9f, w * 0.98f, h * 0.46f, g, path)
        shaft(w * 0.9f, w * 0.92f, w * 0.97f, w * 1.02f, h * 0.38f, g, path)
        bubbles(Offset(14f * u, h * 0.62f), p, u)
        keyEdge(w - 20f * u, h * 0.42f, h * 0.7f, p, u)
        porthole(Offset(22f * u, h * 0.16f), p, u)
    }
    waves(h * 0.805f, p, u, path)
}

private fun DrawScope.shaft(a: Float, b: Float, c: Float, d: Float, bottom: Float, light: Color, path: Path) {
    path.reset(); path.moveTo(a, 0f); path.lineTo(b, 0f); path.lineTo(d, bottom); path.lineTo(c, bottom); path.close()
    drawPath(path, Brush.verticalGradient(listOf(light.fade(0.15f), light.fade(0f)), 0f, bottom))
}

private fun DrawScope.bubbles(o: Offset, p: SceneInk, u: Float) {
    for (i in BUB.indices step 3) {
        val at = o + Offset(BUB[i] * u, BUB[i + 1] * u); val r = BUB[i + 2] * u
        ring(p.accent.fade(0.55f), at, r, 0.6f * u); drawCircle(p.glint.fade(0.7f), r * 0.3f, at - Offset(r * 0.35f, r * 0.35f))
    }
}

private fun DrawScope.keyEdge(x0: Float, y0: Float, y1: Float, p: SceneInk, u: Float) {
    val k = 11f * u; val n = ((y1 - y0) / k).toInt(); val w = size.width
    drawRect(p.paper.fade(0.5f), Offset(x0, y0), Size(w - x0, n * k))
    for (i in 0..n) drawLine(p.line, Offset(x0, y0 + i * k), Offset(w, y0 + i * k), 0.6f * u)
    for (i in 0 until n - 1) if (i % 7 != 2 && i % 7 != 6)
        drawRect(p.ink.fade(0.45f), Offset(x0 + (w - x0) * 0.45f, y0 + (i + 0.7f) * k), Size((w - x0) * 0.55f, k * 0.6f))
    drawLine(p.accent.fade(0.5f), Offset(x0 - 3f * u, y0 - 6f * u), Offset(x0 - 3f * u, y0 + n * k + 6f * u), 0.7f * u)
}

private fun DrawScope.keyArc(c: Offset, r: Float, p: SceneInk, u: Float) {
    val mid = r + 17f * u
    drawArc(p.paper.fade(0.5f), 30f, 120f, false, c - Offset(mid, mid), Size(mid * 2f, mid * 2f), style = Stroke(22f * u))
    for (i in 0..30) {
        val a = 30f + i * 4f
        drawLine(p.line, polar(c, r + 6f * u, a), polar(c, r + 28f * u, a), 0.6f * u)
        if (i < 30 && i % 7 != 2 && i % 7 != 6) drawLine(p.ink.fade(0.45f), polar(c, r + 15f * u, a + 4f), polar(c, r + 28f * u, a + 4f), 7f * u)
    }
}

private fun DrawScope.porthole(o: Offset, p: SceneInk, u: Float) {
    drawCircle(p.accent.fade(0.18f), 8f * u, o)
    ring(p.detail, o, 9.5f * u, 2.4f * u); ring(p.detail.fade(0.5f), o, 12.5f * u, 0.6f * u)
    for (i in 0 until 8) drawCircle(p.ink.fade(0.35f), 0.9f * u, polar(o, 9.5f * u, i * 45f + 22.5f))
    drawArc(p.glint.fade(0.6f), 200f, 60f, false, o - Offset(5.5f * u, 5.5f * u), Size(11f * u, 11f * u), style = Stroke(0.8f * u))
}

private fun DrawScope.waves(y: Float, p: SceneInk, u: Float, path: Path) {
    for (k in 0..1) {
        val len = (48f + k * 22f) * u; val amp = (3f - k) * u; val yy = y + k * 9f * u
        var x = -len * 0.5f * k
        path.reset(); path.moveTo(x, yy)
        while (x < size.width) {
            path.quadraticTo(x + len / 4f, yy - amp, x + len / 2f, yy)
            path.quadraticTo(x + len * 0.75f, yy + amp, x + len, yy); x += len
        }
        drawPath(path, p.accent.fade(0.32f - k * 0.1f), style = Stroke(u, cap = StrokeCap.Round))
    }
}
