package app.mimi.player;

import android.content.Context;
import android.net.Uri;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.*;
import org.junit.*;
import org.junit.runner.RunWith;
import java.io.*;
import java.nio.file.Files;
import java.util.*;
import static org.junit.Assert.*;

/** Explicit opt-in cloud smoke test. Key is injected through stdin to private app storage, never an argument or asset. */
@RunWith(AndroidJUnit4.class)
public class SubtitlePipelineInstrumentedTest {
    Context context=InstrumentationRegistry.getInstrumentation().getTargetContext();
    @Test public void realCloudPauseResumeExportAndReuse() throws Exception {
        File keyFile=new File(context.getFilesDir(),"qa-api-key.tmp"),audio=new File(context.getFilesDir(),"qa-speech.wav");
        Assume.assumeTrue("Live test input not supplied",keyFile.exists()&&audio.exists());
        String key=read(keyFile).trim();keyFile.delete();
        AiSettings settings=new AiSettings(context);settings.update(new JSONObject().put("apiKey",key).put("maxCost",.15));
        assertTrue(settings.publicConfig().getBoolean("hasKey"));assertFalse(settings.publicConfig().toString().contains(key));assertTrue("Key roundtrip failed",key.equals(new AiSettings(context).key()));
        String persisted=read(new File(context.getFilesDir(),"ai-settings.json"));assertFalse(persisted.contains(key));
        LibraryStore store=LibraryStore.get(context);JSONObject prior=store.snapshot();String language=InstrumentationRegistry.getArguments().getString("language","ja");long duration=MediaTools.probe(context,Uri.fromFile(audio)).getLong("duration");
        JSONObject track=LibraryStore.obj("id","qa-live-speech","name","qa-speech.wav","title",language+" 短片段","uri",Uri.fromFile(audio).toString(),"duration",duration,"size",audio.length(),"format","WAV","subtitles",new JSONArray());
        track.put("delay",2.5);JSONObject project=LibraryStore.obj("id","qa-live-project","name","字幕流水线验收","tracks",new JSONArray().put(track));JSONArray projects=new JSONArray(prior.getJSONArray("projects").toString());projects.put(project);store.preference("projects",projects);
        SubtitleJobs jobs=SubtitleJobs.get(context);JSONObject enqueued=jobs.enqueue("qa-live-project","qa-live-speech","recognize");String id=enqueued.getString("id");
        try{
            jobs.observe(snapshot->{JSONArray list=snapshot.optJSONArray("jobs");for(int i=0;i<list.length();i++){JSONObject job=list.optJSONObject(i);if(id.equals(job.optString("id"))&&"translating".equals(job.optString("stage"))&&"running".equals(job.optString("status"))){jobs.observe(null);try{jobs.control(id,"pause");}catch(Exception e){throw new RuntimeException(e);}}}});
            jobs.runQueue();JSONObject paused=find(jobs.snapshot(),id);assertEquals(paused.toString(),"paused",paused.getString("status"));assertTrue(jobs.draft(id).length()>0);
            jobs.observe(null);jobs.control(id,"resume");long start=System.currentTimeMillis();jobs.runQueue();JSONObject done=find(jobs.snapshot(),id);assertEquals(done.toString(),"done",done.getString("status"));assertTrue(done.getInt("cueCount")>0);assertTrue(done.optInt("cachedChunks")>=1);
            for(String format:Arrays.asList("vtt","lrc","bilingual","original")){File file=jobs.output(id,format);assertTrue(file.length()>30);assertFalse(read(file).contains(key));}
            String chinese=read(jobs.output(id,"vtt"));assertTrue(chinese.matches("(?s).*[\\u4e00-\\u9fff].*"));
            JSONArray finalCues=jobs.draft(id);assertTrue("last speech is missing",finalCues.getJSONObject(finalCues.length()-1).getDouble("end")>duration/1000.0*.85);
            if ("true".equals(InstrumentationRegistry.getArguments().getString("boundary"))) {
                assertTrue("expected a complete caption around the upload boundary", spansBoundary(finalCues));
                java.lang.reflect.Field field = SubtitleJobs.class.getDeclaredField("jobs");
                field.setAccessible(true);
                JSONObject oldJob = find(LibraryStore.obj("jobs", field.get(jobs)), id);
                LibraryStore.put(oldJob, "asrTimelineVersion", 1);
                LibraryStore.put(oldJob, "mode", "auto");
                int cachedBefore = done.getInt("cachedChunks");
                jobs.control(id, "resegment");
                jobs.runQueue();
                JSONObject repaired = find(jobs.snapshot(), id);
                assertEquals(repaired.toString(), "done", repaired.getString("status"));
                assertEquals(2, repaired.getInt("asrTimelineVersion"));
                assertTrue(repaired.getInt("cachedChunks") > cachedBefore);
                assertEquals(done.getDouble("cost"), repaired.getDouble("cost"), 0);
                assertTrue(spansBoundary(jobs.draft(id)));
            }
            JSONObject stored=store.track("qa-live-project","qa-live-speech");assertEquals(0,stored.optDouble("delay"),0);store.subtitlePref("qa-live-project","qa-live-speech",stored.getString("selectedSub"),1.5);jobs.saveDraft(id,finalCues);assertEquals(1.5,store.track("qa-live-project","qa-live-speech").optDouble("delay"),0);
            assertEquals(3,store.track("qa-live-project","qa-live-speech").getJSONArray("subtitles").length());double cost=done.optDouble("cost");assertTrue(jobs.enqueue("qa-live-project","qa-live-speech","recognize").getBoolean("reused"));jobs.runQueue();assertEquals(cost,find(jobs.snapshot(),id).optDouble("cost"),0);
            JSONObject report=LibraryStore.obj("job",done,"pauseResume",true,"cachedAsrOnResume",true,"reuseWithoutApi",true,"encryptedKey",true,"wallMsAfterResume",System.currentTimeMillis()-start,"subtitles",jobs.draft(id));
            SubtitleJobs.writeJson(new File(context.getFilesDir(),"pipeline-report.json"),report);
        }finally{jobs.observe(null);settings.update(new JSONObject().put("clearKey",true));store.preference("projects",prior.getJSONArray("projects"));jobs.control(id,"remove");}
    }

    @Test public void previousTimelineReflowsTheRealWhisperCacheOffline() throws Exception {
        File replay = new File(context.getCacheDir(), "asr-whisper-replay.json");
        Assume.assumeTrue("Local replay fixture not supplied", replay.isFile());
        JSONArray windows = new JSONArray(read(replay));
        List<SubtitleCodec.Cue> expected = new ArrayList<>();
        for (int i = 0; i < windows.length(); i++) {
            JSONObject window = windows.getJSONObject(i);
            double offset = window.getDouble("uploadStart");
            JSONArray segments = window.getJSONObject("response").getJSONArray("segments");
            for (int j = 0; j < segments.length(); j++) {
                JSONObject part = segments.getJSONObject(j);
                double start = offset + part.getDouble("start"), end = offset + part.getDouble("end");
                double center = (start + end) / 2;
                if (center >= window.getDouble("coreStart") && center < window.getDouble("coreEnd")) {
                    expected.add(new SubtitleCodec.Cue(start, end, part.getString("text").trim()));
                }
            }
        }
        assertEquals(7, expected.size());
        long duration = windows.getJSONObject(windows.length() - 1).getLong("coreEnd") * 1000;
        String pid = "cached-replay-" + UUID.randomUUID(), tid = "track";
        JSONObject track = LibraryStore.obj("id", tid, "name", "fixture.wav", "title", "Replay fixture",
                "uri", Uri.fromFile(new File(context.getCacheDir(), pid + "-unavailable.wav")).toString(),
                "duration", duration, "subtitles", new JSONArray());
        LibraryStore store = LibraryStore.get(context);
        JSONObject originalLibrary = store.snapshot();
        File settingsFile = new File(context.getFilesDir(), "ai-settings.json");
        String settingsBefore = settingsFile.isFile() ? read(settingsFile) : null;
        SubtitleJobs jobs = SubtitleJobs.get(context);
        String id = "";
        try {
            new AiSettings(context).update(LibraryStore.obj("apiKey", "offline-replay-fixture-key",
                    "language", "ja", "maxCost", .05, "glossary", ""));
            JSONArray projects = new JSONArray(originalLibrary.getJSONArray("projects").toString());
            projects.put(LibraryStore.obj("id", pid, "name", "Replay fixture", "tracks", new JSONArray().put(track)));
            store.preference("projects", projects);
            id = jobs.enqueue(pid, tid, "auto").getString("id");
            java.lang.reflect.Field field = SubtitleJobs.class.getDeclaredField("jobs");
            field.setAccessible(true);
            JSONObject job = find(LibraryStore.obj("jobs", field.get(jobs)), id);
            LibraryStore.put(job, "status", "done");
            LibraryStore.put(job, "source", "audio");
            LibraryStore.put(job, "asrTimelineVersion", 1);
            LibraryStore.put(job, "sidecarAttempted", true);
            // Any cache miss fails the budget check before making a network request.
            LibraryStore.put(job, "cost", .05);
            JSONObject config = job.getJSONObject("config");
            String asrKey = LibraryStore.id("asr-v3#" + tid + "#" + LibraryStore.sourceFingerprint(track)
                    + "#0#" + duration + "#" + config.getString("sttModel") + "#ja");
            for (int i = 0; i < windows.length(); i++) {
                SubtitleJobs.writeJson(new File(context.getFilesDir(), "subtitle-cache/" + asrKey + "/" + i + ".json"),
                        windows.getJSONObject(i).getJSONObject("response"));
            }
            String translationKey = LibraryStore.id("translation-v3#" + config.getString("translationModel")
                    + "###" + SubtitleCodec.json(expected));
            List<SubtitleCodec.Cue> translations = new ArrayList<>();
            for (SubtitleCodec.Cue cue : expected) {
                SubtitleCodec.Cue translated = new SubtitleCodec.Cue(cue.start, cue.end, "缓存译文");
                translated.original = cue.text;
                translations.add(translated);
            }
            SubtitleJobs.writeJson(new File(context.getFilesDir(), "subtitle-cache/translations/" + translationKey + ".json"),
                    LibraryStore.obj("cues", SubtitleCodec.json(translations)));

            assertTrue(find(jobs.snapshot(true), id).optBoolean("canResegment"));
            jobs.control(id, "resegment");
            jobs.runQueue();
            JSONObject repaired = find(jobs.snapshot(true), id);
            assertEquals(repaired.toString(), "done", repaired.getString("status"));
            assertEquals(2, repaired.getInt("asrTimelineVersion"));
            assertEquals(windows.length(), repaired.getInt("cachedChunks"));
            assertEquals(.05, repaired.getDouble("cost"), 0);
            assertFalse(repaired.optBoolean("canResegment"));
            List<SubtitleCodec.Cue> actual = SubtitleCodec.parse(read(jobs.output(id, "original")), "vtt");
            assertEquals(expected.size(), actual.size());
            for (int i = 0; i < expected.size(); i++) {
                assertEquals(expected.get(i).text, actual.get(i).text);
                assertEquals(expected.get(i).start, actual.get(i).start, .001);
                assertEquals(expected.get(i).end, actual.get(i).end, .001);
            }
        } finally {
            if (!id.isEmpty()) jobs.control(id, "remove");
            store.preference("projects", originalLibrary.getJSONArray("projects"));
            if (settingsBefore == null) new android.util.AtomicFile(settingsFile).delete();
            else SubtitleJobs.writeText(settingsFile, settingsBefore);
        }
    }
    private static boolean spansBoundary(JSONArray cues) throws Exception {
        for (int index = 0; index < cues.length(); index++) {
            JSONObject cue = cues.getJSONObject(index);
            String original = cue.optString("original").toLowerCase(Locale.ROOT);
            if (cue.getDouble("start") < 30 && cue.getDouble("end") > 30
                    && original.contains("ready") && original.contains("chapter")) return true;
        }
        System.out.println("Boundary sample: " + cues);
        return false;
    }
    static String read(File file) throws Exception {return new String(Files.readAllBytes(file.toPath()),java.nio.charset.StandardCharsets.UTF_8);}
    static JSONObject find(JSONObject snapshot,String id) throws Exception {JSONArray jobs=snapshot.getJSONArray("jobs");for(int i=0;i<jobs.length();i++)if(jobs.getJSONObject(i).getString("id").equals(id))return jobs.getJSONObject(i);throw new Exception("Job missing");}
}
