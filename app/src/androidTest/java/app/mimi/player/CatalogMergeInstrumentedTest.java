package app.mimi.player;

import android.content.Context;
import android.net.Uri;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import static app.mimi.player.LibraryStore.obj;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public class CatalogMergeInstrumentedTest {
    @Test public void legacyCatalogSurvivesRefreshAndRemoteMatch() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        LibraryStore store = LibraryStore.get(context);
        File folder = Files.createTempDirectory(context.getCacheDir().toPath(), "catalog-merge-").toFile();
        File audio = new File(folder, "01.wav");
        byte[] pcm = new byte[32000];
        // Earlier runs can leave an imported copy in this test installation.
        java.util.UUID sampleId = java.util.UUID.randomUUID();
        ByteBuffer.wrap(pcm).putLong(sampleId.getMostSignificantBits()).putLong(sampleId.getLeastSignificantBits());
        ByteBuffer wave = ByteBuffer.allocate(44 + pcm.length).order(ByteOrder.LITTLE_ENDIAN);
        wave.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(wave.capacity() - 8);
        wave.put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16).putShort((short) 1);
        wave.putShort((short) 1).putInt(16000).putInt(32000).putShort((short) 2).putShort((short) 16);
        wave.put("data".getBytes(StandardCharsets.US_ASCII)).putInt(pcm.length).put(pcm);
        Files.write(audio.toPath(), wave.array());

        String projectId = LibraryStore.id(android.net.Uri.fromFile(folder) + "#");
        store.importLocal(folder, "测试作品", "project");
        JSONObject work = store.project(projectId);
        assertNotNull(work);
        JSONObject track = work.getJSONArray("tracks").getJSONObject(0);
        String trackId = track.getString("id");
        String fingerprint = track.getString("sourceId");
        store.updateWorkCatalog(projectId, obj("shortTitle", "短标题", "titleZh", "中文标题", "titleOriginal", "原名",
                "number", "rj 123456", "tags", new JSONArray().put("睡眠").put("陪伴")));
        store.updateTrackTitle(projectId, trackId, "第一个片段");
        store.remember(projectId, trackId, 320);
        track.remove("sourceId");
        store.save();

        String remoteId = LibraryStore.id(sampleId + "-work");
        String remoteFile = LibraryStore.id(sampleId + "-file");
        JSONObject entry = obj("id", remoteFile, "sourceId", fingerprint, "version", LibraryStore.id(sampleId + "-version"),
                "name", "01.wav", "format", "wav", "size", audio.length(), "subtitles", new JSONArray());
        JSONObject catalog = obj("origin", LibraryStore.id(sampleId + "-origin"), "projects",
                new JSONArray().put(obj("id", remoteId, "name", "云端标题", "tracks", new JSONArray().put(entry))));
        store.applyRemote(catalog);
        assertCatalog(store, projectId, trackId);
        assertEquals(remoteId, store.project(projectId).getString("remoteId"));
        assertEquals(Uri.fromFile(audio).toString(), store.track(projectId, trackId).getString("uri"));

        store.importLocal(folder, "测试作品", "project");
        assertCatalog(store, projectId, trackId);
        store.applyRemote(catalog);
        assertCatalog(store, projectId, trackId);
        store.applyRemote(obj("origin", catalog.getString("origin"), "projects", new JSONArray()));
        assertCatalog(store, projectId, trackId);
        assertEquals(Uri.fromFile(audio).toString(), store.track(projectId, trackId).getString("uri"));
    }

    @Test public void removedWorkKeepsDownloadedAudioAndSubtitles() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        LibraryStore store = LibraryStore.get(context);
        RemoteLibrary remote = RemoteLibrary.get(context);
        String origin = LibraryStore.id("removed-work-origin");
        String workId = LibraryStore.id("removed-work");
        String version = LibraryStore.id("remote-test-version");
        byte[] wav = new byte[44];
        byte[] caption = "1\n00:00:00,000 --> 00:00:01,000\n离线字幕\n".getBytes(StandardCharsets.UTF_8);
        JSONObject subtitle = obj("id", LibraryStore.id("cached-subtitle"), "name", "test.srt", "format", "srt",
                "version", version, "size", caption.length);
        JSONObject saved = obj("id", LibraryStore.id("saved-audio"), "name", "saved.wav", "format", "wav",
                "version", version, "size", wav.length, "sourceId", LibraryStore.id("saved-source"),
                "subtitles", new JSONArray().put(subtitle));
        JSONObject missing = obj("id", LibraryStore.id("missing-audio"), "name", "missing.wav", "format", "wav",
                "version", version, "size", wav.length, "sourceId", LibraryStore.id("missing-source"),
                "subtitles", new JSONArray());
        JSONObject work = obj("id", workId, "name", "离线测试", "tracks", new JSONArray().put(saved).put(missing));
        store.applyRemote(obj("origin", origin, "projects", new JSONArray().put(work)));
        File cache = new File(context.getFilesDir(), "remote-media");
        Files.createDirectories(cache.toPath());
        File savedAudio = new File(cache, origin + "-" + saved.getString("id") + "-" + version + ".wav");
        File savedCaption = new File(cache, origin + "-" + subtitle.getString("id") + "-" + version + ".srt");
        try {
            Files.write(savedAudio.toPath(), wav);
            Files.write(savedCaption.toPath(), caption);
            store.applyRemote(obj("origin", origin, "projects", new JSONArray()));
            String pid = LibraryStore.id("remote:" + origin + ":" + workId);
            String tid = saved.getString("sourceId");
            assertNull(store.track(pid, missing.getString("sourceId")));
            JSONObject cached = store.track(pid, tid);
            assertNotNull(cached);
            assertEquals(Uri.fromFile(savedAudio), remote.playable(Uri.parse(cached.getString("uri"))));
            String subId = cached.getJSONArray("subtitles").getJSONObject(0).getString("id");
            assertTrue(store.readSubtitle(pid, tid, subId).contains("离线字幕"));
        } finally {
            Files.deleteIfExists(savedAudio.toPath());
            Files.deleteIfExists(savedCaption.toPath());
            store.applyRemote(obj("origin", origin, "projects", new JSONArray()));
        }
    }

    @Test public void remoteCueSharesOneSourceAndMigratesPlainResumeBothWays() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        LibraryStore store = LibraryStore.get(context);
        String origin = LibraryStore.id("cue-test-origin"), workId = LibraryStore.id("cue-test-work");
        String source = LibraryStore.id("cue-test-source"), version = LibraryStore.id("cue-version");
        JSONObject sub = obj("id", LibraryStore.id("cue-sub"),"name","disc.cue02.mimi.zh.vtt","format","vtt","size",64,"version",version);
        JSONObject file = obj("id",LibraryStore.id("cue-file"),"name","disc.wav","format","wav","size",4096,"version",version,
                "sourceId",source,"subtitles",new JSONArray().put(sub));
        JSONObject work = obj("id",workId,"name","CUE","tracks",new JSONArray().put(file));
        JSONObject catalog = obj("origin",origin,"projects",new JSONArray().put(work));
        String pid = LibraryStore.id("remote:"+origin+":"+workId);
        try {
            store.applyRemote(catalog);
            store.remember(pid,source,3810);
            file.put("chapters",new JSONArray()
                    .put(obj("id",LibraryStore.id("c1"),"number",1,"title","第一章","clipStart",0,"clipEnd",2493))
                    .put(obj("id",LibraryStore.id("c2"),"number",2,"title","第二章","clipStart",2493)));
            for (int i=0;i<2;i++) {
                store.applyRemote(catalog);
                JSONArray tracks = store.project(pid).getJSONArray("tracks");
                assertEquals(2,tracks.length());
                JSONObject one = tracks.getJSONObject(0), two = tracks.getJSONObject(1);
                assertEquals(source,one.getString("id"));
                assertEquals(LibraryStore.id("c2"),two.getString("id"));
                assertEquals(one.getString("uri"),two.getString("uri"));
                assertEquals(2493,one.getLong("duration"));
                assertTrue(!two.has("clipEnd"));
                assertEquals(0,one.getJSONArray("subtitles").length());
                assertTrue(two.getJSONArray("subtitles").getJSONObject(0).getBoolean("relative"));
                JSONObject resume=store.project(pid).getJSONObject("resume");
                assertEquals(two.getString("id"),resume.getString("trackId"));
                assertEquals(1317,resume.getLong("position"));
            }
            file.remove("chapters");
            store.applyRemote(catalog);
            assertEquals(1,store.project(pid).getJSONArray("tracks").length());
            JSONObject whole=store.project(pid).getJSONObject("resume");
            assertEquals(source,whole.getString("trackId"));
            assertEquals(3810,whole.getLong("position"));
        } finally {
            store.applyRemote(obj("origin",origin,"projects",new JSONArray()));
        }
    }

    private static void assertCatalog(LibraryStore store, String projectId, String trackId) throws Exception {
        JSONObject work = store.project(projectId);
        JSONObject catalog = work.getJSONObject("catalog");
        assertEquals("RJ123456", catalog.getString("number"));
        assertEquals("短标题", catalog.getString("shortTitle"));
        assertEquals(2, catalog.getJSONArray("tags").length());
        assertEquals("第一个片段", store.track(projectId, trackId).getString("displayTitle"));
        assertEquals(1, work.getJSONArray("tracks").length());
        assertEquals(320, work.getJSONObject("resume").getInt("position"));
    }
}
