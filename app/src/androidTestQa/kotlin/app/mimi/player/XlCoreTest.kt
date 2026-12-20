package app.mimi.player

import android.content.Intent
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.mimi.player.core.Kind
import app.mimi.player.core.MimiCore
import app.mimi.player.core.Space
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Run methods in separate instrumentation processes on a staged XL synthetic user. */
@RunWith(AndroidJUnit4::class)
class XlCoreTest {
    private val runner = InstrumentationRegistry.getInstrumentation()

    private fun requireFixture() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("mimiXL") == "true")
    }

    private suspend fun verify(core: MimiCore) {
        val public =
            withTimeout(180000) { core.library.state.first { it.work("xl-queue") != null } }
        assertEquals(1000, public.works.count { it.kind == Kind.OST })
        assertTrue(
            public.works
                .filter { it.kind == Kind.OST }
                .groupBy { it.game }
                .values
                .count { it.size == 22 } >= 3
        )
        assertNull(public.work("h0001"))
        val queue = public.work("xl-queue")!!
        assertEquals(5000, queue.tracks.size)
        assertEquals(4999, queue.trackIndex("xl-queue-t5000"))
        assertEquals("Track 5000", queue.track("xl-queue-t5000")!!.title)
        val first = public.work("o0001")!!
        val cover = requireNotNull(core.library.artwork(first.id))
        assertTrue(requireNotNull(core.library.readArtwork(cover)).isNotEmpty())
        val started = SystemClock.elapsedRealtimeNanos()
        assertEquals(!first.favorite, core.library.favorite(first.id))
        val changed =
            withTimeout(5000) {
                core.library.state.first { it.work(first.id)?.favorite == !first.favorite }
            }
        val elapsed = (SystemClock.elapsedRealtimeNanos() - started) / 1_000_000.0
        assertEquals(listOf(first.id), changed.changedWorksSince(public)!!.map { it.id })
        assertSame(queue, changed.work(queue.id))
        assertSame(first.tracks, changed.work(first.id)!!.tracks)
        core.library.favorite(first.id)
        val options = core.hidden.prepare()
        val pin = "046281"
        if (options.configured) core.hidden.unlockPin(pin) else core.hidden.setupPin(pin, pin)
        val hidden =
            withTimeout(180000) {
                core.library.state.first { it.space == Space.HIDDEN && it.loaded }
            }
        assertEquals(3000, hidden.works.size)
        val total = hidden.works.sumOf { it.tracks.size }
        assertTrue(total in 80000..100000)
        assertEquals(1000, hidden.work("h0001")!!.tracks.size)
        assertEquals(999, hidden.work("h0001")!!.trackIndex("h0001-t1000"))
        assertTrue(hidden.works.count { it.cover.isEmpty() } in 480..720)
        assertNull(core.library.readArtwork(cover))
        assertNull(hidden.work(queue.id))
        core.hidden.lock()
        withTimeout(180000) { core.library.state.first { it.space == Space.PUBLIC && it.loaded } }
        Log.i(
            "MimiXL",
            "verified ${public.works.size} public, ${hidden.works.size} hidden, $total hidden tracks; favorite reply+flow ${elapsed}ms",
        )
    }

    @Test
    fun realCatalog() = runBlocking {
        requireFixture()
        val activity =
            runner.startActivitySync(
                Intent(runner.targetContext, MainActivity::class.java)
                    .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra("mimi.qa.fixture", "xl")
            ) as MainActivity
        try {
            verify(activity.mimiCore)
        } finally {
            runner.runOnMainSync { activity.finish() }
        }
    }

    @Test
    fun fakeCatalog() = runBlocking {
        requireFixture()
        verify(QaLibraryFixture.fake(runner.targetContext))
    }
}
