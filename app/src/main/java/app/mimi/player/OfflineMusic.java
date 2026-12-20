package app.mimi.player;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.MediaStore.MediaColumns;
import android.webkit.MimeTypeMap;

import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.Normalizer;
import java.util.Set;

/** Maps the immutable remote file/version key to an app-owned row on the primary volume. */
final class OfflineMusic {
    private static final String ROOT = "Music/MIMI/";
    private static final String HIDDEN = ROOT + ".隐藏/";
    private static final Uri FILES = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
    private static final String[] COLUMNS = { MediaColumns._ID, MediaColumns.RELATIVE_PATH, MediaColumns.DISPLAY_NAME };

    private final ContentResolver resolver;
    private final SharedPreferences index;
    private final File volume;

    OfflineMusic(Context context) {
        resolver = context.getContentResolver();
        index = context.getSharedPreferences("offline-music", Context.MODE_PRIVATE);
        volume = Environment.getExternalStorageDirectory();
    }

    static String component(String text, String fallback) {
        String clean = Normalizer.normalize(text, Normalizer.Form.NFC)
                .replaceAll("[\\p{Cc}\\\\/:*?\"<>|\\u202a-\\u202e\\u2066-\\u2069]+", "_")
                .replaceAll("^[.\\s]+|[.\\s]+$", "");
        // Leave space for the extension, provider collision suffix and pending prefix.
        int end = 0, bytes = 0;
        while (end < clean.length()) {
            int next = clean.offsetByCodePoints(end, 1);
            bytes += clean.substring(end, next).getBytes(StandardCharsets.UTF_8).length;
            if (bytes > 180) break;
            end = next;
        }
        clean = clean.substring(0, end).replaceFirst("[.\\s]+$", "");
        return clean.isEmpty() ? fallback : clean;
    }

    static String directory(JSONObject work, boolean hidden) {
        String title = work.optString("title");
        if (title.isBlank()) title = work.optString("name");
        return (hidden ? HIDDEN : ROOT) + component(title, "未命名作品");
    }

    static String filename(JSONObject track, String extension) {
        String title = track.optString("displayTitle");
        if (title.isBlank()) title = track.optString("title");
        if (title.isBlank()) title = track.optString("name");
        String stem = component(title.replaceFirst("(?i)\\." + extension + "$", ""), "未命名曲目");
        return stem + "." + extension;
    }

    static File prepareHidden(File volume, String directory) throws IOException {
        File parent = new File(volume, HIDDEN);
        Files.createDirectories(parent.toPath());
        File marker = new File(parent, ".nomedia");
        if (!marker.exists()) {
            try {
                marker.createNewFile();
            } catch (IOException denied) {
                // API 36 can reject non-audio files in Music via scoped FUSE. Android's
                // scanner checks marker existence, and .隐藏 independently excludes its tree.
                if (!marker.mkdir() && !marker.exists()) throw denied;
            }
            if (!marker.exists()) throw new IOException("无法保护隐藏目录");
        }
        return Files.createDirectories(new File(volume, directory).toPath()).toFile();
    }

    record Row(long id, String path) {
        Uri uri() { return ContentUris.withAppendedId(FILES, id); }
        String encode() { return id + "\n" + path; }
    }

    private Row row(String key) {
        String value = index.getString(key, "");
        int split = value.indexOf('\n');
        if (split < 1) return null;
        return new Row(Long.parseLong(value.substring(0, split)), value.substring(split + 1));
    }

    Set<String> keys() { return index.getAll().keySet(); }

    File folder(String directory) { return new File(volume, directory); }
    void ensureHidden(String directory) throws IOException { prepareHidden(volume, directory); }

    File file(String key) {
        Row entry = row(key);
        return entry == null ? null : new File(volume, entry.path);
    }

    private Row query(Uri uri, String where, String[] args) throws IOException {
        try (Cursor c = resolver.query(uri, COLUMNS, where, args, null)) {
            if (c == null) throw new IOException("无法读取离线索引");
            if (!c.moveToFirst()) return null;
            return new Row(c.getLong(0), c.getString(1) + c.getString(2));
        }
    }

    private void remove(Row entry) throws IOException {
        // Never delete another app's file, or follow a file the user moved out of MIMI.
        int slash = entry.path.lastIndexOf('/');
        String[] args = { entry.path.substring(0, slash + 1), entry.path.substring(slash + 1) };
        if (entry.equals(query(entry.uri(), null, null))
                && resolver.delete(entry.uri(), "relative_path=? AND _display_name=?", args) != 1) {
            throw new IOException("无法删除离线文件");
        }
    }

    boolean delete(String key) {
        Row entry = row(key);
        if (entry == null) return false;
        try {
            remove(entry);
            return index.edit().remove(key).commit();
        } catch (IOException | RuntimeException failed) {
            return false;
        }
    }

    private Uri create(String directory, String name) throws IOException {
        if (directory.startsWith(HIDDEN)) {
            // MediaProvider rewrites dot-prefixed RELATIVE_PATH components on ordinary
            // inserts. Its scoped FUSE create preserves them and registers a Files row.
            File folder = prepareHidden(volume, directory);
            int dot = name.lastIndexOf('.');
            for (int i = 0; i < 1000; ++i) {
                String candidate = i == 0 ? name : name.substring(0, dot) + " (" + i + ")" + name.substring(dot);
                File file = new File(folder, candidate);
                if (!file.createNewFile()) continue;
                try {
                    Row created = query(FILES, "relative_path=? AND _display_name=?",
                            new String[]{directory + "/", candidate});
                    if (created == null) throw new IOException("无法登记隐藏文件");
                    return created.uri();
                } catch (IOException | RuntimeException failure) {
                    file.delete();
                    throw failure;
                }
            }
            throw new IOException("同名文件过多");
        }

        String ext = name.substring(name.lastIndexOf('.') + 1);
        String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        boolean audio = LibraryStore.isAudio(name);
        if (audio && (mime == null || !mime.startsWith("audio/"))) mime = "audio/" + ext;
        ContentValues values = new ContentValues();
        values.put(MediaColumns.DISPLAY_NAME, name);
        values.put(MediaColumns.RELATIVE_PATH, directory + "/");
        values.put(MediaColumns.MIME_TYPE, mime);
        values.put(MediaColumns.IS_PENDING, 1);
        Uri uri = resolver.insert(audio ? MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                : FILES, values);
        if (uri == null) throw new IOException("无法创建离线文件");
        return uri;
    }

    /** Caller serializes publication and deletion for this remote key. */
    File publish(String key, File source, long expected, String directory, String name) throws IOException {
        Row old = row(key);
        if (source.length() != expected || expected <= 0) throw new IOException("离线文件大小不符");
        Uri uri = create(directory, name);
        boolean committed = false;
        try {
            try (OutputStream output = resolver.openOutputStream(uri, "w")) {
                if (output == null || Files.copy(source.toPath(), output) != expected) {
                    throw new IOException("离线文件写入不完整");
                }
            }
            if (!directory.startsWith(HIDDEN)) {
                ContentValues done = new ContentValues();
                done.put(MediaColumns.IS_PENDING, 0);
                if (resolver.update(uri, done, null, null) != 1) throw new IOException("无法发布离线文件");
            }
            Row next = query(uri, null, null);
            if (next == null || !next.path.startsWith(directory + "/")) throw new IOException("离线目录不符");
            File target = new File(volume, next.path);
            if (target.length() != expected || !target.canRead()) throw new IOException("离线文件校验失败");
            if (!index.edit().putString(key, next.encode()).commit()) {
                index.edit().putString(key, old == null ? null : old.encode()).apply();
                throw new IOException("无法保存离线索引");
            }
            committed = true;
            if (old != null && old.id != next.id) remove(old);
            return target;
        } finally {
            if (!committed) resolver.delete(uri, null, null);
        }
    }
}
