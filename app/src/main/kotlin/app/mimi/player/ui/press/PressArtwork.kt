package app.mimi.player.ui.press

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import android.graphics.Path as AndroidPath
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun PressSleeve(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier
            .pressSurface(PressSurface.Sleeve, radius = PressRadii.sleeve)
            .clip(RoundedCornerShape(PressRadii.sleeve)),
    ) {
        content()
    }
}

enum class PressPrint { Sun, Tide, Rain, Band, Moon;
    companion object {
        private val prefix = Regex("^[\\s\\p{Z}\\[【(（「『RJrj0-9_-]+")
        fun forWork(id: String?, name: String?, rj: String? = null): PressPrint {
            val key = rj?.takeIf(String::isNotEmpty) ?: id?.takeIf(String::isNotEmpty) ?: name.orEmpty()
            return entries[(pressHash(key) % entries.size).toInt()]
        }

        fun firstGlyph(title: String): String {
            val stripped = title.replaceFirst(prefix, "")
            return if (stripped.isEmpty()) "" else stripped.substring(0, Character.charCount(stripped.codePointAt(0)))
        }
    }
}

internal const val SleevePrintViewBox = 100f
internal const val SleeveGlyphSize = 20f
internal const val SleeveGlyphCenter = 19f
internal const val SleeveGlyphBaseline = 26f
private val svgWhitespace = Regex("[\\t\\n\\r ]+")

@Composable
fun SleevePrint(
    kind: PressPrint,
    glyph: String,
    modifier: Modifier = Modifier,
    tint: PressTintPair = PressTheme.tint,
) {
    val colors = PressTheme.colors
    val serif = LocalPressSerifTypeface.current
    Box(
        modifier.drawWithCache {
            val print = SleeveInk(kind, glyph, colors, tint, serif)
            onDrawBehind {
                drawIntoCanvas { canvas -> print.draw(canvas.nativeCanvas, size.width, size.height) }
            }
        },
    )
}

suspend fun renderSleevePrint(
    kind: PressPrint,
    glyph: String,
    sizePx: Int,
    colors: PressColors,
    tint: PressTintPair,
    serif: Typeface,
): ImageBitmap = withContext(Dispatchers.Default) {
    require(sizePx > 0)
    val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    SleeveInk(kind, glyph, colors, tint, serif).draw(AndroidCanvas(bitmap), sizePx.toFloat(), sizePx.toFloat())
    bitmap.prepareToDraw()
    bitmap.asImageBitmap()
}

private class SleeveInk(
    private val kind: PressPrint,
    private val glyph: String,
    private val colors: PressColors,
    private val tint: PressTintPair,
    serif: Typeface,
) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = SleeveGlyphSize
        typeface = serif
    }
    private val bands = if (kind == PressPrint.Band) List(7) { index ->
        val x = index * 22f
        AndroidPath().apply {
            moveTo(x - 40, 100f)
            lineTo(x, 0f)
            lineTo(x + 9, 0f)
            lineTo(x - 31, 100f)
            close()
        }
    } else emptyList()

    fun draw(canvas: AndroidCanvas, width: Float, height: Float) {
        val unit = maxOf(width, height) / SleevePrintViewBox
        val saved = canvas.save()
        canvas.clipRect(0f, 0f, width, height)
        canvas.translate((width - unit * SleevePrintViewBox) / 2, (height - unit * SleevePrintViewBox) / 2)
        canvas.scale(unit, unit)
        paint.color = colors.sleeve.toArgb()
        canvas.drawRect(0f, 0f, 100f, 100f, paint)
        when (kind) {
            PressPrint.Sun -> {
                paint.color = tint.tint.toArgb()
                canvas.drawCircle(50f, 40f, 19f, paint)
                repeat(6) { index ->
                    val y = 60 + index * 5.4f
                    paint.color = (if (index % 2 == 0) tint.deep else colors.ink).toArgb()
                    canvas.drawRect(6f, y, 94f, y + 2.8f - index * .25f, paint)
                }
            }
            PressPrint.Tide -> {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 4f
                repeat(6) { index ->
                    val r = 60 - index * 9f
                    paint.color = (if (index % 2 == 0) tint.tint else colors.ink).toArgb()
                    canvas.drawArc(50 - r, 100 - r, 50 + r, 100 + r, 180f, 180f, false, paint)
                }
                paint.style = Paint.Style.FILL
            }
            PressPrint.Rain -> repeat(49) { index ->
                val column = index % 7
                paint.color = (if (index % 3 == 0) colors.ink else tint.tint).toArgb()
                canvas.drawCircle(14 + column * 12f, 14 + (index / 7) * 12f, 1.4f + column * .45f, paint)
            }
            PressPrint.Band -> bands.forEachIndexed { index, path ->
                paint.color = (if (index % 2 == 0) tint.tint else colors.ink).toArgb()
                canvas.drawPath(path, paint)
            }
            PressPrint.Moon -> {
                paint.color = tint.tint.toArgb()
                canvas.drawCircle(40f, 46f, 24f, paint)
                paint.color = tint.deep.copy(alpha = .85f).toArgb()
                canvas.drawCircle(60f, 46f, 24f, paint)
                paint.color = colors.ink.toArgb()
                canvas.drawRect(10f, 82f, 90f, 84f, paint)
            }
        }
        if (glyph.isNotEmpty()) {
            paint.color = colors.sleeve.toArgb()
            canvas.drawRect(6f, 6f, 32f, 32f, paint)
            paint.color = colors.ink.toArgb()
            canvas.drawText(glyph, SleeveGlyphCenter, SleeveGlyphBaseline, paint)
        }
        canvas.restoreToCount(saved)
    }
}

@Composable
fun PressPressing(
    sleeveSize: Dp,
    discSize: Dp,
    discOffset: Dp,
    modifier: Modifier = Modifier,
    discTop: Dp = 1.dp,
    tint: PressTintPair = PressTheme.tint,
    rotation: () -> Float = { 0f },
    sleeve: @Composable () -> Unit,
) {
    Box(modifier.size(discOffset + discSize, sleeveSize)) {
        PressDisc(discSize, Modifier.offset(discOffset, discTop), tint = tint, rotation = rotation)
        PressSleeve(Modifier.size(sleeveSize), sleeve)
    }
}

@Composable
fun PressDisc(
    size: Dp,
    modifier: Modifier = Modifier,
    tint: PressTintPair = PressTheme.tint,
    label1: String = "",
    label2: String = "",
    label: Boolean = true,
    caustic: Boolean = true,
    seed: Long = 0L,
    discFace: Boolean = true,
    isolateBlend: Boolean = false,
    causticOpacity: Float = .4f,
    rotorId: String? = null,
    rotation: () -> Float = { 0f },
) {
    val colors = PressTheme.colors
    val mono = PressTheme.typography.time
    val textMeasurer = rememberTextMeasurer()
    val phase = if (discFace && rotorId != null && LocalPressRotorEvidence.current) {
        remember(rotorId, label) { PressRotorPhase(rotorId, if (label) .3f else .14f) }
    } else null
    val evidence = if (phase == null) Modifier else Modifier
        .onGloballyPositioned { phase.coordinates = it }
        .semantics { this[PressRotorEvidenceKey] = phase }
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        val layers = if (isolateBlend && caustic) {
            Modifier
                .wrapContentSize(Alignment.Center, unbounded = true)
                .size(size * 2)
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        } else {
            Modifier.matchParentSize()
        }
        Box(layers, contentAlignment = Alignment.Center) {
            if (caustic) DiscCaustic(size, tint, colors, causticOpacity)
            if (discFace) Box(
                Modifier.size(size).then(evidence).graphicsLayer {
                    // A disc alone in an isolated group has a transparent blend backdrop.
                    blendMode = if (isolateBlend && !caustic) BlendMode.SrcOver else colors.vinylBlend
                    alpha = colors.vinylOpacity
                },
            ) {
                Box(
                    Modifier.matchParentSize()
                        .graphicsLayer {
                            rotationZ = rotation()
                            if (phase != null) phase.appliedAngle = rotationZ
                        }
                        .drawWithCache {
                            val radius = this.size.minDimension / 2
                            val discCenter = Offset(this.size.width / 2, this.size.height / 2)
                            val body = Brush.radialGradient(
                                0f to tint.tint.copy(alpha = .74f), .8f to tint.tint.copy(alpha = .82f),
                                1f to tint.deep.copy(alpha = .9f), center = discCenter, radius = radius,
                            )
                            val grooveSeed = seed.takeUnless { it == 0L } ?: pressHash(label1).takeUnless { it == 0L } ?: 7L
                            val grooves = discGrooves(size.value, grooveSeed)
                            val labels = if (label && size > 150.dp) {
                                listOf(label1, label2).mapIndexed { index, labelText ->
                                    val text = labelText.replace(svgWhitespace, " ").trim(' ')
                                    if (text.isEmpty()) null else textMeasurer.measure(
                                        text, mono.copy(
                                            color = if (index == 0) colors.ink else colors.paper,
                                            fontSize = (radius * if (index == 0) .062f else .052f).toSp(),
                                            letterSpacing = (radius * if (index == 0) .012f else .01f).toSp(),
                                            lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified,
                                        ), maxLines = 1, softWrap = false,
                                    )
                                }
                            } else emptyList()
                            onDrawBehind {
                                drawCircle(body, radius)
                                grooves.forEach { (groove, alpha) ->
                                    drawCircle(tint.deep, radius * groove, alpha = alpha, style = Stroke(radius * .0035f))
                                }
                                if (label) {
                                    drawCircle(colors.paper, .3f * radius)
                                    clipRect(top = center.y + .08f * radius) { drawCircle(tint.tint, .3f * radius) }
                                    drawRect(
                                        colors.ink,
                                        center + Offset(-.3f * radius, .075f * radius),
                                        Size(.6f * radius, .006f * radius), alpha = .7f,
                                    )
                                    labels.forEachIndexed { index, layout ->
                                        if (layout != null) {
                                            val baseline = center.y + (if (index == 0) -.1f else .2f) * radius
                                            drawText(
                                                layout,
                                                topLeft = Offset(center.x - layout.size.width / 2f, baseline - layout.firstBaseline),
                                            )
                                        }
                                    }
                                    drawCircle(colors.canvas, .024f * radius)
                                } else {
                                    drawCircle(colors.paper, .14f * radius, alpha = .9f)
                                    drawCircle(colors.canvas, .03f * radius)
                                }
                            }
                        },
                )
                Box(
                    Modifier.matchParentSize().drawWithCache {
                        val radius = this.size.minDimension / 2
                        val discCenter = Offset(this.size.width / 2, this.size.height / 2)
                        val upper = glintWedge(discCenter, radius, -1.25, -.72)
                        val lower = glintWedge(discCenter, radius, 1.9, 2.35)
                        val rim = .985f * radius
                        onDrawBehind {
                            drawPath(upper, Color.White, alpha = .42f)
                            drawPath(lower, Color.White, alpha = .26f)
                            drawCircle(tint.deep, .994f * radius, style = Stroke(.008f * radius))
                            drawArc(
                                Color.White, degrees(-1.3), degrees(1.05), false,
                                center - Offset(rim, rim), Size(rim * 2, rim * 2),
                                alpha = .55f, style = Stroke(.012f * radius),
                            )
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun DiscCaustic(diameter: Dp, tint: PressTintPair, colors: PressColors, opacity: Float) {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val blur = blurRadiusFromSigma(with(density) { (diameter * .09f).toPx() })
    val effect = androidx.compose.runtime.remember(blur) {
        RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.DECAL).asComposeRenderEffect()
    }
    Box(
        Modifier.wrapContentSize(Alignment.Center, unbounded = true)
            .size(diameter * 1.7f)
            .graphicsLayer {
                translationX = diameter.toPx() * -.05f
                translationY = diameter.toPx() * .10f
                renderEffect = effect
                alpha = opacity
                blendMode = colors.vinylBlend
            }
            .drawWithCache {
                val radius = diameter.toPx() / 2
                onDrawBehind { drawCircle(tint.tint, radius) }
            },
    )
}

private fun discGrooves(size: Float, seed: Long): List<Pair<Float, Float>> {
    var state = seed % 2147483646L + 1
    val step = if (size > 200) .0095 else if (size > 60) .019 else .045
    val gaps = doubleArrayOf(.5, .6, .7, .8, .89)
    val grooves = mutableListOf<Pair<Float, Float>>()
    var radius = .37
    while (radius < .965) {
        if (gaps.none { abs(radius - it) < .008 }) {
            state = state * 16807 % 2147483647
            // The SVG serializes radii to four places and opacity to two.
            val svgRadius = (radius * 10000).roundToInt() / 10000f
            val opacity = .1 + (state - 1) / 2147483646.0 * .2
            val svgOpacity = (opacity * 100).roundToInt() / 100f
            grooves += svgRadius to svgOpacity
        }
        radius += step
    }
    return grooves
}

private fun degrees(angle: Double) = (angle * 180 / PI).toFloat()

private fun glintWedge(center: Offset, radius: Float, start: Double, end: Double): Path {
    val outer = radius * .965f
    val inner = radius * .37f
    fun bounds(r: Float) = Rect(center.x - r, center.y - r, center.x + r, center.y + r)
    return Path().apply {
        arcTo(bounds(outer), degrees(start), degrees(end - start), forceMoveTo = true)
        lineTo(center.x + cos(end).toFloat() * inner, center.y + sin(end).toFloat() * inner)
        arcTo(bounds(inner), degrees(end), degrees(start - end), forceMoveTo = false)
        close()
    }
}
