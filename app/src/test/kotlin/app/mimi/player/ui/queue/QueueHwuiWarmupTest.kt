package app.mimi.player.ui.queue

import android.graphics.RenderNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class QueueHwuiWarmupTest {
    @Test fun recordBothThemesAtViewportAndCompactSizes() {
        val sizes = listOf(Triple(1272, 2556, 3f), Triple(720, 720, 3f), Triple(901, 1903, 2.625f))
        for ((width, height, density) in sizes) {
            val node = RenderNode("Queue").apply { setPosition(0, 0, width, height) }
            val canvas = node.beginRecording()
            try {
                val count = canvas.saveCount
                val clip = canvas.clipBounds
                recordQueueHwuiWarmup(canvas, density)
                assertEquals(clip, canvas.clipBounds)
                assertEquals(count, canvas.saveCount)
            } finally {
                node.endRecording()
            }
            assertTrue(node.hasDisplayList())
            node.discardDisplayList()
        }
    }
}
