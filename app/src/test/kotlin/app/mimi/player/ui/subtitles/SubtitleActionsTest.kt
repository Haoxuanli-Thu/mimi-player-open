package app.mimi.player.ui.subtitles

import app.mimi.player.core.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

internal val defaultConfig = AiConfig(
    sttModel = "openai/whisper-large-v3",
    translationModel = "tencent/hy-mt2-30b-a3b",
    maxCost = 3.0,
)
internal val original = SubtitleSource("sub", "intro.ja.vtt", "vtt", "ja")
internal val track = Track("t", "QA Track 1", 91000, subtitles = listOf(original))
internal val work = Work("w", "QA Album 25", Kind.ASMR, tracks = listOf(track, Track("u", "QA Track 2", 30000)))

internal fun subtitleFixture(key: Boolean = false) = FakeMimiCore(listOf(work), nowNanos = { 0L }).also {
    runBlocking {
        it.hidden.prepare(emptySet())
        it.hidden.setupPin("123456", "123456", false)
        it.subtitles.saveConfig(defaultConfig.patch("3", if (key) "synthetic" else ""))
    }
}

class SubtitleActionsTest {
    @Test fun generationChecksChineseNamesAndOriginalSource() {
        val sub = original.copy(language = "", title = "INTRO.CHS.VTT")
        val tracks = listOf(track, track.copy(subtitles = listOf(sub)), track.copy(subtitles = listOf(original.copy(language = "zh"))))
        val all = Generation(work.copy(tracks = tracks), track, true)
        assertEquals(1, all.missingCount())
        assertEquals("auto", all.mode)
        assertFalse(all.canTranslate)
        assertEquals("translate", Generation(work, track, false).mode)
        for (source in listOf(sub, original.copy(language = "bilingual"), original.copy(generated = true))) {
            assertEquals("recognize", Generation(work, track.copy(subtitles = listOf(source)), false).mode)
        }
    }

    @Test fun existingJobRequiresScopeAndMatchingGeneratedSource() {
        val done = Job("saved", "w", "t", "done", 1.0, config = defaultConfig)
        val pending = done.copy(id = "paused", status = "paused")
        val linked = track.copy(subtitles = listOf(original.copy(generated = true, jobId = "saved")))
        val generation = Generation(work, linked, false)
        assertNull(Generation(work, track, false).existing(listOf(done), defaultConfig))
        assertEquals(done, generation.existing(listOf(done), defaultConfig))
        assertNull(generation.existing(listOf(done), defaultConfig.copy(glossary = "changed")))
        assertNull(generation.existing(listOf(done), defaultConfig.copy(language = "en")))
        assertNull(generation.existing(listOf(pending.copy(status = "cancelled"), pending.copy(trackId = "u"), pending.copy(workId = "other")), defaultConfig))
        assertEquals(pending, generation.existing(listOf(done, pending), defaultConfig))
        assertNull(generation.copy(whole = true).existing(listOf(pending), defaultConfig))
    }

    @Test fun snapshotProjectionKeepsDraftAndJobIdentity() {
        val job = BackendModels.jobs(JSONObject("""{"jobs":[{"id":"s","projectId":"p","trackId":"t","cost":0.1,
            "completed":3,"total":4,"stage":"saving","canResegment":true,"projectName":"name","cueCount":41,
            "sidecars":["vtt"],"message":"working","config":{"language":"ko"}}]}""")).single()
        assertEquals(.75, job.progress, 0.0)
        assertEquals("name", job.projectName)
        assertTrue(job.canResegment && job.hasSidecars)
        assertEquals("working", job.message)
        assertEquals("ko", job.config?.language)
        assertEquals(41, job.cueCount)
        val source = BackendModels.track(JSONObject("""{"subtitles":[{"jobId":"s","generated":true}]}""")).subtitles.single()
        assertTrue(source.generated)
        assertEquals(job.id, source.jobId)
    }

    @Test fun connectionCheckOnlyPersistsKeyAndSettingsPreserveSelections() = runBlocking {
        val core = subtitleFixture().subtitles
        var saved: AiConfig? = null
        core.checkConnection("synthetic") { saved = it }
        assertEquals(defaultConfig.copy(hasKey = true), saved)
        core.checkConnection("") { fail("must not resave existing key") }
        val next = ModelField.Fallback.set(defaultConfig, "custom/model").copy(
            output = SubtitleFormat.LRC, language = "ja", bilingual = true, glossary = "花 = 花",
        )
        assertEquals(next.copy(hasKey = true, maxCost = .1), core.saveConfig(next.patch("0.1", "")))
        assertEquals("SettingsPatch", next.patch("2", "secret").toString())
        assertTrue(modelPattern.matches("provider/custom:v1.2"))
        assertFalse(modelPattern.matches("invalid"))
        assertFalse(modelPattern.matches("provider/with space"))
        assertTrue(runCatching { next.patch("NaN", "") }.isFailure)
    }

    @Test fun searchIncludesOriginalLimitsResultsAndHonorsSignedDelay() = runBlocking {
        val cues = List(201) { Cue(it.toString(), it * 1000L, it * 1000L + 800, "你好", "Hello") }
        assertTrue(searchCues(cues, " ").isEmpty())
        assertEquals(cues.take(150), searchCues(cues, "  heLLo "))
        assertEquals(cues.take(150), searchCues(cues, "你好"))
        val transport = subtitleFixture().playback
        transport.seekCaption(work.id, track.copy(subtitleDelaySeconds = -.5), cues.first())
        assertEquals(0L, transport.state.value.positionMs)
        assertEquals(track.id, transport.state.value.trackId)
        transport.seekCaption(work.id, track.copy(subtitleDelaySeconds = .5), cues[2])
        assertEquals(2500L, transport.state.value.positionMs)
    }

    @Test fun exportFormatsMatchTheFourBackendWireNames() {
        assertEquals(listOf("vtt", "lrc", "bilingual", "original"), exportFormats.keys.map { it.wire() })
    }
}
