package app.mimi.player;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Objects;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static app.mimi.player.LibraryStore.obj;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public final class ClassificationEditsInstrumentedTest {
    private static final String ORIGIN = "111111111111111111111111";
    private static final String OTHER_ORIGIN = "222222222222222222222222";
    private static final String WORK = "aaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String PRIVATE_WORK = "bbbbbbbbbbbbbbbbbbbbbbbb";
    private File directory;

    @Before public void makeDirectory() throws IOException {
        File cache = InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir();
        directory = Files.createTempDirectory(cache.toPath(), "classification-edits").toFile();
    }

    @After public void cleanDirectory() {
        for (File file : Objects.requireNonNull(directory.listFiles())) file.delete();
        directory.delete();
    }

    @Test public void keepsOfflineEditsAndTheirSequenceAfterRestartAndLostReply() throws Exception {
        RemoteClassification initial = new RemoteClassification(directory);
        assertTrue(visible(initial).getJSONObject("editable").getBoolean("work"));
        JSONArray defaults = visible(initial).getJSONArray("facets");
        assertEquals(3, defaults.length());
        assertEquals("内容标签", defaults.getJSONObject(2).getString("label"));
        initial.replace(manifest(new JSONArray().put("sleep")), ORIGIN, "\"one\"");
        initial.edit(ORIGIN, WORK, new JSONArray()
                .put(change("sleep", "伴眠", false))
                .put(change("", "　Ｎｅｗ　", true)));
        ClassificationOutbox.Batch sent = initial.batch(ORIGIN);
        JSONObject offline = visible(initial);
        JSONArray tags = offline.getJSONObject("works").getJSONObject("work").getJSONArray("topic");
        assertEquals("label-" + LibraryStore.id("new"), tags.getString(0));
        assertEquals(1, tags.length());
        assertEquals(2, offline.getJSONObject("pending").getInt("work"));
        assertFalse(offline.toString().contains("隐私标签"));

        RemoteClassification restarted = new RemoteClassification(directory);
        restarted.restore();
        assertEquals(offline.toString(), visible(restarted).toString());
        assertEquals(sent.payload.toString(), restarted.batch(ORIGIN).payload.toString());
        assertNull(restarted.batch(OTHER_ORIGIN));
        restarted.edit(OTHER_ORIGIN, WORK, new JSONArray().put(change("", "另一台电脑", true)));
        assertNotEquals(sent.payload.getString("clientId"), restarted.batch(OTHER_ORIGIN).payload.getString("clientId"));
        assertFalse(visible(restarted).toString().contains("另一台电脑"));

        // The PC committed the first upload, but its reply was lost. A later pull carries
        // the accepted tags and an independent tag added on the PC.
        JSONObject desktop = manifest(new JSONArray().put("old-id-for-new").put("rain"));
        restarted.replace(desktop, ORIGIN, "\"two\"");
        JSONArray merged = visible(restarted).getJSONObject("works").getJSONObject("work").getJSONArray("topic");
        assertEquals(2, merged.length());
        assertTrue(merged.toString().contains("old-id-for-new"));
        assertTrue(merged.toString().contains("rain"));
        ClassificationOutbox.Batch retried = restarted.batch(ORIGIN);
        assertEquals(sent.payload.toString(), retried.payload.toString());
        assertThrows(JSONException.class, () -> restarted.acknowledge(retried,
                obj("ack", retried.lastSequence() - 1, "classification", desktop), "\"two\""));
        assertEquals(2, visible(restarted).getJSONObject("pending").getInt("work"));
        restarted.acknowledge(retried, obj("ack", retried.lastSequence(), "classification", desktop), "\"two\"");

        RemoteClassification restored = new RemoteClassification(directory);
        restored.restore();
        assertNull(restored.batch(ORIGIN));
        assertNotNull(restored.batch(OTHER_ORIGIN));
        JSONObject synced = visible(restored);
        assertEquals(0, synced.getJSONObject("pending").length());
        assertTrue(synced.toString().contains("雨声"));
        assertTrue(synced.toString().contains("Ｎｅｗ"));
        assertFalse(synced.toString().contains("伴眠"));
        assertFalse(synced.toString().contains("另一台电脑"));
    }

    @Test public void pendingLegacyEditsFollowMergedIdsAcrossRestartWithoutChangingUpload() throws Exception {
        RemoteClassification classification = new RemoteClassification(directory);
        JSONObject legacy = manifest(new JSONArray().put("sleep"));
        legacy.getJSONArray("facets").put(obj("id", "sound", "label", "声音内容", "values",
                obj("old-rain", "旧雨标签", "old-wind", "旧风标签")));
        legacy.getJSONObject("works").getJSONObject(WORK).put("sound", new JSONArray().put("old-rain"));
        classification.replace(legacy, ORIGIN, "legacy");
        assertEquals(4, visible(classification).getJSONArray("facets").length());
        classification.edit(ORIGIN, WORK, new JSONArray()
                .put(obj("facet", "sound", "value", "old-rain", "label", "旧雨标签", "present", false))
                .put(obj("facet", "sound", "value", "old-wind", "label", "旧风标签", "present", true))
                .put(change("sleep", "伴眠", false)));
        String originalUpload = classification.batch(ORIGIN).payload.toString();
        JSONObject migrated = obj("schema", 1, "origin", ORIGIN, "mergedContentTags", true,
                "contentTagAliases", obj("old-rain", "rain", "old-wind", "wind", "sleep", "rest"),
                "facets", new JSONArray().put(obj("id", "topic", "label", "内容标签", "match", "all", "values",
                        obj("rain", "雨声", "wind", "风声", "rest", "入眠"))),
                "works", obj(WORK, obj("topic", new JSONArray().put("rain").put("rest"))));
        classification.replace(migrated, ORIGIN, "merged");
        RemoteClassification restarted = new RemoteClassification(directory);
        restarted.restore();
        JSONObject projected = visible(restarted);
        assertEquals(3, projected.getJSONArray("facets").length());
        assertEquals(3, projected.getJSONObject("pending").getInt("work"));
        JSONObject tags = projected.getJSONObject("works").getJSONObject("work");
        assertFalse(tags.has("sound"));
        assertEquals("[\"wind\"]", tags.getJSONArray("topic").toString());
        assertEquals("风声", projected.getJSONArray("facets").getJSONObject(0).getJSONObject("values").getString("wind"));
        ClassificationOutbox.Batch retry = restarted.batch(ORIGIN);
        assertEquals(originalUpload, retry.payload.toString());
        migrated.getJSONObject("works").getJSONObject(WORK).put("topic", new JSONArray().put("wind"));
        restarted.acknowledge(retry, obj("ack", retry.lastSequence(), "classification", migrated), "confirmed");
        assertNull(restarted.batch(ORIGIN));
        assertEquals(tags.toString(), visible(restarted).getJSONObject("works").getJSONObject("work").toString());
    }

    @Test public void acknowledgementDoesNotDropNewerOrOtherWorkEdits() throws Exception {
        RemoteClassification classification = new RemoteClassification(directory);
        classification.replace(manifest(new JSONArray().put("sleep")), ORIGIN, "\"initial\"");
        JSONArray changes = new JSONArray();
        for (int i = 0; i < ClassificationOutbox.BATCH_SIZE; i++) {
            changes.put(change("", "标签" + i, true));
        }
        classification.edit(ORIGIN, WORK, changes);
        ClassificationOutbox.Batch first = classification.batch(ORIGIN);
        assertEquals(64, first.edits.size());
        classification.edit(ORIGIN, PRIVATE_WORK, new JSONArray().put(change("", "私密新标签", true)));
        JSONObject desktop = manifest(new JSONArray().put("rain"));
        classification.acknowledge(first, obj("ack", first.lastSequence(), "classification", desktop), "\"new\"");
        assertEquals(1, classification.batch(ORIGIN).edits.size());
        JSONObject ordinary = visible(classification);
        assertEquals(0, ordinary.getJSONObject("pending").length());
        assertFalse(ordinary.toString().contains("私密新标签"));
        JSONObject privateScope = classification.forOrigin(ORIGIN).forVisibleWorks(new JSONArray()
                .put(work("private", PRIVATE_WORK, ORIGIN)));
        assertEquals(1, privateScope.getJSONObject("pending").getInt("private"));
        assertTrue(privateScope.toString().contains("私密新标签"));

        ClassificationOutbox.Batch last = classification.batch(ORIGIN);
        classification.acknowledge(last, obj("ack", last.lastSequence(), "classification", desktop,
                "rejected", new JSONArray().put(obj("seq", last.lastSequence(), "reason", "work_not_found"))), "\"new\"");
        assertNull(classification.batch(ORIGIN));
        assertFalse(visible(classification).getJSONObject("rejected").has("private"));
        assertEquals("work_not_found", classification.forOrigin(ORIGIN).forVisibleWorks(new JSONArray()
                .put(work("private", PRIVATE_WORK, ORIGIN))).getJSONObject("rejected").getString("private"));
    }

    private static JSONObject change(String id, String label, boolean present) {
        return obj("facet", "topic", "value", id, "label", label, "present", present);
    }

    private static JSONObject visible(RemoteClassification classification) {
        return classification.forOrigin(ORIGIN).forVisibleWorks(new JSONArray()
                .put(work("work", WORK, ORIGIN)).put(work("foreign", WORK, OTHER_ORIGIN)));
    }

    private static JSONObject work(String id, String remoteId, String origin) {
        return obj("id", id, "remoteId", remoteId, "remoteOrigin", origin);
    }

    private static JSONObject manifest(JSONArray visibleTags) {
        return obj("schema", 1, "origin", ORIGIN, "facets", new JSONArray()
                        .put(obj("id", "topic", "label", "玩法", "match", "all", "values",
                                obj("sleep", "伴眠", "private", "隐私标签", "old-id-for-new", "Ｎｅｗ", "rain", "雨声"))),
                "works", obj(WORK, obj("topic", visibleTags), PRIVATE_WORK, obj("topic", new JSONArray().put("private"))));
    }
}
