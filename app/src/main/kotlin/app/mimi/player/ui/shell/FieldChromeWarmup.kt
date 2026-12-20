package app.mimi.player.ui.shell

import android.graphics.HardwareRenderer
import android.graphics.PixelFormat
import android.graphics.RenderNode
import android.media.ImageReader
import android.os.Trace
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import app.mimi.player.field.render.FieldHwuiWarmup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private val chromeWarmupLock = Mutex()
private const val ParkedWidths = 2

// Keep the same measured geometry, including the vertical camera anchors, outside the touch area.
internal val ParkedFieldChrome = Modifier.layout { measurable, constraints ->
    val child = measurable.measure(constraints)
    layout(child.width, child.height) {
        child.place(-child.width * ParkedWidths, 0)
    }
}

/** Submit the parked public head and HUD once while the current field owns the window. */
@Composable
internal fun Modifier.preDrawFieldChrome(display: FieldDisplay, warming: Boolean): Modifier {
    val blendTranslation = with(LocalDensity.current) { 27.5.dp.toPx() }
    val queue = remember(display) { Channel<RenderNode>(1, onUndeliveredElement = RenderNode::discardDisplayList) }
    DisposableEffect(queue) { onDispose { queue.cancel() } }
    LaunchedEffect(display, queue) {
        val strips = queue.receive()
        try {
            FieldHwuiWarmup.finished.first { it }
            chromeWarmupLock.withLock {
                withContext(Dispatchers.IO) { renderChrome(strips, blendTranslation) }
            }
        } finally {
            strips.discardDisplayList()
        }
    }
    return drawWithContent {
        if (!warming) {
            drawContent()
            return@drawWithContent
        }
        val frame = display.pose.frame ?: return@drawWithContent
        if (display.chromeRecorded || !drawContext.canvas.nativeCanvas.isHardwareAccelerated) return@drawWithContent
        val width = size.width.roundToInt()
        val height = size.height.roundToInt()
        if (width <= 0 || height <= 0) return@drawWithContent

        val chrome = RenderNode("Parked field chrome").apply { setPosition(0, 0, width, height) }
        val previous = drawContext.canvas
        val recording = chrome.beginRecording()
        recording.translate(width * ParkedWidths.toFloat(), 0f)
        drawContext.canvas = Canvas(recording)
        try {
            drawContent()
        } finally {
            drawContext.canvas = previous
            chrome.endRecording()
        }

        // The paper, heading and HUD occupy strips at the top and bottom of the viewport.
        val margin = 64.dp.toPx()
        val head = (frame.topPx + margin).roundToInt().coerceIn(0, height)
        val hud = (frame.bottomPx - margin).roundToInt().coerceIn(head, height)
        val strips = RenderNode("Field chrome warmup strips").apply {
            setPosition(0, 0, width, head + height - hud)
        }
        val canvas = strips.beginRecording()
        try {
            canvas.save()
            canvas.clipRect(0, 0, width, head)
            canvas.drawRenderNode(chrome)
            canvas.restore()
            canvas.clipRect(0, head, width, strips.height)
            canvas.translate(0f, (head - hud).toFloat())
            canvas.drawRenderNode(chrome)
        } finally {
            strips.endRecording()
        }
        display.chromeRecorded = queue.trySend(strips).isSuccess
        if (!display.chromeRecorded) strips.discardDisplayList()
    }
}

private fun renderChrome(strips: RenderNode, blendTranslation: Float) {
    Trace.beginSection("mimi:shell:warm-field-chrome")
    try {
        ImageReader.newInstance(strips.width, strips.height, PixelFormat.RGBA_8888, 2).use { reader ->
            val blend = RenderNode("Blending field chrome").apply {
                setPosition(0, 0, strips.width, strips.height)
            }
            val renderer = HardwareRenderer()
            try {
                renderer.setSurface(reader.surface)
                renderer.setContentRoot(strips)
                renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
                reader.acquireLatestImage()?.close()

                strips.alpha = .62f
                strips.translationX = blendTranslation
                val canvas = blend.beginRecording()
                try {
                    canvas.drawRenderNode(strips)
                } finally {
                    blend.endRecording()
                }
                renderer.setContentRoot(blend)
                renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
                reader.acquireLatestImage()?.close()
            } finally {
                try {
                    renderer.destroy()
                } finally {
                    blend.discardDisplayList()
                }
            }
        }
    } catch (failure: RuntimeException) {
        android.util.Log.w("MimiShell", "Could not pre-draw parked field chrome", failure)
    } finally {
        Trace.endSection()
    }
}
