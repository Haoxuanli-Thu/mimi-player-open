package app.mimi.player;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.media.MediaExtractor;
import android.media.MediaScannerConnection;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.os.Environment;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.Log;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import app.mimi.player.RemotePlaybackInstrumentedTest.ClassificationFixture;
import app.mimi.player.RemotePlaybackInstrumentedTest.MediaServer;
import app.mimi.player.ui.queue.ChoiceSheetsKt;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSocketFactory;

import static app.mimi.player.LibraryStore.obj;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

/** Run alone in a fresh instrumentation process with -e offlineProbe true. */
@RunWith(AndroidJUnit4.class)
public final class OfflineMusicInstrumentedTest {
    private static final String TAG = "MimiOfflineProbe";
    private final String origin = UUID.randomUUID().toString().replace("-", "").substring(0, 24);
    private final String prefix = "MIMI-QA-" + origin.substring(0, 10);
    private final byte[] wave = MediaServer.wave(1);
    private final Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
    private final File root = new File(app.getCacheDir(), prefix);
    private final Set<String> preferences = new HashSet<>();
    private final Context context = new ContextWrapper(app) {
        @Override public Context getApplicationContext() { return this; }
        @Override public File getFilesDir() { return root; }
        @Override public SharedPreferences getSharedPreferences(String name, int mode) {
            String key = prefix + "-" + name;
            preferences.add(key);
            return app.getSharedPreferences(key, mode);
        }
    };

    private JSONObject work(String kind, String suffix) throws Exception {
        String id = LibraryStore.id(prefix + suffix);
        Uri ref = RemoteLibrary.ref(origin, obj("id", id, "version", origin, "size", wave.length, "format", "wav"));
        return obj("id", id, "kind", kind, "name", prefix + suffix, "remoteOrigin", origin, "remoteId", id,
                "remoteSeries", prefix, "tracks", new JSONArray().put(obj("id", id, "uri", ref.toString(),
                        "title", "雨夜", "subtitles", new JSONArray())));
    }

    private File legacy(JSONObject work) throws Exception {
        return new File(root, "remote-media/" + origin + "-" + work.getString("id") + "-" + origin + ".wav");
    }

    private int rows(Uri collection, String path) {
        try (Cursor c = context.getContentResolver().query(collection, new String[]{"_id"},
                "relative_path=? AND _display_name=?", new String[]{path + "/", "雨夜.wav"}, null)) {
            assertNotNull(c);
            return c.getCount();
        }
    }

    private void verify(RemoteLibrary remote, JSONObject work, boolean hidden) throws Exception {
        String dir = "Music/MIMI/" + (hidden ? ".隐藏/" : "") + work.getString("name");
        File file = new File(Environment.getExternalStorageDirectory(), dir + "/雨夜.wav");
        assertTrue("missing " + file, file.isFile());
        assertFalse(legacy(work).exists());
        if (hidden) {
            File marker = new File(file.getParentFile().getParentFile(), ".nomedia");
            assertTrue(marker.exists());
            Log.i(TAG, "marker=" + marker + " file=" + marker.isFile() + " directory=" + marker.isDirectory());
        }
        CountDownLatch scanned = new CountDownLatch(1);
        MediaScannerConnection.scanFile(context, new String[]{file.getAbsolutePath()}, null,
                (path, result) -> scanned.countDown());
        assertTrue(scanned.await(15, TimeUnit.SECONDS));
        String volume = MediaStore.VOLUME_EXTERNAL_PRIMARY;
        int files = rows(MediaStore.Files.getContentUri(volume), dir);
        int audio = rows(MediaStore.Audio.Media.getContentUri(volume), dir);
        Log.i(TAG, dir + " Files=" + files + " Audio=" + audio + " hidden=" + hidden);
        assertEquals(1, files);
        assertEquals(hidden ? 0 : 1, audio);
        Uri ref = Uri.parse(work.getJSONArray("tracks").getJSONObject(0).getString("uri"));
        assertEquals(Uri.fromFile(file), remote.playable(ref));
        assertEquals(file, RemoteLibrary.cachedOnDevice(context, ref));
        MediaExtractor extractor = new MediaExtractor();
        try {
            extractor.setDataSource(file.getPath());
            assertTrue(extractor.getTrackCount() > 0);
            extractor.selectTrack(0);
            assertTrue(extractor.getSampleSize() > 0);
        } finally { extractor.release(); }
        assertArrayEquals(wave, Files.readAllBytes(file.toPath()));
        assertEquals(dir, remote.workStatus(work).getString("directory"));
    }

    private void openFolder(String path) throws Exception {
        ChoiceSheetsKt.openMusicFolder(context, path);
        SystemClock.sleep(2200);
        Bitmap screen = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull(screen);
        File capture = new File(app.getCacheDir(), prefix + "-folder.png");
        try (FileOutputStream out = new FileOutputStream(capture)) {
            assertTrue(screen.compress(Bitmap.CompressFormat.PNG, 100, out));
        } finally { screen.recycle(); }
        Log.i(TAG, "capture=" + capture.getName());
    }

    @Test public void migrationAndSeriesOnPrimaryVolume() throws Exception {
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("offlineProbe")));
        assertFalse("Run in a fresh instrumentation process", LibraryStore.initialized());
        assertTrue(root.mkdir());
        assertTrue(new File(root, "remote-media").mkdir());
        JSONObject visible = work("ost", "-Public"), hidden = work("asmr", "-Hidden"), next = work("ost", "-Series");
        LibraryStore store = LibraryStore.get(context);
        store.appendProjects(new JSONArray().put(visible).put(hidden));
        Files.write(legacy(visible).toPath(), wave);
        Files.write(legacy(hidden).toPath(), wave);
        RemoteLibrary remote = RemoteLibrary.get(context);
        SSLSocketFactory oldTls = HttpsURLConnection.getDefaultSSLSocketFactory();
        try {
            remote.worker.submit(() -> {}).get(20, TimeUnit.SECONDS);
            verify(remote, visible, false);
            openFolder(remote.workStatus(visible).getString("directory"));
            if (legacy(hidden).exists()) {
                // Surface any provider errno rather than just the background retry notice.
                new OfflineMusic(context).publish(legacy(hidden).getName(), legacy(hidden), wave.length,
                        OfflineMusic.directory(hidden, true), "雨夜.wav");
            }
            verify(remote, hidden, true);
            assertTrue(remote.toggleSeries(visible).getBoolean("auto"));
            store.appendProjects(new JSONArray().put(next));
            Files.write(new File(legacy(next) + ".partial").toPath(), wave);
            assertFalse("Needs unmetered network", context.getSystemService(ConnectivityManager.class).isActiveNetworkMetered());
            try (MediaServer server = new MediaServer()) {
                server.classification = new ClassificationFixture(origin);
                HttpsURLConnection.setDefaultSSLSocketFactory(server.tls.getSocketFactory());
                assertTrue(context.getSharedPreferences("remote-library", 0).edit()
                        .putString("url", "https://127.0.0.1:" + server.listener.getLocalPort())
                        .putString("token", origin + origin + "1111111111111111").putString("origin", origin)
                        .putString("etag", ClassificationFixture.CATALOGUE_ETAG).putInt("catalogMergeVersion", 2).commit());
                assertEquals(1, remote.sync().getInt("works"));
                verify(remote, next, false);
                assertEquals(0, remote.sync().getInt("works"));
            }
            assertEquals(0, remote.deleteOffline(next).getInt("offline"));
            assertEquals(1, remote.workStatus(visible).getInt("offline"));
            Log.i(TAG, "series and scoped deletion passed");
            assertEquals(0, remote.deleteOffline(hidden).getInt("offline"));
            assertEquals(0, remote.deleteOffline(visible).getInt("offline"));
        } finally {
            HttpsURLConnection.setDefaultSSLSocketFactory(oldTls);
            OfflineMusic index = new OfflineMusic(context);
            for (JSONObject work : new JSONObject[]{visible, hidden, next}) {
                index.delete(legacy(work).getName());
                File dir = new File(Environment.getExternalStorageDirectory(),
                        OfflineMusic.directory(work, work == hidden));
                dir.delete(); // Only the empty, uniquely named leaf. Never delete shared ancestors or markers.
            }
            for (String key : preferences) app.deleteSharedPreferences(key);
            try (var paths = Files.walk(root.toPath())) {
                paths.sorted(java.util.Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
            }
        }
    }
}
