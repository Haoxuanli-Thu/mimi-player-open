package app.mimi.player;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.ContentResolver;
import android.content.SharedPreferences;
import android.os.FileObserver;
import android.os.SystemClock;
import android.util.Log;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import java.io.File;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class CueImportInstrumentedTest {
    private final Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
    @Rule public final TemporaryFolder temp = new TemporaryFolder(target.getCacheDir());

    private static String chapter(String path, String title) {
        return "FILE \"" + path + "\" WAVE\nTRACK 01 AUDIO\nTITLE \"" + title + "\"\nINDEX 01 00:00:00\n";
    }

    @Test public void failedCueOpenRetriesForLaterWorksInOriginalSheetOrder() throws Exception {
        File data = temp.newFolder("store");
        String prefs = "cue-open-retry-" + UUID.randomUUID();
        AtomicBoolean failNextOpen = new AtomicBoolean();
        LibraryStore store = new LibraryStore(new ContextWrapper(target) {
            @Override public File getFilesDir() { return data; }
            @Override public SharedPreferences getSharedPreferences(String name, int mode) {
                return target.getSharedPreferences(prefs, mode);
            }
            @Override public ContentResolver getContentResolver() {
                if (failNextOpen.getAndSet(false)) throw new SecurityException("provider temporarily unavailable");
                return target.getContentResolver();
            }
        }, count -> 1);
        try {
            File root = temp.newFolder("works");
            File early = new File(root, "Work0"), later = new File(root, "Work1");
            assertTrue(early.mkdir());
            assertTrue(later.mkdir());
            File audio = new CodecInstrumentedTest().sample();
            Files.copy(audio.toPath(), new File(early, "Disc.wav").toPath());
            Files.copy(audio.toPath(), new File(later, "Disc.wav").toPath());
            // Prime the audio fingerprints; the first resolver request on refresh will open 01.cue.
            assertEquals(2, store.importLocal(root, "Retry fixture", "library"));
            String firstSheet = chapter("../Work0/Disc.wav", "First")
                    + chapter("Disc.wav", "Recovered") + chapter("missing-first.wav", "Missing");
            String secondSheet = chapter("../Work0/Disc.wav", "Fallback")
                    + chapter("Disc.wav", "Alternate") + chapter("missing-second.wav", "Missing");
            Files.write(new File(later, "01.cue").toPath(), firstSheet.getBytes(StandardCharsets.UTF_8));
            Files.write(new File(later, "02.cue").toPath(), secondSheet.getBytes(StandardCharsets.UTF_8));
            failNextOpen.set(true);
            assertEquals(2, store.importLocal(root, "Retry fixture", "library"));
            assertFalse(failNextOpen.get());
            JSONArray projects = store.projects();
            assertEquals(2, projects.length());
            JSONObject work0 = projects.getJSONObject(0), work1 = projects.getJSONObject(1);
            assertEquals("Work0", work0.getString("group"));
            assertEquals("Fallback", work0.getJSONArray("tracks").getJSONObject(0).getString("title"));
            assertEquals(0, work0.getJSONArray("importIssues").length());
            assertEquals("Work1", work1.getString("group"));
            assertEquals("Recovered", work1.getJSONArray("tracks").getJSONObject(0).getString("title"));
            JSONArray issues = work1.getJSONArray("importIssues");
            assertEquals(2, issues.length());
            assertEquals("CUE 找不到音频：missing-second.wav", issues.getJSONObject(0).getString("reason"));
            assertEquals("CUE 找不到音频：missing-first.wav", issues.getJSONObject(1).getString("reason"));
        } finally {
            target.deleteSharedPreferences(prefs);
        }
    }

    @Test public void libraryReadsEachCueOnceAndPreservesCrossWorkReferences() throws Exception {
        File data = temp.newFolder("store");
        String prefs = "cue-import-" + UUID.randomUUID();
        LibraryStore store = new LibraryStore(new ContextWrapper(target) {
            @Override public File getFilesDir() { return data; }
            @Override public SharedPreferences getSharedPreferences(String name, int mode) {
                return target.getSharedPreferences(prefs, mode);
            }
        }, count -> 1);
        File root = temp.newFolder("works");
        int workCount = 8;
        File wav = new CodecInstrumentedTest().sample();
        for (int i = 0; i < workCount; i++) {
            File dir = new File(root, "Work" + i);
            assertTrue(dir.mkdir());
            Files.copy(wav.toPath(), new File(dir, "Disc.wav").toPath());
        }
        File first = new File(root, "Work0");
        File marker = new File(first, ".end");
        Files.write(marker.toPath(), new byte[]{1});
        Files.write(new File(first, "notes.txt").toPath(), new byte[]{1});
        String sheet = "TITLE \"眠れない夜のための添い寝こいしちゃん\"\n" + chapter("DISC.wav", "先頭")
                + "TRACK 02 AUDIO\nTITLE \"後半\"\nINDEX 01 00:01:00\n"
                + chapter("../wOrK1/dIsC.WaV", "別作品")
                + chapter("../../outside.wav", "Outside")
                + chapter("missing.wav", "Missing")
                + chapter("../../also-outside.wav", "Same outside diagnostic")
                + chapter("missing.wav", "Same missing diagnostic")
                + chapter("notes.txt", "Existing non-audio");
        Files.write(new File(first, "01.cue").toPath(), sheet.getBytes(Charset.forName("windows-31j")));
        Files.write(new File(first, "02.cue").toPath(), chapter("Disc.wav", "Alternate").getBytes(StandardCharsets.UTF_8));
        Files.write(new File(first, "03.cue").toPath(), "no indexed chapters".getBytes(StandardCharsets.UTF_8));

        Map<String, Integer> opens = new HashMap<>();
        CountDownLatch drained = new CountDownLatch(1);
        FileObserver observer = new FileObserver(first.getAbsolutePath(), FileObserver.OPEN | FileObserver.CLOSE_NOWRITE) {
            @Override public void onEvent(int event, String name) {
                if (event != FileObserver.OPEN || name == null) return;
                if (name.endsWith(".cue")) opens.merge(name, 1, Integer::sum);
                if (name.equals(marker.getName())) drained.countDown();
            }
        };
        observer.startWatching();
        try {
            long start = SystemClock.elapsedRealtime();
            assertEquals(workCount, store.importLocal(root, "Cross-work CUE fixture", "library"));
            long elapsed = SystemClock.elapsedRealtime() - start;
            // inotify delivers the marker after all import OPEN/CLOSE events on this directory.
            assertEquals(1, Files.readAllBytes(marker.toPath()).length);
            assertTrue("file observer did not drain", drained.await(5, TimeUnit.SECONDS));
            Log.i("MIMI-CueImport", "works=" + workCount + " opens=" + opens + " importMs=" + elapsed);
            Map<String, JSONObject> imported = new HashMap<>();
            JSONArray projects = store.projects();
            for (int i = 0; i < projects.length(); i++) {
                JSONObject work = projects.getJSONObject(i);
                imported.put(work.getString("group"), work);
            }
            for (int i = 0; i < workCount; i++) {
                JSONObject work = imported.get("Work" + i);
                assertNotNull(work);
                JSONArray tracks = work.getJSONArray("tracks");
                assertEquals(i == 0 ? 2 : 1, tracks.length());
                JSONObject track = tracks.getJSONObject(0);
                if (i <= 1) {
                    assertEquals(i == 0 ? "先頭" : "別作品", track.getString("title"));
                    assertEquals("Work0/01.cue", track.getString("cueSource"));
                    assertEquals(LibraryStore.id(track.getString("sourceId") + "#Work0/01.cue#0"), track.getString("id"));
                    assertEquals(i == 0 ? 1000 : 3000, track.getLong("clipEnd"));
                } else {
                    assertFalse(track.has("cueSource"));
                }
                JSONArray issues = work.getJSONArray("importIssues");
                assertEquals(i == 0 ? 2 : 0, issues.length());
                if (i == 0) {
                    assertEquals("後半", tracks.getJSONObject(1).getString("title"));
                    assertEquals(1000, tracks.getJSONObject(1).getLong("clipStart"));
                    assertEquals(3000, tracks.getJSONObject(1).getLong("clipEnd"));
                    assertEquals("CUE 引用了作品目录之外的文件", issues.getJSONObject(0).getString("reason"));
                    assertEquals("CUE 找不到音频：missing.wav", issues.getJSONObject(1).getString("reason"));
                }
            }
            int expected = Integer.parseInt(InstrumentationRegistry.getArguments().getString("cueExpectedOpensPerSheet", "1"));
            for (String name : Arrays.asList("01.cue", "02.cue", "03.cue")) {
                assertEquals(name, Integer.valueOf(expected), opens.get(name));
            }
        } finally {
            observer.stopWatching();
            target.deleteSharedPreferences(prefs);
        }
    }
}
