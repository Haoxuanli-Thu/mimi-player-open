package app.mimi.player.ui.press

import kotlin.math.floor
import kotlin.math.roundToInt

/** Normalizes the cover for the 2.7.1 software canvas palette calculation. */
internal object PressCoverSampler {
    const val Size = 32

    /** [pixels] is owned by the caller and is converted to premultiplied ARGB in place. */
    fun normalize(pixels: IntArray, width: Int, height: Int): IntArray {
        for (index in pixels.indices) {
            val color = pixels[index]
            val alpha = color ushr 24
            if (alpha != 255) {
                fun premultiply(shift: Int) = ((color ushr shift and 255) * alpha + 127) / 255
                pixels[index] = argb(alpha, premultiply(16), premultiply(8), premultiply(0))
            }
        }
        var targetWidth = width
        var targetHeight = height
        // The browser's decode cache rounds JPEG-compatible mip dimensions upward.
        while ((targetWidth + 1) / 2 >= Size && (targetHeight + 1) / 2 >= Size) {
            targetWidth = (targetWidth + 1) / 2
            targetHeight = (targetHeight + 1) / 2
        }
        var sampling = Pixels(pixels, width, height)
        if (targetWidth != width || targetHeight != height) {
            // Skia builds floor-sized mips and uses the level that can still feed the cached size.
            var ratio = maxOf(width / targetWidth, height / targetHeight)
            while (ratio >= 2) {
                sampling = sampling.half()
                ratio /= 2
            }
            if (sampling.width != targetWidth || sampling.height != targetHeight) {
                sampling = sampling.resize(targetWidth, targetHeight, fine = true)
            }
        }
        val result = sampling.resize(Size, Size, fine = false).pixels
        for (index in result.indices) {
            val color = result[index]
            val alpha = color ushr 24
            if (alpha != 0 && alpha != 255) {
                fun expand(shift: Int) = Math.rint((color ushr shift and 255) * 255.0 / alpha).toInt().coerceAtMost(255)
                result[index] = argb(alpha, expand(16), expand(8), expand(0))
            }
        }
        return result
    }

    private data class Pixels(val pixels: IntArray, val width: Int, val height: Int) {
        fun half(): Pixels {
            val targetWidth = maxOf(1, width / 2)
            val targetHeight = maxOf(1, height / 2)
            val xWeights = mipWeights(width)
            val yWeights = mipWeights(height)
            val divisor = xWeights.sum() * yWeights.sum()
            val result = IntArray(targetWidth * targetHeight)
            for (y in 0 until targetHeight) for (x in 0 until targetWidth) {
                var sum = 0L
                for (dy in yWeights.indices) for (dx in xWeights.indices) {
                    val sample = pixels[(y * 2 + dy) * width + x * 2 + dx]
                    sum += unpack(sample) * xWeights[dx] * yWeights[dy]
                }
                fun channel(shift: Int) = (sum ushr shift and 0xffffL).toInt() / divisor
                result[y * targetWidth + x] = argb(channel(48), channel(32), channel(16), channel(0))
            }
            return Pixels(result, targetWidth, targetHeight)
        }

        fun resize(targetWidth: Int, targetHeight: Int, fine: Boolean): Pixels {
            if (targetWidth == width && targetHeight == height) return this
            val columns = interpolation(width, targetWidth)
            val rows = interpolation(height, targetHeight)
            val result = IntArray(targetWidth * targetHeight)
            for ((y, row) in rows.withIndex()) for ((x, column) in columns.withIndex()) {
                val a = pixels[row.left * width + column.left]
                val b = pixels[row.left * width + column.right]
                val c = pixels[row.right * width + column.left]
                val d = pixels[row.right * width + column.right]
                val w0: Int
                val w1: Int
                val w2: Int
                val w3: Int
                val shift: Int
                val bias: Int
                if (fine) {
                    val fx = column.fraction
                    val fy = row.fraction
                    shift = 12
                    val scale = 1 shl shift
                    w0 = ((1 - fx) * (1 - fy) * scale).roundToInt()
                    w1 = (fx * (1 - fy) * scale).roundToInt()
                    w2 = ((1 - fx) * fy * scale).roundToInt()
                    w3 = scale - w0 - w1 - w2
                    bias = scale / 2
                } else {
                    // The 2.7.1 final bilinear blit truncates both fractions to four bits.
                    val fx = (column.fraction * 16).toInt()
                    val fy = (row.fraction * 16).toInt()
                    w0 = (16 - fx) * (16 - fy)
                    w1 = fx * (16 - fy)
                    w2 = (16 - fx) * fy
                    w3 = fx * fy
                    shift = 8
                    bias = 0
                }
                fun channel(bits: Int): Int {
                    val sum = (a ushr bits and 255) * w0 + (b ushr bits and 255) * w1 +
                        (c ushr bits and 255) * w2 + (d ushr bits and 255) * w3
                    return (sum + bias) shr shift
                }
                result[y * targetWidth + x] = argb(channel(24), channel(16), channel(8), channel(0))
            }
            return Pixels(result, targetWidth, targetHeight)
        }
    }

    private data class SamplingPoint(val left: Int, val right: Int, val fraction: Double)

    private fun interpolation(source: Int, target: Int): List<SamplingPoint> = List(target) { pixel ->
        val position = (pixel + .5) * source / target - .5
        val before = floor(position).toInt()
        SamplingPoint(before.coerceIn(0, source - 1), (before + 1).coerceIn(0, source - 1), position - before)
    }

    private fun mipWeights(edge: Int): IntArray = when {
        edge == 1 -> intArrayOf(1)
        edge % 2 == 0 -> intArrayOf(1, 1)
        else -> intArrayOf(1, 2, 1)
    }

    private fun unpack(pixel: Int): Long =
        (pixel ushr 24).toLong().shl(48) or (pixel ushr 16 and 255).toLong().shl(32) or
            (pixel ushr 8 and 255).toLong().shl(16) or (pixel and 255).toLong()

    private fun argb(a: Int, r: Int, g: Int, b: Int): Int = (a shl 24) or (r shl 16) or (g shl 8) or b
}
