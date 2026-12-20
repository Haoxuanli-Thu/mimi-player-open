package app.mimi.player;

import android.net.Uri;
import android.util.LruCache;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Loopback endpoint for media tools and the alternate LibVLC input. */
final class RemoteStream {
    private static final String LOOPBACK_HOST = "127.0.0.1";
    private static final Pattern CONTENT_RANGE = Pattern.compile("bytes (\\d+)-(\\d+)/(\\d+)");
    private static final Pattern REQUEST_RANGE = Pattern.compile("bytes=(\\d*)-(\\d*)");
    static final String INTERRUPTED = "电脑端媒体读取中断，请重试";
    private final RemoteLibrary library;
    private final LruCache<String,Uri> routes = new LruCache<>(1024);
    private final LruCache<String,Playback> playbackRoutes = new LruCache<>(16);
    private final String secret = UUID.randomUUID().toString();
    private ServerSocket listener;
    private long routeNumber;

    RemoteStream(RemoteLibrary library) { this.library = library; }

    synchronized Uri register(Uri ref) throws IOException {
        String key = newKey();
        routes.put(key, ref);
        return uri(key);
    }

    synchronized Playback register(RemotePlaybackBuffer buffer) throws IOException {
        String key = newKey();
        Playback playback = new Playback(key, uri(key), buffer);
        playbackRoutes.put(key, playback);
        return playback;
    }

    private String newKey() throws IOException {
        if (listener == null) {
            listener = new ServerSocket(0, 16, InetAddress.getByName(LOOPBACK_HOST));
            Thread accept = new Thread(this::accept, "mimi-remote-stream");
            accept.setDaemon(true);
            accept.start();
        }
        return LibraryStore.id(secret + ":" + ++routeNumber);
    }

    private Uri uri(String key) {
        return Uri.parse("http://" + LOOPBACK_HOST + ":" + listener.getLocalPort() + "/" + key);
    }

    final class Playback implements Closeable {
        final Uri uri;
        private final String key;
        private final RemotePlaybackBuffer buffer;
        private final Set<Socket> clients = new HashSet<>();
        private boolean closed;

        Playback(String key, Uri uri, RemotePlaybackBuffer buffer) {
            this.key = key;
            this.uri = uri;
            this.buffer = buffer;
        }

        @Override public synchronized void close() {
            closed = true;
            playbackRoutes.remove(key);
            for (Socket socket : clients) try { socket.close(); } catch (IOException ignored) {}
            clients.clear();
        }

        void send(Socket socket, OutputStream output, boolean head, String range) throws IOException {
            synchronized (this) {
                if (closed) return;
                clients.add(socket);
            }
            try {
                long size = buffer.size();
                long start = 0, end = size - 1;
                if (range != null) {
                    Matcher parts = REQUEST_RANGE.matcher(range);
                    if (parts.matches()) {
                        try {
                            if (parts.group(1).isEmpty()) {
                                start = Math.max(0, size - Long.parseLong(parts.group(2)));
                            } else {
                                start = Long.parseLong(parts.group(1));
                                if (!parts.group(2).isEmpty()) end = Math.min(end, Long.parseLong(parts.group(2)));
                            }
                        } catch (NumberFormatException invalid) { start = size; }
                    } else start = size;
                }
                if (start > end) {
                    headers(output, 416, "Range Not Satisfiable", "Content-Range: bytes */" + size + "\r\nContent-Length: 0\r\n");
                    return;
                }
                byte[] data = new byte[64 * 1024];
                int count = 0;
                if (!head) {
                    try { count = buffer.read(start, data, 0, (int) Math.min(data.length, end - start + 1)); }
                    catch (IOException unavailable) {
                        headers(output, 502, "Bad Gateway", "Content-Length: 0\r\n");
                        return;
                    }
                }
                String extra = "Accept-Ranges: bytes\r\nContent-Length: " + (end - start + 1) + "\r\n";
                if (range != null) extra += "Content-Range: bytes " + start + "-" + end + "/" + size + "\r\n";
                headers(output, range == null ? 200 : 206, range == null ? "OK" : "Partial Content", extra);
                for (long offset = start; !head && count > 0;) {
                    output.write(data, 0, count);
                    offset += count;
                    if (offset > end) break;
                    count = buffer.read(offset, data, 0, (int) Math.min(data.length, end - offset + 1));
                }
            } finally {
                synchronized (this) { clients.remove(socket); }
            }
        }
    }

    private void accept() {
        ExecutorService clients = new ThreadPoolExecutor(0,12,30,TimeUnit.SECONDS,new SynchronousQueue<>());
        while (!listener.isClosed()) {
            try {
                Socket socket = listener.accept();
                try { clients.execute(() -> handle(socket)); }
                catch (RejectedExecutionException busy) { socket.close(); }
            } catch (IOException stopped) { break; }
        }
        clients.shutdown();
    }

    private static String line(InputStream input) throws IOException {
        ByteArrayOutputStream row = new ByteArrayOutputStream();
        for (int i=0;i<4096;i++) {
            int b = input.read();
            if (b == -1 || b == '\n') return new String(row.toByteArray(),StandardCharsets.US_ASCII);
            if (b != '\r') row.write(b);
        }
        throw new IOException("Invalid HTTP request");
    }

    private static void headers(OutputStream output,int status,String reason,String extra) throws IOException {
        output.write(("HTTP/1.1 "+status+" "+reason+"\r\nConnection: close\r\n"+extra+"\r\n")
                .getBytes(StandardCharsets.US_ASCII));
        output.flush();
    }

    private static long responseStart(HttpURLConnection conn, int status, long size)
            throws RemoteLibrary.FileRequestException {
        long length = conn.getContentLengthLong();
        if (status == 200 && length == size) return 0;
        if (status == 206) {
            String contentRange = conn.getHeaderField("Content-Range");
            Matcher range = CONTENT_RANGE.matcher(contentRange == null ? "" : contentRange);
            if (range.matches()) {
                try {
                    long start = Long.parseLong(range.group(1)), end = Long.parseLong(range.group(2));
                    if (Long.parseLong(range.group(3)) == size && start <= end && end < size
                            && length == end - start + 1) return start;
                } catch (NumberFormatException ignored) {}
            }
        }
        throw new RemoteLibrary.FileRequestException("电脑端媒体长度已变更，请同步资料库");
    }

    private void transfer(Uri ref, HttpURLConnection first, OutputStream response, long start, long end, long size)
            throws IOException {
        byte[] buffer = new byte[64 * 1024];
        HttpURLConnection upstream = first;
        long offset = start;
        try {
            for (int attempt = 0; offset <= end; attempt++) {
                if (attempt != 0) {
                    upstream.disconnect();
                    upstream = library.openStream(ref, "GET", "bytes=" + offset + "-" + end);
                    int status = library.fileResponse(upstream);
                    if (status != 206 || responseStart(upstream, status, size) != offset
                            || upstream.getContentLengthLong() != end - offset + 1) {
                        throw new RemoteLibrary.FileRequestException(INTERRUPTED);
                    }
                }
                InputStream input;
                try { input = upstream.getInputStream(); }
                catch (IOException interrupted) {
                    if (attempt != 0) throw new RemoteLibrary.FileRequestException(INTERRUPTED, interrupted);
                    continue;
                }
                try {
                    while (offset <= end) {
                        int count;
                        try {
                            count = input.read(buffer, 0, (int) Math.min(buffer.length, end - offset + 1));
                            if (count < 0) throw new EOFException("Incomplete remote media response");
                        } catch (IOException interrupted) {
                            if (attempt != 0) throw new RemoteLibrary.FileRequestException(INTERRUPTED, interrupted);
                            break;
                        }
                        // A seek or pause can close the local socket. Do not classify that as an upstream failure.
                        response.write(buffer, 0, count);
                        offset += count;
                    }
                } finally {
                    try { input.close(); } catch (IOException ignored) {}
                }
            }
        } finally {
            if (upstream != first) upstream.disconnect();
        }
    }

    private void handle(Socket socket) {
        try (Socket client=socket) {
            client.setSoTimeout(5000);
            InputStream request=new BufferedInputStream(client.getInputStream());
            OutputStream response=client.getOutputStream();
            String[] method=line(request).split(" ",3);
            String path = method.length >= 2 ? method[1] : "";
            if (!("GET".equals(method[0]) || "HEAD".equals(method[0])) || !path.matches("/[0-9a-f]{24}")) {
                headers(response,404,"Not Found","Content-Length: 0\r\n");
                return;
            }
            String key = path.substring(1);
            Uri ref = routes.get(key);
            Playback playback = playbackRoutes.get(key);
            if (ref == null && playback == null) { headers(response,404,"Not Found","Content-Length: 0\r\n"); return; }
            String range = null;
            for (int n=0;n<32;n++) {
                String row=line(request);
                if (row.isEmpty()) break;
                if (row.regionMatches(true,0,"Range:",0,6)) range=row.substring(6).trim();
                if (n==31) throw new IOException("Invalid HTTP headers");
            }
            if (playback != null) {
                playback.send(client, response, "HEAD".equals(method[0]), range);
                return;
            }
            HttpURLConnection upstream = null;
            boolean responded = false;
            try {
                upstream = library.openStream(ref, method[0], range);
                int status=library.fileResponse(upstream);
                long size = RemoteLibrary.size(ref);
                long start = status == 416 ? 0 : responseStart(upstream, status, size);
                StringBuilder forwarded = new StringBuilder("Accept-Ranges: bytes\r\n");
                for (String name : new String[]{"Content-Length","Content-Range","Content-Type"}) {
                    String value=upstream.getHeaderField(name);
                    if (value != null && value.indexOf('\r')<0 && value.indexOf('\n')<0) {
                        forwarded.append(name).append(": ").append(value).append("\r\n");
                    }
                }
                responded = true;
                headers(response,status,status==206?"Partial Content":status==416?"Range Not Satisfiable":"OK",
                        forwarded.toString());
                if (status == 416 || "HEAD".equals(method[0])) return;
                transfer(ref, upstream, response, start, start + upstream.getContentLengthLong() - 1, size);
            } catch (RemoteLibrary.FileRequestException unavailable) {
                if (!responded) headers(response,502,"Bad Gateway","Content-Length: 0\r\n");
            } finally {
                if (upstream != null) upstream.disconnect();
            }
        } catch (Exception disconnected) {
            // A seek or network change may close one range request while the next one starts.
        }
    }
}
