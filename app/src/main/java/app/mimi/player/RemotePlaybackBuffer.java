package app.mimi.player;

import android.os.SystemClock;

import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

/**
 * A seekable window with optional temporary storage for the full current audio.
 *
 * Blocks are fetched in runs: one HTTP range covers several consecutive blocks and every block is handed to the
 * decoder as soon as its bytes arrive. Over the VPS tunnel or a relayed Tailscale path each request waits well over
 * a second before its first byte, so the initial lead stream covers a full 2 MiB continuous window without artificial
 * truncation while bounded companion runs probe EOF metadata and prefetch subsequent 2 MiB chunks in the background.
 */
final class RemotePlaybackBuffer {
    /** Whole-range fetcher (tests and simple sources). */
    interface Fetcher {
        byte[] fetch(long offset, int count, BooleanSupplier cancelled) throws IOException;
    }

    /** Receives consecutive blocks of a run in order; returning false stops the run early. */
    interface BlockSink {
        boolean accept(long offset, byte[] block);
    }

    /** Streaming fetcher: delivers {@code count} bytes from {@code offset} as blocks of {@code blockSize}. */
    interface RangeFetcher {
        void fetch(long offset, long count, int blockSize, BooleanSupplier cancelled, BlockSink sink) throws IOException;
    }

    /** A run stopped on purpose (seek moved away); a reader that still needs the block simply asks again. */
    static final class AbandonedRun extends InterruptedIOException {
        AbandonedRun() { super("Media run abandoned"); }
    }

    private static final class RunState {
        final boolean speculative;
        volatile long lastProgressAt = SystemClock.elapsedRealtime();
        volatile boolean rescued;
        double sustainedRate;
        long endExclusive;

        RunState(boolean speculative) {
            this.speculative = speculative;
        }
    }

    private static final ExecutorService NETWORK = Executors.newFixedThreadPool(14);
    private static final int AUDIO_BLOCK = 64 * 1024;
    private static final int PREFIX_BLOCKS = 2;
    static final int RUN_BYTES = 2 * 1024 * 1024;
    private static final int PARALLEL_RUNS = 6;
    /** Limit speculative transfers sharing the same relay. */
    private static final int RELAY_PARALLEL_RUNS = 3;
    private static final int RELAY_RESERVE_SECONDS = 8;
    private static final int RELAY_START_SECONDS = 5;
    private static final long MIN_STREAM_SAMPLE_MS = 300;
    private static final long MAX_SAMPLE_AGE_MS = 750;
    private static final long RELAY_MIN_AUDIO_BYTES = 512L * 1024;
    // A single descriptor read can span two 64 KiB blocks. On a 64 kbps
    // stream the input cursor ran >260 KiB ahead of the audible position.
    private static final long RELAY_READ_AHEAD_FLOOR = 5L * AUDIO_BLOCK;
    /** Data this close to the play position is split into small runs only on low-RTT direct/LAN links. */
    private static final long NEAR_BYTES = 2L * 1024 * 1024;
    private static final int NEAR_RUN_BYTES = 256 * 1024;
    private static final long STRAGGLER_MS = 2_200;
    private static final long MAX_HEADER_SKIP_BYTES = 8L * 1024 * 1024;
    private static final int[] MPEG1_L3_KBPS = {
        0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0
    };
    private static final int[] MPEG2_L3_KBPS = {
        0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0
    };
    static final long RELAY_IDLE_MS = 30_000;

    private final boolean relay;
    private final BooleanSupplier viaRelay;
    private final AtomicInteger readersWaiting = new AtomicInteger();

    private long size;
    private final int blockSize;
    private final int maxBlocks;
    private final int runBlocks;
    private final RangeFetcher fetcher;
    private final Map<Long, byte[]> blocks = new LinkedHashMap<>(48, 0.75f, true);
    private final Map<Long, CompletableFuture<byte[]>> pending = new HashMap<>();
    private final Map<Long, RunState> pendingStates = new HashMap<>();
    private TemporaryPlaybackCache temporary;
    private int wantedBlocks;
    private long cursor;
    private boolean explicitSeek;
    private boolean closed;
    private int warming;
    private long warmRetryAt;
    private boolean keepPrefix;
    private boolean starting;
    private boolean probeTail;
    private boolean mp4Audio;
    private boolean mp4NeedsTail;
    private long audioOffset;
    private long detectedByteRate;
    private int transport = -1;
    // Bytes per second at the densest FLAC frame. Do not use this to locate a seek.
    private long flacPeakRate;
    private long resumeMs;
    private long sourceDurationMs;
    private long fallbackRate = 160_000;
    private float playbackSpeed = 1f;
    private BooleanSupplier prefetchBudget;
    private long prefetchBytesPerSecond, prefetchStartMs;
    private double measuredBytesPerSecond;
    private double streamingBytesPerSecond;
    private int activeLeadRuns;
    private long lastDeliveryAt;
    // Aggregate the link, not each parallel response. The first completed block
    // establishes the clock so TLS setup is not treated as sustained throughput.
    private long windowAt = -1, windowBytes;
    private double arrivalRate;
    private long startupFrontier, startupAdvancedAt;
    private long playUntilMs;

    private long sequentialBytes;
    private long failureOffset = -1;
    private long runLast = -1;
    /** The remote reference this buffer streams; lets a retired buffer be found again by the next player. */
    volatile String key = "";
    private int seekGeneration;
    private volatile boolean reachedEnd;
    private volatile IOException failure;
    private IOException startupFailure;

    RemotePlaybackBuffer(long size, boolean video, Fetcher fetcher) {
        this(size, video, wholeRanges(fetcher));
    }

    RemotePlaybackBuffer(long size, boolean video, RangeFetcher fetcher) {
        this(size, video, false, fetcher);
    }

    RemotePlaybackBuffer(long size, boolean video, boolean relay, RangeFetcher fetcher) {
        this(size, video, relay, () -> relay, fetcher);
    }

    RemotePlaybackBuffer(long size, boolean video, boolean relay, BooleanSupplier viaRelay, RangeFetcher fetcher) {
        this(size, video ? 512 * 1024 : AUDIO_BLOCK, video ? 64 : 384, relay, viaRelay, fetcher);
    }

    private RemotePlaybackBuffer(long size, int blockSize, int maxBlocks, boolean relay,
                                 BooleanSupplier viaRelay, RangeFetcher fetcher) {
        this.relay = relay;
        this.viaRelay = viaRelay;
        this.size = size;
        this.blockSize = blockSize;
        this.maxBlocks = maxBlocks;
        // Keep the transfer window in bytes independent of the audio block size (2 MiB audio, 8 MiB video).
        this.runBlocks = Math.max(2, Math.min(maxBlocks / 4, RUN_BYTES * (blockSize > 256 * 1024 ? 4 : 1) / blockSize));
        this.fetcher = fetcher;
    }

    private static RangeFetcher wholeRanges(Fetcher whole) {
        return (offset, count, blockSize, cancelled, sink) -> {
            for (long done = 0; done < count;) {
                int length = (int) Math.min(blockSize, count - done);
                byte[] block = whole.fetch(offset + done, length, cancelled);
                if (block.length != length) throw new IOException("Incomplete media block");
                if (!sink.accept(offset + done, block)) return;
                done += length;
            }
        };
    }

    /**
     * Copy kept after the player moves to another track, so switching back starts from the bytes already here.
     * The temporary copy moves to the result; without one only the most recent blocks stay in memory.
     */
    synchronized RemotePlaybackBuffer keepForLater() {
        if (closed || temporary == null && blocks.isEmpty()) return null;
        RemotePlaybackBuffer kept = forRetry();
        if (kept.temporary == null) {
            Iterator<Long> oldest = kept.blocks.keySet().iterator();
            while (kept.blocks.size() > 48 && oldest.hasNext()) {
                oldest.next();
                oldest.remove();
            }
        }
        return kept;
    }

    synchronized RemotePlaybackBuffer forRetry() {
        RemotePlaybackBuffer retry = new RemotePlaybackBuffer(size, blockSize, maxBlocks, relay, viaRelay, fetcher);
        retry.key = key;
        // Completed blocks are immutable and remain useful when the decoder reopens and seeks.
        retry.blocks.putAll(blocks);
        retry.audioOffset = audioOffset;
        retry.detectedByteRate = detectedByteRate;
        retry.transport = transport;
        retry.flacPeakRate = flacPeakRate;
        retry.arrivalRate = arrivalRate;
        retry.mp4Audio = mp4Audio;
        retry.mp4NeedsTail = mp4NeedsTail;
        retry.temporary = temporary;
        temporary = null;
        return retry;
    }

    void enableTemporaryCopy(File directory) {
        synchronized (this) { if (closed || temporary != null || size / blockSize >= Integer.MAX_VALUE) return; }
        TemporaryPlaybackCache cache;
        try { cache = TemporaryPlaybackCache.open(directory, size); }
        catch (IOException unavailable) { return; }
        if (cache == null) return;
        Map<Long, byte[]> existing;
        synchronized (this) {
            if (closed || temporary != null) {
                closeTemporary(cache);
                return;
            }
            temporary = cache;
            existing = new HashMap<>(blocks);
        }
        for (Map.Entry<Long, byte[]> entry : existing.entrySet()) {
            storeTemporary(cache, entry.getKey(), entry.getValue());
        }
    }

    boolean waitingForRelay() { return relay && readersWaiting.get() != 0; }
    boolean relayAudio() { return blockSize == AUDIO_BLOCK && viaRelay.getAsBoolean(); }
    long size() { return size; }

    /**
     * The rendition this track plays from: -1 until the first response, then 0 for the original
     * file or the desktop's MP3 bitrate. A track keeps it to the end, whichever route serves the
     * next range, so leaving home Wi-Fi never swaps the bytes under the decoder.
     */
    synchronized int transport() { return transport; }

    /** Adopt the first response's rendition; later responses must match it. */
    synchronized boolean lockTransport(int kbps, long nextSize) {
        if (transport >= 0) return transport == kbps && (kbps == 0 || nextSize == size);
        if (kbps > 0) {
            if (!blocks.isEmpty() || nextSize <= 0) return false;
            size = nextSize;
            detectedByteRate = kbps * 1000L / 8;
            flacPeakRate = 0;
        }
        transport = kbps;
        return true;
    }
    IOException failure() { return failure; }
    synchronized IOException startupFailure() { return startupFailure; }

    synchronized long lastStartupAdvance() { return startupAdvancedAt; }

    synchronized void setPlaybackSpeed(float speed) {
        playbackSpeed = Math.max(1f, speed);
    }

    synchronized long preparedAudioMs() {
        long target = resumeOffset();
        long end = contiguousEnd(resumeMs > 0 ? resumeWindowStart() : 0);
        return Math.round(Math.max(0L, end - target) * 1000.0 /
                Math.max(1L, effectiveByteRate(fallbackRate, sourceDurationMs)));
    }
    boolean reachedEnd() { return reachedEnd; }
    synchronized long audioDataOffset() { return audioOffset; }

    int read(long offset, byte[] target, int targetOffset, int count) throws IOException {
        if (offset >= size || count == 0) return 0;
        try {
            long key = offset / blockSize;
            byte[] block = get(key);
            int start = (int) (offset % blockSize);
            int read = Math.min(count, block.length - start);
            System.arraycopy(block, start, target, targetOffset, read);
            synchronized (this) {
                // Demuxers routinely probe the final 64–128 KiB (moov / ID3v1 / duration) right after opening
                // byte 0. Do not let that transient probe move the playback cursor to EOF or mark reachedEnd.
                boolean atResume = resumeMs > 0 && offset >= resumeWindowStart();
                boolean tailProbe = !explicitSeek && !(atResume && resumeOffset() >= size - 2L * blockSize)
                        && offset >= Math.max(2L * blockSize, size - 2L * blockSize)
                        && offset > cursor + 2L * blockSize;
                if (!tailProbe) {
                    if (atResume) resumeMs = 0;
                    explicitSeek = false;
                    sequentialBytes = cursor == offset ? sequentialBytes + read : read;
                    cursor = offset + read;
                    long minEndRun = Math.min(Math.max(1L, size / 2), 4L * blockSize);
                    if (cursor == size && sequentialBytes >= minEndRun) reachedEnd = true;
                }
                if (offset <= failureOffset && offset + read > failureOffset) clearFailure();
                warm();
            }
            return read;
        } catch (IOException interrupted) {
            synchronized (this) {
                if (!closed) {
                    failure = interrupted;
                    failureOffset = offset;
                }
            }
            throw interrupted;
        }
    }

    long prefixBytes() { return Math.min(size, (long) PREFIX_BLOCKS * blockSize); }

    long leadBytes() { return Math.min(size, (long) runBlocks * blockSize); }

    /**
     * Starts one continuous 2 MiB lead range on press (covering >= 5.5 s of 384 KB/s WAV and 12–50+ s of
     * FLAC/MP3/M4A) without stopping after 128 KiB. Read-ahead beyond the lead window waits for playback commit.
     */
    synchronized void fetchPrefix(String format) {
        if (closed || !blocks.isEmpty() || !pending.isEmpty()) return;
        configureAudioFormat(format);
        long last = (size - 1) / blockSize;
        long leadEnd = probeTail && last >= PREFIX_BLOCKS + 2 ? last - 2 : last;
        warming++;
        request(0, true, leadEnd);
    }

    private void configureAudioFormat(String format) {
        starting = true;
        mp4Audio = "m4a".equals(format) || "m4b".equals(format);
        probeTail = mp4Audio || "mp3".equals(format) || "flac".equals(format) || "ogg".equals(format) || "opus".equals(format);
    }

    synchronized void primeAudio(String format) {
        primeAudio(format, 0);
    }

    synchronized void primeAudio(String format, long durationMs) {
        primeAudio(format, durationMs, 0, fallbackRate, 1f);
    }

    synchronized void primeAudio(String format, long durationMs, long startMs, long byteRate, float speed) {
        primeAudio(format, durationMs, startMs, byteRate, speed, 0);
    }

    synchronized void primeAudio(String format, long durationMs, long startMs, long byteRate,
                                 float speed, long endMs) {
        playUntilMs = endMs;
        startupFrontier = 0;
        startupAdvancedAt = SystemClock.elapsedRealtime();
        resumeMs = Math.max(0, startMs);
        fallbackRate = Math.max(1, byteRate);
        playbackSpeed = Math.max(1f, speed);
        warmRetryAt = 0;
        boolean hadTailSetting = starting && (mp4Audio || probeTail);
        if (!hadTailSetting) configureAudioFormat(format);
        else starting = true;
        readAhead(durationMs);
    }

    synchronized void playing(long durationMs) {
        starting = false;
        readAhead(durationMs);
    }

    synchronized void readAhead(long durationMs) {
        if (durationMs > 0) sourceDurationMs = durationMs;
        // Favor sustained playback, especially when the phone's network is throttled in the background.
        double target = durationMs > 0 ? size / (double) durationMs * 300_000 : Math.max(128 * 1024, blockSize) * 32;
        target = Math.max(target, audioOffset + (double) runBlocks * blockSize);
        wantedBlocks = (int) Math.min(maxBlocks - 8, Math.max(runBlocks, Math.ceil(target / blockSize)));
        warm();
    }

    synchronized void preload(long bytesPerSecond, long startMs, BooleanSupplier budget) {
        keepPrefix = true;
        prefetchBudget = budget;
        prefetchBytesPerSecond = Math.max(1, bytesPerSecond);
        prefetchStartMs = startMs;
        updatePrefixTarget();
        warm();
    }

    private void updatePrefixTarget() {
        wantedBlocks = (int) Math.max(PREFIX_BLOCKS, Math.min(maxBlocks - 8,
                Math.ceil((audioOffset + prefetchBytesPerSecond * 15.0) / blockSize)));
    }

    synchronized boolean canSpareBandwidth(long durationMs) {
        if (resumeMs > 0) return false;
        long left = size - cursor;
        long reserve = bufferedAheadBytes();
        long minEndRun = Math.min(Math.max(1L, size / 2), 4L * blockSize);
        if (reserve >= left && (cursor == 0 || sequentialBytes >= minEndRun)) return true;
        if (relayAudio() && (limitedLink() || reserve < RELAY_RESERVE_SECONDS * consumptionRate())) return false;
        if (durationMs <= 0) return reserve >= 8L * Math.max(128 * 1024, blockSize);
        double rate = size * 1000.0 / durationMs;
        double throughput = streamingBytesPerSecond > 0 ? streamingBytesPerSecond : measuredBytesPerSecond;
        return reserve >= rate * (throughput >= rate * 1.5 ? 12 : 30);
    }

    synchronized void resumePreload() { warm(); }

    synchronized boolean hasPreparedStart() {
        if (prefetchBudget == null || prefetchStartMs != 0) return false;
        long target = Math.min(size, audioOffset + Math.max(4L * blockSize, 4L * prefetchBytesPerSecond));
        return bufferedFromZero() >= target;
    }

    /** The relay may stop immediately after the first decoded frame. Its admission
     * test counts only completed, consecutive blocks at the requested position. */
    synchronized boolean hasStartupCushion(long fallbackBytesPerSecond, long durationMs) {
        long contiguous = bufferedFromZero();
        if (contiguous >= size) return true;
        boolean viaVps = relayAudio();
        if (viaVps) {
            // Count only progress at the actual hole. A speculative tail, a
            // re-read or another poll cannot extend an idle connection's life.
            long frontier = contiguous;
            if (resumeMs > 0 && contiguous >= headerEnd()) {
                frontier = Math.max(frontier, contiguousEnd(resumeWindowStart()));
            }
            if (frontier > startupFrontier) {
                startupFrontier = frontier;
                startupAdvancedAt = SystemClock.elapsedRealtime();
            }
        }
        if (mp4NeedsTail && !hasTailCached()) return false;
        if (viaVps || resumeMs > 0) {
            if (contiguous < headerEnd()) return false;
            long target = resumeOffset();
            long end = resumeMs > 0 ? contiguousEnd(resumeWindowStart()) : contiguous;
            long rate = effectiveByteRate(fallbackBytesPerSecond, durationMs);
            if (viaVps) {
                // A burst is not a promise that another byte will arrive. In particular,
                // never discount an outstanding response that can stall behind SSH.
                long need = relayStartupBytes(rate, target);
                if (end - target >= need) return true;
                // The sparse disk file can outgrow RAM. Do not silently clip a
                // required reserve to the RAM window and let the decoder starve.
                long capacity = Math.max(RELAY_MIN_AUDIO_BYTES,
                        (long) (maxBlocks - runBlocks - 8) * blockSize - headerEnd());
                if (temporary == null && need > capacity && end - target >= capacity) {
                    startupFailure = new RemoteLibrary.FileRequestException(
                            "当前网速需要更多播放缓存，请释放手机存储空间后重试");
                }
                return false;
            }
            rate = Math.round(rate * playbackSpeed);
            long minimum = Math.max(RELAY_MIN_AUDIO_BYTES, Math.round(2.5 * rate));
            long wanted = Math.max(minimum, Math.round(5.0 * rate - expectedDelivery(end)));
            return end - target >= Math.min(size - target, wanted);
        }
        long playable = contiguous - audioOffset;
        if (playable <= 0) return false;
        long rate = effectiveByteRate(fallbackBytesPerSecond, durationMs);
        long remainingAudio = Math.max(1L, size - audioOffset);
        // At least 256 KiB (4 blocks, ensuring post-TTFB throughput is sampled) and >= 1.2 s of audio so
        // LibVLC's 800 ms cache loads from RAM in milliseconds with 400 ms of immediate headroom.
        long minAudio = Math.min(remainingAudio, Math.max(4L * blockSize, Math.round(1.2 * rate)));
        if (playable < minAudio) return false;
        long nextMissingKey = contiguous / blockSize;
        boolean streamFlowing = activeLeadRuns > 0 || pending.containsKey(nextMissingKey);
        double netSpeed = streamingBytesPerSecond > 0 ? streamingBytesPerSecond : measuredBytesPerSecond;
        double safeNet = streamFlowing ? 0.6 * netSpeed : 0.0;
        // Allow for a throughput dip and 1.5 seconds of jitter.
        long fiveSecondTarget = Math.min(remainingAudio,
                Math.max(minAudio, Math.round(5.0 * rate - 3.5 * safeNet)));
        return playable >= fiveSecondTarget;
    }

    private double expectedDelivery(long end) {
        // Only the response filling the very next gap counts. A tail probe, a different
        // range or a stale burst says nothing about bytes the decoder can read next.
        RunState lead = pendingStates.get(end / blockSize);
        if (lead == null || SystemClock.elapsedRealtime() - lead.lastProgressAt > MAX_SAMPLE_AGE_MS) return 0;
        return Math.min(Math.max(0, lead.endExclusive - end), 3.5 * 0.6 * lead.sustainedRate);
    }

    private long relayStartupBytes(long average, long target) {
        long peak = Math.max(average, flacPeakRate);
        long drain = Math.max(1L, Math.round((double) peak * playbackSpeed));
        long floor = RELAY_MIN_AUDIO_BYTES;
        if (limitedLink()) {
            // The duration alone underestimates Android read-ahead at low bitrates.
            floor = Math.min(floor, Math.max(RELAY_READ_AHEAD_FLOOR, RELAY_RESERVE_SECONDS * drain));
        }
        long need = Math.max(floor, RELAY_START_SECONDS * drain);
        // A nearby VBR seek is addressed by the mean rate. Cover its possible lead
        // over that estimate too, without pulling a whole long file on a distant seek.
        if (resumeMs > 0 && peak > average && target - audioOffset <= leadBytes()) {
            long drift = Math.max(0L, Math.round(peak * (resumeMs / 1000.0)) - (target - audioOffset));
            need += Math.min(leadBytes(), drift);
        }
        long left = size - target;
        if (playUntilMs > resumeMs && sourceDurationMs > playUntilMs) {
            // A CUE chapter can end well before EOF. Include any contiguous
            // chapters the current player will traverse without reopening.
            long span = Math.round((playUntilMs - resumeMs) * (double) peak / 1000.0);
            left = Math.min(left, span + 2L * blockSize);
        }
        return reserveForSupply(left, need, drain, arrivalRate);
    }

    static long reserveForSupply(long left, long minimum, long drain, double measured) {
        if (left <= minimum) return left;
        if (measured <= 0 || drain <= 0) return minimum;
        // The minimum is real, playable data even on a fast connection. On a
        // slower one cover the cumulative shortfall over the rest of the track.
        // Discount measured supply for the next request's RTT and variability.
        double coverage = Math.min(1.0, 0.80 * measured / drain);
        return minimum + (long) Math.ceil((left - minimum) * (1.0 - coverage));
    }

    private boolean limitedLink() {
        // Two concurrent 2 MiB ranges can starve the first readable hole for
        // tens of seconds on a narrow path. Keep a single sequential transfer.
        return arrivalRate > 0 && arrivalRate < 256_000;
    }

    private void sampleDelivery(long now, int bytes) {
        if (windowAt < 0) {
            windowAt = now;
            return;
        }
        windowBytes += bytes;
        long elapsed = now - windowAt;
        if (elapsed < 500) return;
        double sample = windowBytes * 1000.0 / elapsed;
        arrivalRate = arrivalRate <= 0 ? sample : 0.5 * sample + 0.5 * arrivalRate;
        windowAt = now;
        windowBytes = 0;
    }

    private long consumptionRate() {
        long rate = effectiveByteRate(fallbackRate, sourceDurationMs);
        if (relayAudio()) rate = Math.max(rate, flacPeakRate);
        return Math.round(rate * playbackSpeed);
    }

    private long headerEnd() {
        return Math.min(size, Math.max(prefixBytes(), audioOffset));
    }

    /** Absolute file time, including the CUE chapter offset. VBR seeks are approximate until the decoder reads. */
    private long resumeOffset() {
        if (resumeMs == 0) return audioOffset;
        double bytesPerMs = sourceDurationMs > 0
                ? (size - audioOffset) / (double) sourceDurationMs
                : effectiveByteRate(fallbackRate, 0) / 1000.0;
        return Math.min(size - 1, Math.round(audioOffset + resumeMs * bytesPerMs));
    }

    private long resumeWindowStart() {
        // Include a small preroll for decoder alignment. Never count it towards playable seconds.
        return Math.max(audioOffset, resumeOffset() - 2L * blockSize);
    }

    private long effectiveByteRate(long fallbackBytesPerSecond, long durationMs) {
        if (detectedByteRate > 0) return detectedByteRate;
        if (durationMs > 0 && size > audioOffset) {
            return Math.max(16_000L, Math.round((size - audioOffset) * 1000.0 / durationMs));
        }
        return Math.max(24_000L, fallbackBytesPerSecond);
    }

    private boolean hasTailCached() {
        long last = (size - 1) / blockSize;
        long firstTail = Math.max(0, last - 1);
        for (long k = firstTail; k <= last; k++) {
            if (!blocks.containsKey(k) && (temporary == null || temporary.firstMissing(k) == k)) return false;
        }
        return true;
    }

    synchronized void promote() {
        prefetchBudget = null;
        wantedBlocks = 0;
    }

    synchronized void pauseAhead() { wantedBlocks = 0; }

    synchronized void resumeReached() {
        if (resumeMs == 0) return;
        // On a VBR file the first real frame can be well before the estimated byte window.
        resumeMs = 0;
        warm();
    }

    synchronized void seek() {
        resumeMs = 0;
        seekGeneration++;
        explicitSeek = true;
        reachedEnd = false;
        sequentialBytes = 0;
        clearFailure();
    }

    private void clearFailure() {
        failureOffset = -1;
        failure = null;
    }

    synchronized long bufferedFromZero() {
        return contiguousEnd(0);
    }

    private long contiguousEnd(long offset) {
        long start = offset / blockSize;
        long key = temporary == null ? start : temporary.firstMissing(start);
        while (blocks.containsKey(key)) {
            key = temporary == null ? key + 1 : temporary.firstMissing(key + 1);
        }
        return Math.min(size, key * blockSize);
    }

    synchronized long bufferedAheadBytes() {
        return Math.max(0, contiguousEnd(cursor) - cursor);
    }

    synchronized void close() {
        closed = true;
        blocks.clear();
        if (temporary != null) closeTemporary(temporary);
        temporary = null;
        IOException error = new InterruptedIOException("Media buffer closed");
        for (CompletableFuture<byte[]> request : pending.values()) request.completeExceptionally(error);
        pending.clear();
        pendingStates.clear();
    }

    private synchronized boolean isClosed() { return closed; }

    private int maxParallelRuns() {
        return relay ? RELAY_PARALLEL_RUNS : PARALLEL_RUNS;
    }

    private void warm() {
        if (closed || SystemClock.elapsedRealtime() < warmRetryAt) return;
        if (prefetchBudget != null && !prefetchBudget.getAsBoolean()) return;
        // The decoder's own first range is on the wire: let it have the whole link until its first block lands.
        if (blocks.isEmpty() && prefetchBudget == null && !pending.isEmpty()) return;
        if (prefetchBudget == null && wantedBlocks > 0 && (relayAudio() || resumeMs > 0)
                && prioritizeAudio()) return;
        boolean prefixPending = starting && bufferedFromZero() < prefixBytes();
        int allowed = blocks.isEmpty() || prefixPending ? 1
                : (prefetchBudget != null || starting ? 2 : maxParallelRuns());
        if (relayAudio() && limitedLink()) allowed = 1;
        while (warming < allowed) {
            long key = nextBlock();
            if (key < 0) return;
            warming++;
            request(key, true, runLast);
        }
    }

    /** Keep the relay on the first gap until there is enough continuous audio for parallel work. */
    private boolean prioritizeAudio() {
        long last = (size - 1) / blockSize;
        if (starting && probeTail && mp4NeedsTail && bufferedFromZero() >= prefixBytes()) {
            // A trailing moov is part of opening this input. Never let a one-stream
            // limit serialize it behind the rest of the song.
            probeTail = false;
            long tail = firstMissing(Math.max(0, last - 1), last, temporary);
            if (tail >= 0) warmGap(tail, last);
        }
        if (resumeMs > 0 && bufferedFromZero() < headerEnd()) {
            long headerLast = (headerEnd() - 1) / blockSize;
            // For a distant resume only load the header, not every byte from zero to the chapter.
            warmGap(bufferedFromZero() / blockSize, resumeWindowStart() >= leadBytes() ? headerLast : last);
            return true;
        }
        long position = resumeMs > 0 ? resumeOffset() : Math.max(audioOffset, cursor);
        long end = contiguousEnd(resumeMs > 0 ? resumeWindowStart() : cursor);
        long reserve = Math.max(RELAY_MIN_AUDIO_BYTES, RELAY_RESERVE_SECONDS * consumptionRate());
        if (end == size || end - position >= reserve) return false;
        long gap = end / blockSize;
        warmGap(gap, last);
        // Only overlap the immediately adjoining response. Without this handoff,
        // each 2 MiB boundary pays a complete request round-trip with no bytes in flight.
        // A stalled prefix, a sparse seek window and a tail probe cannot trigger fan-out.
        RunState lead = pendingStates.get(gap);
        // The next RTT must overlap more of this response when even three runs
        // cannot cover the reserve (e.g. PCM 192 kHz/24-bit). Still only two
        // adjacent ranges, and never schedule the companion on the first packet.
        long overlap = reserve > 3L * RUN_BYTES ? 3L * RUN_BYTES / 4 : RUN_BYTES / 2;
        if (relayAudio() && !limitedLink() && lead != null && warming < 2 && lead.endExclusive < size
                && lead.endExclusive - position < reserve
                && lead.endExclusive - end <= overlap
                && end - position >= prefixBytes()
                && SystemClock.elapsedRealtime() - lead.lastProgressAt <= MAX_SAMPLE_AGE_MS) {
            warmGap(lead.endExclusive / blockSize, last);
        }
        return true;
    }

    private void warmGap(long key, long last) {
        // A pressed prefix or a decoder read may already own this exact gap. Never skip
        // over pending blocks and spend the startup budget on a more distant range.
        if (warming >= RELAY_PARALLEL_RUNS || !available(key)) return;
        warming++;
        request(key, true, last);
    }

    private long nextBlock() {
        if (closed) return -1;
        long last = (size - 1) / blockSize;
        if (wantedBlocks == 0) {
            if (starting && probeTail && mp4NeedsTail && bufferedFromZero() >= prefixBytes()) {
                probeTail = false;
                runLast = last;
                return firstMissing(Math.max(0, last - 1), last, temporary);
            }
            return -1;
        }
        long start = (resumeMs > 0 ? resumeWindowStart() : cursor) / blockSize;
        if (prefetchBudget != null) {
            long prefixLast = Math.min(last, PREFIX_BLOCKS - 1);
            long prefix = firstMissing(0, prefixLast, temporary);
            if (prefix >= 0) {
                runLast = prefixLast;
                return prefix;
            }
            long offset = Math.min(last, (long) (prefetchStartMs / 1000.0 * prefetchBytesPerSecond / blockSize));
            runLast = Math.min(last, offset + wantedBlocks - 1);
            return firstMissing(offset, runLast, temporary);
        }
        if (starting && probeTail && bufferedFromZero() >= prefixBytes()) {
            probeTail = false;
            // The last two aligned blocks cover at least 64 KiB even when the final block is short.
            // Fetch them on a companion socket while the primary socket continues streaming 0..2 MiB.
            runLast = last;
            long tail = firstMissing(Math.max(0, last - 1), last, temporary);
            if (tail >= 0) return tail;
        }
        // Leave the final 2 blocks unclaimed for the parallel tail probe until the prefix arrives.
        long forwardCap = starting && probeTail && last >= PREFIX_BLOCKS + 2 ? last - 2 : last;
        if (temporary != null) {
            long forward = firstMissing(start, Math.max(start, forwardCap), temporary);
            runLast = Math.max(start, forwardCap);
            if (forward >= 0) return forward;
            if (forwardCap < last) {
                long tail = firstMissing(forwardCap + 1, last, temporary);
                runLast = last;
                if (tail >= 0) return tail;
            }
            runLast = start - 1;
            return firstMissing(0, start - 1, temporary);
        }
        runLast = Math.min(forwardCap, start + wantedBlocks - 1);
        return firstMissing(start, runLast, null);
    }

    /** A block a new run may claim: not cached, not already requested, not in the temporary copy. */
    private boolean available(long key) {
        return !blocks.containsKey(key) && !pending.containsKey(key)
                && (temporary == null || temporary.firstMissing(key) == key);
    }

    private long firstMissing(long start, long last, TemporaryPlaybackCache cache) {
        for (long key = start; key <= last; key++) {
            if (cache != null) key = cache.firstMissing(key);
            if (key <= last && !blocks.containsKey(key) && !pending.containsKey(key)) return key;
        }
        return -1;
    }

    private byte[] get(long key) throws IOException {
        TemporaryPlaybackCache cache;
        synchronized (this) {
            if (closed) throw new InterruptedIOException("Media buffer closed");
            byte[] block = blocks.get(key);
            if (block != null) return block;
            cache = temporary;
        }
        if (cache != null && cache.firstMissing(key) > key) {
            long offset = key * blockSize;
            try {
                byte[] block = cache.read(offset, (int) Math.min(blockSize, size - offset));
                synchronized (this) { if (!closed) remember(key, block); }
                return block;
            } catch (IOException unavailable) {
                discardTemporary(cache);
            }
        }
        long totalBudgetMs = relay ? RELAY_IDLE_MS + 6000 : 10_000;
        for (int attempt = 0; ; attempt++) {
            CompletableFuture<byte[]> request;
            RunState state;
            synchronized (this) {
                if (closed) throw new InterruptedIOException("Media buffer closed");
                byte[] block = blocks.get(key);
                if (block != null) return block;
                request = pending.get(key);
                if (request == null) {
                    // A decoder read that misses starts its own full run; sequential reads are the common case.
                    request = request(key, false, Math.min((size - 1) / blockSize, key + runBlocks - 1));
                }
                state = pendingStates.get(key);
                if (shouldRescueStraggler(state)) {
                    state.rescued = true;
                    rescueStraggler(key, request);
                }
            }
            // Only an actual decoder read can delay the stall watchdog. Speculative
            // downloads alone must never hide a decoder that has stopped advancing.
            if (relay) readersWaiting.incrementAndGet();
            try {
                long firstWait = state != null && state.speculative && !state.rescued
                        ? Math.min(totalBudgetMs, STRAGGLER_MS) : totalBudgetMs;
                try {
                    return request.get(firstWait, TimeUnit.MILLISECONDS);
                } catch (TimeoutException firstTimeout) {
                    if (firstWait >= totalBudgetMs) {
                        throw new SocketTimeoutException("Media range deadline exceeded");
                    }
                    synchronized (this) {
                        if (!closed && shouldRescueStraggler(state)) {
                            state.rescued = true;
                            rescueStraggler(key, request);
                        }
                    }
                    return request.get(totalBudgetMs - firstWait, TimeUnit.MILLISECONDS);
                }
            } catch (TimeoutException timedOut) {
                throw new SocketTimeoutException("Media range deadline exceeded");
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new InterruptedIOException("Media read interrupted");
            } catch (ExecutionException error) {
                if (error.getCause() instanceof AbandonedRun && attempt < 2 && !isClosed()) continue;
                if (error.getCause() instanceof IOException) throw (IOException) error.getCause();
                throw new IOException("Media read failed", error.getCause());
            } finally {
                if (relay) readersWaiting.decrementAndGet();
            }
        }
    }

    private boolean shouldRescueStraggler(RunState state) {
        if (state == null || !state.speculative || state.rescued || limitedLink()) return false;
        long now = SystemClock.elapsedRealtime();
        // Only race a stalled speculative socket when another socket has delivered data more recently,
        // proving the link is alive and avoiding duplicate connections during a total route outage.
        return now - state.lastProgressAt >= STRAGGLER_MS && lastDeliveryAt > state.lastProgressAt;
    }

    /** Races a stalled speculative socket for the immediate blocks needed by the blocked decoder. */
    private void rescueStraggler(long first, CompletableFuture<byte[]> target) {
        long last = Math.min((size - 1) / blockSize, first + Math.min(8, runBlocks) - 1);
        List<CompletableFuture<byte[]>> targets = new ArrayList<>();
        targets.add(target);
        for (long k = first + 1; k <= last; k++) {
            CompletableFuture<byte[]> existing = pending.get(k);
            if (existing == null) break;
            targets.add(existing);
        }
        int generation = seekGeneration;
        NETWORK.execute(() -> {
            long offset = first * blockSize;
            long count = Math.min(size, (first + targets.size()) * blockSize) - offset;
            int[] index = {0};
            long[] startedAt = {0};
            long[] bytesAfterFirst = {0};
            try {
                fetcher.fetch(offset, count, blockSize, this::isClosed, (blockOffset, block) -> {
                    long key = blockOffset / blockSize;
                    int pos = (int) (key - first);
                    if (pos != index[0] || blockOffset % blockSize != 0
                            || block.length != Math.min(blockSize, size - blockOffset)) return false;
                    long now = SystemClock.elapsedRealtime();
                    long streamElapsed = 0;
                    long streamBytes = 0;
                    if (pos == 0) {
                        startedAt[0] = now;
                    } else {
                        bytesAfterFirst[0] += block.length;
                        streamElapsed = now - startedAt[0];
                        streamBytes = bytesAfterFirst[0];
                    }
                    deliver(key, block, targets.get(pos), 0, streamBytes, streamElapsed, null);
                    index[0] = pos + 1;
                    return index[0] < targets.size() && keepRunning(first + index[0], false, generation);
                });
            } catch (IOException | RuntimeException ignored) {
                // The primary run still owns retry/failure reporting for these futures.
            }
        });
    }

    /** Starts one range covering {@code first} and the following claimable blocks up to {@code last}. */
    private CompletableFuture<byte[]> request(long first, boolean speculative, long last) {
        List<CompletableFuture<byte[]>> run = new ArrayList<>();
        // Over a high-RTT VPS relay (and always for the initial 0..2 MiB lead stream), fetch full 2 MiB runs
        // instead of 256 KiB slices so TTFB is paid once per multi-second chunk rather than 8 times.
        boolean useFullRun = relay || first == 0 || first * blockSize - cursor >= NEAR_BYTES
                || first * blockSize < cursor;
        int length = useFullRun ? runBlocks : Math.max(1, NEAR_RUN_BYTES / blockSize);
        long end = Math.min(last, first + length - 1);
        RunState state = new RunState(speculative);
        for (long key = first; key <= end && (key == first || available(key)); key++) {
            CompletableFuture<byte[]> created = new CompletableFuture<>();
            pending.put(key, created);
            pendingStates.put(key, state);
            run.add(created);
        }
        state.endExclusive = Math.min(size, (first + run.size()) * blockSize);
        if (first == 0) activeLeadRuns++;
        int generation = seekGeneration;
        NETWORK.execute(() -> fetchRun(first, run, state, speculative, generation));
        return run.get(0);
    }

    private void fetchRun(long first, List<CompletableFuture<byte[]>> run, RunState state,
                          boolean speculative, int generation) {
        int[] delivered = {0};
        boolean failed = false;
        IOException stop = null;
        try {
            if (isClosed()) throw new InterruptedIOException("Media buffer closed");
            long offset = first * blockSize;
            long count = Math.min(size, (first + run.size()) * blockSize) - offset;
            long[] lastArrival = {SystemClock.elapsedRealtime()};
            long[] firstBlockAt = {0};
            long[] streamedAfterFirst = {0};
            fetcher.fetch(offset, count, blockSize, this::isClosed, (blockOffset, block) -> {
                long key = blockOffset / blockSize;
                int index = (int) (key - first);
                if (index != delivered[0] || blockOffset % blockSize != 0
                        || block.length != Math.min(blockSize, size - blockOffset)) return false;
                long now = SystemClock.elapsedRealtime();
                long streamBytes = 0;
                long streamElapsed = 0;
                if (index == 0) {
                    firstBlockAt[0] = now;
                } else {
                    streamedAfterFirst[0] += block.length;
                    streamElapsed = now - firstBlockAt[0];
                    streamBytes = streamedAfterFirst[0];
                }
                deliver(key, block, run.get(index), now - lastArrival[0], streamBytes, streamElapsed, state);
                lastArrival[0] = now;
                delivered[0] = index + 1;
                return delivered[0] < run.size() && keepRunning(first + delivered[0], speculative, generation);
            });
            if (delivered[0] < run.size()) {
                stop = isClosed() ? new InterruptedIOException("Media buffer closed") : new AbandonedRun();
            }
        } catch (IOException error) {
            failed = !(error instanceof InterruptedIOException);
            stop = error;
        } catch (RuntimeException error) {
            failed = true;
            stop = new IOException("Media read failed", error);
        } finally {
            synchronized (this) {
                if (first == 0 && activeLeadRuns > 0) activeLeadRuns--;
                for (int i = delivered[0]; i < run.size(); i++) {
                    CompletableFuture<byte[]> request = run.get(i);
                    long key = first + i;
                    pendingStates.remove(key, state);
                    if (pending.remove(key, request)) {
                        request.completeExceptionally(stop == null ? new AbandonedRun() : stop);
                    }
                }
                if (speculative) {
                    if (warming > 0) warming--;
                    if (failed) noteWarmFailure(first + delivered[0], stop);
                }
                if (!failed) warm();
            }
        }
    }

    private void noteWarmFailure(long missed, IOException cause) {
        warmRetryAt = SystemClock.elapsedRealtime() + 250;
        if (closed || !starting || !relayAudio()) return;
        // RangeFetcher has exhausted its retries. Surface errors blocking startup
        // immediately, but leave unrelated speculative failures to the normal retry path.
        long head = bufferedFromZero();
        long gap = resumeMs > 0 && head >= headerEnd() ? contiguousEnd(resumeWindowStart()) : head;
        if (missed == gap / blockSize || (mp4NeedsTail && missed >= (size - 1) / blockSize - 1)) {
            startupFailure = cause;
        }
    }

    /** Whether a run should keep streaming towards {@code nextKey}. */
    private boolean keepRunning(long nextKey, boolean speculative, int generation) {
        BooleanSupplier budget;
        synchronized (this) {
            if (closed) return false;
            budget = prefetchBudget;
            if (speculative && resumeMs > 0 && nextKey * blockSize >= headerEnd()
                    && (nextKey + runBlocks) * blockSize < resumeWindowStart()) return false;
            if (budget == null && generation != seekGeneration && temporary == null) {
                // After a seek only blocks near the new position are worth the bandwidth.
                long start = cursor / blockSize;
                if (nextKey < start || nextKey > start + Math.max(wantedBlocks, runBlocks)) return false;
            }
        }
        // The budget belongs to the playing track's buffer; never call it while holding this lock.
        return !speculative || budget == null || budget.getAsBoolean();
    }

    private void deliver(long key, byte[] block, CompletableFuture<byte[]> request, long elapsedMs,
                         long streamBytes, long streamElapsedMs, RunState state) {
        TemporaryPlaybackCache cache;
        long now = SystemClock.elapsedRealtime();
        if (state != null) state.lastProgressAt = now;
        synchronized (this) {
            cache = temporary;
            lastDeliveryAt = now;
            if (state != null && relayAudio() && pending.get(key) == request
                    && (!probeTail || key < (size - 1) / blockSize - 1)) {
                sampleDelivery(now, block.length);
            }
            if (elapsedMs > 0) {
                double sample = block.length * 1000.0 / Math.max(1, elapsedMs);
                measuredBytesPerSecond = measuredBytesPerSecond == 0 ? sample : 0.75 * measuredBytesPerSecond + 0.25 * sample;
            }
            // Measure post-TTFB streaming rate across consecutive blocks in the same HTTP response
            // so initial tunnel latency never distorts the drain-safe startup calculation.
            if (state != null && streamElapsedMs >= MIN_STREAM_SAMPLE_MS) {
                state.sustainedRate = streamBytes * 1000.0 / streamElapsedMs;
            }
            if (streamBytes > 0 && (relayAudio() ? streamElapsedMs >= MIN_STREAM_SAMPLE_MS
                    : (streamElapsedMs >= 15 || streamBytes >= 3L * blockSize))) {
                double streamSample = streamBytes * 1000.0 / Math.max(10L, streamElapsedMs);
                streamingBytesPerSecond = streamingBytesPerSecond == 0
                        ? streamSample : 0.65 * streamingBytesPerSecond + 0.35 * streamSample;
            }
        }
        if (cache != null) storeTemporary(cache, key, block);
        synchronized (this) {
            if (!closed) {
                remember(key, block);
                if (key < 8 || key * blockSize <= audioOffset + 2L * blockSize) {
                    inspectPrefixHeaders();
                }
                if (prefetchBudget != null && key == 0 && detectedByteRate > 0) {
                    prefetchBytesPerSecond = detectedByteRate;
                    updatePrefixTarget();
                }
            }
            pending.remove(key, request);
            if (state != null) pendingStates.remove(key, state);
            if (!closed && (blocks.size() == 1 || (starting && key >= PREFIX_BLOCKS - 1)
                    || (relayAudio() && warming < RELAY_PARALLEL_RUNS))) warm();
        }
        request.complete(block);
    }

    private void inspectPrefixHeaders() {
        byte[] firstBlock = blocks.get(0L);
        if (firstBlock == null) return;
        long priorOffset = audioOffset;
        long rate = headerByteRate(firstBlock, size);
        if (rate > 0) detectedByteRate = rate;

        long pos = skipId3v2(0);
        if (hasBytes(pos, 4) && intAtBe(pos) == 0x664c6143) {
            long meta = pos + 4;
            double seconds = 0;
            for (int n = 0; n < 32 && meta + 4 <= size; n++) {
                if (!hasBytes(meta, 4)) break;
                int header = intAtBe(meta);
                boolean isLast = (header & 0x80000000) != 0;
                int type = (header >>> 24) & 0x7f;
                int len = header & 0x00ffffff;
                if (type == 127 || meta + 4L + len > size) break;
                if (type == 0 && len >= 34 && hasBytes(meta + 4, 34)) {
                    long info = longAtBe(meta + 14);
                    long samples = info & 0xfffffffffL;
                    long sampleRate = info >>> 44;
                    // STREAMINFO fields are big-endian. A quiet second half can make
                    // file size / duration several times lower than the opening rate.
                    int minSamples = (byteAt(meta + 4) << 8) | byteAt(meta + 5);
                    int maxSamples = (byteAt(meta + 6) << 8) | byteAt(meta + 7);
                    int maxFrame = intAtBe(meta + 11) >>> 8;
                    if (minSamples >= 16 && maxSamples >= minSamples && sampleRate > 0 && sampleRate <= 655350) {
                        long channels = 1 + ((info >>> 41) & 7);
                        long bits = 1 + ((info >>> 36) & 31);
                        long raw = (sampleRate * channels * bits + 7) / 8;
                        long bound = raw + raw / 16 + 4096;
                        flacPeakRate = maxFrame > 0 ? Math.min(bound,
                                (maxFrame * sampleRate + minSamples - 1) / minSamples) : bound;
                    }
                    if (samples > 0 && sampleRate > 0) {
                        seconds = samples / (double) sampleRate;
                    }
                }
                meta += 4L + len;
                pos = clampAudioOffset(meta);
                if (isLast) break;
            }
            audioOffset = Math.max(audioOffset, pos);
            if (seconds > 0) detectedByteRate = Math.round((size - audioOffset) / seconds);
        } else if (pos == 0 && hasBytes(0, 12) && intAtBe(0) == 0x52494646 && intAtBe(8) == 0x57415645) {
            long chunk = 12;
            for (int n = 0; n < 24 && chunk + 8 <= size; n++) {
                if (!hasBytes(chunk, 8)) break;
                int tag = intAtBe(chunk);
                long len = intAtLe(chunk + 4) & 0xffffffffL;
                if (tag == 0x64617461) { // 'data'
                    audioOffset = Math.max(audioOffset, clampAudioOffset(chunk + 8));
                    break;
                }
                if (chunk + 8 + len > size) break;
                chunk += 8 + len + (len & 1);
            }
        } else if (pos == 0 && hasBytes(0, 12) && intAtBe(4) == 0x66747970) {
            long box = 0;
            boolean sawMoov = false;
            for (int n = 0; n < 32 && box + 8 <= size; n++) {
                if (!hasBytes(box, 8)) break;
                long boxSize = intAtBe(box) & 0xffffffffL;
                int type = intAtBe(box + 4);
                long headerLen = 8;
                if (boxSize == 1) {
                    if (!hasBytes(box + 8, 8)) break;
                    boxSize = longAtBe(box + 8);
                    headerLen = 16;
                } else if (boxSize == 0) {
                    boxSize = size - box;
                }
                if (boxSize < headerLen || box + boxSize > size) break;
                if (type == 0x6d6f6f76) { // 'moov'
                    sawMoov = true;
                    mp4NeedsTail = false;
                    audioOffset = Math.max(audioOffset, clampAudioOffset(box + boxSize));
                } else if (type == 0x6d646174) { // 'mdat'
                    if (boxSize > headerLen + 1024) {
                        audioOffset = Math.max(audioOffset, clampAudioOffset(box + headerLen));
                        if (!sawMoov) mp4NeedsTail = true;
                        break;
                    }
                }
                box += boxSize;
            }
        } else {
            audioOffset = Math.max(audioOffset, pos);
            if (detectedByteRate == 0 && hasBytes(pos, 4)) {
                long mp3Rate = mpegFrameByteRate(pos);
                if (mp3Rate > 0) detectedByteRate = mp3Rate;
            }
        }

        if (audioOffset > priorOffset && wantedBlocks > 0 && prefetchBudget == null) {
            long minBlocks = (long) Math.ceil((audioOffset + (double) runBlocks * blockSize) / blockSize);
            if (minBlocks > wantedBlocks) {
                wantedBlocks = (int) Math.min(maxBlocks - 8, minBlocks);
            }
        }
    }

    private long skipId3v2(long start) {
        long pos = start;
        for (int tags = 0; tags < 3 && hasBytes(pos, 10); tags++) {
            if (byteAt(pos) != 'I' || byteAt(pos + 1) != 'D' || byteAt(pos + 2) != '3') break;
            int b6 = byteAt(pos + 6), b7 = byteAt(pos + 7), b8 = byteAt(pos + 8), b9 = byteAt(pos + 9);
            if (((b6 | b7 | b8 | b9) & 0x80) != 0) break;
            long tagSize = ((long) b6 << 21) | ((long) b7 << 14) | ((long) b8 << 7) | b9;
            long footer = (byteAt(pos + 5) & 0x10) != 0 ? 10L : 0L;
            pos = clampAudioOffset(pos + 10L + tagSize + footer);
        }
        return pos;
    }

    private long mpegFrameByteRate(long pos) {
        int b0 = byteAt(pos), b1 = byteAt(pos + 1), b2 = byteAt(pos + 2);
        if (b0 != 0xff || (b1 & 0xe0) != 0xe0) return 0;
        int version = (b1 >>> 3) & 3;
        int layer = (b1 >>> 1) & 3;
        int bitrateIndex = (b2 >>> 4) & 0x0f;
        if (version == 1 || layer != 1 || bitrateIndex == 0 || bitrateIndex == 15) return 0;
        int kbps = version == 3 ? MPEG1_L3_KBPS[bitrateIndex] : MPEG2_L3_KBPS[bitrateIndex];
        return kbps * 125L;
    }

    private long clampAudioOffset(long candidate) {
        if (size <= 0) return 0;
        return Math.max(0L, Math.min(candidate, Math.min(MAX_HEADER_SKIP_BYTES, size / 2)));
    }

    private boolean hasBytes(long offset, int length) {
        if (offset < 0 || length < 0 || offset + length > size) return false;
        long firstKey = offset / blockSize;
        long lastKey = (offset + Math.max(0, length - 1)) / blockSize;
        for (long k = firstKey; k <= lastKey; k++) {
            byte[] block = blocks.get(k);
            if (block == null) return false;
            long localEnd = (k == lastKey ? (offset + length - k * blockSize) : block.length);
            if (localEnd > block.length) return false;
        }
        return true;
    }

    private int byteAt(long offset) {
        byte[] block = blocks.get(offset / blockSize);
        return block[(int) (offset % blockSize)] & 0xff;
    }

    private int intAtBe(long offset) {
        return (byteAt(offset) << 24) | (byteAt(offset + 1) << 16)
                | (byteAt(offset + 2) << 8) | byteAt(offset + 3);
    }

    private int intAtLe(long offset) {
        return byteAt(offset) | (byteAt(offset + 1) << 8)
                | (byteAt(offset + 2) << 16) | (byteAt(offset + 3) << 24);
    }

    private long longAtBe(long offset) {
        return ((long) intAtBe(offset) << 32) | (intAtBe(offset + 4) & 0xffffffffL);
    }

    /** Convenience single-block parser for unit tests inspecting embedded cover / container offsets. */
    static long headerAudioOffset(byte[] block, long size) {
        RemotePlaybackBuffer probe = new RemotePlaybackBuffer(Math.max(size, block.length),
                Math.max(1024, block.length), 16, false, () -> false, (o, c, b, x, s) -> {});
        synchronized (probe) {
            probe.blocks.put(0L, block);
            probe.inspectPrefixHeaders();
            return probe.audioOffset;
        }
    }

    static long headerByteRate(byte[] block, long size) {
        if (block.length < 36) return 0;
        ByteBuffer header = ByteBuffer.wrap(block);
        if (header.getInt(0) == 0x664c6143 && (block[4] & 127) == 0 && block.length >= 42) {
            // FLAC STREAMINFO packs sample rate (20 bits) and total samples (36 bits).
            long info = header.getLong(18);
            long samples = info & 0xfffffffffL;
            return samples == 0 ? 0 : Math.round((double) size * (info >>> 44) / samples);
        }
        if (header.getInt(0) != 0x52494646 || header.getInt(8) != 0x57415645) return 0;
        header.order(ByteOrder.LITTLE_ENDIAN);
        for (int p = 12; p <= block.length - 24;) {
            if (block[p] == 'f' && block[p + 1] == 'm' && block[p + 2] == 't' && block[p + 3] == ' ')
                return Math.max(0, header.getInt(p + 16));
            int length = header.getInt(p + 4);
            if (length < 0 || length > block.length - p - 8) break;
            p += 8 + length + (length & 1);
        }
        return 0;
    }

    private void remember(long key, byte[] block) {
        blocks.put(key, block);
        int limit = temporary == null ? maxBlocks : 48;
        Iterator<Long> oldest = blocks.keySet().iterator();
        while (blocks.size() > limit && oldest.hasNext()) {
            long candidate = oldest.next();
            if (keepPrefix && candidate < PREFIX_BLOCKS) continue;
            oldest.remove();
        }
    }

    private void storeTemporary(TemporaryPlaybackCache cache, long key, byte[] block) {
        try { cache.store(key, key * blockSize, block); }
        catch (IOException unavailable) { discardTemporary(cache); }
    }

    private synchronized void discardTemporary(TemporaryPlaybackCache cache) {
        if (temporary != cache) return;
        temporary = null;
        closeTemporary(cache);
    }

    private static void closeTemporary(TemporaryPlaybackCache cache) {
        NETWORK.execute(() -> { try { cache.close(); } catch (IOException ignored) {} });
    }
}
