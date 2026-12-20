package app.mimi.player.ui.public

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.mimi.player.LocalNativeLaunch
import app.mimi.player.ui.press.PressChipItem
import app.mimi.player.ui.press.PressChips
import app.mimi.player.ui.press.PressPaperGrain
import app.mimi.player.ui.press.PressRoundButton
import app.mimi.player.ui.press.PressSearch
import app.mimi.player.ui.press.PressSpring
import app.mimi.player.ui.press.PressText
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.PressType
import app.mimi.player.ui.press.unbufferedDragInput
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

@Composable
fun PublicShelf(
    tab: PublicTab,
    albums: List<PublicAlbum>,
    playback: PublicPlayback,
    covers: PublicCoverCache,
    onAction: (PublicAction) -> Unit,
    modifier: Modifier = Modifier,
    searchOpen: Boolean = false,
    fieldContent: (@Composable () -> Unit)? = null,
    fieldSelected: Boolean = false,
    artworkPrefetchAllowed: Boolean = true,
    topInset: Dp = 0.dp,
    bottomInset: Dp = 0.dp,
    settingsGearRotation: State<Float>? = null,
    onFieldHeaderBottomInWindowPx: (Float) -> Unit = {},
    tabHeader: (Int) -> Modifier = { Modifier },
    tabItem: (Int) -> Modifier = { Modifier },
    fieldAvailable: Boolean = fieldContent != null,
    returningCover: AlbumCoverAnchor? = null,
    onReturnCoverFinished: () -> Unit = {},
    sharedFieldSurface: Boolean = false,
    initialContentLoaded: Boolean = false,
    onInitialContentPlaced: (() -> Unit)? = null,
) {
    var ostView by rememberSaveable { mutableStateOf(PublicOstView.Games) }
    var query by rememberSaveable(tab) { mutableStateOf("") }
    val returnFlight = rememberAlbumReturn(returningCover, onReturnCoverFinished)
    val showField = fieldAvailable && fieldSelected && !searchOpen
    val fieldSearch = fieldAvailable && fieldSelected && searchOpen
    val spacing = PressTheme.spacing
    val background = PressTheme.colors.canvas
    if (!searchOpen && query.isNotEmpty()) LaunchedEffect(searchOpen) { query = "" }

    Box(modifier.fillMaxSize().coverFlightStage(returnFlight)) {
        if (fieldSearch && !sharedFieldSurface) {
            Box(Modifier.matchParentSize().background(background)) {
                PressPaperGrain(Modifier.matchParentSize())
            }
        }
        if (fieldAvailable && fieldSelected) fieldContent?.invoke()
        if (showField) {
            if (artworkPrefetchAllowed) PrefetchFieldSearch(tab, albums, covers)
            ShelfHead(
                tab, searchOpen, true, fieldSelected, topInset, settingsGearRotation, onAction,
                insetHorizontally = true,
                modifier = Modifier.onGloballyPositioned { coordinates ->
                    onFieldHeaderBottomInWindowPx(coordinates.positionInWindow().y + coordinates.size.height)
                }.then(tabHeader(0)),
            )
        } else BoxWithConstraints(Modifier.matchParentSize()) {
            val launch = LocalNativeLaunch.current
            val ready = launch?.projection?.value?.takeIf { it.albums === albums && it.loaded == initialContentLoaded }
                ?.launchShelf?.takeIf { it.tab == tab }
            val preparedCatalog by produceState(ready, albums, tab, initialContentLoaded) {
                value = ready ?: withContext(Dispatchers.Default) { ShelfCatalog(tab, albums, initialContentLoaded) }
            }
            val catalog = ready ?: preparedCatalog?.takeIf { it.tab == tab }
            val initialPlacement = remember(tab) { InitialShelfPlacement() }
            val placed = if (onInitialContentPlaced != null && initialContentLoaded && !searchOpen &&
                catalog?.loadedForInitialPlacement == true && !initialPlacement.delivered
            ) Modifier.onGloballyPositioned { coordinates ->
                if (!initialPlacement.delivered && !coordinates.boundsInWindow().isEmpty) {
                    initialPlacement.delivered = true
                    android.os.Trace.beginSection("mimi:startup:classic-placed")
                    try {
                        onInitialContentPlaced()
                    } finally {
                        android.os.Trace.endSection()
                    }
                }
            } else Modifier
            val prepareSearch = searchOpen || launch?.drawn?.value != false
            val indexed by produceState<IndexedShelf?>(null, catalog, prepareSearch) {
                if (!prepareSearch) return@produceState
                val current = catalog ?: return@produceState
                val previous = value?.takeIf { it.shelf.tab == current.tab }?.index
                value = withContext(Dispatchers.Default) {
                    IndexedShelf(current, PublicSearchIndex.prepare(current.albums, previous))
                }
            }
            val activeQuery = query.takeIf { searchOpen }.orEmpty()
            val result by produceState<ShelfSearchResult?>(null, indexed, activeQuery) {
                val current = indexed
                value = if (current == null || activeQuery.isEmpty()) null else withContext(Dispatchers.Default) {
                    ShelfSearchResult(current.shelf, activeQuery, current.index.search(current.shelf.albums, activeQuery))
                }
            }
            val matches = result?.takeIf { searchOpen && activeQuery.isNotBlank() && it.shelf === catalog }?.matches
            val recent by produceState(emptyList<PublicAlbum>(), catalog, playback.albumId) {
                value = withContext(Dispatchers.Default) { catalog?.recent(playback.albumId).orEmpty() }
            }
            val grid = rememberPublicWallState()
            if (searchOpen) TracePublicSearch(activeQuery, result?.takeIf { it.shelf === catalog }?.query)
            val searchingWall = fieldSearch || matches?.hasTerms == true
            val tiles = remember(catalog, searchingWall, ostView, matches) {
                catalog?.wall(searchingWall, ostView, matches?.albums) ?: EmptyWall
            }
            val searchArrival = remember { Animatable(0f) }
            var searchSettled by remember(fieldSearch) { mutableStateOf(!fieldSearch) }
            LaunchedEffect(fieldSearch) {
                searchArrival.snapTo(0f)
                if (fieldSearch) {
                    searchArrival.animateTo(1f, tween(PressSpring.CssDurationMillis, easing = PressSpring.CssEasing))
                    searchSettled = true
                }
            }
            WarmAlbumEntranceFace(artworkPrefetchAllowed)

            val wallWidth = (maxWidth - spacing.margin * 2 - spacing.s4).coerceAtLeast(0.dp)
            val searchAlbumWidth = (maxWidth - spacing.margin * 2).coerceAtLeast(0.dp) * .42f
            val density = LocalDensity.current
            val wallSidePx = with(density) { (wallWidth / 2).roundToPx() }
            val albumSidePx = with(density) { AlbumCoverSize.roundToPx() }
            val sceneSidePx = with(density) { SceneCoverSize.roundToPx() }
            val trackHits = matches?.tracks.orEmpty()
            val showFilters = tab == PublicTab.Ost && !searchingWall
            val searchArrivalModifier = if (fieldSearch) Modifier.graphicsLayer {
                val progress = searchArrival.value
                translationY = -8.dp.toPx() * (1f - progress)
                alpha = progress.coerceIn(0f, 1f)
            } else Modifier
            PrefetchWall(
                grid, tiles, covers, wallSidePx, albumSidePx, sceneSidePx,
                artworkPrefetchAllowed && searchSettled,
            )
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                state = grid,
                modifier = Modifier.fillMaxSize().unbufferedDragInput().traceWallFling(grid).publicQaTag("mimi.public.wall"),
                contentPadding = PaddingValues(
                    start = spacing.margin,
                    end = spacing.margin,
                    bottom = PressTheme.sizes.tabsClear(bottomInset) + spacing.s3,
                ),
                horizontalArrangement = Arrangement.spacedBy(spacing.s4),
            ) {
                item(key = "shelf-header", span = { GridItemSpan(maxLineSpan) }, contentType = "head") {
                    Column {
                        var headerIndex = 0
                        ShelfHead(tab, searchOpen, fieldAvailable, fieldSelected, topInset,
                            settingsGearRotation, onAction, modifier = tabHeader(headerIndex++))
                        if (searchOpen) PublicSearchRow(tab, query, tabHeader(headerIndex++)) { query = it }
                        if (!searchingWall && tab == PublicTab.Ost && recent.isNotEmpty()) RecentAlbums(
                            recent, playback.copy(playing = playback.playing && artworkPrefetchAllowed),
                            onAction, tabHeader(headerIndex++),
                        )
                        if (showFilters) ShelfFilters(catalog?.counts, ostView, tabHeader(headerIndex)) { ostView = it }
                        val classicOst = tab == PublicTab.Ost && !fieldSelected
                        Spacer(Modifier.height(if (showFilters || classicOst) spacing.s2 else spacing.s5))
                    }
                }
                if (catalog != null && tiles.isEmpty()) {
                    item(key = "shelf-empty", span = { GridItemSpan(maxLineSpan) }, contentType = "empty") {
                        EmptyShelf(
                            tab, ostView, matches?.hasTerms == true, { query = "" }, onAction,
                            tabItem(0).then(searchArrivalModifier).then(placed),
                        )
                    }
                }
                items(tiles.size, key = { tiles[it].key }, contentType = { "cover" }) { index ->
                    val tile = tiles[index]
                    val rowGap = if (index / 2 < tiles.lastIndex / 2) spacing.s6 else 0.dp
                    val motion = if (fieldAvailable && index < 7) tabItem(index) else Modifier
                    val coverModifier = Modifier.padding(bottom = rowGap).then(motion).then(searchArrivalModifier).then(placed)
                    WallCover(tile, playback.albumId, covers, wallSidePx, coverModifier, returnFlight) { origin ->
                        val game = tile.game
                        onAction(if (game != null) PublicAction.OpenGame(game) else PublicAction.OpenAlbum(tile.cover.id, origin))
                    }
                }
                if (trackHits.isNotEmpty()) {
                    item(key = "search-track-head", span = { GridItemSpan(maxLineSpan) }, contentType = "track-head") {
                        PressText(
                            "曲目", PressType.Section,
                            searchArrivalModifier.padding(top = spacing.s7, bottom = spacing.s2).semantics { heading() },
                        )
                    }
                    itemsIndexed(
                        trackHits,
                        key = { _, hit -> publicTrackKey("search-track", hit.album.id, hit.track.id) },
                        span = { _, _ -> GridItemSpan(maxLineSpan) },
                        contentType = { _, _ -> "search-track" },
                    ) { index, hit ->
                        SearchTrackRow(hit, searchAlbumWidth, index != trackHits.lastIndex, searchArrivalModifier) {
                            onAction(PublicAction.PlayAndOpen(PublicPlayRequest(hit.album.id, hit.track.id, resume = false)))
                        }
                    }
                }
            }
        }
        if (returnFlight != null) AlbumCoverFlight(returnFlight)
    }
}

private class InitialShelfPlacement(var delivered: Boolean = false)

@Composable
private fun PrefetchFieldSearch(tab: PublicTab, albums: List<PublicAlbum>, covers: PublicCoverCache) {
    val spacing = PressTheme.spacing
    val windowWidth = LocalConfiguration.current.screenWidthDp.dp
    val edge = with(LocalDensity.current) { ((windowWidth - spacing.margin * 2 - spacing.s4) / 2).roundToPx() }
    LaunchedEffect(tab, albums, covers, edge) {
        if (edge <= 0) return@LaunchedEffect
        val nearby = withContext(Dispatchers.Default) {
            albums.asSequence().filter(tab::includes).take(8).mapNotNull { coverRequest(it, edge) }.toList()
        }
        covers.prefetch(nearby)
    }
}

@Composable
private fun ShelfHead(
    tab: PublicTab,
    searchOpen: Boolean,
    showFieldToggle: Boolean,
    fieldSelected: Boolean,
    topInset: Dp,
    settingsGearRotation: State<Float>?,
    onAction: (PublicAction) -> Unit,
    insetHorizontally: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val spacing = PressTheme.spacing
    Row(
        modifier.fillMaxWidth()
            .padding(horizontal = if (insetHorizontally) spacing.margin else 0.dp)
            .padding(top = topInset + spacing.s5),
        horizontalArrangement = Arrangement.spacedBy(spacing.s3),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PressText(
            tab.title, PressType.Display,
            Modifier.weight(1f).offset(y = ShelfHeadingOffset).semantics { heading() },
        )
        if (showFieldToggle) {
            PublicRound(
                icon = if (fieldSelected) PublicIcon.List else PublicIcon.Field,
                description = if (fieldSelected) "切换为列表" else "切换为唱片阵列",
            ) { onAction(PublicAction.ToggleField) }
        }
        PublicRound(PublicIcon.Search, "搜索") { onAction(PublicAction.SetSearch(!searchOpen)) }
        PressRoundButton(
            onClick = { onAction(PublicAction.OpenSettings) }, contentDescription = "设置",
            responseTraceTag = SettingsOpenPressTraceTag,
        ) { color, size ->
            PublicGlyph(PublicIcon.Settings, color, size, Modifier.graphicsLayer {
                rotationZ = settingsGearRotation?.value ?: 0f
            })
        }
    }
}

@Composable
private fun PublicSearchRow(tab: PublicTab, query: String, modifier: Modifier, onQueryChange: (String) -> Unit) {
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    PressSearch(
        value = query,
        onValueChange = onQueryChange,
        placeholder = tab.searchLabel,
        modifier = modifier.fillMaxWidth().padding(top = 14.dp).focusRequester(focus),
        onClear = { onQueryChange("") },
        onSearch = { focusManager.clearFocus() },
        inputModifier = Modifier.publicQaTag("mimi.public.search.input"),
    )
    LaunchedEffect(focus) { focus.requestFocus() }
}

@Composable
private fun ShelfFilters(
    counts: Map<PublicOstView, Int>?,
    selected: PublicOstView,
    modifier: Modifier,
    onSelect: (PublicOstView) -> Unit,
) {
    val spacing = PressTheme.spacing
    val views = PublicOstView.entries
    val chips = remember(counts, selected) {
        views.map { view ->
            PressChipItem(text = "${view.title} ${counts?.get(view) ?: 0}", selected = view == selected)
        }
    }
    PressChips(
        items = chips,
        onClick = { onSelect(views[it]) },
        modifier = modifier.fillMaxWidth().padding(top = spacing.s2, bottom = spacing.s3)
            .horizontalScroll(rememberScrollState()),
        spacing = spacing.s2,
    )
}

@Composable
private fun WallCover(
    tile: WallTile,
    currentAlbumId: String?,
    covers: PublicCoverCache,
    sizePx: Int,
    modifier: Modifier,
    returnFlight: AlbumEntrance?,
    onClick: (AlbumCoverAnchor?) -> Unit,
) {
    val spacing = PressTheme.spacing
    val placement = remember(tile.cover.id) { CoverPlacement(tile.cover.id) }
    val cover by covers.observe(coverRequest(tile.cover, sizePx))
    Column(modifier.fillMaxWidth().publicPress { onClick(placement.capture(cover)) }) {
        PublicSleeve(
            tile.cover, cover, Modifier.fillMaxWidth().aspectRatio(1f)
                .placedFlightCover(placement, returnFlight?.targetFor(tile.cover.id)),
        )
        PressText(
            tile.title, PressType.Row, Modifier.padding(top = spacing.s3),
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        val current = currentAlbumId in tile.albumIds
        val meta = Modifier.fillMaxWidth().padding(top = spacing.s1)
        Row(
            if (current) meta.publicCurrentDot(tile.cover) else meta,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.s2),
        ) {
            if (current) Spacer(Modifier.width(PublicCurrentDotSize))
            PressText(tile.meta, PressType.Meta, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun SearchTrackRow(
    hit: PublicTrackMatch,
    albumTitleWidth: Dp,
    divider: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier.fillMaxWidth().height(TrackRowHeight).publicPress(onClick = onClick).publicDivider(divider),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PressText(hit.track.title, PressType.Body, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        PressText(
            hit.album.displayTitle, PressType.Meta, Modifier.widthIn(max = albumTitleWidth),
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PrefetchWall(
    grid: LazyGridState,
    tiles: WallTiles,
    covers: PublicCoverCache,
    wallSidePx: Int,
    albumSidePx: Int,
    sceneSidePx: Int,
    allowed: Boolean,
) {
    LaunchedEffect(grid, tiles, covers, wallSidePx, albumSidePx, sceneSidePx, allowed) {
        if (!allowed || tiles.isEmpty()) return@LaunchedEffect
        snapshotFlow {
            if (grid.isScrollInProgress) null
            else {
                val visible = grid.layoutInfo.visibleItemsInfo
                val first = (visible.firstOrNull()?.index?.minus(1) ?: 0).coerceIn(0, tiles.lastIndex)
                val last = (visible.lastOrNull()?.index?.minus(1) ?: 5).coerceIn(first, tiles.lastIndex)
                first..last
            }
        }.collectLatest { visible ->
            if (visible == null) return@collectLatest
            val ahead = visible.first..minOf(tiles.lastIndex, visible.last + 20)
            val behind = maxOf(0, visible.first - 6) until visible.first
            val requests = withContext(Dispatchers.Default) {
                buildList {
                    for (i in visible) coverRequest(tiles[i].cover, wallSidePx)?.let(::add)
                    for (i in visible) {
                        val tile = tiles[i]
                        coverRequest(tile.cover, albumSidePx)?.let(::add)
                        tile.albums.take(5).forEach { album -> coverRequest(album, sceneSidePx)?.let(::add) }
                    }
                    for (i in (visible.last + 1)..ahead.last) coverRequest(tiles[i].cover, wallSidePx)?.let(::add)
                    for (i in behind) coverRequest(tiles[i].cover, wallSidePx)?.let(::add)
                }
            }
            covers.prefetch(requests)
        }
    }
}

internal data class WallTile(
    val key: String,
    val title: String,
    val meta: String,
    val albums: List<PublicAlbum>,
    val game: String? = null,
) {
    val albumIds = albums.mapTo(HashSet()) { it.id }
    val cover = albums.first()
}

internal class WallTiles(private val tiles: List<WallTile>, private val ordinals: IntArray? = null) {
    val size: Int get() = ordinals?.size ?: tiles.size
    val lastIndex: Int get() = size - 1

    fun isEmpty(): Boolean = size == 0
    operator fun get(index: Int): WallTile = tiles[ordinals?.get(index) ?: index]
}

private val EmptyWall = WallTiles(emptyList())

// Chrome's centered serif baseline sits two device pixels higher at the reference density.
internal val ShelfHeadingOffset = (-2f / 3f).dp

internal class ShelfCatalog(val tab: PublicTab, source: List<PublicAlbum>, val loadedForInitialPlacement: Boolean) {
    val albums = source.filter(tab::includes)
    private val tiles = albums.map { album ->
        WallTile("album:${album.id}", album.displayTitle, album.metadata(), listOf(album))
    }
    private val all = WallTiles(tiles)
    private val favorites = WallTiles(tiles.filter { it.cover.favorite })
    private val games = WallTiles(
        if (tab != PublicTab.Ost) emptyList() else albums.byGame().map { (name, works) ->
            if (works.size == 1) {
                val album = works.single()
                WallTile("album:${album.id}", name, album.metadata(), works)
            } else {
                WallTile("game:$name", name, "${works.size} 张专辑 · ${works.sumOf { it.tracks.size }} 首", works, name)
            }
        },
    )
    val counts = mapOf(
        PublicOstView.Games to games.size,
        PublicOstView.Albums to all.size,
        PublicOstView.Favorites to favorites.size,
    )

    fun wall(searching: Boolean, view: PublicOstView, ordinals: IntArray?): WallTiles {
        if (searching) return if (ordinals != null) WallTiles(tiles, ordinals) else all
        if (tab != PublicTab.Ost) return all
        return when (view) {
            PublicOstView.Games -> games
            PublicOstView.Albums -> all
            PublicOstView.Favorites -> favorites
        }
    }

    fun recent(currentAlbumId: String?): List<PublicAlbum> = if (tab != PublicTab.Ost) emptyList() else albums
        .filter { it.tracks.isNotEmpty() && (it.lastPlayedMs > 0L || it.id == currentAlbumId) }
        .sortedWith(compareByDescending<PublicAlbum> { it.lastPlayedMs }.thenByDescending { it.id == currentAlbumId })
        .take(5)
}

private fun PublicTab.includes(album: PublicAlbum): Boolean = when (this) {
    PublicTab.Ost -> album.kind == PublicAlbumKind.Ost
    PublicTab.Ambient -> album.kind == PublicAlbumKind.Ambient
    PublicTab.Favorites -> album.favorite
}

private class IndexedShelf(val shelf: ShelfCatalog, val index: PublicSearchIndex)
private class ShelfSearchResult(val shelf: ShelfCatalog, val query: String, val matches: PublicMatches)
