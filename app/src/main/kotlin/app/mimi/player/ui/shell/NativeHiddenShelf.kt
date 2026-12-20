package app.mimi.player.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import app.mimi.player.core.MimiCore
import app.mimi.player.field.ui.FieldNow
import app.mimi.player.field.ui.FieldOpen
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.public.HiddenAction
import app.mimi.player.ui.public.HiddenFieldShelf
import app.mimi.player.ui.public.HiddenLibraryUi
import app.mimi.player.ui.queue.PaperSheetState
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@Composable
internal fun MimiScreenScope.NativeHiddenShelf(
    core: MimiCore,
    library: HiddenLibraryUi,
    favoritesOnly: Boolean,
    onToggleField: () -> Unit,
    selectionSheet: PaperSheetState,
    onSelectionModeChanged: (Boolean) -> Unit,
) {
    val commands = rememberCoroutineScope()
    val preferences by core.settings.preferences.collectAsState()
    val deck = LocalFieldDeck.current
    val fields = deck?.session
    val custom = deck?.library(entry) != null && fields?.custom == true
    val fieldSelected = custom || deck?.library(entry) != null && fields?.displayFor(entry)?.catalog?.isEmpty != true
    val source = library.playback
    val nowFlow = remember(source) {
        source.map { FieldNow(it.workId, it.trackId, it.playRequested) }.distinctUntilChanged()
    }
    val now by nowFlow.collectAsState(source.value.let { FieldNow(it.workId, it.trackId, it.playRequested) })
    val covered by cover.isCovered.collectAsState()
    var searching by rememberSaveable { mutableStateOf(false) }
    var headBottom by remember { mutableFloatStateOf(Float.NaN) }
    val density = LocalDensity.current
    val top = with(density) { windowInsets.getTop(this).toDp() }
    val bottom = with(density) { windowInsets.getBottom(this).toDp() }
    val dark = PressTheme.colors.dark

    fun openWork(workId: String, trackId: String?, locateTrack: Boolean = false) {
        if (library.work(workId) != null) navigator.push(Route.Work(workId, trackId, locateTrack))
    }

    HiddenFieldShelf(
        library = library,
        favoritesOnly = favoritesOnly,
        onAction = { action ->
            if (!library.isOpen) return@HiddenFieldShelf
            when (action) {
                is HiddenAction.OpenWork -> openWork(action.workId, action.trackId, locateTrack = action.trackId != null)
                is HiddenAction.PlayTrack -> commands.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                    core.playback.play(action.workId, action.trackId, action.positionMs)
                    openWork(action.workId, action.trackId)
                }
                is HiddenAction.SetSearch -> searching = action.open
                HiddenAction.Import -> selectionSheet.show("导入作品") {
                    app.mimi.player.ui.public.ImportSheet(core.transfers)
                }
                HiddenAction.Lock -> commands.launch { core.hidden.lock() }
                HiddenAction.OpenFilters -> Unit // Handled by the shelf with its live query and catalog.
                HiddenAction.OpenSettings -> navigator.openSettings()
                HiddenAction.ToggleField -> onToggleField()
            }
        },
        columns = preferences.libraryColumns,
        searchOpen = searching,
        fieldContent = if (fields == null) null else ({
            ScopedField(
                session = fields,
                now = now,
                dark = dark,
                headBottomInWindow = headBottom,
                active = !searching,
                onPlay = { requested ->
                    val work = library.work(requested.projectId) ?: return@ScopedField
                    val track = work.track(requested.trackId) ?: return@ScopedField
                    val live = source.value
                    val current = live.workId == work.id && live.trackId == track.id
                    if (requested.fromSleeve) navigator.push(Route.Player(Space.Hidden))
                    commands.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                        if (current) {
                            if (!requested.fromSleeve || !live.playRequested) core.playback.toggle()
                        } else {
                            if (!requested.fromSleeve && core.media.hasTrackVideo(work.id, track.id)) {
                                openWork(work.id, track.id, locateTrack = true)
                            }
                            val resume = work.resume?.takeIf { it.trackId == track.id }?.positionMs ?: 0L
                            core.playback.play(work.id, track.id, resume)
                        }
                    }
                },
                onOpen = { requested ->
                    if (requested is FieldOpen.Work) openWork(requested.projectId, requested.trackId, locateTrack = true)
                },
            )
        }),
        fieldSelected = fieldSelected,
        immersive = custom,
        fieldInteractive = interactive,
        fieldAvailable = mode == LibraryMode.ThreeDimensional,
        sharedFieldSurface = true,
        artworkPrefetchAllowed = !covered && !pageTransitionRunning.value,
        topInset = top,
        bottomInset = bottom,
        settingsGearRotation = settingsGearRotation,
        onFieldHeaderBottomInWindowPx = { headBottom = it },
        onFieldFilter = { ids -> if (library.isOpen) fields?.filterWorks(favoritesOnly, ids) },
        selectionSheet = selectionSheet,
        onSelectionModeChanged = { selecting ->
            if (selecting && fields != null && fields.displayed?.entry == entry) fields.suspendIfStarted()
            onSelectionModeChanged(selecting)
        },
    )
}
