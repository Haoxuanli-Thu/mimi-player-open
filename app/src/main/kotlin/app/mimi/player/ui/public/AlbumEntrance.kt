package app.mimi.player.ui.public

import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect as BitmapRect
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import app.mimi.player.ui.press.PressSleeveFace
import app.mimi.player.ui.press.PressSleeve
import app.mimi.player.ui.press.PressSpring
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.preparePressSleeveFace
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToLong
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

@Stable
internal class AlbumEntrance(source: AlbumCoverAnchor?, private val revealDisc: Boolean = true) {
    var source by mutableStateOf(source)
        private set
    var destination by mutableStateOf<Rect?>(null)
    var stage by mutableStateOf<LayoutCoordinates?>(null)
    var running by mutableStateOf(true)
        private set
    val cover = Animatable(0f)
    val disc = Animatable(0f)
    val discOpacity = Animatable(0f)

    fun frameInto(frame: RectF, start: Rect): Boolean {
        val coordinates = stage
        if (coordinates?.isAttached != true) return false
        val end = destination ?: if (revealDisc) start else return false
        val t = cover.value
        val topLeft = coordinates.windowToLocal(Offset(
            start.left + (end.left - start.left) * t,
            start.top + (end.top - start.top) * t,
        ))
        val bottomRight = coordinates.windowToLocal(Offset(
            start.right + (end.right - start.right) * t,
            start.bottom + (end.bottom - start.bottom) * t,
        ))
        frame.set(topLeft.x, topLeft.y, bottomRight.x, bottomRight.y)
        return true
    }

    fun targetFor(albumId: String): AlbumEntrance? =
        takeIf { source?.sharedKey == AlbumCoverAnchor.key(albumId) }

    suspend fun run() {
        val motionScale = coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
        try {
            if (motionScale <= 0f) {
                disc.snapTo(1f)
                discOpacity.snapTo(1f)
                return
            }
            if (source != null) {
                val placed = withTimeoutOrNull(250L) {
                    snapshotFlow { stage?.isAttached == true && destination != null }.first { it }
                } == true
                if (placed) cover.animateTo(1f, PressSpring.spec(visibilityThreshold = .001f))
                source = null
            }
            if (!revealDisc) return
            delay((80 * motionScale).roundToLong())
            coroutineScope {
                launch { discOpacity.animateTo(1f, tween(178, easing = PressSpring.FadeEasing)) }
                disc.animateTo(1f, tween(PressSpring.CssDurationMillis, easing = PressSpring.CssEasing))
            }
        } finally {
            source = null
            running = false
        }
    }
}

@Composable
internal fun rememberAlbumEntrance(
    albumId: String,
    entranceFrom: AlbumCoverAnchor?,
    onEntranceFinished: () -> Unit,
): AlbumEntrance {
    val finish by rememberUpdatedState(onEntranceFinished)
    val entrance = remember(albumId) {
        AlbumEntrance(entranceFrom?.takeIf {
            it.sharedKey == AlbumCoverAnchor.key(albumId) && it.cover != null && !it.boundsInWindowPx.isEmpty
        })
    }
    LaunchedEffect(entrance) {
        entrance.run()
        finish()
    }
    return entrance
}

@Composable
internal fun rememberAlbumReturn(anchor: AlbumCoverAnchor?, onFinished: () -> Unit): AlbumEntrance? {
    if (anchor == null) return null
    val flight = remember(anchor) {
        AlbumEntrance(anchor.takeIf { it.cover != null && !it.boundsInWindowPx.isEmpty }, revealDisc = false)
    }
    LaunchedEffect(flight) {
        try {
            flight.run()
        } finally {
            onFinished()
        }
    }
    return flight
}

internal fun Modifier.coverFlightStage(flight: AlbumEntrance?): Modifier =
    if (flight?.source == null) this else onGloballyPositioned { flight.stage = it }

@Composable
internal fun Modifier.placedFlightCover(placement: CoverPlacement, flight: AlbumEntrance?): Modifier {
    if (flight != null) {
        DisposableEffect(placement, flight) {
            flight.destination = placement.bounds
            onDispose { flight.destination = null }
        }
    }
    val placed = onGloballyPositioned {
        val bounds = it.artworkWindowBounds()
        placement.bounds = bounds
        if (flight != null) flight.destination = bounds
    }
    return if (flight == null) placed else placed.graphicsLayer {
        alpha = if (flight.source != null && flight.stage?.isAttached == true && flight.destination != null) 0f else 1f
    }
}

@Composable
internal fun WarmAlbumEntranceFace(allowed: Boolean) {
    val colors = PressTheme.colors
    val density = LocalDensity.current.density
    LaunchedEffect(colors, density, allowed) {
        if (allowed) preparePressSleeveFace(colors, density)
    }
}

@Composable
internal fun BoxScope.AlbumCoverFlight(entrance: AlbumEntrance) {
    val origin = entrance.source ?: return
    val image = origin.cover ?: return
    val start = origin.boundsInWindowPx
    val density = LocalDensity.current
    val colors = PressTheme.colors
    val face by produceState<PressSleeveFace?>(null, colors, density.density) {
        value = preparePressSleeveFace(colors, density.density)
    }
    val sleeve = face
    if (sleeve != null) {
        val radius = PressTheme.radii.sleeve
        Box(Modifier.matchParentSize().drawWithCache {
            val frame = RectF()
            val artwork = image.asAndroidBitmap()
            val shader = BitmapShader(artwork, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { this.shader = shader }
            val matrix = Matrix()
            val shadow = SleeveShadow(sleeve)
            val corner = radius.toPx()
            val printSide = PublicSleevePrintSize.toPx()
            val printBounds = RectF()
            val printClip = Path()
            val printPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            onDrawBehind {
                if (entrance.frameInto(frame, start)) drawIntoCanvas { canvas ->
                    val target = canvas.nativeCanvas
                    shadow.draw(target, frame)
                    if (origin.coverIsPrint) {
                        val saved = target.save()
                        printClip.rewind()
                        printClip.addRoundRect(frame, corner, corner, Path.Direction.CW)
                        target.clipPath(printClip)
                        printBounds.set(frame.left, frame.top, frame.left + printSide, frame.top + printSide)
                        target.drawBitmap(artwork, null, printBounds, printPaint)
                        target.restoreToCount(saved)
                    } else {
                        matrix.setScale(frame.width() / artwork.width, frame.height() / artwork.height)
                        matrix.postTranslate(frame.left, frame.top)
                        shader.setLocalMatrix(matrix)
                        target.drawRoundRect(frame, corner, corner, paint)
                    }
                }
            }
        })
        return
    }

    val frame = remember { RectF() }
    val width = with(density) { start.width.toDp() }
    val height = with(density) { start.height.toDp() }
    PressSleeve(
        Modifier.requiredSize(width, height).graphicsLayer {
            transformOrigin = TransformOrigin(0f, 0f)
            if (entrance.frameInto(frame, start)) {
                translationX = frame.left
                translationY = frame.top
                scaleX = frame.width() / size.width
                scaleY = frame.height() / size.height
                alpha = 1f
            } else {
                alpha = 0f
            }
        },
    ) {
        val artwork = if (origin.coverIsPrint) {
            Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).size(PublicSleevePrintSize)
        } else Modifier.matchParentSize()
        Image(image, contentDescription = null, modifier = artwork, contentScale = ContentScale.Crop)
    }
}

/** Stretch only the straight edges and center. Keep the baked corner and shadow at device size. */
private class SleeveShadow(face: PressSleeveFace) {
    private val bitmap = face.image.asAndroidBitmap()
    private val padding = face.paddingPx.toFloat()
    private val middle = bitmap.width / 2
    private val cuts = intArrayOf(0, middle, middle + 1, bitmap.width)
    private val leftEdge = middle - padding
    private val rightEdge = bitmap.width - middle - 1 - padding
    private val source = BitmapRect()
    private val target = RectF()
    private val x = FloatArray(4)
    private val y = FloatArray(4)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    fun draw(canvas: android.graphics.Canvas, frame: RectF) {
        setCuts(x, frame.left, frame.right)
        setCuts(y, frame.top, frame.bottom)
        for (row in 0..2) for (column in 0..2) {
            source.set(cuts[column], cuts[row], cuts[column + 1], cuts[row + 1])
            target.set(x[column], y[row], x[column + 1], y[row + 1])
            canvas.drawBitmap(bitmap, source, target, paint)
        }
    }

    private fun setCuts(positions: FloatArray, start: Float, end: Float) {
        val half = (end - start) * .5f
        positions[0] = start - padding
        positions[1] = start + minOf(half, leftEdge)
        positions[2] = end - minOf(half, rightEdge)
        positions[3] = end + padding
    }
}

// Center the 116dp pressing under its 128dp sleeve before it moves to the 40dp resting offset.
internal val AlbumDiscTuck = (-34).dp
