package app.mimi.player.ui.player

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import app.mimi.player.ui.press.PressCoverPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

@Immutable
data class PlayerDiscSpec(
    val workId: String,
    val album: String,
    val label: String,
    val tint: Color,
    val deepTint: Color,
    val paper: Color,
    val ink: Color,
    val canvas: Color,
    val sizeDp: Float,
    val density: Float,
    val grooveSeedKey: String = workId,
    val material: String = discStyles.first().id,
    val ringTitle: String? = null,
    val cover: ImageBitmap? = null,
)

/** Two prefiltered textures. All materials use the same HWUI bitmap program, including previews. */
@Immutable
class PlayerDiscArtwork internal constructor(
    private val body: Bitmap,
    private val sticker: Bitmap,
    internal val spec: PlayerDiscSpec,
    internal val mono: Typeface?,
) {
    internal fun draw(canvas: Canvas, size: Float, angle: Float, paint: Paint, opacity: Float) {
        val radius = size / 2
        val glint = (18 * sin(angle * PI / 180) + 8 * sin(angle * PI / 90)).toFloat()
        paint.alpha = (opacity.coerceIn(0f, 1f) * 255).roundToInt()
        canvas.save()
        canvas.translate(radius, radius)
        canvas.rotate(glint)
        val scale = size / body.width
        canvas.scale(scale, scale)
        canvas.drawBitmap(body, -body.width / 2f, -body.height / 2f, paint)
        canvas.rotate(angle - glint)
        canvas.drawBitmap(sticker, -sticker.width / 2f, -sticker.height / 2f, paint)
        canvas.restore()
        paint.alpha = 255
    }
}

suspend fun preparePlayerDisc(
    spec: PlayerDiscSpec,
    mono: Typeface? = null,
): PlayerDiscArtwork = withContext(Dispatchers.Default) {
    rasterizePlayerDisc(spec, mono) { ensureActive() }
}

/** The sticker uses the same square crop as the sleeve. Hardware covers are copied only on the worker. */
internal fun rasterizePlayerDisc(
    spec: PlayerDiscSpec,
    mono: Typeface? = null,
    checkActive: () -> Unit = {},
): PlayerDiscArtwork {
    val style = discStyles.firstOrNull { it.id == spec.material } ?: discStyles.first()
    val size = (spec.sizeDp * spec.density).roundToInt().coerceIn(128, 1440)
    val radius = size / 2f
    val art = spec.cover?.asAndroidBitmap()
    val cover = if (art?.config == Bitmap.Config.HARDWARE) art.copy(Bitmap.Config.ARGB_8888, false) else art
    val label = Bitmap.createBitmap((size * .356f).roundToInt(), (size * .356f).roundToInt(), Bitmap.Config.ARGB_8888)
    val canvas = Canvas(label)
    val r = label.width / 2f
    canvas.translate(r, r)
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    if (cover != null) {
        val scale = r * 1.22f / minOf(cover.width, cover.height)
        paint.shader = BitmapShader(cover, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply {
                setScale(scale, scale)
                postTranslate(-cover.width * scale / 2, -cover.height * scale / 2)
            })
        }
        canvas.drawCircle(0f, 0f, r * .61f, paint)
        paint.shader = null
        if (cover !== art) cover.recycle()
    } else {
        paint.color = spec.deepTint.toArgb()
        canvas.drawCircle(0f, 0f, r * .61f, paint)
    }
    val tint = if (cover == null) spec.tint else {
        val pixels = IntArray(label.width * label.height)
        label.getPixels(pixels, 0, label.width, 0, 0, label.width, label.height)
        val palette = PressCoverPalette.extractPixels(pixels)
        // Prefer a warm secondary over a cool shadow when the sleeve has a strong warm light.
        listOf(palette.p1, palette.p2, palette.p3).minBy { color ->
            val dr = color.red - spec.tint.red
            val dg = color.green - spec.tint.green
            val db = color.blue - spec.tint.blue
            dr * dr + dg * dg + db * db
        }
    }
    checkActive()
    val ink = Color(0xff271d21)
    val paper = srgbMix(Color(0xfffff3d9), tint, .26f)
    canvas.ring(paint, r * .792f, r * .39f, paper)
    for (rad in floatArrayOf(.98f, .93f, .65f, .61f)) canvas.ring(paint, r * rad, .012f * r, ink)
    paint.style = Paint.Style.FILL
    paint.color = ink.toArgb()
    canvas.drawCircle(0f, 0f, r * .155f, paint)
    canvas.ring(paint, r * .155f, .036f * r, paper)
    canvas.ring(paint, r * .105f, .008f * r, paper)
    paint.style = Paint.Style.FILL
    paint.color = ink.toArgb()
    val ring = spec.ringTitle
    if (ring != null) {
        val radiusText = .79f * r
        paint.typeface = Typeface.SERIF
        paint.textSize = .29f * r
        val limit = (1.9 * PI * radiusText).toFloat()
        val width = paint.measureText(ring)
        if (width > limit) paint.textSize *= (limit / width).coerceAtLeast(.49f)
        canvas.inscribe(ring, paint, radiusText, limit)
    } else {
        paint.typeface = Typeface.SERIF
        paint.textSize = .179f * r
        canvas.inscribe(spec.album, paint, .79f * r, 2.06f * r)
    }
    if (ring == null || paint.measureText(ring) < r * 2.25f) {
        paint.typeface = mono ?: Typeface.MONOSPACE
        paint.textSize = .151f * r
        canvas.inscribe(spec.label, paint, .79f * r, 1.8f * r, bottom = true)
        for (x in listOf(-.79f, .79f)) canvas.drawCircle(r * x, 0f, r * .028f, paint)
    }
    val body = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val pressing = Canvas(body)
    pressing.translate(radius, radius)
    pressing.scale(radius, radius)
    style.press(pressing, srgbMix(tint, Color.White, if (spec.canvas.luminance() < .5f) .05f else .15f), Paint(Paint.ANTI_ALIAS_FLAG))
    pressing.ring(paint, .363f, .022f, Color(0x90302018))
    pressing.ring(paint, .375f, .004f, Color(0x99ffffff))
    checkActive()
    body.prepareToDraw()
    label.prepareToDraw()
    return PlayerDiscArtwork(body, label, spec, mono)
}

private fun Canvas.inscribe(text: String, p: TextPaint, r: Float, limit: Float, bottom: Boolean = false) {
    val line = TextUtils.ellipsize(text.replace('\n', ' '), p, limit, TextUtils.TruncateAt.END).toString()
    val sweep = (p.measureText(line) / r * 180 / PI).toFloat() * if (bottom) -1 else 1
    val path = Path().apply { addArc(-r, -r, r, r, (if (bottom) 90f else -90f) - sweep / 2, sweep) }
    drawTextOnPath(line, path, 0f, -(p.ascent() + p.descent()) / 2, p)
}
