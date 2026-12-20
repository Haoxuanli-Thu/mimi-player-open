package app.mimi.player;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import static app.mimi.player.LibraryStore.obj;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;

public class RemoteClassificationTest {
    private static final String ORIGIN = "111111111111111111111111";
    private static final String FOREIGN_ORIGIN = "222222222222222222222222";
    private static final String PUBLIC_WORK = "aaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String PRIVATE_WORK = "bbbbbbbbbbbbbbbbbbbbbbbb";

    @Test public void projectsSeveralFacetsOntoLocalIdsWithoutLeakingPrivateOnlyLabels() throws Exception {
        RemoteClassification.Snapshot snapshot = RemoteClassification.Snapshot.parse(manifest(), ORIGIN, "\"catalogue-1\"");
        JSONObject visible = snapshot.forVisibleWorks(new JSONArray()
                .put(work("offline-merged-id", ORIGIN, PUBLIC_WORK))
                .put(work("other-library", FOREIGN_ORIGIN, PUBLIC_WORK)));

        JSONObject works = visible.getJSONObject("works");
        assertEquals(1, works.length());
        JSONObject classification = works.getJSONObject("offline-merged-id");
        assertEquals("asleep", classification.getJSONArray("topic").getString(0));
        assertEquals("voice-a", classification.getJSONArray("cv").getString(0));

        JSONArray facets = visible.getJSONArray("facets");
        assertEquals(4, facets.length());
        JSONObject topics = facets.getJSONObject(0).getJSONObject("values");
        assertEquals("all", facets.getJSONObject(0).getString("match"));
        assertFalse(facets.getJSONObject(1).has("match"));
        assertEquals("series", facets.getJSONObject(2).getString("id"));
        assertEquals("sound", facets.getJSONObject(3).getString("id"));
        assertEquals(0, facets.getJSONObject(3).getJSONObject("values").length());
        assertEquals("伴眠", topics.getString("asleep"));
        assertFalse(topics.has("private-genre"));
        assertFalse(visible.toString().contains("隐藏题材"));
        assertEquals("\"catalogue-1\"", snapshot.etag);
    }

    @Test public void declaredThreeFacetsStayThreeWithOrWithoutMigrationMarker() throws Exception {
        JSONObject payload = manifest();
        JSONArray raw = payload.getJSONArray("facets");
        raw.getJSONObject(0).put("label", "内容标签");
        raw.put(obj("id", "series", "label", "IP／系列", "values", new JSONObject()));
        for (int i = 0; i < 2; i++) {
            if (i == 1) payload.put("mergedContentTags", true);
            JSONObject visible = RemoteClassification.Snapshot.parse(payload, ORIGIN, "")
                    .forVisibleWorks(new JSONArray().put(work("local", ORIGIN, PUBLIC_WORK)));
            assertEquals(i == 1, visible.getBoolean("mergedContentTags"));
            JSONArray projected = visible.getJSONArray("facets");
            assertEquals(3, projected.length());
            assertEquals("内容标签", projected.getJSONObject(0).getString("label"));
            assertEquals("all", projected.getJSONObject(0).getString("match"));
        }
    }

    @Test public void unrecognizedAndExplicitAnyPoliciesKeepTheDefaultShape() throws Exception {
        JSONObject payload = manifest();
        JSONArray rawFacets = payload.getJSONArray("facets");
        rawFacets.getJSONObject(0).put("match", "future");
        rawFacets.getJSONObject(1).put("match", "any");

        JSONArray facets = RemoteClassification.Snapshot.parse(payload, ORIGIN, "")
                .forVisibleWorks(new JSONArray().put(work("local-id", ORIGIN, PUBLIC_WORK)))
                .getJSONArray("facets");
        assertFalse(facets.getJSONObject(0).has("match"));
        assertFalse(facets.getJSONObject(1).has("match"));
    }

    @Test public void staleOrMalformedClassificationCannotReplaceAValidProjection() throws Exception {
        JSONObject payload = manifest();
        assertThrows(JSONException.class, () -> RemoteClassification.Snapshot.parse(payload, FOREIGN_ORIGIN, ""));
        assertThrows(JSONException.class, () -> RemoteClassification.Snapshot.parse(payload.put("schema", 2), ORIGIN, ""));
        payload.put("schema", 1);
        payload.getJSONObject("works").getJSONObject(PUBLIC_WORK).put("cv", new JSONArray().put("missing-value"));
        assertThrows(JSONException.class, () -> RemoteClassification.Snapshot.parse(payload, ORIGIN, ""));
    }

    @Test public void emptySnapshotSupportsRemovingAllClassification() throws Exception {
        JSONObject payload = obj("schema", 1, "origin", ORIGIN, "facets", new JSONArray(), "works", new JSONObject());
        JSONObject visible = RemoteClassification.Snapshot.parse(payload, ORIGIN, "")
                .forVisibleWorks(new JSONArray().put(work("local-id", ORIGIN, PUBLIC_WORK)));
        assertEquals(4, visible.getJSONArray("facets").length());
        assertEquals("topic", visible.getJSONArray("facets").getJSONObject(2).getString("id"));
        assertEquals("all", visible.getJSONArray("facets").getJSONObject(2).getString("match"));
        assertEquals(0, visible.getJSONObject("works").length());
    }

    private static JSONObject manifest() {
        return obj("schema", 1, "origin", ORIGIN,
                "facets", new JSONArray()
                        .put(obj("id", "topic", "label", "玩法", "match", "all", "values", obj("asleep", "伴眠", "private-genre", "隐藏题材")))
                        .put(obj("id", "cv", "label", "CV", "values", obj("voice-a", "CV A", "voice-b", "CV B"))),
                "works", obj(PUBLIC_WORK, obj("topic", new JSONArray().put("asleep"), "cv", new JSONArray().put("voice-a")),
                        PRIVATE_WORK, obj("topic", new JSONArray().put("private-genre"), "cv", new JSONArray().put("voice-b"))));
    }

    private static JSONObject work(String id, String origin, String remoteId) {
        return obj("id", id, "remoteOrigin", origin, "remoteId", remoteId);
    }
}
