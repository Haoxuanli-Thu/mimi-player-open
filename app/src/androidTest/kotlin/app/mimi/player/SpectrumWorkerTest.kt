package app.mimi.player

import android.os.Handler
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SpectrumWorkerTest {
    @Test fun revokedSessionDropsPendingFramesAndSettlesAfterOffMainRelease() {
        val main = Handler(Looper.getMainLooper())
        val started = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val stopped = CountDownLatch(1)
        val settled = CountDownLatch(2)
        val delivered = AtomicBoolean()
        val correctThread = AtomicBoolean(true)
        val mounted = AtomicBoolean(true)
        val worker = SpectrumWorker(main) {
            object : SpectrumWorker.Capture {
                override fun start(listener: SpectrumTap.Listener): Boolean {
                    correctThread.set(Looper.myLooper() != main.looper)
                    started.countDown()
                    resume.await(5, TimeUnit.SECONDS)
                    listener.frame(intArrayOf(42))
                    return true
                }
                override fun stop() {
                    if (Looper.myLooper() == main.looper) correctThread.set(false)
                    stopped.countDown()
                }
            }
        }
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        try {
            instrumentation.runOnMainSync {
                worker.select(42, { delivered.set(true) }) {
                    mounted.set(it)
                    settled.countDown()
                }
            }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            instrumentation.runOnMainSync { worker.select(0, null) { settled.countDown() } }
            resume.countDown()
            assertTrue(settled.await(5, TimeUnit.SECONDS))
            assertEquals(0L, stopped.count)
            assertTrue(correctThread.get())
            assertFalse(mounted.get())
            assertFalse(delivered.get())
        } finally {
            resume.countDown()
            instrumentation.runOnMainSync { worker.close() }
        }
    }
}
