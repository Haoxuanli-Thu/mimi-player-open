package app.mimi.player;

import android.content.ComponentName;
import android.content.Context;
import android.net.Uri;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionToken;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.File;
import java.nio.file.Files;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import static app.mimi.player.LibraryStore.obj;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class PlaybackQueueInstrumentedTest {
    private final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    private final LibraryStore store = LibraryStore.get(context);

    private static <T> T onMain(Callable<T> action) throws Exception {
        FutureTask<T> task = new FutureTask<>(action);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(task);
        return task.get();
    }

    @Test public void queuePreservesPerTrackMetadataAndClipping() throws Exception {
        String pid = UUID.randomUUID().toString();
        JSONObject prior = store.snapshot();
        File coverDir = new File(context.getFilesDir(), "covers");
        assertTrue(coverDir.isDirectory() || coverDir.mkdirs());
        File cover = File.createTempFile("queue-test-", ".png", coverDir);
        byte[] artwork = android.util.Base64.decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1Pe"
                + "AAAADElEQVR4nGNgYDgBAADMAMkncsFaAAAAAElFTkSuQmCC", android.util.Base64.DEFAULT);
        JSONObject clip = obj("id", "clip", "title", "Original", "displayTitle", "First",
                "uri", "file:///disc.dsf", "format", "DSF", "size", 9900,
                "clipStart", 100, "clipEnd", 250, "duration", 150, "sourceDuration", 1100,
                "subtitles", new JSONArray().put(obj("id", "en", "uri", "file:///en.vtt"))
                        .put(obj("id", "ja", "uri", "file:///ja.vtt")), "selectedSub", "ja");
        JSONObject whole = obj("id", "whole", "title", "Second", "uri", "file:///movie.mkv",
                "format", "mkv", "audioInfo", obj("bitrate", 16000));
        JSONObject tail = obj("id", "tail", "title", "Last", "uri", "file:///disc.dsf",
                "format", "DSF", "converted", true, "clipStart", 250);
        JSONArray projects = new JSONArray(prior.getJSONArray("projects").toString())
                .put(obj("id", pid, "kind", "ost", "name", "Album", "artist", "Artist", "cover",
                        "https://appassets.androidplatform.net/covers/" + cover.getName(),
                        "tracks", new JSONArray().put(clip).put(whole).put(tail)));
        MediaController controller = null;
        try {
            Files.write(cover.toPath(), artwork);
            store.preference("projects", projects);
            controller = onMain(() -> new MediaController.Builder(context,
                    new SessionToken(context, new ComponentName(context, PlaybackService.class)))
                    .buildAsync()).get(15, TimeUnit.SECONDS);
            Uri artworkUri = onMain(() -> {
                PlaybackService service = PlaybackService.instance;
                service.load(pid, "clip", 42, false);
                assertEquals(3, service.player.getMediaItemCount());
                assertEquals(42, service.player.getCurrentPosition());
                assertFalse(service.player.getPlayWhenReady());
                MediaItem first = service.player.getMediaItemAt(0);
                MediaItem second = service.player.getMediaItemAt(1);
                MediaItem last = service.player.getMediaItemAt(2);
                assertEquals(pid + ":clip", first.mediaId);
                assertEquals("First", first.mediaMetadata.title);
                assertEquals("file:///disc.dsf", first.localConfiguration.uri.toString());
                assertEquals(100, first.clippingConfiguration.startPositionMs);
                assertEquals(250, first.clippingConfiguration.endPositionMs);
                assertEquals("file:///ja.vtt", first.mediaMetadata.extras.getString("subtitleUri"));
                assertEquals(9000, first.mediaMetadata.extras.getLong("bytesPerSecond"));
                assertEquals(LibraryStore.audioFingerprint(clip), first.mediaMetadata.extras.getString("audioIdentity"));
                assertTrue(first.mediaMetadata.extras.getBoolean("convertBeforePlayback"));

                assertEquals("Second", second.mediaMetadata.title);
                assertEquals("Album", second.mediaMetadata.albumTitle);
                assertEquals("Artist", second.mediaMetadata.artist);
                assertNotNull(first.mediaMetadata.artworkUri);
                assertEquals(first.mediaMetadata.artworkUri, second.mediaMetadata.artworkUri);
                assertNull(first.mediaMetadata.artworkData);
                assertNull(second.mediaMetadata.artworkData);
                assertNotSame(first.mediaMetadata.extras, second.mediaMetadata.extras);
                assertEquals("file:///movie.mkv", second.localConfiguration.uri.toString());
                assertEquals(MediaItem.ClippingConfiguration.UNSET, second.clippingConfiguration);
                assertFalse(second.mediaMetadata.extras.containsKey("subtitleUri"));
                assertFalse(second.mediaMetadata.extras.containsKey("audioIdentity"));
                assertTrue(second.mediaMetadata.extras.getBoolean("container"));
                assertTrue(second.mediaMetadata.extras.getBoolean("preferVideoDecoder"));
                assertEquals(C.TIME_UNSET, second.mediaMetadata.extras.getLong("durationMs"));
                assertEquals(2000, second.mediaMetadata.extras.getLong("bytesPerSecond"));

                assertEquals(pid + ":tail", last.mediaId);
                assertEquals("Last", last.mediaMetadata.title);
                assertFalse(last.mediaMetadata.extras.getBoolean("convertBeforePlayback"));
                assertEquals(250, last.clippingConfiguration.startPositionMs);
                assertEquals(C.TIME_END_OF_SOURCE, last.clippingConfiguration.endPositionMs);
                return first.mediaMetadata.artworkUri;
            });
            try (java.io.InputStream input = context.getContentResolver().openInputStream(artworkUri)) {
                assertArrayEquals(artwork, LibraryStore.readBytes(input, 4096));
            }
        } finally {
            MediaController connected = controller;
            onMain(() -> {
                if (PlaybackService.instance != null) {
                    PlaybackService.instance.player.stop();
                    PlaybackService.instance.player.clearMediaItems();
                }
                if (connected != null) connected.release();
                return null;
            });
            store.preference("projects", prior.getJSONArray("projects"));
            store.preference("last", prior.opt("last"));
            Files.deleteIfExists(cover.toPath());
        }
    }

    @Test public void progressUsesTheCurrentLibraryAfterAReorderOrRemoval() throws Exception {
        String pid = UUID.randomUUID().toString();
        JSONObject prior = store.snapshot();
        JSONObject first = obj("id", "a"), second = obj("id", "b");
        JSONObject work = obj("id", pid, "kind", "ost", "tracks", new JSONArray().put(first).put(second));
        try {
            store.preference("projects", new JSONArray(prior.getJSONArray("projects").toString()).put(work));
            store.remember(pid, "b", 100, 1);
            assertEquals(100, store.last().getLong("position"));
            work.put("tracks", new JSONArray().put(second).put(first));
            store.remember(pid, "b", 200, 1);
            assertEquals("b", store.last().getString("trackId"));
            assertEquals(200, store.last().getLong("position"));
            work.put("tracks", new JSONArray().put(first));
            store.remember(pid, "b", 300, 0);
            assertEquals(200, store.last().getLong("position"));
            store.remember(pid, "a", 400);
            assertEquals("a", store.last().getString("trackId"));
            assertEquals(400, store.last().getLong("position"));

            store.setHidden(pid, true);
            store.remember(pid, "a", 500, 0);
            assertEquals(500, store.snapshot(true).getJSONObject("last").getLong("position"));
            JSONObject publicLast = store.snapshot(false).optJSONObject("last");
            assertTrue(publicLast == null || !pid.equals(publicLast.optString("projectId")));
        } finally {
            for (String key : new String[]{"projects", "last", "hiddenLast", "hiddenProjects"}) {
                store.preference(key, prior.opt(key));
            }
        }
    }
}
