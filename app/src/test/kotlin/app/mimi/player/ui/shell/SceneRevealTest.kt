package app.mimi.player.ui.shell

import androidx.compose.runtime.MonotonicFrameClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SceneRevealTest {
    private val navigator = Navigator()
    private val first = navigator.state.value.page
    private val next = requireNotNull(navigator.selectTab(Tab.Favorites))
    private val page = PageMotion(first)

    @Test fun favouritesKeepTheirSlotWhenTheNeighbourDisappears() {
        val single = sceneSlots(Space.Public, listOf(next))
        val both = sceneSlots(Space.Public, listOf(first, next))
        assertEquals(2, single.indexOf(next))
        assertEquals(single.indexOf(next), both.indexOf(next))
        assertEquals(listOf(next), single.filterNotNull())
        assertTrue(sceneSlots(Space.Hidden, listOf(next)).all { it == null })
    }

    private class Frames(val before: (Int) -> Unit) : MonotonicFrameClock {
        var step = 0
        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
            before(step)
            return onFrame(step++ * 16_666_667L)
        }
    }

    @Test fun opaqueBaseCoversEveryFrame() {
        var blended = false
        val frames = Frames {
            assertEquals(first, page.outgoing)
            assertEquals(next, page.incoming)
            assertEquals(0f, page.incomingX, 0f)
            assertEquals(0f, page.outgoingX, 0f)
            assertEquals(1f, page.outgoingAlpha, 0f)
            if (page.incomingAlpha > 0f && page.incomingAlpha < 1f) blended = true
        }
        runBlocking(frames) { page.revealScene(next) }
        assertTrue(blended)
        assertNull(page.outgoing)
        assertEquals(1f, page.incomingAlpha, 0f)
    }

    @Test fun interruptionLeavesOneOpaquePage() {
        val frames = Frames { if (it == 3) throw CancellationException() }
        assertThrows(CancellationException::class.java) {
            runBlocking(frames) { page.revealScene(next) }
        }
        assertFalse(page.running)
        assertNull(page.outgoing)
        assertEquals(next, page.incoming)
        assertEquals(1f, page.incomingAlpha, 0f)
    }
}
