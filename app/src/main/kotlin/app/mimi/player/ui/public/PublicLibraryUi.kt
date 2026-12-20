package app.mimi.player.ui.public

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import app.mimi.player.LocalNativeLaunch
import app.mimi.player.core.IndexedRows
import app.mimi.player.core.Kind
import app.mimi.player.core.LibraryCore
import app.mimi.player.core.LibrarySnapshot
import app.mimi.player.core.LibraryStyle
import app.mimi.player.core.MimiCore
import app.mimi.player.core.PublicTab as CoreTab
import app.mimi.player.core.Space
import app.mimi.player.core.Work
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withTimeoutOrNull

class PublicLibraryUi internal constructor(
    private val projection: PublicProjection,
    val playback: PublicPlayback,
    val covers: PublicCoverCache,
) {
    val albums: List<PublicAlbum> get() = projection.albums
    val loaded: Boolean get() = projection.loaded

    fun album(albumId: String?): PublicAlbum? = albumId?.let(projection.albums::row)

    fun albumsForGame(game: String): List<PublicAlbum> =
        projection.gameAlbums[game].orEmpty().mapNotNull(projection.albums::row)
}

/** Begin projecting as soon as the public index arrives, in parallel with resource loading. */
internal fun startPublicProjection(core: MimiCore, scope: CoroutineScope) =
    publicProjections(core, prepareShelf = true).stateIn(scope, SharingStarted.Eagerly, EmptyProjection)

private fun publicProjections(core: MimiCore, prepareShelf: Boolean = false) = flow {
    var previous: LibrarySnapshot? = null
    var public = EmptyProjection
    core.library.state.collect { snapshot ->
        val next = snapshot.projectPublic(previous, public)
        public = if (prepareShelf && !public.loaded && next.loaded && snapshot.epoch == 0L) {
            next.prepareLaunchShelf(core)
        } else next
        previous = snapshot.takeIf { it.space == Space.PUBLIC }
        emit(public)
    }
}.distinctUntilChanged().flowOn(Dispatchers.Default).conflate()

/** Keep this projection at the public navigation stack so all of its routes reuse the cover cache. */
@Composable
fun rememberPublicLibraryUi(core: MimiCore): PublicLibraryUi {
    val library = core.library
    val eager = LocalNativeLaunch.current?.projection
    val shelf by if (eager != null) eager.collectAsState()
        else remember(library) { publicProjections(core) }.collectAsState(EmptyProjection)
    val playbackSource = core.playback
    val clock = remember(playbackSource) {
        playbackSource.state.map {
            PublicPlayback(it.workId.ifEmpty { null }, it.trackId.ifEmpty { null }, it.playRequested)
        }.distinctUntilChanged()
    }
    val playback by clock.collectAsState(PublicPlayback())
    val covers = remember(library) { PublicCoverCache { library.readScopedArtwork(it, Space.PUBLIC) } }
    val visiblePlayback = playback.takeIf { it.albumId?.let(shelf.albums::row) != null } ?: PublicPlayback()
    return remember(shelf, visiblePlayback, covers) { PublicLibraryUi(shelf, visiblePlayback, covers) }
}

/** Wait for the requested public track identity before handing off to the player. */
suspend fun MimiCore.playPublic(request: PublicPlayRequest): Boolean {
    val work = library.state.value.publicWork(request.albumId) ?: return false
    if (work.track(request.trackId) == null) return false
    return try {
        val current = playback.state.value
        if (current.workId == request.albumId && current.trackId == request.trackId) {
            if (!current.playRequested) playback.toggle()
        } else {
            val resume = work.resume?.takeIf {
                request.resume && work.kind == Kind.OST && it.trackId == request.trackId
            }
            playback.play(request.albumId, request.trackId, positionMs = resume?.positionMs ?: 0L)
        }
        withTimeoutOrNull(1_500L) {
            playback.state.first { it.workId == request.albumId && it.trackId == request.trackId }
        } != null
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // The core reports playback failures through its notice stream.
        false
    }
}

internal class PublicProjection(
    val albums: IndexedRows<PublicAlbum>,
    val gameAlbums: Map<String, List<String>>,
    val loaded: Boolean,
    val launchShelf: ShelfCatalog? = null,
) {
    fun prepareLaunchShelf(core: MimiCore): PublicProjection {
        val prefs = core.settings.preferences.value
        if (prefs.libraryStyle == LibraryStyle.FIELD && prefs.publicFieldVisible) return this
        val tab = if (prefs.publicTab == CoreTab.OST) PublicTab.Ost else PublicTab.Ambient
        return PublicProjection(albums, gameAlbums, loaded, ShelfCatalog(tab, albums, loaded))
    }
}

private val EmptyProjection = PublicProjection(IndexedRows.from(emptyList(), PublicAlbum::id), emptyMap(), false)

private fun LibrarySnapshot.projectPublic(previous: LibrarySnapshot?, old: PublicProjection): PublicProjection {
    if (space != Space.PUBLIC) return EmptyProjection
    val prior = previous?.takeIf { it.epoch == epoch } ?: return rebuildProjection(null, old)
    val changed = changedWorksSince(prior) ?: return rebuildProjection(prior, old)
    var albums = old.albums
    var regroup = false
    for (work in changed) {
        val before = albums.row(work.id) ?: return rebuildProjection(prior, old)
        val after = work.projectAlbum(epoch, prior.work(work.id), before) ?: return rebuildProjection(prior, old)
        if (after == before) continue
        albums = albums.replace(work.id, after)
        regroup = regroup || before.ostGame() != after.ostGame()
    }
    if (albums === old.albums && loaded == old.loaded) return old
    return PublicProjection(albums, if (regroup) albums.groupAlbumIds() else old.gameAlbums, loaded)
}

private fun LibrarySnapshot.rebuildProjection(previous: LibrarySnapshot?, old: PublicProjection): PublicProjection {
    val albums = works.mapNotNull { work ->
        val prior = previous?.work(work.id)
        val cached = if (prior == null) null else old.albums.row(work.id)
        if (prior === work && cached != null) cached else work.projectAlbum(epoch, prior, cached)
    }
    return PublicProjection(IndexedRows.from(albums, PublicAlbum::id), albums.groupAlbumIds(), loaded)
}

private fun List<PublicAlbum>.groupAlbumIds(): Map<String, List<String>> {
    val groups = LinkedHashMap<String, MutableList<String>>()
    for (album in this) {
        val game = album.ostGame() ?: continue
        groups.getOrPut(game, ::ArrayList).add(album.id)
    }
    return groups
}

private fun PublicAlbum.ostGame(): String? =
    if (kind == PublicAlbumKind.Ost) game.ifEmpty { displayTitle } else null

private fun Work.projectAlbum(epoch: Long, before: Work?, cached: PublicAlbum?): PublicAlbum? {
    val albumKind = when (kind) {
        Kind.OST -> PublicAlbumKind.Ost
        Kind.AMBIENT -> PublicAlbumKind.Ambient
        Kind.ASMR -> return null
    }
    val projectedTracks = if (cached != null && tracks === before?.tracks) cached.tracks
    else tracks.map { PublicTrack(it.id, it.title.ifEmpty { it.displayTitle }, it.durationMs) }
    return PublicAlbum(
        id = id,
        title = title,
        kind = albumKind,
        tracks = projectedTracks,
        game = game,
        albumOrder = albumOrder,
        favorite = favorite,
        cover = artworkSource(epoch),
        remote = remote,
        lastPlayedMs = lastPlayedMs,
        resumeTrackId = resume?.trackId,
    )
}

internal fun Work.artworkSource(epoch: Long): PublicCoverSource? =
    if (cover.isNotEmpty() || (!artworkKnownMissing && tracks.isNotEmpty())) PublicCoverSource(id, cover, epoch)
    else null

internal suspend fun LibraryCore.readScopedArtwork(source: PublicCoverSource, space: Space): ByteArray? {
    val snapshot = state.value
    if (snapshot.space != space || snapshot.epoch != source.epoch ||
        snapshot.work(source.workId)?.cover != source.reference
    ) return null
    return try {
        val token = artwork(source.workId) ?: return null
        if (token.epoch != source.epoch || token.workId != source.workId) return null
        if (source.reference.isNotEmpty() && token.reference != source.reference) return null
        readArtwork(token)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
}

private fun LibrarySnapshot.publicWork(id: String): Work? =
    if (space == Space.PUBLIC) work(id)?.takeIf { it.kind != Kind.ASMR } else null
