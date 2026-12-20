package app.mimi.player

import android.content.Context
import android.content.ContextWrapper
import android.os.Looper
import app.mimi.player.core.Classification
import app.mimi.player.core.NativeMimiCore
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ClassificationUnlockTest {
    @get:Rule val files = TemporaryFolder()

    @Test fun firstLibraryPublicationRestoresEditableTagsOnEveryUnlockWithoutRemoteChanges() {
        val origin = "1".repeat(24)
        val remoteId = "a".repeat(24)
        val directory = files.newFolder("classification")
        val context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun getFilesDir() = directory
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int) =
                super.getSharedPreferences("unlock-test-$name", mode)
        }
        File(directory, "library.json").writeText(
            """{"projects":[{"id":"local","name":"雨夜","kind":"asmr","remoteOrigin":"$origin",
                "remoteId":"$remoteId","tracks":[]}],"themeVersion":19,"captionScaleVersion":2}"""
        )
        val store = LibraryStore(context) { 2 }
        val access = HiddenAccess(store)
        RemoteClassification(directory).replace(
            JSONObject("""{"schema":1,"origin":"$origin","facets":[
                {"id":"topic","label":"题材","values":{"rain":"雨声"}}],
                "works":{"$remoteId":{"topic":["rain"]}}}"""),
            origin, "fixture",
        )
        context.getSharedPreferences("remote-library", Context.MODE_PRIVATE).edit().putString("origin", origin).commit()
        // Attach only the catalog dependencies. Avoid onCreate, playback and real connections.
        val remote = RemoteLibrary::class.java.getDeclaredConstructor(Context::class.java)
            .apply { isAccessible = true }.newInstance(context)
        val activity = Robolectric.buildActivity(MainActivity::class.java).get()
        val host = generateSequence<Class<*>>(activity.javaClass) { it.superclass }
            .first { owner -> owner.declaredMethods.any { it.name == "sendLibrary" } }
        fun field(name: String) = host.getDeclaredField(name).apply { isAccessible = true }
        val core = activity.mimiCore as NativeMimiCore
        val io = field("io").get(activity) as ExecutorService
        try {
            field("store").set(activity, store)
            field("access").set(activity, access)
            field("remote").set(activity, remote)
            core.backendReady()
            remote.classificationWorker.submit(Runnable {}).get(5, TimeUnit.SECONDS)
            val publish = host.getDeclaredMethod("sendLibrary").apply { isAccessible = true }
            repeat(2) {
                core.changeScope(true, access.changeScope(true).epoch, "hidden")
                assertEquals(Classification(), core.library.classification.value)
                publish.invoke(activity)
                // Drain publication, the host's ticket check, and then the single facade worker.
                io.submit(Runnable {}).get(5, TimeUnit.SECONDS)
                shadowOf(Looper.getMainLooper()).idle()
                runBlocking { withTimeout(5000) { core.library.snapshot() } }
                val state = core.library.classification.value
                assertEquals(setOf("local"), state.editable)
                assertEquals(listOf("rain"), state.byWork["local"]?.get("topic"))
                assertEquals("雨声", state.facets.first { it.id == "topic" }.values["rain"])
                core.changeScope(false, access.changeScope(false).epoch, "public")
                assertEquals(Classification(), core.library.classification.value)
            }
        } finally {
            core.close()
            io.shutdownNow()
            remote.classificationWorker.shutdownNow()
            remote.worker.shutdownNow()
        }
    }
}
