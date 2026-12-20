package app.mimi.player.ui.public

import app.mimi.player.core.Kind
import app.mimi.player.core.Track
import app.mimi.player.core.Work
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchIndexTest {
    @Test fun denseShortQueryKeepsExactThenTitleThenTrackOrder() = runBlocking {
        val rows = List(120) { i ->
            val title = when {
                i == 2 -> "XL"
                i % 3 == 0 -> "XL Archive $i"
                else -> "Harbor $i"
            }
            val track = Track("track-$i", if (i % 3 == 1) "XL reprise" else "Overture")
            HiddenShelfWork(Work("work-$i", title, Kind.ASMR, tracks = listOf(track)), 1)
        }
        val index = HiddenSearchIndex.prepare(rows, null)
        val result = checkNotNull(index.search("ＸＬ", rows))
        val titleMatches = rows.indices.filter { it % 3 == 0 }
        val trackMatches = rows.indices.filter { it % 3 == 1 }

        assertEquals(listOf(2) + titleMatches + trackMatches, result.rows.toList())
        assertEquals(trackMatches.map { "track-$it" }, result.tracks.map { it.track.id })
    }

    @Test fun postingIntersectionChecksLongPhrasesAndUnicodeSubstrings() = runBlocking {
        val names = listOf(
            "xl game one 春の雨音",
            "xl harbor 春の花",
            "game two 春の雨音",
            "abcde bcdef",
            "abcdef",
            "track cue",
        ) + List(80) { "xl game sample $it" }
        val builder = SubstringIndex.Builder(names.size)
        names.forEach(builder::add)
        val index = builder.build()

        assertEquals(listOf(0) + (6..85).toList(), index.matches(listOf("xl", "game")).toList())
        assertEquals(listOf(0, 2), index.matches(listOf("春の雨音")).toList())
        assertEquals(listOf(4), index.matches(listOf("abcdef")).toList())
        assertEquals(listOf(5), index.matches(listOf("track")).toList())
        assertEquals(emptyList<Int>(), index.matches(listOf("xl", "absent")).toList())
    }
}
