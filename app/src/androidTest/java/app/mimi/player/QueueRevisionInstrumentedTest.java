package app.mimi.player;

import android.content.ComponentName;
import android.content.Context;
import android.os.Debug;
import android.os.SystemClock;
import androidx.core.content.FileProvider;
import androidx.media3.common.MediaItem;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionToken;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.arthenica.ffmpegkit.FFmpegKit;
import com.arthenica.ffmpegkit.ReturnCode;
import java.io.File;
import java.nio.file.Files;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static app.mimi.player.LibraryStore.obj;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class QueueRevisionInstrumentedTest {
    private static final int SIZE = 512;
    private final String active = UUID.randomUUID().toString(), other = UUID.randomUUID().toString();
    private final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    private final LibraryStore store = LibraryStore.get(context);
    private JSONObject prior;
    private MediaController controller;
    private PlaybackService service;
    private File flac;
    private String uri;

    private static <T> T main(Callable<T> action) throws Exception {
        FutureTask<T> task = new FutureTask<>(action);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(task);
        return task.get();
    }

    @Before public void install() throws Exception {
        prior = store.snapshot();
        File wave = new CodecInstrumentedTest().sample();
        File exports = new File(context.getCacheDir(), "exports");
        Files.createDirectories(exports.toPath());
        flac = File.createTempFile("queue-", ".flac", exports);
        var encoded = FFmpegKit.executeWithArguments(new String[]{"-v", "error", "-y", "-i", wave.getPath(),
                "-c:a", "flac", flac.getPath()});
        assertTrue(encoded.getOutput(), ReturnCode.isSuccess(encoded.getReturnCode()));
        uri = FileProvider.getUriForFile(context, context.getPackageName() + ".files", flac).toString();
        JSONArray tracks = new JSONArray();
        for (int i = 0; i < SIZE; i++) {
            tracks.put(obj("id", "t" + i, "title", "Track " + i, "uri", uri, "format", "FLAC",
                    "size", flac.length(), "sourceDuration", 3000, "duration", 1000,
                    "clipStart", i % 2 * 1000, "clipEnd", (i % 2 + 1) * 1000,
                    "subtitles", new JSONArray().put(obj("id", "a", "uri", "file:///a.vtt"))
                            .put(obj("id", "b", "uri", "file:///b.vtt")), "selectedSub", "a"));
        }
        JSONArray projects = new JSONArray(prior.getJSONArray("projects").toString());
        projects.put(obj("id", active, "kind", "ost", "name", "Album", "tracks", tracks));
        projects.put(obj("id", other, "name", "Other", "tracks", new JSONArray().put(
                obj("id", "edit", "title", "Edit", "uri", uri, "format", "FLAC"))));
        store.preference("projects", projects);
        controller = main(() -> new MediaController.Builder(context,
                new SessionToken(context, new ComponentName(context, PlaybackService.class)))
                .buildAsync()).get(15, TimeUnit.SECONDS);
        main(() -> { service = PlaybackService.instance; service.load(active, "t0", 0, false); return null; });
    }

    @After public void restore() throws Exception {
        main(() -> {
            if (service != null) { service.player.stop(); service.player.clearMediaItems(); }
            if (controller != null) controller.release();
            return null;
        });
        if (prior != null) {
            for (String key : new String[]{"projects", "last", "hiddenLast", "hiddenProjects"}) {
                store.preference(key, prior.opt(key));
            }
        }
        if (flac != null) Files.deleteIfExists(flac.toPath());
    }

    @Test public void selectingAnotherTrackAfterAnUnrelatedEdit() throws Exception {
        boolean expectReuse = Boolean.parseBoolean(InstrumentationRegistry.getArguments()
                .getString("expectQueueReuse", "true"));
        JSONArray samples = new JSONArray();
        for (int round = 0; round < 15; round++) {
            int index = SIZE - 1 - round % 2;
            MediaItem retained = main(() -> service.player.getMediaItemAt(0));
            long revision = store.contentRevision();
            String change;
            switch (round % 3) {
                case 0: store.updateTrackTitle(other, "edit", "Edit " + round); change = "rename"; break;
                case 1: store.useConverted(other, "edit", flac, obj("codec", "flac")); change = "convert"; break;
                default: store.restoreOriginal(other, "edit"); change = "restore";
            }
            assertEquals(revision + 1, store.contentRevision());
            JSONObject row = main(() -> {
                long start = SystemClock.elapsedRealtimeNanos(), cpu = Debug.threadCpuTimeNanos();
                service.load(active, "t" + index, 100, true);
                long elapsed = SystemClock.elapsedRealtimeNanos() - start, used = Debug.threadCpuTimeNanos() - cpu;
                MediaItem selected = ((VlcAudioPlayer)service.player).internalItem();
                assertEquals(index, service.player.getCurrentMediaItemIndex());
                assertEquals(SIZE, service.player.getMediaItemCount());
                assertEquals(active + ":t" + index, selected.mediaId);
                assertEquals("Track " + index, selected.mediaMetadata.title);
                assertEquals(uri, selected.localConfiguration.uri.toString());
                assertEquals(index % 2 * 1000, selected.clippingConfiguration.startPositionMs);
                assertEquals("file:///a.vtt", selected.mediaMetadata.extras.getString("subtitleUri"));
                boolean reused = retained == service.player.getMediaItemAt(0);
                assertEquals(expectReuse, reused);
                return obj("edit", change, "reused", reused, "index", index, "mainWallMs",
                        elapsed / 1e6, "mainCpuMs", used / 1e6, "startedNs", start);
            });
            long deadline = SystemClock.elapsedRealtime() + 6000;
            boolean advanced = false;
            while (SystemClock.elapsedRealtime() < deadline) {
                advanced = main(() -> service.player.getCurrentMediaItemIndex() == index
                        && service.player.isPlaying() && service.player.getCurrentPosition() > 100);
                if (advanced) break;
                SystemClock.sleep(10);
            }
            assertTrue("The selected FLAC clip did not advance", advanced);
            row.put("positionAdvancedMs", (SystemClock.elapsedRealtimeNanos() - row.getLong("startedNs")) / 1e6);
            row.remove("startedNs");
            samples.put(row.put("round", round).put("warmup", round < 3));
            main(() -> { service.player.pause(); return null; });
            SubtitleJobs.writeJson(new File(context.getFilesDir(), "queue-revision-performance.json"),
                    obj("tracks", SIZE, "samples", samples));
        }
    }

    @Test public void activeWorkMutationsRefreshTheActualTargetAndSession() throws Exception {
        store.updateTrackTitle(active, "t1", "Updated");
        main(() -> { service.load(active, "t1", 0, false); return null; });
        assertEquals("Updated", main(() -> service.player.getCurrentMediaItem().mediaMetadata.title));
        long revision = store.contentRevision();
        store.subtitlePref(active, "t1", "b", 0);
        assertEquals(revision, store.contentRevision());
        main(() -> { service.load(active, "t1", 0, false); return null; });
        assertEquals("file:///b.vtt", main(() -> service.player.getCurrentMediaItem().mediaMetadata.extras.getString("subtitleUri")));
        store.useConverted(active, "t1", flac, obj("codec", "flac"));
        main(() -> { service.load(active, "t1", 0, false); return null; });
        assertEquals(android.net.Uri.fromFile(flac), main(() -> service.player.getCurrentMediaItem().localConfiguration.uri));
        store.restoreOriginal(active, "t1");
        main(() -> { service.load(active, "t1", 0, false); return null; });
        assertEquals(uri, main(() -> service.player.getCurrentMediaItem().localConfiguration.uri.toString()));

        JSONObject work = store.project(active);
        JSONArray tracks = work.getJSONArray("tracks");
        String fingerprint = LibraryStore.audioFingerprint(tracks.getJSONObject(0));
        String coverName = LibraryStore.id("embedded-artwork-v1:" + fingerprint + ":") + ".webp";
        File cover = new File(context.getFilesDir(), "covers/" + coverName);
        Files.createDirectories(cover.getParentFile().toPath());
        android.graphics.Bitmap bitmap = android.graphics.Bitmap.createBitmap(2, 2, android.graphics.Bitmap.Config.ARGB_8888);
        try {
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(cover)) {
                assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.WEBP, 85, out));
            }
            assertTrue(store.projectArtwork(active).endsWith("/" + coverName));
            main(() -> { service.load(active, "t1", 0, false); return null; });
            android.net.Uri artwork = main(() -> service.player.getCurrentMediaItem().mediaMetadata.artworkUri);
            assertNotNull(artwork);
            try (java.io.InputStream input = context.getContentResolver().openInputStream(artwork)) {
                assertNotNull(input);
                assertArrayEquals(Files.readAllBytes(cover.toPath()), input.readAllBytes());
            }
        } finally {
            bitmap.recycle();
            Files.deleteIfExists(cover.toPath());
        }
        JSONObject target = tracks.getJSONObject(1);
        // Whole-library persistence must also cover in-place callers and reindexed tracks.
        tracks.put(1, tracks.getJSONObject(2)).put(2, target);
        store.save();
        main(() -> { service.load(active, "t1", 0, false); return null; });
        assertEquals(2, main(() -> service.player.getCurrentMediaItemIndex()).intValue());
        store.setHidden(active, true);
        main(() -> { service.load(active, "t1", 0, false); return null; });
        assertEquals("mimi:2", main(() -> service.player.getCurrentMediaItem().mediaId));
        assertEquals(active + ":t1", main(() -> service.currentMediaId()));
    }
}
