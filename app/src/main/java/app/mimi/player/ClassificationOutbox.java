package app.mimi.player;

import android.util.AtomicFile;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static app.mimi.player.LibraryStore.obj;

/** Ordered edits retain their identity even when delivery or acknowledgement is interrupted. */
final class ClassificationOutbox {
    static final int BATCH_SIZE = 64;
    private static final long MAX_SEQUENCE = 9_007_199_254_740_991L;
    private final AtomicFile file;
    private String clientId = UUID.randomUUID().toString().replace("-", "");
    private long lastSequence;
    private List<Edit> pending = new ArrayList<>();
    private boolean loaded;

    ClassificationOutbox(File directory) {
        file = new AtomicFile(new File(directory, "classification-edits.json"));
    }

    static final class Edit {
        final long sequence;
        final String origin, workId, facet, value, label;
        final boolean present;

        Edit(long sequence, String origin, String workId, String facet, String value, String label, boolean present) {
            this.sequence = sequence;
            this.origin = origin;
            this.workId = workId;
            this.facet = facet;
            this.value = value;
            this.label = label;
            this.present = present;
        }

        JSONObject toWire() {
            return obj("seq", sequence, "workId", workId, "facet", facet, "value", value, "label", label, "present", present);
        }

        private static Edit restore(JSONObject saved) throws JSONException {
            String origin = saved.getString("origin"), workId = saved.getString("workId");
            String facet = saved.getString("facet"), value = saved.getString("value"), label = saved.getString("label");
            long sequence = saved.getLong("seq");
            Object present = saved.get("present");
            if (!RemoteClassification.WORK_ID.matcher(origin).matches() || !RemoteClassification.WORK_ID.matcher(workId).matches()
                    || !RemoteClassification.FACET_ID.matcher(facet).matches()
                    || !RemoteClassification.VALUE_ID.matcher(value).matches()
                    || label.isEmpty() || label.length() > RemoteClassification.MAX_LABEL
                    || sequence <= 0 || sequence > MAX_SEQUENCE || !(present instanceof Boolean)) {
                throw new JSONException("Invalid saved classification edit");
            }
            return new Edit(sequence, origin, workId, facet, value, label, (Boolean) present);
        }
    }

    static final class Batch {
        final String origin;
        final List<Edit> edits;
        final JSONObject payload;

        Batch(String origin, String clientId, List<Edit> edits) {
            this.origin = origin;
            this.edits = edits;
            JSONArray changes = new JSONArray();
            for (Edit edit : edits) changes.put(edit.toWire());
            payload = obj("origin", origin, "clientId", clientId, "changes", changes);
        }

        long lastSequence() {
            return edits.get(edits.size() - 1).sequence;
        }
    }

    void restore() throws IOException, JSONException {
        if (loaded) return;
        try (InputStream stream = file.openRead()) {
            JSONObject saved = RemoteClassification.read(stream);
            String savedId = saved.getString("clientId");
            long sequence = saved.getLong("lastSequence");
            if (saved.optInt("schema") != 1 || !savedId.matches("[a-f0-9]{32}") || sequence < 0 || sequence > MAX_SEQUENCE) {
                throw new JSONException("Invalid classification outbox");
            }
            JSONArray changes = saved.getJSONArray("pending");
            List<Edit> restored = new ArrayList<>(changes.length());
            long previous = 0;
            for (int i = 0; i < changes.length(); i++) {
                Edit change = Edit.restore(changes.getJSONObject(i));
                if (change.sequence <= previous || change.sequence > sequence) throw new JSONException("Invalid classification sequence");
                restored.add(change);
                previous = change.sequence;
            }
            clientId = savedId;
            lastSequence = sequence;
            pending = restored;
        } catch (FileNotFoundException missing) {
            if (file.getBaseFile().exists()) throw missing;
        }
        loaded = true;
    }

    List<Edit> pending() {
        return pending;
    }

    void append(List<Edit> changes) throws IOException {
        List<Edit> next = new ArrayList<>(pending);
        long sequence = lastSequence;
        if (sequence > MAX_SEQUENCE - changes.size()) throw new IOException("分类同步队列已满");
        for (Edit change : changes) {
            next.add(new Edit(++sequence, change.origin, change.workId, change.facet, change.value, change.label, change.present));
        }
        save(next, sequence);
    }

    Batch batch(String origin) {
        List<Edit> batch = new ArrayList<>();
        for (Edit change : pending) {
            if (change.origin.equals(origin)) {
                batch.add(change);
                if (batch.size() == BATCH_SIZE) break;
            }
        }
        if (batch.isEmpty()) return null;
        String originClient = UUID.nameUUIDFromBytes((clientId + ":" + origin).getBytes(StandardCharsets.UTF_8))
                .toString().replace("-", "");
        return new Batch(origin, originClient, batch);
    }

    void acknowledge(Batch batch) throws IOException {
        List<Edit> next = new ArrayList<>(pending);
        next.removeIf(change -> change.origin.equals(batch.origin) && change.sequence <= batch.lastSequence());
        save(next, lastSequence);
    }

    private void save(List<Edit> next, long sequence) throws IOException {
        JSONArray changes = new JSONArray();
        for (Edit change : next) {
            JSONObject saved = change.toWire();
            LibraryStore.put(saved, "origin", change.origin);
            changes.put(saved);
        }
        RemoteClassification.write(file, obj("schema", 1, "clientId", clientId, "lastSequence", sequence, "pending", changes));
        pending = next;
        lastSequence = sequence;
    }
}
