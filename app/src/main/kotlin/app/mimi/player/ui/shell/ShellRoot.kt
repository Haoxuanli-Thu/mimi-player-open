package app.mimi.player.ui.shell

import android.os.Trace
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import app.mimi.player.field.render.CaseMaterial
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.mimi.player.BuildConfig
import app.mimi.player.LocalNativeLaunch
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.pressPaperBackground
import app.mimi.player.ui.queue.PaperSheetHost
import app.mimi.player.ui.queue.PaperSheetState
import app.mimi.player.ui.queue.paperSheetBackdrop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collectLatest

@Composable
fun MimiApp(
    navigator: Navigator,
    screens: List<MimiScreen>,
    mode: LibraryMode,
    modifier: Modifier = Modifier,
    settings: MimiSettings? = null,
    nowPlaying: MimiNowPlaying? = null,
    onLockHidden: () -> Unit = {},
    playerFlightProgress: () -> Float = { 0f },
    paperSheet: PaperSheetState? = null,
    hideTabsForEntry: (NavEntry) -> Boolean = { false },
) {
    val state = navigator.state.collectAsState().value
    val insets = WindowInsets.safeDrawing

    PredictiveBackHandler(enabled = paperSheet?.isActive != true &&
        (state.canGoBack || state.space == Space.Hidden)) { events ->
        events.collect {}
        if (navigator.state.value.top.id != state.top.id) return@PredictiveBackHandler
        if (!navigator.back() && state.space == Space.Hidden) onLockHidden()
    }

    // A privacy lock disposes departing pages, their scroll state and all coverage leases.
    key(state.privacyGeneration, state.space) {
        ShellContent(
            navigator, state, screens, mode, insets, settings, nowPlaying, modifier, playerFlightProgress,
            paperSheet, hideTabsForEntry,
        )
    }
}

@Composable
private fun ShellContent(
    navigator: Navigator,
    state: NavigationState,
    screens: List<MimiScreen>,
    mode: LibraryMode,
    insets: WindowInsets,
    settings: MimiSettings?,
    nowPlaying: MimiNowPlaying?,
    modifier: Modifier,
    playerFlightProgress: () -> Float,
    paperSheet: PaperSheetState?,
    hideTabsForEntry: (NavEntry) -> Boolean,
) {
    val canvas = PressTheme.colors.canvas
    val stack = remember { CoverStack() }
    val page = remember { PageMotion(state.page) }
    val fieldDeck = LocalFieldDeck.current
    val jewel = LocalCaseFlight.current
    val fields = fieldDeck?.session
    val targetLibrary = fieldDeck?.library(state.page)?.takeIf { screens.any { screen -> screen.matches(state.page.route) } }
    val density = LocalDensity.current.density
    val saves = rememberSaveableStateHolder()
    val settingsOpen = settings != null && state.layers.any { it.route is Route.Settings }
    val turn = remember(mode) { SettingsMotion(settingsOpen) }
    val settingsInView = remember(turn) { derivedStateOf { turn.position.value < 1f } }
    val pageMoving = remember(page) { derivedStateOf { page.running } }
    val currentFlight = rememberUpdatedState(playerFlightProgress)
    val playerVisible = rememberUpdatedState(state.layers.any {
        it.route is Route.Player && (it.route.space != Space.Public || paperSheet?.isActive != true)
    })
    val dark = rememberUpdatedState(PressTheme.colors.dark)
    DisposableEffect(fields, turn, jewel) {
        fields?.caseRetreat = { jewel?.retreat ?: 0f }
        fields?.retreat = { 1f - turn.position.value }
        fields?.flight = { if (playerVisible.value) currentFlight.value() else 0f }
        onDispose {
            fields?.retreat = { 0f }
            fields?.flight = { 0f }
            fields?.caseRetreat = { 0f }
        }
    }
    val viewportStable = remember(turn) {
        derivedStateOf { turn.position.value >= 1f && (!playerVisible.value || currentFlight.value() == 0f) }
    }
    val chromeTop = remember { mutableFloatStateOf(Float.NaN) }
    val backdrop = rememberGraphicsLayer()
    val pageScreen = screens.find { it.matches(state.page.route) }
    val topIsPage = state.layers.isEmpty()
    val paperActive = paperSheet?.isActive == true
    val tabPage = state.page.route.let { it is Route.Library || it is Route.Search || it is Route.Album || it is Route.Game }
    val themedPage = targetLibrary != null && fields?.custom == true
    val hasTabs = tabPage && pageScreen != null && !themedPage && !hideTabsForEntry(state.page)
    val showTabs = hasTabs && topIsPage
    val fieldTrip = jewel?.trip?.takeIf { it.display.entry == page.incoming && it.handoff.inFlight }
    // On return the dock paints under the fade before navigation restores input.
    val paintTabs = showTabs || (hasTabs && state.top.route is Route.Player && fieldTrip?.closing == true)
    val visibleTabs = rememberUpdatedState(paintTabs)
    val headingDepth = state.layers.indexOfFirst { it.route is Route.Settings }

    // A playback timestamp also advances the library revision. Observe it in the field
    // jobs instead of invalidating every page and the player when the lid releases.
    LaunchedEffect(fieldDeck, targetLibrary, state.page.id, fields?.filteredWorks(targetLibrary)) {
        val deck = fieldDeck ?: return@LaunchedEffect
        if (targetLibrary == null) return@LaunchedEffect
        snapshotFlow { deck.snapshot }.collectLatest { snapshot ->
            if (!snapshot.loaded || snapshot.space != deck.scope || snapshot.epoch != deck.epoch) return@collectLatest
            // A queued tap updates the dock immediately. The next capture waits until the current
            // composite is settled so it matches the chrome that will remain onscreen during staging.
            snapshotFlow { page.stagedFieldTab == null }.first { it }
            val direction = state.tabDirection
            val stageFrom = page.incoming.takeIf {
                deck.library(it) != null && (deck.session.custom ||
                    (state.change == NavigationChange.Tab && direction != 0 &&
                        coroutineContext[MotionDurationScale]?.scaleFactor != 0f))
            }
            deck.session.show(state.page, snapshot, targetLibrary, dark.value, stageFrom) { token ->
                page.stageFieldTab(state.page, direction, density, token)
            }
        }
    }
    val stagedFieldTab = page.stagedFieldTab
    LaunchedEffect(stagedFieldTab, fields) {
        val tab = stagedFieldTab ?: return@LaunchedEffect
        val renderer = fields?.renderer ?: return@LaunchedEffect
        tab.chromeRecorded.await()
        val start = withFrameNanos { it }
        if (page.stagedFieldTab !== tab) return@LaunchedEffect
        val motion = page.beginFieldTab(tab, start)
        renderer.beginTabBlend(tab.token, motion)
        page.playFieldTab(motion)
        fields.releasePrevious()
    }
    LaunchedEffect(fieldDeck, targetLibrary, state.page.id, topIsPage, paperActive) {
        val deck = fieldDeck ?: return@LaunchedEffect
        if (targetLibrary == null || !topIsPage || paperActive) return@LaunchedEffect
        snapshotFlow { deck.snapshot }.collectLatest { snapshot ->
            snapshotFlow {
                !page.running && page.incoming == state.page && deck.session.displayed?.entry == state.page &&
                    jewel?.trip == null
            }.first { it }
            withFrameNanos { }
            val neighbors = navigator.adjacentLibraryEntries(state.page).mapNotNull { entry ->
                val library = deck.library(entry)
                if (screens.none { it.matches(entry.route) }) null else library?.let { entry to it }
            }.toMap()
            deck.session.prepareAdjacent(snapshot, neighbors)
        }
    }
    LaunchedEffect(state.page.id, mode, screens, targetLibrary, fieldDeck?.epoch) {
        if (targetLibrary != null && fields != null) {
            val epoch = fieldDeck.epoch
            snapshotFlow { fields.displayed }.first { it?.entry == state.page && it.epoch == epoch }
        }
        val previous = page.incoming
        val tabDirection = if (mode == LibraryMode.ThreeDimensional) state.tabDirection else 0
        if (themedPage && fieldDeck.library(previous) != null && previous != state.page) {
            page.revealScene(state.page)
        } else page.show(
            target = state.page,
            tabDirection = tabDirection,
            traceName = if (state.change == NavigationChange.Tab) tabMotionName(previous, state.page) else null,
            incomingPresented = targetLibrary != null,
        )
        if (page.stagedFieldTab == null) fields?.releasePrevious()
        if (targetLibrary == null) fields?.suspendIfStarted()
        if (previous.route !is Route.Library && previous !in state.pages) saves.removeState(previous.id)
    }

    val sheetBackdrop = if (paperSheet == null) Modifier else Modifier.paperSheetBackdrop(paperSheet)
    val fieldBehindPage = fieldDeck?.library(page.incoming) != null && screens.any { it.matches(page.incoming.route) }
    val layoutDirection = LocalLayoutDirection.current
    val route = page.incoming.route
    val themedNight = fields?.let { app.mimi.player.field.scenes.sceneDark(it.arrangement, dark.value) } ?: dark.value
    val paper = when {
        themedPage -> Modifier.background(app.mimi.player.field.scenes.sceneInk(fields.arrangement,themedNight).ground)
        fieldBehindPage -> Modifier
        dark.value && (route is Route.Library || route is Route.Game) -> Modifier.pressPaperBackground()
        else -> Modifier.background(canvas)
    }
    Box(modifier.fillMaxSize().clipToBounds().then(paper)) {
        Box(Modifier.fillMaxSize().then(sheetBackdrop)) {
            Box(
                Modifier.fillMaxSize()
                    .drawWithContent {
                        if (!stack.pageObscured || !playerVisible.value || stagedFieldTab != null || jewel?.trip?.handoff?.inFlight == true) {
                            drawContent()
                            return@drawWithContent
                        }
                        // The player and its opaque queue share the safe area, but the queue
                        // exposes the original page under system bars. Replay the scaled deck
                        // only in those strips, outside its transform, without changing layout.
                        val top = insets.getTop(this).toFloat()
                        val bottom = size.height - insets.getBottom(this)
                        val left = insets.getLeft(this, layoutDirection).toFloat()
                        val right = size.width - insets.getRight(this, layoutDirection)
                        if (top > 0f) clipRect(bottom = top) { this@drawWithContent.drawContent() }
                        if (bottom < size.height) clipRect(top = bottom) { this@drawWithContent.drawContent() }
                        if (left > 0f) clipRect(0f, top, left, bottom) { this@drawWithContent.drawContent() }
                        if (right < size.width) clipRect(right, top, size.width, bottom) { this@drawWithContent.drawContent() }
                    }
                    .graphicsLayer {
                        val cover = 1f - turn.position.value.coerceIn(0f, 1f)
                        val flight = if (playerVisible.value) currentFlight.value().coerceIn(0f, 1f) else 0f
                        scaleX = (1f - .06f * cover) * (1f - .04f * flight)
                        scaleY = scaleX
                    }
                    .drawWithContent {
                        if (hasTabs) {
                            val trace = BuildConfig.BUILD_TYPE == "qa" && Trace.isEnabled()
                            if (trace) Trace.beginSection("mimi:shell:record-tab-backdrop")
                            try {
                                backdrop.record { this@drawWithContent.drawContent() }
                            } finally {
                                if (trace) Trace.endSection()
                            }
                            drawLayer(backdrop)
                        } else drawContent()
                        stagedFieldTab?.chromeRecorded?.complete(Unit)
                    },
            ) {
                val staged = if (targetLibrary != null && state.page != page.incoming) {
                    fields?.displayFor(state.page)?.takeIf { it.scene != null }
                } else null
                val activeDeck = listOfNotNull(
                    page.outgoing, page.incoming.takeIf { page.incomingReady }, staged?.entry,
                ).distinctBy { it.id }
                val warmDeck = if (targetLibrary != null) fields?.parkedEntries.orEmpty() else emptySet()
                // A sibling inserted before the visible AndroidView can detach its TextureView.
                // Reserve the same composition slot per tab. Empty slots own no views or renderers.
                val deck = if (themedPage && activeDeck.all { it.route is Route.Library }) {
                    sceneSlots(state.space, activeDeck)
                } else fieldPageOrder(activeDeck, warmDeck)
                val sharedTurn = activeDeck.count { fields?.displayFor(it)?.scene != null } > 1
                for ((index, entry) in deck.withIndex()) {
                    val screen = entry?.let { pageEntry -> screens.find { it.matches(pageEntry.route) } }
                    key(entry?.id ?: -1L - index) {
                        if (entry != null && screen != null) {
                            val incoming = entry == page.incoming
                            val awaitingSwap = staged?.entry == entry
                            // Parked pages are off-screen. A TextureView needs a real draw instead.
                            val behindScene = themedPage && awaitingSwap
                            val parked = (awaitingSwap && !behindScene) || entry !in activeDeck
                            val sharedChrome = sharedTurn && fieldDeck?.library(entry) != null
                            val stageDirection = if (awaitingSwap && mode == LibraryMode.ThreeDimensional) state.tabDirection else 0
                            val interactive = topIsPage && incoming && entry == state.page && !page.fieldTabWaiting &&
                                !settingsInView.value && !paperActive
                            val scope = screenScope(
                                navigator, entry, insets, stack, 0, interactive, turn, chromeTop, pageMoving, viewportStable, mode, page,
                                directFieldHeading = sharedChrome,
                                stageDirection = stageDirection,
                            )
                            val warmChrome = fields?.displayFor(entry)?.takeIf {
                                !themedPage && state.space == Space.Public && fieldDeck?.library(entry) != null && it.scene != null
                            }
                            val warming = warmChrome != null && parked && !awaitingSwap && topIsPage && !paperActive &&
                                !page.running && fields?.staging == false
                            val warmup = if (warmChrome != null) Modifier.preDrawFieldChrome(warmChrome, warming) else Modifier
                            val frame = if (stagedFieldTab != null && sharedChrome && !parked &&
                                warmChrome?.chromeOnly == true && warmChrome.pose.translationYPx == 0f
                            ) warmChrome.pose.frame else null
                            // FieldViewport paints 44dp and 72dp fades beyond the measured edges.
                            // The camera bounds are relative to the inset field, not the window.
                            val headEnd = if (frame == null) 0 else with(LocalDensity.current) {
                                insets.getTop(this) + (frame.topPx + 46.dp.toPx()).toInt()
                            }
                            val hudStart = if (frame == null) 0 else with(LocalDensity.current) {
                                (frame.bottomPx - 74.dp.toPx()).toInt()
                            }
                            val bands = headEnd > 0 && hudStart > headEnd
                            val plane = warmup.graphicsLayer {
                                translationX = when {
                                    warming || behindScene -> 0f
                                    parked -> (page.incomingX + stageDirection * TabTravel).dp.toPx()
                                    incoming -> page.incomingX.dp.toPx()
                                    else -> page.outgoingX.dp.toPx()
                                }
                                alpha = when {
                                    warming || bands || behindScene -> 1f
                                    parked -> 0f
                                    incoming -> page.incomingAlpha
                                    else -> page.outgoingAlpha
                                }
                            }
                            val blended = if (bands) plane.fieldTabBands(headEnd, hudStart) {
                                if (incoming) page.incomingAlpha else page.outgoingAlpha
                            } else plane
                            val depth = when {
                                parked || behindScene -> -1f
                                incoming -> 1f
                                else -> 0f
                            }
                            ScreenPlane(
                                scope,
                                saves,
                                modifier = Modifier.zIndex(depth).then(blended),
                                parked = parked,
                            ) {
                                if (themedPage) androidx.compose.runtime.CompositionLocalProvider(
                                    app.mimi.player.field.scenes.LocalScenePlayer provides nowPlaying
                                ) { screen.content(scope, entry.route) }
                                else screen.content(scope, entry.route)
                            }
                        }
                    }
                }
                if (hasTabs) {
                    Box(
                        Modifier.align(Alignment.BottomCenter).zIndex(3f)
                            .fillMaxWidth().height(currentTabsBottom() + PressTheme.sizes.tabs / 2)
                            .graphicsLayer { alpha = if (visibleTabs.value) 1f else 0f }
                            .background(Brush.verticalGradient(0f to Color.Transparent, .7f to canvas)),
                    )
                }
            }
            // During a case flight the paper covers the dock too, below the player.
            Box(Modifier.matchParentSize().zIndex(if (fieldTrip == null) 0f else 1f).drawBehind {
                val cover = 1f - turn.position.value.coerceIn(0f, 1f)
                val flight = if (playerVisible.value) currentFlight.value().coerceIn(0f, 1f) else 0f
                val shade = 1f - (1f - .30f * cover) * (1f - .65f * flight)
                // Blending the paper over the deck produces the same composite without a full-deck alpha layer.
                if (shade > 0f) drawRect(canvas, alpha = shade)
                // Match FieldViewport's two solid paper bands. Fading the finished
                // composite leaves the GL field and the dock's blur source untouched.
                val frame = fieldTrip?.display?.pose?.frame
                if (fieldTrip != null && frame != null) {
                    val handoff = fieldTrip.handoff
                    val t = (maxOf(handoff.reveal, handoff.chrome) / .2f).coerceIn(0f, 1f)
                    val fade = t * t * (3f - 2f * t)
                    val focus = fieldTrip.retreat.coerceIn(0f,1f)
                    val inset = insets.getTop(this).toFloat()
                    val bottom = (inset + frame.bottomPx).coerceIn(0f, size.height)
                    drawRect(canvas, Offset(0f, inset), Size(size.width, frame.topPx),
                        1f - (1f - .7f * focus) * (1f - fade))
                    drawRect(canvas, Offset(0f, bottom), Size(size.width, size.height - bottom),
                        1f - (1f - focus) * (1f - fade))
                    fieldTrip.print?.let { print ->
                        fieldTrip.mesh.case(drawContext.canvas.nativeCanvas, size.width, size.height,
                            fieldTrip.observe(), print, handoff.artwork ?: fieldTrip.assets?.model?.disc,
                            handoff.angle, handoff.waiting)
                    }
                }
            })
            if (hasTabs) {
                val tabsInteractive = showTabs && !settingsInView.value && !paperActive
                MimiTabs(
                    space = state.space,
                    selected = state.selectedTab,
                    onSelected = { tab ->
                        val current = navigator.state.value
                        if (current.space == state.space && current.layers.isEmpty()) navigator.selectTab(tab)
                    },
                    nowPlaying = nowPlaying,
                    backdrop = backdrop,
                    visible = showTabs,
                    modifier = Modifier.align(Alignment.BottomCenter)
                        .then(if (tabsInteractive) Modifier else InactiveSurface)
                        .zIndex(if (paintTabs) 0f else -1f)
                        .graphicsLayer {
                            alpha = if (visibleTabs.value) 1f else 0f
                            translationY = kotlin.math.round((fieldTrip?.retreat ?: 0f) * CaseMaterial.HUD_DROP)
                        }
                        .onGloballyPositioned { chromeTop.floatValue = it.boundsInWindow().top },
                )
            }
            // Keep the actual player subtree measured while its field case is in focus.
            // Off-window at rest, the same deck faces the camera during flight and becomes interactive on landing.
            val standby = remember { NavEntry(CASE_PARKED_ID, Route.Player(Space.Public)) }
            val park = targetLibrary != null && state.space == Space.Public && topIsPage &&
                jewel?.prepared != null && page.incoming == state.page
            val layers = if (park) listOf(standby) else state.layers
            for ((index, entry) in layers.withIndex()) {
                val depth = (index + 1) * LayerStep
                if (entry.route is Route.Settings && settings != null) continue
                val screen = screens.find { it.matches(entry.route) } ?: continue
                val trip = if (entry.route is Route.Player) jewel?.trip?.takeIf {
                    !park || jewel?.prepared?.request == it.request
                } else null
                val reusable = park || (trip != null && entry.route.space == Space.Public)
                val layerKey = if (reusable) CASE_PARKED_ID else entry.id
                key(layerKey) {
                    val scope = screenScope(
                        navigator, entry, insets, stack, depth, state.top == entry && !paperActive,
                        turn, chromeTop, pageMoving, viewportStable, mode, page,
                    )
                    val transition = if (!reusable && trip == null) Modifier else Modifier.graphicsLayer {
                        // Keep the player measuring and publishing the landing quad before it fades in.
                        compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
                        // Public ground, sleeve and controls each have their own spring phase.
                        alpha = if (entry.route.space == Space.Public) 1f else trip?.playerAlpha ?: 1f
                    }
                    // The field owns the navigation entry until settle. Its parked layer is
                    // promoted at tap, keeping the latch free of route construction.
                    val offscreen = park && trip == null
                    val deckClass = if (offscreen) jewel?.prepared?.let { (it.model.cover != null) to dark.value } else null
                    ParkedDeck(offscreen, deckClass, jewel?.prepared?.model?.disc, Modifier.zIndex(depth.toFloat()).then(transition)) { warm ->
                        ScreenPlane(scope, saves, saveKey = layerKey) {
                            androidx.compose.runtime.CompositionLocalProvider(
                                app.mimi.player.ui.player.LocalDiscHandoff provides (trip?.handoff ?: warm),
                                app.mimi.player.ui.player.LocalCaseDeck provides reusable,
                            ) { screen.content(scope, entry.route) }
                        }
                    }
                }
            }
            // Retain the settings page after its first mount, including an immediate user open.
            var settingsMounted by remember { mutableStateOf(false) }
            val mountSettings = settingsMounted || settingsOpen || LocalNativeLaunch.current?.drawn?.value != false
            if (settings != null && mountSettings) key(mode) {
                if (!settingsMounted) SideEffect { settingsMounted = true }
                val entry = remember { NavEntry(Long.MIN_VALUE, Route.Settings(state.space)) }
                val depth = (headingDepth.coerceAtLeast(0) + 1) * LayerStep
                val scope = screenScope(
                    navigator, entry, insets, stack, depth, state.top.route is Route.Settings && turn.settledOpen && !paperActive,
                    turn, chromeTop, pageMoving, viewportStable, mode, page,
                )
                SettingsTurn(settings, scope, turn, settingsOpen, Modifier.zIndex(depth.toFloat()))
            }
        }
        if (paperSheet != null) {
            val layer = remember(stack) { stack.mount(Int.MAX_VALUE) }
            DisposableEffect(layer) {
                layer.attach()
                onDispose { layer.close() }
            }
            PaperSheetHost(paperSheet, onCovered = layer::setCovering)
        }
    }
}

private const val LayerStep = 16

// Keep the same composition slots when a parked field becomes visible or the old
// one parks again. Depth controls painting and input. A non-field page still needs
// navigation order for normal push/pop transitions.
internal fun fieldPageOrder(active: List<NavEntry>, parked: Set<NavEntry>): List<NavEntry> {
    if (parked.isEmpty() && active.size <= 1) return active
    val pages = (active + parked).distinctBy { it.id }
    return if (pages.all { it.route is Route.Library }) pages.sortedBy { it.id } else pages
}

internal fun sceneSlots(space: Space, active: List<NavEntry>): List<NavEntry?> =
    Tab.inSpace(space).filter { it != Tab.NowPlaying }.map { tab ->
        active.firstOrNull { it.route == Route.Library(space, tab) }
    }

@Composable
private fun screenScope(
    navigator: Navigator,
    entry: NavEntry,
    insets: WindowInsets,
    covers: CoverStack,
    depth: Int,
    interactive: Boolean,
    turn: SettingsMotion,
    chromeTop: State<Float>,
    pageMoving: State<Boolean>,
    viewportStable: State<Boolean>,
    mode: LibraryMode,
    pageMotion: PageMotion,
    directFieldHeading: Boolean = false,
    stageDirection: Int = 0,
): MimiScreenScope {
    val layer = remember(covers, depth) { covers.mount(depth) }
    DisposableEffect(layer) {
        layer.attach()
        onDispose { layer.close() }
    }
    val enabled = rememberUpdatedState(interactive)
    val fieldHeading = rememberUpdatedState(directFieldHeading)
    val parkedDirection = rememberUpdatedState(stageDirection)
    return remember(navigator, entry, insets, layer, turn, mode, pageMotion) {
        MimiScreenScope(
            navigator, entry, insets, layer, enabled, turn.gear.asState(), chromeTop, pageMoving,
            viewportStable, mode, pageMotion, fieldHeading, parkedDirection,
        )
    }
}

@Composable
private fun ScreenPlane(
    screen: MimiScreenScope,
    saves: SaveableStateHolder,
    modifier: Modifier = Modifier,
    parked: Boolean = false,
    saveKey: Long = screen.entry.id,
    content: @Composable () -> Unit,
) {
    val input = when {
        parked -> ParkedFieldChrome.then(InactiveSemantics)
        screen.interactive -> Modifier
        else -> InactiveSurface
    }
    Box(modifier.fillMaxSize().then(input)) {
        saves.SaveableStateProvider(saveKey, content)
    }
}

private val InactiveSemantics = Modifier.clearAndSetSemantics { hideFromAccessibility() }

internal val InactiveSurface = InactiveSemantics
    .pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
            }
        }
    }
