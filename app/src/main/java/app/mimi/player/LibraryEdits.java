package app.mimi.player;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

/** Sparse durable changes between full legacy library.json checkpoints. */
final class LibraryEdits extends SQLiteOpenHelper {
    private static final String NAME = "library-edits.db";
    private final java.io.File database;
    private final long initialCheckpoint;
    private long lastSequence;

    LibraryEdits(Context context, long checkpoint) {
        super(context, new java.io.File(context.getFilesDir(), NAME).getAbsolutePath(), null, 1);
        database = new java.io.File(context.getFilesDir(), NAME);
        lastSequence = initialCheckpoint = checkpoint;
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL(
                "CREATE TABLE edits (seq INTEGER PRIMARY KEY AUTOINCREMENT, work TEXT NOT NULL,"
                    + " track TEXT NOT NULL, slot TEXT NOT NULL,payload TEXT NOT NULL,"
                    + " UNIQUE(work,track,slot) ON CONFLICT REPLACE)");
        db.execSQL(
                "INSERT INTO sqlite_sequence(name,seq) VALUES('edits',?)",
                new Object[] {initialCheckpoint});
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int old, int next) {
        throw new IllegalStateException("Unknown library edit database version");
    }

    long sequence() {
        return lastSequence;
    }

    void save(String work, String track, String slot, JSONObject changes) {
        ContentValues values = new ContentValues();
        values.put("work", work);
        values.put("track", track);
        values.put("slot", slot);
        String payload = CoreTrace.json(changes::toString);
        values.put("payload", payload);
        lastSequence = getWritableDatabase().insertOrThrow("edits", null, values);
    }

    interface Apply {
        void row(String work, String track, String slot, JSONObject fields);
    }

    void restore(Apply apply) {
        if (!database.isFile()) return;
        readChanges("seq > ?", new String[]{Long.toString(initialCheckpoint)}, apply);
    }

    boolean recordedThrough(long sequence) {
        if (!database.isFile()) return false;
        return android.database.DatabaseUtils.longForQuery(getReadableDatabase(),
                "SELECT COALESCE(MAX(seq),0) FROM sqlite_sequence WHERE name='edits'", null) >= sequence;
    }

    void restorePublic(java.util.List<String> ids, Apply apply) {
        if (!database.isFile()) return;
        SQLiteDatabase db = getReadableDatabase();
        db.beginTransactionNonExclusive();
        try {
            long high = android.database.DatabaseUtils.longForQuery(db,
                    "SELECT COALESCE(MAX(seq),0) FROM sqlite_sequence WHERE name='edits'", null);
            if (high > initialCheckpoint) {
                for (int begin = 0; begin < ids.size(); begin += 250) {
                    int size = Math.min(250, ids.size() - begin);
                    String[] args = new String[size + 1];
                    args[0] = Long.toString(initialCheckpoint);
                    for (int i = 0; i < size; i++) args[i+1] = ids.get(begin+i);
                    String placeholders = String.join(",", java.util.Collections.nCopies(size, "?"));
                    readChanges("seq > ? AND work IN (" + placeholders + ")", args, apply);
                }
            }
            lastSequence = Math.max(initialCheckpoint, high);
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }

    private void readChanges(String selection, String[] args, Apply apply) {
        try (Cursor rows =
                getReadableDatabase()
                        .rawQuery(
                                "SELECT seq,work,track,slot,payload FROM edits WHERE " + selection + " ORDER BY seq", args)) {
            while (rows.moveToNext()) {
                lastSequence = rows.getLong(0);
                try {
                    apply.row(
                            rows.getString(1),
                            rows.getString(2),
                            rows.getString(3),
                            new JSONObject(rows.getString(4)));
                } catch (JSONException invalid) {
                    throw new IllegalStateException("Unreadable library edit", invalid);
                }
            }
        }
    }

    void checkpoint(long previous) {
        if (lastSequence <= previous) return;
        // If cleanup fails, the committed JSON sequence prevents stale rows from being replayed.
        try {
            getWritableDatabase()
                    .delete("edits", "seq<=?", new String[] {Long.toString(lastSequence)});
        } catch (RuntimeException failure) {
            Log.w("MimiLibrary", "Deferred edit journal cleanup", failure);
        }
    }
}
