package app.mimi.player.ui.public

import app.mimi.player.core.FakeMimiCore
import app.mimi.player.core.Kind
import app.mimi.player.core.LibraryStyle
import app.mimi.player.core.PublicTab as CoreTab
import app.mimi.player.core.Work
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupProjectionTest {
    private val works = listOf(
        Work("a", "Soundtrack", Kind.OST),
        Work("b", "Rain", Kind.AMBIENT),
        Work("h", "Private", Kind.ASMR),
    )

    @Test
    fun savedClassicTabIsReadyBeforeCollectionAndEditsDropTheOldCatalog() = runBlocking {
        val core = FakeMimiCore(works)
        core.settings.setLibraryStyle(LibraryStyle.CLASSIC)
        core.settings.setPublicTab(CoreTab.AMBIENT)
        val state = startPublicProjection(core, this)
        try {
            val first = withTimeout(5000) { state.first { it.loaded } }
            val prepared = requireNotNull(first.launchShelf)
            assertTrue(prepared.loadedForInitialPlacement)
            assertEquals(PublicTab.Ambient, prepared.tab)
            assertEquals(listOf("b"), prepared.albums.map { it.id })
            assertEquals(listOf("a", "b"), first.albums.map { it.id })
            core.library.favorite("b")
            val changed = withTimeout(5000) { state.first { it.albums.row("b")?.favorite == true } }
            assertNull(changed.launchShelf)
            core.hidden.prepare()
            core.hidden.setupPin("012345", "012345")
            val hidden = withTimeout(5000) { state.first { !it.loaded } }
            assertTrue(hidden.albums.isEmpty())
            assertNull(hidden.launchShelf)
        } finally {
            coroutineContext.cancelChildren()
        }
    }

    @Test
    fun fieldDoesNotBuildClassicTilesAndEmptyClassicStillHasPlacement() = runBlocking {
        val field = FakeMimiCore(works)
        val empty = FakeMimiCore(emptyList())
        empty.settings.setPublicFieldVisible(false)
        try {
            val fieldState = startPublicProjection(field, this)
            val emptyState = startPublicProjection(empty, this)
            assertNull(withTimeout(5000) { fieldState.first { it.loaded } }.launchShelf)
            val emptyShelf = requireNotNull(withTimeout(5000) { emptyState.first { it.loaded } }.launchShelf)
            assertEquals(PublicTab.Ost, emptyShelf.tab)
            assertTrue(emptyShelf.loadedForInitialPlacement)
            assertTrue(emptyShelf.albums.isEmpty())
        } finally {
            coroutineContext.cancelChildren()
        }
    }
}
