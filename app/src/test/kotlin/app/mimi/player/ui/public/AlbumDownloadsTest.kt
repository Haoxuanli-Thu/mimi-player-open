package app.mimi.player.ui.public

import app.mimi.player.core.Download
import app.mimi.player.core.FakeMimiCore
import app.mimi.player.core.OfflineStatus
import app.mimi.player.core.RemoteCore
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class AlbumDownloadsTest {
    @Test fun completedBackgroundJobNotifiesOnceAndReopensFromCore() = runBlocking {
        val remote = TestRemote()
        val downloads = AlbumDownloads(remote)
        val notices = mutableListOf<String>()
        val observer = launch(start = CoroutineStart.UNDISPATCHED) { downloads.observe { notices += it } }
        val job = downloads.open("album")
        job.load()
        job.start()
        downloads.close(job)
        val completed = Download("album", status = OfflineStatus(1, listOf("a"), false))
        remote.downloads.emit(completed)
        remote.downloads.emit(completed)
        yield()
        assertEquals(listOf("作品已离线"), notices)
        assertNotSame(job, downloads.open("album"))
        observer.cancelAndJoin()
    }

    @Test fun progressSurvivesReopenAndIgnoresOtherAlbums() = runBlocking {
        val remote = TestRemote()
        val downloads = AlbumDownloads(remote)
        val observer = launch(start = CoroutineStart.UNDISPATCHED) { downloads.observe { fail(it) } }
        val job = downloads.open("album")
        job.load()
        job.start()
        downloads.close(job)
        assertSame(job, downloads.open("album"))
        job.start()
        assertEquals(1, remote.starts)
        assertFalse(job.delete())
        remote.downloads.emit(Download("other", listOf("unrelated")))
        remote.downloads.emit(Download("album", listOf("a", "b", "b")))
        yield()
        assertEquals(setOf("a", "b"), job.progress!!.ready)
        assertEquals(1, job.progress!!.remaining)
        remote.downloads.emit(Download("album", error = "offline"))
        yield()
        assertFalse(job.progress!!.pending)
        assertEquals("offline", job.progress!!.error)
        job.start()
        assertEquals(2, remote.starts)
        remote.downloads.emit(Download("album", status = OfflineStatus(3, listOf("a", "b", "c"), false)))
        yield()
        assertEquals("全部已下载", job.progress!!.stateLabel)
        assertTrue(job.delete())
        assertEquals(listOf("album"), remote.deletions)
        assertEquals(3, job.progress!!.remaining)
        assertFalse(job.delete())
        observer.cancelAndJoin()
    }

    @Test fun rejectedDownloadIsRetryable() = runBlocking {
        val remote = TestRemote()
        val downloads = AlbumDownloads(remote)
        val job = downloads.open("album")
        job.load()
        remote.reject = true
        job.start()
        assertFalse(job.progress!!.pending)
        assertEquals("rejected", job.progress!!.error)
        remote.reject = false
        job.start()
        assertTrue(job.progress!!.pending)
        assertEquals("", job.progress!!.error)
    }

    private class TestRemote : RemoteCore by FakeMimiCore().remote {
        override val downloads = MutableSharedFlow<Download>()
        val deletions = mutableListOf<String>()
        var starts = 0
        var reject = false

        override suspend fun download(workId: String) {
            starts++
            if (reject) error("rejected")
        }

        override suspend fun workStatus(workId: String) = OfflineStatus(3, listOf("a"), false)

        override suspend fun deleteOffline(workId: String): OfflineStatus {
            deletions += workId
            return OfflineStatus(3, emptyList(), false)
        }
    }
}
