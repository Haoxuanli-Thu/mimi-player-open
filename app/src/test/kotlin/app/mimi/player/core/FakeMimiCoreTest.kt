package app.mimi.player.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class FakeMimiCoreTest {
    @Test
    fun fixtureAndScopeSwitchKeepPublicStatePrivate() = runBlocking {
        val core = FakeMimiCore()
        assertEquals(24, core.library.state.value.works.count { it.kind == Kind.OST })
        assertEquals(3, core.library.state.value.works.count { it.kind == Kind.AMBIENT })
        assertTrue(
            core.library.state.value.works
                .filter { it.kind == Kind.OST }
                .all { it.tracks.size == 26 }
        )
        val album = core.library.state.value.works.first { it.kind == Kind.OST }
        core.playback.play(album.id, album.tracks[0].id)
        val oldArtwork = core.library.artwork(album.id)!!
        val original = album.favorite
        assertEquals(!original, core.library.favorite(album.id))
        core.settings.setLibraryStyle(LibraryStyle.CLASSIC)
        core.hidden.prepare()
        core.hidden.setupPin("123456", "123456")
        val hidden = core.library.state.value
        assertEquals(Space.HIDDEN, hidden.space)
        assertEquals(24, hidden.works.size)
        assertTrue(hidden.works.all { it.kind == Kind.ASMR && it.tracks.size == 26 })
        assertNull(core.library.readArtwork(oldArtwork))
        assertEquals(LibraryStyle.FIELD, core.settings.preferences.value.libraryStyle)
        val privateWork = hidden.works.first()
        core.playback.play(privateWork.id, privateWork.tracks.first().id)
        core.subtitles.start(privateWork.id, privateWork.tracks.first().id, "auto")
        core.hidden.lock()
        assertEquals("", core.playback.state.value.trackId)
        assertNull(core.subtitles.captions.value)
        assertTrue(core.subtitles.jobs.value.isEmpty())
        assertEquals(LibraryStyle.CLASSIC, core.settings.preferences.value.libraryStyle)
        assertEquals(!original, core.library.state.value.works.first { it.id == album.id }.favorite)
    }

    @Test
    fun positionChangesOnlyWithSamplesOrSeeks() = runBlocking {
        var now = 1_000_000_000L
        val core = FakeMimiCore(nowNanos = { now })
        core.playback.play("qa27-0", "qa27-t0-0", 100)
        now += 500_000_000L
        assertEquals(100L, core.playback.state.value.positionMs)
        core.playback.setSpeed(2f)
        now += 100_000_000L
        assertEquals(100L, core.playback.state.value.positionMs)
        core.playback.toggle()
        assertEquals(100L, core.playback.state.value.positionMs)
        core.playback.seekTo(Long.MAX_VALUE)
        assertEquals(
            core.playback.state.value.durationMs,
            core.playback.state.value.positionMs,
        )
    }
}
