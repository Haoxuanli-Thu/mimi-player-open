package app.mimi.player.ui.public

import android.graphics.ImageDecoder
import android.graphics.Rect
import android.os.Trace
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import app.mimi.player.CoreTrace
import app.mimi.player.ui.press.PressCoverPalette
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Share one cache across the public navigation stack. Reading a cached cover never opens its
 * source. The page that knows its viewport drives prefetch independently of lazy item composition.
 */
class PublicCoverCache(
    private val sampleColors: Boolean = false,
    private val readScopedArtwork: suspend (PublicCoverSource) -> ByteArray?,
) {
    private val decoder = Mutex()
    @Volatile
    private var images: LruCache<CoverCacheKey, PreparedCover>? = object : LruCache<CoverCacheKey, PreparedCover>(64 * 1024 * 1024) {
        override fun sizeOf(key: CoverCacheKey, value: PreparedCover): Int =
            value.image.asAndroidBitmap().allocationByteCount
    }
    private val pending = mutableMapOf<CoverCacheKey, MutableSet<CompletableDeferred<ImageBitmap?>>>()

    internal fun get(request: CoverRequest?): ImageBitmap? = request?.key?.let { images?.get(it)?.image }

    internal fun primaryColor(request: CoverRequest?, allowSizeFallback: Boolean = false): Color? {
        if (request == null) return null
        val exact = images?.get(request.key)
        return if (exact != null || !allowSizeFallback) exact?.color else nearest(request)?.color
    }

    /** Drop access to the cache when its privacy epoch leaves the screen. */
    internal fun close() {
        val waiting = synchronized(pending) {
            images = null
            pending.values.flatten().also { pending.clear() }
        }
        waiting.forEach { it.complete(null) }
    }

    internal suspend fun prefetch(requests: List<CoverRequest>) = withContext(Dispatchers.IO) {
        for (request in requests.distinctBy(CoverRequest::key)) {
            ensureActive()
            if (get(request) != null) continue
            decoder.withLock {
                ensureActive()
                if (get(request) != null) return@withLock
                if (images == null) return@withLock
                val image = decode(request) ?: return@withLock
                val color = if (sampleColors) PressCoverPalette.extract(image.asAndroidBitmap()).p1 else null
                ensureActive()
                val waiting = synchronized(pending) {
                    val cache = images ?: return@withLock
                    cache.put(request.key, PreparedCover(image, color))
                    pending.remove(request.key)
                }
                waiting?.forEach { it.complete(image) }
            }
        }
    }

    /** Prewarm a destination while its source screen is idle. */
    suspend fun prefetchCover(source: PublicCoverSource?, sizePx: Int) {
        if (source != null && sizePx > 0) prefetch(listOf(CoverRequest(source, sizePx)))
    }

    @Composable
    internal fun observe(request: CoverRequest?, allowSizeFallback: Boolean = false): State<ImageBitmap?> {
        if (request == null) return EmptyCover
        return key(this, request) {
            val cached = remember { get(request)?.let { CachedCover(it) } }
            if (cached != null) {
                cached
            } else {
                val fallback = remember(allowSizeFallback) { if (allowSizeFallback) nearest(request)?.image else null }
                produceState(fallback, allowSizeFallback) {
                    // The visible image stays mounted even after eviction.
                    value = awaitCover(request)
                }
            }
        }
    }

    private suspend fun awaitCover(request: CoverRequest): ImageBitmap? {
        val completion = synchronized(pending) {
            get(request)?.let { return it }
            if (images == null) return null
            CompletableDeferred<ImageBitmap?>().also {
                pending.getOrPut(request.key) { mutableSetOf() }.add(it)
            }
        }
        return try {
            completion.await().takeIf { images != null }
        } finally {
            synchronized(pending) {
                val waiting = pending[request.key]
                if (waiting != null && waiting.remove(completion) && waiting.isEmpty()) {
                    pending.remove(request.key)
                }
            }
        }
    }

    private fun nearest(request: CoverRequest): PreparedCover? {
        val variants = images?.snapshot() ?: return null
        val key = variants.keys.asSequence()
            .filter { it.sameArtwork(request.key) }
            .minByOrNull { abs(it.sizePx - request.sizePx) }
        return key?.let(variants::get)
    }

    private suspend fun decode(request: CoverRequest): ImageBitmap? = try {
        readScopedArtwork(request.source)?.let { bytes ->
            currentCoroutineContext().ensureActive()
            decodeSquare(ImageDecoder.createSource(ByteBuffer.wrap(bytes)), request.sizePx)
        }
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun decodeSquare(source: ImageDecoder.Source, side: Int): ImageBitmap {
        Trace.beginSection("MimiPublicCover.decode")
        return try {
            val bitmap = CoreTrace.bitmap {
                ImageDecoder.decodeBitmap(source) { image, info, _ ->
                    val width = info.size.width
                    val height = info.size.height
                    val scale = side.toDouble() / minOf(width, height)
                    val scaledWidth = (width * scale).roundToInt().coerceAtLeast(side)
                    val scaledHeight = (height * scale).roundToInt().coerceAtLeast(side)
                    val x = (scaledWidth - side) / 2
                    val y = (scaledHeight - side) / 2
                    image.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE)
                    image.setTargetSize(scaledWidth, scaledHeight)
                    image.setCrop(Rect(x, y, x + side, y + side))
                }
            }
            bitmap.prepareToDraw()
            bitmap.asImageBitmap()
        } finally {
            Trace.endSection()
        }
    }
}

private data class PreparedCover(val image: ImageBitmap, val color: Color?)

private class CachedCover(override val value: ImageBitmap?) : State<ImageBitmap?>

private val EmptyCover = CachedCover(null)

internal data class CoverRequest(val source: PublicCoverSource, val sizePx: Int) {
    val key = CoverCacheKey(source.epoch, source.reference, source.workId.takeIf { source.reference.isEmpty() }, sizePx)
}

internal data class CoverCacheKey(val epoch: Long, val reference: String, val unresolvedWorkId: String?, val sizePx: Int) {
    fun sameArtwork(other: CoverCacheKey): Boolean =
        epoch == other.epoch && reference == other.reference && unresolvedWorkId == other.unresolvedWorkId
}

internal fun coverRequest(album: PublicAlbum, sizePx: Int): CoverRequest? =
    album.cover?.takeIf { sizePx > 0 }?.let { CoverRequest(it, sizePx) }
