package app.mimi.player;

import android.content.Context;
import android.net.Uri;
import android.util.AtomicFile;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Function;
import org.json.JSONArray;
import org.json.JSONObject;

/** Installs only files named by the app's bundled ambient catalog. */
final class BundledAmbient {
    private static final String MANIFEST = "ambient/library.json";

    static String manifest(Context context) throws IOException {
        try (InputStream input = context.getAssets().open(MANIFEST)) {
            return new String(LibraryStore.readBytes(input, 256 * 1024), StandardCharsets.UTF_8);
        }
    }

    static JSONArray albums(Context context, String manifest, String revision, Function<byte[], String> cover)
            throws Exception {
        JSONArray entries = new JSONObject(manifest).getJSONArray("albums");
        JSONArray result = new JSONArray();
        File directory = new File(context.getFilesDir(), "ambient");
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("无法创建环境音目录");
        Set<String> albumIds = new HashSet<>();
        for (int i = 0; i < entries.length(); i++) {
            JSONObject album = entries.getJSONObject(i);
            String id = album.getString("id");
            if (!id.matches("mimi-ambient/[a-z0-9_-]+") || !albumIds.add(id)) throw new IOException("环境音标识无效");
            String image = assetPath(album.getString("cover"));
            String artwork;
            try (InputStream input = context.getAssets().open(image)) {
                artwork = cover.apply(LibraryStore.readBytes(input, 4 * 1024 * 1024));
            }
            JSONArray tracks = tracks(context, directory, album.getJSONArray("tracks"), revision);
            result.put(LibraryStore.obj("id", id, "kind", "ambient", "name", album.getString("name"),
                    "artist", "MIMI", "importMode", "bundled-ambient", "cover", artwork,
                    "coverVersion", revision, "tracks", tracks));
        }
        return result;
    }

    private static JSONArray tracks(Context context, File directory, JSONArray entries, String revision)
            throws Exception {
        JSONArray result = new JSONArray();
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < entries.length(); i++) {
            JSONObject track = entries.getJSONObject(i);
            String id = track.getString("id");
            String asset = assetPath(track.getString("uri"));
            String format = MediaFormats.extension(asset);
            if (!id.matches("[a-z0-9_-]+") || !ids.add(id) || !MediaFormats.audio(asset) || MediaFormats.container(format)) {
                throw new IOException("环境音曲目无效");
            }
            long size = track.getLong("size");
            long duration = track.getLong("duration");
            if (size <= 0 || duration <= 0) throw new IOException("环境音长度无效");
            File file = new File(directory, LibraryStore.id(revision + ":" + asset) + "." + format);
            copyAsset(context, asset, file, size);
            result.put(LibraryStore.obj("id", id, "title", track.getString("title"), "uri", Uri.fromFile(file).toString(),
                    "format", format, "relative", asset.substring("ambient/".length()), "duration", duration, "size", size,
                    "subtitles", new JSONArray(), "delay", 0));
        }
        if (result.length() == 0) throw new IOException("环境音专辑为空");
        return result;
    }

    private static String assetPath(String value) throws IOException {
        if (!value.matches("ambient/[a-zA-Z0-9][a-zA-Z0-9_-]*\\.[a-zA-Z0-9]+")) {
            throw new IOException("环境音文件路径无效");
        }
        return value;
    }

    private static void copyAsset(Context context, String name, File destination, long expectedLength)
            throws IOException {
        if (destination.length() == expectedLength) return;
        AtomicFile output = new AtomicFile(destination);
        try (InputStream input = context.getAssets().open(name)) {
            FileOutputStream stream = output.startWrite();
            try {
                byte[] buffer = new byte[8192];
                int count;
                long length = 0;
                while ((count = input.read(buffer)) != -1) {
                    length += count;
                    if (length > expectedLength) throw new IOException("环境音文件长度不匹配");
                    stream.write(buffer, 0, count);
                }
                if (length != expectedLength) throw new IOException("环境音文件长度不匹配");
                output.finishWrite(stream);
            } catch (IOException | RuntimeException failure) {
                output.failWrite(stream);
                throw failure;
            }
        }
    }

    private BundledAmbient() {}
}
