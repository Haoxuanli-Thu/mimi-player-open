package app.mimi.player.ui.public

import androidx.compose.runtime.*
import app.mimi.player.core.Download
import app.mimi.player.core.OfflineStatus
import app.mimi.player.core.RemoteCore
import app.mimi.player.ui.copy.Copy.Sheets
import kotlinx.coroutines.CancellationException

internal data class AlbumProgress(
    val total: Int,
    val ready: Set<String>,
    val pending: Boolean = false,
    val error: String = "",
) {
    constructor(status: OfflineStatus) : this(status.total, status.offlineTrackIds.toSet())

    val remaining get() = (total - ready.size).coerceAtLeast(0)
    val stateLabel get() = when {
        pending -> Sheets.downloading
        total == 0 -> Sheets.noTracks
        remaining > 0 -> Sheets.progress
        else -> Sheets.allDownloaded
    }

    fun update(event: Download) = when {
        event.error.isNotEmpty() -> copy(error = event.error, pending = false)
        event.status != null -> AlbumProgress(event.status)
        else -> copy(ready = ready + event.trackIds)
    }
}

/** A download can outlive its sheet. Only retain pending jobs in this privacy epoch. */
internal class AlbumDownloads(private val remote: RemoteCore) {
    private val pending = mutableMapOf<String, AlbumDownload>()
    private var visible: AlbumDownload? = null

    fun open(id: String): AlbumDownload {
        val job = pending[id] ?: AlbumDownload(id)
        visible = job
        return job
    }

    fun close(job: AlbumDownload) {
        if (visible === job) visible = null
    }

    suspend fun observe(notify: (String) -> Unit) {
        remote.downloads.collect { event ->
            val job = pending[event.workId] ?: return@collect
            val next = job.progress?.update(event) ?: return@collect
            job.progress = next
            if (!next.pending) {
                pending.remove(job.id)
                if (visible !== job) notify(next.error.ifEmpty { "作品已离线" })
            }
        }
    }

    inner class AlbumDownload(val id: String) {
        var progress by mutableStateOf<AlbumProgress?>(null)
        var deleting by mutableStateOf(false)
            private set
        var failure by mutableStateOf<String?>(null)
            private set

        suspend fun load() {
            if (progress != null) return
            try {
                progress = AlbumProgress(remote.workStatus(id))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                failure = error.message ?: "无法读取离线内容"
            }
        }

        suspend fun start() {
            val current = progress ?: return
            if (current.pending || deleting || pending.containsKey(id)) return
            pending[id] = this
            progress = current.copy(pending = true, error = "")
            failure = null
            try {
                remote.download(id)
            } catch (cancelled: CancellationException) {
                pending.remove(id)
                progress = current
                throw cancelled
            } catch (error: Exception) {
                pending.remove(id)
                progress = current.copy(error = error.message ?: "下载失败")
            }
        }

        suspend fun delete(): Boolean {
            val current = progress ?: return false
            if (current.pending || deleting || current.ready.isEmpty()) return false
            deleting = true
            failure = null
            try {
                progress = AlbumProgress(remote.deleteOffline(id))
                return true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                failure = error.message ?: "无法删除离线文件"
                return false
            } finally {
                deleting = false
            }
        }
    }
}
