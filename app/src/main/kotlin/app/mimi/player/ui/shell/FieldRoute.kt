package app.mimi.player.ui.shell

import kotlinx.coroutines.flow.distinctUntilChanged

import kotlinx.coroutines.flow.map

import app.mimi.player.field.scenes.*

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import androidx.compose.ui.graphics.asAndroidBitmap
import android.os.Trace
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import app.mimi.player.BuildConfig
import app.mimi.player.core.Kind
import app.mimi.player.core.LibrarySnapshot
import app.mimi.player.core.MimiCore
import app.mimi.player.core.Space as CoreSpace
import app.mimi.player.core.Work
import app.mimi.player.field.render.FieldCoverSource
import app.mimi.player.field.render.FieldFonts
import app.mimi.player.field.render.FieldPrintKeys
import app.mimi.player.field.render.FieldRenderer
import app.mimi.player.field.render.FieldScene
import app.mimi.player.field.render.FieldSurfaceView
import app.mimi.player.field.scenes.ShelfScene
import app.mimi.player.field.scenes.SevenField
import app.mimi.player.field.ui.FieldAlbum
import app.mimi.player.field.ui.FieldCatalog
import app.mimi.player.field.ui.FieldColor
import app.mimi.player.field.ui.FieldItem
import app.mimi.player.field.ui.FieldLibrary
import app.mimi.player.field.ui.FieldMemory
import app.mimi.player.field.ui.FieldNow
import app.mimi.player.field.ui.FieldOpen
import app.mimi.player.field.ui.FieldPlay
import app.mimi.player.field.ui.FieldScreen
import app.mimi.player.field.ui.FieldStageFrame
import app.mimi.player.field.ui.FieldStagePose
import app.mimi.player.ui.press.PressCoverPalette
import app.mimi.player.ui.press.PressColors
import app.mimi.player.ui.press.PressPrint
import app.mimi.player.ui.press.renderSleevePrint
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.public.PublicAlbum
import app.mimi.player.ui.public.PublicAlbumKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal val LocalFieldDeck = compositionLocalOf<FieldDeck?> { null }

internal enum class FieldTarget(val library: FieldLibrary, val hiddenFavorites: Boolean = false) {
    Ost(FieldLibrary.Soundtracks),
    Ambient(FieldLibrary.Ambient),
    Favorites(FieldLibrary.Favorites),
    Works(FieldLibrary.Works),
    FavoriteWorks(FieldLibrary.Works, hiddenFavorites = true),
}

internal class FieldDeck(
    val session: FieldSession,
    private val snapshots: androidx.compose.runtime.State<LibrarySnapshot>,
    val scope: CoreSpace,
    val epoch: Long,
    val selected: Boolean,
) {
    val snapshot get() = snapshots.value

    constructor(session: FieldSession, snapshot: LibrarySnapshot, scope: CoreSpace, epoch: Long, selected: Boolean) :
        this(session, mutableStateOf(snapshot), scope, epoch, selected)

    fun library(entry: NavEntry): FieldTarget? {
        if (!selected) return null
        val route = entry.route as? Route.Library ?: return null
        return when (scope) {
            CoreSpace.PUBLIC -> if (route.space == Space.Public) when (route.tab) {
                Tab.Ost -> FieldTarget.Ost
                Tab.Ambient -> FieldTarget.Ambient
                Tab.Favorites -> FieldTarget.Favorites
                else -> null
            } else null
            CoreSpace.HIDDEN -> if (route.space == Space.Hidden) when (route.tab) {
                Tab.Works -> FieldTarget.Works
                Tab.Favorites -> FieldTarget.FavoriteWorks
                else -> null
            } else null
        }
    }
}

internal class FieldDisplay(
    val entry: NavEntry,
    val scope: CoreSpace,
    val epoch: Long,
    val catalog: FieldCatalog,
    val scene: FieldScene?,
) {
    var token by mutableLongStateOf(0L)
    var headBottomPx by mutableStateOf<Float?>(null)
    var chromeTopPx by mutableStateOf<Float?>(null)
    var chromeOnly by mutableStateOf(false)
    val pose = FieldStagePose()
    var chromeRecorded = false
    private val placement = CompletableDeferred<Unit>()
    // A prepared catalogue does not imply that TextureView has latched an image.
    val sceneFrame = CompletableDeferred<Unit>()
    var frame: FieldStageFrame? = null
        private set

    fun placed(frame: FieldStageFrame) {
        this.frame = frame
        if (placement.complete(Unit)) fieldPhase("placed", token)
    }

    suspend fun awaitFrame(): FieldStageFrame {
        placement.await()
        return checkNotNull(frame)
    }
}

/** One compositor surface and renderer for this app, with independent memories for each library. */
internal class FieldSession(
    context: Context,
    private val core: MimiCore,
    private val fonts: FieldFonts?,
    val arrangement: ShelfScene = ShelfScene.Native,
    private val sharedMemory: FieldMemory? = null,
) : AutoCloseable {
    val custom: Boolean get() = arrangement != ShelfScene.Native
    val transport get() = core.playback.state
    val preferences get() = core.settings.preferences

    init {
        if (custom) SceneSounds.load(context)
    }
    private val projections = mutableMapOf<FieldTarget, FieldProjection>()
    private val filteredIds = mutableStateMapOf<FieldTarget, Set<String>>()

    fun filteredWorks(target: FieldTarget?) = target?.let { filteredIds[it] }

    fun filterWorks(favoritesOnly: Boolean, ids: Set<String>?) {
        val target = if (favoritesOnly) FieldTarget.FavoriteWorks else FieldTarget.Works
        if (ids == filteredIds[target]) return
        if (ids == null) filteredIds.remove(target) else filteredIds[target] = ids
        projections.remove(target)
    }
    private val parked = mutableStateMapOf<NavEntry, FieldDisplay>()
    private val handoff = Mutex()
    private var closed = false
    val memory = sharedMemory ?: FieldMemory()
    private val engine = lazy { FieldRenderer(context.applicationContext, fonts, FieldCoverSource(::cover)) }
    val renderer by engine

    fun suspendIfStarted() {
        if (engine.isInitialized()) renderer.suspendRendering()
    }

    var displayed by mutableStateOf<FieldDisplay?>(null)
        private set
    var pending by mutableStateOf<FieldDisplay?>(null)
        private set
    var previous by mutableStateOf<FieldDisplay?>(null)
        private set
    var arming by mutableStateOf(false)
        private set
    var staging by mutableStateOf(false)
        private set
    var stage by mutableStateOf<FieldStagePose?>(null)
    var retreat by mutableStateOf({ 0f })
    var flight by mutableStateOf({ 0f })
    var caseRetreat by mutableStateOf({ 0f })
    val parkedEntries: Set<NavEntry> get() = parked.keys
    private var renderScope: Pair<CoreSpace, Long>? = null

    fun changeScope(space: CoreSpace, epoch: Long) {
        val scope = space to epoch
        if (renderScope == scope) return
        if (renderScope != null) {
            displayed = null
            pending = null
            previous = null
            stage = null
            parked.clear()
            projections.clear()
            filteredIds.clear()
            memory.clearHidden()
            if (engine.isInitialized()) renderer.invalidateScene()
        }
        renderScope = scope
    }

    suspend fun show(
        entry: NavEntry,
        snapshot: LibrarySnapshot,
        target: FieldTarget,
        dark: Boolean,
        stageFrom: NavEntry? = null,
        onStaged: (Long) -> Unit = {},
    ) {
        changeScope(snapshot.space, snapshot.epoch)
        val catalog = catalog(snapshot, target)
        handoff.withLock { present(entry, snapshot, catalog, dark, stageFrom, onStaged) }
    }

    suspend fun catalog(snapshot: LibrarySnapshot, target: FieldTarget): FieldCatalog {
        if (!isCurrent(snapshot)) throw CancellationException("Field scope changed")
        val previous = projections[target]
        if (previous != null && previous.snapshot === snapshot) return previous.catalog
        val ids = filteredWorks(target)
        val next = withContext(Dispatchers.Default) { snapshot.toFieldCatalog(target, previous, ids) }
        if (ids !== filteredWorks(target)) throw CancellationException("Field filter changed")
        if (closed || !isCurrent(snapshot)) throw CancellationException("Field scope changed")
        projections[target] = next
        return next.catalog
    }

    suspend fun prepareAdjacent(snapshot: LibrarySnapshot, targets: Map<NavEntry, FieldTarget>) {
        if (custom) return
        val playback = core.playback.state.value
        val now = FieldNow(playback.workId, playback.trackId, playback.playRequested)
        for ((entry, target) in targets) {
            val catalog = catalog(snapshot, target)
            if (catalog.isEmpty) {
                parked.remove(entry)
                continue
            }
            val scene = catalog.prepareScene(memory, now)
            if (!isCurrent(snapshot)) return
            parked[entry] = parkedCandidate(entry, snapshot, catalog, scene)
            renderer.prewarmScene(scene)
        }
    }

    private suspend fun present(
        entry: NavEntry,
        snapshot: LibrarySnapshot,
        catalog: FieldCatalog,
        dark: Boolean,
        stageFrom: NavEntry?,
        onStaged: (Long) -> Unit,
    ) {
        if (!isCurrent(snapshot)) return
        val current = displayed
        if (current?.entry == entry && current.epoch == snapshot.epoch && current.catalog === catalog) return
        if (catalog.isEmpty) {
            publish(FieldDisplay(entry, snapshot.space, snapshot.epoch, catalog, null))
            return
        }
        val playback = core.playback.state.value
        val now = FieldNow(playback.workId, playback.trackId, playback.playRequested)
        val scene = catalog.prepareScene(memory, now, instant = current?.entry == entry && current.scene != null)
        if (custom) {
            val next = FieldDisplay(entry, snapshot.space, snapshot.epoch, catalog, scene)
            if (current != null && current.entry == stageFrom && current.entry != entry) {
                pending = next
                try {
                    // The candidate is mounted behind the still opaque current page.
                    // A failed renderer also signals readiness to show its recovery UI.
                    next.sceneFrame.await()
                    if (!closed && isCurrent(snapshot) && pending === next) publish(next)
                } finally {
                    if (pending === next) pending = null
                }
            } else publish(next)
            return
        }
        val blend = current?.scene != null && current.entry == stageFrom && current.entry != entry
        staging = true
        try {
            renderer.refreshTheme(dark)
            renderer.setNow(now.projectId, now.trackId, now.playing)
            renderer.setCovered(false)
            renderer.resumeRendering()
            val token = renderer.prepareScene(scene)
            val candidate = parkedCandidate(entry, snapshot, catalog, scene)
            candidate.token = token
            pending = candidate
            fieldPhase("prepare", token)
            renderer.sceneReady.first { it == token }
            // The next shelf has a measured, prepaintable HUD before its buffer can replace this one.
            val frame = if (current?.scene != null && current.entry != entry) {
                candidate.frame?.also { fieldPhase("placed", token) } ?: candidate.awaitFrame()
            } else null
            if (!isCurrent(snapshot)) return
            // Once armed, finish reconciling this buffer before accepting a newer route.
            // A reversal can cancel prefetch, but cannot undo a buffer already submitted to EGL.
            withContext(NonCancellable) {
                arming = true
                if (frame != null) renderer.setViewportFrame(frame.topPx, frame.bottomPx, frame.overviewDropPx)
                fieldPhase("arm", token)
                if (blend) renderer.stageTabScene(token) else renderer.presentScene(token)
                val presented = withTimeoutOrNull(4_000L) {
                    combine(renderer.presentedScene, core.hidden.privacy) { frame, scope ->
                        when {
                            scope.space != snapshot.space || scope.epoch != snapshot.epoch -> false
                            frame == token -> true
                            else -> null
                        }
                    }.first { it != null }
                }
                if (presented == true && !closed && isCurrent(snapshot)) {
                    if (blend) onStaged(token)
                    publish(candidate)
                }
            }
        } finally {
            pending = null
            arming = false
            staging = false
        }
    }

    private fun publish(next: FieldDisplay) {
        if (displayed?.entry != next.entry) previous = displayed
        parked.remove(next.entry)
        displayed = next
    }

    private fun parkedCandidate(
        entry: NavEntry,
        snapshot: LibrarySnapshot,
        catalog: FieldCatalog,
        scene: FieldScene,
    ): FieldDisplay = parked[entry]?.takeIf {
        it.scope == snapshot.space && it.epoch == snapshot.epoch && it.catalog === catalog &&
            it.scene?.selection == scene.selection && it.scene?.rememberedRows == scene.rememberedRows
    } ?: FieldDisplay(entry, snapshot.space, snapshot.epoch, catalog, scene)

    fun displayFor(entry: NavEntry): FieldDisplay? =
        displayed?.takeIf { it.entry == entry } ?: pending?.takeIf { it.entry == entry }
        ?: previous?.takeIf { it.entry == entry } ?: parked[entry]

    fun releasePrevious() {
        if (custom) { previous = null; return }
        previous?.takeIf { it.scene != null && renderScope == (it.scope to it.epoch) }?.let { old ->
            old.chromeRecorded = true
            parked[old.entry] = old
        }
        previous = null
    }

    override fun close() {
        closed = true
        projections.clear()
        parked.clear()
        if (sharedMemory == null) memory.clearHidden()
        if (engine.isInitialized()) renderer.close()
    }

    private fun isCurrent(snapshot: LibrarySnapshot) =
        core.hidden.privacy.value.let { it.space == snapshot.space && it.epoch == snapshot.epoch }

    internal fun cover(key: String, edge: Int): Bitmap? = runBlocking {
        val night = key.startsWith(FieldPrintKeys.DARK)
        val print = night || key.startsWith(FieldPrintKeys.LIGHT)
        val start = if (print) key.indexOf(':') + 1 else 0
        val separator = key.indexOf(':', start)
        if (separator <= start) return@runBlocking null
        val epoch = key.substring(start, separator).toLongOrNull() ?: return@runBlocking null
        val snapshot = core.library.state.value
        if (snapshot.epoch != epoch) return@runBlocking null
        val id = key.substring(separator + 1)
        if (print) {
            val work = snapshot.work(id) ?: return@runBlocking null
            val title = work.fieldTitle
            return@runBlocking renderSleevePrint(
                PressPrint.forWork(work.id, title, work.catalog.number),
                PressPrint.firstGlyph(title), edge,
                if (night) PressColors.Dark else PressColors.Light,
                work.pressingTint().colors(night), fonts?.serif ?: Typeface.SERIF,
            ).asAndroidBitmap()
        }
        val artwork = core.library.artwork(id) ?: return@runBlocking null
        if (artwork.epoch != epoch) return@runBlocking null
        val bytes = core.library.readArtwork(artwork) ?: return@runBlocking null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (minOf(bounds.outWidth, bounds.outHeight) / sample >= edge * 4) sample *= 2
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        })
    }
}

private fun fieldPhase(phase: String, token: Long) {
    if (BuildConfig.BUILD_TYPE == "qa" && Trace.isEnabled()) Trace.setCounter("mimi:shell:field-$phase", token)
}

@Composable
internal fun SharedFieldWindow(session: FieldSession, space: CoreSpace, epoch: Long, modifier: Modifier = Modifier) {
    val frame by session.renderer.presentedScene.collectAsState()
    val insets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    val paper = PressTheme.colors.canvas
    val canReveal = session.displayed?.let {
        it.scope == space && it.epoch == epoch && it.scene != null && frame != 0L
    } == true
    Box(modifier.background(paper).windowInsetsPadding(insets)) {
        AndroidView(
            factory = { FieldSurfaceView(it, session.renderer) },
            update = { view ->
                view.alpha = if (canReveal) session.stage?.alpha ?: 1f else 0f
            },
            modifier = Modifier.fillMaxSize().graphicsLayer {
                val cover = session.retreat().coerceIn(0f, 1f)
                val flight = session.flight().coerceIn(0f, 1f)
                scaleX = (1f - .06f * cover) * (1f - .04f * flight) * (1f - app.mimi.player.field.render.CaseMaterial.RETREAT * session.caseRetreat())
                scaleY = scaleX
                translationY = session.stage?.translationYPx ?: 0f
            },
        )
        // Dim only the physical field. The page head, mini player and tabs are separate paper planes.
        if (canReveal) Box(Modifier.matchParentSize().drawBehind {
            val amount = session.caseRetreat()
            if (amount > 0f) drawRect(
                androidx.compose.ui.graphics.Color(0xff291e18),
                alpha = app.mimi.player.field.render.CaseMaterial.DIM * amount,
            )
        }) else Box(Modifier.matchParentSize().background(paper))
    }
}

@Composable
internal fun MimiScreenScope.ScopedField(
    session: FieldSession,
    now: FieldNow,
    dark: Boolean,
    headBottomInWindow: Float,
    active: Boolean,
    onPlay: (FieldPlay) -> Unit,
    onOpen: (FieldOpen) -> Unit,
) {
    val display = session.displayFor(entry) ?: return
    val presented = !session.arming && session.displayed === display
    val pose = display.pose
    if (session.custom) {
        if (!active || (!presented && display !== session.pending && display !== session.previous)) return
        val obscured by cover.isCovered.collectAsState()
        val enabled = interactive && !isOutgoingPage && !obscured
        val route = entry.route as? Route.Library ?: return
        val deck = LocalFieldDeck.current ?: return
        if (display.scope != deck.scope || display.epoch != deck.epoch) return
        val source = session.transport
        val state = remember(session) { source.map { it.sceneReading() }.distinctUntilChanged() }
        val transport by state.collectAsState(source.value.sceneReading())
        val requested by remember(session) { source.map { it.playRequested }.distinctUntilChanged() }
            .collectAsState(source.value.playRequested)
        val prefs by session.preferences.collectAsState()
        // While music plays only the light detent tick sounds; 点击音效 off silences all.
        SideEffect { SceneSounds.playing = requested; SceneSounds.enabled = prefs.clickSounds }
        val snapshot = deck.snapshot
        val work = snapshot.takeIf { it.epoch == display.epoch && it.space == display.scope }?.work(transport.work)
        val track = work?.track(transport.track)
        val displayTitle = track?.let { it.displayTitle.ifBlank { it.title } }
        // The six themes keep their own day and night, independent of the app's dark setting.
        val sceneNight = sceneDark(session.arrangement, dark)
        ScenePaper(session.arrangement, sceneNight) {
            SevenField(
                catalog=display.catalog, memory=session.memory, scene=session.arrangement,
                now=now, prepared=display.scene, dark=sceneNight, route=route,
                transport=transport, playingTitle=displayTitle,
                samples=source, trackDuration=track?.durationMs ?: 0L,
                playingGame=if (display.scope == CoreSpace.PUBLIC) work?.game else null,
                enabled=enabled, fetch=session::cover, onPlay=onPlay, onOpen=onOpen,
                onSettings={navigator.openSettings()},
                onTab={tab-> if(navigator.state.value.top == entry)navigator.selectTab(tab)},
                onSceneFrame={display.sceneFrame.complete(Unit)},
                modifier=Modifier.fillMaxSize(),
            )
        }
        return
    }
    if (display.scene == null) return
    if (presented) SideEffect { session.stage = pose }
    val frame = pose.frame
    if (frame != null && display.frame != frame) SideEffect { display.placed(frame) }
    val covered by cover.isCovered.collectAsState()
    val keyboardHidden = WindowInsets.ime.getBottom(LocalDensity.current) == 0
    val searchVisible = active && keyboardHidden
    val renderActive = searchVisible && !isOutgoingPage
    LaunchedEffect(session, presented, covered, renderActive, now, dark, session.staging) {
        if (presented && !session.staging) {
            session.renderer.refreshTheme(dark)
            session.renderer.setNow(now.projectId, now.trackId, now.playing)
            session.renderer.setCovered(covered)
            if (renderActive) session.renderer.resumeRendering() else session.renderer.suspendRendering()
        }
    }
    val caseFlight = LocalCaseFlight.current
    LaunchedEffect(caseFlight, presented, renderActive) {
        if (presented && renderActive) caseFlight?.core?.playback?.warmRoute()
    }
    var stageLeft by remember { mutableFloatStateOf(0f) }
    var stageTop by remember { mutableFloatStateOf(Float.NaN) }
    val chrome = (tabChromeTopInWindow.value - stageTop).takeIf(Float::isFinite)
    val head = (headBottomInWindow - stageTop).takeIf(Float::isFinite)
    if (viewportMeasurementStable.value && renderActive && caseFlight?.trip == null) SideEffect {
        if (head != null) display.headBottomPx = head
        if (chrome != null) display.chromeTopPx = chrome
    }
    val fieldInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    Box(Modifier.fillMaxSize().windowInsetsPadding(fieldInsets)) {
        FieldScreen(
            renderer = session.renderer,
            memory = session.memory,
            catalog = display.catalog,
            now = now,
            dark = dark,
            headBottomPx = display.headBottomPx,
            chromeTopPx = display.chromeTopPx,
            onPlay = { request ->
                if (caseFlight == null || !stageTop.isFinite()) onPlay(request)
                else caseFlight.launch(display, androidx.compose.ui.geometry.Offset(stageLeft, stageTop), request, onPlay)
            },
            onOpen = onOpen,
            caseFocus = session.caseRetreat,
            onRestingSelection = { work, track ->
                if (session.displayed === display && caseFlight?.trip == null) caseFlight?.selection = FieldPlay(work, track, true)
            },
            modifier = Modifier.fillMaxSize().onGloballyPositioned { stageTop = it.positionInWindow().y; stageLeft = it.positionInWindow().x },
            active = searchVisible,
            covered = covered,
            inputEnabled = interactive && renderActive && !covered,
            sharedSurface = true,
            presented = presented,
            stagePose = pose,
            preparedScene = display.scene,
            replaySteps = if (BuildConfig.BUILD_TYPE == "qa") LocalFieldReplayProbe.current?.hudSteps else null,
        )
    }
}

private data class FieldProjection(val snapshot: LibrarySnapshot, val catalog: FieldCatalog)

/** Album/work name for the sleeve, booklet and disc. Each spine carries its own track title. */
internal val Work.fieldTitle: String get() = catalog.titleZh.ifBlank { title }

private fun LibrarySnapshot.toFieldCatalog(target: FieldTarget, previous: FieldProjection?, ids: Set<String>?): FieldProjection {
    if (previous != null) {
        val updates = changedWorksSince(previous.snapshot)
        if (updates != null && updates.none { work ->
            val before = previous.snapshot.work(work.id)
            val included = work.isInField(target)
            if (!included) before?.isInField(target) == true
            else before == null || !before.isInField(target) || !before.sameFieldContent(work)
        }) {
            return previous.copy(snapshot = this)
        }
    }
    val selected = works.filter { it.isInField(target) && (ids == null || it.id in ids) }
    val albums = selected.map { work ->
        val tint = work.pressingTint()
        FieldAlbum(
            id = work.id,
            title = work.fieldTitle,
            tracks = work.tracks.map { FieldItem(it.id, it.displayTitle.ifBlank { it.title }, it.durationMs) },
            cover = (if (work.cover.isBlank()) FieldPrintKeys.LIGHT else "") + "$epoch:${work.id}",
            color = FieldColor.valueOf(tint.name),
            game = work.game,
            albumOrder = work.albumOrder,
            artist = work.artist,
            catalogNumber = work.catalog.number,
            isAmbient = work.kind == Kind.AMBIENT,
        )
    }
    return FieldProjection(this, FieldCatalog.create(target.library, albums, epoch, target.hiddenFavorites))
}

private fun Work.isInField(target: FieldTarget) = when (target) {
    FieldTarget.Ost -> kind == Kind.OST
    FieldTarget.Ambient -> kind == Kind.AMBIENT
    FieldTarget.Favorites -> favorite && kind != Kind.ASMR
    FieldTarget.Works -> kind == Kind.ASMR
    FieldTarget.FavoriteWorks -> favorite && kind == Kind.ASMR
}

private fun Work.sameFieldContent(other: Work) =
    tracks === other.tracks && title == other.title && cover == other.cover && kind == other.kind &&
        game == other.game && albumOrder == other.albumOrder && artist == other.artist &&
        catalog.titleZh == other.catalog.titleZh && catalog.number == other.catalog.number

/** Use the same bundled artwork rule as the shelf for the field and now-playing pressing. */
internal fun Work.pressingTint() = PressCoverPalette.tintFor(id, title, bundledPublicCoverKey())

private fun Work.bundledPublicCoverKey(): String? {
    val albumKind = when (kind) {
        Kind.OST -> PublicAlbumKind.Ost
        Kind.AMBIENT -> PublicAlbumKind.Ambient
        Kind.ASMR -> return null
    }
    return PublicAlbum(id, title, albumKind, emptyList(), game, albumOrder).bundledCoverKey
}
