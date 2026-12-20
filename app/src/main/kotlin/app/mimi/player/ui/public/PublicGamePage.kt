package app.mimi.player.ui.public

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.mimi.player.ui.press.PressText
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.PressType
import kotlinx.coroutines.flow.collectLatest

@Composable
fun PublicGamePage(
    game: String,
    albums: List<PublicAlbum>,
    playback: PublicPlayback,
    covers: PublicCoverCache,
    onAction: (PublicAction) -> Unit,
    modifier: Modifier = Modifier,
    initialAlbumId: String? = null,
    artworkPrefetchAllowed: Boolean = true,
    topInset: Dp = 0.dp,
    bottomInset: Dp = 0.dp,
    returningCover: AlbumCoverAnchor? = null,
    onReturnCoverFinished: () -> Unit = {},
) {
    val spacing = PressTheme.spacing
    val returnFlight = rememberAlbumReturn(returningCover, onReturnCoverFinished)
    WarmAlbumEntranceFace(artworkPrefetchAllowed)
    val sections = remember(game, albums) {
        val works = albums.filter {
            it.kind == PublicAlbumKind.Ost && it.game.ifEmpty { it.displayTitle } == game
        }.sortedBy(PublicAlbum::albumOrder)
        var row = 1
        works.mapIndexed { index, album ->
            if (index > 0) row += 1
            GameSection(album, row).also { row += album.tracks.size + 1 }
        }
    }
    val initialScene = rememberSaveable(game, initialAlbumId) { (initialAlbumId ?: playback.albumId).orEmpty() }
    val target = sections.indexOfFirst { it.album.id == initialScene }
    val initialRow = if (target > 0) sections[target].row else 0
    val list = rememberLazyListState(initialFirstVisibleItemIndex = initialRow)
    var jumped by rememberSaveable(game, initialAlbumId) { mutableStateOf(sections.isNotEmpty()) }
    LaunchedEffect(game, initialAlbumId, initialRow, sections.isNotEmpty()) {
        if (!jumped && sections.isNotEmpty()) {
            list.scrollToItem(initialRow)
            jumped = true
        }
    }
    val density = LocalDensity.current
    val sceneSidePx = with(density) { SceneCoverSize.roundToPx() }
    val albumSidePx = with(density) { AlbumCoverSize.roundToPx() }
    LaunchedEffect(list, sections, covers, sceneSidePx, albumSidePx, artworkPrefetchAllowed) {
        if (sections.isEmpty() || !artworkPrefetchAllowed) return@LaunchedEffect
        snapshotFlow {
            if (list.isScrollInProgress) null
            else sections.indexOfLast { it.row <= list.firstVisibleItemIndex }.coerceAtLeast(0)
        }.collectLatest { visibleScene ->
            if (visibleScene == null) return@collectLatest
            val nearby = sections.subList(visibleScene, minOf(sections.size, visibleScene + 6))
            covers.prefetch(
                nearby.mapNotNull { coverRequest(it.album, sceneSidePx) } +
                    nearby.mapNotNull { coverRequest(it.album, albumSidePx) },
            )
        }
    }

    Box(modifier.fillMaxSize().coverFlightStage(returnFlight)) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().traceTrackScroll(list, "game-album-scroll")
                .publicQaTag("mimi.public.game.tracks"),
            state = list,
            contentPadding = PaddingValues(
                start = spacing.margin,
                end = spacing.margin,
                top = topInset + PressTheme.sizes.roundButton + 20.dp,
                bottom = PressTheme.sizes.tabsClear(bottomInset) + spacing.s3 + spacing.s8,
            ),
        ) {
            item(key = "game-header", contentType = "head") {
                GameHead(game, sections)
            }
            for ((index, section) in sections.withIndex()) {
                val album = section.album
                if (index > 0) {
                    item(key = "scene-gap:${album.id}", contentType = "gap") {
                        Spacer(Modifier.height(spacing.s6))
                    }
                }
                item(key = "scene:${album.id}", contentType = "scene") {
                    SceneHead(game, album, covers, sceneSidePx, returnFlight) { origin ->
                        onAction(PublicAction.OpenAlbum(album.id, origin))
                    }
                }
                itemsIndexed(
                    album.tracks,
                    key = { _, track -> publicTrackKey("scene-track", album.id, track.id) },
                    contentType = { _, _ -> "track" },
                ) { trackIndex, track ->
                    val current = playback.albumId == album.id && playback.trackId == track.id
                    val tint = publicTint(album)
                    PublicTrackRow(
                        track, trackIndex + 1, current, playback.playing && artworkPrefetchAllowed,
                        tint, trackIndex != album.tracks.lastIndex,
                    ) {
                        onAction(PublicAction.PlayAndOpen(PublicPlayRequest(album.id, track.id, resume = false)))
                    }
                }
            }
        }
        PublicTopBar(topInset, "返回原声架", { onAction(PublicAction.Back) })
        if (returnFlight != null) AlbumCoverFlight(returnFlight)
    }
}

private data class GameSection(val album: PublicAlbum, val row: Int)

@Composable
private fun GameHead(game: String, sections: List<GameSection>) {
    val spacing = PressTheme.spacing
    val label = remember(sections) {
        val count = sections.sumOf { it.album.tracks.size }
        val duration = sections.sumOf { it.album.totalDuration() }
        listOfNotNull(
            "${sections.size} 张专辑", "$count 首",
            duration.takeIf { it > 0 }?.let(::publicDuration),
        ).joinToString(" · ")
    }
    Column(
        Modifier.fillMaxWidth().padding(top = spacing.s1, bottom = spacing.s4),
        verticalArrangement = Arrangement.spacedBy(spacing.s2),
    ) {
        PressText(label, PressType.Label)
        PressText(game, PressType.Title, Modifier.semantics { heading() })
    }
}

@Composable
private fun SceneHead(
    game: String,
    album: PublicAlbum,
    covers: PublicCoverCache,
    sidePx: Int,
    returnFlight: AlbumEntrance?,
    onClick: (AlbumCoverAnchor?) -> Unit,
) {
    val spacing = PressTheme.spacing
    val image by covers.observe(coverRequest(album, sidePx), allowSizeFallback = true)
    val placement = remember(album.id) { CoverPlacement(album.id) }
    val meta = remember(album.tracks, album.kind) { album.metadata() }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).publicClick {
            onClick(placement.capture(image))
        }.padding(vertical = spacing.s2),
        horizontalArrangement = Arrangement.spacedBy(spacing.s3),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PublicSleeve(
            album, image, Modifier.size(SceneCoverSize).placedFlightCover(placement, returnFlight?.targetFor(album.id)),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            PressText(
                album.sceneTitle(game), PressType.Section, Modifier.semantics { heading() },
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            PressText(meta, PressType.Label)
        }
    }
}
