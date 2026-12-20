package app.mimi.player

import android.content.Context
import android.os.Trace
import android.system.Os
import android.util.Log
import app.mimi.player.core.*
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.zip.CRC32
import java.util.zip.CheckedOutputStream
import org.json.JSONObject

/** Public shelf only. The canonical store and its sparse edit journal remain authoritative. */
internal class PublicStartupIndex(private val context: Context) {
    data class Boot(
        val library: LibrarySnapshot,
        val preferences: Preferences,
        val source: List<Long>,
        val appliedSequence: Long,
        val fileId: java.util.UUID,
    )

    private var generation = 0L
    private var scheduled = -1L
    private var backgroundProjection: ScheduledFuture<*>? = null

    fun accept(boot: Boot, currentEdits: Long): Boolean =
        synchronized(fileLock) {
            if (
                boot.appliedSequence != currentEdits ||
                    boot.source != stamp(context) ||
                    !currentFile(File(context.filesDir, INDEX), boot.fileId)
            )
                return false
            scheduled = generation
            true
        }

    /** Called before a canonical replacement, including any change to work visibility. */
    fun invalidate() {
        synchronized(fileLock) {
            generation++
            scheduled = -1
            backgroundProjection?.cancel(false)
            backgroundProjection = null
            for (name in listOf(INDEX, PART)) Files.deleteIfExists(
                File(context.filesDir, name).toPath()
            )
        }
    }

    /** A hidden-only import must leave the public shelf available for the next cold process. */
    fun afterCheckpoint(store: LibraryStore) {
        synchronized(fileLock) {
            if (scheduled == generation || backgroundProjection != null) return
            val expected = generation
            backgroundProjection =
                writer.schedule(
                    {
                        val needed =
                            synchronized(fileLock) {
                                if (generation == expected) backgroundProjection = null
                                generation == expected &&
                                    scheduled != expected &&
                                    stamp(context) != null
                            }
                        if (needed) {
                            val publicOnly = HiddenAccess(store)
                            NativeCatalog().read(store, publicOnly, publicOnly.ticket())
                        }
                    },
                    500,
                    TimeUnit.MILLISECONDS,
                )
        }
    }

    fun offer(
        library: LibrarySnapshot,
        preferences: java.util.function.Supplier<Preferences>,
        checkpoint: Long,
        editSequence: Long,
    ) {
        require(library.space == Space.PUBLIC && library.loaded)
        val expected =
            synchronized(fileLock) {
                if (scheduled == generation) return
                scheduled = generation
                backgroundProjection?.cancel(false)
                backgroundProjection = null
                generation
            }
        val source = stamp(context) ?: return
        val prefs = preferences.get()
        writer.execute {
            val target = File(context.filesDir, INDEX)
            val partial = File(context.filesDir, PART)
            try {
                val output =
                    synchronized(fileLock) {
                        if (generation != expected || stamp(context) != source) return@execute
                        FileOutputStream(partial)
                    }
                Trace.beginSection("mimi:catalog:write-public-index")
                try {
                    output.use { raw ->
                        val checked = CheckedOutputStream(BufferedOutputStream(raw, 65536), CRC32())
                        val data = DataOutputStream(checked)
                        data.writeInt(VERSION)
                        data.writeInt(BuildConfig.VERSION_CODE)
                        val id = java.util.UUID.randomUUID()
                        data.writeLong(id.mostSignificantBits)
                        data.writeLong(id.leastSignificantBits)
                        source.forEach(data::writeLong)
                        data.writeLong(checkpoint)
                        data.writeLong(editSequence)
                        PublicIndexCodec.write(data, library, prefs)
                        data.writeLong(checked.checksum.value)
                        data.flush()
                    }
                    synchronized(fileLock) {
                        if (generation == expected && stamp(context) == source) {
                            Files.move(
                                partial.toPath(),
                                target.toPath(),
                                StandardCopyOption.ATOMIC_MOVE,
                                StandardCopyOption.REPLACE_EXISTING,
                            )
                        }
                    }
                } finally {
                    Trace.endSection()
                }
            } catch (failure: Exception) {
                Log.w("MimiStartup", "Public index deferred", failure)
                synchronized(fileLock) { if (generation == expected) scheduled = -1 }
            } finally {
                synchronized(fileLock) { if (generation == expected) partial.delete() }
            }
        }
    }

    companion object {
        private const val VERSION = 0x4d490305
        private const val INDEX = "public-startup.idx"
        private const val PART = "public-startup.pending"
        private val fileLock = Any()
        private val writer =
            Executors.newSingleThreadScheduledExecutor { task ->
                Thread(
                        {
                            android.os.Process.setThreadPriority(
                                android.os.Process.THREAD_PRIORITY_BACKGROUND
                            )
                            task.run()
                        },
                        "MimiPublicIndex",
                    )
                    .apply { isDaemon = true }
            }

        // Revocation is authoritative even on filesystems with coarse or synthetic stat fields.
        private fun currentFile(file: File, id: java.util.UUID): Boolean =
            try {
                DataInputStream(file.inputStream().buffered(32)).use { input ->
                    input.readInt() == VERSION &&
                        input.readInt() == BuildConfig.VERSION_CODE &&
                        input.readLong() == id.mostSignificantBits &&
                        input.readLong() == id.leastSignificantBits
                }
            } catch (_: java.io.IOException) {
                false
            }

        private fun stamp(context: Context): List<Long>? =
            try {
                val source = Os.stat(File(context.filesDir, "library.json").absolutePath)
                listOf(
                    source.st_dev,
                    source.st_ino,
                    source.st_size,
                    source.st_mtim.tv_sec,
                    source.st_mtim.tv_nsec,
                    source.st_ctim.tv_sec,
                    source.st_ctim.tv_nsec,
                )
            } catch (_: android.system.ErrnoException) {
                null
            }

        @JvmStatic
        fun read(context: Context): Boot? {
            Trace.beginSection("mimi:catalog:read-public-index")
            try {
                val file = File(context.filesDir, INDEX)
                if (!file.isFile || file.length() !in 76L..Runtime.getRuntime().maxMemory() / 4)
                    return null
                val source = stamp(context) ?: return null
                val raw = file.readBytes()
                val bytes = ByteBuffer.wrap(raw)
                val footer = raw.size - Long.SIZE_BYTES
                val checksum = CRC32().apply { update(raw, 0, footer) }.value
                if (
                    bytes.getLong(footer) != checksum ||
                        bytes.int != VERSION ||
                        bytes.int != BuildConfig.VERSION_CODE
                )
                    return null
                val fileId = java.util.UUID(bytes.long, bytes.long)
                if (source.any { it != bytes.long }) return null
                val checkpoint = bytes.long
                val sequence = bytes.long
                bytes.limit(footer)
                val (rows, defaults) = PublicIndexCodec.read(bytes)
                var library = rows
                val appliedSequence =
                    LibraryEdits(context, sequence).use { edits ->
                        if (sequence > checkpoint && !edits.recordedThrough(sequence)) return null
                        edits.restorePublic(library.works.map { it.id }) { id, trackId, slot, fields
                            ->
                            val work = library.work(id) ?: return@restorePublic
                            val changed =
                                when (slot) {
                                    "favorite" ->
                                        work.copy(favorite = fields.getBoolean("favorite"))
                                    "catalog" ->
                                        work.copy(
                                            catalog =
                                                BackendModels.catalog(
                                                    fields.getJSONObject("catalog")
                                                )
                                        )
                                    "displayTitle",
                                    "subtitles" -> {
                                        val t = work.track(trackId) ?: return@restorePublic
                                        val update =
                                            if (slot == "displayTitle")
                                                t.copy(
                                                    displayTitle = fields.optString("displayTitle")
                                                )
                                            else
                                                t.copy(
                                                    selectedSubtitle =
                                                        fields.optString("selectedSub"),
                                                    subtitleDelaySeconds =
                                                        fields.optDouble("delay", 0.0),
                                                )
                                        work.copy(
                                            tracks =
                                                IndexedRows.from(work.tracks, Track::id)
                                                    .replace(trackId, update)
                                        )
                                    }
                                    else -> return@restorePublic
                                }
                            library = library.withWork(changed)
                        }
                        edits.sequence()
                    }
                val progress =
                    context.getSharedPreferences("playback-progress", Context.MODE_PRIVATE)
                // Request only resume records belonging to the already verified public shelf.
                for (work in library.works) {
                    val value = progress.getString(work.id, null) ?: continue
                    val change = JSONObject(value)
                    val time = change.optLong("savedAt")
                    val trackId = change.optString("trackId")
                    if (time > work.lastPlayedMs && work.track(trackId) != null) {
                        library =
                            library.withWork(
                                work.copy(
                                    lastPlayedMs = time,
                                    resume = Resume(trackId, change.optLong("position")),
                                )
                            )
                    }
                }
                val nav = context.getSharedPreferences("navigation", Context.MODE_PRIVATE)
                val controls = context.getSharedPreferences("player-controls", Context.MODE_PRIVATE)
                val prefs =
                    BackendModels.preferences(JSONObject(controls.all), defaults)
                        .copy(
                            publicTab =
                                enumOr(
                                    nav.getString("publicTab", "").orEmpty(),
                                    defaults.publicTab,
                                ),
                            publicFieldVisible = nav.getBoolean("publicFieldVisible", true),
                            libraryStyle =
                                if (
                                    nav.getBoolean(
                                        "classicPublic",
                                        defaults.libraryStyle == LibraryStyle.CLASSIC,
                                    )
                                )
                                    LibraryStyle.CLASSIC
                                else LibraryStyle.FIELD,
                        )
                return if (source == stamp(context) && currentFile(file, fileId))
                    Boot(library, prefs, source, appliedSequence, fileId)
                else null
            } catch (failure: Exception) {
                Log.w("MimiStartup", "Falling back to canonical library", failure)
                return null
            } finally {
                Trace.endSection()
            }
        }
    }
}
