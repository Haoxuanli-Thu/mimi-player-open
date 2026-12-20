package app.mimi.player.field.ui

import app.mimi.player.field.render.FieldLane
import app.mimi.player.field.render.FieldScene
import app.mimi.player.field.render.FieldSection
import app.mimi.player.field.render.FieldSelection
import app.mimi.player.field.render.FieldTint
import app.mimi.player.field.render.FieldTrack
import kotlin.math.roundToLong

enum class FieldLibrary(val counter: String, val openLabel: String) {
    Soundtracks("游戏", "打开专辑"),
    Ambient("环境音", "打开专辑"),
    Favorites("专辑", "打开专辑"),
    Works("作品", "打开作品"),
}
enum class FieldColor { Persimmon, Bottle, Plum, Citron, Cobalt }

data class FieldItem(
    val id: String,
    val title: String,
    val durationMs: Long = 0,
)

/** Titles and cover URLs come from the library's existing display and artwork resolvers. */
data class FieldAlbum(
    val id: String,
    val title: String,
    val tracks: List<FieldItem>,
    val cover: String? = null,
    val color: FieldColor = FieldColor.Persimmon,
    val game: String? = null,
    val albumOrder: Int = 0,
    val artist: String? = null,
    val catalogNumber: String? = null,
    val isAmbient: Boolean = false,
)

data class FieldNow(val projectId: String?, val trackId: String?, val playing: Boolean)

sealed interface FieldOpen {
    data class Album(val projectId: String) : FieldOpen
    data class Game(val name: String, val sceneProjectId: String) : FieldOpen
    data class Work(val projectId: String, val trackId: String) : FieldOpen
}

data class FieldPlay(val projectId: String, val trackId: String, val fromSleeve: Boolean)

class FieldCatalog private constructor(
    val library: FieldLibrary,
    val key: String,
    internal val lanes: List<CatalogLane>,
) {
    private val laneIndices = buildMap {
        lanes.forEachIndexed { index, lane -> if (lane.id !in this) put(lane.id, index) }
    }
    private val positions = lanes.mapIndexed { lane, source -> Array(source.tracks.size) { Position(lane, it) } }
    private val tracksByProject = HashMap<String, MutableMap<String, Position>>()

    internal val renderLanes: List<FieldLane> = lanes.mapIndexed { laneIndex, lane ->
        FieldLane(
            id = lane.id,
            title = lane.title,
            cover = lane.cover,
            tint = lane.color.fieldTint(),
            items = lane.tracks.mapIndexed { row, track ->
                val project = tracksByProject.getOrPut(track.projectId) { HashMap() }
                project.putIfAbsent(track.item.id, positions[laneIndex][row])
                FieldTrack(track.item.id, track.item.title, projectId = track.projectId, number = track.number)
            },
            sections = lane.sections.map { FieldSection(it.start, it.cover) },
        )
    }

    val isEmpty: Boolean get() = lanes.isEmpty()

    /** Capture the selection for prewarming without changing the live field or its memory. */
    fun prepareScene(memory: FieldMemory, now: FieldNow, instant: Boolean = false): FieldScene {
        val remembered = memory.restore(this)
        val selected = if (isEmpty) null else initialPosition(remembered, find(now.projectId, now.trackId))
        val rows = buildMap {
            remembered?.rows?.forEachIndexed { index, row ->
                if (row >= 0) {
                    val id = remembered.catalog.lanes[index].id
                    if (laneIndex(id) >= 0) put(id, row)
                }
            }
            if (selected != null) put(lanes[selected.lane].id, selected.row)
        }
        return scene(selected, rows, instant)
    }

    internal fun find(projectId: String?, trackId: String?): Position? =
        if (projectId == null || trackId == null) null else tracksByProject[projectId]?.get(trackId)

    internal fun laneIndex(id: String): Int = laneIndices[id] ?: -1

    internal fun position(lane: Int, row: Int): Position = positions[lane][row]

    internal fun initialPosition(remembered: RememberedField?, now: Position?): Position {
        if (remembered != null) {
            val previous = remembered.selected
            val oldLane = remembered.catalog.lanes[previous.lane]
            val lane = laneIndex(oldLane.id)
            if (lane >= 0) {
                val track = oldLane.tracks[previous.row]
                val restored = find(track.projectId, track.item.id)
                if (restored?.lane == lane) return restored
                val row = remembered.rows[previous.lane].takeIf { it >= 0 }
                    ?: now?.takeIf { it.lane == lane }?.row ?: 0
                return position(lane, row.coerceIn(lanes[lane].tracks.indices))
            }
        }
        return now ?: position(0, 0)
    }

    internal fun position(selection: FieldSelection?): Position? {
        if (selection == null) return null
        val lane = laneIndex(selection.laneId)
        return find(selection.projectId, selection.trackId)?.takeIf { it.lane == lane }
    }

    internal fun scene(selected: Position?, rows: Map<String, Int>, instant: Boolean): FieldScene {
        val selection = selected?.let { position ->
            val lane = lanes[position.lane]
            val track = lane.tracks[position.row]
            FieldSelection(lane.id, track.item.id, track.projectId)
        }
        return FieldScene(key, renderLanes, selection, instant, rows)
    }

    internal fun open(position: Position): FieldOpen {
        val lane = lanes[position.lane]
        val track = lane.tracks[position.row]
        if (library == FieldLibrary.Works) return FieldOpen.Work(track.projectId, track.item.id)
        return lane.game?.let { FieldOpen.Game(it, track.projectId) } ?: FieldOpen.Album(track.projectId)
    }

    companion object {
        /** Build the display catalogue and renderer indices on the library's background dispatcher. */
        fun create(
            library: FieldLibrary,
            albums: List<FieldAlbum>,
            privacyEpoch: Long = 0,
            hiddenFavorites: Boolean = false,
        ): FieldCatalog {
            val lanes = when (library) {
                FieldLibrary.Soundtracks -> albums.groupBy { it.game?.takeIf(String::isNotEmpty) ?: it.title }
                    .mapNotNull { (game, group) ->
                        val ordered = group.filter { it.tracks.isNotEmpty() }.sortedBy(FieldAlbum::albumOrder)
                        when (ordered.size) {
                            0 -> null
                            1 -> albumLane(ordered.single(), library)
                            else -> gameLane(game, ordered)
                        }
                    }
                else -> albums.filter { it.tracks.isNotEmpty() }.map { albumLane(it, library) }
            }
            val key = when (library) {
                FieldLibrary.Soundtracks -> "public|ost"
                FieldLibrary.Ambient -> "public|ambient"
                FieldLibrary.Favorites -> "public|favorites"
                FieldLibrary.Works -> if (hiddenFavorites) "hidden|favorites|$privacyEpoch" else "hidden|library|$privacyEpoch"
            }
            return FieldCatalog(library, key, lanes)
        }

        private fun albumLane(album: FieldAlbum, library: FieldLibrary): CatalogLane {
            val subtitle = when {
                library == FieldLibrary.Works -> listOfNotNull(album.artist, album.catalogNumber)
                    .filter(String::isNotEmpty).joinToString(" · ")
                album.isAmbient || library == FieldLibrary.Ambient -> "环境音"
                !album.game.isNullOrEmpty() && album.game != album.title -> album.game
                else -> formatTrackTime(album.tracks.sumOf(FieldItem::durationMs)).ifEmpty { "0:00" }
            }
            return CatalogLane(
                album.id, album.title, subtitle, album.cover, album.color, null,
                album.tracks.map { CatalogTrack(album.id, it) },
                work = album.game?.takeIf(String::isNotEmpty),
            )
        }

        private fun gameLane(game: String, albums: List<FieldAlbum>): CatalogLane {
            val tracks = ArrayList<CatalogTrack>()
            val sections = albums.map { album ->
                val scene = if (album.title.startsWith(game)) {
                    album.title.removePrefix(game).trimStart { it.isWhitespace() || it in "·:：-—–_|" }
                } else {
                    album.title
                }
                val section = CatalogSection(scene.ifEmpty { album.title }, tracks.size, album.tracks.size, album.cover)
                album.tracks.forEachIndexed { index, item ->
                    tracks.add(CatalogTrack(album.id, item, index + 1, section))
                }
                section
            }
            return CatalogLane(
                "game|$game", game, "", albums.first().cover, albums.first().color, game, tracks, sections,
            )
        }
    }
}

internal data class CatalogTrack(
    val projectId: String,
    val item: FieldItem,
    val number: Int? = null,
    val section: CatalogSection? = null,
)

internal data class CatalogSection(val title: String, val start: Int, val count: Int, val cover: String?)

internal data class CatalogLane(
    val id: String,
    val title: String,
    val subtitle: String,
    val cover: String?,
    val color: FieldColor,
    val game: String?,
    val tracks: List<CatalogTrack>,
    val sections: List<CatalogSection> = emptyList(),
    /** The work (game) this lane belongs to, also for a single-album lane; scenes pick per-work models by it. */
    val work: String? = game,
)

internal data class Position(val lane: Int, val row: Int)

private fun FieldColor.fieldTint() = when (this) {
    FieldColor.Persimmon -> FieldTint.Persimmon
    FieldColor.Bottle -> FieldTint.Bottle
    FieldColor.Plum -> FieldTint.Plum
    FieldColor.Citron -> FieldTint.Citron
    FieldColor.Cobalt -> FieldTint.Cobalt
}

/** Keep with the route host and discard with the private session on lock. */
class FieldMemory {
    private val fields = mutableMapOf<String, RememberedField>()
    internal var hiddenGeneration = 0L
        private set

    fun clearHidden() {
        hiddenGeneration++
        fields.keys.removeAll { it.startsWith("hidden|") }
    }

    internal fun restore(catalog: FieldCatalog): RememberedField? = fields[catalog.key]

    internal fun save(catalog: FieldCatalog, position: Position, rows: IntArray, generation: Long) {
        if (catalog.library == FieldLibrary.Works && generation != hiddenGeneration) return
        val field = fields[catalog.key]
        if (field != null && field.rows === rows) {
            field.selected = position
        } else {
            fields[catalog.key] = RememberedField(catalog, position, rows)
        }
    }
}

internal class RememberedField(val catalog: FieldCatalog, var selected: Position, val rows: IntArray)

internal fun counterDigits(count: Int): Int = count.toString().length.coerceAtLeast(2)

internal fun formatTrackTime(ms: Long): String {
    if (ms <= 0) return ""
    val seconds = (ms / 1000.0).roundToLong()
    val hours = seconds / 3600
    val minutes = seconds / 60 % 60
    val remaining = (seconds % 60).toString().padStart(2, '0')
    return if (hours > 0) "$hours:${minutes.toString().padStart(2, '0')}:$remaining" else "$minutes:$remaining"
}
