package app.mimi.player.field.render

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.roundToInt

/** Match Chromium's resizeQuality=high cover enlargement with separable Mitchell sampling. */
internal fun enlargeCover(argb: IntArray, source: Int, target: Int): IntArray {
    val indices = IntArray(target * 4)
    val weights = FloatArray(target * 4)
    for (i in 0 until target) {
        val center = (i + .5) * source / target - .5
        val start = floor(center).toInt() - 1
        for (tap in 0..3) {
            val sample = start + tap
            indices[i * 4 + tap] = sample.coerceIn(0, source - 1)
            weights[i * 4 + tap] = mitchell(sample - center).toFloat()
        }
    }

    val horizontal = FloatArray(source * target * 4)
    for (y in 0 until source) for (x in 0 until target) {
        val destination = (y * target + x) * 4
        for (tap in 0..3) {
            val i = x * 4 + tap
            val pixel = argb[y * source + indices[i]]
            val alpha = pixel ushr 24
            val weight = weights[i]
            val premultiplied = weight * alpha / 255f
            horizontal[destination] += (pixel shr 16 and 255) * premultiplied
            horizontal[destination + 1] += (pixel shr 8 and 255) * premultiplied
            horizontal[destination + 2] += (pixel and 255) * premultiplied
            horizontal[destination + 3] += alpha * weight
        }
    }

    val output = IntArray(target * target)
    for (y in 0 until target) for (x in 0 until target) {
        var red = 0f
        var green = 0f
        var blue = 0f
        var alpha = 0f
        for (tap in 0..3) {
            val i = y * 4 + tap
            val pixel = (indices[i] * target + x) * 4
            val weight = weights[i]
            red += horizontal[pixel] * weight
            green += horizontal[pixel + 1] * weight
            blue += horizontal[pixel + 2] * weight
            alpha += horizontal[pixel + 3] * weight
        }
        val boundedAlpha = alpha.coerceIn(0f, 255f)
        if (boundedAlpha < .5f) continue
        val straight = 255f / boundedAlpha
        output[y * target + x] = (boundedAlpha.roundToInt() shl 24) or
            ((red * straight).roundToInt().coerceIn(0, 255) shl 16) or
            ((green * straight).roundToInt().coerceIn(0, 255) shl 8) or
            (blue * straight).roundToInt().coerceIn(0, 255)
    }
    return output
}

private fun mitchell(offset: Double): Double {
    val x = abs(offset)
    return when {
        x < 1 -> ((7 * x - 12) * x * x + 16.0 / 3) / 6
        x < 2 -> (((-7.0 / 3 * x + 12) * x - 20) * x + 32.0 / 3) / 6
        else -> 0.0
    }
}

/** Chromium's high-quality minification uses bilinear mip sampling with a half-level bias. */
internal class CoverDownsample {
    private var first = IntArray(0)
    private var second = IntArray(0)

    fun resize(source: IntArray, side: Int, output: IntArray, edge: Int) {
        for (i in 0 until side * side) source[i] = premultiply(source[i])
        val lastLevel = Integer.SIZE - Integer.numberOfLeadingZeros(side) - 1
        val lod = (log2(side.toDouble() / edge) - .5).coerceIn(0.0, lastLevel.toDouble())
        val level = lod.toInt()
        val mix = lod - level
        val capacity = (side / 2) * (side / 2)
        if (first.size < capacity) {
            first = IntArray(capacity)
            second = IntArray(capacity / 4)
        }
        var upper = source
        var width = side
        repeat(level) {
            val next = if (upper === first) second else first
            reduce(upper, width, next)
            upper = next
            width /= 2
        }
        val lower = if (upper === first) second else first
        if (mix > 0.0) reduce(upper, width, lower)
        val upperAxis = Axis(width, edge)
        val lowerAxis = if (mix > 0.0) Axis(width / 2, edge) else upperAxis
        for (y in 0 until edge) for (x in 0 until edge) {
            val alpha = blend(upper, upperAxis, lower, lowerAxis, x, y, 24, mix).coerceIn(0.0, 255.0)
            val i = y * edge + x
            if (alpha < .5) {
                output[i] = 0
                continue
            }
            val straight = 255 / alpha
            val r = (blend(upper, upperAxis, lower, lowerAxis, x, y, 16, mix) * straight).roundToInt().coerceIn(0, 255)
            val g = (blend(upper, upperAxis, lower, lowerAxis, x, y, 8, mix) * straight).roundToInt().coerceIn(0, 255)
            val b = (blend(upper, upperAxis, lower, lowerAxis, x, y, 0, mix) * straight).roundToInt().coerceIn(0, 255)
            output[i] = (alpha.roundToInt() shl 24) or (r shl 16) or (g shl 8) or b
        }
    }

    // Exact 2:1 resizeQuality=high averages the premultiplied channels with truncation.
    fun halveMip(pixels: IntArray, side: Int) = reduce(pixels, side, pixels)

    // Even dimensions use a 2 × 2 box. Odd dimensions share the edge with a 3-tap triangle.
    private fun reduce(source: IntArray, width: Int, output: IntArray) {
        val next = width / 2
        val odd = width and 1 != 0
        val taps = if (odd) 3 else 2
        val divisor = if (odd) 16 else 4
        for (y in 0 until next) for (x in 0 until next) {
            val origin = 2 * (y * width + x)
            var a = 0
            var r = 0
            var g = 0
            var b = 0
            for (j in 0 until taps) for (i in 0 until taps) {
                val weight = if (odd) (if (i == 1) 2 else 1) * (if (j == 1) 2 else 1) else 1
                val pixel = source[origin + j * width + i]
                a += (pixel ushr 24) * weight
                r += (pixel ushr 16 and 255) * weight
                g += (pixel ushr 8 and 255) * weight
                b += (pixel and 255) * weight
            }
            output[y * next + x] = (a / divisor shl 24) or (r / divisor shl 16) or (g / divisor shl 8) or (b / divisor)
        }
    }

    fun premultiply(pixel: Int): Int {
        val alpha = pixel ushr 24
        if (alpha == 255) return pixel
        val r = ((pixel ushr 16 and 255) * alpha + 127) / 255
        val g = ((pixel ushr 8 and 255) * alpha + 127) / 255
        val b = ((pixel and 255) * alpha + 127) / 255
        return (alpha shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun straight(pixel: Int): Int {
        val alpha = pixel ushr 24
        if (alpha == 255 || alpha == 0) return pixel
        val r = ((pixel shr 16 and 255) * 255 + alpha / 2) / alpha
        val g = ((pixel shr 8 and 255) * 255 + alpha / 2) / alpha
        val b = ((pixel and 255) * 255 + alpha / 2) / alpha
        return (alpha shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun blend(
        upper: IntArray, upperAxis: Axis, lower: IntArray, lowerAxis: Axis,
        x: Int, y: Int, shift: Int, mix: Double,
    ): Double {
        val a = upperAxis.sample(upper, x, y, shift)
        return if (mix == 0.0) a else a + (lowerAxis.sample(lower, x, y, shift) - a) * mix
    }

    private class Axis(private val width: Int, edge: Int) {
        private val start = IntArray(edge)
        private val end = IntArray(edge)
        private val fraction = DoubleArray(edge)

        init {
            for (i in 0 until edge) {
                val center = (i + .5) * width / edge - .5
                val left = floor(center).toInt()
                start[i] = left.coerceIn(0, width - 1)
                end[i] = (left + 1).coerceIn(0, width - 1)
                fraction[i] = center - left
            }
        }

        fun sample(image: IntArray, x: Int, y: Int, shift: Int): Double {
            val firstRow = start[y] * width
            val lastRow = end[y] * width
            val a = image[firstRow + start[x]] ushr shift and 255
            val b = image[firstRow + end[x]] ushr shift and 255
            val c = image[lastRow + start[x]] ushr shift and 255
            val d = image[lastRow + end[x]] ushr shift and 255
            val top = a + (b - a) * fraction[x]
            val bottom = c + (d - c) * fraction[x]
            return top + (bottom - top) * fraction[y]
        }
    }
}
