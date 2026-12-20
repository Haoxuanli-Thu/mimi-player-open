package app.mimi.player

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import app.mimi.player.core.BackendModels
import app.mimi.player.core.FakeMimiCore
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * QA-only reader for the staged XL manifest. Production authentication also applies to seeded
 * works.
 */
object QaLibraryFixture {
    private const val COVER_BASE = "https://appassets.androidplatform.net/covers/"
    const val QUEUE_WORK = "xl-queue"

    private fun track(id: String, index: Int, uri: String) = LibraryStore.obj(
        "id", "$id-t$index", "title", "Track $index", "duration", 35500L, "format", "OPUS", "uri", uri
    )

    private fun directory(context: Context): File {
        check(Looper.myLooper() != Looper.getMainLooper()) { "XL fixture requires a worker thread" }
        check(Build.HARDWARE in setOf("ranchu", "goldfish") && Process.myUid() >= 100_000) {
            "Use a dedicated secondary emulator user"
        }
        return File(context.filesDir, "qa-xl")
    }

    private fun read(context: Context, consume: (JSONObject) -> Unit) {
        val directory = directory(context)
        val manifest = JSONObject(File(directory, "manifest.json").readText())
        require(manifest.getInt("version") == 1)
        val audio = File(directory, "fixture.opus")
        if (!audio.isFile || audio.length() == 0L) {
            val temporary = File(directory, "audio.tmp")
            context.assets.open("ambient/natural-rain.opus").use { input ->
                temporary.outputStream().use { input.copyTo(it) }
            }
            check(temporary.renameTo(audio))
        }
        val uri = Uri.fromFile(audio).toString()
        val coverIndex = JSONObject(File(directory, "cover-index.json").readText())
        val ids = HashSet<String>()
        fun row(
            id: String,
            title: String,
            kind: String,
            game: String,
            artist: String,
            order: Int,
            count: Int,
            source: String?,
        ) {
            require(ids.add(id) && count in 1..5000)
            val cover =
                source
                    ?.let {
                        val name = coverIndex.getString(it)
                        require(
                            name.matches(Regex("[a-f0-9]{24}\\.webp")) &&
                                File(context.filesDir, "covers/$name").isFile
                        )
                        COVER_BASE + name
                    }
                    .orEmpty()
            val tracks = JSONArray()
            for (i in 1..count) {
                tracks.put(track(id, i, uri))
            }
            consume(
                LibraryStore.obj(
                    "id",
                    id,
                    "name",
                    title,
                    "title",
                    title,
                    "kind",
                    kind,
                    "game",
                    game,
                    "artist",
                    artist,
                    "albumOrder",
                    order,
                    "cover",
                    cover,
                    "tracks",
                    tracks,
                    "artworkKnownMissing",
                    source == null,
                    "qaFixture",
                    "xl-v1",
                )
            )
        }
        val games = manifest.getJSONArray("ost")
        require(games.length() == 300)
        for (g in 0 until games.length()) {
            val game = games.getJSONObject(g)
            val albums = game.getJSONArray("albums")
            for (a in 0 until albums.length()) {
                val album = albums.getJSONObject(a)
                row(
                    album.getString("albumId"),
                    album.getString("title"),
                    "ost",
                    game.getString("gameTitle"),
                    "",
                    a + 1,
                    album.getInt("trackCount"),
                    album.getString("cover"),
                )
            }
        }
        require(ids.size == 1000)
        val hidden = manifest.getJSONArray("hidden")
        require(hidden.length() == 3000)
        for (i in 0 until hidden.length()) {
            val work = hidden.getJSONObject(i)
            row(
                work.getString("workId"),
                work.getString("title"),
                "asmr",
                "",
                work.getString("circle"),
                i + 1,
                work.getInt("trackCount"),
                if (work.isNull("cover")) null else work.getString("cover"),
            )
        }
        row(QUEUE_WORK, "XL Queue", "ambient", "", "", 0, 5000, null)
    }

    /** Invoke before registering catalog observers or publishing the first real library. */
    // MainActivity resolves this QA-only entry point by name in measurement builds.
    @androidx.annotation.Keep
    @JvmStatic
    fun install(context: Context, store: LibraryStore) {
        directory(context)
        store.installBundledAmbient()
        val mode = (context as? android.app.Activity)?.intent?.getStringExtra("mimi.qa.library")
        if (mode == "classic" || mode == "field") {
            java.util.concurrent.CompletableFuture.runAsync({
                store.libraryStyle(false, mode == "classic")
                store.libraryStyle(true, mode == "classic")
            }, ViewPreferenceIo.executor).join()
        }
        synchronized(store.projectChanges()) {
            synchronized(store) {
                if (store.project(QUEUE_WORK)?.optString("qaFixture") == "xl-v1") {
                    extendPublicAlbum(context, store)
                    return
                }
                val existing = store.projects()
                require(
                    (0 until existing.length()).all {
                        existing.getJSONObject(it).optString("importMode") == "bundled-ambient"
                    }
                ) {
                    "XL requires an empty synthetic user"
                }
                val started = SystemClock.elapsedRealtime()
                val rows = JSONArray()
                var tracks = 0
                read(context) { work ->
                    rows.put(work)
                    tracks += work.getJSONArray("tracks").length()
                }
                store.appendProjects(rows)
                Log.i(
                    "MimiXL",
                    "seeded ${rows.length()} works, $tracks tracks in ${SystemClock.elapsedRealtime() - started} ms on ${Thread.currentThread().name}",
                )
            }
        }
    }

    /** Extend only the generated album on an already staged QA user. Keep prior tracks and edits. */
    private fun extendPublicAlbum(context: Context, store: LibraryStore) {
        val directory = directory(context)
        val countFile = File(directory, "o0001-count")
        if (!countFile.isFile) return
        val count = countFile.readText().trim().toInt()
        require(count in 1..1000)
        val album = requireNotNull(store.project("o0001"))
        require(album.optString("qaFixture") == "xl-v1")
        val old = album.getJSONArray("tracks")
        if (count <= old.length()) return
        val uri = Uri.fromFile(File(directory, "fixture.opus")).toString()
        val expanded = JSONArray()
        for (i in 0 until old.length()) expanded.put(old.get(i))
        for (i in old.length() + 1..count) expanded.put(track("o0001", i, uri))
        album.put("tracks", expanded)
        try {
            store.save()
        } catch (failure: RuntimeException) {
            album.put("tracks", old)
            throw failure
        }
    }

    suspend fun fake(context: Context): FakeMimiCore =
        withContext(Dispatchers.IO) {
            val works = buildList { read(context) { add(BackendModels.work(it)) } }
            FakeMimiCore(works, SystemClock::elapsedRealtimeNanos) { reference ->
                withContext(Dispatchers.IO) {
                    val name = reference.removePrefix(COVER_BASE)
                    if (name.matches(Regex("[a-f0-9]{24}\\.webp")))
                        File(context.filesDir, "covers/$name").readBytes()
                    else null
                }
            }
        }
}
