package app.mimi.player

import android.content.ContextWrapper
import app.mimi.player.core.BackendModels
import app.mimi.player.core.WorkMediaFacts
import java.io.File
import java.nio.file.Files
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CachedMediaFactsTest {
    @Test
    fun sidecarsCachedEmbeddedStreamsAndUnknownContainersAreScoped() {
        val app = RuntimeEnvironment.getApplication()
        val folder = Files.createTempDirectory(app.cacheDir.toPath(), "media-facts").toFile()
        val ctx =
            object : ContextWrapper(app) {
                override fun getFilesDir() = folder
            }
        val tracks = JSONArray()
        fun add(id: String, format: String, sidecar: Boolean = false): JSONObject {
            val subs = JSONArray()
            if (sidecar) subs.put(LibraryStore.obj("id", "sidecar"))
            return LibraryStore.obj(
                    "id",
                    id,
                    "format",
                    format,
                    "subtitles",
                    subs,
                    "uri",
                    "content://fixture/" + folder.name + "/" + id,
                )
                .also { tracks.put(it) }
        }
        val movie = add("embedded", "mkv", true)
        val embeddedOnly = add("embeddedOnly", "mp4")
        add("missing", "ogg")
        add("sidecar", "flac", true)
        val raw = LibraryStore.obj("id", "p", "title", "fixture", "kind", "ost", "tracks", tracks)
        File(folder, "library.json")
            .writeText(
                LibraryStore.obj(
                        "projects",
                        JSONArray().put(raw),
                        "themeVersion",
                        19,
                        "captionScaleVersion",
                        2,
                    )
                    .toString()
            )
        val catalog = MediaCatalog(ctx)
        val keys = listOf(movie, embeddedOnly).map { MediaCatalog.Source("p", it).key() }
        try {
            val store = LibraryStore(ctx) { 2 }
            val gate = HiddenAccess(store)
            val work = BackendModels.work(raw)
            assertEquals(
                WorkMediaFacts(2, false, true),
                catalog.cachedFacts(store, gate, gate.ticket(), work),
            )
            val edit = catalog.edit()
            keys.forEach { edit.putInt(it, MediaCatalog.VIDEO or MediaCatalog.SUBTITLES) }
            assertTrue(edit.commit())
            assertEquals(
                WorkMediaFacts(3, true, true),
                catalog.cachedFacts(store, gate, gate.ticket(), work),
            )
            val old = gate.ticket()
            gate.changeScope(true)
            assertNull(catalog.cachedFacts(store, gate, old, work))
            assertNull(catalog.cachedFacts(store, gate, gate.ticket(), work))
        } finally {
            val edit = catalog.edit()
            keys.forEach(edit::remove)
            edit.commit()
            folder.deleteRecursively()
        }
    }
}
