package app.mimi.player;

import app.mimi.player.sync.Phase;
import app.mimi.player.sync.SyncRun;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.Uri;
import android.os.SystemClock;
import android.util.Base64;
import android.util.Log;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.zip.GZIPInputStream;
import javax.net.ssl.HttpsURLConnection;

final class RemoteLibrary {
    private static final String SCHEME = "mimi-remote";
    private static final int JOB_ID = 27874;
    static final int CLASSIFICATION_JOB_ID = 27875;
    private static final int MAX_CATALOGUE = 48 * 1024 * 1024;
    private static final int CATALOG_MERGE_VERSION = 2;
    private static final long RELAY_RETRY_MS = 20_000;
    static {
        // Keep every parallel media connection alive in the pool so later ranges never repeat tunnel and TLS setup.
        System.setProperty("http.maxConnections", "16");
        System.setProperty("http.keepAlive", "true");
    }
    /** How long a measured route preference (Tailscale vs VPS) stays valid. */
    private static final long ROUTE_CHECK_MS = 90_000;
    private static final java.util.concurrent.ExecutorService ROUTE_PROBES =
            java.util.concurrent.Executors.newFixedThreadPool(2, runnable -> {
                Thread thread = new Thread(runnable, "mimi-route-probe");
                thread.setDaemon(true);
                return thread;
            });
    private final AtomicBoolean routeProbing = new AtomicBoolean();
    private final ExecutorService warmer = Executors.newSingleThreadExecutor();
    private final AtomicBoolean warmQueued = new AtomicBoolean();
    private volatile boolean foreground;
    private Object warmRoute;
    private long warmedAt;
    private final RemotePrefix prefix = new RemotePrefix();
    /** Buffers of the last two remote tracks the player left, reused when the listener goes back to them. */
    private static final int RETIRED_BUFFERS = 2;
    private static final long RETIRED_MS = 15 * 60_000;
    private final LinkedHashMap<String, RemotePlaybackBuffer> retired = new LinkedHashMap<>(4, .75f, true);
    private final Map<String, Long> retiredAt = new HashMap<>();
    private volatile long routeCheckedAt = Long.MIN_VALUE / 2;
    private volatile boolean tailscaleFirst;
    private static RemoteLibrary instance;
    final ExecutorService worker = Executors.newSingleThreadExecutor();
    final ExecutorService classificationWorker = Executors.newSingleThreadExecutor();
    private final Object updates = new Object();
    private final Object classificationUpdates = new Object();
    private final AtomicBoolean classificationQueued = new AtomicBoolean();
    private final Context context;
    private final SharedPreferences prefs;
    private final LanDiscovery lan;
    private final File cache;
    private final OfflineMusic music;
    private final AtomicBoolean migrationQueued = new AtomicBoolean();
    private final RemoteClassification classification;
    private final RemoteStream streams = new RemoteStream(this);
    private Relay knownRelay;
    private volatile String lastRoute = "";
    private volatile boolean queued;

    private RemoteLibrary(Context context) {
        this.context = context.getApplicationContext();
        prefs = this.context.getSharedPreferences("remote-library", Context.MODE_PRIVATE);
        lan = new LanDiscovery(this.context, prefs, this::routeChanged);
        cache = new File(this.context.getFilesDir(), "remote-media");
        music = new OfflineMusic(this.context);
        classification = new RemoteClassification(this.context.getFilesDir());
        classificationWorker.execute(() -> {
            classification.restore();
            pushClassificationInBackground();
        });
        ConnectivityManager connectivity = this.context.getSystemService(ConnectivityManager.class);
        if (connectivity != null) {
            connectivity.registerDefaultNetworkCallback(new ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(Network network) {
                    routeChanged();
                    pushClassificationInBackground();
                }
            });
        }
    }

    static synchronized RemoteLibrary get(Context context) {
        if (instance == null) {
            RemoteLibrary shared = new RemoteLibrary(context);
            // Only the process singleton owns the process-wide library observer.
            shared.worker.execute(() -> {
                LibraryStore.get(shared.context).observeContent(shared::queueMigration);
                shared.migrateOffline();
            });
            instance = shared;
        }
        return instance;
    }

    static boolean isRemote(Uri uri) { return SCHEME.equals(uri.getScheme()); }
    private static final java.util.regex.Pattern ID = java.util.regex.Pattern.compile("[0-9a-f]{24}");
    private static final java.util.regex.Pattern FORMAT = java.util.regex.Pattern.compile("[a-z0-9]{1,8}");
    private static final java.util.regex.Pattern CONTENT_RANGE = java.util.regex.Pattern.compile("bytes (\\d+)-(\\d+)/(\\d+)");
    static boolean id(String text) { return ID.matcher(text).matches(); }

    static Uri ref(String origin, JSONObject file) throws IOException {
        String id = file.optString("id"), version = file.optString("version"), format = file.optString("format");
        if (!id(origin) || !id(id) || !id(version) || !FORMAT.matcher(format).matches()
                || file.optLong("size") <= 0) throw new IOException("资料库文件记录无效");
        return new Uri.Builder().scheme(SCHEME).authority(origin).appendPath(id).appendPath(version).appendPath(format)
                .appendQueryParameter("size", Long.toString(file.optLong("size"))).build();
    }

    private File destination(Uri ref) throws IOException {
        return destination(cache, ref);
    }

    private static File destination(File cache, Uri ref) throws IOException {
        List<String> parts = ref.getPathSegments();
        if (!isRemote(ref) || !id(ref.getHost() == null ? "" : ref.getHost()) || parts.size() != 3
                || !id(parts.get(0)) || !id(parts.get(1)) || !FORMAT.matcher(parts.get(2)).matches()) {
            throw new IOException("远程文件地址无效");
        }
        return new File(cache, ref.getHost() + "-" + parts.get(0) + "-" + parts.get(1) + "." + parts.get(2));
    }

    static long size(Uri ref) throws IOException {
        try {
            long bytes = Long.parseLong(ref.getQueryParameter("size"));
            if (bytes > 0) return bytes;
        } catch (NumberFormatException ignored) {}
        throw new IOException("远程文件大小无效");
    }

    File cached(Uri ref) throws IOException {
        return cached(cache, music, ref);
    }

    static File cachedOnDevice(Context context, Uri ref) throws IOException {
        return cached(new File(context.getFilesDir(), "remote-media"), new OfflineMusic(context), ref);
    }

    private static File cached(File directory, OfflineMusic music, Uri ref) throws IOException {
        if (!isRemote(ref)) return null;
        File file = destination(directory, ref);
        long length = size(ref);
        File published = music.file(file.getName());
        if (published != null && published.length() == length && published.canRead()) return published;
        return file.length() == length ? file : null;
    }

    static final class FileRequestException extends IOException {
        final boolean retryable;
        FileRequestException(String message) { this(message, null, false); }
        FileRequestException(String message, IOException cause) { this(message, cause, true); }
        FileRequestException(String message, IOException cause, boolean retryable) {
            super(message, cause);
            this.retryable = retryable;
        }
    }

    private static String httpsOrigin(String value) throws IOException {
        try {
            URI url = URI.create(value);
            if (!"https".equals(url.getScheme()) || url.getHost() == null || url.getUserInfo() != null
                    || url.getQuery() != null || url.getFragment() != null || url.getPort() > 65535
                    || !(url.getPath().isEmpty() || "/".equals(url.getPath()))) throw new IllegalArgumentException();
            return "https://" + url.getRawAuthority();
        } catch (IllegalArgumentException failure) {
            throw new IOException("请使用电脑端提供的配对码");
        }
    }

    private static final class Relay {
        final String url, pin;
        final PinnedTls tls;
        volatile long skipUntil;

        Relay(String url, String pin) throws IOException {
            this.url = httpsOrigin(url);
            this.pin = pin;
            if (!pin.matches("[0-9a-f]{64}")) throw new IOException("VPS 配对证书无效");
            try {
                tls = new PinnedTls(URI.create(this.url).getHost(), PinnedTls.unhex(pin));
            } catch (GeneralSecurityException failure) {
                throw new IOException("VPS 配对证书无效", failure);
            }
        }
    }

    private synchronized Relay relay(String url, String pin) throws IOException {
        if (url.isEmpty() && pin.isEmpty()) return null;
        if (knownRelay == null || !knownRelay.url.equals(url) || !knownRelay.pin.equals(pin)) {
            knownRelay = new Relay(url, pin);
        }
        return knownRelay;
    }

    private Relay savedRelay() throws IOException {
        return relay(prefs.getString("relayUrl", ""), prefs.getString("relayPin", ""));
    }

    private static final class Server {
        final String url, token, origin;
        final Relay relay;

        Server(String url, String token, String origin, Relay relay) throws IOException {
            if (url.isEmpty() && relay == null || !token.matches("[0-9a-f]{64}")
                    || !origin.isEmpty() && !id(origin)) throw new IOException("请使用电脑端提供的配对码");
            this.url = url.isEmpty() ? "" : httpsOrigin(url);
            this.token = token;
            this.origin = origin;
            this.relay = relay;
        }

        String filePath(Uri ref) throws IOException {
            if (!origin.equals(ref.getHost())) throw new FileRequestException("请连接此作品的电脑资料库");
            List<String> parts = ref.getPathSegments();
            return new Uri.Builder().path("/v1/files").appendPath(parts.get(0))
                    .appendQueryParameter("v", parts.get(1)).build().toString();
        }
    }

    private Server server() throws IOException {
        if (!configured()) throw new FileRequestException("请先连接电脑资料库");
        return new Server(prefs.getString("url", ""), prefs.getString("token", ""),
                prefs.getString("origin", ""), savedRelay());
    }

    boolean configured() { return !prefs.getString("url", "").isEmpty() || prefs.contains("relayUrl"); }
    void discoverLan() {
        lan.refresh();
        if (!configured()) return;
        try { checkRoutes(server(), false); }
        catch (IOException ignored) {}
    }

    JSONObject status() {
        return LibraryStore.obj("connected", configured(), "url", prefs.getString("url", ""),
                "lastSync", prefs.getLong("lastSync", 0), "route", lastRoute);
    }

    JSONObject workStatus(JSONObject work) throws Exception {
        if (work == null || work.optString("remoteOrigin").isEmpty()) return new JSONObject();
        JSONArray tracks = work.getJSONArray("tracks");
        JSONArray offline = new JSONArray();
        for (int i = 0; i < tracks.length(); i++) {
            JSONObject track = tracks.getJSONObject(i);
            Uri uri = Uri.parse(track.optString("uri"));
            if (!isRemote(uri) || cached(uri) != null) offline.put(track.getString("id"));
        }
        boolean hidden = LibraryStore.get(context).isHidden(work.optString("id"));
        return LibraryStore.obj("offline", offline.length(), "offlineTrackIds", offline, "total", tracks.length(),
                "directory", OfflineMusic.directory(work, hidden),
                "auto", subscriptions().has(seriesKey(work)));
    }

    Uri playable(Uri uri) throws Exception {
        if (!isRemote(uri)) return uri;
        File offline = cached(uri);
        if (offline != null) return Uri.fromFile(offline);
        discoverLan();
        return streams.register(uri);
    }

    void preparePrefix(int token, Uri ref, ExecutorService reader) {
        prefix.prepare(token, ref, reader, () -> {
            if (cached(ref) != null) return null;
            synchronized (retired) {
                if (retired.containsKey(ref.toString())) return null;
            }
            return newPlaybackBuffer(ref, false);
        });
    }

    void cancelPrefix(int token) { prefix.cancel(token); }

    RemotePlaybackBuffer playbackBuffer(Uri ref, boolean container) throws IOException {
        RemotePlaybackBuffer pressed = prefix.take(ref);
        if (pressed != null) return pressed;
        RemotePlaybackBuffer kept = takeRetired(ref.toString());
        if (kept != null) return kept;
        RemotePlaybackBuffer created = newPlaybackBuffer(ref, container);
        created.key = ref.toString();
        return created;
    }

    /** Closes a buffer the player no longer uses, keeping a copy of its bytes for a quick switch back. */
    static void retire(Context context, RemotePlaybackBuffer buffer) {
        if (buffer == null) return;
        String key = buffer.key;
        RemotePlaybackBuffer kept = key.isEmpty() ? null : buffer.keepForLater();
        buffer.close();
        if (kept == null) return;
        RemoteLibrary library = get(context);
        RemotePlaybackBuffer evicted = null;
        synchronized (library.retired) {
            RemotePlaybackBuffer previous = library.retired.put(key, kept);
            library.retiredAt.put(key, SystemClock.elapsedRealtime());
            if (previous != null && previous != kept) previous.close();
            if (library.retired.size() > RETIRED_BUFFERS) {
                Map.Entry<String, RemotePlaybackBuffer> oldest = library.retired.entrySet().iterator().next();
                evicted = oldest.getValue();
                library.retired.remove(oldest.getKey());
                library.retiredAt.remove(oldest.getKey());
            }
        }
        if (evicted != null) evicted.close();
    }

    private RemotePlaybackBuffer takeRetired(String key) {
        synchronized (retired) {
            RemotePlaybackBuffer kept = retired.remove(key);
            Long at = retiredAt.remove(key);
            if (kept == null) return null;
            if (at != null && SystemClock.elapsedRealtime() - at <= RETIRED_MS) return kept;
            kept.close();
            return null;
        }
    }

    private RemotePlaybackBuffer newPlaybackBuffer(Uri ref, boolean container) throws IOException {
        long length = size(ref);
        String format = ref.getLastPathSegment();
        // Audio-only containers can use audio-sized ranges while still exposing embedded tracks.
        boolean largeBlocks = container && format != null && MediaFormats.preferVideoDecoder(format);
        // Only a verified LAN response is local. A paired phone can fall back
        // to Tailscale on the very first range and still be bandwidth limited.
        boolean remotePath = prefs.contains("relayUrl") || !prefs.getString("url", "").isEmpty();
        AtomicBoolean overWan = new AtomicBoolean(remotePath);
        RemotePlaybackBuffer[] created = new RemotePlaybackBuffer[1];
        created[0] = new RemotePlaybackBuffer(length, largeBlocks, remotePath, overWan::get,
                (offset, count, blockSize, cancelled, sink) ->
                        fetchRun(ref, created[0], offset, count, blockSize, cancelled, sink, overWan));
        return created[0];
    }

    /** Route name is the settings label: 局域网, Tailscale, or VPS. */
    public int qualityFor(String route) {
        int fallback = "局域网".equals(route) ? 0 : 320;
        int stored = prefs.getInt("quality." + route, fallback);
        return stored == 0 || stored == 128 || stored == 192 || stored == 320 ? stored : fallback;
    }

    public void cycleQuality(String route) {
        int[] order = {0, 320, 192, 128};
        int current = qualityFor(route);
        int next = order[0];
        for (int i = 0; i < order.length; i++) if (order[i] == current) next = order[(i + 1) % order.length];
        prefs.edit().putInt("quality." + route, next).apply();
    }

    public static String withQuality(String path, int quality) {
        if (quality != 128 && quality != 192 && quality != 320) return path;
        if (path.contains("q=")) return path;
        return path + (path.indexOf('?') >= 0 ? "&" : "?") + "q=" + quality;
    }

    RemoteStream.Playback alternatePlayback(RemotePlaybackBuffer buffer) throws IOException {
        return streams.register(buffer);
    }

    private static final class RangeRoute {
        LanDiscovery.Route local;
        Relay relay;
        boolean tailscale;
    }

    private boolean rangeInterrupted(Server remote, RangeRoute route, IOException error) {
        String name = route.local != null ? "LAN" : route.relay != null ? "VPS"
                : route.tailscale ? "Tailscale" : "paired fallback";
        Throwable cause = error.getCause() == null ? error : error.getCause();
        Log.w("MimiRemote", "Media range interrupted via " + name + " (" + cause.getClass().getSimpleName() + ")");
        if (route.local != null) {
            lan.failed(route.local);
            return true;
        }
        if (route.tailscale && remote.relay != null) {
            // A successful /lan probe or HTTP handshake does not guarantee the body can
            // be read. Retry the remaining range via the paired relay, including when
            // a previous relay failure had temporarily put Tailscale first.
            remote.relay.skipUntil = 0;
            tailscaleFirst = false;
            routeCheckedAt = SystemClock.elapsedRealtime();
            routeChanged();
            return true;
        }
        if (route.relay != null && !remote.url.isEmpty()) {
            route.relay.skipUntil = SystemClock.elapsedRealtime() + RELAY_RETRY_MS;
            routeChanged();
            return true;
        }
        return false;
    }

    byte[] subtitlePrefix(Uri ref, BooleanSupplier cancelled) throws IOException {
        long length = size(ref);
        if (length <= 0 || length > 256 * 1024) return null;
        File local = cached(ref);
        if (local != null) return java.nio.file.Files.readAllBytes(local.toPath());
        return fetchBlock(ref,length,0,(int)length,cancelled);
    }

    private byte[] fetchBlock(Uri ref, long length, long offset, int count, BooleanSupplier cancelled) throws IOException {
        byte[] data = new byte[count];
        int received = 0;
        long deadline = SystemClock.elapsedRealtime() + 9000;
        Server remote = server();
        String path = remote.filePath(ref);
        long end = offset + count - 1;
        for (int attempt = 0; received < count; attempt++) {
            if (cancelled.getAsBoolean()) throw new InterruptedIOException("Media buffer closed");
            if (SystemClock.elapsedRealtime() >= deadline) throw new SocketTimeoutException("Media range deadline exceeded");
            HttpURLConnection conn = null;
            RangeRoute route = new RangeRoute();
            try {
                long start = offset + received;
                int connectMs = remote.relay == null ? 3500 : 5000;
                int readMs = remote.relay == null ? 4500 : 8000;
                conn = request(remote, path, "GET", "identity", "bytes=" + start + "-" + end, "", connectMs, readMs, route);
                int status = fileResponse(conn);
                String expected = "bytes " + start + "-" + end + "/" + length;
                if (status != 206 || !expected.equals(conn.getHeaderField("Content-Range"))
                        || conn.getContentLengthLong() != count - received) {
                    throw new FileRequestException("电脑端媒体长度已变更，请同步资料库");
                }
                try (InputStream input = conn.getInputStream()) {
                    while (received < count) {
                        if (cancelled.getAsBoolean()) throw new InterruptedIOException("Media buffer closed");
                        if (SystemClock.elapsedRealtime() >= deadline) throw new SocketTimeoutException("Media range deadline exceeded");
                        int bytes = input.read(data, received, count - received);
                        if (bytes < 0) throw new EOFException("Incomplete media range");
                        received += bytes;
                    }
                }
            } catch (IOException error) {
                if (cancelled.getAsBoolean()) throw error;
                if (error instanceof FileRequestException && !((FileRequestException) error).retryable) throw error;
                if (received == count) return data;
                boolean changedRoute = rangeInterrupted(remote, route, error);
                if (attempt >= 2 || (attempt == 1 && !changedRoute)) {
                    throw new FileRequestException(RemoteStream.INTERRUPTED, error);
                }
            } finally {
                // A fully read body can return its HTTPS socket to Android's connection pool.
                if (conn != null && received < count) conn.disconnect();
            }
        }
        return data;
    }

    // A reverse tunnel can take 4–22 s to return. Keep partial blocks in this worker
    // while the decoder waits, and never hold a player or buffer lock during backoff.
    private static void waitForRelay(int attempt, long deadline, BooleanSupplier cancelled) throws IOException {
        long until = Math.min(deadline, SystemClock.elapsedRealtime() + (250L << Math.min(3, attempt)));
        while (SystemClock.elapsedRealtime() < until) {
            if (cancelled.getAsBoolean()) throw new InterruptedIOException("Media buffer closed");
            SystemClock.sleep(Math.min(100L, Math.max(1L, until - SystemClock.elapsedRealtime())));
        }
    }

    /**
     * Streams {@code count} bytes from {@code offset} in one range request and hands every complete block to the sink
     * as soon as it arrives. A broken or truncated response resumes from the exact byte reached (switching route like
     * {@link #fetchBlock}); the deadline restarts whenever a block completes, so a long run only fails when it stalls.
     */
    private void fetchRun(Uri ref, RemotePlaybackBuffer buffer, long offset, long count, int blockSize,
                          BooleanSupplier cancelled, RemotePlaybackBuffer.BlockSink sink, AtomicBoolean overWan) throws IOException {
        Server remote = server();
        String path = remote.filePath(ref);
        long end = offset + count - 1;
        long received = 0;
        byte[] block = new byte[(int) Math.min(blockSize, count)];
        int filled = 0;
        long idleLimit = RemotePlaybackBuffer.RELAY_IDLE_MS;
        long deadline = SystemClock.elapsedRealtime() + idleLimit;
        for (int attempt = 0; received < count; attempt++) {
            if (cancelled.getAsBoolean()) throw new InterruptedIOException("Media buffer closed");
            if (SystemClock.elapsedRealtime() >= deadline) {
                if (remote.relay != null) throw new FileRequestException(RemoteStream.INTERRUPTED);
                throw new SocketTimeoutException("Media range deadline exceeded");
            }
            HttpURLConnection conn = null;
            RangeRoute route = new RangeRoute();
            boolean progressed = false;
            try {
                long start = offset + received;
                int connectMs = remote.relay == null ? 3500 : 5000;
                int readMs = overWan.get() ? 12000 : 4500;
                conn = request(remote, path, "GET", "identity", "bytes=" + start + "-" + end, "", connectMs, readMs, route, null,
                        buffer.transport());
                overWan.set(route.local == null);
                int status = fileResponse(conn);
                // An older desktop sends no rate: that is the original file.
                int transport = Math.max(0, transportRate(conn));
                long[] span = contentRange(conn.getHeaderField("Content-Range"));
                if (status == 206 && span != null && !buffer.lockTransport(transport, span[2])) {
                    throw new FileRequestException("电脑端音质已变更，请重新播放");
                }
                long length = buffer.size();
                long responseEnd = span == null ? end : span[1];
                String expected = "bytes " + start + "-" + responseEnd + "/" + length;
                long body = conn.getContentLengthLong();
                if (status != 206 || span == null || !expected.equals(conn.getHeaderField("Content-Range"))
                        || body != responseEnd - start + 1
                        || (transport <= 0 && (responseEnd != end || span[2] != length))) {
                    throw new FileRequestException("电脑端媒体长度已变更，请同步资料库");
                }
                long responseStop = received + body;
                try (InputStream input = conn.getInputStream()) {
                    while (received < responseStop) {
                        if (cancelled.getAsBoolean()) throw new InterruptedIOException("Media buffer closed");
                        if (SystemClock.elapsedRealtime() >= deadline) throw new SocketTimeoutException("Media range deadline exceeded");
                        int bytes = input.read(block, filled, block.length - filled);
                        if (bytes < 0) throw new EOFException("Incomplete media range");
                        filled += bytes;
                        received += bytes;
                        progressed = true;
                        // A slow but advancing response must not expire halfway through a block.
                        deadline = SystemClock.elapsedRealtime() + idleLimit;
                        if (filled == block.length) {
                            byte[] done = block;
                            long blockOffset = offset + received - filled;
                            filled = 0;
                            if (received < count) block = new byte[(int) Math.min(blockSize, count - received)];
                            if (!sink.accept(blockOffset, done)) return;
                        }
                    }
                }
                if (offset + received >= buffer.size() || received >= count) {
                    if (filled > 0) {
                        byte[] done = java.util.Arrays.copyOf(block, filled);
                        if (!sink.accept(offset + received - filled, done)) return;
                    }
                    return;
                }
            } catch (IOException error) {
                if (cancelled.getAsBoolean()) throw error;
                if (error instanceof FileRequestException && !((FileRequestException) error).retryable) throw error;
                if (received == count) return;
                boolean changedRoute = rangeInterrupted(remote, route, error);
                if (progressed) attempt = 0;
                if (remote.relay != null) {
                    if (conn != null) {
                        conn.disconnect();
                        conn = null;
                    }
                    // Try a newly selected route immediately, then back off even if both
                    // routes keep failing. The next request starts at offset + received.
                    if (attempt != 0 || !changedRoute) waitForRelay(attempt, deadline, cancelled);
                } else if (attempt >= 2 || (attempt == 1 && !changedRoute)) {
                    throw new FileRequestException(RemoteStream.INTERRUPTED, error);
                }
            } finally {
                // A fully read body can return its HTTPS socket to Android's connection pool.
                if (conn != null && received < count) conn.disconnect();
            }
        }
    }

    void foreground(boolean visible) {
        foreground = visible;
        if (visible) prewarm();
        else prefix.cancel(0);
    }

    private void routeChanged() {
        if (foreground) enqueueWarm(true);
    }

    void prewarm() {
        if (foreground) enqueueWarm(false);
    }

    private void enqueueWarm(boolean changed) {
        if (!warmQueued.compareAndSet(false, true)) return;
        warmer.execute(() -> {
            warmQueued.set(false);
            if (!foreground || !configured()) return;
            try {
                Server remote = server();
                LanDiscovery.Route local = lan.current(remote.origin, remote.token);
                long now = SystemClock.elapsedRealtime();
                Relay relay = remote.relay != null && (remote.url.isEmpty()
                        || !tailscaleFirst && now >= remote.relay.skipUntil) ? remote.relay : null;
                Object route = local != null ? local : relay != null ? relay : remote.url;
                // Field entry can coincide with the foreground tick. Never occupy
                // the just-warmed socket with another probe ahead of the first range,
                // while refreshing idle sockets well before 60 s server/NAT keep-alive expiry.
                if (!changed && route.equals(warmRoute) && now - warmedAt < 20_000) return;
                if (local == null && checkRoutes(remote, true)) return;
                if (probe(remote, relay, local, 1) != Long.MAX_VALUE) {
                    warmRoute = route;
                    warmedAt = SystemClock.elapsedRealtime();
                }
            } catch (IOException | RuntimeException ignored) {
                // The normal request path owns fallback and errors.
            }
        });
    }

    /**
     * When both Tailscale and the VPS relay are paired, measures both on warmed connections and prefers the faster one.
     * Returns true when a measurement was started. The previous preference stays in effect while it runs.
     */
    private boolean checkRoutes(Server remote, boolean wait) {
        if (remote.relay == null || remote.url.isEmpty()) return false;
        long now = SystemClock.elapsedRealtime();
        if (now - routeCheckedAt < ROUTE_CHECK_MS || !routeProbing.compareAndSet(false, true)) return false;
        routeCheckedAt = now;
        Runnable measure = () -> {
            try {
                java.util.concurrent.Future<Long> relayed = ROUTE_PROBES.submit(() -> probe(remote, remote.relay, 2));
                long tailscale = probe(remote, null, 2);
                long relay;
                try { relay = relayed.get(8, java.util.concurrent.TimeUnit.SECONDS); }
                catch (Exception unavailable) { relay = Long.MAX_VALUE; }
                if (tailscale != Long.MAX_VALUE || relay != Long.MAX_VALUE) {
                    // Require a clear latency advantage before preferring Tailscale over a paired VPS:
                    // a throttled DERP relay can tie a 0-byte /v1/lan probe while starving audio ranges.
                    tailscaleFirst = relay == Long.MAX_VALUE
                            || (tailscale != Long.MAX_VALUE && tailscale + 80 <= relay);
                }
                Log.i("MimiRemote", "Route check tailscaleMs=" + (tailscale == Long.MAX_VALUE ? "-" : tailscale)
                        + " vpsMs=" + (relay == Long.MAX_VALUE ? "-" : relay) + " prefer=" + (tailscaleFirst ? "Tailscale" : "VPS"));
            } finally {
                routeProbing.set(false);
            }
        };
        if (wait) measure.run(); else ROUTE_PROBES.execute(measure);
        return true;
    }

    /** Best response time of {@code rounds} cheap authenticated requests on one route; the later rounds reuse the socket. */
    private long probe(Server remote, Relay relay, int rounds) {
        return probe(remote, relay, null, rounds);
    }

    private long probe(Server remote, Relay relay, LanDiscovery.Route local, int rounds) {
        long best = Long.MAX_VALUE;
        for (int i = 0; i < rounds; i++) {
            HttpURLConnection conn = null;
            long started = SystemClock.elapsedRealtime();
            try {
                conn = local != null ? local.open("/v1/lan")
                        : connection((relay == null ? remote.url : relay.url) + "/v1/lan", 3000, 3000);
                conn.setReadTimeout(3000);
                if (local == null && relay != null) relay.tls.configure((HttpsURLConnection) conn);
                prepare(conn, remote, "GET", "identity", null, "", null);
                int status = conn.getResponseCode();
                try (InputStream body = status >= 400 ? conn.getErrorStream() : conn.getInputStream()) {
                    if (body != null) while (body.read() >= 0) {}
                }
                if (status != 204 && status != 200) return Long.MAX_VALUE;
                best = Math.min(best, SystemClock.elapsedRealtime() - started);
            } catch (IOException | RuntimeException unavailable) {
                if (conn != null) conn.disconnect();
                return Long.MAX_VALUE;
            }
        }
        return best;
    }

    HttpURLConnection openStream(Uri ref, String method, String range) throws IOException {
        Server remote = server();
        String path = remote.filePath(ref);
        try { return request(remote, path, method, "identity", range, ""); }
        catch (IOException cause) { throw new FileRequestException("无法连接电脑资料库，请检查电脑端和网络", cause); }
    }

    int fileResponse(HttpURLConnection conn) throws FileRequestException {
        final int status;
        try { status = conn.getResponseCode(); }
        catch (IOException cause) { throw new FileRequestException("无法连接电脑资料库，请检查 Tailscale 和电脑端", cause); }
        switch (status) {
            case 200: case 206: case 416: return status;
            case 401: case 403: throw new FileRequestException("电脑端未授权读取文件，请检查配对");
            case 404:
                invalidateCatalogue();
                throw new FileRequestException("电脑资料库里已找不到这个文件");
            case 412:
                invalidateCatalogue();
                throw new FileRequestException("电脑端文件已更新，等待资料库刷新");
            default: throw new FileRequestException("电脑版资料库暂时无法读取这个文件", null, status >= 500 || status == 429);
        }
    }

    private static HttpURLConnection connection(String url, int connectTimeout, int readTimeout) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new java.net.URL(url).openConnection();
        conn.setInstanceFollowRedirects(false);
        conn.setUseCaches(false);
        conn.setConnectTimeout(connectTimeout);
        conn.setReadTimeout(readTimeout);
        return conn;
    }

    private HttpURLConnection request(Server remote, String path, String method, String encoding, String range, String etag)
            throws IOException {
        return request(remote, path, method, encoding, range, etag, 10000, 20000);
    }

    private HttpURLConnection request(Server remote, String path, String method, String encoding, String range,
            String etag, int connectTimeout, int readTimeout) throws IOException {
        return request(remote, path, method, encoding, range, etag, connectTimeout, readTimeout, null);
    }

    private HttpURLConnection request(Server remote, String path, String method, String encoding, String range,
            String etag, int connectTimeout, int readTimeout, RangeRoute route) throws IOException {
        return request(remote, path, method, encoding, range, etag, connectTimeout, readTimeout, route, null);
    }

    private HttpURLConnection request(Server remote, String path, String method, String encoding, String range,
            String etag, int connectTimeout, int readTimeout, RangeRoute route, byte[] body) throws IOException {
        return request(remote, path, method, encoding, range, etag, connectTimeout, readTimeout, route, body, NOT_PLAYBACK);
    }

    private static final int NOT_PLAYBACK = Integer.MIN_VALUE;

    /**
     * {@code locked} is the rendition a playing track already uses (0 original, else kbps); every route
     * asks for that one. Before the first response (-1) each route asks for its own setting.
     */
    private HttpURLConnection request(Server remote, String path, String method, String encoding, String range,
            String etag, int connectTimeout, int readTimeout, RangeRoute route, byte[] body, int locked) throws IOException {
        boolean playback = locked != NOT_PLAYBACK;
        String lanPath = !playback ? path : withQuality(path, locked >= 0 ? locked : qualityFor("局域网"));
        String relayPath = !playback ? path : withQuality(path, locked >= 0 ? locked : qualityFor("VPS"));
        String tailPath = !playback ? path : withQuality(path, locked >= 0 ? locked : qualityFor("Tailscale"));
        LanDiscovery.Route local = lan.current(remote.origin, remote.token);
        if (local != null) {
            HttpURLConnection conn = null;
            try {
                conn = local.open(lanPath);
                conn.setReadTimeout(readTimeout);
                prepare(conn, remote, method, encoding, range, etag, body);
                int status = conn.getResponseCode();
                if (status >= 200 && status < 500 && status != 401 && status != 403) {
                    if (route != null) route.local = local;
                    lastRoute = "局域网";
                    return conn;
                }
            } catch (IOException | SecurityException ignored) {
                // A new Wi-Fi or a VPN policy change can make a previously verified route unreachable.
            }
            if (conn != null) conn.disconnect();
            lan.failed(local);
        }
        Relay relay = remote.relay;
        IOException relayFailure = null;
        boolean tryRelayFirst = relay != null && (remote.url.isEmpty()
                || !tailscaleFirst && SystemClock.elapsedRealtime() >= relay.skipUntil);
        if (tryRelayFirst) {
            try {
                return requestRelay(remote, relayPath, method, encoding, range, etag, connectTimeout, readTimeout, route, body);
            } catch (IOException unavailable) {
                relayFailure = unavailable;
            }
        }
        if (!remote.url.isEmpty()) {
            try {
                HttpURLConnection conn = requestHttps(remote, null, tailPath, method, encoding, range, etag, connectTimeout, readTimeout, body);
                if (route != null) route.tailscale = true;
                if (relayFailure != null) {
                    relay.skipUntil = SystemClock.elapsedRealtime() + RELAY_RETRY_MS;
                    routeChanged();
                }
                return conn;
            } catch (IOException unavailable) {
                if (relay == null) throw unavailable;
                if (tailscaleFirst) {
                    // Tailscale was measured faster but is unreachable now; use the VPS until the next check.
                    tailscaleFirst = false;
                    routeCheckedAt = SystemClock.elapsedRealtime();
                    routeChanged();
                }
                if (!tryRelayFirst) {
                    return requestRelay(remote, relayPath, method, encoding, range, etag, connectTimeout, readTimeout, route, body);
                }
            }
        }
        if (relayFailure != null) throw relayFailure;
        throw new IOException("无法连接电脑资料库");
    }

    private HttpURLConnection requestRelay(Server remote, String path, String method, String encoding,
            String range, String etag, int connectTimeout, int readTimeout, RangeRoute route, byte[] body) throws IOException {
        try {
            HttpURLConnection conn = requestHttps(remote, remote.relay, path, method, encoding, range, etag,
                    remote.url.isEmpty() ? connectTimeout : Math.min(connectTimeout, 4000), readTimeout, body);
            if (route != null) route.relay = remote.relay;
            return conn;
        } catch (IOException error) {
            throw new IOException("VPS 连不上电脑资料库，请检查 Clash 和电脑端", error);
        }
    }

    private HttpURLConnection requestHttps(Server remote, Relay relay, String path, String method, String encoding,
            String range, String etag, int connectTimeout, int readTimeout, byte[] body) throws IOException {
        String url = relay == null ? remote.url : relay.url;
        HttpURLConnection conn = connection(url + path, connectTimeout, readTimeout);
        try {
            if (relay != null) relay.tls.configure((HttpsURLConnection) conn);
            prepare(conn, remote, method, encoding, range, etag, body);
            int status = conn.getResponseCode();
            if (relay != null && status >= 500) throw new IOException("VPS 暂时无法读取电脑端媒体");
            if (status >= 200 && status < 400) lastRoute = relay == null ? "Tailscale" : "VPS";
            return conn;
        } catch (IOException error) {
            conn.disconnect();
            throw error;
        }
    }

    private static int transportRate(HttpURLConnection conn) {
        String value = conn.getHeaderField("X-Mimi-Rate");
        if (value == null) return -1;
        try {
            int rate = Integer.parseInt(value.trim());
            return rate == 128 || rate == 192 || rate == 320 || rate == 0 ? rate : -1;
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    private static long[] contentRange(String header) {
        if (header == null) return null;
        java.util.regex.Matcher matcher = CONTENT_RANGE.matcher(header);
        if (!matcher.matches()) return null;
        return new long[] { Long.parseLong(matcher.group(1)), Long.parseLong(matcher.group(2)), Long.parseLong(matcher.group(3)) };
    }

    private static void prepare(HttpURLConnection conn, Server remote, String method, String encoding, String range,
            String etag, byte[] body) throws IOException {
        conn.setRequestMethod(method);
        conn.setRequestProperty("Authorization", "Bearer " + remote.token);
        conn.setRequestProperty("Accept-Encoding", encoding);
        if (range != null) conn.setRequestProperty("Range", range);
        if (!etag.isEmpty()) conn.setRequestProperty("If-None-Match", etag);
        if (body != null) {
            conn.setDoOutput(true);
            conn.setFixedLengthStreamingMode(body.length);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            try (OutputStream output = conn.getOutputStream()) { output.write(body); }
        }
    }

    private static final class Transfer extends FilterInputStream {
        private final SyncRun run;
        private final long length;
        private long count;

        Transfer(HttpURLConnection connection, SyncRun run) throws IOException {
            super(connection.getInputStream());
            this.run = run;
            length = connection.getContentLengthLong();
            if (run != null) run.phase(Phase.CATALOG, 0, length);
        }

        @Override public int read(byte[] bytes, int offset, int size) throws IOException {
            int n = super.read(bytes, offset, size);
            if (n > 0 && run != null) run.phase(Phase.CATALOG, count += n, length);
            return n;
        }

        @Override public int read() throws IOException {
            int value = super.read();
            if (value >= 0 && run != null) run.phase(Phase.CATALOG, ++count, length);
            return value;
        }
    }

    private JSONObject fetch(Server remote, String etag, SyncRun run) throws Exception {
        if (run != null) run.begin(Phase.CONNECT);
        HttpURLConnection conn = request(remote, "/v1/catalog", "GET", "gzip", null, etag);
        try {
            int status = conn.getResponseCode();
            if (status == 304) return null;
            if (status == 401 || status == 403) throw new IOException("配对失效，请重新输入电脑端配对码");
            if (status != 200) throw new IOException("电脑资料库暂不可用");
            try (InputStream raw = new Transfer(conn, run);
                 InputStream stream = "gzip".equalsIgnoreCase(conn.getContentEncoding()) ? new GZIPInputStream(raw, 32768) : raw) {
                byte[] data = LibraryStore.readBytes(stream, MAX_CATALOGUE + 1);
                if (data.length > MAX_CATALOGUE) throw new IOException("资料库索引过大");
                if (run != null) run.begin(Phase.PARSE);
                JSONObject catalog = new JSONObject(new String(data, StandardCharsets.UTF_8));
                LibraryStore.put(catalog, "syncDigest", LibraryStore.idBytes(data));
                if (!id(catalog.optString("origin")) || catalog.optJSONArray("projects") == null
                        || !remote.origin.isEmpty() && !remote.origin.equals(catalog.optString("origin"))) {
                    throw new IOException("资料库标识已更改，请重新配对");
                }
                LibraryStore.put(catalog, "etag", conn.getHeaderField("ETag") == null ? "" : conn.getHeaderField("ETag"));
                return catalog;
            }
        } finally { conn.disconnect(); }
    }

    RemoteClassification.Snapshot classification() {
        return classification.forOrigin(prefs.getString("origin", ""));
    }

    void editClassification(JSONObject work, JSONArray changes) throws IOException, JSONException {
        String origin = prefs.getString("origin", "");
        if (!configured() || work == null || !origin.equals(work.optString("remoteOrigin"))) {
            throw new IOException("此作品未连接电脑资料库");
        }
        classification.edit(origin, work.optString("remoteId"), changes);
        pushClassificationInBackground();
    }

    void pushClassification() throws IOException, JSONException {
        synchronized (classificationUpdates) {
            if (configured()) pushClassification(server());
        }
    }

    private void pushClassification(Server remote) throws IOException, JSONException {
        while (remote.origin.equals(prefs.getString("origin", ""))) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            ClassificationOutbox.Batch batch = classification.batch(remote.origin);
            if (batch == null) return;
            byte[] payload = batch.payload.toString().getBytes(StandardCharsets.UTF_8);
            HttpURLConnection conn = request(remote, "/v1/classification/edits", "POST", "gzip", null, "",
                    2500, 5000, null, payload);
            try {
                if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) throw new IOException("电脑端分类暂不可写");
                try (InputStream raw = conn.getInputStream();
                     InputStream stream = "gzip".equalsIgnoreCase(conn.getContentEncoding()) ? new GZIPInputStream(raw) : raw) {
                    JSONObject reply = RemoteClassification.read(stream, RemoteClassification.MAX_BYTES + 16 * 1024);
                    if (remote.origin.equals(prefs.getString("origin", ""))) {
                        classification.acknowledge(batch, reply, conn.getHeaderField("ETag"));
                    }
                }
            } finally { conn.disconnect(); }
        }
    }

    private void pushClassificationInBackground() {
        if (!configured() || !classification.hasPending(prefs.getString("origin", ""))) return;
        scheduleClassification();
        if (!classificationQueued.compareAndSet(false, true)) return;
        classificationWorker.execute(() -> {
            try { pushClassification(); }
            catch (IOException | JSONException ignored) {
                // The scheduled network job keeps pending edits while the paired computer is unreachable.
            } finally { classificationQueued.set(false); }
        });
    }

    private void refreshClassification(Server remote, String origin) {
        synchronized (classificationUpdates) {
            try {
                pushClassification(remote);
            } catch (IOException | JSONException unavailable) {
                if (classification.hasPending(origin)) scheduleClassification();
            }
            try {
                HttpURLConnection conn = request(remote, "/v1/classification", "GET", "gzip", null,
                        classification.forOrigin(origin).etag, 2500, 5000);
                try {
                    if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) return;
                    try (InputStream raw = conn.getInputStream();
                         InputStream stream = "gzip".equalsIgnoreCase(conn.getContentEncoding()) ? new GZIPInputStream(raw) : raw) {
                        classification.replace(RemoteClassification.read(stream), origin, conn.getHeaderField("ETag"));
                    }
                } finally { conn.disconnect(); }
            } catch (IOException | JSONException unavailable) {
                // Keep the last valid classification while an older or unavailable server is in use.
            }
        }
    }

    JSONObject pair(String code) throws Exception { return pair(code, null); }

    JSONObject pair(String code, SyncRun run) throws Exception {
        synchronized (updates) {
            JSONObject value;
            try { value = new JSONObject(new String(Base64.decode(code.trim(), Base64.URL_SAFE | Base64.NO_WRAP), StandardCharsets.UTF_8)); }
            catch (Exception bad) { throw new IOException("配对码格式不正确"); }
            String token = value.getString("token");
            String priorOrigin = prefs.getString("origin", "");
            String origin = value.optString("origin", "");
            boolean sameDevice = token.equals(prefs.getString("token", "")) && (origin.isEmpty() || origin.equals(priorOrigin));
            String url = value.optString("url", "");
            JSONObject relayCode = value.optJSONObject("relay");
            Relay pairedRelay = relayCode != null ? relay(relayCode.getString("url"), relayCode.getString("pin"))
                    : sameDevice ? savedRelay() : null;
            if (sameDevice && url.isEmpty()) url = prefs.getString("url", "");
            Server remote = new Server(url, token, sameDevice ? priorOrigin : origin, pairedRelay);
            if (pairedRelay != null) pairedRelay.skipUntil = 0;
            JSONObject catalog = fetch(remote,"",run);
            if (catalog == null) throw new IOException("电脑资料库暂不可用");
            SharedPreferences.Editor update = prefs.edit().putString("url", remote.url).putString("token", remote.token)
                    .putString("origin", catalog.getString("origin"));
            if (pairedRelay == null) update.remove("relayUrl").remove("relayPin");
            else update.putString("relayUrl", pairedRelay.url).putString("relayPin", pairedRelay.pin);
            LibraryStore store = LibraryStore.get(context);
            // A new pairing may publish a usable prefix. Never mark a partial snapshot as reconciled.
            store.applyRemote(catalog, run, configured() || run == null ? null : () -> {
                if (!update.remove("etag").putBoolean("firstSyncPending", true).commit()) throw new IOException("配对信息保存失败，请重试");
                run.paired();
            });
            if (!update.remove("firstSyncPending").putString("etag", catalog.optString("etag"))
                    .putInt("catalogMergeVersion", CATALOG_MERGE_VERSION)
                    .putLong("lastSync", System.currentTimeMillis()).commit())
                throw new IOException("配对信息保存失败，请重试");
            if (run != null) run.paired();
            prefix.cancel(0);
            routeChanged();
            discoverLan();
            schedule(context);
            if (run != null) finishSync(server(), store, run);
            else pushClassificationInBackground();
            return status();
        }
    }

    JSONObject sync() throws Exception {
        SyncRun job = SyncRun.automatic(context, true);
        try {
            JSONObject result = sync(job);
            job.finish(result.optBoolean("pending") ? new IOException("部分内容待同步") : null);
            return result;
        } catch (Exception error) {
            job.finish(error);
            throw error;
        }
    }

    JSONObject sync(SyncRun run) throws Exception {
        synchronized (updates) {
            Server remote = server();
            boolean reconciled = prefs.getInt("catalogMergeVersion", 0) == CATALOG_MERGE_VERSION;
            JSONObject catalog = fetch(remote, reconciled ? prefs.getString("etag", "") : "", run);
            LibraryStore store = LibraryStore.get(context);
            if (catalog != null) {
                store.applyRemote(catalog, run, () -> {});
                prefs.edit().remove("firstSyncPending").putString("etag", catalog.optString("etag"))
                        .putInt("catalogMergeVersion", CATALOG_MERGE_VERSION).apply();
            }
            return finishSync(remote, store, run);
        }
    }

    private JSONObject finishSync(Server remote, LibraryStore store, SyncRun run) throws Exception {
        List<JSONObject> works = store.remoteWorks(remote.origin);
        if (run != null) {
            run.available(works.size(), store.remoteTrackCount(remote.origin));
            run.begin(Phase.CLASSIFY);
        }
        if (id(remote.origin)) refreshClassification(remote, remote.origin);
        prefs.edit().putLong("lastSync", System.currentTimeMillis()).apply();
        if (run != null) run.begin(Phase.OFFLINE);
        pruneOffline();
        ConnectivityManager connectivity = context.getSystemService(ConnectivityManager.class);
        boolean auto = connectivity != null && !connectivity.isActiveNetworkMetered();
        JSONObject subscriptions = subscriptions();
        int subtitleCount = 0, workCount = 0;
        IOException incomplete = null;
        int done = 0;
        if (run != null) run.phase(Phase.RECORDS, 0, works.size());
        for (JSONObject work : works) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            try {
                subtitleCount += subtitlesForLocalTracks(work);
                String series = seriesKey(work), remoteId = work.optString("remoteId");
                JSONArray seen = subscriptions.optJSONArray(series);
                if (auto && seen != null && !includes(seen,remoteId)) {
                    downloadWork(work.optString("id"));
                    seen.put(remoteId);
                    prefs.edit().putString("subscriptions", subscriptions.toString()).apply();
                    workCount++;
                }
            } catch (IOException unavailable) { incomplete = unavailable; }
            if (run != null) run.phase(Phase.RECORDS, ++done, works.size());
        }
        JSONObject result = LibraryStore.obj("subtitles", subtitleCount, "works", workCount,
                "lastSync", prefs.getLong("lastSync", 0), "route", lastRoute);
        if (incomplete != null && run != null && !run.getAutomaticCheck()) throw incomplete;
        if (incomplete != null) LibraryStore.put(result,"pending",true);
        return result;
    }

    void observeClassification(Runnable observer) { classification.observe(observer); }
    void removeClassificationObserver(Runnable observer) { classification.unobserve(observer); }

    void syncInBackground(Runnable done) {
        pushClassificationInBackground();
        synchronized (this) {
            if (!configured() || queued || SyncRun.active()) return;
            queued = true;
        }
        // Resume an interrupted initial import when the activity returns. Routine 45 s
        // conditional checks should not announce an unchanged catalog.
        SyncRun resume = done != null && prefs.getBoolean("firstSyncPending", false)
                ? SyncRun.start(context, null) : SyncRun.automatic(context, false);
        worker.execute(() -> {
            try {
                JSONObject result = sync(resume);
                if (resume != null) resume.finish(result.optBoolean("pending") ? new IOException("部分内容待同步") : null);
            } catch (Exception failure) {
                if (resume != null) resume.finish(failure);
            } finally {
                queued = false;
                if (done != null) done.run();
            }
        });
    }

    void invalidateCatalogue() { prefs.edit().remove("etag").apply(); }

    JSONObject toggleSeries(JSONObject work) throws Exception {
        synchronized (updates) {
            String series = seriesKey(work);
            if (work == null || work.optString("remoteSeries").isEmpty()) throw new IOException("此作品没有系列");
            JSONObject subscriptions = subscriptions();
            if (subscriptions.has(series)) {
                subscriptions.remove(series);
            } else {
                JSONArray current = new JSONArray();
                for (JSONObject candidate : LibraryStore.get(context).remoteWorks(work.optString("remoteOrigin"))) {
                    if (seriesKey(candidate).equals(series)) current.put(candidate.optString("remoteId"));
                }
                LibraryStore.put(subscriptions, series, current);
            }
            prefs.edit().putString("subscriptions",subscriptions.toString()).commit();
            return workStatus(work);
        }
    }

    private JSONObject subscriptions() {
        try { return new JSONObject(prefs.getString("subscriptions", "{}")); }
        catch (Exception malformed) { return new JSONObject(); }
    }

    private static String seriesKey(JSONObject work) {
        return work == null ? "" : work.optString("remoteOrigin") + "/" + work.optString("remoteSeries");
    }

    private static boolean includes(JSONArray values, String target) {
        for (int i = 0; i < values.length(); i++) if (target.equals(values.optString(i))) return true;
        return false;
    }

    void downloadWork(String projectId) throws Exception {
        downloadWork(projectId, null);
    }

    void downloadWork(String projectId, Consumer<JSONArray> progress) throws Exception {
        JSONObject work = LibraryStore.get(context).project(projectId);
        if (work == null || work.optString("remoteOrigin").isEmpty()) throw new IOException("找不到远程作品");
        JSONArray tracks = work.getJSONArray("tracks");
        Map<Uri, JSONArray> pending = new LinkedHashMap<>();
        Map<Uri, JSONObject> sources = new HashMap<>();
        for (int i = 0; i < tracks.length(); i++) {
            JSONObject track = tracks.getJSONObject(i);
            Uri audio = Uri.parse(track.getString("uri"));
            if (isRemote(audio) && cached(audio) == null) {
                pending.computeIfAbsent(audio, key -> new JSONArray()).put(track.getString("id"));
                sources.putIfAbsent(audio, track);
            }
        }
        for (Map.Entry<Uri, JSONArray> entry : pending.entrySet()) {
            materialize(entry.getKey(), work, sources.get(entry.getKey()));
            if (progress != null) progress.accept(entry.getValue());
        }
        subtitlesForLocalTracks(work);
    }

    private int subtitlesForLocalTracks(JSONObject work) throws Exception {
        int downloaded = 0;
        JSONArray tracks = work.getJSONArray("tracks");
        for (int i = 0; i < tracks.length(); i++) {
            JSONObject track = tracks.getJSONObject(i);
            JSONArray subtitles = track.getJSONArray("subtitles");
            if (subtitles.length() == 0) continue;
            Uri audio = Uri.parse(track.getString("uri"));
            if (isRemote(audio) && cached(audio) == null) continue;
            for (int j = 0; j < subtitles.length(); j++) {
                Uri uri = Uri.parse(subtitles.getJSONObject(j).getString("uri"));
                if (isRemote(uri) && cached(uri) == null) { materialize(uri, work, track); downloaded++; }
            }
        }
        return downloaded;
    }

    InputStream open(Uri uri) throws Exception {
        if (isRemote(uri)) return new FileInputStream(materialize(uri));
        return context.getContentResolver().openInputStream(uri);
    }

    private final Object[] fileLocks = new Object[16];
    { Arrays.setAll(fileLocks, i -> new Object()); }

    File materialize(Uri ref) throws Exception {
        return materialize(ref, null, null);
    }

    private File materialize(Uri ref, JSONObject work, JSONObject track) throws Exception {
        File target = destination(ref);
        synchronized (fileLock(target.getName())) {
            File ready = cached(ref);
            if (ready != null) return ready;
            if (!cache.isDirectory() && !cache.mkdirs() && !cache.isDirectory()) throw new IOException("无法创建离线目录");
            File partial = new File(target.getPath() + ".partial");
            long length = size(ref);
            long offset = partial.length();
            if (offset == length && work != null) {
                return publishDownload(target, partial, length, ref, work, track);
            }
            if (offset >= length) {
                Files.deleteIfExists(partial.toPath());
                offset = 0;
            }
            if (cache.getUsableSpace() < length - offset + 16L * 1024 * 1024) {
                throw new IOException("手机空间不足，无法完成下载");
            }
            HttpURLConnection conn = openStream(ref, "GET", offset > 0 ? "bytes=" + offset + "-" : null);
            try {
                int response = fileResponse(conn);
                if (response == 200) offset = 0;
                else if (response != 206 || !("bytes " + offset + "-" + (length - 1) + "/" + length)
                        .equals(conn.getHeaderField("Content-Range"))) throw new FileRequestException("电脑端文件已变更，请同步资料库");
                try (InputStream from = conn.getInputStream(); OutputStream to = new FileOutputStream(partial, offset > 0)) {
                    byte[] bytes = new byte[64 * 1024];
                    long written = offset;
                    for (int count; (count = from.read(bytes)) >= 0; ) {
                        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                        if (written + count > length) throw new IOException("下载文件大小不符");
                        to.write(bytes, 0, count);
                        written += count;
                    }
                    if (written != length) throw new IOException("下载中断，下次会接着下载");
                }
                if (work != null) return publishDownload(target, partial, length, ref, work, track);
                // On-demand cover art and other internal reads are still private cache entries.
                Files.move(partial.toPath(), target.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                return target;
            } finally { conn.disconnect(); }
        }
    }

    private File publishDownload(File target, File partial, long length, Uri ref, JSONObject work,
                                 JSONObject track) throws IOException {
        LibraryStore store = LibraryStore.get(context);
        String id = work.optString("id");
        String directory;
        synchronized (store) {
            JSONObject current = store.project(id);
            if (current == null) throw new IOException("作品已移除");
            directory = OfflineMusic.directory(current, store.isHidden(id));
        }
        File published = music.publish(target.getName(), partial, length, directory,
                OfflineMusic.filename(track, ref.getLastPathSegment()));
        partial.delete();
        return published;
    }

    /* ---------- offline files ---------- */

    private void queueMigration() {
        if (!migrationQueued.compareAndSet(false, true)) return;
        worker.execute(() -> {
            migrationQueued.set(false);
            migrateOffline();
        });
    }

    private record Export(long size, String directory, String filename, boolean hidden) {}

    // Snapshot metadata under the library lock, never copy media while holding it.
    void migrateOffline() {
        Set<String> candidates = new HashSet<>(music.keys());
        String[] legacy = cache.list();
        if (legacy != null) Collections.addAll(candidates, legacy);
        if (candidates.isEmpty()) return;
        LibraryStore store = LibraryStore.get(context);
        Map<String, Export> exports = new LinkedHashMap<>();
        synchronized (store) {
            JSONArray works = store.projects();
            for (int i = 0; works != null && i < works.length(); ++i) {
                JSONObject work = works.optJSONObject(i);
                JSONArray tracks = work == null ? null : work.optJSONArray("tracks");
                if (tracks == null || work.optString("remoteOrigin").isEmpty()) continue;
                boolean hidden = store.isHidden(work.optString("id"));
                String directory = OfflineMusic.directory(work, hidden);
                for (int j = 0; j < tracks.length(); ++j) {
                    JSONObject track = tracks.optJSONObject(j);
                    if (track == null) continue;
                    planExport(candidates, exports, track, track, directory, hidden);
                    JSONArray subs = track.optJSONArray("subtitles");
                    for (int n = 0; subs != null && n < subs.length(); ++n) {
                        planExport(candidates, exports, track, subs.optJSONObject(n), directory, hidden);
                    }
                }
            }
        }
        exports.forEach((key, item) -> {
            synchronized (fileLock(key)) {
                try {
                    File source = new File(cache, key);
                    File current = music.file(key);
                    if (current != null && current.length() == item.size) {
                        if (current.getParentFile().equals(music.folder(item.directory))) {
                            if (item.hidden) music.ensureHidden(item.directory);
                            if (source.length() == item.size) source.delete();
                            return;
                        }
                        source = current;
                    }
                    if (source.length() != item.size) return;
                    music.publish(key, source, item.size, item.directory, item.filename);
                    if (source != current) source.delete();
                } catch (IOException | RuntimeException failure) {
                    // Keep the old source usable and retry on next launch or library change.
                    Log.w("MimiRemote", "Offline migration deferred: " + failure.getClass().getSimpleName());
                }
            }
        });
    }

    private void planExport(Set<String> candidates, Map<String, Export> exports, JSONObject track,
                            JSONObject file, String directory, boolean hidden) {
        if (file == null || !file.optString("uri").startsWith(SCHEME + "://")) return;
        try {
            Uri uri = Uri.parse(file.optString("uri"));
            String key = destination(uri).getName();
            if (!candidates.contains(key)) return;
            Export prior = exports.get(key);
            if (prior != null && (prior.hidden || !hidden)) return;
            exports.put(key, new Export(size(uri), directory,
                    OfflineMusic.filename(track, uri.getLastPathSegment()), hidden));
        } catch (IOException ignored) { /* Leave malformed references untouched. */ }
    }

    private Object fileLock(String key) {
        return fileLocks[key.hashCode() & (fileLocks.length - 1)];
    }

    /** Offline file name -> id of a library work that still references it (tracks, subtitles, covers). */
    private Map<String, String> offlineIndex() {
        Map<String, String> index = new HashMap<>();
        LibraryStore store = LibraryStore.get(context);
        synchronized (store) {
            JSONArray list = store.projects();
            for (int i = 0; list != null && i < list.length(); i++) {
                JSONObject work = list.optJSONObject(i);
                if (work != null) collectRemote(work, work.optString("id"), index);
            }
        }
        return index;
    }

    private void collectRemote(Object value, String projectId, Map<String, String> index) {
        if (value instanceof JSONObject) {
            JSONObject object = (JSONObject) value;
            for (Iterator<String> keys = object.keys(); keys.hasNext();) collectRemote(object.opt(keys.next()), projectId, index);
        } else if (value instanceof JSONArray) {
            JSONArray array = (JSONArray) value;
            for (int i = 0; i < array.length(); i++) collectRemote(array.opt(i), projectId, index);
        } else if (value instanceof String && ((String) value).startsWith(SCHEME + "://")) {
            try { index.putIfAbsent(destination(Uri.parse((String) value)).getName(), projectId); }
            catch (IOException ignored) {}
        }
    }

    private static String targetName(File file) {
        String name = file.getName();
        return name.endsWith(".partial") ? name.substring(0, name.length() - ".partial".length()) : name;
    }

    private Set<String> storedKeys() {
        Set<String> keys = new HashSet<>(music.keys());
        File[] files = cache.listFiles();
        if (files != null) for (File file : files) if (file.isFile()) keys.add(targetName(file));
        return keys;
    }

    private boolean deleteOfflineFile(String key) {
        synchronized (fileLock(key)) {
            boolean removed = music.delete(key);
            if (new File(cache, key).delete()) removed = true;
            if (new File(cache, key + ".partial").delete()) removed = true;
            return removed;
        }
    }

    /**
     * Deletes offline files no library entry references any more: older versions of files that changed on the
     * computer and works removed from the library. Files of every work in either space are kept while referenced.
     */
    int pruneOffline() {
        Set<String> keys = storedKeys();
        if (keys.isEmpty()) return 0;
        Map<String, String> index = offlineIndex();
        // An empty or unreadable library must never wipe the downloads.
        if (index.isEmpty()) return 0;
        int removed = 0;
        for (String key : keys) {
            if (!index.containsKey(key) && deleteOfflineFile(key)) removed++;
        }
        if (removed > 0) Log.i("MimiRemote", "Pruned " + removed + " stale offline files");
        return removed;
    }

    /** Bytes and works downloaded for one space; the other space's downloads are never counted or shown. */
    JSONObject offlineUsage(boolean hidden) {
        pruneOffline();
        Map<String, String> index = offlineIndex();
        LibraryStore store = LibraryStore.get(context);
        long bytes = 0;
        Set<String> works = new HashSet<>();
        for (String key : storedKeys()) {
            String projectId = index.get(key);
            if (projectId == null || store.isHidden(projectId) != hidden) continue;
            File published = music.file(key);
            long amount = new File(cache, key).length() + new File(cache, key + ".partial").length()
                    + (published == null ? 0 : published.length());
            if (amount == 0) continue;
            bytes += amount;
            works.add(projectId);
        }
        return LibraryStore.obj("bytes", bytes, "works", works.size());
    }

    /** Deletes every offline file of one space. */
    JSONObject clearOffline(boolean hidden) {
        Map<String, String> index = offlineIndex();
        LibraryStore store = LibraryStore.get(context);
        for (String key : storedKeys()) {
            String projectId = index.get(key);
            if (projectId != null && store.isHidden(projectId) == hidden) deleteOfflineFile(key);
        }
        return offlineUsage(hidden);
    }

    /** Deletes the offline files of one work (all versions); playback falls back to streaming. */
    JSONObject deleteOffline(JSONObject work) throws Exception {
        Map<String, String> index = offlineIndex();
        String projectId = work.optString("id");
        for (String key : storedKeys()) {
            if (projectId.equals(index.get(key))) {
                deleteOfflineFile(key);
                if (music.file(key) != null) throw new IOException("无法删除离线文件");
            }
        }
        return workStatus(work);
    }

    static void schedule(Context context) {
        JobScheduler jobs = context.getSystemService(JobScheduler.class);
        if (jobs != null && jobs.getPendingJob(JOB_ID) == null) {
            jobs.schedule(new JobInfo.Builder(JOB_ID, new ComponentName(context, RemoteSyncService.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(15 * 60 * 1000L).setPersisted(true).build());
        }
    }

    private void scheduleClassification() {
        JobScheduler jobs = context.getSystemService(JobScheduler.class);
        if (jobs != null && jobs.getPendingJob(CLASSIFICATION_JOB_ID) == null) {
            jobs.schedule(new JobInfo.Builder(CLASSIFICATION_JOB_ID, new ComponentName(context, RemoteSyncService.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setBackoffCriteria(15_000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                    .setPersisted(true).build());
        }
    }
}
