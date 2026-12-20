package app.mimi.player.ui.shell

import android.content.Context
import android.graphics.RenderNode
import androidx.test.core.app.ApplicationProvider
import app.mimi.player.ui.player.recordPlayerHwuiWarmup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w424dp-h852dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShellHwuiWarmupTest {
    @Test fun shellSharesPlayerTileWithoutLeakingCanvasState() {
        recordTile(3f)
        recordTile(1f)
    }

    private fun recordTile(density: Float) {
        val resources = ApplicationProvider.getApplicationContext<Context>().resources
        val side = (240 * density).toInt()
        val node = RenderNode("Shared tile").apply { setPosition(side, 0, side * 2, side) }
        val canvas = node.beginRecording()
        try {
            val count = canvas.saveCount
            val clip = canvas.clipBounds
            recordPlayerHwuiWarmup(canvas, density)
            recordShellHwuiWarmup(canvas, density, resources)
            assertEquals(count, canvas.saveCount)
            assertEquals(clip, canvas.clipBounds)
        } finally {
            node.endRecording()
        }
        assertTrue(node.hasDisplayList())
        node.discardDisplayList()
    }
}
