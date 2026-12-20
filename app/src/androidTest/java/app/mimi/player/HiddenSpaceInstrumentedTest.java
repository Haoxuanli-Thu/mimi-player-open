package app.mimi.player;

import android.content.ComponentName;
import android.content.Context;
import android.net.Uri;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionToken;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.google.common.util.concurrent.ListenableFuture;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.security.KeyStore;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class HiddenSpaceInstrumentedTest {
    private final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    private final LibraryStore store = LibraryStore.get(context);
    private static final String PRIVATE = "privacy-test-hidden";
    private static final String PUBLIC = "privacy-test-public";
    private static final String TRACK = "privacy-test-track";
    private static final String COVER = "1234567890abcdef12345678.webp";

    @Test public void pinVerificationPersistsWithoutPersistingTheSession() throws Exception {
        String alias = "mimi.test.hidden." + System.nanoTime();
        File file = new File(context.getCacheDir(), alias + ".json");
        HiddenCredentials credentials = new HiddenCredentials(context, file, alias);
        try {
            assertFalse(credentials.configured());
            assertFalse(credentials.biometricEnabled());
            denied(() -> credentials.setPin("381726", "381727", null));
            long setupAt = android.os.SystemClock.elapsedRealtimeNanos();
            credentials.setPin("381726", "381726", null);
            double setupMs = (android.os.SystemClock.elapsedRealtimeNanos() - setupAt) / 1_000_000.0;
            assertTrue(credentials.configured());
            assertFalse(credentials.biometricEnabled());
            assertFalse(new String(Files.readAllBytes(file.toPath()), java.nio.charset.StandardCharsets.UTF_8).contains("381726"));
            denied(() -> credentials.setPin("571234", "571234", null));
            long verifyAt = android.os.SystemClock.elapsedRealtimeNanos();
            credentials.verify("381726");
            double firstVerifyMs = (android.os.SystemClock.elapsedRealtimeNanos() - verifyAt) / 1_000_000.0;
            SubtitleJobs.writeJson(new File(context.getFilesDir(), "hidden-auth-timing.json"),
                    LibraryStore.obj("firstSetupMs", setupMs, "firstValidVerifyMs", firstVerifyMs, "isolatedInstrumentedWorker", true));
            credentials.setPin("571234", "571234", "381726");
            HiddenCredentials restarted = new HiddenCredentials(context, file, alias);
            assertTrue(restarted.configured());
            restarted.verify("571234");
            for (int i = 0; i < 5; i++) denied(() -> restarted.verify("000000"));
            HiddenCredentials afterCooldown = new HiddenCredentials(context, file, alias);
            assertTrue(denied(() -> afterCooldown.verify("571234")).getMessage().contains("秒"));
            assertFalse(new HiddenAccess(store).ticket().hidden);
        } finally {
            new android.util.AtomicFile(file).delete();
            KeyStore keys = KeyStore.getInstance("AndroidKeyStore");
            keys.load(null);
            keys.deleteEntry(alias);
        }
    }

    @Test public void lockedBridgeAndCoverDenyKnownIdsAndOldTickets() throws Exception {
        JSONObject prior = store.snapshot();
        try {
            installFixture(PRIVATE, TRACK, "Synthetic private title", Uri.EMPTY);
            installFixture(PUBLIC, "public-track", "Synthetic public title", Uri.EMPTY, "ost");
            store.remember(PUBLIC, "public-track", 101);
            store.remember(PRIVATE, TRACK, 243);
            store.favorite(PRIVATE);
            store.subtitlePref(PRIVATE, TRACK, "synthetic-sub", 0.5);
            assertTrue(store.isHidden(PRIVATE));
            assertFalse(store.hasHiddenHistory(PRIVATE));
            String publicLibrary = store.snapshot(false).toString();
            assertTrue(publicLibrary.contains("Synthetic public title"));
            assertFalse(publicLibrary.contains("Synthetic private title"));
            assertFalse(publicLibrary.contains("synthetic-sub"));
            assertFalse(publicLibrary.contains(PRIVATE));
            assertFalse(store.snapshot(true).toString().contains(PUBLIC));
            assertEquals(PUBLIC, store.last().getString("projectId"));
            assertEquals(PRIVATE, store.snapshot(true).getJSONObject("last").getString("projectId"));

            JSONObject request = LibraryStore.obj("projectId", PRIVATE, "trackId", TRACK);
            HiddenAccess gate = new HiddenAccess(store);
            HiddenAccess.Ticket locked = gate.ticket();
            for (String action : List.of("play", "prepare-local-track", "subtitles", "refresh", "favorite", "remove", "work-catalog", "track-title",
                    "subtitle-pref", "ai-start", "restore-audio", "convert-audio", "toggle", "seek", "next", "ab")) {
                assertEquals(HiddenAccess.UNAVAILABLE, denied(() -> gate.requireCommand(context, locked, action, request, PRIVATE)).getMessage());
            }
            assertFalse(gate.coverAllowed(locked, PRIVATE, COVER, "0"));
            assertEquals(HiddenAccess.UNAVAILABLE, denied(() ->
                    gate.requireCommand(context, locked, "listening-stats", new JSONObject(), "")).getMessage());

            HiddenAccess.Ticket open = gate.changeScope(true);
            gate.requireCommand(context, open, "subtitles", request, PRIVATE);
            gate.requireCommand(context, open, "prepare-local-track", request, PRIVATE);
            gate.requireCommand(context, open, "listening-stats", new JSONObject(), "");
            assertTrue(gate.coverAllowed(open, PRIVATE, COVER, Long.toString(open.epoch)));
            gate.changeScope(false);
            assertFalse(gate.allows(open, PRIVATE));
            assertEquals(HiddenAccess.UNAVAILABLE, denied(() ->
                    gate.requireCommand(context, open, "listening-stats", new JSONObject(), "")).getMessage());
            assertEquals(HiddenAccess.UNAVAILABLE, denied(() ->
                    gate.requireCommand(context, open, "prepare-local-track", request, PRIVATE)).getMessage());
            assertFalse(gate.coverAllowed(open, PRIVATE, COVER, Long.toString(open.epoch)));
            HiddenAccess.Ticket reopened = gate.changeScope(true);
            assertFalse(gate.coverAllowed(reopened, PRIVATE, COVER, Long.toString(open.epoch)));

            Constructor<LibraryStore> constructor = LibraryStore.class.getDeclaredConstructor(Context.class);
            constructor.setAccessible(true);
            LibraryStore persisted = constructor.newInstance(context);
            assertTrue(persisted.isHidden(PRIVATE));
            assertFalse(persisted.snapshot(false).toString().contains(PRIVATE));
            denied(() -> store.setHidden(PRIVATE, false));
            assertTrue(store.project(PRIVATE).getBoolean("favorite"));
            assertEquals(243, store.project(PRIVATE).getJSONObject("resume").getLong("position"));
            assertEquals("synthetic-sub", store.track(PRIVATE, TRACK).getString("selectedSub"));
        } finally { restore(prior); }
    }

    @Test public void reimportAndParentScanKeepHiddenProject() throws Exception {
        JSONObject prior = store.snapshot();
        File root = new File(context.getFilesDir(), "imports/hidden-space-test-" + System.nanoTime());
        File folder = new File(root, "SyntheticWork-RJ10000");
        File source = new File(folder, "synthetic.wav");
        assertTrue(folder.mkdirs());
        Files.copy(new CodecInstrumentedTest().sample().toPath(), source.toPath());
        byte[] original = Files.readAllBytes(source.toPath());
        try {
            assertEquals(1, store.importLocal(folder, "Synthetic work", "project"));
            String id = LibraryStore.id(Uri.fromFile(folder) + "#");
            assertNotNull(store.project(id));
            JSONObject originalTrack = store.project(id).getJSONArray("tracks").getJSONObject(0);
            String trackId = originalTrack.getString("id");
            String originalUri = originalTrack.getString("uri");
            store.updateWorkCatalog(id, LibraryStore.obj("shortTitle", "雨夜", "titleZh", "雨夜的故事",
                    "titleOriginal", "雨の夜", "number", "rj 10000",
                    "tags", new JSONArray(List.of("耳语", " ＡＢＣ ", "abc"))));
            store.updateTrackTitle(id, trackId, "序幕");
            assertTrue(store.isHidden(id));
            assertEquals(0, store.importLocal(root, "Synthetic library", "library"));
            assertEquals(1, store.importLocal(folder, "Synthetic refreshed", "project"));
            assertEquals(1, store.snapshot(true).getJSONArray("projects").length() - hiddenCount(prior));
            assertFalse(store.snapshot(false).toString().contains(id));
            assertFalse(store.snapshot(false).toString().contains("雨夜"));
            assertFalse(store.snapshot(false).toString().contains("耳语"));
            JSONObject catalog = store.project(id).getJSONObject("catalog");
            assertEquals("雨夜", catalog.getString("shortTitle"));
            assertEquals("RJ10000", catalog.getString("number"));
            assertEquals(2, catalog.getJSONArray("tags").length());
            assertEquals("序幕", store.track(id, trackId).getString("displayTitle"));
            denied(() -> store.setHidden(id, false));
            assertEquals(originalUri, store.track(id, trackId).getString("uri"));
            assertEquals(Uri.fromFile(source), Uri.parse(originalUri));
            assertArrayEquals(original, Files.readAllBytes(source.toPath()));
            Uri single = Uri.parse("content://synthetic/document/primary%3Amusic%2Ftrack.wav");
            Uri tree = Uri.parse("content://synthetic/tree/primary%3Amusic/document/primary%3Amusic%2Ftrack.wav");
            assertEquals(LibraryStore.sourceKey(single), LibraryStore.sourceKey(tree));
        } finally {
            restore(prior);
            Files.deleteIfExists(source.toPath());
            Files.deleteIfExists(folder.toPath());
            Files.deleteIfExists(root.toPath());
        }
    }

    @Test public void existingDuplicateSourcesFollowTheSameVisibility() throws Exception {
        JSONObject prior = store.snapshot();
        try {
            Uri single = Uri.parse("content://synthetic/document/primary%3Amusic%2Ftrack.wav");
            Uri tree = Uri.parse("content://synthetic/tree/primary%3Amusic/document/primary%3Amusic%2Ftrack.wav");
            installFixture(PRIVATE, TRACK, "Synthetic work", single, "ost");
            installFixture(PUBLIC, "different-track-id", "Existing synthetic duplicate", tree, "ost");
            store.setHidden(PRIVATE, true);
            assertTrue(store.isHidden(PUBLIC));
            store.setHidden(PRIVATE, false);
            assertFalse(store.isHidden(PUBLIC));
        } finally { restore(prior); }
    }

    @Test public void bundledAmbientHasLocalAudioAndPublicArtwork() throws Exception {
        JSONObject prior = store.snapshot();
        JSONArray albums = new JSONObject(BundledAmbient.manifest(context)).getJSONArray("albums");
        try {
            store.installBundledAmbient();
            HiddenAccess access = new HiddenAccess(store);
            for (int i = 0; i < albums.length(); i++) {
                JSONObject album = albums.getJSONObject(i);
                String id = album.getString("id");
                JSONObject project = store.project(id);
                assertEquals("ambient", project.getString("kind"));
                assertTrue(access.allows(access.ticket(), id));
                assertFalse(store.snapshot(true).toString().contains(id));
                String cover = Uri.parse(project.getString("cover")).getLastPathSegment();
                assertTrue(access.coverAllowed(access.ticket(), id, cover, "0"));
                JSONArray tracks = project.getJSONArray("tracks");
                assertEquals(album.getJSONArray("tracks").length(), tracks.length());
                for (int j = 0; j < tracks.length(); j++) {
                    JSONObject track = tracks.getJSONObject(j);
                    File source = new File(Uri.parse(track.getString("uri")).getPath());
                    assertEquals(track.getLong("size"), source.length());
                    assertTrue(track.getLong("duration") > 0);
                }
            }
            long revision = store.contentRevision();
            store.installBundledAmbient();
            assertEquals(revision, store.contentRevision());
        } finally {
            restore(prior);
            store.preference("ambientCatalogRevision", prior.opt("ambientCatalogRevision"));
        }
    }

    @Test public void jobsFollowCurrentScopeAndPrivateFinishStaysInternal() throws Exception {
        JSONObject prior = store.snapshot();
        File folder = new File(context.getFilesDir(), "imports/hidden-jobs-" + System.nanoTime());
        assertTrue(folder.mkdirs());
        String jobId = LibraryStore.id(folder.getName());
        File jobFile = new File(context.getFilesDir(), "subtitle-jobs.json");
        byte[] previousJobs = jobFile.isFile() ? Files.readAllBytes(jobFile.toPath()) : null;
        Field singleton = SubtitleJobs.class.getDeclaredField("instance");
        singleton.setAccessible(true);
        Object previousInstance = singleton.get(null);
        try {
            installFixture(PRIVATE, TRACK, "Private synthetic song", Uri.fromFile(folder));
            JSONObject fixture = LibraryStore.obj("id", jobId, "projectId", PRIVATE, "trackId", TRACK,
                    "title", "Private synthetic notification title", "message", "Private synthetic progress",
                    "status", "paused", "config", new JSONObject(), "source", "audio");
            SubtitleJobs.writeText(jobFile, new JSONArray().put(fixture).toString());
            singleton.set(null, null);
            SubtitleJobs jobs = SubtitleJobs.get(context);
            assertEquals(1, jobs.snapshot(true).getJSONArray("jobs").length());
            Field active = SubtitleJobs.class.getDeclaredField("active");
            active.setAccessible(true);
            active.set(jobs, jobId);
            assertEquals("", jobs.snapshot(false).getString("active"));
            assertEquals(0, jobs.snapshot(false).getJSONArray("jobs").length());
            assertEquals(jobId, jobs.snapshot(true).getString("active"));
            assertEquals("MIMI", jobs.notificationSnapshot().getString("title"));
            assertFalse(jobs.notificationSnapshot().toString().contains("Private synthetic"));
            assertEquals(0, jobs.resumeAll(false));
            assertEquals("paused", jobs.snapshot(true).getJSONArray("jobs").getJSONObject(0).getString("status"));

            HiddenAccess gate = new HiddenAccess(store);
            for (String action : List.of("ai-draft", "ai-save-draft", "ai-export", "ai-save-beside", "ai-control")) {
                denied(() -> gate.requireCommand(context, gate.ticket(), action,
                        LibraryStore.obj("jobId", jobId, "projectId", PRIVATE), ""));
            }
            Field allJobs = SubtitleJobs.class.getDeclaredField("jobs");
            allJobs.setAccessible(true);
            JSONObject job = ((JSONArray) allJobs.get(jobs)).getJSONObject(0);
            Method finish = SubtitleJobs.class.getDeclaredMethod("finish", JSONObject.class, List.class, boolean.class);
            finish.setAccessible(true);
            finish.invoke(jobs, job, List.of(new SubtitleCodec.Cue(0, 2, "Synthetic subtitle")), false);
            assertTrue(jobs.output(jobId, "vtt").isFile());
            assertEquals(0, folder.list().length);
            denied(() -> SidecarExporter.save(context, jobId, PRIVATE, TRACK, "vtt"));
        } finally {
            singleton.set(null, previousInstance);
            if (previousJobs == null) new android.util.AtomicFile(jobFile).delete();
            else Files.write(jobFile.toPath(), previousJobs);
            restore(prior);
            for (File output : folder.listFiles()) Files.deleteIfExists(output.toPath());
            Files.deleteIfExists(folder.toPath());
        }
    }

    @Test public void activeQueueBecomesGenericWithoutRestartingPlayback() throws Exception {
        JSONObject prior = store.snapshot();
        SessionInstrumentedTest driver = new SessionInstrumentedTest();
        File sample = new CodecInstrumentedTest().sample();
        MediaController[] remote = {null};
        ListenableFuture<MediaController>[] connection = new ListenableFuture[1];
        try {
            installFixture(PRIVATE, TRACK, "Synthetic media title", Uri.fromFile(sample), "ost");
            driver.main(() -> connection[0] = new MediaController.Builder(context,
                    new SessionToken(context, new ComponentName(context, PlaybackService.class))).buildAsync());
            remote[0] = connection[0].get(15, TimeUnit.SECONDS);
            driver.main(() -> {
                try { PlaybackService.instance.load(PRIVATE, TRACK, 500, true); }
                catch (Exception failure) { throw new AssertionError(failure); }
            });
            driver.until("playback before moving the project", () -> remote[0].isPlaying());
            Field generation = VlcAudioPlayer.class.getDeclaredField("generation");
            generation.setAccessible(true);
            driver.main(() -> {
                try {
                    PlaybackService service = PlaybackService.instance;
                    int before = generation.getInt(service.player);
                    store.setHidden(PRIVATE, true);
                    service.syncPrivacy();
                    assertEquals(before, generation.getInt(service.player));
                    assertTrue(service.player.getPlayWhenReady());
                    assertEquals("", service.state(false).optString("trackId"));
                    assertEquals(TRACK, service.state(true).optString("trackId"));
                } catch (Exception failure) { throw new AssertionError(failure); }
            });
            driver.until("generic MediaSession metadata", () -> "MIMI".contentEquals(remote[0].getMediaMetadata().title));
            driver.main(() -> {
                MediaItem item = remote[0].getCurrentMediaItem();
                assertEquals("mimi:0", item.mediaId);
                assertNull(item.localConfiguration);
                assertNull(item.mediaMetadata.extras);
                assertNull(item.mediaMetadata.artist);
                assertNotNull(item.mediaMetadata.artworkData);
                assertFalse(remote[0].isCommandAvailable(Player.COMMAND_SET_MEDIA_ITEM));
                assertFalse(remote[0].isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS));

                HiddenAccess gate = new HiddenAccess(store);
                HiddenAccess.Ticket unlocked = gate.changeScope(true);
                gate.changeScope(false);
                assertFalse(gate.allows(unlocked, PRIVATE));
                assertTrue(PlaybackService.instance.player.getPlayWhenReady());
                ((VlcAudioPlayer) PlaybackService.instance.player).audioBecameNoisy();
            });
            driver.until("private playback pauses on headphones disconnect", () -> !remote[0].getPlayWhenReady());
            driver.main(() -> PlaybackService.instance.exitPrivatePlayback());
            driver.until("explicit lock revokes private queue", () -> remote[0].getMediaItemCount() == 0);
            driver.main(() -> assertEquals("", PlaybackService.instance.state(true).optString("trackId")));
        } finally {
            driver.main(() -> {
                if (remote[0] != null) remote[0].release();
                if (PlaybackService.instance != null) {
                    PlaybackService.instance.player.stop();
                    PlaybackService.instance.player.clearMediaItems();
                }
            });
            restore(prior);
        }
    }

    private void installFixture(String id, String track, String title, Uri source) throws Exception {
        installFixture(id, track, title, source, "");
    }

    private void installFixture(String id, String track, String title, Uri source, String kind) throws Exception {
        JSONArray projects = store.snapshot().getJSONArray("projects");
        JSONObject fixture = LibraryStore.obj("id", id, "name", title, "cover", "https://appassets.androidplatform.net/covers/" + COVER,
                "tracks", new JSONArray().put(LibraryStore.obj("id", track, "title", title, "name", "synthetic.wav",
                        "uri", source.toString(), "parentUri", source.toString(), "duration", 3000, "subtitles", new JSONArray())));
        if (!kind.isEmpty()) fixture.put("kind", kind);
        projects.put(fixture);
        store.preference("projects", projects);
    }

    private void restore(JSONObject prior) {
        for (String key : List.of("projects", "last", "hiddenLast", "hiddenProjects")) store.preference(key, prior.opt(key));
    }

    private static int hiddenCount(JSONObject snapshot) {
        JSONArray works = snapshot.optJSONArray("projects");
        JSONObject history = snapshot.optJSONObject("hiddenProjects");
        int count = 0;
        for (int i = 0; works != null && i < works.length(); i++) {
            JSONObject work = works.optJSONObject(i);
            if (!LibraryStore.isPublicKind(work) || history != null && history.has(work.optString("id"))) count++;
        }
        return count;
    }

    private interface Checked { void run() throws Exception; }
    private static IOException denied(Checked operation) throws Exception {
        try { operation.run(); fail("Expected native access to be denied"); }
        catch (IOException expected) { return expected; }
        throw new AssertionError();
    }
}
