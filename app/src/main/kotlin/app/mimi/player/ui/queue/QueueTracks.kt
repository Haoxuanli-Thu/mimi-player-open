package app.mimi.player.ui.queue

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Immutable rows prepared for one stable input list. Callers replace the list when its order or data changes. */
@Immutable
class PreparedQueueTracks internal constructor(
    internal val source: List<QueueTrack>,
    internal val all: QueueRows,
    private val folders: Map<String, QueueRows>,
) {
    val size: Int get() = all.entries.size
    internal val hasFolders: Boolean get() = folders.size > 1
    internal fun folder(path: String): QueueRows = folders[path] ?: folders.getValue("")
}

/**
 * Builds row keys, display values, and lookup indexes off the UI thread. Prepare a snapshot
 * when the playback queue changes and keep it mounted so Compose can measure the first viewport.
 */
suspend fun prepareQueueTracks(tracks: List<QueueTrack>): PreparedQueueTracks = withContext(Dispatchers.Default) {
    val all = QueueRowsBuilder(tracks.size)
    val folders = mutableMapOf("" to QueueFolderBuilder())
    val occurrences = mutableMapOf<String, Int>()
    tracks.forEachIndexed { index, track ->
        if (index % 256 == 0) ensureActive()
        val folder = track.folder.trim('/')
        val occurrence = occurrences.getOrDefault(track.entryKey, 0)
        occurrences[track.entryKey] = occurrence + 1
        val row = TrackEntry(
            track = track,
            number = (index + 1).toString().padStart(2, '0'),
            folder = folder,
            duration = if (track.durationMs > 0) queueClock(track.durationMs) else "—",
            key = "track:${track.entryKey.length}:${track.entryKey}:$occurrence",
        )
        all.add(row)
        var parent = ""
        var group = folders.getValue(parent)
        for (name in folder.split('/')) {
            if (name.isEmpty()) break
            val path = if (parent.isEmpty()) name else "$parent/$name"
            group.children.getOrPut(name) { FolderEntry(name, path) }
            group = folders.getOrPut(path, ::QueueFolderBuilder)
            parent = path
        }
        if (parent == folder) group.tracks.add(row)
    }
    val groupedRows = folders.mapValues { (path, group) ->
        ensureActive()
        QueueRowsBuilder(1 + group.children.size + group.tracks.size).run {
            add(QueuePath(path))
            group.children.values.forEach(::add)
            group.tracks.forEach(::add)
            build()
        }
    }
    PreparedQueueTracks(tracks, all.build(), groupedRows)
}

internal sealed interface QueueEntry {
    val key: String
    val kind: Int
}

internal data class TrackEntry(
    val track: QueueTrack,
    val number: String,
    val folder: String,
    val duration: String,
    override val key: String,
) : QueueEntry {
    override val kind = 0
}

internal data class FolderEntry(val name: String, val path: String) : QueueEntry {
    override val key = "folder:$path"
    override val kind = 1
}

internal data class QueuePath(val path: String) : QueueEntry {
    override val key = "path"
    override val kind = 2
}

internal class QueueRows(
    val entries: List<QueueEntry>,
    private val byId: Map<String, Int>,
    private val byEntryKey: Map<String, Int>,
) {
    fun currentIndex(id: String?, entryKey: String?): Int =
        if (entryKey != null) byEntryKey[entryKey] ?: -1 else byId[id] ?: -1
}

private class QueueFolderBuilder {
    val children = linkedMapOf<String, FolderEntry>()
    val tracks = mutableListOf<TrackEntry>()
}

private class QueueRowsBuilder(capacity: Int) {
    private val entries = ArrayList<QueueEntry>(capacity)
    private val byId = mutableMapOf<String, Int>()
    private val byEntryKey = mutableMapOf<String, Int>()

    fun add(entry: QueueEntry) {
        if (entry is TrackEntry) {
            byId.putIfAbsent(entry.track.id, entries.size)
            byEntryKey.putIfAbsent(entry.track.entryKey, entries.size)
        }
        entries.add(entry)
    }

    fun build() = QueueRows(entries, byId, byEntryKey)
}
