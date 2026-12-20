package app.mimi.player.ui.queue

import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import app.mimi.player.ui.press.PressColors
import app.mimi.player.ui.press.PressShadowOutset
import app.mimi.player.ui.press.PressSizes
import app.mimi.player.ui.press.PressTint
import app.mimi.player.ui.press.PressTintPair
import app.mimi.player.ui.press.blurRadiusFromSigma
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Recorded into the shared offscreen HWUI warm-up on its background thread. */
fun recordQueueHwuiWarmup(canvas: Canvas, density: Float) {
    val tile = (240f * density).roundToInt()
    if (canvas.width >= tile && canvas.height > tile) {
        recordQueueViewport(canvas, density)
        val compact = queueWarmLayer("Queue sheet and ruler samples", tile, tile) {
            recordCompactQueue(this, density)
        }
        canvas.save()
        canvas.translate(0f, (canvas.height - tile).toFloat())
        canvas.drawRenderNode(compact)
        canvas.restore()
    } else {
        recordCompactQueue(canvas, density)
    }
}

private fun recordCompactQueue(canvas: Canvas, density: Float) {
    val side = (120f * density).roundToInt()
    val sleeveImage = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888).apply {
        eraseColor(PressColors.Light.sleeve.toArgb())
        prepareToDraw()
    }
    for ((index, colors) in listOf(PressColors.Light, PressColors.Dark).withIndex()) {
        val tint = PressTint.Citron.colors(colors.dark).tint.toArgb()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        canvas.save()
        canvas.translate(index * side.toFloat(), 0f)
        canvas.clipRect(0f, 0f, side.toFloat(), 2f * side)
        val glow = queueGlowStops(colors)
        val center = side / 2f
        paint.shader = RadialGradient(
            center, center, center,
            IntArray(glow.size) { glow[it].second.toArgb() },
            FloatArray(glow.size) { glow[it].first }, Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(center, center, center, paint)
        paint.shader = null
        canvas.drawRenderNode(recordIrisSample(side, density, colors, tint, sleeveImage))

        canvas.translate(0f, side.toFloat())
        val backdrop = queueWarmLayer("Sheet backdrop", side, side) {
            paint.color = colors.paper.toArgb()
            drawRoundRect(0f, 0f, side.toFloat(), side / 2f, 14f * density, 14f * density, paint)
        }
        val blur = blurRadiusFromSigma(2f * density)
        backdrop.setRenderEffect(RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP))
        canvas.drawRenderNode(backdrop)
        val ruler = queueWarmLayer("Sleep ruler mask", side, (58f * density).roundToInt()) {
            val width = side.toFloat()
            val height = 58f * density
            paint.color = colors.sec.toArgb()
            val maskBounds = RectF(0f, 0f, width, height)
            saveLayer(maskBounds, null)
            drawRoundRect(0f, 6f * density, width, 32f * density, density, density, paint)
            paint.shader = LinearGradient(0f, 0f, width, 0f, MaskColors, RulerMaskStops, Shader.TileMode.CLAMP)
            paint.blendMode = BlendMode.DST_IN
            drawRect(maskBounds, paint)
            restore()
            paint.shader = null
            paint.blendMode = null
            paint.color = tint
            paint.setShadowLayer(8.7f * density, 0f, 0f, Color(tint).copy(alpha = 0.6f).toArgb())
            drawRoundRect(center, 0f, center + 3f * density, 34f * density, density, density, paint)
            paint.clearShadowLayer()
        }
        canvas.translate(0f, 58f * density)
        canvas.drawRenderNode(ruler)
        canvas.restore()
    }
}

private val MaskColors = intArrayOf(0, -0x1000000, -0x1000000, 0)
private val RulerMaskStops = floatArrayOf(0f, 0.22f, 0.78f, 1f)

private fun recordQueueViewport(canvas: Canvas, density: Float) {
    val width = canvas.width
    val height = canvas.height
    val diameter = minOf(width, height)
    val originX = width - 54f * density
    val originY = 46f * density
    val dot = 5f * density
    val farthest = hypot(maxOf(originX, width - originX), maxOf(originY, height - originY)) + 2f * density
    val coverEdge = (88f * density).roundToInt()
    val cover = Bitmap.createBitmap(coverEdge, coverEdge, Bitmap.Config.ARGB_8888).apply {
        eraseColor(PressColors.Light.sleeve.toArgb())
        prepareToDraw()
    }
    val roundEdge = (PressSizes.roundButton.value * density).roundToInt()
    val shadowOutset = (PressShadowOutset.value * density).roundToInt()
    val roundFaceEdge = roundEdge + 2 * shadowOutset
    val roundFace = Bitmap.createBitmap(roundFaceEdge, roundFaceEdge, Bitmap.Config.ARGB_8888).apply {
        eraseColor(PressColors.Light.paper.toArgb())
        prepareToDraw()
    }

    listOf(PressColors.Light, PressColors.Dark).forEachIndexed { index, colors ->
        val top = index * height / 2
        canvas.save()
        val bottom = minOf(top + 270f * density, ((index + 1) * height / 2).toFloat())
        canvas.clipRect(0f, top.toFloat(), width.toFloat(), bottom)
        canvas.translate(0f, top.toFloat())
        val page = queueWarmLayer("Queue entrance", width, height) {
            val face = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                color = colors.canvas.toArgb()
            }
            drawRect(0f, 0f, width.toFloat(), height.toFloat(), face)
            val sleeveX = (24f * density).roundToInt()
            val sleeveY = (68f * density).roundToInt()
            val closeButton = queueWarmLayer("Queue paper button texture", roundEdge, roundEdge) {
                drawBitmap(roundFace, -shadowOutset.toFloat(), -shadowOutset.toFloat(), face)
            }.apply {
                setClipToBounds(false)
                translationX = 20f * density
                translationY = 10f * density
                alpha = .65f
                setHasOverlappingRendering(false)
            }
            drawRenderNode(closeButton)
            val tint = PressTint.Citron.colors(colors.dark)
            val disc = viewportDisc(coverEdge, density, colors, tint).apply {
                translationX = sleeveX + (37f * density) - coverEdge / 2f
                translationY = sleeveY - coverEdge / 2f
            }
            drawRenderNode(disc)
            val sleeve = queueWarmLayer("Queue sleeve texture", coverEdge, coverEdge) {
                drawBitmap(cover, 0f, 0f, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            }.apply {
                setPosition(sleeveX, sleeveY, sleeveX + coverEdge, sleeveY + coverEdge)
                setOutline(Outline().apply { setRoundRect(0, 0, coverEdge, coverEdge, 3f * density) })
                clipToOutline = true
            }
            drawRenderNode(sleeve)
            drawEnteringRows(width, density, colors, roundFace)
            val topFade = RectF(24f * density, 168f * density, width - 24f * density, 180f * density)
            saveLayer(topFade, null)
            drawRect(topFade, Paint().apply { color = colors.ink.toArgb() })
            drawRect(topFade, Paint().apply {
                shader = LinearGradient(
                    0f, topFade.top, 0f, topFade.bottom, 0, -0x1000000, Shader.TileMode.CLAMP,
                )
                blendMode = BlendMode.DST_IN
            })
            restore()
            val bottomFade = RectF(topFade.left, 235f * density, topFade.right, 247f * density)
            val base = colors.canvas.toArgb()
            drawRect(bottomFade, Paint().apply {
                shader = LinearGradient(
                    0f, bottomFade.top, 0f, bottomFade.bottom, base and 0x00ffffff, base, Shader.TileMode.CLAMP,
                )
            })
            val railY = 255f * density
            val railRadius = 3f * density
            drawRoundRect(56f * density, railY, width - 24f * density, railY + 2f * railRadius,
                railRadius, railRadius, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colors.inset.toArgb() })
        }
        // Both themes need the disc's distinct blend modes. The iris program only
        // changes with clip and opacity, so replay the extra phases once.
        if (colors.dark) {
            canvas.drawRenderNode(page)
            canvas.restore()
            return@forEachIndexed
        }
        // A large, nearly open circle completely contains the controls. Skia then drops
        // the analytic clip from their programs. Cross the title, sleeve and rows first.
        val glow = queueGlowStops(colors)
        val halo = 128f * density
        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                halo, halo, halo, IntArray(glow.size) { glow[it].second.toArgb() },
                FloatArray(glow.size) { glow[it].first }, Shader.TileMode.CLAMP,
            )
        }
        for (progress in floatArrayOf(.045f, .25f, .37f)) {
            val radius = dot + (farthest - dot) * progress
            if (progress <= .25f) {
                // QueueIris scales a 256dp gradient, modulating alpha over the first 8%.
                val scale = (radius * 1.12f + 2f * density) / halo
                haloPaint.alpha = (irisAlpha(progress) * 255f).roundToInt()
                canvas.save()
                canvas.translate(originX, originY)
                canvas.scale(scale, scale)
                canvas.translate(-halo, -halo)
                canvas.drawCircle(halo, halo, halo, haloPaint)
                canvas.restore()
            }
            canvas.drawRenderNode(viewportCircle(width, height, originX, originY, 2f * radius / diameter, irisAlpha(progress)) {
                drawRenderNode(page)
            })
        }
        // QueueIris removes its outline when it covers the viewport.
        canvas.drawRenderNode(page)
        canvas.restore()
    }
}

/** Match queueEntrance's fractional translation and per-draw alpha inside the moving clip. */
private fun Canvas.drawEnteringRows(width: Int, density: Float, colors: PressColors, face: Bitmap) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        color = colors.ink.toArgb()
        textSize = 18f * density
        alpha = 164
    }
    save()
    translate(0f, 2.5f * density)
    drawText("MIMI · 01", 142f * density, 114f * density, paint)
    val left = 24f * density
    val right = width - left
    val y = 184f * density
    drawRect(left, y, right, y + .6f * density, paint)
    drawText("01   Track", left, y + 28f * density, paint)
    val ticks = Path()
    val tickTop = y + 34f * density
    val tickBottom = tickTop + 6f * density
    var x = left + 40f * density
    while (x < right) {
        val end = minOf(x + 1.6f * density, right)
        ticks.addRect(x, tickTop, end, tickBottom, Path.Direction.CW)
        drawRect(x, tickTop, end, tickBottom, paint)
        x += 5f * density
    }
    // Also prime the multi-contour stencil variant while the iris intersects a row.
    save()
    clipRect(left, tickTop, left + (right - left) * .62f, tickBottom)
    drawPath(ticks, paint)
    restore()
    // QueueWave has elliptical ends, unlike the circular corners on the rail.
    for (i in 0..3) {
        val bar = left + i * 3.5f * density
        val stretch = .4f + i * .15f
        drawRoundRect(bar, y, bar + 2f * density, y + 12f * density * stretch, density, density * stretch, paint)
    }
    val radius = 16f * density
    paint.shader = LinearGradient(0f, y, 0f, y + 2 * radius, colors.paper.toArgb(), colors.inset.toArgb(), Shader.TileMode.CLAMP)
    drawRoundRect(right - 108f * density, y, right, y + 2 * radius, radius, radius, paint)
    paint.shader = null
    paint.isFilterBitmap = false
    val center = face.width / 2
    drawBitmap(face, Rect(center, 0, center + 1, face.height),
        RectF(left, y, left + 48f * density, y + face.height), paint)
    restore()
}

private fun viewportCircle(
    width: Int,
    height: Int,
    originX: Float,
    originY: Float,
    scale: Float,
    opacity: Float,
    record: Canvas.() -> Unit,
): RenderNode {
    val diameter = minOf(width, height)
    val left = (width - diameter) / 2
    val top = (height - diameter) / 2
    val shiftX = originX - width / 2f
    val shiftY = originY - height / 2f
    val paper = queueWarmLayer("Queue viewport paper", width, height, record).apply {
        setPosition(-left, -top, width - left, height - top)
        scaleX = 1f / scale
        scaleY = 1f / scale
        translationX = -shiftX / scale
        translationY = -shiftY / scale
    }
    return queueWarmLayer("Viewport white-hole circle", diameter, diameter) { drawRenderNode(paper) }.apply {
        setPosition(left, top, left + diameter, top + diameter)
        setOutline(Outline().apply { setOval(0, 0, diameter, diameter) })
        clipToOutline = true
        setHasOverlappingRendering(false)
        translationX = shiftX
        translationY = shiftY
        scaleX = scale
        scaleY = scale
        alpha = opacity
    }
}

private fun viewportDisc(edge: Int, density: Float, colors: PressColors, tint: PressTintPair): RenderNode {
    val discRadius = 44f * density
    val causticSize = (88f * 1.7f * density).roundToInt()
    val blend = if (colors.dark) BlendMode.SCREEN else BlendMode.MULTIPLY
    val caustic = queueWarmLayer("Queue disc caustic", causticSize, causticSize) {
        drawCircle(causticSize / 2f, causticSize / 2f, discRadius, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tint.tint.toArgb()
        })
    }.apply {
        val offset = (2 * edge - causticSize) / 2
        setPosition(offset, offset, offset + causticSize, offset + causticSize)
        translationX = -4.4f * density
        translationY = 8.8f * density
        val blur = blurRadiusFromSigma(7.92f * density)
        setRenderEffect(RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.DECAL))
        setUseCompositingLayer(true, Paint().apply { blendMode = blend })
        alpha = .4f
    }
    val disc = queueWarmLayer("Queue vinyl face", edge, edge) {
        val center = edge / 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = RadialGradient(
            center, center, discRadius,
            intArrayOf(tint.tint.copy(alpha = .74f).toArgb(), tint.tint.copy(alpha = .82f).toArgb(),
                tint.deep.copy(alpha = .9f).toArgb()),
            floatArrayOf(0f, .8f, 1f), Shader.TileMode.CLAMP,
        )
        drawCircle(center, center, discRadius, paint)
        paint.shader = null
        paint.color = tint.deep.copy(alpha = .2f).toArgb()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = discRadius * .0035f
        drawCircle(center, center, discRadius * .72f, paint)
        paint.strokeWidth = discRadius * .012f
        val rim = discRadius * .985f
        drawArc(center - rim, center - rim, center + rim, center + rim, -74f, 60f, false, paint)
        paint.style = Paint.Style.FILL
        paint.color = Color.White.copy(alpha = .42f).toArgb()
        val outer = discRadius * .965f
        val inner = discRadius * .37f
        val glint = Path().apply {
            arcTo(RectF(center - outer, center - outer, center + outer, center + outer), -71.62f, 30.37f, true)
            arcTo(RectF(center - inner, center - inner, center + inner, center + inner), -41.25f, -30.37f, false)
            close()
        }
        drawPath(glint, paint)
    }.apply {
        val offset = edge / 2
        setPosition(offset, offset, offset + edge, offset + edge)
        setUseCompositingLayer(true, Paint().apply { blendMode = blend })
        alpha = colors.vinylOpacity
    }
    return queueWarmLayer("Isolated queue pressing", edge * 2, edge * 2) {
        drawRenderNode(caustic)
        drawRenderNode(disc)
    }.apply { setUseCompositingLayer(true, null) }
}

private fun recordIrisSample(side: Int, density: Float, colors: PressColors, tint: Int, sleeveImage: Bitmap): RenderNode {
    val scale = 0.72f
    val mid = side / 2f
    val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colors.ink.toArgb() }
    val discRadius = 44f * density
    val caustic = queueWarmLayer("Queue disc caustic", side, side) {
        drawCircle(mid, mid, discRadius, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tint })
    }.apply {
        val blur = blurRadiusFromSigma(discRadius * 0.18f)
        setRenderEffect(RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.DECAL))
        setUseCompositingLayer(true, Paint().apply {
            blendMode = if (colors.dark) BlendMode.SCREEN else BlendMode.MULTIPLY
        })
        alpha = 0.4f
    }
    val edge = (88f * density).roundToInt()
    val sleeve = queueWarmLayer("Queue sleeve texture", edge, edge) {
        val bounds = RectF(0f, 0f, edge.toFloat(), edge.toFloat())
        drawBitmap(sleeveImage, null, bounds, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
    }.apply {
        setOutline(Outline().apply { setRoundRect(0, 0, edge, edge, 3f * density) })
        clipToOutline = true
        translationX = 12f * density
        translationY = 12f * density
    }
    val paper = queueWarmLayer("Counter-scaled queue paper", side, side) {
        drawColor(colors.canvas.toArgb())
        drawRenderNode(caustic)
        drawRenderNode(sleeve)
        val fade = RectF(0f, mid, side.toFloat(), mid + 12f * density)
        saveLayer(fade, null)
        drawRect(fade, ink)
        val mask = Paint().apply {
            shader = LinearGradient(0f, fade.top, 0f, fade.bottom, 0, -0x1000000, Shader.TileMode.CLAMP)
            blendMode = BlendMode.DST_IN
        }
        drawRect(fade, mask)
        restore()
    }.apply {
        scaleX = 1f / scale
        scaleY = 1f / scale
        setHasOverlappingRendering(false)
    }
    return queueWarmLayer("White-hole circle", side, side) { drawRenderNode(paper) }.apply {
        setOutline(Outline().apply { setOval(0, 0, side, side) })
        clipToOutline = true
        setHasOverlappingRendering(false)
        scaleX = scale
        scaleY = scale
        alpha = 0.72f
    }
}

private inline fun queueWarmLayer(name: String, width: Int, height: Int, record: Canvas.() -> Unit): RenderNode {
    val node = RenderNode(name).apply { setPosition(0, 0, width, height) }
    val canvas = node.beginRecording()
    try {
        canvas.record()
    } finally {
        node.endRecording()
    }
    return node
}
