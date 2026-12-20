package app.mimi.player.core

import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class NativeClassificationTest {
    @Test fun unchangedManifestCanBeRepublishedAfterUnlockAndOldRepliesAreDiscarded() = runBlocking {
        val host = Proxy.newProxyInstance(
            JavaCoreHost::class.java.classLoader,
            arrayOf(JavaCoreHost::class.java),
        ) { _, method, _ ->
            check(method.name == "readLibrary")
            LibrarySnapshot(loaded = true)
        } as JavaCoreHost
        val core = NativeMimiCore(host)
        val manifest = JSONObject("""{"works":{"local":{"topic":["rain"]}}}""")
        val expected = mapOf("local" to mapOf("topic" to listOf("rain")))
        suspend fun flushEvents() {
            // snapshot() runs on the same single worker as event decoding.
            withTimeout(5_000) { core.library.snapshot() }
        }
        try {
            core.backendReady()
            core.changeScope(true, 1, "hidden")
            core.event("classification", manifest, 1)
            flushEvents()
            assertEquals(expected, core.library.classification.value.byWork)

            core.changeScope(false, 2, "public")
            core.event("classification", manifest, 1)
            flushEvents()
            assertEquals(Classification(), core.library.classification.value)

            core.changeScope(true, 3, "hidden")
            core.event("classification", manifest, 3)
            core.event("classification", JSONObject(), 1)
            flushEvents()
            assertEquals(expected, core.library.classification.value.byWork)
        } finally {
            core.close()
        }
    }
}
