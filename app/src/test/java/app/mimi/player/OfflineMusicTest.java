package app.mimi.player;

import android.content.ContentProvider;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore.MediaColumns;

import androidx.test.core.app.ApplicationProvider;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.FileNotFoundException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static app.mimi.player.LibraryStore.obj;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class OfflineMusicTest {
    @Test public void namesAreBoundedComponentsAndKeepOneExtension() {
        assertEquals("Music/MIMI/星_空", OfflineMusic.directory(obj("name", " ..星/空. "), false));
        assertEquals("Music/MIMI/.隐藏/未命名作品", OfflineMusic.directory(obj("name", ".."), true));
        assertEquals("雨_夜.mp3", OfflineMusic.filename(obj("title", "雨\\:*?\"<>|\n夜.MP3"), "mp3"));
        String longName = OfflineMusic.component("🎵".repeat(100), "x");
        assertEquals(180, longName.getBytes(StandardCharsets.UTF_8).length);
        assertEquals("🎵".repeat(45), longName);
    }

    @Test public void hiddenMarkerIsRestoredBeforeCreatingWorkFiles() throws Exception {
        File volume = Environment.getExternalStorageDirectory();
        File work = OfflineMusic.prepareHidden(volume, "Music/MIMI/.隐藏/风");
        File marker = new File(work.getParentFile(), ".nomedia");
        assertTrue(marker.isFile());
        assertTrue(marker.delete());
        OfflineMusic.prepareHidden(volume, "Music/MIMI/.隐藏/雨");
        assertTrue(marker.isFile());
        assertFalse(new File(volume, "Music/MIMI/.nomedia").exists());
    }

    @Test public void migrationKeepsRemoteIdentityAndRetriesFailedWrites() throws Exception {
        MediaRows rows = Robolectric.setupContentProvider(MediaRows.class, "media");
        Context context = ApplicationProvider.getApplicationContext();
        LibraryStore store = LibraryStore.get(context);
        String origin = "a".repeat(24);
        String version = "b".repeat(24);
        String fileId = "c".repeat(24);
        Uri ref = RemoteLibrary.ref(origin, obj("id", fileId, "version", version, "format", "mp3", "size", 4));
        String key = origin + "-" + fileId + "-" + version + ".mp3";
        File old = new File(context.getFilesDir(), "remote-media/" + key);
        Files.createDirectories(old.getParentFile().toPath());
        Files.write(old.toPath(), new byte[]{1, 2, 3, 4});
        File part = new File(old + ".partial");
        Files.write(part.toPath(), new byte[]{5});
        JSONObject work = obj("id", "album", "kind", "ost", "name", "夜雨", "remoteOrigin", origin,
                "tracks", new JSONArray()
                        .put(obj("id", "1", "title", "风声", "uri", ref.toString()))
                        .put(obj("id", "2", "title", "雨声", "uri", ref.toString())));
        store.appendProjects(new JSONArray().put(work));
        rows.fail = true;
        RemoteLibrary remote = RemoteLibrary.get(context);
        remote.worker.submit(() -> {}).get(10, TimeUnit.SECONDS);
        assertTrue(old.isFile());
        assertEquals(old, remote.cached(ref));
        assertTrue(rows.files.isEmpty());

        rows.fail = false;
        remote.migrateOffline();
        remote.migrateOffline();
        File target = new File(Environment.getExternalStorageDirectory(), "Music/MIMI/夜雨/风声.mp3");
        assertEquals(target, RemoteLibrary.cachedOnDevice(context, ref));
        assertArrayEquals(new byte[]{1, 2, 3, 4}, Files.readAllBytes(target.toPath()));
        assertEquals(Uri.fromFile(target), remote.playable(ref));
        assertEquals(2, remote.workStatus(work).getInt("offline"));
        assertFalse(old.exists());
        assertTrue(part.exists());
        assertEquals(1, rows.files.size());
        assertEquals(5, remote.offlineUsage(false).getLong("bytes"));
        assertEquals(0, remote.offlineUsage(true).getLong("bytes"));

        store.setHidden("album", true);
        remote.worker.submit(() -> {}).get(10, TimeUnit.SECONDS);
        File hidden = new File(Environment.getExternalStorageDirectory(), "Music/MIMI/.隐藏/夜雨/风声.mp3");
        assertEquals(hidden, remote.cached(ref));
        assertTrue(new File(hidden.getParentFile().getParentFile(), ".nomedia").isFile());
        assertFalse(target.exists());
        assertEquals(0, remote.deleteOffline(work).getInt("offline"));
        assertNull(remote.cached(ref));
        assertFalse(hidden.exists());
        assertFalse(part.exists());

        // A completed staging file survives a provider failure. Both manual and series
        // downloads retry publication without making a second HTTP request.
        work.getJSONArray("tracks").getJSONObject(0).put("subtitles", new JSONArray());
        work.getJSONArray("tracks").getJSONObject(1).put("subtitles", new JSONArray());
        Files.write(part.toPath(), new byte[]{1, 2, 3, 4});
        Files.write(hidden.toPath(), new byte[]{9, 9, 9, 9}); // unrelated file with the desired name
        remote.downloadWork("album");
        assertEquals(new File(hidden.getParentFile(), "风声 (1).mp3"), remote.cached(ref));
        assertFalse(part.exists());
        assertEquals(4, remote.offlineUsage(true).getLong("bytes"));
        assertEquals(0, remote.clearOffline(true).getLong("bytes"));
        assertArrayEquals(new byte[]{9, 9, 9, 9}, Files.readAllBytes(hidden.toPath()));
        assertNull(remote.cached(ref));
    }

    /** Models provider-assigned IDs, scoped file creation and failed pending publication. */
    public static class MediaRows extends ContentProvider {
        final Map<Long, File> files = new HashMap<>();
        final File volume = Environment.getExternalStorageDirectory();
        long sequence;
        boolean fail;

        @Override public boolean onCreate() { return true; }
        @Override public String getType(Uri uri) { return "audio/mpeg"; }
        @Override public Uri insert(Uri uri, ContentValues values) {
            assertEquals(1, values.getAsInteger(MediaColumns.IS_PENDING).intValue());
            File dir = new File(volume, values.getAsString(MediaColumns.RELATIVE_PATH));
            dir.mkdirs();
            files.put(++sequence, new File(dir, values.getAsString(MediaColumns.DISPLAY_NAME)));
            return ContentUris.withAppendedId(uri, sequence);
        }
        @Override public Cursor query(Uri uri, String[] projection, String where, String[] args, String order) {
            MatrixCursor cursor = new MatrixCursor(projection);
            long id;
            if (args != null) {
                File created = new File(volume, args[0] + args[1]);
                assertTrue(created.isFile());
                assertTrue(new File(created.getParentFile().getParentFile(), ".nomedia").isFile());
                files.put(id = ++sequence, created);
            } else id = ContentUris.parseId(uri);
            File file = files.get(id);
            if (file != null) cursor.addRow(new Object[]{id,
                    volume.toPath().relativize(file.getParentFile().toPath()).toString().replace('\\', '/') + "/",
                    file.getName()});
            return cursor;
        }
        @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
            return ParcelFileDescriptor.open(files.get(ContentUris.parseId(uri)),
                    ParcelFileDescriptor.MODE_CREATE | ParcelFileDescriptor.MODE_WRITE_ONLY);
        }
        @Override public int update(Uri uri, ContentValues values, String where, String[] args) {
            assertEquals(0, values.getAsInteger(MediaColumns.IS_PENDING).intValue());
            return fail ? 0 : 1;
        }
        @Override public int delete(Uri uri, String where, String[] args) {
            return files.remove(ContentUris.parseId(uri)).delete() ? 1 : 0;
        }
    }
}
