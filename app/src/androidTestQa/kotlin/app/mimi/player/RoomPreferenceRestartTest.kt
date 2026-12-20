package app.mimi.player

import android.content.Intent
import android.os.Process
import androidx.test.platform.app.InstrumentationRegistry
import app.mimi.player.core.LibraryStyle
import app.mimi.player.core.Space
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Run three separate instrumentation invocations, with am force-stop between phases. */
class RoomPreferenceRestartTest {
    @Test fun roomViews() = runBlocking {
        val phase = InstrumentationRegistry.getArguments().getString("mimiViewPhase")?.toIntOrNull()
        assumeTrue(phase != null && phase in 1..3 && Process.myUid() >= 100_000)
        val runner = InstrumentationRegistry.getInstrumentation()
        val activity = runner.startActivitySync(Intent(runner.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val core = activity.mimiCore
        suspend fun unlock() {
            val options = core.hidden.prepare()
            if (options.configured) core.hidden.unlockPin("046281") else core.hidden.setupPin("046281","046281")
            withTimeout(45000) { core.library.state.first { it.loaded && it.space == Space.HIDDEN } }
        }
        try {
            withTimeout(45000) { core.library.state.first { it.loaded && it.space == Space.PUBLIC } }
            val prefs = core.settings.preferences
            when (phase) {
                1 -> {
                    core.settings.setLibraryStyle(LibraryStyle.CLASSIC)
                    core.settings.setPublicFieldVisible(false)
                    assertEquals(LibraryStyle.CLASSIC, prefs.value.libraryStyle)
                    assertEquals(false, prefs.value.publicFieldVisible)
                    unlock()
                    core.settings.setLibraryStyle(LibraryStyle.FIELD)
                    assertEquals(LibraryStyle.FIELD, prefs.value.libraryStyle)
                }
                2 -> {
                    assertEquals(LibraryStyle.CLASSIC, prefs.value.libraryStyle)
                    assertEquals(false, prefs.value.publicFieldVisible)
                    unlock()
                    assertEquals(LibraryStyle.FIELD, prefs.value.libraryStyle)
                    core.settings.setLibraryStyle(LibraryStyle.CLASSIC)
                    core.hidden.lock()
                    withTimeout(45000) { core.library.state.first { it.loaded && it.space == Space.PUBLIC } }
                    core.settings.setLibraryStyle(LibraryStyle.FIELD)
                    core.settings.setPublicFieldVisible(true)
                    assertEquals(LibraryStyle.FIELD, prefs.value.libraryStyle)
                    assertEquals(true, prefs.value.publicFieldVisible)
                }
                3 -> {
                    assertEquals(LibraryStyle.FIELD, prefs.value.libraryStyle)
                    assertEquals(true, prefs.value.publicFieldVisible)
                    unlock()
                    assertEquals(LibraryStyle.CLASSIC, prefs.value.libraryStyle)
                }
                else -> error("Unexpected room preference test phase")
            }
        } finally {
            if (core.hidden.privacy.value.space == Space.HIDDEN) core.hidden.lock()
            runner.runOnMainSync { activity.finish() }
        }
    }
}
