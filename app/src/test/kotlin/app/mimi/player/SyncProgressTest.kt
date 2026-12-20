package app.mimi.player

import app.mimi.player.sync.Phase
import app.mimi.player.sync.SyncMeter
import app.mimi.player.sync.SyncProgress
import app.mimi.player.sync.syncReason
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.net.SocketTimeoutException

class SyncProgressTest {
    @Test fun notificationCountsFollowTheCurrentPhase() {
        assertEquals("123 B / 800 B", SyncProgress(Phase.CATALOG, 123, 800).count)
        assertEquals("4 KB / 总量未知", SyncProgress(Phase.CATALOG, 4096, -1).count)
        assertEquals("17 / 300 部", SyncProgress(Phase.MERGE, 17, 300).count)
        assertEquals("9 / 12 部", SyncProgress(Phase.RECORDS, 9, 12).count)
        assertEquals("已完成 2 / 8 步", SyncProgress(Phase.PARSE).count)
        assertFalse(SyncProgress(Phase.COMPLETE).running)
        assertEquals("12 部作品 · 78 首曲目 · 5 秒",
            SyncProgress(Phase.COMPLETE, available = 12, tracks = 78, elapsedMs = 4750).summary)
    }

    @Test fun speedNeedsSamplesAndExpiresWhenStalled() {
        val meter = SyncMeter(0)
        for (i in 0L..4L) meter.update(Phase.CATALOG, 1024 * i, 8192, i * 500)
        assertEquals(50, meter.sample(2000).percent)
        assertEquals(2048L, meter.sample(2000).speed)
        assertEquals(2L, meter.sample(2000).eta)
        assertNull(meter.sample(4000).eta)
        meter.update(Phase.MERGE, 1, 100, 5000)
        assertEquals(1, meter.sample(5001).percent)
        assertEquals(0L, meter.sample(5001).speed)
    }

    @Test fun unreportedLengthAndEmptyCatalogDoNotInventPercentages() {
        val meter = SyncMeter(0)
        meter.update(Phase.CATALOG, 4096, -1, 10)
        assertNull(meter.sample(10).percent)
        meter.update(Phase.RECORDS, 0, 0, 20)
        assertNull(meter.sample(20).percent)
        meter.finish("", 40)
        assertEquals(100, meter.sample(500).percent)
        assertEquals(40L, meter.sample(500).elapsedMs)
    }

    @Test fun overallDoesNotResetAtStageBoundaries() {
        val meter = SyncMeter(0)
        meter.update(Phase.CATALOG, 9, 10, 100)
        val transfer = meter.sample(100).overall
        meter.update(Phase.PARSE, 0, 1, 200)
        assertTrue(meter.sample(200).overall >= transfer)
        meter.update(Phase.CLASSIFY, 0, 1, 300)
        assertTrue(meter.sample(300).overall in 1..99)
        meter.finish("", 400)
        assertEquals(100, meter.sample(400).overall)
    }

    @Test fun failureRetainsPublishedCountsAndHidesNetworkDetails() {
        val meter = SyncMeter(100)
        meter.available(64, 512)
        meter.finish(syncReason(SocketTimeoutException("sensitive")), 200)
        val state = meter.sample(300)
        assertFalse(state.running)
        assertEquals(64, state.available)
        assertEquals(512, state.tracks)
        assertFalse(state.reason.contains("sensitive"))
    }

    private val origin = "1".repeat(24)
    private val incoming = JSONArray((0..128).map { JSONObject().put("id", it.toString().padStart(24, '0')) })
    private fun checkpoint(count: Int): JSONObject {
        val prefix = JSONArray((0 until count).map {
            JSONObject().put("importMode", "remote").put("remoteOrigin", origin)
                .put("remoteId", incoming.getJSONObject(it).getString("id"))
        })
        return JSONObject().put("projects", prefix).put(FirstCatalog.CHECKPOINT, "hash")
    }

    @Test fun resumeOnlyAnExactPrefixOfTheSameSnapshot() {
        assertEquals(0, FirstCatalog.resume(checkpoint(0), incoming, origin, "hash"))
        val saved = checkpoint(64)
        assertEquals(64, FirstCatalog.resume(saved, incoming, origin, "hash"))
        assertEquals(-1, FirstCatalog.resume(saved, incoming, origin, "changed"))
        assertEquals(-1, FirstCatalog.resume(checkpoint(63), incoming, origin, "hash"))
        assertEquals(-1, FirstCatalog.resume(saved, incoming, "2".repeat(24), "hash"))
        saved.getJSONArray("projects").put(JSONObject().put("importMode", "local"))
        assertEquals(-1, FirstCatalog.resume(saved, incoming, origin, "hash"))
    }

    @Test fun hiddenHistoryAndReorderedRowsRequireReconciliation() {
        val saved = checkpoint(64)
        saved.put("hiddenProjects", JSONObject().put("old", true))
        assertEquals(-1, FirstCatalog.resume(saved, incoming, origin, "hash"))
        incoming.getJSONObject(1).put("id", "b".repeat(24))
        assertEquals(-1, FirstCatalog.resume(checkpoint(64).also {
            it.getJSONArray("projects").getJSONObject(1).put("remoteId", "c".repeat(24))
        }, incoming, origin, "hash"))
    }

    @Test(expected = java.io.IOException::class)
    fun duplicateRemoteIdsFailBeforePublishing() {
        incoming.put(incoming.getJSONObject(2))
        FirstCatalog.resume(checkpoint(0), incoming, origin, "hash")
    }
}
