package app.mimi.player.ui.public

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import app.mimi.player.core.Classification
import app.mimi.player.core.LibraryCore
import app.mimi.player.core.LibrarySnapshot
import app.mimi.player.core.MediaCore
import app.mimi.player.core.MimiCore
import app.mimi.player.core.PlaybackState
import app.mimi.player.core.Privacy
import app.mimi.player.core.Space
import app.mimi.player.core.Track
import app.mimi.player.core.Work
import app.mimi.player.ui.press.PressCoverPalette
import app.mimi.player.ui.press.PressTint
import kotlinx.coroutines.flow.StateFlow

class HiddenLibraryUi internal constructor(
    private val privacy: StateFlow<Privacy>,
    private val snapshot: LibrarySnapshot?,
    val epoch: Long,
    val playback: StateFlow<PlaybackState>,
    internal val classification: StateFlow<Classification>,
    internal val media: MediaCore,
    internal val covers: PublicCoverCache?,
    private val library: LibraryCore,
    internal val filters: HiddenTabFilters = HiddenTabFilters(),
) {
    val isOpen: Boolean get() = privacy.value.let { it.space == Space.HIDDEN && it.epoch == epoch }
    val works: List<Work> get() = if (isOpen) snapshot?.works.orEmpty() else emptyList()
    val loaded: Boolean get() = isOpen && snapshot?.loaded == true
    internal val visibleSnapshot: LibrarySnapshot? get() = snapshot.takeIf { isOpen }

    fun work(id: String): Work? = if (isOpen) snapshot?.work(id) else null

    internal suspend fun removeSelection(ids: Set<String>): Boolean {
        if (!isOpen || ids.isEmpty()) return false
        check(ids.all { work(it) != null }) { "Selection is outside the current library" }
        library.removeBatch(ids)
        return isOpen
    }
}

/** Keep the same scoped cache across the hidden library, favorites, and work routes. */
@Composable
fun rememberHiddenLibraryUi(core: MimiCore): HiddenLibraryUi {
    val library = core.library
    val privacy = core.hidden.privacy
    val scope by privacy.collectAsState()
    val snapshot by library.state.collectAsState()
    val visible = snapshot.takeIf { it.space == Space.HIDDEN && it.epoch == scope.epoch && scope.space == Space.HIDDEN }
    val covers = remember(library, scope.space, scope.epoch) {
        if (scope.space == Space.HIDDEN) PublicCoverCache(sampleColors = true) { library.readScopedArtwork(it, Space.HIDDEN) }
        else null
    }
    DisposableEffect(covers) { onDispose { covers?.close() } }
    val playback = core.playback.state
    val media = core.media
    val filters = remember(privacy, scope.epoch, scope.space) { HiddenTabFilters() }
    return remember(privacy, visible, scope.epoch, playback, media, covers, library, filters) {
        HiddenLibraryUi(privacy, visible, scope.epoch, playback, library.classification, media, covers, library, filters)
    }
}

/** Held by this hidden session only. A tab can leave composition without losing its choices. */
internal class HiddenTabFilters {
    private val works = mutableStateOf(HiddenFilters())
    private val favorites = mutableStateOf(HiddenFilters())
    operator fun get(favoritesOnly: Boolean) = if (favoritesOnly) favorites else works
}

data class HiddenWorkSelection(
    val work: Work,
    val track: Track,
    val index: Int,
    val cover: ImageBitmap?,
    val tint: PressTint = PressCoverPalette.tintFor(work.id, work.title),
)

/** Resolve the work and entry track without starting transport. Shell renders the shared reader in [content]. */
@Composable
fun HiddenWorkPage(
    library: HiddenLibraryUi,
    workId: String,
    initialTrackId: String? = null,
    selectedTrackId: String? = null,
    modifier: Modifier = Modifier,
    artworkPrefetchAllowed: Boolean = true,
    content: @Composable (HiddenWorkSelection) -> Unit,
) {
    val work = library.work(workId) ?: return
    val covers = library.covers ?: return
    val entryTrackId = remember(library.epoch, workId, initialTrackId) {
        val now = library.playback.value
        resolveHiddenTrackIndex(work, initialTrackId, now.trackId.takeIf { now.workId == workId })
            .takeIf { it >= 0 }?.let { work.tracks[it].id }
    }
    val index = resolveHiddenTrackIndex(work, selectedTrackId ?: initialTrackId, entryTrackId)
    val track = work.tracks.getOrNull(index) ?: return
    val edge = with(LocalDensity.current) { 320.dp.roundToPx() }
    val request = work.artworkSource(library.epoch)?.let { CoverRequest(it, edge) }
    val image by covers.observe(request, allowSizeFallback = true)
    val tint = remember(work.id, work.title, covers, request, image) {
        val color = if (image != null) covers.primaryColor(request, allowSizeFallback = true) else null
        PressCoverPalette.tintFor(work.id, work.title, color = color)
    }
    LaunchedEffect(covers, request, artworkPrefetchAllowed) {
        if (artworkPrefetchAllowed && request != null) covers.prefetch(listOf(request))
    }
    Box(modifier.fillMaxSize()) { content(HiddenWorkSelection(work, track, index, image, tint)) }
}

internal fun resolveHiddenTrackIndex(work: Work, requested: String?, previous: String?): Int {
    for (id in arrayOf(requested, previous, work.resume?.trackId)) {
        val index = id?.let(work::trackIndex) ?: continue
        if (index >= 0) return index
    }
    return if (work.tracks.isEmpty()) -1 else 0
}
