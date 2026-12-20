package app.mimi.player.ui.press

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * The 2.7.1 CSS line box is defined by line-height, even when a fallback glyph is taller.
 * Android's StaticLayout can shift the first baseline to make room for fallback glyphs and
 * omits trailing letter-spacing. Retain its shaping with the CSS line box and advances.
 */
@Composable
internal fun PressStyledText(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
    roundAdvance: Boolean = false,
) {
    val density = LocalDensity.current
    val primary = primaryPressTypeface(style)
    val latestLayout = remember { LatestTextLayout() }
    val lineBox = if (style.lineHeight.isSp && style.fontSize.isSp) {
        remember(density, style.lineHeight, style.fontSize, primary) {
            with(density) {
                val height = style.lineHeight.toPx()
                val metrics = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                    typeface = primary
                    textSize = style.fontSize.toPx()
                    textLocale = Locale.SIMPLIFIED_CHINESE
                }.fontMetrics
                val tracking = when {
                    style.letterSpacing.isEm -> style.fontSize.toPx() * style.letterSpacing.value
                    style.letterSpacing.isSp -> style.letterSpacing.toPx()
                    else -> 0f
                }
                CssLineBox(height, ((height - metrics.descent - metrics.ascent) / 2).roundToInt(), tracking)
            }
        }
    } else null
    val lineModifier = if (lineBox == null) Modifier else Modifier.layout { measurable, constraints ->
        val textWidth = if (constraints.hasBoundedWidth) {
            (constraints.maxWidth - ceil(lineBox.tracking).toInt()).coerceAtLeast(0)
        } else {
            constraints.maxWidth
        }
        val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = textWidth, minHeight = 0))
        val baseline = placeable[FirstBaseline]
        val result = latestLayout.result
        if (result != null && baseline != AlignmentLine.Unspecified) {
            val height = (lineBox.height * result.lineCount).roundToInt()
            val targetHeight = constraints.constrainHeight(height)
            val adjustedBaseline = lineBox.baseline + (targetHeight - height).coerceAtLeast(0) / 2
            val lastBaseline = placeable[LastBaseline].takeUnless { it == AlignmentLine.Unspecified } ?: baseline
            val measuredWidth = if (roundAdvance && result.lineCount == 1) {
                // Inline labels in the CSS selector snap to the nearest device pixel.
                (result.getLineRight(0) - result.getLineLeft(0) + lineBox.tracking).roundToInt().coerceAtLeast(0)
            } else if (lineBox.tracking == 0f) {
                placeable.width
            } else {
                val longest = (0 until result.lineCount).maxOfOrNull { line ->
                    result.getLineRight(line) - result.getLineLeft(line)
                } ?: 0f
                ceil(longest + lineBox.tracking).toInt().coerceAtLeast(0)
            }
            layout(
                constraints.constrainWidth(measuredWidth), targetHeight,
                mapOf(FirstBaseline to adjustedBaseline, LastBaseline to adjustedBaseline + lastBaseline - baseline),
            ) {
                placeable.placeRelative(0, adjustedBaseline - baseline)
            }
        } else {
            layout(constraints.constrainWidth(placeable.width), constraints.constrainHeight(placeable.height)) {
                placeable.placeRelative(0, 0)
            }
        }
    }
    BasicText(
        text, modifier.then(lineModifier), style, overflow = overflow, maxLines = maxLines,
        onTextLayout = { result ->
            latestLayout.result = result
            onTextLayout?.invoke(result)
        },
    )
}

private class LatestTextLayout(var result: TextLayoutResult? = null)
private data class CssLineBox(val height: Float, val baseline: Int, val tracking: Float)

@Composable
internal fun primaryPressTypeface(style: TextStyle): Typeface {
    val resources = PressTheme.resources
    val weight = style.fontWeight ?: FontWeight.Normal
    val italic = style.fontStyle == FontStyle.Italic
    val family = resources?.typefaceFor(style.fontFamily) ?: when (style.fontFamily) {
        FontFamily.Serif -> Typeface.SERIF
        FontFamily.Monospace -> Typeface.MONOSPACE
        else -> Typeface.SANS_SERIF
    }
    return remember(resources, family, style.fontFamily, weight, italic) {
        val warmed = if (italic) null else resources?.warmedTypeface(style.fontFamily, weight)
        warmed ?: Typeface.create(family, weight.weight, italic)
    }
}
