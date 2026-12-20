package app.mimi.player.ui.player

import app.mimi.player.core.JavaCoreHost
import app.mimi.player.core.Kind
import app.mimi.player.core.LibrarySnapshot
import app.mimi.player.core.NativeMimiCore
import app.mimi.player.core.Preferences
import app.mimi.player.core.Resume
import app.mimi.player.core.Track
import app.mimi.player.core.Work
import java.lang.reflect.Proxy
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlaybackOrderingTest {
    private data class Command(val action: String, val args: JSONObject, val id: Int)

    /** Queue installation, URL resolution, first output and subsequent samples are independent. */
    private class FakePlayer {
        private val submitted = Channel<Command>(Channel.UNLIMITED)
        private val work = Work("album", "Album", Kind.OST, remote = true, resume = Resume("a", 4200),
            tracks = listOf(Track("a", "A", 60_000), Track("b", "B", 30_000)))
        private val host = Proxy.newProxyInstance(JavaCoreHost::class.java.classLoader,
            arrayOf(JavaCoreHost::class.java)) { _, method, args ->
            when (method.name) {
                "submit" -> {
                    submitted.trySend(Command(args[0] as String, args[1] as JSONObject, args[2] as Int))
                    null
                }
                "readLibrary" -> LibrarySnapshot(listOf(work), loaded = true)
                "readPreferences" -> Preferences()
                else -> error(method.name)
            }
        } as JavaCoreHost
        val core = NativeMimiCore(host)
        val playback = core.playback
        val state get() = playback.state.value

        suspend fun command(action: String): Command = withTimeout(5000) {
            submitted.receive().also { assertEquals(action, it.action) }
        }

        fun acknowledge(command: Command, error: String? = null) {
            core.resolve(command.id, true, error)
        }

        suspend fun sample(nanos: Long, position: Long, playing: Boolean = false,
                           paused: Boolean = false, error: String = "", track: String = "a") {
            core.playbackSample(JSONObject().put("projectId", "album").put("trackId", track)
                .put("position", position).put("duration", 60_000).put("playing", playing)
                .put("paused", paused).put("buffering", !playing && !paused).put("error", error), nanos, 0)
            withTimeout(5000) { playback.state.first { it.sampledAtElapsedNanos == nanos } }
        }

        fun assertNoMoreCommands() = assertTrue(submitted.tryReceive().isFailure)
    }

    private fun fixture(block: suspend FakePlayer.() -> Unit) = runBlocking {
        val player = FakePlayer()
        try {
            player.core.backendReady()
            player.core.library.snapshot()
            block(player)
        } finally {
            player.core.close()
        }
    }

    @Test fun buttonAndWaitArcStartOnTapButDiscClockAndBandsWaitForOutput() = fixture {
        for (delayMs in listOf(0, 300, 2000)) {
            val origin = (delayMs + 1L) * 10_000_000
            playback.play("album", "a", 4200)
            val clock = PlayerClock(state, "album", "a", 60_000)
            val disc = PlayerStageState(null)
            disc.onFrame(origin, false, false)
            assertTrue(clock.playRequested)
            assertFalse(clock.rendering)
            assertEquals(4200L, clock.position)
            acknowledge(command("play"))
            sample(origin, 4200)
            val start = delayMs * 120 / 1000
            for (frame in 0..start + 12) {
                val now = origin + (frame + 1) * 1_000_000_000L / 120
                if (frame == start) sample(now, 4217, playing = true)
                if (frame == start + 7) core.playbackPosition("album:a", 4333, now, 0)
                if (frame == start + 7) withTimeout(5000) { playback.state.first { it.positionMs == 4333L } }
                clock.update(state, now)
                clock.tick(now)
                val before = disc.angle
                disc.onFrame(now, clock.rendering, false, clock.waiting)
                assertTrue(clock.playRequested)
                assertEquals(frame >= start, before != disc.angle)
                assertEquals(frame < start, !disc.waitAngle.isNaN())
                assertEquals(frame >= start, clock.rendering)
                assertEquals(when {
                    frame < start -> 4200L
                    frame < start + 7 -> 4217L
                    else -> 4333L
                }, clock.position)
                assertEquals(frame >= start, clock.spectrum(PlayerSpectrumSample(floatArrayOf(.7f), now)) != null)
            }
            playback.toggle()
            clock.update(state, origin + 3_000_000_000)
            assertFalse(clock.playRequested)
            assertFalse(clock.rendering)
            assertEquals(4333L, clock.position)
            assertNull(clock.spectrum(PlayerSpectrumSample(floatArrayOf(1f), origin)))
            acknowledge(command("toggle"))
        }
        assertNoMoreCommands()
    }

    @Test fun slowRemoteResolvesOnceAndRapidTogglesRetainResumeOffset() = fixture {
        playback.play("album", "a")
        val prepare = command("play")
        assertEquals(4200L, prepare.args.getLong("position"))
        playback.toggle()
        assertFalse(state.playRequested)
        val pause = command("toggle")
        assertFalse(pause.args.getBoolean("playWhenReady"))
        acknowledge(pause)
        core.playbackSample(JSONObject().put("playing", true).put("position", 0), 1, 0)
        playback.toggle()
        assertTrue(state.playRequested)
        val resume = command("toggle")
        assertTrue(resume.args.getBoolean("playWhenReady"))
        acknowledge(resume)
        assertEquals(4200L, state.positionMs)
        assertFalse(state.rendering)
        acknowledge(prepare)
        sample(2, 4200)
        playback.play("album", "a")
        core.playbackPosition("album:a", 0, 3, 0)
        sample(4, 4200)
        assertEquals(4200L, state.positionMs)
        sample(5, 4230, playing = true)
        core.playbackPosition("album:a", 0, 6, 0)
        core.playbackPosition("album:a", 4300, 7, 0)
        withTimeout(5000) { playback.state.first { it.positionMs == 4300L } }
        assertTrue(state.rendering)
        assertNoMoreCommands()
    }

    @Test fun rebufferPauseErrorAndTrackSelectionStopOldOutput() = fixture {
        playback.play("album", "a")
        acknowledge(command("play"))
        sample(1, 4500, playing = true)
        sample(2, 4500)
        assertTrue(state.playRequested)
        assertFalse(state.rendering)
        playback.toggle()
        assertFalse(state.playRequested)
        acknowledge(command("toggle"))
        sample(3, 4500, paused = true)
        playback.toggle()
        acknowledge(command("toggle"))
        sample(4, 4500, paused = true, error = "音频无法播放")
        assertFalse(state.playRequested)
        assertFalse(state.rendering)
        assertEquals("音频无法播放", state.error)
        assertEquals(4500L, state.positionMs)
        playback.next()
        assertEquals("b", state.trackId)
        assertTrue(state.playRequested)
        assertFalse(state.rendering)
        acknowledge(command("play"))
        sample(5, 0, track = "b")
        core.playbackPosition("album:a", 5100, 6, 0)
        playback.previous()
        assertEquals("a", state.trackId)
        assertEquals(4200L, state.positionMs)
        acknowledge(command("play"), "作品不存在")
        withTimeout(5000) { playback.state.first { it.error == "作品不存在" } }
        assertFalse(state.playRequested)
        assertFalse(state.rendering)
        assertEquals(4200L, state.positionMs)
    }
}
