package app.mimi.player.ui.public

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.mimi.player.R
import app.mimi.player.core.WorkMediaFacts
import app.mimi.player.ui.press.PressIcon
import app.mimi.player.ui.press.PressPaperGrain
import app.mimi.player.ui.press.PressPill
import app.mimi.player.ui.press.PressRoundButton
import app.mimi.player.ui.press.PressSearch
import app.mimi.player.ui.press.PressSpring
import app.mimi.player.ui.press.PressText
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.PressType
import app.mimi.player.ui.queue.PaperSheetState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface HiddenAction {
    data class OpenWork(val workId: String, val trackId: String? = null) : HiddenAction
    data class PlayTrack(val workId: String, val trackId: String, val positionMs: Long = 0L) : HiddenAction
    data class SetSearch(val open: Boolean) : HiddenAction
    data object Import : HiddenAction
    data object Lock : HiddenAction
    data object OpenFilters : HiddenAction
    data object OpenSettings : HiddenAction
    data object ToggleField : HiddenAction
}

/** In field mode the shell supplies its existing field scene in [fieldContent]. The measured
 * header bottom is in physical window coordinates. The dock owns playback on the field. */
@Composable
fun HiddenFieldShelf(
    library: HiddenLibraryUi,
    favoritesOnly: Boolean,
    onAction: (HiddenAction) -> Unit,
    modifier: Modifier = Modifier,
    columns: Int = 2,
    searchOpen: Boolean = false,
    fieldContent: (@Composable () -> Unit)? = null,
    fieldSelected: Boolean = false,
    immersive: Boolean = false,
    fieldAvailable: Boolean = fieldContent != null,
    sharedFieldSurface: Boolean = false,
    artworkPrefetchAllowed: Boolean = true,
    topInset: Dp = 0.dp,
    bottomInset: Dp = 0.dp,
    settingsGearRotation: State<Float>? = null,
    onFieldHeaderBottomInWindowPx: (Float) -> Unit = {},
    fieldInteractive: Boolean = true,
    onFieldFilter: (Set<String>?) -> Unit = {},
    selectionSheet: PaperSheetState? = null,
    onSelectionModeChanged: (Boolean) -> Unit = {},
) {
    val covers = library.covers ?: return
    if (!library.isOpen) return
    key(library.epoch, favoritesOnly) {
        val focusManager = LocalFocusManager.current
        val selection = rememberHiddenSelection(library, selectionSheet, onSelectionModeChanged)
        var query by remember { mutableStateOf("") }
        var focused by remember { mutableStateOf(false) }
        val hasField = fieldAvailable && fieldSelected
        val field = hasField && !selection.active
        var menuOpen by remember(field, fieldInteractive, searchOpen) { mutableStateOf(false) }
        LaunchedEffect(searchOpen) {
            if (!searchOpen && (query.isNotEmpty() || field && focused)) {
                query = ""
                focusManager.clearFocus()
            }
        }
        fun onSearchInput(value: String, hasFocus: Boolean) {
            query = value
            focused = hasFocus
            val active = value.isNotBlank() || field && hasFocus
            if (active != searchOpen) onAction(HiddenAction.SetSearch(active))
        }

        val snapshot = library.visibleSnapshot
        val prepared by produceState<HiddenShelfCatalog?>(null, snapshot) {
            if (snapshot != null) value = withContext(Dispatchers.Default) {
                HiddenShelfCatalog.prepare(snapshot, favoritesOnly, value)
            }
        }
        val selectionState = library.filters[favoritesOnly]
        val filters = selectionState.value
        var filtering by remember { mutableStateOf(false) }
        val index = rememberFilterIndex(library, favoritesOnly, filtering || filters.count > 0)
        val filtered = rememberFilteredShelf(prepared, filters, index)
        val catalog = if (query.isBlank()) filtered?.catalog ?: prepared else prepared
        val searchIndex = if (!field || searchOpen || query.isNotBlank()) {
            rememberShelfSearchIndex(library, prepared)
        } else null
        val latestSearch = rememberUpdatedState(searchIndex)
        val fullCatalog = rememberUpdatedState(prepared)
        val latestIndex = rememberUpdatedState(index)
        val currentAction = rememberUpdatedState(onAction)
        LaunchedEffect(filtered?.ids, fieldAvailable) {
            if (fieldAvailable && (filters.count == 0 || filtered != null)) onFieldFilter(filtered?.ids)
        }
        LaunchedEffect(index) {
            if (index != null) selectionState.value = index.valid(selectionState.value)
        }
        val liveResume = rememberHiddenResume(library, catalog, !hasField && !favoritesOnly && query.isBlank() && filters.count == 0)
        val headerAction: (HiddenAction) -> Unit = { action ->
            menuOpen = false
            if (action == HiddenAction.OpenFilters && selectionSheet != null) {
                focusManager.clearFocus()
                filtering = true
                selectionSheet.showFilters(latestIndex, fullCatalog, latestSearch, query, favoritesOnly, selectionState,
                    onPlay = { work -> currentAction.value(HiddenAction.PlayTrack(work.id, work.tracks.first().id)) },
                    onClosed = { filtering = false })
            } else onAction(action)
        }
        val header: @Composable (Boolean) -> Unit = { idle ->
            val measured = if (field) Modifier.onGloballyPositioned { coordinates ->
                onFieldHeaderBottomInWindowPx(coordinates.positionInWindow().y + coordinates.size.height)
            } else Modifier
            if (field) HiddenFieldHeader(
                favoritesOnly, topInset, settingsGearRotation, searchOpen, query, { query = it },
                menuOpen, { menuOpen = it }, headerAction, fieldInteractive, measured,
            ) else HiddenShelfHeader(
                favoritesOnly, query, fieldAvailable, fieldSelected,
                if (selection.active) 0.dp else topInset, settingsGearRotation, headerAction,
                filters, filters.summary(index?.facets.orEmpty()), { selectionState.value = filters.clear() },
                onQuery = { onSearchInput(it, focused) }, onFocus = { onSearchInput(query, it) }, modifier = measured,
                resume = liveResume, covers = covers, artworkPrefetchAllowed = artworkPrefetchAllowed && idle,
                resumeRotationAllowed = artworkPrefetchAllowed,
                selecting = selection.active,
            )
        }

        Box(modifier.fillMaxSize()) {
            if ((field && searchOpen && !sharedFieldSurface) || (hasField && selection.active)) {
                Box(Modifier.matchParentSize().background(PressTheme.colors.canvas)) {
                    PressPaperGrain(Modifier.matchParentSize())
                }
            }
            Column(Modifier.fillMaxSize()) {
                if (selection.active) HiddenSelectionTop(selection, topInset, selection::cancel)
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (field && immersive && !searchOpen) {
                        androidx.compose.runtime.CompositionLocalProvider(
                            app.mimi.player.field.scenes.LocalScenePrivate provides headerAction,
                        ) { fieldContent?.invoke() }
                    } else if (field) {
                        fieldContent?.invoke()
                        Column(Modifier.fillMaxSize()) {
                            Box(Modifier.padding(horizontal = PressTheme.spacing.margin)) { header(!searchOpen) }
                            if (searchOpen || library.loaded && catalog?.rows?.isEmpty() == true) {
                                HiddenShelfGrid(
                                    library, catalog, columns, query, searchOpen, favoritesOnly,
                                    artworkPrefetchAllowed, bottomInset, onAction, selection,
                                    searchIndex, filtered?.ids,
                                    modifier = Modifier.weight(1f), floatingSearch = searchOpen,
                                )
                            }
                        }
                    } else HiddenShelfGrid(
                        library, catalog, columns, query, searchOpen, favoritesOnly,
                        artworkPrefetchAllowed, bottomInset, onAction, selection,
                        searchIndex, filtered?.ids,
                        header = header,
                    )
                }
            }
            if (field) HiddenFieldMenu(menuOpen, favoritesOnly, topInset, { menuOpen = false }, headerAction)
            if (selection.active) {
                HiddenSelectionBottom(selection, selection::confirmRemoval, bottomInset, Modifier.align(Alignment.BottomCenter))
            }
        }
    }
}

@Composable
fun HiddenShelf(
    library: HiddenLibraryUi,
    favoritesOnly: Boolean,
    onAction: (HiddenAction) -> Unit,
    modifier: Modifier = Modifier,
    columns: Int = 2,
    searchOpen: Boolean = false,
    artworkPrefetchAllowed: Boolean = true,
    topInset: Dp = 0.dp,
    bottomInset: Dp = 0.dp,
    settingsGearRotation: State<Float>? = null,
    selectionSheet: PaperSheetState? = null,
    onSelectionModeChanged: (Boolean) -> Unit = {},
) = HiddenFieldShelf(
    library, favoritesOnly, onAction, modifier, columns, searchOpen,
    artworkPrefetchAllowed = artworkPrefetchAllowed, topInset = topInset, bottomInset = bottomInset,
    settingsGearRotation = settingsGearRotation,
    selectionSheet = selectionSheet, onSelectionModeChanged = onSelectionModeChanged,
)

private class RenderedHiddenSearch(val catalog: HiddenShelfCatalog, val query: String, val matches: HiddenMatches?)
private class PreparedHiddenSearch(val catalog: HiddenShelfCatalog, val index: HiddenSearchIndex)

@Composable
private fun rememberShelfSearchIndex(library: HiddenLibraryUi, catalog: HiddenShelfCatalog?): HiddenSearchIndex? {
    val classification by library.classification.collectAsState()
    val prepared by produceState<PreparedHiddenSearch?>(null, catalog, classification) {
        val previous = value?.index
        if (catalog != null) value = withContext(Dispatchers.Default) {
            PreparedHiddenSearch(catalog, HiddenSearchIndex.prepare(catalog.rows, previous, classification))
        }
    }
    return prepared?.takeIf { it.catalog === catalog }?.index
}

@Composable
private fun HiddenShelfGrid(
    library: HiddenLibraryUi,
    catalog: HiddenShelfCatalog?,
    columns: Int,
    query: String,
    searchOpen: Boolean,
    favoritesOnly: Boolean,
    artworkPrefetchAllowed: Boolean,
    bottomInset: Dp,
    onAction: (HiddenAction) -> Unit,
    selection: HiddenSelection,
    index: HiddenSearchIndex?,
    filteredIds: Set<String>?,
    modifier: Modifier = Modifier,
    floatingSearch: Boolean = false,
    header: (@Composable (Boolean) -> Unit)? = null,
) = BoxWithConstraints(modifier.fillMaxSize()) {
    val covers = library.covers ?: return@BoxWithConstraints
    val rows = catalog?.rows.orEmpty()
    val spacing = PressTheme.spacing
    val columnCount = columns.coerceIn(2, 4)
    val columnGap = when (columnCount) { 2 -> 14.dp; 3 -> 12.dp; else -> 8.dp }
    val rowGap = when (columnCount) { 2 -> 20.dp; 3 -> 18.dp; else -> 14.dp }
    val edge = (maxWidth - spacing.margin * 2 - columnGap * (columnCount - 1)) / columnCount
    val edgePx = with(LocalDensity.current) { edge.roundToPx() }
    val result by produceState<RenderedHiddenSearch?>(null, catalog, index, query, filteredIds) {
        if (catalog != null && index != null && query.isNotBlank()) {
            value = withContext(Dispatchers.Default) {
                RenderedHiddenSearch(catalog, query, index.search(query, catalog.rows, filteredIds))
            }
        } else if (query.isBlank()) value = null
    }
    val rendered = result?.takeIf { it.catalog === catalog && query.isNotBlank() }
    val matches = rendered?.matches
    val matchedRows = matches?.rows
    val count = matchedRows?.size ?: rows.size
    fun row(index: Int): HiddenShelfWork = rows[matchedRows?.get(index) ?: index]
    if (selection.available && !floatingSearch) SideEffect { selection.setVisibleWorks(count) { row(it).id } }
    val allowHold = selection.available && !selection.active && !floatingSearch
    val systemConfiguration = LocalViewConfiguration.current
    val holdConfiguration = remember(systemConfiguration, allowHold) {
        if (!allowHold) systemConfiguration else object : ViewConfiguration by systemConfiguration {
            override val longPressTimeoutMillis = 480L
        }
    }
    val grid = rememberLazyGridState()
    if (searchOpen) TracePublicSearch(query, rendered?.query)
    val arrival = remember { Animatable(0f) }
    var settled by remember(floatingSearch) { mutableStateOf(!floatingSearch) }
    LaunchedEffect(floatingSearch) {
        if (floatingSearch) {
            arrival.snapTo(0f)
            arrival.animateTo(1f, tween(PressSpring.CssDurationMillis, easing = PressSpring.CssEasing))
            settled = true
        }
    }
    val motion = if (floatingSearch) Modifier.graphicsLayer {
        val progress = arrival.value
        alpha = progress.coerceIn(0f, 1f)
        translationY = -8.dp.toPx() * (1f - progress)
    } else Modifier
    val facts by prepareHiddenWall(
        grid, library, covers, catalog, matchedRows, count, if (header == null) 0 else 1, edgePx,
        artworkPrefetchAllowed && settled,
    )
    CompositionLocalProvider(LocalViewConfiguration provides holdConfiguration) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(columnCount), state = grid,
            modifier = Modifier.fillMaxSize().traceWallFling(grid).publicQaTag("mimi.hidden.wall"),
            contentPadding = PaddingValues(
                start = spacing.margin, end = spacing.margin, top = if (header == null && count > 0) 18.dp else 0.dp,
                bottom = PressTheme.sizes.tabsClear(bottomInset),
            ),
            horizontalArrangement = Arrangement.spacedBy(columnGap),
        ) {
            if (header != null) item(key = "hidden-header", span = { GridItemSpan(maxLineSpan) }, contentType = "head") {
                Column {
                    header(!grid.isScrollInProgress)
                    if (count > 0) Spacer(Modifier.height(18.dp))
                }
            }
            if (count == 0 && library.loaded && catalog != null && !(floatingSearch && query.isBlank())) {
                item(key = "hidden-empty", span = { GridItemSpan(maxLineSpan) }, contentType = "empty") {
                    HiddenShelfEmpty(favoritesOnly, matches != null, onAction, motion, library.filters[favoritesOnly].value.count > 0)
                }
            }
            items(count, key = { "hidden-work:${row(it).id}" }, contentType = { "work" }) { index ->
                val gap = if (index / columnCount < (count - 1) / columnCount) rowGap else 0.dp
                val work = row(index)
                HiddenWallCard(
                    work, covers, edge, edgePx, facts[work.id], Modifier.padding(bottom = gap).then(motion),
                    selection = if (selection.active) work.id in selection.ids else null,
                    onLongClick = if (allowHold) ({ selection.begin(work.id) }) else null,
                ) {
                    if (selection.active) selection.toggle(work.id) else onAction(HiddenAction.OpenWork(work.id))
                }
            }
            val hits = matches?.tracks.orEmpty()
            if (hits.isNotEmpty()) {
                item(key = "hidden-track-head", span = { GridItemSpan(maxLineSpan) }, contentType = "track-head") {
                    PressText("曲目", PressType.Section, motion.padding(top = spacing.s7, bottom = spacing.s2).semantics { heading() })
                }
                itemsIndexed(hits, key = { _, hit -> publicTrackKey("hidden-search", hit.row.id, hit.track.id) },
                    span = { _, _ -> GridItemSpan(maxLineSpan) }, contentType = { _, _ -> "track" }) { i, hit ->
                    HiddenShelfTrack(hit, i < hits.lastIndex, motion) {
                        if (selection.active) selection.toggle(hit.row.id)
                        else onAction(HiddenAction.PlayTrack(hit.row.id, hit.track.id))
                    }
                }
            }
        }
    }
}

@Composable
private fun prepareHiddenWall(
    grid: LazyGridState,
    library: HiddenLibraryUi,
    covers: PublicCoverCache,
    catalog: HiddenShelfCatalog?,
    matchedRows: IntArray?,
    count: Int,
    headerItems: Int,
    edgePx: Int,
    allowed: Boolean,
) = produceState<Map<String, WorkMediaFacts>>(emptyMap(), grid, library, catalog, matchedRows, count, edgePx, allowed) {
    if (catalog == null || count == 0 || edgePx <= 0 || !allowed) return@produceState
    val idle = snapshotFlow {
        if (grid.isScrollInProgress) null else {
            val visible = grid.layoutInfo.visibleItemsInfo
            val first = ((visible.firstOrNull()?.index ?: 0) - headerItems).coerceIn(0, count - 1)
            val last = ((visible.lastOrNull()?.index ?: 5) - headerItems).coerceIn(first, count - 1)
            first..last
        }
    }
    val mediaChanges = library.media.index.map { Unit }.onStart { emit(Unit) }
    fun row(index: Int) = catalog.rows[matchedRows?.get(index) ?: index]
    idle.combine(mediaChanges) { range, _ -> range }.collectLatest { visible ->
        if (visible == null || !library.isOpen) return@collectLatest
        coroutineScope {
            launch {
                val requests = withContext(Dispatchers.Default) {
                    buildList {
                        fun request(index: Int) {
                            row(index).artwork?.let { add(CoverRequest(it, edgePx)) }
                        }
                        for (i in visible) request(i)
                        for (i in (visible.last + 1)..minOf(count - 1, visible.last + 20)) request(i)
                        for (i in maxOf(0, visible.first - 6) until visible.first) request(i)
                    }
                }
                covers.prefetch(requests)
            }
            val facts = withContext(Dispatchers.Default) {
                buildMap {
                    for (index in visible) {
                        val id = row(index).id
                        library.media.cachedWorkFacts(id)?.let { put(id, it) }
                    }
                }
            }
            if (library.isOpen) value = facts
        }
    }
}

@Composable
private fun HiddenShelfHeader(
    favoritesOnly: Boolean,
    query: String,
    fieldAvailable: Boolean,
    fieldSelected: Boolean,
    topInset: Dp,
    settingsGearRotation: State<Float>?,
    onAction: (HiddenAction) -> Unit,
    filters: HiddenFilters,
    summary: String,
    clear: () -> Unit,
    onQuery: (String) -> Unit,
    onFocus: (Boolean) -> Unit,
    modifier: Modifier,
    resume: HiddenResumePresentation?,
    covers: PublicCoverCache,
    artworkPrefetchAllowed: Boolean,
    resumeRotationAllowed: Boolean,
    selecting: Boolean,
) {
    Column(modifier.fillMaxWidth().padding(top = topInset + 22.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(PressTheme.spacing.s3), verticalAlignment = Alignment.CenterVertically) {
            PressText(if (favoritesOnly) "收藏" else "音声库", PressType.Display, Modifier.weight(1f).offset(y = (-.5).dp)
                .semantics { heading() }, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (selecting) {
                repeat(if (favoritesOnly) 2 else 3) { Spacer(Modifier.size(PressTheme.sizes.roundButton)) }
            } else {
                if (!favoritesOnly) PressRoundButton({ onAction(HiddenAction.Import) }, contentDescription = "导入作品") { color, size ->
                    PressIcon(R.drawable.pr_ic_pr_plus, size, color = color)
                }
                PressRoundButton({ onAction(HiddenAction.Lock) }, contentDescription = "锁定") { color, size ->
                    PressIcon(R.drawable.pr_ic_pr_lock, size, color = color)
                }
                PressRoundButton(
                    onClick = { onAction(HiddenAction.OpenSettings) }, contentDescription = "设置",
                    responseTraceTag = SettingsOpenPressTraceTag,
                ) { color, size ->
                    PublicGlyph(PublicIcon.Settings, color, size, Modifier.graphicsLayer { rotationZ = settingsGearRotation?.value ?: 0f })
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            PressSearch(
                query, onQuery, "搜索作品", modifier = Modifier.weight(1f),
                inputModifier = Modifier.onFocusChanged { onFocus(it.isFocused) }
                    .semantics { contentDescription = "搜索音声、曲目、编号或分类" }.publicQaTag("mimi.hidden.search.input"),
                searchIcon = R.drawable.pr_ic_pr_search,
            )
            FilterButton(filters.count) { onAction(HiddenAction.OpenFilters) }
            if (fieldAvailable) PressRoundButton(
                { onAction(HiddenAction.ToggleField) }, Modifier.semantics { selected = fieldSelected },
                contentDescription = if (fieldSelected) "切换为列表" else "切换为唱片阵列",
            ) { color, size -> PublicGlyph(if (fieldSelected) PublicIcon.List else PublicIcon.Field, color, size) }
        }
        if (summary.isNotEmpty()) FilterSummary(summary, { onAction(HiddenAction.OpenFilters) }, clear)
        if (resume != null) HiddenResumeCard(resume, covers, artworkPrefetchAllowed, resumeRotationAllowed) {
            if (!selecting) onAction(HiddenAction.PlayTrack(resume.value.row.id, resume.value.track.id, resume.value.positionMs))
        }
    }
}

@Composable
private fun HiddenShelfEmpty(
    favoritesOnly: Boolean,
    hasQuery: Boolean,
    onAction: (HiddenAction) -> Unit,
    modifier: Modifier,
    filtered: Boolean,
) {
    Column(modifier.fillMaxWidth().padding(top = 64.dp, bottom = PressTheme.spacing.s6),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
        PressText(when { filtered -> "没有符合条件的作品"; hasQuery -> "没有匹配的作品"; favoritesOnly -> "暂无收藏"; else -> "尚未导入作品" },
            PressType.Section, color = PressTheme.colors.sec)
        if (!favoritesOnly && !hasQuery && !filtered) PressPill("导入作品", { onAction(HiddenAction.Import) }, ink = true) { color, size ->
            PressIcon(R.drawable.pr_ic_pr_plus, size, color = color)
        }
    }
}

internal data class HiddenResumePresentation(val value: HiddenResume, val playing: Boolean)
private data class HiddenResumeCursor(val workId: String, val trackId: String, val positionMs: Long, val playing: Boolean)

@Composable
private fun rememberHiddenResume(library: HiddenLibraryUi, catalog: HiddenShelfCatalog?, enabled: Boolean): HiddenResumePresentation? {
    if (!enabled || catalog == null) return null
    val source = library.playback
    val current = remember(source) {
        source.map { HiddenResumeCursor(it.workId, it.trackId, it.positionMs / 1000 * 1000, it.playRequested) }.distinctUntilChanged()
    }
    val now by current.collectAsState(null)
    val cursor = now
    if (cursor != null && cursor.positionMs > 0) {
        val row = catalog.rows.row(cursor.workId)
        val index = row?.work?.trackIndex(cursor.trackId) ?: -1
        val track = row?.work?.tracks?.getOrNull(index)
        if (row != null && track != null) return HiddenResumePresentation(HiddenResume(row, track, index, cursor.positionMs), cursor.playing)
    }
    return catalog.resume?.let { HiddenResumePresentation(it, false) }
}
