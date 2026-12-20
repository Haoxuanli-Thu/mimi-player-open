package app.mimi.player.ui.shell

import app.mimi.player.field.scenes.*

import app.mimi.player.ui.settings.SyncDetailsDialog

import android.os.Trace
import app.mimi.player.ui.settings.showRemoteSettings
import android.util.Size
import android.widget.Toast
import androidx.activity.compose.ReportDrawnWhen
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import app.mimi.player.BuildConfig
import app.mimi.player.core.LibraryStyle
import app.mimi.player.core.MimiCore
import app.mimi.player.core.Space as CoreSpace
import app.mimi.player.core.Theme
import app.mimi.player.core.Work
import app.mimi.player.field.render.FieldFonts
import app.mimi.player.field.scenes.LocalSceneSelection
import app.mimi.player.field.scenes.rememberSceneSelection
import app.mimi.player.field.render.FieldHwuiWarmup
import app.mimi.player.field.ui.FieldMemory
import app.mimi.player.field.ui.FieldNow
import app.mimi.player.field.ui.LocalFieldDigitMeasurer
import app.mimi.player.field.ui.FieldPlay
import app.mimi.player.ui.copy.Copy
import app.mimi.player.ui.hidden.unlock.HiddenUnlock
import app.mimi.player.ui.player.MiniPlayer
import app.mimi.player.ui.player.PlayerDiscArtwork
import app.mimi.player.ui.player.PlayerFlightOrigin
import app.mimi.player.ui.player.PlayerModel
import app.mimi.player.ui.player.recordPlayerHwuiWarmup
import app.mimi.player.ui.player.rememberPreparedPublicPlayerDisc
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.PressSpring
import app.mimi.player.ui.public.AlbumCoverAnchor
import app.mimi.player.ui.public.AlbumDownloads
import app.mimi.player.ui.public.AlbumOfflineSheet
import app.mimi.player.ui.public.PublicAction
import app.mimi.player.ui.public.PublicAlbumPage
import app.mimi.player.ui.public.PublicGamePage
import app.mimi.player.ui.public.PublicPlayRequest
import app.mimi.player.ui.public.PublicTab
import app.mimi.player.ui.public.coverRequest
import app.mimi.player.ui.public.hiddenWorkTitle
import app.mimi.player.ui.public.playPublic
import app.mimi.player.ui.public.rememberHiddenLibraryUi
import app.mimi.player.ui.public.rememberPublicLibraryUi
import app.mimi.player.ui.public.rememberPublicNowPlayingTint
import app.mimi.player.ui.queue.PaperSheetStyle
import app.mimi.player.ui.queue.PublicMoreSheet
import app.mimi.player.ui.queue.paperSheetBackdrop
import app.mimi.player.ui.queue.recordQueueHwuiWarmup
import app.mimi.player.ui.queue.rememberPaperSheetState
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** Configured root. Backend commands and artwork go through the scoped core. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun MimiNativeApp(
    core: MimiCore,
    modifier: Modifier = Modifier,
    darkOverride: Boolean? = null,
    onPublicFrame: (Long) -> Unit = {},
) {
    val navigator = rememberCoreNavigator(core)
    val context = LocalContext.current
    LaunchedEffect(core) {
        core.playback.state.map { it.error }.distinctUntilChanged().collect { message ->
            if (message.isNotEmpty()) android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    val roomCommands = rememberCoroutineScope()
    val scopeChanges = remember(navigator) {
        navigator.state.map { it.space to it.privacyGeneration }.distinctUntilChanged()
    }
    val currentScope by scopeChanges.collectAsState(navigator.state.value.let { it.space to it.privacyGeneration })
    val (space, privacyGeneration) = currentScope
    val privacy by core.hidden.privacy.collectAsState()
    var unlockVisible by remember(core) { mutableStateOf(false) }
    var transferChallenge by remember(core) { mutableStateOf<app.mimi.player.core.PrivacyOptions?>(null) }
    val transferContext = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(core, transferContext) {
        core.notices.collect { notice ->
            val options = when (notice) {
                is app.mimi.player.core.Notice.ImportAuthentication -> notice.options
                is app.mimi.player.core.Notice.ExportAuthentication -> notice.options
                app.mimi.player.core.Notice.Exported -> {
                    android.widget.Toast.makeText(transferContext, "字幕已导出", android.widget.Toast.LENGTH_SHORT).show()
                    return@collect
                }
                else -> return@collect
            }
            if (core.hidden.privacy.value.space == CoreSpace.PUBLIC) {
                transferChallenge = options
                unlockVisible = true
            }
        }
    }
    var entryVeil by remember(core) { mutableStateOf<HiddenEntryVeil?>(null) }
    LaunchedEffect(privacy.space, privacy.epoch) {
        val current = entryVeil
        if (current != null && core.hidden.privacy.value.let { it.space != CoreSpace.HIDDEN || it.epoch != current.epoch }) {
            entryVeil = null
        }
    }
    val preferences by core.settings.preferences.collectAsState()
    val dark = darkOverride ?: when (preferences.theme) {
        Theme.DARK -> true
        Theme.LIGHT -> false
        Theme.SMART -> space == Space.Hidden
    }
    val mode = when (preferences.libraryStyle) {
        LibraryStyle.FIELD -> LibraryMode.ThreeDimensional
        LibraryStyle.CLASSIC -> LibraryMode.Classic
    }
    PressTheme(dark = dark) {
        val resources = PressTheme.resources
        if (resources == null) {
            Box(modifier.fillMaxSize().background(PressTheme.colors.canvas))
        } else {
            val fonts = remember(resources) {
                FieldFonts(resources.serif, resources.fieldItalic, resources.mono600, resources.mono500)
            }
            val screenDensity = LocalDensity.current
            val density = screenDensity.density
            val direction = LocalLayoutDirection.current
            val hostView = LocalView.current
            val insets = WindowInsets.safeDrawing
            val appResources = LocalContext.current.applicationContext.resources
            LaunchedEffect(density, fonts) {
                withFrameNanos { }
                withFrameNanos { }
                val width = hostView.width - insets.getLeft(screenDensity, direction) - insets.getRight(screenDensity, direction)
                val height = hostView.height - insets.getTop(screenDensity) - insets.getBottom(screenDensity)
                FieldHwuiWarmup.schedule(
                    density,
                    fonts,
                    recordExtra = { canvas, scale ->
                        recordPlayerHwuiWarmup(canvas, scale)
                        recordShellHwuiWarmup(canvas, scale, appResources)
                    },
                    recordAdditional = ::recordQueueHwuiWarmup,
                    additionalViewport = if (width > 0 && height > 0) Size(width, height) else null,
                )
            }
            val context = LocalContext.current.applicationContext
            var hiddenFieldShown by rememberSaveable(privacy.epoch) { mutableStateOf(true) }
            val selection = rememberSceneSelection(privacy.space == CoreSpace.HIDDEN, privacy.epoch,
                canChange = { core.hidden.privacy.value.let { it.epoch == privacy.epoch && it.space == privacy.space } },
            ) {
                if (privacy.space == CoreSpace.HIDDEN) hiddenFieldShown = true
                else if (!core.settings.preferences.value.publicFieldVisible) roomCommands.launch {
                    if (core.hidden.privacy.value.space == CoreSpace.PUBLIC) core.settings.setPublicFieldVisible(true)
                }
            }
            // Changing the set must not reset a deep pick to row zero. The private part of
            // this in-memory map expires with its room, even if that also changes the renderer.
            val shelfMemory = remember(core) { FieldMemory() }
            DisposableEffect(shelfMemory, privacy.space, privacy.epoch) {
                onDispose { shelfMemory.clearHidden() }
            }
            val fields = remember(core, context, fonts, selection.value, shelfMemory) {
                FieldSession(context, core, fonts, selection.value, shelfMemory)
            }
            DisposableEffect(fields) { onDispose { fields.close() } }
            val probe = if (BuildConfig.BUILD_TYPE == "qa" && !fields.custom) FieldReplayProbe.current.collectAsState().value else null
            DisposableEffect(fields, probe) {
                probe?.attach(fields.renderer)
                onDispose { probe?.detach(fields.renderer) }
            }
            LaunchedEffect(fields, privacy.epoch, privacy.space) { fields.changeScope(privacy.space, privacy.epoch) }
            val snapshot = core.library.state.collectAsState()
            val fieldSelected = mode == LibraryMode.ThreeDimensional &&
                if (privacy.space == CoreSpace.HIDDEN) hiddenFieldShown else preferences.publicFieldVisible
            // Default preferences select 3D before the persisted choice is known. Do not create
            // the GL thread or its SurfaceView for a Classic launch. Keep it after the first use.
            var surfaceAttached by remember(fields) { mutableStateOf(false) }
            val showSurface = surfaceAttached || (fieldSelected && snapshot.value.loaded)
            if (showSurface && !surfaceAttached) SideEffect { surfaceAttached = true }
            val deck = remember(fields, snapshot, privacy.space, privacy.epoch, fieldSelected) {
                FieldDeck(fields, snapshot, privacy.space, privacy.epoch, fieldSelected)
            }
            val initialPublic = remember(navigator) { navigator.state.value.space == Space.Public }
            val visibleRoute = navigator.state.collectAsState()
            if(fieldSelected)SceneBars(selection.value,dark,visibleRoute.value.top.route)
            val classicPlaced = remember(navigator) { mutableStateOf<NavEntry?>(null) }
            ReportDrawnWhen {
                val top = visibleRoute.value.top
                !initialPublic || classicPlaced.value == top || fields.displayed?.let {
                    it.entry == top && it.scope == CoreSpace.PUBLIC && it.epoch == privacy.epoch && it.scene != null
                } == true
            }
            val unlockSheet = rememberPaperSheetState()
            val acknowledge by rememberUpdatedState(onPublicFrame)
            LaunchedEffect(navigator, privacyGeneration, space, privacy.epoch, privacy.space) {
                if (space != Space.Public || privacy.space != CoreSpace.PUBLIC) return@LaunchedEffect
                val epoch = privacy.epoch
                withFrameNanos { }
                if (navigator.state.value.space == Space.Public &&
                    core.hidden.privacy.value.let { it.space == CoreSpace.PUBLIC && it.epoch == epoch }
                ) acknowledge(epoch)
            }
            val viewport = if (BuildConfig.BUILD_TYPE == "qa") {
                modifier.semantics { testTagsAsResourceId = true }
            } else modifier
            Box(viewport.fillMaxSize()) {
                Box(Modifier.matchParentSize().paperSheetBackdrop(unlockSheet)
                    .then(if (unlockVisible) InactiveSurface else Modifier)) {
                    if (showSurface && !fields.custom) SharedFieldWindow(fields, privacy.space, privacy.epoch, Modifier.matchParentSize())
                    val digits = if (fieldSelected) androidx.compose.ui.text.rememberTextMeasurer(cacheSize = 20) else null
                    CompositionLocalProvider(
                        LocalFieldDeck provides deck, LocalFieldReplayProbe provides probe,
                        LocalSceneSelection provides selection,
                        LocalFieldDigitMeasurer provides digits,
                    ) {
                        CaseHost(core, navigator) {
                            PublicStack(core, navigator, space, privacyGeneration,
                                dark, mode, Modifier.matchParentSize(),
                                onToggleField = {
                                    roomCommands.launch {
                                        val visible = core.settings.preferences.value.publicFieldVisible
                                        core.settings.setPublicFieldVisible(!visible)
                                    }
                                },
                                onToggleHiddenField = { hiddenFieldShown = !hiddenFieldShown },
                                onClassicPlaced = { classicPlaced.value = it },
                            ) {
                                if (core.hidden.privacy.value.space == CoreSpace.PUBLIC) unlockVisible = true
                            }
                        }
                    }
                }
                if (unlockVisible) {
                    HiddenUnlock(
                        core = core,
                        sheetState = unlockSheet,
                        prepared = transferChallenge,
                        onUnlocked = { origin ->
                            val live = core.hidden.privacy.value
                            if (live.space == CoreSpace.HIDDEN) entryVeil = HiddenEntryVeil(live.epoch, origin)
                            unlockVisible = false
                            transferChallenge = null
                        },
                        onDismiss = { unlockVisible = false; transferChallenge = null },
                    )
                }
                if (privacy.space == CoreSpace.PUBLIC && !unlockVisible) SyncDetailsDialog(core.remote)
                val veil = entryVeil
                if (veil != null && privacy.space == CoreSpace.HIDDEN && privacy.epoch == veil.epoch) {
                    HiddenRoomVeil(veil) { if (entryVeil == veil) entryVeil = null }
                }
            }
        }
    }
}

@Composable
private fun PublicStack(
    core: MimiCore,
    navigator: Navigator,
    space: Space,
    privacyGeneration: Long,
    dark: Boolean,
    mode: LibraryMode,
    modifier: Modifier,
    onToggleField: () -> Unit,
    onToggleHiddenField: () -> Unit,
    onClassicPlaced: (NavEntry) -> Unit,
    onOpenHidden: () -> Unit,
) {
    val commands = rememberCoroutineScope()
    val dockRotorId = if (BuildConfig.BUILD_TYPE == "qa") "dock-disc" else null
    val openHidden = rememberUpdatedState(onOpenHidden)
    val paperSheet = key(space, privacyGeneration) { rememberPaperSheetState() }
    if (space == Space.Hidden) app.mimi.player.ui.public.ImportEvents(core, paperSheet)
    val selectionEntry = remember(space, privacyGeneration) { mutableStateOf<Long?>(null) }
    val settings = remember(core, paperSheet) { coreSettings(core, paperSheet) { openHidden.value() } }
    val flights = remember(navigator, space, privacyGeneration) { RouteFlights() }
    val caseFlight = LocalCaseFlight.current
    val playerDeck = remember(core, space, privacyGeneration) { PublicPlayerDeck(core.playback.state) }
    val followHiddenCaptions = rememberSaveable(privacyGeneration) { mutableStateOf(true) }
    DisposableEffect(navigator, flights) {
        val beforePop = flights::returnAlbum
        navigator.beforePagePop = beforePop
        onDispose { if (navigator.beforePagePop === beforePop) navigator.beforePagePop = null }
    }
    val public = rememberPublicLibraryUi(core)
    val hidden = if (space == Space.Hidden) rememberHiddenLibraryUi(core) else null
    val hiddenNow = if (hidden != null) {
        val source = hidden.playback
        val cursor = remember(source) {
            source.map { FieldNow(it.workId, it.trackId, it.playRequested) }.distinctUntilChanged()
        }
        cursor.collectAsState(source.value.let { FieldNow(it.workId, it.trackId, it.playRequested) }).value
    } else null
    val hiddenWork = hiddenNow?.projectId?.let { hidden?.work(it) }
    val currentHidden = rememberUpdatedState(hidden)
    val currentHiddenWork = rememberUpdatedState(hiddenWork?.id)
    val snapshot by core.library.state.collectAsState()
    val albumRoutes = remember(navigator) {
        navigator.state.map { (it.page.route as? Route.Album)?.id }.distinctUntilChanged()
    }
    val focusedAlbumId by albumRoutes.collectAsState((navigator.state.value.page.route as? Route.Album)?.id)
    val focusedWork = remember(snapshot.epoch, snapshot.revision, focusedAlbumId) {
        if (snapshot.space == CoreSpace.PUBLIC) focusedAlbumId?.let(snapshot::work) else null
    }
    val playingWork = remember(snapshot.epoch, snapshot.revision, public.playback.albumId) {
        if (snapshot.space == CoreSpace.PUBLIC) public.playback.albumId?.let(snapshot::work) else null
    }
    val queues = remember(core, space, privacyGeneration) { mutableMapOf<String, PlayerQueueSource>() }
    fun queueFor(work: Work): PlayerQueueSource = caseFlight?.prepared?.queue?.takeIf { it.source === work.tracks }
        ?: queues[work.id]?.takeIf { it.source === work.tracks }
        ?: PlayerQueueSource(work.tracks).also { queues[work.id] = it }

    val playerQueue = playingWork?.let(::queueFor)
    val focusedQueue = focusedWork?.let(::queueFor)
    SideEffect { queues.keys.retainAll(listOfNotNull(playingWork?.id, focusedWork?.id).toSet()) }
    LaunchedEffect(playerQueue) { playerQueue?.prepare() }
    LaunchedEffect(focusedQueue) { if (focusedQueue !== playerQueue) focusedQueue?.prepare() }
    val playingAlbum = public.album(public.playback.albumId)
    val focusedAlbum = public.album(focusedAlbumId)
    val density = LocalDensity.current
    val coverEdge = with(density) { 352.dp.roundToPx() }
    val staged = caseFlight?.prepared?.takeIf {
        it.request.projectId == playingWork?.id && it.request.trackId == public.playback.trackId &&
            it.work.cover == playingWork?.cover && it.work.tracks === playingWork?.tracks
    }?.model
    val coverRequest = remember(playingAlbum, coverEdge, staged?.cover) {
        if (staged?.cover != null) null else playingAlbum?.let { coverRequest(it, coverEdge) }
    }
    val cached by public.covers.observe(coverRequest, allowSizeFallback = true)
    val cover = staged?.cover ?: cached
    LaunchedEffect(coverRequest, public.covers, flights) {
        if (coverRequest == null) return@LaunchedEffect
        withFrameNanos { }
        snapshotFlow { flights.launch?.origin == null || flights.progress.floatValue >= 1f }.first { it }
        public.covers.prefetchCover(coverRequest.source, coverEdge)
    }
    val dockTint = playingAlbum?.let { rememberPublicNowPlayingTint(it, cover) }
    val focusedCoverRequest = remember(focusedAlbum, coverEdge) { focusedAlbum?.let { coverRequest(it, coverEdge) } }
    val focusedCover by public.covers.observe(focusedCoverRequest, allowSizeFallback = true)
    val ordinal = public.playback.trackId?.let { playingWork?.trackIndex(it) } ?: -1
    val base = remember(playingWork, ordinal, cover, playingAlbum?.printsSleeve) {
        playingWork?.let { work -> modelFor(work, ordinal, cover, playingAlbum?.printsSleeve == true) }
    }
    val focusedOrdinal = focusedWork?.let { work -> work.resume?.trackId?.let(work::trackIndex) }
        ?.takeIf { it >= 0 } ?: 0
    val focusModel = remember(focusedWork, focusedOrdinal, focusedCover, focusedAlbum?.printsSleeve) {
        focusedWork?.let { modelFor(it, focusedOrdinal, focusedCover, focusedAlbum?.printsSleeve == true) }
    }
    val prepareFocusedAlbum = focusModel != null && focusModel.workId != base?.workId
    val artworkWork = if (prepareFocusedAlbum) focusedWork else playingWork
    val artworkModel = if (prepareFocusedAlbum) focusModel else if (staged != null) {
        base?.copy(cover = staged.cover ?: base.cover, disc = staged.disc)
    } else base
    val prepared = when {
        !prepareFocusedAlbum && staged?.disc != null -> staged.disc
        artworkWork != null && artworkModel != null -> keyForArtwork(dark, artworkWork, artworkModel)
        else -> null
    }

    val currentPublic = rememberUpdatedState(public)
    val currentWork = rememberUpdatedState(playingWork)
    val currentQueue = rememberUpdatedState(playerQueue)
    val currentModel = rememberUpdatedState(base?.let { model ->
        model.copy(cover = staged?.cover ?: model.cover, disc = staged?.disc ?: prepared.takeIf { model.workId == artworkModel?.workId })
    })
    val warmArtwork = rememberUpdatedState(artworkModel?.copy(disc = prepared))
    val warmWork = rememberUpdatedState(artworkWork)
    val currentDark = rememberUpdatedState(dark)
    val recent = remember(core, space, privacyGeneration) { RecentPlayback(core, commands) }
    DisposableEffect(recent) { onDispose { recent.close() } }

    fun openPlayerAt(workId: String, trackId: String, anchor: AlbumCoverAnchor? = null): Boolean {
        val visible = core.library.state.value
        if (visible.space != CoreSpace.PUBLIC) return false
        val work = visible.work(workId) ?: return false
        val navigation = navigator.state.value
        if (navigation.top.route is Route.Player) return false
        val before = navigation.page
        val origin = (anchor ?: flights.anchor(before.id, work.id))
            ?.takeIf { it.sharedKey == AlbumCoverAnchor.key(work.id) }
        val input = queueFor(work)
        val warm = warmArtwork.value?.takeIf { it.workId == work.id }
        val printedSleeve = currentPublic.value.album(work.id)?.printsSleeve == true
        val model = caseFlight?.prepared?.model?.takeIf {
            caseFlight?.trip != null && it.workId == work.id && it.trackId == trackId
        } ?: currentModel.value?.takeIf { it.workId == work.id && it.trackId == trackId }
            ?: modelFor(work, work.trackIndex(trackId), origin?.cover ?: warm?.cover, printedSleeve)
                ?.copy(disc = warm?.disc)
            ?: return false
        val trace = BuildConfig.BUILD_TYPE == "qa" && Trace.isEnabled()
        if (trace) Trace.beginSection("mimi:shell:public-player-navigation")
        val player = try {
            navigator.push(Route.Player(Space.Public)) ?: return false
        } finally {
            if (trace) Trace.endSection()
        }
        flights.begin(
            player = player.id,
            source = before.id,
            origin = origin?.let {
                PlayerFlightOrigin(
                    coverBoundsPx = it.boundsInWindowPx,
                    cover = it.cover ?: model.cover,
                    discBoundsPx = it.discBoundsInWindowPx,
                    discAngleDegrees = it.discAngleDegrees,
                    disc = model.disc,
                    motionAlreadyMarked = it.motionAlreadyMarked,
                    coverIsPrint = it.coverIsPrint,
                )
            },
            work = work,
            model = model,
            tracks = input,
        )
        return true
    }

    fun openPlayer(anchor: AlbumCoverAnchor? = null) {
        val sample = core.playback.state.value
        openPlayerAt(sample.workId, sample.trackId, anchor)
    }

    fun playFromField(request: FieldPlay) {
        val sample = core.playback.state.value
        val current = sample.workId == request.projectId && sample.trackId == request.trackId
        if (request.fromSleeve) {
            val trip = caseFlight?.trip?.takeIf { it.request == request && it.motion.committed }
            if (trip != null) {
                // The measured field deck is already on screen. Adopt it as a navigation layer
                // only after landing, keeping the latch frame free for the real playback command.
                trip.present = { openPlayerAt(request.projectId, request.trackId) }
            } else if (!openPlayerAt(request.projectId, request.trackId)) return
        }
        commands.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            if (current) {
                if (!request.fromSleeve || !sample.playRequested) core.playback.toggle()
            } else {
                core.playPublic(PublicPlayRequest(request.projectId, request.trackId, resume = true))
            }
        }
    }

    val toastContext = LocalContext.current
    if (space == Space.Public) LaunchedEffect(core, paperSheet) {
        core.remote.syncEvents.collect { result ->
            val message = result.error.ifEmpty {
                if (result.pending) Copy.Settings.noticeIndexPending else Copy.Settings.noticeSynced
            }
            Toast.makeText(toastContext, message, Toast.LENGTH_SHORT).show()
        }
    }

    val downloads = remember(core, paperSheet) { AlbumDownloads(core.remote) }
    val downloadScope = key(paperSheet) { rememberCoroutineScope() }
    val offlineToastContext = LocalContext.current
    if (space == Space.Public) LaunchedEffect(downloads) {
        fun notice(message: String) = Toast.makeText(offlineToastContext, message, Toast.LENGTH_SHORT).show()
        downloads.observe(::notice)
    }

    fun showOffline(id: String) {
        val library = currentPublic.value
        val album = library.album(id)?.takeIf { it.remote } ?: return
        paperSheet.show(Copy.Sheets.offlineTitle, PaperSheetStyle.PublicPlayback) {
            AlbumOfflineSheet(album, library.covers, downloads, downloadScope)
        }
    }

    fun showAlbumMenu(id: String) {
        val album = currentPublic.value.album(id) ?: return
        paperSheet.show(album.displayTitle) {
            PublicMoreSheet(
                hasTracks = album.tracks.isNotEmpty(),
                favorite = album.favorite,
                onRestart = {
                    paperSheet.clear()
                    val first = album.tracks.firstOrNull()
                    if (first != null) commands.launch {
                        if (core.playPublic(PublicPlayRequest(id, first.id, resume = false))) openPlayer()
                    }
                },
                onFavorite = {
                    paperSheet.clear()
                    commands.launch { core.library.favorite(id) }
                },
                onOffline = if (album.remote) ({ showOffline(id) }) else null,
            )
        }
    }

    val toggleField = rememberUpdatedState(onToggleField)
    val toggleHiddenField = rememberUpdatedState(onToggleHiddenField)
    val classicPlacement = rememberUpdatedState(onClassicPlaced)
    val screens = remember(core, flights, navigator, recent, paperSheet, selectionEntry, caseFlight) {
        listOf(
            MimiScreen(matches = { it.space == Space.Hidden && it is Route.Library }) { route ->
                val library = currentHidden.value ?: return@MimiScreen
                NativeHiddenShelf(
                    core, library, favoritesOnly = (route as Route.Library).tab == Tab.Favorites,
                    onToggleField = { toggleHiddenField.value() },
                    selectionSheet = paperSheet,
                    onSelectionModeChanged = { selecting ->
                        if (selecting) selectionEntry.value = entry.id
                        else if (selectionEntry.value == entry.id) selectionEntry.value = null
                    },
                )
            },
            MimiScreen(matches = { it is Route.Work }) { route ->
                val library = currentHidden.value ?: return@MimiScreen
                route as Route.Work
                HiddenReader(core, library, route.id, route.initialTrackId, followHiddenCaptions, route.locateTrack)
            },
            MimiScreen(matches = { it == Route.Player(Space.Hidden) }) {
                val library = currentHidden.value ?: return@MimiScreen
                val workId = currentHiddenWork.value ?: return@MimiScreen
                HiddenReader(core, library, workId, null, followHiddenCaptions)
            },
            MimiScreen(matches = { it.space == Space.Public && it is Route.Library }) { route ->
                route as Route.Library
                var searching by rememberSaveable { mutableStateOf(false) }
                val library = currentPublic.value
                val returnEntry = entry.id
                val returning = flights.albumReturns[returnEntry]
                DisposableEffect(returnEntry, returning) { onDispose { flights.finishReturn(returnEntry, returning) } }
                PublicFieldShelf(
                    route.tab.publicTab(), library.albums, library.playback,
                    library.covers, searching,
                    initialContentLoaded = library.loaded,
                    onInitialContentPlaced = { classicPlacement.value(entry) },
                    returningCover = returning,
                    onReturnCoverFinished = { flights.finishReturn(returnEntry, returning) },
                    onFieldPlay = ::playFromField,
                    onAction = { action ->
                        when (action) {
                            is PublicAction.SetSearch -> searching = action.open
                            PublicAction.ToggleField -> toggleField.value()
                            else -> dispatchPublic(action, navigator, core, commands, recent, flights, ::showAlbumMenu, ::openPlayer, ::showOffline) { paperSheet.showRemoteSettings(core.remote) }
                        }
                    },
                )
            },
            MimiScreen(matches = { it is Route.Album }) { route ->
                route as Route.Album
                val library = currentPublic.value
                val album = library.album(route.id)
                if (album != null) {
                    val d = LocalDensity.current
                    val albumEntry = entry.id
                    LaunchedEffect(album.id, album.remote, interactive) {
                        if (album.remote && interactive) core.playback.warmRoute()
                    }
                    DisposableEffect(albumEntry) {
                        onDispose { flights.finishAlbum(albumEntry) }
                    }
                    PublicAlbumPage(
                        album = album,
                        playback = library.playback,
                        covers = library.covers,
                        onAction = { dispatchPublic(it, navigator, core, commands, recent, flights, ::showAlbumMenu, ::openPlayer, ::showOffline) { paperSheet.showRemoteSettings(core.remote) } },
                        onPlay = { core.playPublic(it) },
                        onTrackPress = { core.playback.pressTrack(album.id, it) },
                        onCoverAnchorProvider = { flights.source(entry.id, it) },
                        artworkPrefetchAllowed = interactive && !pageTransitionRunning.value,
                        // On a pop the page is interactive before the player's
                        // disposal clears its flight. Restore both layers now.
                        hideFlightSource = !interactive && flights.hiddenSource == entry.id,
                        topInset = with(d) { windowInsets.getTop(this).toDp() },
                        bottomInset = with(d) { windowInsets.getBottom(this).toDp() },
                        entranceFrom = flights.albumEntrances[albumEntry],
                        onEntranceFinished = { flights.finishAlbum(albumEntry) },
                    )
                    if (interactive && !pageTransitionRunning.value && flights.albumEntrances[albumEntry] == null &&
                        flights.launch == null
                    ) {
                        val warm = warmArtwork.value
                        val work = warmWork.value
                        if (warm?.workId == route.id && warm.disc != null && work?.id == route.id) {
                            PressTheme(dark = currentDark.value, tint = work.pressingTint()) {
                                playerDeck.Prepare(warm, windowInsets)
                            }
                        }
                    }
                }
            },
            MimiScreen(matches = { it is Route.Game }) { route ->
                route as Route.Game
                val library = currentPublic.value
                val d = LocalDensity.current
                val returnEntry = entry.id
                val returning = flights.albumReturns[returnEntry]
                DisposableEffect(returnEntry, returning) { onDispose { flights.finishReturn(returnEntry, returning) } }
                PublicGamePage(
                    game = route.id,
                    albums = library.albumsForGame(route.id),
                    playback = library.playback,
                    covers = library.covers,
                    onAction = { dispatchPublic(it, navigator, core, commands, recent, flights, ::showAlbumMenu, ::openPlayer, ::showOffline) { paperSheet.showRemoteSettings(core.remote) } },
                    initialAlbumId = route.albumId,
                    artworkPrefetchAllowed = interactive && !pageTransitionRunning.value,
                    topInset = with(d) { windowInsets.getTop(this).toDp() },
                    bottomInset = with(d) { windowInsets.getBottom(this).toDp() },
                    returningCover = returning,
                    onReturnCoverFinished = { flights.finishReturn(returnEntry, returning) },
                )
            },
            MimiScreen(matches = { it == Route.Player(Space.Public) }) {
                val standby = if (entry.id == CASE_PARKED_ID) caseFlight?.prepared else null
                val launch = flights.launch?.takeIf { it.player == entry.id }
                val sample = core.playback.state.value
                val projected = currentModel.value
                val projectedNow = projected != null && projected.workId == sample.workId && projected.trackId == sample.trackId &&
                    (launch == null || launch.model.let { it.workId == sample.workId && it.trackId == sample.trackId })
                var sawProjection by remember(entry.id) { mutableStateOf(false) }
                if (projectedNow && !sawProjection) SideEffect { sawProjection = true }
                val useProjection = sawProjection || projectedNow || launch == null
                val model = standby?.model ?: if (useProjection) projected else launch?.model
                val work = standby?.work ?: if (useProjection) currentWork.value else launch?.work
                val playerTracks = standby?.queue ?: if (useProjection) currentQueue.value else launch?.tracks
                if (model != null && work != null && playerTracks != null) {
                    PressTheme(dark = currentDark.value, tint = work.pressingTint()) {
                        ScenePlayer { NativePublicPlayer(
                            core = core,
                            deck = playerDeck,
                            work = work,
                            model = model,
                            queueSource = playerTracks,
                            origin = launch?.origin,
                            choiceSheet = paperSheet,
                            collapseOrigin = { workId ->
                                val beneath = navigator.state.value.page
                                val openingOrigin = launch?.takeIf {
                                    it.source == beneath.id && it.work.id == workId
                                }?.origin
                                openingOrigin ?: if (flights.progress.floatValue == 0f) {
                                    flights.anchor(beneath.id, workId)?.let {
                                        PlayerFlightOrigin(
                                            coverBoundsPx = it.boundsInWindowPx,
                                            cover = it.cover,
                                            discBoundsPx = it.discBoundsInWindowPx,
                                            discAngleDegrees = it.discAngleDegrees,
                                            coverIsPrint = it.coverIsPrint,
                                        )
                                    }
                                } else null
                            },
                            onClose = { navigator.back() },
                            onCollapseSettled = {
                                commands.launch {
                                    flights.dockScale.animateTo(1f, PressSpring.spec(.0005f), initialVelocity = 6f)
                                }
                            },
                            onAlbum = { navigator.push(Route.Album(work.id)) },
                            onFlightStarted = { flights.hideSource(entry.id) },
                            onFlightProgress = { flights.progress.floatValue = it },
                            onFlightFinished = { flights.progress.floatValue = 1f },
                        ) }
                    }
                    DisposableEffect(entry.id) { onDispose { flights.end(entry.id) } }
                }
            },
        )
    }

    MimiApp(
        navigator = navigator,
        screens = screens,
        mode = mode,
        modifier = modifier,
        settings = settings,
        hideTabsForEntry = { selectionEntry.value == it.id },
        onLockHidden = { commands.launch { core.hidden.lock() } },
        nowPlaying = if (space == Space.Hidden) hiddenWork?.let { work ->
            MimiNowPlaying(hiddenWorkTitle(work), onOpen = { navigator.push(Route.Player(Space.Hidden)) }) { icon ->
                PressTheme(dark = dark, tint = work.pressingTint()) {
                    MiniPlayer(hiddenNow?.playing == true, icon, rotorId = dockRotorId)
                }
            }
        } else playingWork?.let { work ->
            MimiNowPlaying(work.title, onOpen = { openPlayer() }) { icon ->
                PressTheme(dark = dark, tint = dockTint ?: work.pressingTint()) {
                    MiniPlayer(
                        playing = public.playback.playing,
                        modifier = icon.graphicsLayer {
                            scaleX = flights.dockScale.value
                            scaleY = scaleX
                        },
                        rotorId = dockRotorId,
                    )
                }
            }
        },
        playerFlightProgress = { flights.progress.floatValue },
        paperSheet = paperSheet,
    )
}

@Composable
private fun keyForArtwork(dark: Boolean, work: Work, model: PlayerModel): PlayerDiscArtwork? {
    val artwork = remember(model.workId, dark) { mutableStateOf<PlayerDiscArtwork?>(null) }
    PressTheme(dark = dark, tint = work.pressingTint()) {
        val prepared = rememberPreparedPublicPlayerDisc(model)
        SideEffect { artwork.value = prepared }
    }
    return artwork.value
}

internal fun modelFor(work: Work, index: Int, cover: ImageBitmap?, printedSleeve: Boolean = false): PlayerModel? {
    if (index < 0) return null
    val track = work.tracks[index]
    return PlayerModel(
        workId = work.id,
        trackId = track.id,
        title = track.displayTitle.ifBlank { track.title },
        album = listOf(work.title, work.game).filter(String::isNotBlank).distinct().joinToString(" · "),
        albumTitle = work.title,
        catalogNumber = work.catalog.number,
        trackIndex = index,
        trackCount = work.tracks.size,
        durationMs = track.durationMs,
        nextTitle = work.tracks.getOrNull(index + 1)?.title,
        favorite = work.favorite,
        cover = cover.takeUnless { printedSleeve },
        printedSleeve = printedSleeve,
    )
}

private fun Tab.publicTab() = when (this) {
    Tab.Ost -> PublicTab.Ost
    Tab.Ambient -> PublicTab.Ambient
    Tab.Favorites -> PublicTab.Favorites
    else -> error("Not a public shelf tab: $this")
}

private fun dispatchPublic(
    action: PublicAction,
    navigator: Navigator,
    core: MimiCore,
    commands: CoroutineScope,
    recent: RecentPlayback,
    flights: RouteFlights,
    showAlbumMenu: (String) -> Unit,
    openPlayer: (AlbumCoverAnchor?) -> Unit,
    showOffline: (String) -> Unit,
    connectLibrary: () -> Unit,
) {
    when (action) {
        PublicAction.Back -> navigator.back()
        PublicAction.OpenSettings -> navigator.openSettings()
        PublicAction.ToggleField -> Unit
        PublicAction.ConnectLibrary -> connectLibrary()
        PublicAction.TogglePlayback -> commands.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { core.playback.toggle() }
        is PublicAction.SelectTab -> navigator.selectTab(when (action.tab) {
            PublicTab.Ost -> Tab.Ost
            PublicTab.Ambient -> Tab.Ambient
            PublicTab.Favorites -> Tab.Favorites
        })
        is PublicAction.OpenAlbum -> {
            val route = Route.Album(action.albumId)
            val previous = navigator.state.value.page
            val next = navigator.push(route)
            val origin = action.origin?.takeIf { it.sharedKey == AlbumCoverAnchor.key(action.albumId) }
            if (next != null && next != previous && origin != null) flights.albumEntrances[next.id] = origin
        }
        is PublicAction.OpenGame -> navigator.push(Route.Game(action.game, action.initialAlbumId))
        is PublicAction.ToggleFavorite -> commands.launch { core.library.favorite(action.albumId) }
        is PublicAction.AlbumMore -> showAlbumMenu(action.albumId)
        is PublicAction.AlbumOffline -> showOffline(action.albumId)
        is PublicAction.OpenPlayer -> openPlayer(action.origin)
        is PublicAction.PlayAndOpen -> commands.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            if (core.playPublic(action.request)) openPlayer(null)
        }
        is PublicAction.PlayRecentChain -> recent.start(action.albumIds)
        is PublicAction.SetSearch -> Unit
    }
}

private class RecentPlayback(private val core: MimiCore, private val commands: CoroutineScope) {
    private var chain: Job? = null

    fun start(ids: List<String>) {
        close()
        chain = commands.launch {
            for ((index, id) in ids.withIndex()) {
                val snapshot = core.library.state.value
                if (snapshot.space != CoreSpace.PUBLIC) return@launch
                val work = snapshot.work(id) ?: return@launch
                val last = work.tracks.lastOrNull() ?: return@launch
                val current = core.playback.state.value
                val selected = current.trackId.takeIf { current.workId == id }
                    ?: work.resume?.trackId ?: work.tracks.first().id
                if (!core.playPublic(PublicPlayRequest(id, selected, resume = index == 0))) return@launch

                var lastPlayingPosition = 0L
                val result = core.playback.state.first { sample ->
                    when {
                        core.library.state.value.space != CoreSpace.PUBLIC -> true
                        sample.workId != id -> sample.playing
                        sample.playing -> {
                            lastPlayingPosition = sample.positionMs
                            false
                        }
                        else -> sample.trackId == last.id && sample.durationMs > 0 &&
                            lastPlayingPosition >= sample.durationMs - 1_500
                    }
                }
                if (result.workId != id) return@launch
            }
        }
    }

    fun close() {
        chain?.cancel()
        chain = null
    }
}

private data class PlayerLaunch(
    val player: Long,
    val source: Long,
    val origin: PlayerFlightOrigin?,
    val work: Work,
    val model: PlayerModel,
    val tracks: PlayerQueueSource,
)

private class RouteFlights {
    val albumEntrances = mutableStateMapOf<Long, AlbumCoverAnchor>()
    val albumReturns = mutableStateMapOf<Long, AlbumCoverAnchor>()
    var launch by mutableStateOf<PlayerLaunch?>(null)
        private set
    var hiddenSource by mutableStateOf<Long?>(null)
        private set
    val progress = mutableFloatStateOf(0f)
    val dockScale = Animatable(1f)
    private var provider: Pair<Long, () -> AlbumCoverAnchor?>? = null

    fun source(entry: Long, anchor: (() -> AlbumCoverAnchor?)?) {
        if (anchor != null) provider = entry to anchor
        else if (provider?.first == entry) provider = null
    }

    fun anchor(entry: Long, albumId: String): AlbumCoverAnchor? =
        provider?.takeIf { it.first == entry }?.second?.invoke()
            ?.takeIf { it.sharedKey == AlbumCoverAnchor.key(albumId) }

    fun begin(player: Long, source: Long, origin: PlayerFlightOrigin?, work: Work, model: PlayerModel, tracks: PlayerQueueSource) {
        progress.floatValue = 0f
        hiddenSource = null
        launch = PlayerLaunch(player, source, origin, work, model, tracks)
    }

    fun hideSource(player: Long) {
        hiddenSource = launch?.takeIf { it.player == player && it.origin != null }?.source
    }

    fun end(player: Long) {
        if (launch?.player != player) return
        hiddenSource = null
        launch = null
        progress.floatValue = 0f
    }

    fun finishAlbum(entryId: Long) {
        albumEntrances.remove(entryId)
    }

    fun returnAlbum(from: NavEntry, target: NavEntry) {
        val album = from.route as? Route.Album ?: return
        val artwork = anchor(from.id, album.id) ?: return
        albumReturns.clear()
        albumReturns[target.id] = artwork
    }

    fun finishReturn(entryId: Long, expected: AlbumCoverAnchor?) {
        if (albumReturns[entryId] === expected) albumReturns.remove(entryId)
    }
}
