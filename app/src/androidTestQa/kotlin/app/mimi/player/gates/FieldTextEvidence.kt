package app.mimi.player.gates

import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.text.TextRunShaper
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.ResolvedTextDirection
import app.mimi.player.field.ui.FieldReelLayoutKey
import app.mimi.player.ui.press.loadedPressResources
import java.nio.ByteOrder
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/** Reads text after the acknowledged Compose draw, in the same window crop as the PNG. */
@OptIn(InternalComposeUiApi::class)
internal class FieldTextEvidence {
    private val fonts = mutableMapOf<Font, Pair<String?, String?>>()

    fun capture(decor: View, crop: android.graphics.Rect): JSONObject {
        val origin = Offset(crop.left.toFloat(), crop.top.toFloat())
        val image = Rect(0f, 0f, crop.width().toFloat(), crop.height().toFloat())
        val lines = JSONArray()
        fun visit(node: SemanticsNode) {
            if (SemanticsProperties.HideFromAccessibility in node.config) return
            val visible = node.boundsInWindow.translate(-origin.x, -origin.y).intersect(image)
            if (visible.width <= 0f || visible.height <= 0f) return
            val layouts = mutableListOf<TextLayoutResult>()
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
            val coordinate = node.layoutInfo.getModifierInfo().lastOrNull()?.coordinates?.takeIf { it.isAttached }
            for (layout in layouts) {
                addLines(lines, layout, visible) { point ->
                    coordinate?.localToWindow(point)?.minus(origin) ?: visible.topLeft + point
                }
            }
            val reels = node.config.getOrNull(FieldReelLayoutKey)?.invoke(origin).orEmpty()
            for (glyph in reels) {
                addLines(lines, glyph.layout, glyph.slotClipPx.intersect(image)) { glyph.topLeftPx + it }
            }
            if (!node.config.isClearingSemantics) node.children.forEach(::visit)
        }
        fun visitViews(view: View) {
            if (view is ViewRootForTest) visit(view.semanticsOwner.unmergedRootSemanticsNode)
            if (view is ViewGroup) repeat(view.childCount) { visitViews(view.getChildAt(it)) }
        }
        visitViews(decor)
        return JSONObject().put("width", crop.width()).put("height", crop.height()).put("dpr", 3).put("lines", lines)
    }

    private fun addLines(lines: JSONArray, layout: TextLayoutResult, clip: Rect, position: (Offset) -> Offset) {
        val style = layout.layoutInput.style
        val resources = loadedPressResources.value
        val (family, typeface) = when {
            resources != null && style.fontFamily == resources.serifFamily -> "Noto Serif SC" to resources.serif
            resources != null && style.fontFamily == resources.mono500Family -> "JetBrains Mono" to resources.mono500
            resources != null && style.fontFamily == resources.mono600Family -> "JetBrains Mono" to resources.mono600
            style.fontFamily == FontFamily.Serif -> "serif" to Typeface.SERIF
            style.fontFamily == FontFamily.Monospace -> "monospace" to Typeface.MONOSPACE
            else -> "sans-serif" to Typeface.SANS_SERIF
        }
        val weight = style.fontWeight?.weight ?: 400
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
            textSize = with(layout.layoutInput.density) { style.fontSize.toPx() }
            this.typeface = Typeface.create(typeface, weight, false)
            textLocale = Locale.SIMPLIFIED_CHINESE
            fontFeatureSettings = style.fontFeatureSettings
        }
        val metrics = paint.fontMetrics
        val tracking = with(layout.layoutInput.density) {
            when {
                style.letterSpacing.isEm -> style.letterSpacing.value * style.fontSize.toPx()
                style.letterSpacing.isSp -> style.letterSpacing.toPx()
                else -> 0f
            }
        }
        repeat(layout.lineCount) { line ->
            val from = layout.getLineStart(line)
            val text = layout.layoutInput.text.text.substring(from, layout.getLineEnd(line, visibleEnd = true))
            if (text.isBlank()) return@repeat
            val baseline = layout.getLineBaseline(line)
            val left = layout.getLineLeft(line)
            val right = layout.getLineRight(line) + tracking
            val corners = listOf(position(Offset(left, baseline + metrics.ascent)), position(Offset(right, baseline + metrics.ascent)),
                position(Offset(left, baseline + metrics.descent)), position(Offset(right, baseline + metrics.descent)))
            val box = Rect(corners.minOf { it.x }, corners.minOf { it.y }, corners.maxOf { it.x }, corners.maxOf { it.y })
            val visible = box.intersect(clip)
            if (visible.width <= 0f || visible.height <= 0f) return@repeat
            val rtl = layout.getParagraphDirection(from) == ResolvedTextDirection.Rtl
            val shaped = TextRunShaper.shapeTextRun(text, 0, text.length, 0, text.length, 0f, 0f, rtl, paint)
            val counts = linkedMapOf<Pair<String?, String?>, Int>()
            repeat(shaped.glyphCount()) { index ->
                val font = shaped.getFont(index)
                val names = fonts.getOrPut(font) { font.openTypeNames() }
                counts[names] = (counts[names] ?: 0) + 1
            }
            val resolved = JSONArray(counts.map { (names, count) -> JSONObject().put("familyName", names.first)
                .put("postScriptName", names.second).put("glyphCount", count) })
            lines.put(box.json().put("text", text).put("fontFamily", family).put("fontSize", style.fontSize.value.toDouble())
                .put("lineHeight", if (style.lineHeight.isSp) style.lineHeight.value.toDouble() else JSONObject.NULL)
                .put("fontWeight", weight.toString()).put("resolvedFonts", resolved).put("visibleBox", visible.json()))
        }
    }

    private fun Rect.json() = JSONObject().put("x", left.toDouble()).put("y", top.toDouble())
        .put("width", width.toDouble()).put("height", height.toDouble())

    private fun Font.openTypeNames(): Pair<String?, String?> {
        val bytes = buffer.duplicate().order(ByteOrder.BIG_ENDIAN)
        val sfnt = if (bytes.getInt(0) == 0x74746366) bytes.getInt(12 + 4 * ttcIndex) else 0
        fun word(at: Int) = bytes.getShort(at).toInt() and 0xffff
        val table = (0 until word(sfnt + 4)).map { sfnt + 12 + it * 16 }
            .firstOrNull { bytes.getInt(it) == 0x6e616d65 } ?: return null to null
        val names = bytes.getInt(table + 8)
        val strings = names + word(names + 4)
        fun name(id: Int): String? {
            val records = (0 until word(names + 2)).map { names + 6 + it * 12 }.filter { word(it + 6) == id }
            val record = records.firstOrNull { word(it) == 3 && word(it + 4) == 0x409 }
                ?: records.firstOrNull { word(it) == 0 || word(it) == 3 } ?: records.firstOrNull() ?: return null
            val value = ByteArray(word(record + 8))
            bytes.duplicate().apply { position(strings + word(record + 10)) }.get(value)
            return value.toString(if (word(record) == 0 || word(record) == 3) Charsets.UTF_16BE else Charsets.ISO_8859_1)
        }
        return name(1) to name(6)
    }
}
