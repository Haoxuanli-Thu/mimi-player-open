package app.mimi.player.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import app.mimi.player.field.ui.FieldNow
import app.mimi.player.field.ui.FieldOpen
import app.mimi.player.field.ui.FieldPlay
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.public.AlbumCoverAnchor
import app.mimi.player.ui.public.PublicAction
import app.mimi.player.ui.public.PublicAlbum
import app.mimi.player.ui.public.PublicCoverCache
import app.mimi.player.ui.public.PublicPlayback
import app.mimi.player.ui.public.PublicShelf
import app.mimi.player.ui.public.PublicTab

@Composable
internal fun MimiScreenScope.PublicFieldShelf(
    tab: PublicTab,
    albums: List<PublicAlbum>,
    playback: PublicPlayback,
    covers: PublicCoverCache,
    searchOpen: Boolean,
    initialContentLoaded: Boolean,
    onInitialContentPlaced: () -> Unit,
    returningCover: AlbumCoverAnchor? = null,
    onReturnCoverFinished: () -> Unit = {},
    onFieldPlay: (FieldPlay) -> Unit,
    onAction: (PublicAction) -> Unit,
) {
    val covered by cover.isCovered.collectAsState()
    var headBottom by remember(tab) { mutableFloatStateOf(Float.NaN) }
    val density = LocalDensity.current
    val top = with(density) { windowInsets.getTop(this).toDp() }
    val bottom = with(density) { windowInsets.getBottom(this).toDp() }
    val dark = PressTheme.colors.dark
    val deck = LocalFieldDeck.current
    val fields = deck?.session
    val fieldSelected = deck?.library(entry) != null
    val display = if (fieldSelected) fields?.displayFor(entry) else null
    val showField = fieldSelected && display?.catalog?.isEmpty != true
    if (display != null) SideEffect {
        display.chromeOnly = showField && !searchOpen && returningCover == null
    }
    if (fieldSelected && fields != null && fields.custom) {
        if (searchOpen) androidx.compose.runtime.LaunchedEffect(Unit) { onAction(PublicAction.SetSearch(false)) }
        if (display?.catalog?.isEmpty == true && initialContentLoaded) SideEffect { onInitialContentPlaced() }
        ScopedField(
            session = fields, now = FieldNow(playback.albumId, playback.trackId, playback.playing),
            dark = dark, headBottomInWindow = headBottom, active = true, onPlay = onFieldPlay,
            onOpen = { requested ->
                when (requested) {
                    is FieldOpen.Album -> onAction(PublicAction.OpenAlbum(requested.projectId))
                    is FieldOpen.Game -> onAction(PublicAction.OpenGame(requested.name, requested.sceneProjectId))
                    is FieldOpen.Work -> Unit
                }
            },
        )
        return
    }
    PublicShelf(
        tab = tab,
        albums = albums,
        playback = playback,
        covers = covers,
        onAction = onAction,
        searchOpen = searchOpen,
        fieldContent = if (fields == null) null else ({
            ScopedField(
                session = fields,
                now = FieldNow(playback.albumId, playback.trackId, playback.playing),
                dark = dark,
                headBottomInWindow = headBottom,
                active = !searchOpen,
                onPlay = onFieldPlay,
                onOpen = { requested ->
                    when (requested) {
                        is FieldOpen.Album -> onAction(PublicAction.OpenAlbum(requested.projectId))
                        is FieldOpen.Game -> onAction(PublicAction.OpenGame(requested.name, requested.sceneProjectId))
                        is FieldOpen.Work -> Unit
                    }
                },
            )
        }),
        fieldSelected = showField,
        fieldAvailable = mode == LibraryMode.ThreeDimensional,
        sharedFieldSurface = true,
        initialContentLoaded = initialContentLoaded,
        onInitialContentPlaced = onInitialContentPlaced,
        artworkPrefetchAllowed = !covered && !pageTransitionRunning.value,
        topInset = top,
        bottomInset = bottom,
        settingsGearRotation = settingsGearRotation,
        onFieldHeaderBottomInWindowPx = { headBottom = it },
        tabHeader = this::tabHeader,
        tabItem = this::tabItem,
        returningCover = returningCover,
        onReturnCoverFinished = onReturnCoverFinished,
    )
}
