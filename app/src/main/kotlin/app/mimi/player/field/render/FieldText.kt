package app.mimi.player.field.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.nio.ByteBuffer
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal data class AtlasSize(val width: Int, val height: Int, val slotWidth: Int, val slotHeight: Int) {
    val cols = width / slotWidth
    val rows = height / slotHeight
    val levels = 1 + min(Integer.numberOfTrailingZeros(slotWidth), Integer.numberOfTrailingZeros(slotHeight))
}

internal val AtlasKind.size: AtlasSize
    get() = when (this) {
        AtlasKind.Label -> labelSize
        AtlasKind.Title -> titleSize
        AtlasKind.Glyph -> glyphSize
    }

private val labelSize = AtlasSize(4096, 4096, 1024, 128)
private val titleSize = AtlasSize(2048, 2816, 1024, 352)
private val glyphSize = AtlasSize(1024, 2048, 1024, 128)

internal class FieldRaster(
    val levels: List<ByteBuffer>,
    val lines: Int = 1,
    val u0: Double = 0.0,
    val u1: Double = 1.0,
    private val recycle: (() -> Unit)? = null,
) {
    fun release() { recycle?.invoke() }
}

/** Used by a single atlas worker. Atlas pixels are stored top-down as in press-field.js. */
internal class FieldText(private val fonts: FieldFonts) {
    private data class Fit(val px: Int, val lines: List<String>)
    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG)
    private val bounds = Rect()
    private val tiles = arrayOfNulls<TextTile>(AtlasKind.entries.size)

    fun render(key: TextKey): FieldRaster {
        val kind = key.kind
        val tile = tiles[kind.ordinal] ?: TextTile(kind).also { tiles[kind.ordinal] = it }
        val canvas = tile.clear()
        paint.color = Color.WHITE
        paint.style = Paint.Style.FILL
        var lines = 1
        var u0 = 0.0
        var u1 = 1.0
        when (kind) {
            AtlasKind.Label -> u1 = label(canvas, key)
            AtlasKind.Title -> lines = title(canvas, key)
            AtlasKind.Glyph -> {
                val (x, width) = annotation(canvas, key)
                val w = kind.size.slotWidth
                u0 = max(0.0, x - 24.0) / w
                u1 = min(w.toDouble(), x + width + 24.0) / w
            }
        }
        return tile.pack(lines, u0, u1)
    }

    private fun label(canvas: Canvas, key: TextKey): Double {
        font(fonts.mono600, 52)
        paint.alpha = (.62 * 255).roundToInt()
        canvas.drawText(number(key), 12f, middle(66f, MONO_MIDDLE_EM), paint)
        paint.alpha = 255
        font(fonts.serif, 62)
        val line = ellipsize(key.title, 892f)
        val w = ceil(paint.measureText(line)).toInt().coerceAtLeast(1) + 2
        // Keep HTML Canvas's one-line fitting while using Android's paragraph shaping for mixed-direction titles.
        val layout = StaticLayout.Builder.obtain(line, 0, line.length, paint, w)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setIncludePad(false)
            .setMaxLines(1)
            .build()
        val baseline = middle(66f, SERIF_MIDDLE_EM)
        canvas.save()
        canvas.translate(116f, baseline - layout.getLineBaseline(0))
        layout.draw(canvas)
        canvas.restore()
        return w.toDouble() / labelSize.slotWidth
    }

    private fun title(canvas: Canvas, key: TextKey): Int {
        font(fonts.mono600, 44)
        val number = number(key)
        paint.getTextBounds(number, 0, number.length, bounds)
        val numBase = 14f - bounds.top
        val numBottom = numBase + bounds.bottom
        canvas.drawText(number, 16f, numBase, paint)
        val fit = fitTitle(key.title, 994f, numBottom)
        val bases = baselines(fit.lines, fit.px, numBottom) ?: FloatArray(fit.lines.size) {
            numBottom + 28f + fit.px + it * fit.px * 1.12f
        }
        paint.strokeWidth = 2.6f
        paint.strokeJoin = Paint.Join.ROUND
        paint.style = Paint.Style.FILL_AND_STROKE
        fit.lines.forEachIndexed { i, line -> drawRuns(canvas, line, 14f, bases[i], fit.px, false) }
        paint.style = Paint.Style.FILL
        return fit.lines.size
    }

    private fun annotation(canvas: Canvas, key: TextKey): Pair<Float, Float> {
        font(fonts.mono500, 34)
        val number = number(key)
        val numWidth = paint.measureText(number) + 26
        var px = 62
        while (px > 40 && numWidth + measureRuns(key.title, px) > 960) px -= 4
        val width = numWidth + measureRuns(key.title, px)
        val x = (1024 - width) / 2
        font(fonts.mono500, 34)
        canvas.drawText(number, x, middle(52f, MONO_MIDDLE_EM), paint)
        drawRuns(canvas, key.title, x + numWidth, 50f, px, true)
        paint.strokeWidth = 2.2f
        canvas.drawLine(x, 104f, x + width, 104f, paint)
        canvas.drawLine(x, 94f, x, 114f, paint)
        canvas.drawLine(x + width, 94f, x + width, 114f, paint)
        return x to width
    }

    private fun font(typeface: Typeface, size: Int) {
        paint.typeface = typeface
        paint.textSize = size.toFloat()
    }

    // Canvas 2D uses the font's em-box middle, quantized to 1/64 px.
    private fun middle(y: Float, alphabeticEm: Float): Float =
        y + (paint.textSize * alphabeticEm * 64f).roundToInt() / 64f

    private fun number(key: TextKey) = key.number.toString().padStart(2, '0')

    private fun ellipsize(text: String, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        val cps = text.codePoints().toArray()
        var lo = 0
        var hi = cps.size
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (paint.measureText(String(cps, 0, mid) + "…") <= maxWidth) lo = mid else hi = mid - 1
        }
        return String(cps, 0, lo) + "…"
    }

    private inline fun forRuns(text: String, px: Int, use: (String) -> Unit) {
        var last = 0
        for (m in latinRun.findAll(text)) {
            if (m.range.first > last) {
                font(fonts.serif, px)
                use(text.substring(last, m.range.first))
            }
            font(fonts.fieldItalic, px)
            use(m.value)
            last = m.range.last + 1
        }
        if (last < text.length) {
            font(fonts.serif, px)
            use(text.substring(last))
        }
    }

    private fun drawRuns(canvas: Canvas, text: String, x: Float, y: Float, px: Int, centred: Boolean) {
        var next = x
        forRuns(text, px) { run ->
            canvas.drawText(run, next, if (centred) middle(y, SERIF_MIDDLE_EM) else y, paint)
            next += paint.measureText(run)
        }
    }

    private fun measureRuns(text: String, px: Int): Float {
        var width = 0f
        forRuns(text, px) { width += paint.measureText(it) }
        return width
    }

    private fun ink(text: String, px: Int): Pair<Float, Float> {
        var asc = 0
        var desc = 0
        forRuns(text, px) { run ->
            paint.getTextBounds(run, 0, run.length, bounds)
            asc = max(asc, -bounds.top)
            desc = max(desc, bounds.bottom)
        }
        return asc + 1.3f to desc + 1.3f
    }

    private fun baselines(lines: List<String>, px: Int, bottom: Float): FloatArray? {
        val pitch = px * 1.12f
        val asc = ink(lines.first(), px).first
        val desc = ink(lines.last(), px).second
        val maxTop = 352 - 10 - asc - lines.lastIndex * pitch - desc
        if (maxTop < bottom + 10) return null
        val top = min(bottom + 28, maxTop)
        return FloatArray(lines.size) { top + asc + it * pitch }
    }

    private fun fitTitle(raw: String, maxWidth: Float, bottom: Float): Fit {
        val text = raw.trim()
        val single = listOf(text)
        for (px in intArrayOf(112, 100, 92)) {
            if (measureRuns(text, px) <= maxWidth && baselines(single, px, bottom) != null) return Fit(px, single)
        }
        for (px in intArrayOf(112, 100, 90, 80)) {
            val lines = balance(text, px, maxWidth) ?: continue
            if (baselines(lines, px, bottom) != null) return Fit(px, lines)
        }
        var last = Fit(56, single)
        for (px in intArrayOf(80, 72, 64, 56)) {
            var first = accumulateWords(text, px, maxWidth, "")
            if (first.isBlank()) {
                for (cp in text.codePoints().toArray()) {
                    val next = first + String(Character.toChars(cp))
                    if (measureRuns(next, px) > maxWidth) break
                    first = next
                }
            }
            var second = text.substring(first.length).trim()
            if (measureRuns(second, px) > maxWidth) {
                val kept = accumulateWords(second, px, maxWidth, "…").trim()
                val codePoints = second.codePoints().limit(6).toArray()
                second = kept.ifEmpty { String(codePoints, 0, codePoints.size) } + "…"
            }
            last = Fit(px, listOf(first.trimEnd(), second))
            if (baselines(last.lines, px, bottom) != null) return last
        }
        return last
    }

    private fun accumulateWords(text: String, px: Int, maxWidth: Float, suffix: String): String {
        var end = 0
        for (word in words.findAll(text)) {
            val next = word.range.last + 1
            if (measureRuns(text.substring(0, next).trimEnd() + suffix, px) > maxWidth) break
            end = next
        }
        return text.substring(0, end)
    }

    private fun balance(text: String, px: Int, maxWidth: Float): List<String>? {
        val tiers = List(3) { ArrayList<Int>() }
        var i = 0
        var prev = ""
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val ch = String(Character.toChars(cp))
            if (i > 0 && !(latin.matches(prev) && latin.matches(ch)) && !noStart.matches(ch)) {
                val soft = prev == " " || ch == " " || latin.matches(prev) != latin.matches(ch)
                val word = particles.matches(prev) || hiragana.matches(prev) && kanji.matches(ch)
                tiers[if (soft) 0 else if (word) 1 else 2].add(i)
            }
            prev = ch
            i += Character.charCount(cp)
        }
        for (tier in tiers) {
            var best = maxWidth
            var pair: List<String>? = null
            for (split in tier) {
                val first = text.substring(0, split).trimEnd()
                val last = text.substring(split).trimStart()
                if (first.isEmpty() || last.isEmpty()) continue
                val score = max(measureRuns(first, px), measureRuns(last, px))
                if (score < best || score == best && pair == null) {
                    best = score
                    pair = listOf(first, last)
                }
            }
            if (pair != null) return pair
        }
        return null
    }

    companion object {
        private const val MONO_MIDDLE_EM = 3f / 11f
        private const val SERIF_MIDDLE_EM = .38f
        private val latinRun = Regex("[A-Za-zÀ-ɏ]+(?:[ '’.&:\\-]+[A-Za-zÀ-ɏ]+)*")
        private val latin = Regex("[A-Za-z0-9'’&.]")
        private val noStart = Regex("[ぁぃぅぇぉっゃゅょゎんァィゥェォッャュョヮンーのはがをにでとへもや、。，．・：；！？」』）】〉》’”…\\-\\)\\]]")
        private val hiragana = Regex("[ぁ-ゟ]")
        private val kanji = Regex("[㐀-鿿゠-ヿ]")
        private val particles = Regex("[のはがをにでとへも]")
        private val words = Regex("\\s+|\\S+")
    }
}

/** Raster scratch is worker-owned. Upload buffers return to the pool after the GL thread consumes them. */
private class TextTile(kind: AtlasKind) {
    private val size = kind.size
    private val bitmap = Bitmap.createBitmap(size.slotWidth, size.slotHeight, Bitmap.Config.ALPHA_8)
    private val canvas = Canvas(bitmap)
    private val mask = ByteArray(size.slotWidth * size.slotHeight)
    private val readback = ByteBuffer.wrap(mask)
    private val distance = if (kind == AtlasKind.Glyph) GlyphDistance(size.slotWidth, size.slotHeight) else null
    private val available = ArrayDeque<List<ByteBuffer>>(6)

    fun clear(): Canvas {
        bitmap.eraseColor(Color.TRANSPARENT)
        return canvas
    }

    fun pack(lines: Int, u0: Double, u1: Double): FieldRaster {
        readback.clear()
        bitmap.copyPixelsToBuffer(readback)
        distance?.encode(mask)
        val levels = synchronized(available) { available.removeFirstOrNull() } ?: List(size.levels) { level ->
            ByteBuffer.allocateDirect((size.slotWidth shr level) * (size.slotHeight shr level))
        }
        var width = size.slotWidth
        var height = size.slotHeight
        for (level in levels.indices) {
            val data = levels[level]
            data.clear()
            data.put(mask, 0, width * height)
            data.flip()
            if (level == levels.lastIndex) break
            val nextWidth = width / 2
            val nextHeight = height / 2
            // Read each disjoint 2 × 2 block before writing into the already consumed prefix.
            for (y in 0 until nextHeight) for (x in 0 until nextWidth) {
                val i = 2 * (y * width + x)
                mask[y * nextWidth + x] = (((mask[i].toInt() and 255) + (mask[i + 1].toInt() and 255) +
                    (mask[i + width].toInt() and 255) + (mask[i + width + 1].toInt() and 255) + 2) / 4).toByte()
            }
            width = nextWidth
            height = nextHeight
        }
        return FieldRaster(levels, lines, u0, u1) {
            synchronized(available) { if (available.size < 6) available.addLast(levels) }
        }
    }
}

// Exact squared Euclidean distance transform, with the same two one-dimensional passes as the old atlas.
private class GlyphDistance(private val w: Int, private val h: Int) {
    private val inf = 1e20
    private val outside = DoubleArray(w * h)
    private val inside = DoubleArray(w * h)
    private val n = max(w, h)
    private val f = DoubleArray(n)
    private val d = DoubleArray(n)
    private val v = IntArray(n)
    private val z = DoubleArray(n + 1)

    fun encode(alpha: ByteArray) {
        for (i in alpha.indices) {
            val ink = (alpha[i].toInt() and 255) > 127
            outside[i] = if (ink) 0.0 else inf
            inside[i] = if (ink) inf else 0.0
        }
        transform(outside)
        transform(inside)
        for (i in alpha.indices) {
            val sd = if ((alpha[i].toInt() and 255) > 127) sqrt(inside[i]) - .5 else -(sqrt(outside[i]) - .5)
            alpha[i] = ((.5 + sd / 28) * 255).roundToInt().coerceIn(0, 255).toByte()
        }
    }

    private fun crossing(q: Int, centre: Int): Double =
        ((f[q] + q * q) - (f[centre] + centre * centre)) / (2 * q - 2 * centre)

    private fun pass(length: Int) {
        var k = 0
        v[0] = 0
        z[0] = -inf
        z[1] = inf
        for (q in 1 until length) {
            var s = crossing(q, v[k])
            while (s <= z[k]) {
                k--
                s = crossing(q, v[k])
            }
            k++
            v[k] = q
            z[k] = s
            z[k + 1] = inf
        }
        k = 0
        for (q in 0 until length) {
            while (z[k + 1] < q) k++
            d[q] = (q - v[k]) * (q - v[k]) + f[v[k]]
        }
    }
    private fun transform(grid: DoubleArray) {
        for (x in 0 until w) {
            for (y in 0 until h) f[y] = grid[y * w + x]
            pass(h)
            for (y in 0 until h) grid[y * w + x] = d[y]
        }
        for (y in 0 until h) {
            for (x in 0 until w) f[x] = grid[y * w + x]
            pass(w)
            for (x in 0 until w) grid[y * w + x] = d[x]
        }
    }
}
