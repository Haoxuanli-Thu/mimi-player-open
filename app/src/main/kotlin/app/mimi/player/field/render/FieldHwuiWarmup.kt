package app.mimi.player.field.render

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.HardwareRenderer
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.graphics.Typeface
import android.media.ImageReader
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.Trace
import android.util.Log
import android.util.Size
import androidx.compose.ui.graphics.toArgb
import app.mimi.player.ui.press.PressColors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToInt

/** Warm the process RenderThread's Skia pipelines after the host's first visible frame. */
object FieldHwuiWarmup {
    private val scheduled = AtomicBoolean()
    private val done = MutableStateFlow(false)
    val finished: StateFlow<Boolean> = done.asStateFlow()

    fun schedule(
        density: Float,
        fonts: FieldFonts? = null,
        recordExtra: ((Canvas, Float) -> Unit)? = null,
        recordAdditional: ((Canvas, Float) -> Unit)? = null,
        additionalViewport: Size? = null,
    ) {
        if (!scheduled.compareAndSet(false, true)) return
        Handler(Looper.getMainLooper()).post {
            Looper.myQueue().addIdleHandler {
                Thread({
                    Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                    Trace.beginSection("mimi:hwui:warmup")
                    try {
                        warm(density.coerceIn(1f, 4f), fonts, recordExtra, recordAdditional, additionalViewport)
                    } catch (error: RuntimeException) {
                        Log.w("MimiField", "Offscreen HWUI warmup failed", error)
                    } finally {
                        Trace.endSection()
                        done.value = true
                    }
                }, "MimiHwuiWarm").apply { isDaemon = true; start() }
                false
            }
        }
    }

    private fun warm(
        scale: Float,
        fonts: FieldFonts?,
        recordExtra: ((Canvas, Float) -> Unit)?,
        recordAdditional: ((Canvas, Float) -> Unit)?,
        additionalViewport: Size?,
    ) {
        val side = (240 * scale).roundToInt()
        val viewport = additionalViewport?.takeIf { it.width > 0 && it.height > 0 }
        val extraRecordings = listOfNotNull(recordExtra, if (viewport == null) recordAdditional else null)
        val width = (1 + extraRecordings.size) * side
        val grain = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        try {
            val grainBase = PressColors.Light.hair.toArgb()
            val pixels = IntArray(16 * 16) { index -> grainBase + ((index * 13) and 7) }
            grain.setPixels(pixels, 0, 16, 0, 0, 16, 16)
            val light = content("Press light", PressColors.Light, side, scale, fonts, grain)
            val dark = content("Press dark", PressColors.Dark, side, scale, fonts, grain)
            val root = RenderNode("Mimi HWUI warmup").apply { setPosition(0, 0, width, side) }
            val canvas = root.beginRecording()
            try {
                canvas.drawColor(PressColors.Light.canvas.toArgb())
                canvas.drawRenderNode(light)
                // HWUI selects a different texture operation when the page is scaled and dimmed.
                canvas.saveLayerAlpha(0f, 0f, side.toFloat(), side.toFloat(), 179)
                canvas.translate(12 * scale, 12 * scale)
                canvas.scale(.94f, .94f)
                canvas.drawRenderNode(dark)
                canvas.restore()
                val transition = fieldTransition(side, scale, fonts)
                canvas.drawRenderNode(transition)
                drawDockBackdrop(canvas, transition, side, scale)
                canvas.drawRenderNode(clippedPaperLayer(side, scale))
                extraRecordings.forEachIndexed { index, record ->
                    extraContent(side, side, (index + 1) * side, scale, record)?.let(canvas::drawRenderNode)
                }
            } finally {
                root.endRecording()
            }
            val renderer = HardwareRenderer()
            try {
                renderer.setOpaque(true)
                renderer.setLightSourceGeometry(side / 2f, 0f, 600 * scale, 400 * scale)
                renderer.setLightSourceAlpha(.18f, .3f)
                drawOffscreen(renderer, root)
                if (viewport != null && recordAdditional != null) {
                    Trace.beginSection("mimi:hwui:warmup-additional")
                    try {
                        extraContent(viewport.width, viewport.height, 0, scale, recordAdditional)?.let { layer ->
                            renderer.setLightSourceGeometry(viewport.width / 2f, 0f, 600 * scale, 400 * scale)
                            drawOffscreen(renderer, layer)
                        }
                    } finally {
                        Trace.endSection()
                    }
                }
            } finally {
                renderer.destroy()
            }
        } finally {
            grain.recycle()
        }
    }

    private fun drawOffscreen(renderer: HardwareRenderer, layer: RenderNode) {
        ImageReader.newInstance(layer.width, layer.height, PixelFormat.RGBA_8888, 2).use { reader ->
            try {
                renderer.setSurface(reader.surface)
                renderer.setContentRoot(layer)
                renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
                reader.acquireLatestImage()?.close()
            } finally {
                renderer.setSurface(null)
            }
        }
    }

    private fun content(
        name: String,
        colors: PressColors,
        size: Int,
        scale: Float,
        fonts: FieldFonts?,
        grain: Bitmap,
    ): RenderNode {
        val w = size.toFloat()
        val paper = colors.paper.toArgb()
        val base = colors.canvas.toArgb()
        val ink = colors.ink.toArgb()
        val transparent = base and 0x00ffffff
        val radius = 22 * scale
        val texture = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val card = RenderNode(name).apply {
            setPosition(0, 0, size, size)
            setOutline(Outline().apply { setRoundRect(0, 0, size, size, radius) })
            setClipToOutline(true)
            setElevation(4 * scale)
        }
        val canvas = card.beginRecording()
        try {
            texture.color = paper
            canvas.drawRoundRect(0f, 0f, w, w, radius, radius, texture)
            texture.shader = LinearGradient(0f, 0f, 0f, 44 * scale, base, transparent, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, w, 44 * scale, texture)
            texture.shader = LinearGradient(0f, w - 72 * scale, 0f, w, transparent, base, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, w - 72 * scale, w, w, texture)
            texture.shader = RadialGradient(w * .65f, w * .55f, w / 3, paper, base, Shader.TileMode.CLAMP)
            canvas.drawCircle(w * .65f, w * .55f, w / 3, texture)
            val box = RectF(w * .08f, w * .38f, w * .42f, w * .74f)
            val clip = Path().apply { addRoundRect(box, 9 * scale, 9 * scale, Path.Direction.CW) }
            canvas.save()
            canvas.clipPath(clip)
            texture.shader = BitmapShader(grain, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
            canvas.drawRect(box, texture)
            texture.shader = null
            texture.alpha = 192
            canvas.drawBitmap(grain, null, box, texture)
            canvas.restore()
            texture.color = ink
            texture.textSize = 18 * scale
            texture.typeface = fonts?.serif ?: Typeface.SERIF
            canvas.drawText("原声架  Settings", 12 * scale, 27 * scale, texture)
            texture.typeface = fonts?.mono600 ?: Typeface.MONOSPACE
            canvas.drawText("01 : 12", 12 * scale, 53 * scale, texture)
            canvas.drawRenderNode(blurredText(size, scale, texture))
        } finally {
            card.endRecording()
        }
        return card
    }

    private fun blurredText(size: Int, scale: Float, paint: Paint): RenderNode {
        val title = RenderNode("Press title blur").apply {
            setPosition(0, 0, size, size)
            setRenderEffect(RenderEffect.createBlurEffect(3 * scale, 3 * scale, Shader.TileMode.DECAL))
        }
        val canvas = title.beginRecording()
        try {
            canvas.drawText("12 · Track", 16 * scale, 172 * scale, paint)
        } finally {
            title.endRecording()
        }
        return title
    }

    private fun fieldTransition(size: Int, scale: Float, fonts: FieldFonts?): RenderNode {
        val scene = RenderNode("Field transition").apply { setPosition(0, 0, size, size) }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
        val paper = PressColors.Light.canvas.toArgb()
        val transparent = paper and 0x00ffffff
        val width = size.toFloat()
        val canvas = scene.beginRecording()
        try {
            for (incoming in listOf(false, true)) {
                val page = RenderNode("Field page").apply {
                    setPosition(0, 0, size, size)
                    // Exercise both pixel-aligned and fractional translations of the field strips.
                    setTranslationX(if (incoming) 27.5f * scale else -27 * scale)
                    setAlpha(if (incoming) .62f else .38f)
                }
                val pageCanvas = page.beginRecording()
                try {
                    paint.color = paper
                    pageCanvas.drawRect(0f, 0f, width, 54 * scale, paint)
                    pageCanvas.save()
                    pageCanvas.translate(0f, 54 * scale)
                    paint.shader = LinearGradient(0f, 0f, 0f, 44 * scale, paper, transparent, Shader.TileMode.CLAMP)
                    pageCanvas.drawRect(0f, 0f, width, 44 * scale, paint)
                    pageCanvas.restore()
                    pageCanvas.save()
                    pageCanvas.translate(0f, width - 98 * scale + .5f)
                    paint.shader = LinearGradient(0f, 0f, 0f, 72 * scale, transparent, paper, Shader.TileMode.CLAMP)
                    pageCanvas.drawRect(0f, 0f, width, 72 * scale, paint)
                    pageCanvas.restore()
                    paint.shader = null
                    pageCanvas.drawRect(0f, width - 26 * scale, width, width, paint)
                    paint.color = PressColors.Light.ink.toArgb()
                    paint.typeface = fonts?.serif ?: Typeface.SERIF
                    paint.textSize = 24 * scale
                    pageCanvas.drawText(if (incoming) "环境音" else "原声架", 35 * scale, 44 * scale, paint)
                    paint.textSize = 17 * scale
                    val hud = blurredText(size, scale, paint).apply {
                        setTranslationY(4 * scale)
                        setAlpha(.6f)
                    }
                    pageCanvas.drawRenderNode(hud)
                } finally {
                    page.endRecording()
                }
                if (incoming) {
                    canvas.save()
                    canvas.clipRect(0f, 0f, width, 98 * scale)
                    canvas.drawRenderNode(page)
                    canvas.restore()
                    canvas.save()
                    canvas.clipRect(0f, width - 98 * scale, width, width)
                    canvas.drawRenderNode(page)
                    canvas.restore()
                } else {
                    canvas.drawRenderNode(page)
                }
            }
        } finally {
            scene.endRecording()
        }
        return scene
    }

    private fun drawDockBackdrop(canvas: Canvas, source: RenderNode, size: Int, scale: Float) {
        val inset = (18 * scale).roundToInt()
        val height = (54 * scale).roundToInt()
        val width = size - inset * 2
        val top = size - inset - height
        val blur = 20 * scale
        val margin = (3 * blur).roundToInt()
        val dock = RenderNode("Tab backdrop").apply {
            setPosition(inset - margin, top - margin, inset + width + margin, top + height + margin)
            setRenderEffect(RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP))
            val saturation = ColorMatrix().apply { setSaturation(1.5f) }
            val filter = Paint().apply { colorFilter = ColorMatrixColorFilter(saturation) }
            setUseCompositingLayer(true, filter)
        }
        val capture = dock.beginRecording()
        try {
            capture.translate((margin - inset).toFloat(), (margin - top).toFloat())
            capture.drawRenderNode(source)
        } finally {
            dock.endRecording()
        }
        val capsule = RectF(inset.toFloat(), top.toFloat(), (inset + width).toFloat(), (top + height).toFloat())
        val outline = Path().apply { addRoundRect(capsule, height / 2f, height / 2f, Path.Direction.CW) }
        canvas.save()
        canvas.clipPath(outline)
        canvas.drawRenderNode(dock)
        canvas.restore()
    }

    private fun clippedPaperLayer(width: Int, scale: Float): RenderNode {
        val height = (54 * scale).roundToInt()
        val node = RenderNode("Tab chrome clipped paper").apply {
            setPosition(0, 0, width, height)
            setOutline(Outline().apply { setRoundRect(0, 0, width, height, height / 2f) })
            setClipToOutline(true)
            setUseCompositingLayer(true, null)
            setAlpha(.48f)
            setTranslationX(12.5f * scale)
        }
        val canvas = node.beginRecording()
        try {
            val paper = PressColors.Light.canvas.toArgb()
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = paper }
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
            canvas.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(), 163)
            canvas.drawRect(0f, 0f, width.toFloat(), 24 * scale, paint)
            paint.shader = LinearGradient(0f, 24 * scale, 0f, height.toFloat(), paper, paper and 0x00ffffff, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 24 * scale, width.toFloat(), height.toFloat(), paint)
            canvas.restore()
        } finally {
            node.endRecording()
        }
        return node
    }

    private fun extraContent(width: Int, height: Int, left: Int, scale: Float, record: (Canvas, Float) -> Unit): RenderNode? {
        val node = RenderNode("Additional HWUI warmup").apply {
            setPosition(left, 0, left + width, height)
            setClipToBounds(true)
        }
        return try {
            val canvas = node.beginRecording()
            try {
                record(canvas, scale)
            } finally {
                node.endRecording()
            }
            node
        } catch (error: RuntimeException) {
            Log.w("MimiField", "Additional HWUI warmup recording failed", error)
            null
        }
    }
}
