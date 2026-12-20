package app.mimi.player.ui.subtitles

import app.mimi.player.core.*
import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Verify the real Kotlin facade with synthetic Java replies. No network, picker or job service. */
class SubtitleCommandsTest {
    private val requests = mutableListOf<Pair<String, JSONObject>>()
    private lateinit var native: NativeMimiCore

    private fun runCommands(block: suspend SubtitlesCore.() -> Unit) {
        val host = Proxy.newProxyInstance(
            JavaCoreHost::class.java.classLoader,
            arrayOf(JavaCoreHost::class.java),
        ) { _, method, args ->
            check(method.name == "submit")
            val action = args[0] as String
            val params = args[1] as JSONObject
            assertEquals(1L, args[3])
            requests.add(action to params)
            val response = when (action) {
                "ai-draft" -> JSONArray("""[{"start":1.125,"end":3.25,"text":"译文","original":"original"}]""")
                "ai-config-save" -> JSONObject("""{"hasKey":true}""")
                "ai-check" -> JSONObject("""{"connected":true}""")
                else -> JSONObject()
            }
            native.resolve(args[2] as Int, response, null)
            null
        } as JavaCoreHost
        native = NativeMimiCore(host)
        try {
            native.changeScope(true, 1L, "hidden")
            native.backendReady()
            runBlocking { native.subtitles.block() }
        } finally {
            native.close()
        }
    }

    @Test fun singleTrackAndWholeWorkRequestTheSelectedScope() = runCommands {
        val single = Generation(work, track, false)
        single.start(this, single.mode)
        single.start(this, "recognize")
        val project = Generation(work, track, true)
        project.start(this, project.mode)
        assertEquals(listOf("translate", "recognize", "auto"), requests.map { it.second.getString("mode") })
        assertEquals(listOf(false, false, true), requests.map { it.second.getBoolean("project") })
        requests.forEach { (action, params) ->
            assertEquals("ai-start", action)
            assertEquals("w", params.getString("projectId"))
            assertEquals("t", params.getString("trackId"))
        }
    }

    @Test fun pauseResumeResegmentDeleteAndBulkControls() = runCommands {
        listOf(JobCommand.PAUSE, JobCommand.RESUME, JobCommand.RESEGMENT, JobCommand.DELETE).forEach {
            control("job", it)
        }
        controlAll(JobCommand.PAUSE)
        controlAll(JobCommand.RESUME)
        assertEquals(listOf("pause", "resume", "resegment", "remove", "pause", "resume"),
            requests.map { it.second.getString("command") })
        assertTrue(requests.take(4).all { it.first == "ai-control" && it.second.getString("jobId") == "job" })
        assertTrue(requests.takeLast(2).all { it.first == "ai-control-all" && !it.second.has("jobId") })
    }

    @Test fun editTranslationPreservesTimelineAndOriginal() = runCommands {
        val cue = draft("job").single()
        assertEquals(1125L, cue.startMs)
        saveDraft("job", listOf(cue.copy(text = "新译文")))
        val sent = requests.last()
        assertEquals("ai-save-draft", sent.first)
        assertEquals("job", sent.second.getString("jobId"))
        val saved = sent.second.getJSONArray("cues").getJSONObject(0)
        assertEquals(1.125, saved.getDouble("start"), 0.0)
        assertEquals(3.25, saved.getDouble("end"), 0.0)
        assertEquals("original", saved.getString("original"))
        assertEquals("新译文", saved.getString("text"))
    }

    @Test fun exportsUseAuthenticatedPickerOnly() = runCommands {
        exportFormats.keys.forEach { export("job", it) }
        assertTrue(requests.all { it.first == "ai-export" && it.second.getString("jobId") == "job" })
        assertEquals(listOf("vtt", "lrc", "bilingual", "original"), requests.map { it.second.getString("format") })
    }

    @Test fun checkConnectionSavesOnlyKeyBeforeTestingIt() = runCommands {
        checkConnection("synthetic") { assertTrue(it.hasKey) }
        assertEquals(listOf("ai-config-save", "ai-check"), requests.map { it.first })
        assertFalse(requests.first().second.has("sttModel"))
        assertEquals("synthetic", requests.first().second.getString("apiKey"))
        assertEquals(0, requests.last().second.length())
    }
}
