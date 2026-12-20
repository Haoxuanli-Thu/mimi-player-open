package app.mimi.player

import android.content.ContextWrapper
import app.mimi.player.core.BackendModels
import app.mimi.player.core.LibraryStyle
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CompletableFuture
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PublicStartupStorageTest {
    @Test
    fun persistedIndexFollowsVisibilityAndCommittedPreferences() {
        val app = RuntimeEnvironment.getApplication()
        val files = Files.createTempDirectory(app.cacheDir.toPath(), "startup-test-").toFile()
        val ctx =
            object : ContextWrapper(app) {
                override fun getFilesDir() = files

                override fun getSharedPreferences(name: String, mode: Int) =
                    app.getSharedPreferences(files.name + name, mode)
            }
        val privateName = "private-work-cannot-be-served"
        val issueDetail = "unprojected-import-issue-reason"
        val rows =
            JSONArray()
                .put(
                    LibraryStore.obj(
                        "id",
                        "a",
                        "title",
                        "Public A",
                        "remoteOrigin",
                        "linked-origin",
                        "remoteSeries",
                        "unprojected-series-identifier",
                        "importMode",
                        "folder",
                        "importIssues",
                        JSONArray().put(LibraryStore.obj("reason", issueDetail)),
                        "kind",
                        "ost",
                        "tracks",
                        JSONArray(),
                    )
                )
                .put(
                    LibraryStore.obj(
                        "id",
                        "b",
                        "title",
                        privateName,
                        "kind",
                        "asmr",
                        "tracks",
                        JSONArray(),
                    )
                )
        File(files, "library.json")
            .writeText(
                LibraryStore.obj("projects", rows, "themeVersion", 19, "captionScaleVersion", 2)
                    .toString()
            )
        fun awaitIndex(): PublicStartupIndex.Boot {
            val limit = System.nanoTime() + 8_000_000_000L
            do {
                PublicStartupIndex.read(ctx)?.let {
                    return it
                }
                Thread.sleep(20)
            } while (System.nanoTime() < limit)
            error("No valid public index")
        }
        try {
            val store = LibraryStore(ctx) { 2 }
            val gate = HiddenAccess(store)
            val projection = NativeCatalog()
            projection.read(store, gate, gate.ticket())
            val first = awaitIndex()
            assertEquals(listOf("a"), first.library.works.map { it.id })
            val projected = requireNotNull(first.library.work("a"))
            assertEquals(1, projected.importIssueCount)
            assertTrue(projected.remote)
            assertTrue(projected.remoteSeries)
            assertFalse(projected.remoteOnly)
            val remoteOnly = BackendModels.work(
                LibraryStore.obj("id", "remote", "importMode", "remote", "remoteSeries", org.json.JSONObject.NULL)
            )
            assertFalse(remoteOnly.remoteSeries)
            assertTrue(remoteOnly.remoteOnly)
            val stored = File(files, "public-startup.idx").readBytes().toString(Charsets.ISO_8859_1)
            assertFalse(stored.contains(privateName))
            assertFalse(stored.contains(issueDetail))
            assertFalse(stored.contains("unprojected-series-identifier"))
            assertTrue(store.favorite("a"))
            CompletableFuture.runAsync(
                    {
                        store.libraryStyle(false, true)
                        store.libraryStyle(true, false)
                        store.publicView(false, false)
                    },
                    ViewPreferenceIo.executor,
                )
                .get()
            val navOnDisk =
                File(app.applicationInfo.dataDir, "shared_prefs/" + files.name + "navigation.xml")
                    .readText()
            assertTrue(navOnDisk.contains("classicPublic"))
            assertTrue(navOnDisk.contains("classicHidden"))
            assertTrue(navOnDisk.contains("publicFieldVisible"))
            val edited = awaitIndex()
            assertTrue(edited.library.work("a")!!.favorite)
            assertEquals(LibraryStyle.CLASSIC, edited.preferences.libraryStyle)
            assertFalse(edited.preferences.publicFieldVisible)
            store.setHidden("a", true)
            assertFalse(store.acceptStartupProjection(edited))
            assertNull(PublicStartupIndex.read(ctx)?.library?.work("a"))
            projection.read(store, gate, gate.ticket())
            val rebuilt = awaitIndex()
            assertTrue(rebuilt.library.works.isEmpty())
            assertTrue(store.acceptStartupProjection(rebuilt))
            assertFalse(store.acceptStartupProjection(edited))
            val cache = File(files, "public-startup.idx")
            val raw = cache.readBytes()
            assertFalse(raw.toString(Charsets.ISO_8859_1).contains("Public A"))
            raw[raw.lastIndex] = (raw.last().toInt() xor 1).toByte()
            cache.writeBytes(raw)
            assertNull(PublicStartupIndex.read(ctx))
        } finally {
            files.deleteRecursively()
            listOf("navigation", "playback-progress", "player-controls").forEach {
                app.deleteSharedPreferences(files.name + it)
            }
        }
    }
}
