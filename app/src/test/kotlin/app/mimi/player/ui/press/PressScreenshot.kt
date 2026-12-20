package app.mimi.player.ui.press

import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.text.TextRunShaper
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.ResolvedTextDirection
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteOrder
import kotlin.math.roundToInt

private val SleeveText = SemanticsPropertyKey<String>("PressSleeveText")

internal fun Modifier.sleeveTextForParity(glyph: String): Modifier = semantics { this[SleeveText] = glyph }

internal fun ComposeTestRule.recordPressScreenshot(
    tag: String,
    relativeKey: String,
    outputDirectory: File = pressScreenshotDirectory(),
    dockCapsuleTag: String? = null,
    preformatted: Boolean = false,
) {
    waitForIdle()
    runBlocking { awaitPressSurfaceBakes() }
    waitForIdle()
    val base = File(outputDirectory, relativeKey)
    val folder = checkNotNull(base.parentFile)
    check(folder.isDirectory || folder.mkdirs())
    val root = onNodeWithTag(tag)
    val bounds = root.fetchSemanticsNode().boundsInRoot
    val viewport = Rect(0f, 0f, bounds.width, bounds.height)
    val dockCapsule = dockCapsuleTag?.let {
        onAllNodes(hasTestTag(it), useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()
    }
    val before = captureRotors(bounds)
    root.captureRoboImage(File(folder, "${base.name}.png").absolutePath)
    val after = captureRotors(bounds)
    val rotors = JSONArray(after.map { rotor ->
        JSONObject()
            .put("id", rotor.id)
            .put("angleDeg", rotor.angle.toDouble())
            .put("phaseVerified", before.singleOrNull { it.id == rotor.id } == rotor)
            .put("source", "native-draw-transform")
            .put("geometry", "axis-aligned-ellipse")
            .put("body", rotor.bounds.ellipseIn(bounds))
            .put("label", rotor.bounds.ellipseIn(bounds, rotor.labelFraction))
    })
    File(folder, "${base.name}.state.json").writeText(JSONObject().put("rotors", rotors).toString())

    val nodes = onAllNodes(
        SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true,
    ).fetchSemanticsNodes()
    val sleeves = onAllNodes(
        SemanticsMatcher.keyIsDefined(SleeveText), useUnmergedTree = true,
    ).fetchSemanticsNodes()
    val lines = JSONArray()
    runOnIdle {
        val fontNames = mutableMapOf<Font, Pair<String?, String?>>()
        for (node in nodes.sortedWith(compareBy({ it.positionInRoot.y }, { it.positionInRoot.x }))) {
            if (!node.boundsInRoot.overlaps(bounds)) continue
            if (generateSequence(node) { it.parent }.any { SemanticsProperties.HideFromAccessibility in it.config }) continue
            val layouts = mutableListOf<TextLayoutResult>()
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
            for (layout in layouts) {
                val style = layout.layoutInput.style
                val body = layout.layoutInput.text.text
                val fonts = loadedPressResources.value
                val face = when {
                    fonts != null && style.fontFamily == fonts.serifFamily -> "Noto Serif SC" to fonts.serif
                    fonts != null && style.fontFamily == fonts.mono500Family -> "JetBrains Mono" to fonts.mono500
                    fonts != null && style.fontFamily == fonts.mono600Family -> "JetBrains Mono" to fonts.mono600
                    style.fontFamily == FontFamily.Serif -> "serif" to Typeface.SERIF
                    style.fontFamily == FontFamily.Monospace -> "monospace" to Typeface.MONOSPACE
                    else -> "sans-serif" to Typeface.SANS_SERIF
                }
                val weight = style.fontWeight?.weight ?: 400
                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
                    textSize = with(layout.layoutInput.density) { style.fontSize.toPx() }
                    typeface = Typeface.create(face.second, weight, false)
                    textLocale = java.util.Locale.SIMPLIFIED_CHINESE
                    fontFeatureSettings = style.fontFeatureSettings
                }
                val metrics = paint.fontMetrics
                // Heading and click semantics can sit outside the text's baseline layout modifier.
                val coordinates = node.layoutInfo.getModifierInfo().lastOrNull()?.coordinates
                fun toImage(x: Float, y: Float): Offset {
                    val point = Offset(x, y)
                    val inRoot = coordinates?.localToRoot(point) ?: node.positionInRoot + point
                    return inRoot - bounds.topLeft
                }
                repeat(layout.lineCount) { line ->
                    val text = body.substring(layout.getLineStart(line), layout.getLineEnd(line, visibleEnd = true))
                    val tracking = with(layout.layoutInput.density) {
                        when {
                            style.letterSpacing.isEm -> style.letterSpacing.value * style.fontSize.toPx()
                            style.letterSpacing.isSp -> style.letterSpacing.toPx()
                            else -> 0f
                        }
                    }
                    val left = layout.getLineLeft(line)
                    // A pre-wrap DOM Range includes hanging spaces at a soft wrap. Android's
                    // visible line edge excludes them. Measure only the source's omitted spaces.
                    val hanging = if (preformatted && line + 1 < layout.lineCount) {
                        val visible = layout.getLineEnd(line, visibleEnd = true)
                        val end = layout.getLineEnd(line)
                        if (visible < end && (visible until end).all { body[it] == ' ' }) {
                            paint.measureText(body, visible, end)
                        } else 0f
                    } else 0f
                    val right = layout.getLineRight(line) + tracking + hanging
                    val baseline = layout.getLineBaseline(line)
                    val top = baseline + metrics.ascent
                    val bottom = baseline + metrics.descent
                    val corners = listOf(toImage(left, top), toImage(right, top), toImage(left, bottom), toImage(right, bottom))
                    val box = Rect(
                        corners.minOf { it.x }, corners.minOf { it.y },
                        corners.maxOf { it.x }, corners.maxOf { it.y },
                    ).intersect(viewport)
                    if (text.isNotBlank() && !box.isEmpty &&
                        !node.isCoveredByCapsule(dockCapsule, box.translate(bounds.topLeft))
                    ) {
                        val rtl = layout.getParagraphDirection(layout.getLineStart(line)) == ResolvedTextDirection.Rtl
                        lines.put(JSONObject()
                            .put("text", text)
                            .put("fontFamily", face.first)
                            .put("fontSize", style.fontSize.value.toDouble())
                            .put("lineHeight", if (style.lineHeight.isSp) style.lineHeight.value.toDouble() else JSONObject.NULL)
                            .put("fontWeight", weight.toString())
                            .put("resolvedFonts", resolvedFonts(text, paint, fontNames, rtl))
                            .put("x", box.left.toDouble())
                            .put("y", box.top.toDouble())
                            .put("width", box.width.toDouble())
                            .put("height", box.height.toDouble()))
                    }
                }
            }
        }
        for (node in sleeves) {
            if (!node.boundsInRoot.overlaps(bounds)) continue
            if (generateSequence(node) { it.parent }.any { SemanticsProperties.HideFromAccessibility in it.config }) continue
            val glyph = node.config[SleeveText]
            val width = node.size.width.toFloat()
            val height = node.size.height.toFloat()
            val unit = maxOf(width, height) / SleevePrintViewBox
            val fontSizePx = SleeveGlyphSize * unit
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                textSize = fontSizePx
                typeface = loadedPressResources.value?.serif ?: Typeface.SERIF
            }
            val metrics = paint.fontMetrics
            val advance = paint.measureText(glyph)
            val center = (width - unit * SleevePrintViewBox) / 2 + SleeveGlyphCenter * unit
            val baseline = (height - unit * SleevePrintViewBox) / 2 + SleeveGlyphBaseline * unit
            val position = node.positionInRoot - bounds.topLeft
            lines.put(JSONObject()
                .put("text", glyph)
                .put("source", "svg-text")
                .put("fontFamily", "Noto Serif SC")
                .put("fontSize", (fontSizePx / 3f).toDouble())
                .put("lineHeight", JSONObject.NULL)
                .put("fontWeight", "400")
                .put("resolvedFonts", resolvedFonts(glyph, paint, fontNames))
                .put("x", (position.x + center - advance / 2).toDouble())
                .put("y", (position.y + baseline + metrics.ascent).toDouble())
                .put("width", advance.toDouble())
                .put("height", (metrics.descent - metrics.ascent).toDouble()))
        }
    }

    val sidecar = JSONObject()
        .put("width", bounds.width.roundToInt())
        .put("height", bounds.height.roundToInt())
        .put("dpr", 3)
        .put("lines", lines)
    File(folder, "${base.name}.text.json").writeText(sidecar.toString())
}

private fun SemanticsNode.isCoveredByCapsule(capsule: SemanticsNode?, lineInRoot: Rect): Boolean {
    if (capsule == null || generateSequence(this) { it.parent }.any { it.id == capsule.id }) return false
    return capsuleCoversLine(capsule.boundsInRoot, lineInRoot.intersect(boundsInRoot))
}

internal fun capsuleCoversLine(bounds: Rect, visible: Rect): Boolean {
    if (visible.isEmpty || bounds.isEmpty) return false
    // webview-goldens samples the line's center column from 5% to 95%. For a convex
    // capsule, both endpoints must be inside for every intermediate sample to be hidden.
    val radius = minOf(bounds.width, bounds.height) / 2f
    val x = visible.center.x
    val dx = x - x.coerceIn(bounds.left + radius, bounds.right - radius)
    val dy = kotlin.math.abs(visible.center.y - bounds.center.y) + .45f * visible.height
    return dx * dx + dy * dy <= radius * radius
}

private fun ComposeTestRule.captureRotors(bounds: Rect): List<PressRotorSnapshot> {
    val nodes = onAllNodes(SemanticsMatcher.keyIsDefined(PressRotorEvidenceKey), useUnmergedTree = true)
        .fetchSemanticsNodes()
    return runOnIdle {
        nodes.mapNotNull { node ->
            if (generateSequence(node) { it.parent }.any { SemanticsProperties.HideFromAccessibility in it.config }) {
                null
            } else {
                node.config[PressRotorEvidenceKey].snapshot()?.takeIf { it.bounds.overlaps(bounds) }
            }
        }
    }
}

private fun Rect.ellipseIn(frame: Rect, fraction: Float = 1f) = JSONObject()
    .put("cx", (center.x - frame.left).toDouble())
    .put("cy", (center.y - frame.top).toDouble())
    .put("rx", (width * fraction / 2f).toDouble())
    .put("ry", (height * fraction / 2f).toDouble())

private fun resolvedFonts(
    text: String,
    paint: Paint,
    fontNames: MutableMap<Font, Pair<String?, String?>>,
    rtl: Boolean = false,
): JSONArray {
    val shaped = TextRunShaper.shapeTextRun(text, 0, text.length, 0, text.length, 0f, 0f, rtl, paint)
    val counts = linkedMapOf<Pair<String?, String?>, Int>()
    repeat(shaped.glyphCount()) { glyph ->
        val font = shaped.getFont(glyph)
        val names = fontNames.getOrPut(font) { font.openTypeNames() }
        counts[names] = (counts[names] ?: 0) + 1
    }
    return JSONArray(counts.map { (names, count) ->
        JSONObject().put("familyName", names.first).put("postScriptName", names.second).put("glyphCount", count)
    })
}

internal fun parityDirectory(path: String): File {
    val root = System.getenv("MIMI_BUILD_ROOT") ?: System.getProperty("java.io.tmpdir")
    val session = System.getenv("AO_SESSION_ID") ?: "local"
    return File(root, "$session/$path")
}

private fun pressScreenshotDirectory() = parityDirectory("press/compose")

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
            ?: records.firstOrNull { word(it) == 0 || word(it) == 3 }
            ?: records.firstOrNull() ?: return null
        val raw = ByteArray(word(record + 8))
        bytes.duplicate().apply { position(strings + word(record + 10)) }.get(raw)
        return raw.toString(if (word(record) == 0 || word(record) == 3) Charsets.UTF_16BE else Charsets.ISO_8859_1)
    }
    return name(1) to name(6)
}
