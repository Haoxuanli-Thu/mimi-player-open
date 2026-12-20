package app.mimi.player.field.scenes

import app.mimi.player.field.render.FieldPrintKeys
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.opengl.GLES30 as G
import android.os.Process
import android.os.SystemClock
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

internal class SceneCovers(
    private val keys: List<String?>,
    private val fetch: (String, Int) -> Bitmap?,
) : java.io.Closeable {

    private companion object {
        const val SIZE = 384
        const val LEVELS = 5
        const val LAYERS = 40
        const val PER_FRAME_KEYS = 32
        const val UPLOADS_PER_FRAME = 2
        const val MAX_QUEUED = 8
        const val MAX_READY = 4
        const val WORKERS = 2
        const val FAIL_COOLDOWN_MS = 60_000L
        const val FAIL_MEMORY = 512
        const val CREAM = 0xFFF2EAD8.toInt()
    }

    private val lock = ReentrantLock()
    private val hasWork = lock.newCondition()
    private val queued = ArrayDeque<String>()
    private val inflight = HashSet<String>()
    private val ready = ArrayDeque<Pair<String, Bitmap>>()
    private val batch = ArrayList<Pair<String, Bitmap>>(UPLOADS_PER_FRAME)
    private val failed = object : LinkedHashMap<String, Long>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>) = size > FAIL_MEMORY
    }
    private val workers = ArrayList<Thread>(WORKERS)
    private var busy = 0
    @Volatile private var closed = false

    private val prints = FieldPrintKeys()
    private var dark = false
    private var tex = 0
    private var frame = 1L
    private val owner = arrayOfNulls<String>(LAYERS)
    private val lastUsed = LongArray(LAYERS)
    private val layerOf = HashMap<String, Int>()
    private val seen = HashSet<String>()
    private var pixels: ByteBuffer? = null
    // Reuse four small CPU surfaces for the changed layer only. glGenerateMipmap on
    // this array would rebuild all 40 covers whenever a single thumbnail arrived.
    private class Mips {
        val smaller = Array(LEVELS - 1) { i ->
            val size = SIZE shr (i + 1)
            Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        }
        val canvases = Array(smaller.size) { Canvas(smaller[it]) }
        val bounds = Array(smaller.size) { Rect(0, 0, smaller[it].width, smaller[it].height) }
        val filtered = Paint(Paint.FILTER_BITMAP_FLAG)
    }
    private var mips: Mips? = null

    fun createGL() {
        if (closed) return
        val ids = IntArray(1)
        G.glGenTextures(1, ids, 0)
        tex = ids[0]
        G.glActiveTexture(G.GL_TEXTURE0)
        G.glBindTexture(G.GL_TEXTURE_2D_ARRAY, tex)
        G.glTexStorage3D(G.GL_TEXTURE_2D_ARRAY, LEVELS, G.GL_RGBA8, SIZE, SIZE, LAYERS)
        filter(G.GL_TEXTURE_2D_ARRAY, mip = true)
        G.glTexParameteri(G.GL_TEXTURE_2D_ARRAY, G.GL_TEXTURE_MAX_LEVEL, LEVELS - 1)
        owner.fill(null); lastUsed.fill(0L); layerOf.clear(); seen.clear()
        val fallback = placeholder()
        try { put(0, fallback) } finally { fallback.recycle() }
        lock.withLock {
            if (workers.isEmpty() && !closed) repeat(WORKERS) { i ->
                workers += Thread(::work, "SceneCovers-$i").apply { isDaemon = true; start() }
            }
        }
    }

    fun beginFrame(night: Boolean) {
        dark = night
        if (closed || tex == 0) return
        frame++
        seen.clear()
        lock.withLock {
            while (batch.size < UPLOADS_PER_FRAME) batch += ready.removeFirstOrNull() ?: break
            batch.forEach { inflight -= it.first }
            queued.forEach { inflight -= it }
            queued.clear()
            if (batch.isNotEmpty()) hasWork.signalAll()
        }
        for ((key, bmp) in batch) upload(key, bmp)
        batch.clear()
    }

    fun layer(id: Int): Int {
        if (closed || tex == 0) return 0
        val base = keys.getOrNull(id)?.takeIf { it.isNotEmpty() } ?: return 0
        val key = prints.resolve(base, dark)
        val resident = layerOf[key]
        if (key in seen || seen.size >= PER_FRAME_KEYS) return resident ?: 0
        seen += key
        if (resident != null) { lastUsed[resident] = frame; return resident }
        request(key)
        return 0
    }

    // Read only by the GL thread after drawing a frame.
    fun waitingForArtwork() = seen.any { it !in layerOf }

    fun bind() {
        if (closed || tex == 0) return
        G.glActiveTexture(G.GL_TEXTURE0)
        G.glBindTexture(G.GL_TEXTURE_2D_ARRAY, tex)
    }

    override fun close() {
        val drop = lock.withLock {
            if (closed) return
            closed = true
            queued.clear(); inflight.clear(); failed.clear()
            workers.forEach { it.interrupt() }
            hasWork.signalAll()
            ready.toList().also { ready.clear() }
        }
        drop.forEach { it.second.recycle() }
        mips?.smaller?.forEach { it.recycle() }
        mips = null
        prints.clear()
        tex = 0; layerOf.clear(); owner.fill(null); seen.clear(); pixels = null
    }

    private fun request(key: String) {
        lock.withLock {
            if (closed || key in inflight || queued.size >= MAX_QUEUED) return
            val failedAt = failed[key]
            if (failedAt != null) {
                if (SystemClock.uptimeMillis() - failedAt < FAIL_COOLDOWN_MS) return
                failed.remove(key)
            }
            queued.addLast(key); inflight += key
            hasWork.signalAll()
        }
    }

    private fun work() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
        try {
            while (true) {
                val key = lock.withLock {
                    while (!closed && (queued.isEmpty() || ready.size + busy >= MAX_READY)) hasWork.await()
                    if (closed) return
                    busy++
                    queued.removeFirst()
                }
                val out = try { fetch(key, SIZE)?.let(::square) } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }
                lock.withLock {
                    busy--
                    when {
                        closed -> out?.recycle()
                        out == null -> { inflight -= key; failed[key] = SystemClock.uptimeMillis() }
                        else -> ready.addLast(key to out)
                    }
                    hasWork.signalAll()
                }
            }
        } catch (_: InterruptedException) {
        }
    }

    private fun square(src: Bitmap): Bitmap? {
        try {
            if (src.isRecycled || src.width <= 0 || src.height <= 0) return null
            val soft = if (src.config == Bitmap.Config.HARDWARE) src.copy(Bitmap.Config.ARGB_8888, false) ?: return null else src
            try {
                val side = minOf(soft.width, soft.height)
                val l = (soft.width - side) / 2
                val t = (soft.height - side) / 2
                val out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
                Canvas(out).apply {
                    drawColor(CREAM)
                    drawBitmap(soft, Rect(l, t, l + side, t + side), Rect(0, 0, SIZE, SIZE), Paint(Paint.FILTER_BITMAP_FLAG))
                }
                return out
            } finally {
                if (soft !== src) soft.recycle()
            }
        } finally {
            src.recycle()
        }
    }

    private fun upload(key: String, bmp: Bitmap) {
        try {
            if (layerOf.containsKey(key) || bmp.isRecycled || bmp.width != SIZE || bmp.height != SIZE) return
            if (bmp.config != Bitmap.Config.ARGB_8888) return
            val slot = victim() ?: return
            owner[slot]?.let { layerOf.remove(it) }
            put(slot, bmp)
            owner[slot] = key; layerOf[key] = slot; lastUsed[slot] = frame
        } finally {
            bmp.recycle()
        }
    }

    private fun victim(): Int? {
        var best = -1
        for (i in 1 until LAYERS) {
            if (owner[i] == null) return i
            if (lastUsed[i] < frame - 1 && (best < 0 || lastUsed[i] < lastUsed[best])) best = i
        }
        return best.takeIf { it > 0 }
    }

    private fun put(layer: Int, bmp: Bitmap) {
        val buf = pixels ?: ByteBuffer.allocateDirect(SIZE * SIZE * 4).order(ByteOrder.nativeOrder()).also { pixels = it }
        val mip = mips ?: Mips().also { mips = it }
        bind()
        var image = bmp
        for (level in 0 until LEVELS) {
            if (level != 0) {
                val i = level - 1
                mip.canvases[i].drawBitmap(image, null, mip.bounds[i], mip.filtered)
                image = mip.smaller[i]
            }
            buf.clear(); image.copyPixelsToBuffer(buf); buf.flip()
            G.glTexSubImage3D(G.GL_TEXTURE_2D_ARRAY, level, 0, 0, layer, image.width, image.height, 1,
                G.GL_RGBA, G.GL_UNSIGNED_BYTE, buf)
        }
    }

    private fun placeholder(): Bitmap {
        val b = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val cx = SIZE / 2f
        val r = SIZE * 0.34f
        c.drawColor(CREAM)
        p.color = 0x24000000
        c.drawCircle(cx + 3f, cx + 6f, r + 4f, p)
        p.shader = RadialGradient(cx - r * 0.3f, cx - r * 0.3f, r * 1.4f,
            intArrayOf(0xFF433A33.toInt(), 0xFF1C1815.toInt()), null, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cx, r, p)
        p.shader = null
        p.style = Paint.Style.STROKE
        p.strokeWidth = 1.2f
        p.color = 0x1FFFFFFF
        var g = r * 0.42f
        while (g < r * 0.96f) { c.drawCircle(cx, cx, g, p); g += 6f }
        p.style = Paint.Style.FILL
        p.color = 0xFFE4D6BC.toInt()
        c.drawCircle(cx, cx, r * 0.3f, p)
        p.color = 0xFF2B2622.toInt()
        c.drawCircle(cx, cx, r * 0.05f, p)
        return b
    }
}
