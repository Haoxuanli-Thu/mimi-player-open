package app.mimi.player.core

import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class PreferenceDeliveryTest {
    @Test fun slowReadCannotUndoAnAcknowledgedRoomView() = runBlocking {
        val reading = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val initial = Preferences(libraryStyle = LibraryStyle.FIELD, publicFieldVisible = true)
        val host = Proxy.newProxyInstance(JavaCoreHost::class.java.classLoader, arrayOf(JavaCoreHost::class.java)) { _, method, _ ->
            when (method.name) {
                "readLibrary" -> LibrarySnapshot(loaded = true)
                "readPreferences" -> {
                    reading.countDown()
                    check(resume.await(5, TimeUnit.SECONDS))
                    initial.copy(captionSize = 42)
                }
                else -> error(method.name)
            }
        } as JavaCoreHost
        val core = NativeMimiCore(host)
        try {
            core.refreshLibrary(0)
            assertTrue(reading.await(5, TimeUnit.SECONDS))
            core.confirmPreferences(0, initial.copy(libraryStyle = LibraryStyle.CLASSIC, publicFieldVisible = false))
            resume.countDown()
            val settled = withTimeout(5000) { core.settings.preferences.first { it.captionSize == 42 } }
            assertEquals(LibraryStyle.CLASSIC, settled.libraryStyle)
            assertFalse(settled.publicFieldVisible)
        } finally {
            resume.countDown()
            core.close()
        }
    }
}
