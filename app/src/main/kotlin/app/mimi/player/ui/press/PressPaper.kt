package app.mimi.player.ui.press

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.os.Trace
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.floor
import kotlin.math.roundToInt

private val grainTileEdge = 140.dp
private val grainLock = Mutex()

@Volatile
private var grainTiles: PaperTiles? = null

private data class PaperTiles(val edge: Int, val light: Bitmap, val dark: Bitmap)

internal suspend fun preloadPressGrain(context: Context) {
    getPaperTiles(context, (grainTileEdge.value * context.resources.displayMetrics.density).roundToInt().coerceAtLeast(1))
}

/** Paint the existing grain over the corresponding Press canvas color. */
@Composable
fun PressPaperGrain(modifier: Modifier = Modifier) {
    Box(modifier.pressPaperBackground())
}

/** The prepared tile includes the canvas color, so it can replace an opaque background. */
@Composable
internal fun Modifier.pressPaperBackground(): Modifier {
    val context = LocalContext.current.applicationContext
    val edge = with(LocalDensity.current) { grainTileEdge.roundToPx().coerceAtLeast(1) }
    val dark = PressTheme.colors.dark
    val canvas = PressTheme.colors.canvas
    val tiles by produceState(grainTiles?.takeIf { it.edge == edge }, context, edge) {
        value = getPaperTiles(context, edge)
    }
    return drawWithCache {
        val bitmap = tiles?.takeIf { it.edge == edge }?.let { if (dark) it.dark else it.light }
        val paint = bitmap?.let {
            val tile = grainTileEdge.toPx()
            val shader = BitmapShader(it, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
            if (tile != it.width.toFloat()) {
                shader.setLocalMatrix(Matrix().apply { setScale(tile / it.width, tile / it.height) })
            }
            Paint(Paint.FILTER_BITMAP_FLAG).apply { this.shader = shader }
        }
        onDrawBehind {
            if (paint == null) drawRect(canvas)
            else drawIntoCanvas { it.nativeCanvas.drawRect(0f, 0f, size.width, size.height, paint) }
        }
    }
}

private suspend fun getPaperTiles(context: Context, edge: Int): PaperTiles = grainLock.withLock {
    grainTiles?.takeIf { it.edge == edge } ?: run {
        val bitmap = withContext(Dispatchers.IO) {
            val options = BitmapFactory.Options().apply { inPremultiplied = false }
            context.assets.open("paper-grain.png").use { checkNotNull(BitmapFactory.decodeStream(it, null, options)) }
        }
        try {
            withContext(Dispatchers.Default) {
                Trace.beginSection("Mimi.Press.BakeGrain")
                try {
                    bakePaperTiles(bitmap, edge)
                } finally {
                    Trace.endSection()
                }
            }.also { grainTiles = it }
        } finally {
            bitmap.recycle()
        }
    }
}

private data class GrainTap(val first: Int, val second: Int, val fraction: Float)

private fun grainTaps(source: Int, edge: Int): List<GrainTap> = List(edge) { pixel ->
    val coordinate = (pixel + .5f) * source / edge - .5f
    val lower = floor(coordinate).toInt()
    GrainTap(
        Math.floorMod(lower, source),
        Math.floorMod(lower + 1, source),
        ((coordinate - lower) * 16).roundToInt() / 16f,
    )
}

private fun bakePaperTiles(bitmap: Bitmap, edge: Int): PaperTiles {
    val source = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(source, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    for (index in source.indices) {
        val pixel = source[index]
        val alpha = pixel ushr 24
        fun premultiply(shift: Int) = ((pixel ushr shift and 255) * alpha + 127) / 255
        source[index] = (alpha shl 24) or (premultiply(16) shl 16) or (premultiply(8) shl 8) or premultiply(0)
    }
    val horizontal = grainTaps(bitmap.width, edge)
    val vertical = grainTaps(bitmap.height, edge)
    val lightCanvas = PressColors.Light.canvas.toArgb()
    val darkCanvas = PressColors.Dark.canvas.toArgb()
    val light = IntArray(edge * edge)
    val dark = IntArray(edge * edge)
    for (y in vertical.indices) {
        val tapY = vertical[y]
        val top = tapY.first * bitmap.width
        val bottom = tapY.second * bitmap.width
        for (x in horizontal.indices) {
            val tapX = horizontal[x]
            val upperLeft = source[top + tapX.first]
            val upperRight = source[top + tapX.second]
            val lowerLeft = source[bottom + tapX.first]
            val lowerRight = source[bottom + tapX.second]
            fun sample(shift: Int): Float {
                val a = (upperLeft ushr shift and 255).toFloat()
                val b = (upperRight ushr shift and 255).toFloat()
                val c = (lowerLeft ushr shift and 255).toFloat()
                val d = (lowerRight ushr shift and 255).toFloat()
                val upper = a + (b - a) * tapX.fraction
                val lower = c + (d - c) * tapX.fraction
                return upper + (lower - upper) * tapY.fraction
            }
            // Round the filtered premultiplied pixel before blending over the CSS canvas.
            val uncovered = 255 - sample(24).roundToInt()
            val red = sample(16).roundToInt()
            val green = sample(8).roundToInt()
            val blue = sample(0).roundToInt()
            val index = y * edge + x
            light[index] = grainOverCanvas(lightCanvas, uncovered, red, green, blue)
            dark[index] = grainOverCanvas(darkCanvas, uncovered, red, green, blue)
        }
    }
    fun prepared(pixels: IntArray): Bitmap =
        Bitmap.createBitmap(pixels, edge, edge, Bitmap.Config.ARGB_8888).also {
            it.setHasAlpha(false)
            it.prepareToDraw()
        }
    return PaperTiles(edge, prepared(light), prepared(dark))
}

private fun grainOverCanvas(canvas: Int, uncovered: Int, red: Int, green: Int, blue: Int): Int {
    fun channel(value: Int, shift: Int) = value + ((canvas ushr shift and 255) * uncovered + 127) / 255
    val r = channel(red, 16)
    val g = channel(green, 8)
    val b = channel(blue, 0)
    return (255 shl 24) or (r shl 16) or (g shl 8) or b
}
