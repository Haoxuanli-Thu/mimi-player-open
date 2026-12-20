package app.mimi.player;

import android.content.ComponentName;
import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import androidx.media3.common.Player;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionToken;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.google.common.util.concurrent.ListenableFuture;
import java.io.File;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class ListeningStatsInstrumentedTest {
    private final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    private final LibraryStore store = LibraryStore.get(context);

    @Test public void upgradePreservesListeningAcrossLegacyScopes() throws Exception {
        String filename = "stats-upgrade-" + UUID.randomUUID();
        long today = LocalDate.now().toEpochDay();
        try (ListeningStats stats = new ListeningStats(context, filename)) {
            try (SQLiteDatabase legacy = context.openOrCreateDatabase(filename, Context.MODE_PRIVATE, null)) {
                legacy.execSQL("CREATE TABLE listening (scope INTEGER, day INTEGER, track TEXT, milliseconds INTEGER, PRIMARY KEY(scope, day, track))");
                legacy.execSQL("CREATE TABLE manual (scope INTEGER, day INTEGER, count INTEGER, PRIMARY KEY(scope, day))");
                legacy.execSQL("INSERT INTO listening VALUES(0, ?, 'legacy:track', 6200)", new Object[]{today});
                legacy.execSQL("INSERT INTO manual VALUES(0, ?, 2), (1, ?, 1), (0, ?, 1)",
                        new Object[]{today - 1, today - 1, today});
                legacy.setVersion(1);
            }
            JSONObject listening = stats.snapshot(store, true, "all");
            assertEquals(6200, listening.getLong("milliseconds"));
            assertEquals(1, listening.getLong("tracks"));
            assertEquals(0, listening.getJSONArray("top").length());
            assertFalse(listening.has("manual"));
            assertEquals(0, stats.snapshot(store, false, "all").getLong("milliseconds"));
        } finally {
            context.deleteDatabase(filename);
        }
    }

    @Test public void rankingReturnsOnlyTheFirstTenVisibleWorksInScoreOrder() throws Exception {
        String filename = "stats-rank-" + UUID.randomUUID();
        JSONObject prior = store.snapshot();
        long today = LocalDate.now().toEpochDay();
        try (ListeningStats stats = new ListeningStats(context, filename)) {
            JSONArray works = new JSONArray();
            SQLiteDatabase db = stats.getWritableDatabase();
            for (int i = 1; i <= 12; i++) {
                String id = "rank-fixture-" + i;
                works.put(LibraryStore.obj("id", id, "kind", "ost", "name", id, "tracks", new JSONArray()));
                db.execSQL("INSERT INTO work_plays VALUES(0, ?, ?, ?)", new Object[]{today, id, i});
            }
            db.execSQL("INSERT INTO work_plays VALUES(1, ?, 'rank-fixture-12', 4)", new Object[]{today});
            store.preference("projects", works);
            store.setHidden("rank-fixture-12", true);
            JSONArray top = stats.snapshot(store, false, "today").getJSONArray("top");
            assertEquals(10, top.length());
            assertEquals("rank-fixture-11", top.getJSONObject(0).getString("id"));
            assertEquals(11, top.getJSONObject(0).getInt("count"));
            assertEquals("rank-fixture-2", top.getJSONObject(9).getString("id"));
            assertFalse(top.toString().contains("rank-fixture-12"));
            JSONArray hidden = stats.snapshot(store, true, "today").getJSONArray("top");
            assertEquals(1, hidden.length());
            assertEquals("rank-fixture-12", hidden.getJSONObject(0).getString("id"));
            assertEquals(4, hidden.getJSONObject(0).getInt("count"));
        } finally {
            restoreLibrary(prior);
            context.deleteDatabase(filename);
        }
    }

    @Test public void workCountsOnceThroughAutomaticNextPauseAndSeekAndCanRestart() throws Exception {
        JSONObject prior = store.snapshot();
        String id = "stats-session-" + UUID.randomUUID();
        SessionInstrumentedTest driver = new SessionInstrumentedTest();
        ListeningStats stats = ListeningStats.get(context);
        AtomicReference<ListenableFuture<MediaController>> connection = new AtomicReference<>();
        MediaController[] controller = {null};
        File source = new File(context.getCacheDir(), "stats-silent.wav");
        byte[] samples = Files.readAllBytes(new CodecInstrumentedTest().sample().toPath());
        Arrays.fill(samples, 44, samples.length, (byte) 0);
        Files.write(source.toPath(), samples);
        String uri = Uri.fromFile(source).toString();
        JSONArray tracks = new JSONArray();
        for (String track : List.of("first", "second")) tracks.put(LibraryStore.obj(
                "id", track, "title", track, "uri", uri, "duration", 3000, "subtitles", new JSONArray()));
        try {
            JSONArray works = prior.getJSONArray("projects");
            JSONArray expanded = new JSONArray(works.toString());
            expanded.put(LibraryStore.obj("id", id, "kind", "ost", "name", "Stats playback fixture", "tracks", tracks));
            store.preference("projects", expanded);
            driver.main(() -> connection.set(new MediaController.Builder(context,
                    new SessionToken(context, new ComponentName(context, PlaybackService.class))).buildAsync()));
            controller[0] = connection.get().get(15, TimeUnit.SECONDS);
            driver.main(() -> {
                PlaybackService.instance.player.setRepeatMode(Player.REPEAT_MODE_OFF);
                PlaybackService.instance.player.setPlaybackSpeed(1);
                playFirst(id);
            });
            driver.until("automatic second track", () -> playingAt(1, 1100));
            driver.main(() -> PlaybackService.instance.player.pause());
            assertEquals(1, countPlays(stats, id));
            driver.main(() -> {
                PlaybackService.instance.player.seekTo(400);
                PlaybackService.instance.player.play();
            });
            driver.until("resume after a seek", () -> playingAt(1, 1600));
            driver.main(() -> PlaybackService.instance.player.pause());
            assertEquals(1, countPlays(stats, id));
            driver.main(() -> playFirst(id));
            driver.until("explicit restart", () -> playingAt(0, 1800));
            driver.main(() -> PlaybackService.instance.player.pause());
            assertEquals(2, countPlays(stats, id));
        } finally {
            driver.main(() -> {
                if (controller[0] != null) controller[0].release();
                if (PlaybackService.instance != null) {
                    PlaybackService.instance.player.stop();
                    PlaybackService.instance.player.clearMediaItems();
                }
            });
            stats.worker.submit(() -> {
                SQLiteDatabase db = stats.getWritableDatabase();
                db.delete("listening", "track LIKE ?", new String[]{id + ":%"});
                db.delete("work_plays", "work = ?", new String[]{id});
            }).get(5, TimeUnit.SECONDS);
            restoreLibrary(prior);
            Files.deleteIfExists(source.toPath());
        }
    }

    private void restoreLibrary(JSONObject snapshot) {
        for (String key : List.of("projects", "last", "hiddenLast", "hiddenProjects")) {
            store.preference(key, snapshot.opt(key));
        }
    }

    private long countPlays(ListeningStats stats, String id) throws Exception {
        JSONObject result = stats.worker.submit(() -> stats.snapshot(store, false, "today")).get(5, TimeUnit.SECONDS);
        JSONArray top = result.getJSONArray("top");
        for (int index = 0; index < top.length(); index++) {
            JSONObject work = top.getJSONObject(index);
            if (id.equals(work.getString("id"))) return work.getLong("count");
        }
        return 0;
    }

    private static boolean playingAt(int index, long position) {
        // The controller may still expose the old position just after a queue seek.
        Player player = PlaybackService.instance.player;
        return player.isPlaying() && player.getCurrentMediaItemIndex() == index
                && player.getCurrentPosition() >= position;
    }

    private static void playFirst(String id) {
        try {
            PlaybackService.instance.load(id, "first", 0, true);
        } catch (Exception failure) {
            throw new AssertionError(failure);
        }
    }
}
