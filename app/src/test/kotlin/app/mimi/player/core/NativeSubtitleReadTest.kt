package app.mimi.player.core

import app.mimi.player.SubtitleCodec
import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Synthetic hidden catalogue, production facade and codec, no device or network. */
class NativeSubtitleReadTest {
    private val external = SubtitleSource("sidecar", "track.lrc", "lrc", "ja")
    private val folder = SubtitleSource("directory", "字幕/track.ass", "ass", "zh")
    private val generated = SubtitleSource("job", "track.bilingual.vtt", "vtt", "bilingual")
    private val files = mapOf(
        "sidecar" to "[00:01.25]external",
        "directory" to "[Events]\nFormat: Start, End, Text\nDialogue: 0:00:01.25,0:00:02.50,directory",
        "srt" to "1\n00:00:01,250 --> 00:00:02,500\nsrt",
        "vtt" to "WEBVTT\n\n00:00:01.250 --> 00:00:02.500\nvtt",
    )
    private val sources = listOf(external, folder, generated,
        SubtitleSource("srt", "track.srt", "srt", ""), SubtitleSource("vtt", "track.vtt", "vtt", ""))
    private val requests = mutableListOf<String>()

    private fun read(selected: String): Captions {
        val track = Track("track", "Track", subtitles = sources, selectedSubtitle = selected)
        val work = Work("work", "Work", Kind.ASMR, tracks = listOf(track))
        lateinit var core: NativeMimiCore
        val host = Proxy.newProxyInstance(
            JavaCoreHost::class.java.classLoader, arrayOf(JavaCoreHost::class.java),
        ) { _, method, args ->
            when (method.name) {
                "readLibrary" -> LibrarySnapshot(listOf(work), Space.HIDDEN, 1L, loaded = true)
                "submit" -> {
                    assertEquals("subtitles", args[0])
                    val params = args[1] as JSONObject
                    assertEquals(work.id, params.getString("projectId"))
                    assertEquals(track.id, params.getString("trackId"))
                    val id = params.getString("selected")
                    requests.add(id)
                    val source = sources.find { it.id == id }
                    // LibraryStore requires a real id and always serializes file cues as VTT.
                    val payload = when (source) {
                        null -> null
                        generated -> JSONObject().put("cues", JSONArray(
                            """[{"start":1.25,"end":2.5,"text":"译文","original":"original"}]""",
                        ))
                        else -> JSONObject().put("content",
                            SubtitleCodec.vtt(SubtitleCodec.parse(files.getValue(id), source.format), false))
                    }
                    core.resolve(args[2] as Int, payload, if (payload == null) "操作失败，请重试" else null)
                    null
                }
                else -> error(method.name)
            }
        } as JavaCoreHost
        core = NativeMimiCore(host)
        try {
            core.changeScope(true, 1L, "hidden")
            core.backendReady()
            return runBlocking {
                core.library.snapshot()
                core.subtitles.read(work.id, track.id, selected)
            }
        } finally {
            core.close()
        }
    }

    @Test fun unsetIdReadsFirstExternalFile() {
        val captions = read("")
        assertEquals(listOf("sidecar"), requests)
        assertEquals("sidecar", captions.sourceId)
        assertEquals("external", captions.cues.single().text)
    }

    @Test fun stalePreferenceFallsBackToFirstFile() {
        assertEquals("sidecar", read("removed").sourceId)
    }

    @Test fun normalizedLrcKeepsItsTimestamp() {
        assertEquals(1250L, read("sidecar").cues.single().startMs)
    }

    @Test fun selectedWorkDirectoryAssKeepsItsTimeline() {
        val cue = read("directory").cues.single()
        assertEquals("directory", cue.text)
        assertEquals(1250L, cue.startMs)
        assertEquals(2500L, cue.endMs)
    }

    @Test fun srtAndVttRemainReadable() {
        for (id in listOf("srt", "vtt")) assertEquals(id, read(id).cues.single().text)
    }

    @Test fun generatedBilingualPayloadRetainsBothLines() {
        assertEquals(Cue("0", 1250, 2500, "译文", "original"), read("job").cues.single())
    }

    @Test fun disabledAndEmbeddedAreNotFileIds() {
        for (id in listOf("off", "embedded")) assertTrue(read(id).cues.isEmpty())
        assertTrue(requests.isEmpty())
    }
}
