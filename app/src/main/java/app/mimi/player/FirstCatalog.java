package app.mimi.player;

import app.mimi.player.sync.Phase;
import app.mimi.player.sync.SyncRun;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Only independent new works can be built outside the store monitor. The caller owns projectChanges. */
final class FirstCatalog {
    static final String CHECKPOINT = "firstCatalog";
    private static final int PAGE = 64;
    private static final int FIRST = 64;

    interface Published { void run() throws IOException; }

    private FirstCatalog() {}

    // A prefix is reusable only with the identical source bytes and the original ordered IDs.
    // Any new import, move or retained private history needs the full reconciliation algorithm.
    static int resume(JSONObject data, JSONArray incoming, String origin, String digest) throws Exception {
        if (incoming.length() <= FIRST || digest.isEmpty()) return -1;
        JSONObject history = data.optJSONObject("hiddenProjects");
        if (history != null && history.length() != 0) return -1;
        JSONArray local = data.getJSONArray("projects");
        int prefix = 0;
        for (int i = 0; i < local.length(); i++) {
            JSONObject work = local.getJSONObject(i);
            if ("bundled-ambient".equals(work.optString("importMode"))) continue;
            if (!digest.equals(data.optString(CHECKPOINT)) || prefix >= FIRST
                    || !"remote".equals(work.optString("importMode"))
                    || !origin.equals(work.optString("remoteOrigin"))
                    || !incoming.getJSONObject(prefix).getString("id").equals(work.optString("remoteId"))) return -1;
            prefix++;
        }
        if (prefix != 0 && prefix != FIRST) return -1;
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < incoming.length(); i++) {
            JSONObject project = incoming.getJSONObject(i);
            // Ambient files can match the built-in albums by fingerprint.
            if ("ambient".equals(project.optString("kind"))) return -1;
            String id = project.getString("id");
            if (!RemoteLibrary.id(id) || !ids.add(id)) throw new IOException("作品编号无效或重复");
        }
        return prefix;
    }

    static void importWorks(LibraryStore store, JSONArray incoming, String origin, String digest,
                            int prefix, SyncRun run, Published onFirstPage) throws Exception {
        int total = incoming.length();
        if (prefix == 0) {
            store.commitPage(page(incoming, origin, 0, FIRST), digest);
            prefix = FIRST;
        }
        onFirstPage.run();
        if (run != null) {
            run.available(prefix, store.remoteTrackCount(origin));
            run.phase(Phase.MERGE, prefix, total);
        }
        // Keep just two pages in flight. Persist the tail together to avoid quadratic JSON rewrites.
        var pool = Executors.newFixedThreadPool(2);
        JSONArray tail = new JSONArray();
        try {
            for (int i = prefix; i < total; i += PAGE * 2) {
                int start = i, middle = Math.min(total, i + PAGE), end = Math.min(total, middle + PAGE);
                Future<JSONArray> left = pool.submit(() -> page(incoming, origin, start, middle));
                Future<JSONArray> right = pool.submit(() -> page(incoming, origin, middle, end));
                append(tail, left.get());
                append(tail, right.get());
                if (run != null) run.phase(Phase.MERGE, end, total);
            }
        } catch (ExecutionException failure) {
            if (failure.getCause() instanceof Exception cause) throw cause;
            throw failure;
        } finally {
            pool.shutdownNow();
        }
        if (run != null) run.begin(Phase.SAVE);
        store.commitPage(tail, null);
    }

    private static JSONArray page(JSONArray source, String origin, int start, int end) throws Exception {
        JSONArray works = new JSONArray();
        for (int i = start; i < end; i++) {
            if (Thread.interrupted()) throw new InterruptedException();
            works.put(RemoteMerge.mergeWork(origin, source.getJSONObject(i), null));
        }
        return works;
    }

    private static void append(JSONArray target, JSONArray page) throws Exception {
        for (int i = 0; i < page.length(); i++) target.put(page.getJSONObject(i));
    }
}
