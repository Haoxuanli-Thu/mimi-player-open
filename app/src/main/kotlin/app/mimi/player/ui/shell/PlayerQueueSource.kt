package app.mimi.player.ui.shell

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.mimi.player.core.Track
import app.mimi.player.ui.queue.PreparedQueueTracks
import app.mimi.player.ui.queue.QueueTrack
import app.mimi.player.ui.queue.prepareQueueTracks
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One ordered track snapshot shared by the player and its precomposed queue. */
internal class PlayerQueueSource(val source: List<Track>) {
    val tracks: List<QueueTrack> = object : AbstractList<QueueTrack>() {
        override val size: Int get() = source.size

        override fun get(index: Int): QueueTrack {
            val track = source[index]
            return QueueTrack(track.id, track.displayTitle.ifBlank { track.title }, track.durationMs, track.folder)
        }
    }

    var preparedTracks by mutableStateOf<PreparedQueueTracks?>(null)
        private set
    private val preparation = Mutex()

    suspend fun prepare(): PreparedQueueTracks = preparation.withLock {
        preparedTracks ?: prepareQueueTracks(tracks).also { preparedTracks = it }
    }
}
