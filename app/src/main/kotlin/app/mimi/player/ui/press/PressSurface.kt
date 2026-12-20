package app.mimi.player.ui.press

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import android.graphics.Matrix
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.os.Trace
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint as ComposePaint
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Paper and ink faces from press-core.css. */
enum class PressSurface {
    Paper, Ink, Sunk, InkSunk, ChipPressed, ChipSelected, SegmentTrack,
    SegmentThumb, SegmentThumbSleeve, SwitchTrack, SwitchTrackOn, SwitchKnobOff, SwitchKnobOn, Sleeve,
    RoomCard, RoomCardSunk, RoomSleeve, RoomKey, TabPaper, TabChannel,
    Field,
}

private data class PressShadow(
    val color: Color,
    val y: Float = 0f,
    val blur: Float = 0f,
    val spread: Float = 0f,
    val inset: Boolean = false,
    val x: Float = 0f,
)

private data class Face(
    val color: Color,
    val top: Color = color,
    val shadows: List<PressShadow>,
    val radial: Color? = null,
) {
    fun brush(height: Float): Brush = Brush.verticalGradient(0f to top, .55f to color, endY = height)
}

internal fun mixPressColor(from: Color, to: Color, toFraction: Float): Color {
    val a = from.convert(ColorSpaces.Srgb)
    val b = to.convert(ColorSpaces.Srgb)
    val fromFraction = 1f - toFraction
    return Color(
        a.red * fromFraction + b.red * toFraction,
        a.green * fromFraction + b.green * toFraction,
        a.blue * fromFraction + b.blue * toFraction,
        a.alpha * fromFraction + b.alpha * toFraction,
    )
}

private fun PressSurface.face(c: PressColors, shadowColors: PressColors): Face {
    fun shadow(color: Color, alpha: Float, y: Float, blur: Float = 0f, spread: Float = 0f, x: Float = 0f) =
        PressShadow(color.copy(alpha = alpha), y, blur, spread, x = x)
    fun edge(color: Color, alpha: Float, y: Float, blur: Float = 0f, spread: Float = 0f) =
        PressShadow(color.copy(alpha = alpha), y, blur, spread, inset = true)
    fun rim(color: Color, thickness: Float) = PressShadow(color, spread = thickness)
    val white = Color.White
    val black = Color.Black
    val dark = c.dark
    val shadowInk = shadowColors.ink
    val raised = if (shadowColors.dark) {
        listOf(edge(white, .09f, 1f), edge(black, .35f, -1f), shadow(black, .45f, 1f, 2f), shadow(black, .7f, 8f, 18f, -9f))
    } else {
        listOf(edge(white, .7f, 1f), edge(shadowInk, .10f, -1f), shadow(shadowInk, .14f, 1f, 2f), shadow(shadowInk, .4f, 8f, 16f, -9f))
    }
    val sunk = if (shadowColors.dark) {
        listOf(edge(black, .55f, 2f, 4f), edge(white, .06f, -1f), rim(shadowColors.hair, .6f))
    } else {
        listOf(edge(shadowInk, .22f, 2f, 4f), edge(white, .4f, -1f), rim(shadowColors.hair, .6f))
    }
    val darkInset = listOf(edge(black, .7f, 2f, 5f), edge(white, .09f, -1f))
    val darkTrack = mixPressColor(c.inset, black, .18f)
    return when (this) {
        PressSurface.Paper -> Face(c.paper, shadows = raised)
        PressSurface.Ink -> Face(
            c.ink,
            mixPressColor(c.ink, white, if (dark) .34f else .14f),
            if (dark) listOf(edge(white, .6f, 1f), edge(black, .22f, -1.5f), shadow(black, .45f, 2f, 5f), shadow(black, .65f, 12f, 22f, -10f))
            else listOf(edge(white, .26f, 1f), edge(black, .3f, -1.5f), shadow(c.ink, .26f, 2f, 4f), shadow(c.ink, .55f, 12f, 22f, -10f)),
        )
        PressSurface.Sunk -> Face(c.paper, shadows = sunk)
        PressSurface.Field -> Face(c.canvas, shadows = sunk)
        PressSurface.InkSunk -> Face(c.ink, shadows = sunk)
        PressSurface.ChipPressed -> Face(c.inset, shadows = sunk)
        PressSurface.ChipSelected -> if (dark) {
            Face(mixPressColor(c.inset, black, .2f), shadows = darkInset + rim(c.ink.copy(alpha = .52f), 1f))
        } else {
            Face(c.inset, shadows = sunk + edge(c.ink, .3f, 0f, spread = 1f))
        }
        PressSurface.SegmentTrack -> if (dark) {
            Face(darkTrack, shadows = darkInset + rim(c.hair, .6f))
        } else {
            Face(c.inset, shadows = sunk)
        }
        PressSurface.SegmentThumb, PressSurface.SegmentThumbSleeve -> if (dark) {
            val fill = if (this == PressSurface.SegmentThumbSleeve) c.sleeve else mixPressColor(c.paper, c.ink, .2f)
            Face(fill, shadows = listOf(
                edge(white, .42f, 1f), edge(black, .22f, -1f), shadow(black, .6f, 1f, 2f),
                shadow(black, .85f, 6f, 12f, -6f),
            ))
        } else {
            Face(c.paper, shadows = raised + rim(c.ink.copy(alpha = .12f), .6f))
        }
        PressSurface.SwitchTrack -> Face(if (dark) darkTrack else c.inset, shadows = sunk)
        PressSurface.SwitchTrackOn -> Face(c.ink, shadows = sunk)
        PressSurface.SwitchKnobOff -> if (dark) {
            Face(mixPressColor(c.paper, c.ink, .55f), shadows = listOf(edge(white, .4f, 1f), shadow(black, .6f, 1f, 2f)))
        } else {
            Face(c.paper, shadows = raised)
        }
        PressSurface.SwitchKnobOn -> if (dark) {
            Face(c.canvas, shadows = listOf(shadow(black, .45f, 1f, 2f)))
        } else {
            Face(c.paper, shadows = raised)
        }
        PressSurface.Sleeve -> Face(c.sleeve, shadows = listOf(shadow(c.ink, .26f, 10f, 22f, -6f, x = -3f)))
        PressSurface.RoomCard, PressSurface.RoomCardSunk -> Face(
            c.paper,
            shadows = if (this == PressSurface.RoomCard) raised + rim(c.hair, .6f) else sunk,
            radial = mixPressColor(c.paper, PressTint.Plum.colors(dark).tint, .24f),
        )
        PressSurface.RoomSleeve -> Face(
            c.sleeve,
            shadows = listOf(shadow(black, .55f, 9f, 18f, -7f, x = -3f), edge(c.ink, .08f, 0f, spread = .6f)),
        )
        PressSurface.RoomKey -> Face(c.ink, shadows = raised)
        PressSurface.TabPaper -> Face(c.paper.copy(alpha = .8f), shadows = raised)
        PressSurface.TabChannel -> Face(c.inset.copy(alpha = .45f), shadows = sunk)
    }
}

private data class BakeKey(
    val size: IntSize, val density: Float, val radius: Float,
    val colors: PressColors, val surface: PressSurface,
    val shadowColors: PressColors = colors,
    val stretchWidth: Boolean = false,
)

private data class BakedFace(val image: ImageBitmap, val padding: Int, val stretchWidth: Boolean)
internal val PressShadowOutset = 26.dp

private fun BakeKey.forPaperStrip(): BakeKey {
    if (surface != PressSurface.Paper) return this
    // Keep the corner and the full falloff of the largest Paper shadow inside each end cap.
    val cap = ceil((radius + 2 * 18f + 1f) * density).toInt()
    val width = 2 * cap + 1
    return if (size.width > width) copy(size = IntSize(width, size.height), stretchWidth = true) else this
}

private val bakedFaces = object : LruCache<BakeKey, BakedFace>(24 * 1024 * 1024) {
    override fun sizeOf(key: BakeKey, value: BakedFace): Int = value.image.width * value.image.height * 4
}
private val shadowDispatcher = Dispatchers.Default.limitedParallelism(1)

internal suspend fun awaitPressSurfaceBakes() = withContext(shadowDispatcher) { Unit }

@Immutable
data class PressSleeveFace(val image: ImageBitmap, val paddingPx: Int)

/** The 48dp sleeve face for a resizing flight, with its cached shadow outside the sleeve bounds. */
suspend fun preparePressSleeveFace(colors: PressColors, density: Float): PressSleeveFace {
    require(density.isFinite() && density > 0)
    val edge = (48 * density).roundToInt().coerceAtLeast(1)
    val key = BakeKey(IntSize(edge, edge), density, PressRadii.sleeve.value, colors, PressSurface.Sleeve)
    val baked = getOrBakeFace(key)
    return PressSleeveFace(baked.image, baked.padding)
}

/** Both faces are rasterized off-main. [alternateFraction] can blend the cached faces in draw. */
@Composable
fun Modifier.pressSurface(
    surface: PressSurface,
    radius: Dp = PressRadii.pill,
    alternate: PressSurface = surface,
    shadowColors: PressColors = PressTheme.colors,
    alternateFraction: (() -> Float)? = null,
    useAlternate: () -> Boolean = { false },
): Modifier {
    var size by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current.density
    val colors = PressTheme.colors
    val measured = BakeKey(size, density, radius.value, colors, surface, shadowColors)
    val key = measured.forPaperStrip()
    val alternativeKey = measured.copy(surface = alternate).forPaperStrip()
    val firstState = rememberBakedFace(key)
    val first by firstState
    val second by if (alternativeKey == key) firstState else rememberBakedFace(alternativeKey)
    val normalFace = remember(colors, shadowColors, surface) { surface.face(colors, shadowColors) }
    val alternateFace = remember(colors, shadowColors, alternate) { alternate.face(colors, shadowColors) }

    return onSizeChanged { size = it }.drawWithCache {
        val actual = IntSize(this.size.width.toInt(),this.size.height.toInt())
        val alreadyBaked = if (surface == PressSurface.Paper && (first == null || actual != measured.size)) {
            bakedFaces.get(measured.copy(size=actual).forPaperStrip())
        } else null
        val normalBrush = normalFace.brush(this.size.height)
        val alternateBrush = alternateFace.brush(this.size.height)
        val corner = CornerRadius(radius.toPx().coerceAtMost(minOf(this.size.width, this.size.height) / 2f))
        val padding = ceil(PressShadowOutset.toPx())
        val layerBounds = Rect(-padding, -padding, this.size.width + padding, this.size.height + padding)
        val layerPaint = ComposePaint()
        onDrawBehind {
            val fraction = alternateFraction?.invoke() ?: if (useAlternate()) 1f else 0f
            when {
                fraction <= 0f || alternativeKey == key -> drawFace(first ?: alreadyBaked, normalBrush, corner)
                fraction >= 1f -> drawFace(second, alternateBrush, corner)
                else -> drawIntoCanvas { canvas ->
                    // Add premultiplied contributions before compositing over the underlying paper.
                    canvas.saveLayer(layerBounds, layerPaint)
                    drawFace(first ?: alreadyBaked, normalBrush, corner, alpha = 1f - fraction)
                    drawFace(second, alternateBrush, corner, alpha = fraction, blend = BlendMode.Plus)
                    canvas.restore()
                }
            }
        }
    }
}

private fun DrawScope.drawFace(
    baked: BakedFace?,
    brush: Brush,
    corner: CornerRadius,
    alpha: Float = 1f,
    blend: BlendMode = BlendMode.SrcOver,
) {
    val image = baked?.image
    val padding = baked?.padding ?: 0
    val width = size.width.toInt() + padding * 2
    val height = size.height.toInt() + padding * 2
    when {
        image == null || image.height != height -> drawRoundRect(brush, cornerRadius = corner, alpha = alpha, blendMode = blend)
        image.width == width -> drawImage(image, Offset(-padding.toFloat(), -padding.toFloat()), alpha = alpha, blendMode = blend)
        baked?.stretchWidth == true && image.width < width -> {
            val cap = (image.width - 1) / 2
            fun drawStrip(from: Int, to: Int, sourceWidth: Int, destinationWidth: Int) {
                drawImage(
                    image, srcOffset = IntOffset(from, 0), srcSize = IntSize(sourceWidth, height),
                    dstOffset = IntOffset(to - padding, -padding), dstSize = IntSize(destinationWidth, height),
                    alpha = alpha, blendMode = blend, filterQuality = FilterQuality.None,
                )
            }
            drawStrip(0, 0, cap, cap)
            drawStrip(cap, cap, 1, width - cap * 2)
            drawStrip(cap + 1, width - cap, cap, cap)
        }
        else -> drawRoundRect(brush, cornerRadius = corner, alpha = alpha, blendMode = blend)
    }
}

@Composable
private fun rememberBakedFace(key: BakeKey) = produceState<BakedFace?>(bakedFaces.get(key), key) {
    value = bakedFaces.get(key)
    if (value == null && key.size.width > 0 && key.size.height > 0) {
        value = getOrBakeFace(key)
    }
}

private suspend fun getOrBakeFace(key: BakeKey): BakedFace = bakedFaces.get(key) ?: withContext(shadowDispatcher) {
    bakedFaces.get(key) ?: bakeFace(key).also { bakedFaces.put(key, it) }
}

internal suspend fun warmPressSurfaces(density: Float, entryOnly: Boolean = false) = withContext(shadowDispatcher) {
    Trace.beginSection(if (entryOnly) "Mimi.Press.BakeEntryFaces" else "Mimi.Press.BakeFaces")
    try {
        // Shelf header buttons share these faces. Later controls request their bakes at placement.
        val common = buildList {
            val roundFaces = if (entryOnly) listOf(PressSurface.Paper, PressSurface.Sunk)
                else listOf(PressSurface.Paper, PressSurface.Ink, PressSurface.Sunk, PressSurface.InkSunk)
            add(PressSizes.roundButton to roundFaces)
            if (!entryOnly) {
                add(PressSizes.largeRoundButton to listOf(PressSurface.Ink, PressSurface.InkSunk))
                add(24.dp to listOf(PressSurface.SwitchKnobOff, PressSurface.SwitchKnobOn))
            }
        }
        for (colors in listOf(PressColors.Light, PressColors.Dark)) {
            if (!entryOnly) {
                val trackSize = IntSize(
                    (PressSizes.switchWidth.value * density).roundToInt(),
                    (PressSizes.switchHeight.value * density).roundToInt(),
                )
                for (surface in listOf(PressSurface.SwitchTrack, PressSurface.SwitchTrackOn)) {
                    val key = BakeKey(trackSize, density, PressRadii.pill.value, colors, surface)
                    if (bakedFaces.get(key) == null) bakedFaces.put(key, bakeFace(key))
                }
            }
            for ((diameter, surfaces) in common) {
                val pixels = (diameter.value * density).roundToInt()
                for (surface in surfaces) {
                    val key = BakeKey(IntSize(pixels, pixels), density, PressRadii.pill.value, colors, surface)
                    if (bakedFaces.get(key) == null) bakedFaces.put(key, bakeFace(key))
                }
            }
        }
    } finally {
        Trace.endSection()
    }
}

private fun bakeFace(key: BakeKey): BakedFace {
    val face = key.surface.face(key.colors, key.shadowColors)
    val padding = ceil(PressShadowOutset.value * key.density).toInt()
    val bitmap = Bitmap.createBitmap(key.size.width + 2 * padding, key.size.height + 2 * padding, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val left = padding.toFloat()
    val top = left
    val right = left + key.size.width
    val bottom = top + key.size.height
    val radius = (key.radius * key.density).coerceAtMost(minOf(key.size.width, key.size.height) / 2f)

    for (shadow in face.shadows.asReversed().filterNot { it.inset }) {
        val spread = shadow.spread * key.density
        val x = shadow.x * key.density
        val y = shadow.y * key.density
        val round = (radius + spread).coerceAtLeast(0f)
        paint.color = shadow.color.toArgb()
        paint.maskFilter = cssBlur(shadow.blur * key.density)
        canvas.drawRoundRect(left + x - spread, top + y - spread, right + x + spread, bottom + y + spread, round, round, paint)
    }

    paint.maskFilter = null
    if (face.color.alpha < 1f) {
        paint.color = android.graphics.Color.WHITE
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
        canvas.drawRoundRect(left, top, right, bottom, radius, radius, paint)
        paint.xfermode = null
    }
    paint.color = face.color.toArgb()
    paint.shader = when {
        face.radial != null -> RadialGradient(
            0f, 0f, 1f, intArrayOf(face.radial.toArgb(), face.color.toArgb()),
            floatArrayOf(0f, .64f), Shader.TileMode.CLAMP,
        ).apply {
            setLocalMatrix(Matrix().apply {
                setScale(key.size.width * 1.3f, key.size.height * 1.5f)
                postTranslate(left, top)
            })
        }
        face.top != face.color -> android.graphics.LinearGradient(
            left, top, left, top + .55f * key.size.height, face.top.toArgb(), face.color.toArgb(),
            Shader.TileMode.CLAMP,
        )
        else -> null
    }
    canvas.drawRoundRect(left, top, right, bottom, radius, radius, paint)
    paint.shader = null

    if (face.shadows.any { it.inset }) {
        val layer = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        val layerCanvas = AndroidCanvas(layer)
        val dstOut = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
        val dstIn = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        for (shadow in face.shadows.asReversed().filter { it.inset }) {
            layer.eraseColor(android.graphics.Color.TRANSPARENT)
            paint.color = shadow.color.toArgb()
            layerCanvas.drawPaint(paint)
            val spread = shadow.spread * key.density
            val x = shadow.x * key.density
            val y = shadow.y * key.density
            val round = (radius - spread).coerceAtLeast(0f)
            paint.color = android.graphics.Color.WHITE
            paint.maskFilter = cssBlur(shadow.blur * key.density)
            paint.xfermode = dstOut
            layerCanvas.drawRoundRect(left + x + spread, top + y + spread, right + x - spread, bottom + y - spread, round, round, paint)
            paint.maskFilter = null
            // Restrict the remaining shadow to the inner silhouette.
            val mask = layerCanvas.saveLayer(null, Paint().apply { xfermode = dstIn })
            paint.xfermode = null
            layerCanvas.drawRoundRect(left, top, right, bottom, radius, radius, paint)
            layerCanvas.restoreToCount(mask)
            canvas.drawBitmap(layer, 0f, 0f, paint)
        }
        layer.recycle()
    }
    bitmap.prepareToDraw()
    return BakedFace(bitmap.asImageBitmap(), padding, key.stretchWidth)
}

/** CSS box-shadow blur radius is twice the Gaussian sigma. Android's mask filter takes a radius. */
private fun cssBlur(cssRadius: Float): BlurMaskFilter? {
    if (cssRadius <= 0f) return null
    return BlurMaskFilter(blurRadiusFromSigma(cssRadius / 2f), BlurMaskFilter.Blur.NORMAL)
}

/** Android's BlurMaskFilter and RenderEffect convert radius to sigma in device pixels. */
internal fun blurRadiusFromSigma(sigmaPx: Float): Float = ((sigmaPx - .5f) / .57735f).coerceAtLeast(.01f)
