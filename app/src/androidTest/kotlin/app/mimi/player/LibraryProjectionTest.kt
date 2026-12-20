package app.mimi.player

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.file.Files
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LibraryProjectionTest {
    @Test
    fun sparseMutationsSurviveRestartAndCheckpoint() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = Files.createTempDirectory(base.cacheDir.toPath(), "projection-").toFile()
        val context =
            object : ContextWrapper(base) {
                override fun getFilesDir() = directory

                override fun getSharedPreferences(name: String, mode: Int) =
                    base.getSharedPreferences(directory.name + name, Context.MODE_PRIVATE)
            }
        val file = File(directory, "library.json")
        val tracks = JSONArray()
        repeat(1000) { tracks.put(LibraryStore.obj("id", "t$it", "title", "Track $it")) }
        val projects =
            JSONArray()
                .put(LibraryStore.obj("id", "a", "kind", "ost", "tracks", tracks))
                .put(LibraryStore.obj("id", "b", "kind", "ost", "tracks", JSONArray()))
                .put(
                    LibraryStore.obj(
                        "id",
                        "h",
                        "title",
                        "private-title-must-never-be-cached",
                        "kind",
                        "asmr",
                        "tracks",
                        JSONArray(),
                    )
                )
        file.writeText(
            LibraryStore.obj(
                    "projects",
                    projects,
                    "themeVersion",
                    19,
                    "captionScaleVersion",
                    2,
                    "unknown",
                    JSONObject().put("number", 9900000000L),
                )
                .toString()
        )
        try {
            val store = LibraryStore(context) { 2 }
            val source = file.readBytes()
            val access = HiddenAccess(store)
            val catalog = NativeCatalog()
            fun snapshot() = requireNotNull(catalog.read(store, access, access.ticket()))
            val first = snapshot()
            val index = File(directory, "public-startup.idx")
            val deadline = android.os.SystemClock.elapsedRealtime() + 5000
            while (!index.isFile && android.os.SystemClock.elapsedRealtime() < deadline) Thread
                .sleep(20)
            assertTrue(index.isFile)
            assertFalse(
                index
                    .readBytes()
                    .toString(Charsets.ISO_8859_1)
                    .contains("private-title-must-never-be-cached")
            )
            assertEquals(
                first.works.toList(),
                PublicStartupIndex.read(context)!!.library.works.toList(),
            )
            assertNull(first.work("h"))
            assertSame(first, snapshot())
            assertTrue(store.favorite("a"))
            store.updateTrackTitle("a", "t997", "Renamed")
            store.subtitlePref("a", "t998", "chosen", 0.25)
            store.remember("a", "t997", 4200)
            val second = snapshot()
            assertSame(first.work("b"), second.work("b"))
            assertSame(first.work("a")!!.track("t42"), second.work("a")!!.track("t42"))
            assertEquals(listOf("a"), second.changedWorksSince(first)!!.map { it.id })
            assertTrue(second.work("a")!!.favorite)
            assertEquals(4200L, second.work("a")!!.resume!!.positionMs)
            assertEquals("Renamed", second.work("a")!!.track("t997")!!.displayTitle)
            assertEquals("chosen", store.track("a", "t998").getString("selectedSub"))
            assertArrayEquals(
                "Sparse edits rewrote the canonical catalog",
                source,
                file.readBytes(),
            )
            val reloaded = LibraryStore(context) { 2 }
            val cachedBoot = PublicStartupIndex.read(context)!!
            val cached = cachedBoot.library
            assertNull(cached.work("h"))
            assertTrue(cached.work("a")!!.favorite)
            assertEquals("Renamed", cached.work("a")!!.track("t997")!!.displayTitle)
            assertEquals("chosen", cached.work("a")!!.track("t998")!!.selectedSubtitle)
            assertEquals(4200L, cached.work("a")!!.resume!!.positionMs)
            assertTrue(reloaded.project("a").getBoolean("favorite"))
            assertEquals("Renamed", reloaded.track("a", "t997").getString("displayTitle"))
            assertEquals(0.25, reloaded.track("a", "t998").getDouble("delay"), 0.0)
            reloaded.save()
            assertFalse(
                "Canonical replacement must revoke the old index",
                reloaded.acceptStartupProjection(cachedBoot),
            )
            assertEquals(
                9900000000L,
                JSONObject(file.readText()).getJSONObject("unknown").getLong("number"),
            )
            val checkpointed = LibraryStore(context) { 2 }
            assertFalse(checkpointed.favorite("a"))
            assertFalse(LibraryStore(context) { 2 }.project("a").getBoolean("favorite"))
            access.changeScope(true)
            val hidden = snapshot()
            assertNull(hidden.work("a"))
            assertNotNull(hidden.work("h"))
            assertNull(hidden.changedWorksSince(second))
        } finally {
            directory.deleteRecursively()
            listOf("navigation", "player-controls", "playback-progress").forEach {
                base.deleteSharedPreferences(directory.name + it)
            }
        }
    }
}
