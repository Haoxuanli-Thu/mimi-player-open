package app.mimi.player.ui.public

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.mimi.player.core.Work
import app.mimi.player.ui.queue.PaperSheetState
import app.mimi.player.ui.queue.PaperSheetStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

internal class FilteredShelf(val catalog: HiddenShelfCatalog, val ids: Set<String>?)

@Composable
internal fun rememberFilterIndex(library: HiddenLibraryUi, favorites: Boolean, active: Boolean): HiddenFilterIndex? {
    if (!active) return null
    val classification by library.classification.collectAsState()
    val index by produceState<HiddenFilterIndex?>(null, library, classification, favorites) {
        library.media.index.map { Unit }.onStart { emit(Unit) }.collectLatest {
            val next = withContext(Dispatchers.Default) {
                val pool = if (favorites) library.works.filter { it.favorite } else library.works
                val captions = withContext(Dispatchers.IO) {
                    buildSet {
                        for (work in pool) {
                            if (work.tracks.any { it.subtitles.isNotEmpty() } ||
                                (library.media.cachedWorkFacts(work.id)?.captionedTracks ?: 0) > 0) add(work.id)
                        }
                    }
                }
                HiddenFilterIndex(pool, classification, captions)
            }
            if (library.isOpen) value = next
        }
    }
    return index
}

@Composable
internal fun rememberFilteredShelf(
    catalog: HiddenShelfCatalog?,
    filters: HiddenFilters,
    index: HiddenFilterIndex?,
): FilteredShelf? {
    if (catalog == null || filters.count == 0) return null
    val result by produceState<FilteredShelf?>(null, catalog, filters, index) {
        if (index != null) value = withContext(Dispatchers.Default) {
            val ids = index.results(index.valid(filters)).mapTo(HashSet(), Work::id)
            FilteredShelf(catalog.filtered(ids), ids)
        }
    }
    return result
}

internal fun PaperSheetState.showFilters(
    index: State<HiddenFilterIndex?>,
    catalog: State<HiddenShelfCatalog?>,
    searchIndex: State<HiddenSearchIndex?>,
    query: String,
    favorites: Boolean,
    selection: MutableState<HiddenFilters>,
    onPlay: (Work) -> Unit,
    onClosed: () -> Unit,
) {
    show("筛选", PaperSheetStyle.Filters) {
        DisposableEffect(Unit) { onDispose(onClosed) }
        val source = index.value ?: return@show
        val rows = catalog.value?.rows ?: return@show
        val current = selection.value
        val prepared = searchIndex.value
        val search by produceState<Set<String>?>(null, rows, prepared, query) {
            if (query.isNotBlank() && prepared != null) value = withContext(Dispatchers.Default) {
                prepared.search(query, rows)?.rows?.mapTo(HashSet()) { rows[it].id }.orEmpty()
            }
        }
        if (query.isNotBlank() && search == null) return@show
        val data by produceState<FilterPanel?>(null, source, current, search) {
            val ids = search
            value = withContext(Dispatchers.Default) { FilterPanel(source, source.valid(current), ids) }
        }
        val panel = data ?: return@show
        Column(Modifier.fillMaxWidth().padding(bottom = 18.dp)) {
            Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())
                .padding(top = 16.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(28.dp)) {
                FilterChips(panel, favorites) { selection.value = it }
            }
            FilterFooter(panel, favorites, { selection.value = current.clear() }, {
                close()
                onPlay(it)
            }, ::close)
        }
    }
}
