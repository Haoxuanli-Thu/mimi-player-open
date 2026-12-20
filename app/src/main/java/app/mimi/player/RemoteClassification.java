package app.mimi.player;

import android.util.AtomicFile;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** The paired computer's classification can be refreshed without changing any work or audio. */
final class RemoteClassification {
    static final int MAX_BYTES = 8 * 1024 * 1024;
    static final int MAX_LABEL = 96;
    static final Pattern FACET_ID = Pattern.compile("[a-z][a-z0-9-]{0,31}");
    static final Pattern VALUE_ID = Pattern.compile("[a-z0-9_-]{1,64}");
    static final Pattern WORK_ID = Pattern.compile("[a-f0-9]{24}");
    private static final Pattern LABEL_SPACE = Pattern.compile("^[\\s\\p{Z}\\uFEFF]+|[\\s\\p{Z}\\uFEFF]+$");
    private static final Pattern LABEL_CONTROL = Pattern.compile("[\\x00-\\x1f\\x7f]");
    private static final JSONArray DEFAULT_FACETS = new JSONArray()
            .put(LibraryStore.obj("id", "series", "label", "IP／系列", "values", new JSONObject()))
            .put(LibraryStore.obj("id", "cv", "label", "CV", "values", new JSONObject()))
            .put(LibraryStore.obj("id", "topic", "label", "内容标签", "match", "all", "values", new JSONObject()));
    private static final JSONArray LEGACY_FACETS = new JSONArray()
            .put(DEFAULT_FACETS.optJSONObject(0)).put(DEFAULT_FACETS.optJSONObject(1))
            .put(LibraryStore.obj("id", "topic", "label", "玩法", "match", "all", "values", new JSONObject()))
            .put(LibraryStore.obj("id", "sound", "label", "声音内容", "values", new JSONObject()));
    static final Snapshot EMPTY = new Snapshot("", "", new JSONArray(), new JSONObject());

    private final AtomicFile file;
    private final ClassificationOutbox outbox;
    private final Map<String, Map<String, String>> rejected = new HashMap<>();
    private Snapshot base = EMPTY;
    private volatile Map<String, Snapshot> published = new HashMap<>();
    private volatile Snapshot fallback = EMPTY;

    RemoteClassification(File directory) {
        file = new AtomicFile(new File(directory, "remote-classification.json"));
        outbox = new ClassificationOutbox(directory);
    }

    synchronized void restore() {
        try (InputStream input = file.openRead()) {
            JSONObject saved = read(input);
            base = Snapshot.parse(saved, saved.optString("origin"), saved.optString("etag"));
        } catch (IOException | JSONException ignored) {
            // An unreadable cache is replaced on the next successful classification sync.
        }
        try { outbox.restore(); }
        catch (IOException | JSONException ignored) {
            // Leave the outbox intact. A later edit or sync will retry reading it.
        }
        publish();
    }

    Snapshot forOrigin(String origin) {
        if (!WORK_ID.matcher(origin).matches()) return EMPTY;
        Snapshot snapshot = published.get(origin);
        if (snapshot != null) return snapshot;
        snapshot = fallback;
        if (snapshot.origin.equals(origin)) return snapshot;
        return fallback = unclassified(origin);
    }

    boolean hasPending(String origin) {
        Snapshot snapshot = published.get(origin);
        return snapshot != null && snapshot.pending != null;
    }

    synchronized void replace(JSONObject payload, String origin, String etag) throws IOException, JSONException {
        Snapshot next = Snapshot.parse(payload, origin, etag);
        writeSnapshot(next);
        publish();
    }

    synchronized void edit(String origin, String workId, JSONArray changes) throws IOException, JSONException {
        if (!WORK_ID.matcher(origin).matches() || !WORK_ID.matcher(workId).matches()) {
            throw new IOException("此作品未连接电脑资料库");
        }
        if (changes.length() == 0 || changes.length() > ClassificationOutbox.BATCH_SIZE) {
            throw new IOException("一次最多修改 64 个分类标签");
        }
        outbox.restore();
        Snapshot snapshot = forOrigin(origin);
        List<ClassificationOutbox.Edit> edits = new ArrayList<>();
        for (int i = 0; i < changes.length(); i++) {
            JSONObject change = changes.getJSONObject(i);
            String facet = change.getString("facet"), value = change.optString("value");
            Object incomingLabel = change.get("label"), present = change.get("present");
            if (!(incomingLabel instanceof String) || !(present instanceof Boolean)) throw new IOException("分类标签无效");
            String label = trim((String) incomingLabel);
            String normalized = normalize(label);
            JSONObject definition = snapshot.facet(facet);
            if (definition == null || normalized.isEmpty() || label.length() > MAX_LABEL || LABEL_CONTROL.matcher(label).find()) {
                throw new IOException("分类标签无效");
            }

            String typed = "label-" + LibraryStore.id(normalized);
            if (value.isEmpty()) value = typed;
            if (!VALUE_ID.matcher(value).matches()) throw new IOException("分类标签无效");
            JSONObject values = definition.optJSONObject("values");
            String canonical = values.optString(value, "");
            if (canonical.isEmpty() ? !value.equals(typed) : !normalize(canonical).equals(normalized)) {
                throw new IOException("分类标签已更新，请重新选择");
            }
            String display = canonical.isEmpty() ? label : canonical;
            if (display.length() > MAX_LABEL || LABEL_CONTROL.matcher(display).find()) throw new IOException("分类标签无效");
            edits.add(new ClassificationOutbox.Edit(0, origin, workId, facet, value, display, (Boolean) present));
        }
        outbox.append(edits);
        Map<String, String> errors = rejected.get(origin);
        if (errors != null) errors.remove(workId);
        publish();
    }

    synchronized ClassificationOutbox.Batch batch(String origin) throws IOException, JSONException {
        outbox.restore();
        return outbox.batch(origin);
    }

    synchronized void acknowledge(ClassificationOutbox.Batch batch, JSONObject response, String etag)
            throws IOException, JSONException {
        if (response.getLong("ack") != batch.lastSequence()) throw new JSONException("Invalid classification acknowledgement");
        Snapshot next = Snapshot.parse(response.getJSONObject("classification"), batch.origin, etag);
        Map<String, String> errors = new HashMap<>();
        JSONArray rejectedEdits = response.optJSONArray("rejected");
        if (rejectedEdits != null) {
            Map<Long, String> bySequence = new HashMap<>();
            for (ClassificationOutbox.Edit edit : batch.edits) bySequence.put(edit.sequence, edit.workId);
            for (int i = 0; i < rejectedEdits.length(); i++) {
                JSONObject rejection = rejectedEdits.getJSONObject(i);
                String workId = bySequence.remove(rejection.getLong("seq"));
                String reason = rejection.getString("reason");
                if (workId == null || !(reason.equals("work_not_found") || reason.equals("invalid_tag"))) {
                    throw new JSONException("Invalid classification rejection");
                }
                errors.put(workId, reason);
            }
        }
        writeSnapshot(next);
        try {
            outbox.acknowledge(batch);
            Map<String, String> previous = rejected.computeIfAbsent(batch.origin, unused -> new HashMap<>());
            for (ClassificationOutbox.Edit edit : batch.edits) previous.remove(edit.workId);
            previous.putAll(errors);
        } finally {
            publish();
        }
    }

    private static String trim(String label) {
        return LABEL_SPACE.matcher(label).replaceAll("");
    }

    private static String normalize(String label) {
        return trim(Normalizer.normalize(label, Normalizer.Form.NFKC)).toLowerCase(Locale.ROOT);
    }

    private static Snapshot unclassified(String origin) {
        return new Snapshot(origin, "", DEFAULT_FACETS, new JSONObject());
    }

    private final java.util.concurrent.CopyOnWriteArraySet<Runnable> listeners = new java.util.concurrent.CopyOnWriteArraySet<>();
    void observe(Runnable observer) { listeners.add(observer); }
    void unobserve(Runnable observer) { listeners.remove(observer); }
    private void publish() {
        Map<String, Map<String, List<ClassificationOutbox.Edit>>> pending = new HashMap<>();
        for (ClassificationOutbox.Edit edit : outbox.pending()) {
            pending.computeIfAbsent(edit.origin, unused -> new HashMap<>())
                    .computeIfAbsent(edit.workId, unused -> new ArrayList<>()).add(edit);
        }
        Set<String> origins = new LinkedHashSet<>(pending.keySet());
        origins.addAll(rejected.keySet());
        if (!base.origin.isEmpty()) origins.add(base.origin);
        Map<String, Snapshot> next = new HashMap<>();
        for (String origin : origins) {
            Snapshot snapshot = origin.equals(base.origin) ? base : unclassified(origin);
            next.put(origin, snapshot.withEdits(pending.get(origin), rejected.get(origin)));
        }
        published = next;
        for (Runnable observer : listeners) observer.run();
    }

    private void writeSnapshot(Snapshot next) throws IOException {
        write(file, LibraryStore.obj("schema", 1, "origin", next.origin, "etag", next.etag,
                "facets", next.facets, "works", next.works, "mergedContentTags", next.mergedContentTags,
                "contentTagAliases", next.contentTagAliases));
        base = next;
    }

    static void write(AtomicFile file, JSONObject payload) throws IOException {
        byte[] data = payload.toString().getBytes(StandardCharsets.UTF_8);
        if (data.length > MAX_BYTES) throw new IOException("分类数据过大");
        FileOutputStream output = file.startWrite();
        try {
            output.write(data);
            file.finishWrite(output);
        } catch (IOException error) {
            file.failWrite(output);
            throw error;
        }
    }

    static JSONObject read(InputStream input) throws IOException, JSONException {
        return read(input, MAX_BYTES);
    }

    static JSONObject read(InputStream input, int limit) throws IOException, JSONException {
        byte[] data = LibraryStore.readBytes(input, limit + 1);
        if (data.length > limit) throw new IOException("分类数据过大");
        return new JSONObject(new String(data, StandardCharsets.UTF_8));
    }

    static final class Snapshot {
        final String origin;
        final String etag;
        private final JSONArray facets;
        private final JSONObject works;
        private final boolean mergedContentTags;
        private final JSONObject contentTagAliases;
        private final Map<String, List<ClassificationOutbox.Edit>> pending;
        private final Map<String, String> rejected;

        private Snapshot(String origin, String etag, JSONArray facets, JSONObject works) {
            this(origin, etag, facets, works, true, new JSONObject(), null, null);
        }

        private Snapshot(String origin, String etag, JSONArray facets, JSONObject works,
                boolean mergedContentTags, JSONObject contentTagAliases,
                Map<String, List<ClassificationOutbox.Edit>> pending, Map<String, String> rejected) {
            this.origin = origin;
            this.etag = etag;
            this.facets = facets;
            this.works = works;
            this.mergedContentTags = mergedContentTags;
            this.contentTagAliases = contentTagAliases;
            this.pending = pending;
            this.rejected = rejected == null || rejected.isEmpty() ? null : new HashMap<>(rejected);
        }

        private Snapshot withEdits(Map<String, List<ClassificationOutbox.Edit>> pending, Map<String, String> rejected) {
            return pending == null && (rejected == null || rejected.isEmpty())
                    ? this : new Snapshot(origin, etag, facets, works, mergedContentTags, contentTagAliases, pending, rejected);
        }

        private JSONObject facet(String id) {
            for (int i = 0; i < facets.length(); i++) {
                JSONObject facet = facets.optJSONObject(i);
                if (id.equals(facet.optString("id"))) return facet;
            }
            return null;
        }

        static Snapshot parse(JSONObject payload, String expectedOrigin, String etag) throws JSONException {
            String origin = payload.getString("origin");
            if (payload.optInt("schema") != 1 || !WORK_ID.matcher(origin).matches() || !expectedOrigin.equals(origin)) {
                throw new JSONException("Invalid classification schema or library");
            }

            JSONArray facets = new JSONArray();
            Map<String, JSONObject> known = new HashMap<>();
            JSONArray rawFacets = payload.getJSONArray("facets");
            for (int i = 0; i < rawFacets.length(); i++) {
                JSONObject facet = rawFacets.getJSONObject(i);
                String id = facet.getString("id");
                if (!FACET_ID.matcher(id).matches() || known.containsKey(id)) throw new JSONException("Invalid facet ID");
                JSONObject values = new JSONObject();
                JSONObject rawValues = facet.getJSONObject("values");
                for (Iterator<String> keys = rawValues.keys(); keys.hasNext();) {
                    String key = keys.next();
                    if (!VALUE_ID.matcher(key).matches()) throw new JSONException("Invalid classification value ID");
                    values.put(key, label(rawValues, key));
                }
                known.put(id, values);
                JSONObject definition = LibraryStore.obj("id", id, "label", label(facet, "label"), "values", values);
                if ("all".equals(facet.opt("match"))) definition.put("match", "all");
                facets.put(definition);
            }

            JSONObject works = new JSONObject();
            JSONObject rawWorks = payload.getJSONObject("works");
            for (Iterator<String> keys = rawWorks.keys(); keys.hasNext();) {
                String workId = keys.next();
                if (!WORK_ID.matcher(workId).matches()) throw new JSONException("Invalid work ID");
                JSONObject entry = new JSONObject();
                JSONObject rawEntry = rawWorks.getJSONObject(workId);
                for (Iterator<String> dimensions = rawEntry.keys(); dimensions.hasNext();) {
                    String id = dimensions.next();
                    JSONObject knownValues = known.get(id);
                    if (knownValues == null) throw new JSONException("Unknown facet");
                    JSONArray assigned = rawEntry.getJSONArray(id);
                    Set<String> values = new LinkedHashSet<>();
                    for (int i = 0; i < assigned.length(); i++) {
                        String value = assigned.getString(i);
                        if (!knownValues.has(value)) throw new JSONException("Unknown classification value");
                        values.add(value);
                    }
                    if (!values.isEmpty()) entry.put(id, new JSONArray(values));
                }
                if (entry.length() != 0) works.put(workId, entry);
            }
            boolean merged = Boolean.TRUE.equals(payload.opt("mergedContentTags"));
            JSONObject aliases = new JSONObject();
            if (merged && payload.has("contentTagAliases")) {
                JSONObject rawAliases = payload.getJSONObject("contentTagAliases");
                for (Iterator<String> keys = rawAliases.keys(); keys.hasNext();) {
                    String from = keys.next();
                    Object to = rawAliases.get(from);
                    if (!VALUE_ID.matcher(from).matches() || !(to instanceof String) || !VALUE_ID.matcher((String) to).matches()) {
                        throw new JSONException("Invalid content tag alias");
                    }
                    aliases.put(from, to);
                }
            }
            boolean hasThreeFacets = known.containsKey("topic") && known.containsKey("series") && known.containsKey("cv");
            JSONArray defaults = merged || hasThreeFacets ? DEFAULT_FACETS : LEGACY_FACETS;
            for (int i = 0; i < defaults.length() && facets.length() < 32; i++) {
                JSONObject definition = defaults.getJSONObject(i);
                if (!known.containsKey(definition.getString("id"))) facets.put(definition);
            }
            String validator = etag != null && etag.length() <= 256 && etag.matches("[\\x20-\\x7e]*") ? etag : "";
            return new Snapshot(origin, validator, facets, works, merged, aliases, null, null);
        }

        private static String label(JSONObject object, String key) throws JSONException {
            Object value = object.get(key);
            if (!(value instanceof String)) throw new JSONException("Invalid classification label");
            String label = trim((String) value);
            if (label.isEmpty() || label.length() > 160) throw new JSONException("Invalid classification label");
            return label;
        }

        JSONObject forVisibleWorks(JSONArray visible) {
            JSONObject assigned = new JSONObject();
            JSONObject editable = new JSONObject();
            JSONObject waiting = new JSONObject();
            JSONObject failed = new JSONObject();
            Map<String, Set<String>> used = new HashMap<>();
            Map<String, Map<String, String>> localLabels = new HashMap<>();
            for (int i = 0; !origin.isEmpty() && i < visible.length(); i++) {
                JSONObject work = visible.optJSONObject(i);
                if (work == null || !origin.equals(work.optString("remoteOrigin"))) continue;
                String workId = work.optString("remoteId"), localId = work.optString("id");
                if (localId.isEmpty() || !WORK_ID.matcher(workId).matches()) continue;
                LibraryStore.put(editable, localId, true);
                JSONObject entry = works.optJSONObject(workId);
                List<ClassificationOutbox.Edit> edits = pending == null ? null : pending.get(workId);
                if (edits != null) {
                    LibraryStore.put(waiting, localId, edits.size());
                    entry = overlay(entry, edits, localLabels);
                }
                String error = rejected == null ? null : rejected.get(workId);
                if (error != null) LibraryStore.put(failed, localId, error);
                if (entry == null || entry.length() == 0) continue;
                LibraryStore.put(assigned, localId, entry);
                for (Iterator<String> keys = entry.keys(); keys.hasNext();) {
                    String id = keys.next();
                    Set<String> values = used.computeIfAbsent(id, unused -> new LinkedHashSet<>());
                    JSONArray array = entry.optJSONArray(id);
                    for (int j = 0; j < array.length(); j++) values.add(array.optString(j));
                }
            }

            JSONArray scoped = new JSONArray();
            for (int i = 0; editable.length() != 0 && i < facets.length(); i++) {
                JSONObject facet = facets.optJSONObject(i);
                String id = facet.optString("id");
                Set<String> keys = used.get(id);
                JSONObject knownValues = facet.optJSONObject("values");
                Map<String, String> local = localLabels.get(id);
                JSONObject values = new JSONObject();
                if (keys != null) {
                    for (String key : keys) {
                        String label = knownValues.optString(key, "");
                        if (label.isEmpty() && local != null) label = local.get(key);
                        if (label != null && !label.isEmpty()) LibraryStore.put(values, key, label);
                    }
                }
                JSONObject definition = LibraryStore.copyFields(facet);
                LibraryStore.put(definition, "values", values);
                scoped.put(definition);
            }
            return LibraryStore.obj("facets", scoped, "works", assigned, "editable", editable, "mergedContentTags", mergedContentTags,
                    "pending", waiting, "rejected", failed);
        }

        private JSONObject overlay(JSONObject baseEntry, List<ClassificationOutbox.Edit> edits,
                Map<String, Map<String, String>> localLabels) {
            JSONObject result = LibraryStore.copyFields(baseEntry);
            Map<String, Map<String, String>> assignments = new LinkedHashMap<>();
            for (ClassificationOutbox.Edit edit : edits) {
                String facetId = mergedContentTags && "sound".equals(edit.facet) ? "topic" : edit.facet;
                JSONObject definition = facet(facetId);
                JSONObject known = definition == null ? new JSONObject() : definition.optJSONObject("values");
                Map<String, String> local = localLabels.computeIfAbsent(facetId, unused -> new HashMap<>());
                Map<String, String> assigned = assignments.get(facetId);
                if (assigned == null) {
                    assigned = new LinkedHashMap<>();
                    JSONArray original = result.optJSONArray(facetId);
                    for (int i = 0; original != null && i < original.length(); i++) {
                        String id = original.optString(i);
                        assigned.put(id, known.optString(id));
                    }
                    assignments.put(facetId, assigned);
                }
                String canonical = mergedContentTags && "topic".equals(facetId) ? contentValue(edit, known) : edit.value;
                String normalized = normalize(known.optString(canonical, edit.label));
                for (Iterator<Map.Entry<String, String>> tags = assigned.entrySet().iterator(); tags.hasNext();) {
                    Map.Entry<String, String> tag = tags.next();
                    if (tag.getKey().equals(canonical) || normalize(tag.getValue()).equals(normalized)) {
                        canonical = tag.getKey();
                        tags.remove();
                    }
                }
                if (edit.present) {
                    String label = known.optString(canonical, edit.label);
                    assigned.put(canonical, label);
                    if (!known.has(canonical)) local.put(canonical, label);
                }
            }
            for (Map.Entry<String, Map<String, String>> facet : assignments.entrySet()) {
                if (facet.getValue().isEmpty()) result.remove(facet.getKey());
                else LibraryStore.put(result, facet.getKey(), new JSONArray(facet.getValue().keySet()));
            }
            return result;
        }

        private String contentValue(ClassificationOutbox.Edit edit, JSONObject known) {
            String value = contentTagAliases.optString(edit.value, edit.value);
            if (known.has(value)) return value;
            String normalized = normalize(edit.label);
            for (Iterator<String> keys = known.keys(); keys.hasNext();) {
                String key = keys.next();
                if (normalize(known.optString(key)).equals(normalized)) return key;
            }
            return "label-" + LibraryStore.id(normalized);
        }
    }
}
