package app.mimi.player.field.render

import android.graphics.Bitmap
import android.opengl.GLES30.*
import android.os.Process
import android.util.Log
import java.nio.ByteBuffer
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.min

/** Only generated artwork is theme-dependent. Retain keys for the bounded atlas working
 * set, never allocate a new key per visible track on each field frame. */
internal class FieldPrintKeys {
    private val night = object : LinkedHashMap<String, String>(32, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>) = size > 320
    }

    fun resolve(key: String, dark: Boolean): String {
        if (!dark || !key.startsWith(LIGHT)) return key
        return night.getOrPut(key) { DARK + key.removePrefix(LIGHT) }
    }

    fun clear() = night.clear()

    companion object {
        const val LIGHT = "print:"
        const val DARK = "night:"
    }
}

/** The host supplies scoped artwork through this worker-thread decoder. The field owns its software bitmap. */
fun interface FieldCoverSource {
    fun load(key: String, edge: Int): Bitmap?
}

private class FieldCoverRasterizer(private val source: FieldCoverSource, private val edge: Int) {
    private val available = ArrayDeque<Scratch>(2)

    fun render(key: String): FieldRaster? {
        val input = source.load(key, edge) ?: return null
        try {
            val scratch = synchronized(available) { available.removeFirstOrNull() } ?: Scratch()
            try {
                scratch.fill(input)
                return scratch.raster
            } catch (error: Throwable) {
                scratch.raster.release()
                throw error
            }
        } finally {
            input.recycle()
        }
    }

    private inner class Scratch {
        private val mipCount = Integer.numberOfTrailingZeros(edge) + 1
        private val pixels = IntArray(edge * edge)
        private val downsample = CoverDownsample()
        private var crop = IntArray(0)
        val raster = FieldRaster(
            levels = List(mipCount) { level ->
                val size = edge shr level
                ByteBuffer.allocateDirect(size * size * 4)
            },
            recycle = { synchronized(available) { available.addLast(this) } },
        )

        fun fill(input: Bitmap) {
            val side = min(input.width, input.height)
            val square = if (side == edge) pixels else {
                if (crop.size < side * side) crop = IntArray(side * side)
                crop
            }
            input.getPixels(square, 0, side, (input.width - side) / 2, (input.height - side) / 2, side, side)
            val rgba = when {
                edge > side -> enlargeCover(square, side, edge)
                edge < side -> {
                    downsample.resize(square, side, pixels, edge)
                    pixels
                }
                else -> pixels
            }
            var size = edge
            for ((level, bytes) in raster.levels.withIndex()) {
                bytes.clear()
                for (i in 0 until size * size) {
                    val pixel = if (level == 0) rgba[i] else downsample.straight(rgba[i])
                    bytes.put((pixel shr 16).toByte())
                    bytes.put((pixel shr 8).toByte())
                    bytes.put(pixel.toByte())
                    bytes.put((pixel ushr 24).toByte())
                }
                bytes.flip()
                if (size == 1) break
                if (level == 0) for (i in 0 until size * size) rgba[i] = downsample.premultiply(rgba[i])
                downsample.halveMip(rgba, size)
                size /= 2
            }
        }
    }
}

internal class FieldAtlasWorkers {
    private fun thread(name: String, task: Runnable) = Thread({
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
        task.run()
    }, name).apply { isDaemon = true }

    private fun pool(size: Int, name: String) = ThreadPoolExecutor(
        size, size, 0L, TimeUnit.MILLISECONDS, ArrayBlockingQueue(128), { thread(name, it) },
    )

    val covers: ExecutorService = pool(2, "MimiFieldArtwork")
    val text: ExecutorService = pool(1, "MimiFieldText")
    val scene: ExecutorService = Executors.newSingleThreadExecutor { thread("MimiFieldLayout", it) }

    fun close() {
        covers.shutdownNow()
        text.shutdownNow()
        scene.shutdownNow()
    }
}

/** Ownership of slots and GL uploads stays on the GL thread. Worker results are checked against the current slot. */
internal class FieldAtlas<K : Any>(
    private val unit: Int,
    private val size: AtlasSize,
    capacity: Int,
    private val array: Boolean,
    private val reuseAfter: Double?,
    anisotropy: Float,
    private val worker: ExecutorService,
    private val onResult: (() -> Unit) -> Unit,
    private val render: (K) -> FieldRaster?,
) {
    internal class Slot(val index: Int) {
        var key: Any? = null
        var used = 0.0
        var seen = 0L
        var state = AtlasState.Waiting
        var shown = 0.0
        var lines = 1
        var u0 = 0.0
        var u1 = 1.0

        fun assign(key: Any, used: Double, seen: Long) {
            this.key = key
            this.used = used
            this.seen = seen
            state = AtlasState.Waiting
            shown = 0.0
            lines = 1
            u0 = 0.0
            u1 = 1.0
        }
    }

    internal enum class AtlasState { Waiting, Rendering, Ready, Failed }
    private data class Upload<K>(val key: K, val slot: Slot, val data: FieldRaster)

    private val slots = Array(capacity, ::Slot)
    private val buckets = IntArray(Integer.highestOneBit(capacity * 4 - 1) * 2)
    private val free = IntArray(capacity) { capacity - 1 - it }
    private var freeCount = capacity
    private val jobs = Array(32) { DecodeJob() }
    private val uploads = ArrayDeque<Upload<K>>(32)
    private val target = if (array) GL_TEXTURE_2D_ARRAY else GL_TEXTURE_2D
    private val texture = IntArray(1)
    private val format = if (array) GL_RGBA else GL_RED
    private var inFlight = 0
    private var epoch = 0L
    val hasUploads get() = uploads.isNotEmpty()
    val gridX get() = size.cols.toFloat()
    val gridY get() = size.rows.toFloat()

    init {
        glGenTextures(1, texture, 0)
        bind()
        if (array) glTexStorage3D(target, size.levels, GL_RGBA8, size.width, size.height, capacity)
        else glTexStorage2D(target, size.levels, GL_R8, size.width, size.height)
        glTexParameteri(target, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR)
        glTexParameteri(target, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(target, GL_TEXTURE_MAX_LEVEL, size.levels - 1)
        glTexParameteri(target, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
        glTexParameteri(target, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        if (anisotropy > 1f) glTexParameterf(target, 0x84FE, anisotropy)
    }

    fun bind() {
        glActiveTexture(GL_TEXTURE0 + unit)
        glBindTexture(target, texture[0])
    }

    fun reset() {
        epoch++
        for (i in slots.indices) {
            slots[i].key = null
            free[i] = slots.lastIndex - i
        }
        buckets.fill(0)
        freeCount = slots.size
        while (uploads.isNotEmpty()) uploads.removeFirst().data.release()
        inFlight = 0
    }

    private fun slot(key: K?): Slot? {
        if (key == null) return null
        val entry = buckets[bucket(key)]
        return if (entry == 0) null else slots[entry - 1]
    }

    private fun bucket(key: Any): Int {
        val hash = key.hashCode()
        var index = (hash xor (hash ushr 16)) and buckets.lastIndex
        while (true) {
            val entry = buckets[index]
            if (entry == 0 || slots[entry - 1].key == key) return index
            index = (index + 1) and buckets.lastIndex
        }
    }

    private fun remove(slot: Slot) {
        val key = slot.key ?: return
        var index = bucket(key)
        buckets[index] = 0
        // Preserve probing across the removed entry without leaving tombstones on long rail traversals.
        while (true) {
            index = (index + 1) and buckets.lastIndex
            val entry = buckets[index]
            if (entry == 0) break
            buckets[index] = 0
            buckets[bucket(checkNotNull(slots[entry - 1].key))] = entry
        }
    }

    fun ready(key: K?): Slot? = slot(key)?.takeIf { it.state == AtlasState.Ready }

    fun request(key: K?, priority: Double, clock: Double, frame: Long, stream: Boolean, warmup: Boolean = false): Slot? {
        if (key == null) return null
        val existing = slot(key)
        if (existing != null) {
            existing.used = clock + priority
            existing.seen = frame
            return existing.takeIf { it.state == AtlasState.Ready }
        }
        if (stream) return null
        val target = if (freeCount == 0) {
            val age = reuseAfter ?: return null
            var oldest: Slot? = null
            for (candidate in slots) {
                if (candidate.seen != frame && candidate.state != AtlasState.Rendering &&
                    (oldest == null || candidate.used < oldest.used)) oldest = candidate
            }
            if (oldest == null || !warmup && oldest.used > clock - age) return null
            remove(oldest)
            oldest
        } else slots[free[--freeCount]]
        target.assign(key, clock + priority, frame)
        buckets[bucket(key)] = target.index + 1
        return null
    }

    fun resolved(key: K): Boolean {
        val state = slot(key)?.state
        return state == AtlasState.Ready || state == AtlasState.Failed
    }

    fun missing(key: K?) = key != null && slot(key) == null
    fun canAdd() = freeCount != 0
    fun idle() = inFlight == 0 && uploads.isEmpty()

    fun dispatch(limit: Int) {
        while (inFlight < limit) {
            val job = jobs.firstOrNull { !it.running } ?: break
            var next: Slot? = null
            for (slot in slots) {
                if (slot.key != null && slot.state == AtlasState.Waiting && (next == null || slot.used > next.used)) next = slot
            }
            if (next == null) break
            next.state = AtlasState.Rendering
            inFlight++
            job.start(next)
        }
    }

    /** Fixed job pool. Results and their mailbox commands are allocated by the worker. */
    private inner class DecodeJob : Runnable {
        var running = false
            private set
        private var key: K? = null
        private lateinit var target: Slot
        private var ticket = 0L

        fun start(slot: Slot) {
            @Suppress("UNCHECKED_CAST")
            key = slot.key as K
            target = slot
            ticket = epoch
            running = true
            worker.execute(this)
        }

        override fun run() {
            val request = checkNotNull(key)
            val data = try {
                render(request)
            } catch (error: Exception) {
                Log.w("MimiField", "An atlas entry could not be rasterized", error)
                null
            }
            val upload = data?.let { Upload(request, target, it) }
            onResult {
                running = false
                key = null
                if (epoch != ticket) {
                    upload?.data?.release()
                } else if (upload == null) {
                    inFlight--
                    target.state = AtlasState.Failed
                } else uploads.addLast(upload)
            }
        }
    }

    fun upload(deadlineNs: Long, limit: Int): Boolean {
        if (uploads.isEmpty()) return false
        var changed = false
        var count = 0
        bind()
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1)
        while (uploads.isNotEmpty() && count < limit && (count == 0 || System.nanoTime() < deadlineNs)) {
            val upload = uploads.removeFirst()
            inFlight--
            val slot = upload.slot
            if (slot.key != upload.key) {
                upload.data.release()
                continue
            }
            for (level in upload.data.levels.indices) {
                val bytes = upload.data.levels[level]
                val width = size.slotWidth shr level
                val height = size.slotHeight shr level
                if (array) glTexSubImage3D(target, level, 0, 0, slot.index, width, height, 1, format, GL_UNSIGNED_BYTE, bytes)
                else glTexSubImage2D(target, level, slot.index % size.cols * width, slot.index / size.cols * height,
                    width, height, format, GL_UNSIGNED_BYTE, bytes)
            }
            slot.state = AtlasState.Ready
            slot.lines = upload.data.lines
            slot.u0 = upload.data.u0
            slot.u1 = upload.data.u1
            upload.data.release()
            count++
            changed = true
        }
        glPixelStorei(GL_UNPACK_ALIGNMENT, 4)
        return changed
    }

    fun release() {
        reset()
        glDeleteTextures(1, texture, 0)
    }
}

internal class FieldAtlases(
    coverSource: FieldCoverSource,
    workers: FieldAtlasWorkers,
    onResult: (() -> Unit) -> Unit,
    fonts: FieldFonts?,
) {
    val prints = FieldPrintKeys()
    private val anisotropy = FloatArray(1).also {
        if (glGetString(GL_EXTENSIONS)?.contains("GL_EXT_texture_filter_anisotropic") == true) glGetFloatv(0x84FF, it, 0)
    }[0]
    @Volatile private var rasterizer = fonts?.let(::FieldText)
    val covers = FieldAtlas(0, AtlasSize(512, 512, 512, 512), 28, true, 1.0, anisotropy, workers.covers, onResult,
        FieldCoverRasterizer(coverSource, 512)::render)
    val thumbs = FieldAtlas(4, AtlasSize(128, 128, 128, 128), 256, true, .5, anisotropy, workers.covers, onResult,
        FieldCoverRasterizer(coverSource, 128)::render)
    val labels = text(AtlasKind.Label, 1, workers, onResult)
    val titles = text(AtlasKind.Title, 2, workers, onResult)
    val glyphs = text(AtlasKind.Glyph, 3, workers, onResult)
    val hasFonts get() = rasterizer != null
    val hasUploads get() = covers.hasUploads || thumbs.hasUploads || labels.hasUploads || titles.hasUploads || glyphs.hasUploads

    private fun text(kind: AtlasKind, unit: Int, workers: FieldAtlasWorkers, onResult: (() -> Unit) -> Unit): FieldAtlas<TextKey> {
        val size = kind.size
        return FieldAtlas(unit, size, size.cols * size.rows, false, .5, anisotropy, workers.text, onResult) { rasterizer?.render(it) }
    }

    fun setFonts(fonts: FieldFonts) {
        rasterizer = FieldText(fonts)
        labels.reset()
        titles.reset()
        glyphs.reset()
    }

    fun upload(): Boolean {
        val deadline = System.nanoTime() + 3_000_000
        var changed = thumbs.upload(deadline, 1)
        if (!changed || System.nanoTime() < deadline) changed = covers.upload(deadline, 2) || changed
        if (!changed || System.nanoTime() < deadline) changed = labels.upload(deadline, 6) || changed
        if (!changed || System.nanoTime() < deadline) changed = titles.upload(deadline, 2) || changed
        if (!changed || System.nanoTime() < deadline) changed = glyphs.upload(deadline, 2) || changed
        return changed
    }

    fun reset() {
        prints.clear()
        covers.reset()
        thumbs.reset()
        labels.reset()
        titles.reset()
        glyphs.reset()
    }

    fun release() {
        covers.release()
        thumbs.release()
        labels.release()
        titles.release()
        glyphs.release()
    }
}
