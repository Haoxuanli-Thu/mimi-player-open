package app.mimi.player.field.scenes

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

private val W0 = Color.White.copy(alpha = 0f)
private val Gold = Color(0xFFD8BE86); private val Vermilion = Color(0xFFD9472B)
private val Mint = Color(0xFF7CFFD0); private val Candy = Color(0xFFFF79C6)
private val Sakura = Color(0xFFF7B8CC); private val Leaf = Color(0xFF86B573); private val Rose = Color(0xFFC8465E)
private val Walnut = Color(0xFF6E452E); private val Brass = Color(0xFFCDA65A); private val Slot = Color(0xFF3A2618)
private val Hinoki = Color(0xFFE8D2A6); private val Copper = Color(0xFFBC7443)
private val Foam = Color(0xFFA6ECFF); private val Silver = Color(0xFFDCE2E8)

private fun fr(x: Float) = x - floor(x)

private fun rr(r: Rect, cr: Float, hole: Rect? = null, hcr: Float = 0f) = Path().apply {
    addRoundRect(RoundRect(r, CornerRadius(cr)))
    if (hole != null) { addRoundRect(RoundRect(hole, CornerRadius(hcr))); fillType = PathFillType.EvenOdd }
}

private fun DrawScope.chip(c: Color, cx: Float, cy: Float, w: Float, h: Float, deg: Float = 0f, r: Float = min(w, h) / 2f) =
    rotate(deg, Offset(cx, cy)) { drawRoundRect(c, Offset(cx - w / 2f, cy - h / 2f), Size(w, h), CornerRadius(r)) }

/** Recessed wall: stacked offset strokes build a curving contact shadow on upper/left; mirrored strokes catch a caustic lower/right. */
private fun DrawScope.wall(r: Rect, cr: Float, depth: Float, shade: Float, glow: Color) = clipPath(rr(r, cr)) {
    val u = density
    for (i in 1..4) {
        val o = i * 0.62f * u * depth
        drawRoundRect(Color.Black.copy(alpha = shade), Offset(r.left + o, r.top + o * 1.15f), r.size, CornerRadius(cr), style = Stroke(2f * o))
    }
    val c = Brush.radialGradient(listOf(glow, glow.copy(alpha = 0f)), Offset(r.right - r.width * 0.2f, r.bottom), max(r.width * 0.45f, r.height))
    for (i in 1..2) {
        val o = i * 0.55f * u
        drawRoundRect(c, Offset(r.left - o, r.top - o), r.size, CornerRadius(cr), style = Stroke(2f * o))
    }
}

private fun DrawScope.bar(x: Float, w: Float, r: Rect, al: Float) = drawRoundRect(
    Brush.horizontalGradient(listOf(W0, Color.White.copy(alpha = al), W0), startX = x, endX = x + w),
    Offset(x, r.top - r.height), Size(w, r.height * 3f), CornerRadius(w / 2f))

private fun DrawScope.windTrim(box: Rect, band: Float, role: GlassRole) {
    val u = density
    val cx = box.center.x
    val top = box.top + band * .5f
    val channel = role == GlassRole.Channel
    val key = role == GlassRole.Key
    val span = if (key) 8f else if (channel) 34f else 23f
    val edge = if (channel) Gold.copy(alpha = .44f) else Gold
    drawLine(edge, Offset(cx-span*u, top), Offset(cx+span*u, top), .55f*u)
    if (channel) return
    // A flat double bow centered on the upper sill. No upper-right mark that
    // could be mistaken for a Close action on compact keys.
    for (side in -1..1 step 2) {
        val center = Offset(cx + side*1.84f*u, top)
        rotate(-side*13f, center) {
            val b = center - Offset(1.94f*u,.81f*u)
            drawOval(Color(0xff6b2916), b + Offset(0f, .18f*u), Size(3.88f*u,1.62f*u), style=Stroke(.91f*u))
            drawOval(Vermilion, b, Size(3.88f*u,1.62f*u), style=Stroke(.64f*u))
        }
    }
    chip(Color(0xffffce73),cx,top,.93f*u,1.9f*u)
    val n = if (key) 1 else 3
    val cy = box.bottom - .25f*u
    for (j in -n..n) {
        val x = cx + j*4.85f*u
        for (k in 1..2) {
            val r = k*1.12f*u
            val origin=Offset(x-r,cy-r)
            drawArc(Color.Black.copy(alpha=.28f),180f,180f,false,origin+Offset(0f,.25f*u),Size(2*r,2*r),style=Stroke(.7f*u))
            drawArc(edge.copy(alpha=.88f),180f,180f,false,origin,Size(2*r,2*r),style=Stroke(.48f*u))
        }
    }
}

private fun DrawScope.led(x: Float, y: Float, j: Int, u: Float, k: Float) {
    val c = if (j % 2 == 0) Mint else Candy
    chip(c.copy(alpha = 0.28f * k), x, y, 2.4f * u, 2.4f * u, 0f, 0.6f * u)
    chip(c.copy(alpha = k), x, y, 1.3f * u, 1.3f * u, 0f, 0.25f * u)
}

private fun DrawScope.blossom(c: Offset, u: Float, k: Float) {
    for (j in 0 until 5) rotate(j * 72f, c) { drawRoundRect(Sakura.copy(alpha = 0.9f * k), Offset(c.x - 0.45f * u, c.y - 1.55f * u), Size(0.9f * u, 1.3f * u), CornerRadius(0.45f * u)) }
    chip(Rose.copy(alpha = k), c.x, c.y, 0.6f * u, 0.6f * u)
}

private fun DrawScope.screw(c: Offset, band: Float, u: Float) {
    chip(Brass, c.x, c.y, band * 0.62f, band * 0.62f)
    chip(Slot, c.x, c.y, band * 0.5f, 0.35f * u, 35f)
}

/** Themed inlay, clipped to the counterbore ledge so it can never touch the label or the silhouette. */
private fun DrawScope.inlay(scene: ShelfScene, role: GlassRole, o: Rect, ocr: Float, i: Rect, icr: Float) = clipPath(rr(o, ocr, i, icr)) {
    val u = density; val m = (i.left - o.left) / 2f; val band = m * 2f; val d = 0.293f * ocr + 0.707f * m
    val tl = Offset(o.left + d, o.top + d); val tr = Offset(o.right - d, o.top + d)
    val bl = Offset(o.left + d, o.bottom - d); val br = Offset(o.right - d, o.bottom - d)
    val key = role == GlassRole.Key; val full = role == GlassRole.Thumb; val k = if (role == GlassRole.Channel) 0.6f else 1f
    val cx = o.center.x; val cy = o.center.y; val top = o.top + m; val bot = o.bottom - m
    val n = when (role) { GlassRole.Key -> 4; GlassRole.Channel -> 7; GlassRole.Thumb -> 9 }
    when (scene) {
        ShelfScene.Native -> { for (c in if (full) listOf(tl, tr, bl, br) else listOf(tl, br)) chip(Silver.copy(alpha = 0.75f * k), c.x, c.y, band * 0.38f, band * 0.38f) }
        ShelfScene.Wind -> windTrim(o,band,role)
        ShelfScene.Pixel -> {
            for (j in 0 until n) led(cx + (j - (n - 1) / 2f) * 2.9f * u, bot, j, u, k)
            if (full) for (j in 0..2) { val y = cy + (j - 1) * 2.9f * u; led(o.left + m, y, j + 1, u, k); led(o.right - m, y, j, u, k) }
        }
        ShelfScene.Garden -> {
            blossom(tl, u, k)
            if (k == 1f) { chip(Leaf.copy(alpha = 0.85f), br.x, br.y, 3.4f * u, 1.1f * u, -45f); chip(Rose.copy(alpha = 0.9f), br.x + 1.8f * u, br.y - 1.8f * u, 1.3f * u, 1.3f * u) }
            if (full) { chip(Sakura.copy(alpha = 0.8f), o.left + m, cy + 3f * u, 1.6f * u, 1f * u, 35f); chip(Sakura.copy(alpha = 0.65f), o.right - m, cy - 2f * u, 1.4f * u, 0.9f * u, -20f) }
        }
        ShelfScene.Rail -> {
            if (k == 1f) for (x in floatArrayOf(o.left + m, o.right - m)) { chip(Walnut.copy(alpha = 0.92f), x, cy, band * 0.62f, o.height * 0.34f); chip(Brass.copy(alpha = 0.85f), x, cy, 0.45f * u, o.height * 0.28f) }
            if (full) chip(Brass.copy(alpha = 0.8f), cx, top, o.width * 0.3f, 0.6f * u)
            screw(tl, band, u); screw(br, band, u)
            if (!key) { screw(tr, band, u); screw(bl, band, u) }
        }
        ShelfScene.Table -> {
            drawRect(Hinoki.copy(alpha = 0.18f * k), o.topLeft, o.size)
            val gap = if (k < 1f) 6f * u else 2.6f * u; val t = if (key) 5 else 11
            for (j in 0 until t) {
                val h = if ((j - t / 2) % 5 == 0) band * 0.8f else band * 0.45f; val x = cx + (j - t / 2) * gap
                chip(Copper.copy(alpha = 0.9f * k), x, o.top + h / 2f, 0.5f * u, h)
                if (full) chip(Copper.copy(alpha = 0.7f), x, o.bottom - h / 2f, 0.5f * u, h)
            }
        }
        ShelfScene.Tide -> {
            val cell = (o.width - 2f * ocr) / n
            for (j in 0 until n) {
                val h = fr(j * 0.618f + 0.21f); val x = o.left + ocr + cell * (j + 0.5f + (h - 0.5f) * 0.25f)
                val y = (if (full && j % 3 == 1) top else bot) + (h - 0.5f) * m * 0.8f; val w = min((1f + 1.6f * h) * u, cell * 0.6f)
                chip(Foam.copy(alpha = 0.25f * k), x, y, w + 1.2f * u, 1.6f * u)
                chip(Foam.copy(alpha = (0.55f + 0.4f * h) * k), x, y, w, 0.55f * u)
            }
        }
    }
}

internal fun DrawScope.relief(role: GlassRole, scene: ShelfScene, lightInk: Boolean, ornate: Boolean, press: Float) {
    val u = density; val p = press.coerceIn(0f, 1f); val thumb = role == GlassRole.Thumb
    val cr = u * when (role) { GlassRole.Key -> 14f; GlassRole.Channel -> 13f; GlassRole.Thumb -> 11f }
    val outer = Rect(Offset.Zero, size); val lip = 1.6f * u; val well = outer.deflate(lip); val wcr = cr - lip
    val ink = if (lightInk) Color.Black else Color.White
    val a = (when (role) { GlassRole.Key -> 0.15f; GlassRole.Channel -> 0.09f; GlassRole.Thumb -> 0.52f }) + 0.08f * p
    val shade = (if (lightInk) 0.12f else 0.09f) * (if (thumb) 1.43f else 1f) + 0.035f * p
    val glow = if (lightInk) Color.White.copy(alpha = 0.24f) else Color(0xFFFFFFFF).copy(alpha = 0.75f)
    val spec = if (lightInk) 0.10f else 0.26f
    // Floor: deepest beneath the upper wall, open through the middle so the sunlit scene reads through.
    drawRoundRect(Brush.verticalGradient(0f to ink.copy(alpha = a * 1.25f), 0.55f to ink.copy(alpha = a * (if (thumb) .71f else .5f)), 1f to ink.copy(alpha = a * 0.85f),
        startY = well.top, endY = well.bottom), well.topLeft, well.size, CornerRadius(wcr))
    wall(well, wcr, 1f + 0.5f * p, shade, glow)
    if (ornate) {
        val step = 3.35f * u; val inner = well.deflate(step); val icr = wcr - step
        drawPath(rr(well, wcr, inner, icr), Brush.verticalGradient(listOf(Color.White.copy(alpha = spec * 0.6f), ink.copy(alpha = a * 0.35f)), startY = well.top, endY = well.bottom))
        drawRoundRect(ink.copy(alpha = a * (0.45f + 0.55f * p)), inner.topLeft, inner.size, CornerRadius(icr))
        inlay(scene, role, well, wcr, inner, icr)
        wall(inner, icr, 0.55f + 0.7f * p, shade, glow)
    }
    clipPath(rr(well, wcr)) {
        val bw = min(well.width * 0.3f, well.height * 0.42f); val x0 = well.left + min(well.width * 0.16f, 14f * u) + p * 1.4f * u
        rotate(-24f, Offset(x0, well.center.y)) {
            bar(x0, bw, well, spec * (if (ornate) 0.7f else 1f))
            if (!ornate) bar(x0 + bw * 1.4f, bw * 0.34f, well, spec * 0.8f)
        }
        if (!ornate) {
            val rw = min(well.width * 0.5f, 60f * u); val rx = well.right - rw - wcr * 0.6f; val ry = well.bottom - 3.4f * u - p * 0.8f * u
            drawRoundRect(Brush.horizontalGradient(listOf(W0, Color.White.copy(alpha = spec * 1.3f), W0), startX = rx, endX = rx + rw),
                Offset(rx, ry), Size(rw, 1.3f * u), CornerRadius(0.65f * u))
        }
    }
    // Flush exterior lip (fixed under press) plus upper-left specular glints that stay within the straight edges.
    drawPath(rr(outer, cr, well, wcr), Brush.verticalGradient(0f to Color.White.copy(alpha = spec * 2.2f), 0.5f to Color.White.copy(alpha = spec * 0.3f),
        1f to Color.Black.copy(alpha = 0.14f), startY = 0f, endY = size.height))
    val g = if (ornate) 0.56f else 0.85f; val s0 = cr * 0.9f
    val gl = min(size.width * 0.42f, 30f * u); val gv = min(size.height * 0.42f, 16f * u)
    drawRoundRect(Brush.horizontalGradient(listOf(W0, Color.White.copy(alpha = g), W0), startX = s0, endX = s0 + gl), Offset(s0, 0.3f * u), Size(gl, 1.1f * u), CornerRadius(0.55f * u))
    drawRoundRect(Brush.verticalGradient(listOf(W0, Color.White.copy(alpha = g * 0.7f), W0), startY = s0, endY = s0 + gv), Offset(0.3f * u, s0), Size(1.1f * u, gv), CornerRadius(0.55f * u))
}
