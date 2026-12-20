package app.mimi.player.ui.catalog

import app.mimi.player.core.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WorkEditsTest {
    private fun facet(values: Map<String, String>, assigned: List<String> = emptyList()) =
        FacetDraft(FacetIndex(ClassificationFacet("topic", "主题", values), assigned, naturalOrder()))

    @Test fun limitsAnInsertionWithoutDroppingTheSuffixOrSplittingAnEmoji() {
        assertEquals("abcd", limitedInput("abcd", "ab123cd", 4))
        assertEquals("ab1cd", limitedInput("abcd", "ab123cd", 5))
        assertEquals("abcd", limitedInput("abcd", "ab🎧cd", 5))
        assertEquals("ab🎧cd", limitedInput("abcd", "ab🎧xyzcd", 6))
    }

    @Test fun tagsKeepOrderAndCaseForTheBackend() {
        assertEquals(listOf("A", "B", "a", "A"), splitCatalogTags(" A， B\r\n  a,, A，\n"))
        assertTrue(splitCatalogTags(" ，, \n").isEmpty())
    }

    @Test fun editsUseCanonicalValuesAndOnlySendDeltas() {
        val start = facet(mapOf("1" to "ABC", "2" to "海浪"), listOf("2", "unknown"))
        val draft = start.remove("2").search(" ａｂＣ ").add().search(" 新建 ").add()
        assertFalse(draft.search("abc").canAdd)
        assertEquals(listOf(
            ClassificationEdit("topic", "2", "海浪", false),
            ClassificationEdit("topic", "1", "ABC", true),
            ClassificationEdit("topic", "", "新建", true),
        ), draft.changes())
        assertTrue(draft.remove("1").remove("new:新建").select("2").changes().isEmpty())
        assertEquals("新建", draft.remove("new:新建").search("新").suggestions().single().label)
    }

    @Test fun suggestionsHaveAMoreSentinelAndFilterAllTerms() {
        val start = facet((1..36).associate { it.toString() to "测试 Tag $it" }, listOf("1"))
        assertEquals(13, start.suggestions().size)
        assertEquals(35, start.copy(limit = 36).suggestions().size)
        assertEquals("23", start.search("tag　２３").suggestions().single().key)
    }

    @Test fun batchLimitIsInclusive() {
        val values = (1..65).associate { it.toString() to it.toString() }
        val draft = facet(values).copy(selected = values.keys)
        assertEquals(64, classificationEdits(listOf(draft.remove("1"))).size)
        assertThrows(IllegalArgumentException::class.java) { classificationEdits(listOf(draft)) }
    }

    @Test fun permissionsAndPendingCountsAreDifferentTypes() {
        val state = BackendModels.classification(JSONObject("""{"editable":{"w":true,"x":false},"pending":{"w":3,"x":0},
            "rejected":{"w":"invalid_tag"}}"""))
        assertEquals(setOf("w"), state.editable)
        assertEquals(setOf("w"), state.pending)
        assertEquals("有标签未同步", state.status("w"))
        assertEquals("待同步", state.copy(rejected = emptyMap()).status("w"))
        assertEquals("", state.status("x"))
    }

    @Test fun cueDetailsKeepSegmentTimesAndCachedBits() {
        val t = BackendModels.track(JSONObject("""{"id":"t","title":"曲目","sourceName":"disc.flac",
            "cueSource":"disc.cue","clipStart":61000,"clipEnd":3662000,"converted":true,
            "audioInfo":{"duration":5000000,"channels":2,"bits":24,"codec":"FLAC","title":"碟片"}}"""))
        val rows = trackRows(t, t.audioInfo, false).toMap()
        assertEquals("disc.flac", rows["文件"])
        assertEquals("—", rows["时长"])
        assertEquals("01:01 — 1:01:02", rows["分轨"])
        assertEquals("24 bit", rows["位深"])
        assertEquals("双声道", rows["声道"])
        assertTrue(t.converted)
    }
}
