package app.mimi.player.ui.public

import app.mimi.player.core.Catalog
import app.mimi.player.core.Classification
import app.mimi.player.core.ClassificationFacet
import app.mimi.player.core.Kind
import app.mimi.player.core.Track
import app.mimi.player.core.Work
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class HiddenFiltersTest {
    private val topic = ClassificationFacet("topic", "内容标签", mapOf("a" to "A", "b" to "B", "c" to "C"), true)
    private val cv = ClassificationFacet("cv", "CV", mapOf("x" to "X"))
    private val classification = Classification(listOf(topic, cv), mapOf(
        "ab" to mapOf("topic" to listOf("a", "b"), "cv" to listOf("x")),
        "a" to mapOf("topic" to listOf("a"), "cv" to listOf("x")),
        "b" to mapOf("topic" to listOf("b")),
        "c" to mapOf("topic" to listOf("c")),
    ), true)
    private val works = listOf("ab", "a", "b", "c", "empty").map {
        Work(it, it, Kind.ASMR, favorite = 'a' in it,
            catalog = Catalog(tags = when (it) {
                "ab" -> listOf("Ａ", "B")
                "a" -> listOf(" a ")
                else -> emptyList()
            }))
    }
    private val index = HiddenFilterIndex(works, classification, setOf("a"))
    private fun counts(f: HiddenFilters) = index.choices(f, topic).associate { it.key to it.count }
    private fun ids(f: HiddenFilters) = index.results(f).map { it.id }

    @Test fun topicIntersectionsAndUnionRespectOtherDimensions() {
        var filters = HiddenFilters().toggle(topic, "a", true)
        assertEquals(mapOf("a" to 2, "b" to 1), counts(filters))
        filters = filters.toggle(topic, "b", true)
        assertEquals(listOf("ab"), ids(filters))
        filters = filters.matchTopics(false)
        assertEquals(listOf("ab", "a", "b"), ids(filters))
        assertEquals(mapOf("a" to 2, "b" to 2, "c" to 1, Unassigned to 1), counts(filters))
        filters = filters.toggle(topic, Unassigned, true)
        assertEquals(listOf("ab", "a", "b", "empty"), ids(filters))
        filters = filters.matchTopics(true)
        assertEquals(listOf("ab"), ids(filters))
        filters = filters.matchTopics(false)
        assertEquals(listOf("ab", "a", "b"), ids(filters))
        filters = filters.toggle(cv, "x", true)
        assertEquals(listOf("ab", "a"), ids(filters))
        assertEquals(mapOf("a" to 2, "b" to 1), counts(filters))
        val legacy = HiddenFilterIndex(works, classification.copy(mergedContentTags = false), emptySet())
        assertEquals(listOf("ab"), legacy.results(filters).map { it.id })
        assertEquals("内容标签：A、B · CV：X", filters.summary(index.facets))
    }

    @Test fun independentTabsAndUnassigned() {
        val tabs = HiddenTabFilters()
        tabs[false].value = HiddenFilters(quick = QuickFilter.Captioned)
        assertEquals(0, tabs[true].value.count)
        assertEquals(1, tabs[false].value.count)
        val favorites = HiddenFilterIndex(works.filter { it.favorite }, classification, setOf("a"))
        val filters = HiddenFilters().toggle(topic, Unassigned, true)
        assertEquals(listOf("empty"), ids(filters))
        assertEquals(listOf("ab", "a"), ids(filters.toggle(topic, "a", true)))
        assertEquals(2, favorites.quickCounts[QuickFilter.All])
        assertEquals(2, favorites.results(HiddenFilters()).size)
        assertEquals(5, ids(filters.clear()).size)
        assertEquals(0, favorites.choices(filters, topic).single { it.key == Unassigned }.count)
    }

    @Test fun filterBeforeLimitingTrackHits() = runBlocking {
        val rows = List(50) { i ->
            HiddenShelfWork(Work("w$i", "Album $i", Kind.ASMR, tracks = listOf(Track("t$i", "Match"))), 1)
        }
        val search = HiddenSearchIndex.prepare(rows, null)
        assertEquals(40, search.search("match", rows)!!.tracks.size)
        val filtered = search.search("match", rows, setOf("w48", "w49"))!!
        assertEquals(listOf(48, 49), filtered.rows.toList())
        assertEquals(listOf("t48", "t49"), filtered.tracks.map { it.track.id })
    }

    @Test fun tagsNormalizeAndIntersectWithSearchQuickChipsAndFavoriteScope() {
        val options = index.tagOptions(HiddenFilters())
        assertEquals(listOf(2, 1), options.map { it.count })
        val f = HiddenFilters().toggleTag(options.first())
        assertEquals(listOf("ab", "a"), ids(f))
        assertEquals(listOf("ab"), ids(f.toggleTag(options.last())))
        assertEquals(listOf("a"), ids(f.copy(quick = QuickFilter.Captioned)))
        assertEquals(listOf("ab"), ids(f.copy(quick = QuickFilter.Uncaptioned)))
        assertEquals(listOf("ab", "a"), ids(HiddenFilters(QuickFilter.Favorite)))
        assertEquals(listOf("a"), index.results(f, setOf("a", "c")).map { it.id })
    }

    @Test fun tagsUseNumericOrderingAndKeepSelectedLabelsWhenCountsDropToZero() {
        val ordered = HiddenFilterIndex(listOf(works.first().copy(
            catalog = Catalog(tags = listOf("标签10", "标签2", "标签1")))), classification, emptySet())
        val options = ordered.tagOptions(HiddenFilters(tags = mapOf("gone" to "旧标签")))
        assertEquals(listOf("标签1", "标签2", "标签10", "旧标签"), options.map { it.label })
        assertEquals(0, options.last().count)
    }
}
