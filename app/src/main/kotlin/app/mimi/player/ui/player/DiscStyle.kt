package app.mimi.player.ui.player

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kotlin.math.abs

/** Unit-radius texture painter. All gradients are rasterized off the UI thread. */
internal interface DiscStyle {
    val id: String
    val name: String
    fun press(canvas: Canvas, tint: Color, paint: Paint)
}

internal val discStyles: List<DiscStyle> = listOf(BlackVinyl, SilverCD, ClearVinyl)

private object BlackVinyl : DiscStyle {
    override val id = "black"
    override val name = "纹槽黑胶"
    override fun press(canvas: Canvas, tint: Color, paint: Paint) {
        val black = Color(0xff101118)
        val silver = Color(0xffb4bfd0)
        vinyl(canvas, paint, black, silver, Color(0xff050710))
    }
}

private object ClearVinyl : DiscStyle {
    override val id = "tinted"
    override val name = "透明彩胶"
    override fun press(canvas: Canvas, tint: Color, paint: Paint) {
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(tint.toArgb(), hsv)
        val pigment = Color.hsv(hsv[0], hsv[1].coerceIn(.65f, .9f), .97f)
        val deep = srgbMix(pigment, Color.Black, .38f)
        vinyl(canvas, paint, pigment, srgbMix(pigment, Color.White, .86f), deep)
        canvas.ring(paint, .945f, .045f, deep.copy(alpha = .45f))
        canvas.ring(paint, .96f, .007f, Color.White.copy(alpha = .7f))
        canvas.ring(paint, .98f, .016f, tint)
        // Leave the thick rim opaque and let the deck colour show through the pressing.
        paint.blendMode = android.graphics.BlendMode.DST_IN
        paint.style = Paint.Style.FILL
        paint.color = 0xcaffffff.toInt()
        canvas.drawCircle(0f, 0f, .952f, paint)
        paint.blendMode = null
    }
}

private fun vinyl(c: Canvas, p: Paint, base: Color, shine: Color, deep: Color) {
    val stops = floatArrayOf(0f, .078f, .103f, .113f, .15f, .176f, .19f, .245f, .42f, .5f)
    val light = floatArrayOf(.02f, .08f, .37f, .12f, .58f, .24f, .31f, .035f, .15f, .02f)
    c.sweep(p, stops, IntArray(light.size) { srgbMix(base, shine, light[it]).toArgb() })
    val bands = floatArrayOf(.49f, .59f, .705f, .782f, .896f)
    for (i in 0..70) {
        val r = .416f + .0079f * i
        if (bands.none { abs(r - it) < .009f }) {
            c.ring(p, r, .0032f, deep.copy(alpha = .56f))
            c.ring(p, r + .003f, .0018f, Color.White.copy(alpha = .09f))
        }
    }
    for (r in bands) {
        c.ring(p, r, .008f, deep.copy(alpha = .48f))
        c.ring(p, r + .006f, .002f, Color.White.copy(alpha = .38f))
    }
    c.ring(p, .985f, .021f, deep)
    c.ring(p, .991f, .004f, Color.White.copy(alpha = .59f))
    p.strokeCap = Paint.Cap.ROUND
    for ((width, alpha) in listOf(.031f to .08f, .014f to .18f, .004f to .81f)) {
        p.strokeWidth = width
        p.color = Color.White.copy(alpha = alpha).toArgb()
        c.drawArc(RectF(-.921f, -.921f, .921f, .921f), 205f, 41f, false, p)
    }
    p.strokeCap = Paint.Cap.BUTT
}

private object SilverCD : DiscStyle {
    override val id = "silver"
    override val name = "银色 CD"
    override fun press(canvas: Canvas, tint: Color, paint: Paint) {
        val stops = floatArrayOf(0f,.035f,.065f,.082f,.097f,.112f,.127f,.142f,.157f,.18f,
            .21f,.25f,.286f,.345f,.38f,.398f,.412f,.431f,.47f,.5f)
        val colors = intArrayOf(0xa3a6b1,0xfafcff,0xff8597,0xffb577,0xfff790,0x8afdc2,
            0x82ecff,0x839dff,0xd89ef9,0xfffdff,0xc4c9d2,0x9198a4,0xfdfefe,0xb2b7c0,
            0xf6fafa,0xf9d5a3,0xaff7dc,0xb0cbff,0xe2def7,0xa3a6b1)
        for (i in colors.indices) colors[i] = colors[i] or 0xff000000.toInt()
        canvas.sweep(paint, stops, colors)
        for (r in floatArrayOf(.393f, .429f, .953f, .982f)) {
            canvas.ring(paint, r, .014f, Color(0x96323849))
            canvas.ring(paint, r + .009f, .006f, Color.White)
        }
    }
}

private fun Canvas.sweep(p: Paint, stops: FloatArray, colors: IntArray) {
    val count = colors.lastIndex
    p.style = Paint.Style.FILL
    p.color = android.graphics.Color.WHITE
    p.shader = SweepGradient(0f, 0f, IntArray(count * 2 + 1) { colors[it % count] },
        FloatArray(count * 2 + 1) { stops[it % count] + .5f * (it / count) })
    drawCircle(0f, 0f, 1f, p)
    p.shader = null
}

internal fun Canvas.ring(p: Paint, r: Float, width: Float, color: Color) {
    p.style = Paint.Style.STROKE
    p.strokeWidth = width
    p.color = color.toArgb()
    drawCircle(0f, 0f, r, p)
}
