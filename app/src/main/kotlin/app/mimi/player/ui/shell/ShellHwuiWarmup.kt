package app.mimi.player.ui.shell

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlendMode
import android.graphics.BlendModeColorFilter
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import androidx.annotation.WorkerThread
import androidx.compose.ui.graphics.toArgb
import app.mimi.player.R
import app.mimi.player.ui.press.PressColors
import app.mimi.player.ui.press.blurRadiusFromSigma
import kotlin.math.roundToInt

/** Exercise the moving shell's texture, clip and alpha combinations on the shared HWUI tile. */
@WorkerThread
internal fun recordShellHwuiWarmup(canvas: Canvas, density: Float, resources: Resources) {
    val colors = PressColors.Light
    val ink = colors.ink.toArgb()
    val paper = colors.paper.toArgb()
    val width = canvas.width
    val height = (48 * density).roundToInt()
    val face = Bitmap.createBitmap(height, height, Bitmap.Config.ARGB_8888).apply {
        eraseColor(colors.hair.toArgb())
    }
    val button = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    val label = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        color = ink
        textSize = 16 * density
    }
    val edge = (20 * density).roundToInt()
    val mask = Bitmap.createBitmap(edge, edge, Bitmap.Config.ALPHA_8).apply { eraseColor(ink) }
    val tint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        colorFilter = BlendModeColorFilter(ink, BlendMode.SRC_IN)
    }
    val icon = resources.getDrawable(R.drawable.pr_ic_tab_waves, null).mutate().apply {
        setBounds(0, 0, edge, edge)
        setTint(ink)
    }

    // A fractional translation alone, scaling a tinted vector, and scaling its alpha
    // layer select different texture operations during TabCell's press and rebound.
    val cell = shellLayer(width, height) {
        drawBitmap(face, 0f, 0f, button)
        icon.draw(this)
        drawBitmap(mask, edge.toFloat(), 0f, tint)
        drawText("MIMI", 52 * density, 25 * density, label)
    }
    cell.translationX = .5f
    canvas.drawRenderNode(cell)
    for ((index, scale) in listOf(.84f, 1.12f).withIndex()) {
        val pop = shellLayer(width, height) { drawRenderNode(cell) }.apply {
            scaleX = scale
            scaleY = scale
            alpha = if (index == 0) .82f else 1f
            translationY = (index + 1) * height + .5f
        }
        canvas.drawRenderNode(pop)
    }

    // SettingsTurn translates a shadow and groups of clipped paper controls as
    // the underlying deck shrinks. The same scaled deck is used during player flight.
    val group = shellLayer(width, height) {
        val corner = 14f * density
        val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, 0f, height.toFloat(), ink, paper, Shader.TileMode.CLAMP)
        }
        drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), corner, corner, brush)
        drawRenderNode(cell)
        val center = height / 2
        val strip = Rect(center, 0, center + 1, height)
        val bounds = RectF(width / 2f, 0f, width.toFloat(), height.toFloat())
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFilterBitmap = false }
        drawBitmap(face, strip, bounds, paint)
        saveLayer(bounds, null)
        paint.alpha = 128
        drawBitmap(face, strip, bounds, paint)
        paint.blendMode = BlendMode.PLUS
        drawBitmap(face, strip, bounds, paint)
        restore()
    }.apply {
        setOutline(Outline().apply { setRoundRect(0, 0, width, height, 14 * density) })
        clipToOutline = true
        setUseCompositingLayer(true, null)
        translationX = 12.5f * density
        alpha = .57f
    }
    canvas.save()
    canvas.translate(0f, 3f * height)
    canvas.drawRenderNode(group)
    canvas.scale(.96f, .96f)
    canvas.drawRenderNode(cell)
    val grain = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        shader = BitmapShader(face, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }
    canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), grain)
    canvas.restore()

    val shadowWidth = 44 * density
    val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(0f, 0f, shadowWidth, 0f,
            intArrayOf(0, colors.ink.copy(alpha = .10f).toArgb(), colors.ink.copy(alpha = .34f).toArgb()),
            floatArrayOf(0f, .6f, 1f), Shader.TileMode.CLAMP)
    }
    canvas.saveLayerAlpha(0f, 0f, shadowWidth, height.toFloat(), 143)
    canvas.drawRect(0f, 0f, shadowWidth, height.toFloat(), shadow)
    canvas.restore()

    // Field HUD animates from the full 3dp blur in FieldHwuiWarmup down to zero.
    // Sample the smaller Gaussian kernels (support ~3 sigma) in device pixels so
    // skipped animation frames cannot leave a gap. All samples share one 48dp strip.
    val maxBlur = 3 * density
    val radii = (2..12).map { blurRadiusFromSigma((it - .25f) / 3f) }.takeWhile { it < maxBlur }
    val slot = width / radii.size
    for ((index, blur) in radii.withIndex()) {
        val title = shellLayer(slot, height) {
            drawText("0", 2 * density, 28 * density, label)
        }.apply {
            setRenderEffect(RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.DECAL))
            alpha = 1 - blur / maxBlur
            translationX = (index * slot).toFloat()
            translationY = 4f * height + .5f
        }
        canvas.drawRenderNode(title)
    }
}

private inline fun shellLayer(width: Int, height: Int, draw: Canvas.() -> Unit): RenderNode {
    val node = RenderNode("Shell warm-up").apply { setPosition(0, 0, width, height) }
    val canvas = node.beginRecording()
    try {
        canvas.draw()
    } finally {
        node.endRecording()
    }
    return node
}
