package app.mimi.player.ui.records

import app.mimi.player.core.Catalog
import app.mimi.player.core.Kind
import app.mimi.player.core.LibrarySnapshot
import app.mimi.player.core.Listening
import app.mimi.player.core.Space
import app.mimi.player.core.Work
import app.mimi.player.core.WorkListening
import org.junit.Assert.assertEquals
import org.junit.Test

class RecordsFormattingTest {
    @Test fun durationUsesWholeUnitsExceptBelowAMinute() {
        assertEquals(listOf(Figure("0", "秒")), durationFigures(999))
        assertEquals(listOf(Figure("59", "秒")), durationFigures(59_999))
        assertEquals(listOf(Figure("1", "分")), durationFigures(119_999))
        assertEquals(listOf(Figure("1", "时")), durationFigures(3_600_000))
        assertEquals(listOf(Figure("25", "时"), Figure("2", "分")), durationFigures(90_120_000))
    }

    @Test fun rankingDropsUnavailableWorksAndKeepsTheOriginalOrder() {
        val library = LibrarySnapshot(
            listOf(
                Work("a", "[RJ123456] - 原题", Kind.ASMR),
                Work("b", "Original", Kind.ASMR, catalog = Catalog(shortTitle = "简称", titleZh = "译名")),
            ),
            space = Space.HIDDEN,
        )
        val listening = Listening(
            12_000, 2,
            listOf(WorkListening("missing", 99), WorkListening("b", 8), WorkListening("a", 4)),
        )
        assertEquals(listOf(RankedWork("简称", 8), RankedWork("原题", 4)), listening.visibleRanking(library))
    }
}
