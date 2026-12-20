package app.mimi.player.ui.player

import android.os.Trace
import android.graphics.Canvas as NativeCanvas
import android.graphics.BlendMode as NativeBlendMode
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RenderNode
import android.graphics.Shader
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import app.mimi.player.BuildConfig
import app.mimi.player.ui.copy.Copy
import app.mimi.player.ui.press.PressColors
import app.mimi.player.ui.press.PressTint
import app.mimi.player.ui.press.PressPill
import app.mimi.player.ui.press.blurRadiusFromSigma
import kotlin.math.pow

/** Thirty-two normalized bands, sampled on the elapsed-realtime clock. Never mutate an emitted array. */
@Immutable
class PlayerSpectrumSample(val levels: FloatArray, val sampledAtNanos: Long)

internal class PlayerSpectrumRenderer(private val tint: Color, private val deep: Color, private val ink: Color) {
    private val shown = FloatArray(BANDS)
    private val peaks = FloatArray(BANDS)
    private val fall = FloatArray(BANDS)
    private val bars = Path()
    private val reflection = Path()
    private val barCorners = FloatArray(8)
    private val reflectionCorners = FloatArray(8)
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG)
    private val mask = Paint()
    private var gradient: LinearGradient? = null
    private var reflectionGradient: LinearGradient? = null
    private var bloom: RadialGradient? = null
    private var height = 0f
    private var maskWidth = 0f
    private var base = 0f
    private var usable = 0f
    private var lastNanos = 0L
    var needsFrames by mutableStateOf(false)
        private set

    fun draw(
        canvas: NativeCanvas,
        width: Float,
        height: Float,
        sample: PlayerSpectrumSample?,
        nanos: Long,
        playing: Boolean,
        gain: Float = 1f,
    ) {
        if (height <= 0f || width <= 0f) return
        if (maskWidth != width) {
            maskWidth = width
            mask.shader = LinearGradient(
                0f, 0f, width, 0f,
                intArrayOf(0, android.graphics.Color.BLACK, android.graphics.Color.BLACK, 0),
                floatArrayOf(0f, .07f, .93f, 1f), Shader.TileMode.CLAMP,
            )
            mask.blendMode = NativeBlendMode.DST_IN
        }
        if (this.height != height) {
            this.height = height
            base = kotlin.math.round(height * .74f)
            usable = base - height * .06f
            gradient = LinearGradient(0f, base - usable, 0f, base, tint.toArgb(), deep.toArgb(), Shader.TileMode.CLAMP)
            reflectionGradient = LinearGradient(0f, base + 2f, 0f, base + usable * .5f, tint.copy(alpha = .18f).toArgb(), tint.copy(alpha = 0f).toArgb(), Shader.TileMode.CLAMP)
            bloom = RadialGradient(0f, 0f, 1f, tint.toArgb(), tint.copy(alpha = 0f).toArgb(), Shader.TileMode.CLAMP)
        }

        // Never reuse peaks from a previous input, including a pause in the same display frame.
        val live = playing && sample != null && nanos - sample.sampledAtNanos < 500_000_000L &&
            sample.levels.any { it > 0f }
        if (!live) {
            if (needsFrames) {
                shown.fill(0f)
                peaks.fill(0f)
                fall.fill(0f)
                needsFrames = false
            }
            lastNanos = 0L
        } else if (nanos != lastNanos) {
            lastNanos = nanos
            var unsettled = false
            for (i in 0 until BANDS) {
                val goal = sample.levels.getOrNull(i)?.coerceIn(0f, 1f) ?: 0f
                shown[i] += (goal - shown[i]) * if (goal > shown[i]) .5f else .14f
                if (shown[i] >= peaks[i]) {
                    peaks[i] = shown[i]
                    fall[i] = 0f
                } else {
                    fall[i] += .0009f
                    peaks[i] = maxOf(shown[i], peaks[i] - fall[i])
                }
                unsettled = unsettled || shown[i] >= .002f || peaks[i] >= .002f
            }
            needsFrames = unsettled
        }

        canvas.saveLayer(0f, 0f, width, height, null)
        val bass = (shown[0] + shown[1] + shown[2] + shown[3]) * gain / 4
        if (bass > .02f) {
            val radius = minOf(base, height - base) / .55f * (.55f + bass * .45f)
            canvas.save()
            canvas.translate(width / 2f, base)
            canvas.scale(radius * 1.7f, radius * .55f)
            brush.shader = bloom
            brush.alpha = ((.34f * bass + .05f) * 255).toInt()
            canvas.drawCircle(0f, 0f, 1f, brush)
            canvas.restore()
        }
        brush.alpha = 255
        val gap = width / (BANDS * 2)
        val mid = width / 2f
        val bar = maxOf(2f, gap * .56f)
        bars.rewind()
        reflection.rewind()
        for (i in 0 until BANDS) {
            val h = maxOf(bar * .9f, shown[i].pow(.85f) * usable * gain)
            val reflected = h / 2f
            val round = minOf(bar, h) / 2f
            val reflectionRadius = minOf(bar, reflected) / 2f
            barCorners.fill(round, toIndex = 4)
            reflectionCorners.fill(reflectionRadius, fromIndex = 4)
            val distance = (i + .5f) * gap
            val left = mid - distance - bar / 2f
            val right = mid + distance - bar / 2f
            bars.addRoundRect(left, base - h, left + bar, base, barCorners, Path.Direction.CW)
            bars.addRoundRect(right, base - h, right + bar, base, barCorners, Path.Direction.CW)
            reflection.addRoundRect(left, base + 2f, left + bar, base + 2f + reflected, reflectionCorners, Path.Direction.CW)
            reflection.addRoundRect(right, base + 2f, right + bar, base + 2f + reflected, reflectionCorners, Path.Direction.CW)
        }
        brush.color = Color.White.toArgb()
        brush.shader = gradient
        val sigma = kotlin.math.round(height * .08f) / 2f
        brush.setShadowLayer(blurRadiusFromSigma(sigma), 0f, 0f, tint.copy(alpha = .55f).toArgb())
        canvas.drawPath(bars, brush)
        brush.clearShadowLayer()
        brush.shader = reflectionGradient
        canvas.drawPath(reflection, brush)
        brush.shader = null
        brush.color = ink.copy(alpha = .55f).toArgb()
        val capHeight = maxOf(1.5f, bar * .35f)
        for (i in 0 until BANDS) {
            if (peaks[i] * gain < .06f) continue
            val y = base - peaks[i].pow(.85f) * usable * gain - bar * 1.4f
            val distance = (i + .5f) * gap
            val left = mid - distance - bar / 2f
            val right = mid + distance - bar / 2f
            canvas.drawRect(left, y, left + bar, y + capHeight, brush)
            canvas.drawRect(right, y, right + bar, y + capHeight, brush)
        }
        brush.color = ink.copy(alpha = .12f).toArgb()
        canvas.drawRect(0f, base + 1f, width, base + 1f + maxOf(1f, height * .004f), brush)
        canvas.drawRect(0f, 0f, width, height, mask)
        canvas.restore()
    }

    private companion object {
        const val BANDS = 32
    }
}

@Composable
internal fun PlayerSpectrumStrip(
    tint: Color,
    deep: Color,
    ink: Color,
    nanos: () -> Long,
    sample: () -> PlayerSpectrumSample?,
    playing: () -> Boolean,
    onEnableSpectrum: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val renderer = remember(tint, deep, ink) { PlayerSpectrumRenderer(tint, deep, ink) }
    val cache = LocalCaseDeck.current
    val handoff = LocalDiscHandoff.current
    var bounds by remember { mutableStateOf(IntSize.Zero) }
    val still = if (cache) rememberCaseInk(bounds.width, bounds.height, tint, deep, ink) { canvas ->
        PlayerSpectrumRenderer(tint, deep, ink).draw(canvas, canvas.width.toFloat(), canvas.height.toFloat(), null, 0L, false)
    } else null
    Box(modifier.fillMaxWidth().height(56.dp), contentAlignment = Alignment.Center) {
        val canvasSize = Modifier.matchParentSize()
        Canvas(if (cache) canvasSize.onSizeChanged { bounds = it } else canvasSize) {
            if (handoff?.controlsVisible == false) return@Canvas
            val active = playing()
            val levels = if (active) sample() else null
            val image = still?.value
            if (image != null && levels == null && !renderer.needsFrames &&
                image.width == size.width.toInt() && image.height == size.height.toInt()) {
                // Do not subscribe to the 120 Hz clock just to redraw the same masked baseline.
                drawIntoCanvas { it.nativeCanvas.drawBitmap(image, 0f, 0f, null) }
                return@Canvas
            }
            val frames = active || renderer.needsFrames
            val trace = BuildConfig.BUILD_TYPE == "qa" && Trace.isEnabled()
            if (trace) Trace.beginSection("mimi:player-spectrum:draw")
            try {
                drawIntoCanvas {
                    renderer.draw(
                        it.nativeCanvas, size.width, size.height,
                        levels,
                        if (frames) nanos() else 0L,
                        active,
                        gain = handoff?.chrome ?: 1f,
                    )
                }
            } finally {
                if (trace) Trace.endSection()
            }
        }
        if (onEnableSpectrum != null) PressPill(Copy.Player.showSpectrum, onEnableSpectrum, small = true)
    }
}

/** Exercise the larger path mask used by a tall, live spectrum inside the cached control band.
 * Use a private renderer so the player cannot inherit the warm-up's levels or peaks. */
internal fun recordCaseSpectrumWarmup(canvas: NativeCanvas, density: Float) {
    val width = (374f * density).toInt()
    val height = (56f * density).toInt()
    val tint = PressTint.Citron.light
    val renderer = PlayerSpectrumRenderer(tint.tint, tint.deep, PressColors.Light.ink)
    val sample = PlayerSpectrumSample(FloatArray(32) { 1f - it * .02f }, 1L)
    val band = RenderNode("Live case spectrum").apply {
        setPosition(0, 0, width, height)
        setUseCompositingLayer(true, null)
    }
    val layer = band.beginRecording()
    try {
        for (frame in 1L..3L) {
            renderer.draw(layer, width.toFloat(), height.toFloat(), sample, frame, playing = true)
        }
    } finally {
        band.endRecording()
    }
    canvas.drawRenderNode(band)
}
