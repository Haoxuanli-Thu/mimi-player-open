package app.mimi.player.ui.press

import android.graphics.Bitmap
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

@Immutable
data class PressCoverColors(val p1: Color, val p2: Color, val p3: Color)

/** 2.7.1 cover-palette.js, followed by the nearest-pressing tint selection in press-core.js. */
object PressCoverPalette {
    private const val CacheLimit = 256
    private val cache = LinkedHashMap<String, PressCoverColors>(CacheLimit, .75f, true)
    private val bundled = mapOf(
        "rain" to PressTint.Bottle,
        "shore" to PressTint.Cobalt, "room" to PressTint.Citron,
    )
    private val tintHues = doubleArrayOf(16.0, 172.0, 322.0, 46.0, 225.0)

    fun shouldExtract(coverKey: String?, autoPalette: Boolean? = null): Boolean =
        autoPalette ?: (coverKey !in bundled)

    fun tintFor(workId: String?, name: String?, coverKey: String? = null, color: Color? = null): PressTint =
        bundled[coverKey] ?: color?.let(::tintFromColor)
        ?: PressTint.entries[(pressHash(workId?.takeIf { it.isNotEmpty() } ?: name.orEmpty()) % PressTint.entries.size).toInt()]

    fun tintFromColor(color: Color): PressTint? {
        val argb = color.toArgb()
        val r = (argb ushr 16 and 255) / 255.0
        val g = (argb ushr 8 and 255) / 255.0
        val b = (argb and 255) / 255.0
        val max = maxOf(r, g, b)
        val delta = max - minOf(r, g, b)
        if (delta < .06) return null
        val hue = when (max) {
            r -> ((g - b) / delta) % 6
            g -> (b - r) / delta + 2
            else -> (r - g) / delta + 4
        }
        val degrees = (hue * 60 + 360) % 360
        return PressTint.entries.minBy { hueDistance(degrees, tintHues[it.ordinal]) }
    }

    fun cached(source: String): PressCoverColors? = synchronized(cache) { cache[cacheKey(source)] }

    suspend fun extract(bitmap: Bitmap, source: String = ""): PressCoverColors = withContext(Dispatchers.Default) {
        val software = if (bitmap.config == Bitmap.Config.HARDWARE) {
            bitmap.copy(Bitmap.Config.ARGB_8888, false)
        } else {
            bitmap
        }
        try {
            val pixels = IntArray(software.width * software.height)
            software.getPixels(pixels, 0, software.width, 0, 0, software.width, software.height)
            extractPixels(PressCoverSampler.normalize(pixels, software.width, software.height)).also { remember(source, it) }
        } finally {
            if (software !== bitmap) software.recycle()
        }
    }

    /**
     * The pixel algorithm takes unpremultiplied sRGB ARGB, in the same row order as canvas ImageData.
     * Call off the main thread when processing a cover.
     */
    fun extractPixels(pixels: IntArray): PressCoverColors {
        val buckets = Array(12) { Bucket() }
        for (pixel in pixels) {
            if (pixel ushr 24 < 128) continue
            val hsl = rgbToHsl(pixel ushr 16 and 255, pixel ushr 8 and 255, pixel and 255)
            if (hsl.l < .14 || hsl.l > .88 || hsl.s < .16) continue
            val bucket = buckets[(hsl.h / 30).toInt().coerceIn(0, 11)]
            val weight = hsl.s
            val angle = hsl.h * PI / 180
            bucket.count += 1
            bucket.weight += weight
            bucket.sin += sin(angle) * weight
            bucket.cos += cos(angle) * weight
            bucket.saturation += hsl.s * weight
            bucket.lightness += hsl.l * weight
        }
        val clusters = buckets.filter { it.count > 0 && it.weight > 0 }.map {
            var hue = atan2(it.sin, it.cos) * 180 / PI
            if (hue < 0) hue += 360
            Cluster(Hsl(hue, it.saturation / it.weight, it.lightness / it.weight), it.count)
        }.sortedWith(compareByDescending<Cluster> { it.count }.thenBy { it.color.h })

        val seen = mutableSetOf<Int>()
        val colors = pickThree(clusters.map { it.color }).map { initial ->
            var color = initial
            var rgb = toVibrantRgb(color)
            var guard = 0
            while (rgb in seen && guard < 12) {
                color = color.copy(h = color.h + 30)
                rgb = toVibrantRgb(color)
                guard += 1
            }
            seen.add(rgb)
            Color(rgb or 0xff000000.toInt())
        }
        return PressCoverColors(colors[0], colors[1], colors[2])
    }

    private fun remember(source: String, colors: PressCoverColors) {
        if (source.isEmpty()) return
        synchronized(cache) {
            cache[cacheKey(source)] = colors
            if (cache.size > CacheLimit) cache.entries.iterator().apply { next(); remove() }
        }
    }

    private fun cacheKey(source: String): String = if (source.length <= 200) {
        source
    } else {
        "${source.length}:${source.take(64)}:${source.takeLast(64)}"
    }

    private data class Hsl(val h: Double, val s: Double, val l: Double)
    private data class Cluster(val color: Hsl, val count: Int)
    private class Bucket {
        var count = 0
        var sin = 0.0
        var cos = 0.0
        var saturation = 0.0
        var lightness = 0.0
        var weight = 0.0
    }

    private fun hueDistance(a: Double, b: Double): Double {
        val delta = abs(a - b) % 360
        return if (delta > 180) 360 - delta else delta
    }

    private fun normalHue(hue: Double) = ((hue % 360) + 360) % 360

    private fun rgbToHsl(red: Int, green: Int, blue: Int): Hsl {
        val r = red / 255.0
        val g = green / 255.0
        val b = blue / 255.0
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val lightness = (max + min) / 2
        val delta = max - min
        if (delta == 0.0) return Hsl(0.0, 0.0, lightness)

        val saturation = if (lightness > .5) delta / (2 - max - min) else delta / (max + min)
        var hue = when (max) {
            r -> (g - b) / delta + if (g < b) 6 else 0
            g -> (b - r) / delta + 2
            else -> (r - g) / delta + 4
        } * 60
        if (hue >= 360) hue -= 360
        if (hue < 0) hue += 360
        return Hsl(hue, saturation, lightness)
    }

    private fun clampVibrant(color: Hsl) =
        Hsl(normalHue(color.h), color.s.coerceIn(.56, .80), color.l.coerceIn(.49, .60))

    private fun hslToRgb(color: Hsl): Int {
        val chroma = (1 - abs(2 * color.l - 1)) * color.s
        val hp = normalHue(color.h) / 60
        val x = chroma * (1 - abs((hp % 2) - 1))
        val (r, g, b) = when {
            hp < 1 -> Triple(chroma, x, 0.0)
            hp < 2 -> Triple(x, chroma, 0.0)
            hp < 3 -> Triple(0.0, chroma, x)
            hp < 4 -> Triple(0.0, x, chroma)
            hp < 5 -> Triple(x, 0.0, chroma)
            else -> Triple(chroma, 0.0, x)
        }
        val offset = color.l - chroma / 2
        fun byte(value: Double) = floor((value + offset) * 255 + .5).toInt().coerceIn(0, 255)
        return (byte(r) shl 16) or (byte(g) shl 8) or byte(b)
    }

    private fun rgbDistance(a: Hsl, b: Hsl): Double {
        val rgbA = hslToRgb(clampVibrant(a))
        val rgbB = hslToRgb(clampVibrant(b))
        val dr = (rgbA ushr 16) - (rgbB ushr 16)
        val dg = (rgbA ushr 8 and 255) - (rgbB ushr 8 and 255)
        val db = (rgbA and 255) - (rgbB and 255)
        return sqrt((dr * dr + dg * dg + db * db).toDouble())
    }

    private fun farEnough(color: Hsl, picked: List<Hsl>): Boolean =
        picked.all { hueDistance(color.h, it.h) >= 28 || rgbDistance(color, it) >= 64 }

    private fun largestGapHue(picked: List<Hsl>): Double {
        if (picked.isEmpty()) return 0.0
        val hues = picked.map { normalHue(it.h) }.sorted()
        var bestGap = -1.0
        var midpoint = hues[0]
        for (index in hues.indices) {
            val a = hues[index]
            val b = hues[(index + 1) % hues.size]
            val gap = if (index == hues.lastIndex) b + 360 - a else b - a
            if (gap > bestGap) {
                bestGap = gap
                midpoint = (a + gap / 2) % 360
            }
        }
        return midpoint
    }

    private fun nudgeAnalogous(color: Hsl, picked: List<Hsl>): Double {
        for (direction in intArrayOf(1, -1)) {
            for (step in 1..72) {
                val hue = (color.h + direction * step + 360) % 360
                if (farEnough(color.copy(h = hue), picked)) return hue
            }
        }
        return largestGapHue(picked)
    }

    private fun toVibrantRgb(color: Hsl): Int {
        var current = clampVibrant(color)
        var rgb = hslToRgb(current)
        repeat(8) {
            val back = rgbToHsl(rgb ushr 16, rgb ushr 8 and 255, rgb and 255)
            val saturation = when {
                back.s < .52 -> minOf(.80, current.s + .025)
                back.s > .82 -> maxOf(.56, current.s - .025)
                else -> current.s
            }
            val lightness = when {
                back.l < .46 -> minOf(.60, current.l + .02)
                back.l > .62 -> maxOf(.49, current.l - .02)
                else -> current.l
            }
            if (back.s in .52.. .82 && back.l in .46.. .62) return rgb
            current = current.copy(s = saturation, l = lightness)
            rgb = hslToRgb(current)
        }
        return rgb
    }

    private fun pickThree(clusters: List<Hsl>): List<Hsl> {
        if (clusters.isEmpty()) return listOf(Hsl(32.0, .64, .52), Hsl(200.0, .58, .50), Hsl(350.0, .60, .54))
        val picked = ArrayList<Hsl>(3)
        val used = BooleanArray(clusters.size)
        for ((index, color) in clusters.withIndex()) {
            if (picked.size == 3) break
            if (farEnough(color, picked)) {
                picked.add(color)
                used[index] = true
            }
        }
        for ((index, color) in clusters.withIndex()) {
            if (picked.size == 3) break
            if (!used[index]) picked.add(color.copy(h = nudgeAnalogous(color, picked)))
        }
        val first = picked[0]
        while (picked.size < 3) {
            val delta = if (picked.size == 1) 32 else -36
            val next = Hsl(
                (first.h + delta + 360) % 360,
                first.s.coerceIn(.56, .78),
                if (picked.size == 1) minOf(.58, first.l + .05) else maxOf(.49, first.l - .04),
            )
            picked.add(if (farEnough(next, picked)) next else next.copy(h = nudgeAnalogous(next, picked)))
        }
        return picked
    }
}

internal fun pressHash(value: String): Long {
    var hash = 2166136261.toInt()
    for (character in value) hash = (hash xor character.code) * 16777619
    return hash.toLong() and 0xffffffffL
}
