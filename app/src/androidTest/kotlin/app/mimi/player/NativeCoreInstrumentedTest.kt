package app.mimi.player

import android.content.Intent
import android.os.StrictMode
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.mimi.player.core.*
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NativeCoreInstrumentedTest {
    @Test
    fun nativeLockRevokesArtworkAndWaitsForCommittedPublicFrame() = runBlocking {
        assumeTrue(
            InstrumentationRegistry.getArguments().getString("mimiSyntheticPrivacy") == "true"
        )
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val activity =
            instrumentation.startActivitySync(
                Intent(instrumentation.targetContext, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ) as MainActivity
        val core = activity.mimiCore
        fun secure(): Boolean {
            var result = false
            instrumentation.runOnMainSync {
                result =
                    activity.window.attributes.flags and
                        android.view.WindowManager.LayoutParams.FLAG_SECURE != 0
            }
            return result
        }
        try {
            val lib =
                withTimeout(30000) {
                    core.library.state.first {
                        it.loaded && it.works.any { w -> w.kind == Kind.AMBIENT }
                    }
                }
            val oldArt = core.library.artwork(lib.works.first { it.kind == Kind.AMBIENT }.id)
            // Hold the shell acknowledgment ourselves to test both sides of the epoch check.
            withTimeout(15000) {
                while (true) {
                    var installed = false
                    instrumentation.runOnMainSync {
                        installed =
                            activity
                                .findViewById<android.view.ViewGroup>(android.R.id.content)
                                .childCount > 0
                    }
                    if (installed) break
                    delay(40)
                }
            }
            instrumentation.runOnMainSync {
                activity.setContentView(android.widget.FrameLayout(activity))
            }
            val status = core.hidden.prepare()
            val fixturePin = "046281"
            if (status.configured) core.hidden.unlockPin(fixturePin)
            else core.hidden.setupPin(fixturePin, fixturePin)
            val privateState =
                withTimeout(5000) { core.hidden.privacy.first { it.space == Space.HIDDEN } }
            assertTrue(secure())
            if (oldArt != null) assertNull(core.library.readArtwork(oldArt))
            core.subtitles.readConfig()
            core.hidden.lock()
            val publicState =
                withTimeout(5000) {
                    core.hidden.privacy.first {
                        it.space == Space.PUBLIC && it.epoch > privateState.epoch
                    }
                }
            assertTrue("Native cover must hold the secure flag until acknowledgment", secure())
            instrumentation.runOnMainSync { activity.acknowledgePublicFrame(privateState.epoch) }
            assertTrue(secure())
            instrumentation.runOnMainSync { activity.acknowledgePublicFrame(publicState.epoch) }
            withTimeout(10000) { while (secure()) delay(40) }
            assertTrue(core.subtitles.jobs.value.isEmpty())
            assertNull(core.subtitles.captions.value)
            assertTrue(core.library.state.value.works.none { it.kind == Kind.ASMR })
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    @Test
    fun publicStorePlaybackAndPreferencesOnJavaBackend() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val activity =
            instrumentation.startActivitySync(
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ) as MainActivity
        val core = activity.mimiCore
        suspend fun <T> observed(label: String, millis: Long, block: suspend () -> T): T {
            try {
                return withTimeout(millis) { block() }
            } catch (failure: kotlinx.coroutines.TimeoutCancellationException) {
                throw AssertionError(
                    "Timeout waiting for " +
                        label +
                        "; player=" +
                        core.playback.state.value +
                        "; theme=" +
                        core.settings.preferences.value.theme +
                        "; library revision=" +
                        core.library.state.value.revision,
                    failure,
                )
            }
        }
        val violations = ConcurrentLinkedQueue<Throwable>()
        val audit = Executors.newSingleThreadExecutor()
        lateinit var previousPolicy: StrictMode.ThreadPolicy
        try {
            val library =
                withTimeout(30000) {
                    core.library.state.first { s ->
                        s.loaded &&
                            s.works.any { it.kind == Kind.AMBIENT && it.tracks.isNotEmpty() }
                    }
                }
            val album = library.works.first { it.kind == Kind.AMBIENT && it.tracks.isNotEmpty() }
            val track = album.tracks.first()
            val preferences = core.settings.preferences.value
            withTimeout(25000) { while (PlaybackService.instance == null) delay(50) }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                previousPolicy = StrictMode.getThreadPolicy()
                StrictMode.setThreadPolicy(
                    StrictMode.ThreadPolicy.Builder(previousPolicy)
                        .detectDiskReads()
                        .detectDiskWrites()
                        .penaltyListener(audit) { violations.add(it) }
                        .build()
                )
                CoreTrace.attest()
            }
            try {
                val alternateStyle = if (preferences.libraryStyle == LibraryStyle.FIELD) LibraryStyle.CLASSIC else LibraryStyle.FIELD
                core.settings.setLibraryStyle(alternateStyle)
                assertEquals(alternateStyle, core.settings.preferences.value.libraryStyle)
                core.settings.setPublicFieldVisible(!preferences.publicFieldVisible)
                assertEquals(!preferences.publicFieldVisible, core.settings.preferences.value.publicFieldVisible)
                core.settings.setLibraryStyle(preferences.libraryStyle)
                core.settings.setPublicFieldVisible(preferences.publicFieldVisible)
                assertEquals(!album.favorite, core.library.favorite(album.id))
                observed("favorite", 5000) {
                    core.library.state.first {
                        it.works.first { w -> w.id == album.id }.favorite != album.favorite
                    }
                }
                assertEquals(album.favorite, core.library.favorite(album.id))
                observed("typed favorite restored", 5000) {
                    core.library.state.first { it.work(album.id)?.favorite == album.favorite }
                }
                val theme = if (preferences.theme == Theme.DARK) Theme.LIGHT else Theme.DARK
                core.settings.setTheme(theme)
                observed("theme", 5000) { core.settings.preferences.first { it.theme == theme } }
                instrumentation.runOnMainSync {
                    val decor = activity.window.decorView
                    val bars =
                        androidx.core.view.WindowCompat.getInsetsController(activity.window, decor)
                    assertEquals(theme == Theme.LIGHT, bars.isAppearanceLightStatusBars)
                    assertEquals(theme == Theme.LIGHT, bars.isAppearanceLightNavigationBars)
                    val expected =
                        activity.getColor(
                            if (theme == Theme.DARK) R.color.mimi_night_paper
                            else R.color.mimi_day_paper
                        )
                    assertEquals(
                        expected,
                        (decor.background as android.graphics.drawable.ColorDrawable).color,
                    )
                }
                core.settings.setTheme(preferences.theme)
                core.playback.play(album.id, track.id)
                val sample =
                    withTimeout(20000) {
                        core.playback.state.first {
                            it.workId == album.id && it.trackId == track.id && it.playing
                        }
                    }
                assertTrue(sample.sampledAtElapsedNanos > 0)
                core.playback.seekTo(1500)
                observed("seek", 5000) { core.playback.state.first { it.positionMs >= 1200 } }
                core.playback.toggle()
                observed("pause", 5000) { core.playback.state.first { it.paused } }
                assertEquals(Space.PUBLIC, core.library.snapshot().space)
                val authFailure = runCatching { core.subtitles.readConfig() }.exceptionOrNull()
                assertNotNull("Public UI must not read private AI configuration", authFailure)
                instrumentation.waitForIdleSync()
            } finally {
                instrumentation.runOnMainSync { StrictMode.setThreadPolicy(previousPolicy) }
            }
            audit.submit {}.get()
            violations.forEach { Log.w("MimiCoreAudit", "Main looper disk access", it) }
            assertTrue(
                "Main looper disk violations: " +
                    violations.joinToString { it.stackTrace.take(8).joinToString() },
                violations.isEmpty(),
            )
        } finally {
            audit.shutdown()
            instrumentation.runOnMainSync { activity.finish() }
        }
    }
}
