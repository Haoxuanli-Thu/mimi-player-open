package app.mimi.player.core

import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class NativeRequestScopeTest {
    @Test fun lateReplyCannotCompleteARequestFromTheNextRoom() = runBlocking {
        val submitted = Channel<Pair<Int, Long>>(Channel.UNLIMITED)
        val host = Proxy.newProxyInstance(
            JavaCoreHost::class.java.classLoader,
            arrayOf(JavaCoreHost::class.java),
        ) { _, method, args ->
            check(method.name == "submit")
            submitted.trySend((args[2] as Int) to (args[3] as Long)).getOrThrow()
            null
        } as JavaCoreHost
        val core = NativeMimiCore(host)
        try {
            core.backendReady()
            withTimeout(5_000) {
                val publicRequest = async { core.playback.toggle() }
                val (oldId, oldEpoch) = submitted.receive()
                assertEquals(0L, oldEpoch)
                core.changeScope(true, 1, "hidden")
                publicRequest.join()
                assertTrue(publicRequest.isCancelled)

                val hidden = async { core.playback.toggle() }
                val (id, epoch) = submitted.receive()
                assertEquals(1L, epoch)
                assertNotEquals(oldId, id)
                core.resolve(oldId, null, "stale reply")
                core.resolve(id, true, "")
                hidden.await()
            }
        } finally {
            core.close()
        }
    }

    @Test fun commandWaitingForColdBackendKeepsItsOriginalRoom() = runBlocking {
        val submissions = AtomicInteger()
        val host = Proxy.newProxyInstance(
            JavaCoreHost::class.java.classLoader,
            arrayOf(JavaCoreHost::class.java),
        ) { _, method, _ ->
            if (method.name == "submit") submissions.incrementAndGet()
            throw AssertionError("Unexpected host call: " + method.name)
        } as JavaCoreHost
        val core = NativeMimiCore(host)
        try {
            val pending = async(start = CoroutineStart.UNDISPATCHED) { core.playback.toggle() }
            // A real command must start the cold backend even before a shelf can be drawn.
            assertTrue(core.awaitBackendDemand())
            core.changeScope(true, 1, "hidden")
            core.backendReady()
            assertTrue(withTimeout(5000) { runCatching { pending.await() }.exceptionOrNull() } is CancellationException)
            assertEquals(0, submissions.get())
        } finally {
            core.close()
        }
    }
}
