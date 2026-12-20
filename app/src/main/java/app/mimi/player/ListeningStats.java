package app.mimi.player;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.util.Log;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

final class ListeningStats extends SQLiteOpenHelper {
    private static ListeningStats instance;
    final ExecutorService worker = Executors.newSingleThreadExecutor();

    static synchronized ListeningStats get(Context context) {
        if (instance == null) instance = new ListeningStats(context.getApplicationContext(), "listening-stats.db");
        return instance;
    }

    void migrateOnLaunch(Context context) {
        Context app = context.getApplicationContext();
        worker.execute(() -> {
            try {
                removeRetiredData(app);
            } catch (RuntimeException failure) {
                Log.e("ListeningStats", "Statistics upgrade will retry on next launch", failure);
            }
        });
    }

    private void removeRetiredData(Context app) {
        var migrations = app.getSharedPreferences("mimi-migrations", Context.MODE_PRIVATE);
        if (migrations.getBoolean("stats-v5", false)) return;
        if (app.getDatabasePath(getDatabaseName()).exists()) {
            SQLiteDatabase db = getWritableDatabase();
            // Checkpoint before rebuilding, then truncate the frames written by VACUUM.
            if (!checkpoint(db)) return;
            db.execSQL("VACUUM");
            if (!checkpoint(db)) return;
        }
        // Only dedicated files may be deleted. Never clear shared playback or security settings.
        for (String name : new String[]{"private-records", "private-stats", "hidden-records"}) {
            String database = name + ".db";
            if (app.getDatabasePath(database).exists() && !app.deleteDatabase(database)) return;
            if (!app.deleteSharedPreferences(name)) return;
        }
        migrations.edit().putBoolean("stats-v5", true).commit();
    }

    private static boolean checkpoint(SQLiteDatabase db) {
        if (!db.isWriteAheadLoggingEnabled()) return true;
        try (Cursor result = db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null)) {
            return result.moveToFirst() && result.getInt(0) == 0;
        }
    }

    ListeningStats(Context context, String filename) {
        super(context, filename, null, 5);
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE listening (scope INTEGER NOT NULL, day INTEGER NOT NULL, track TEXT NOT NULL,"
                + " milliseconds INTEGER NOT NULL, PRIMARY KEY(scope, day, track))");
        createWorkPlayTable(db);
    }

    private static void createWorkPlayTable(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE work_plays (scope INTEGER NOT NULL, day INTEGER NOT NULL, work TEXT NOT NULL,"
                + " plays INTEGER NOT NULL, PRIMARY KEY(scope, day, work))");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 5) {
            // The database also contains listening totals and rankings. Erase only retired data.
            android.database.DatabaseUtils.longForQuery(db, "PRAGMA secure_delete=ON", null);
            db.execSQL("DROP TABLE IF EXISTS private_events");
            db.execSQL("DROP TABLE IF EXISTS private_history");
            db.execSQL("DROP TABLE IF EXISTS manual");
        }
        if (oldVersion < 3) {
            createWorkPlayTable(db);
        }
        if (oldVersion < 4) {
            // Before OST and ambient were introduced, both listening scopes only contained ASMR.
            migrateLegacyScope(db, "listening", "track", "milliseconds");
            migrateLegacyScope(db, "work_plays", "work", "plays");
        }
    }

    private static void migrateLegacyScope(SQLiteDatabase db, String table, String item, String total) {
        db.execSQL("INSERT OR IGNORE INTO " + table + " SELECT 1, day, " + item + ", 0 FROM " + table
                + " WHERE scope = 0");
        db.execSQL("UPDATE " + table + " SET " + total + " = " + total + " + COALESCE((SELECT old." + total
                + " FROM " + table + " old WHERE old.scope = 0 AND old.day = " + table + ".day AND old."
                + item + " = " + table + "." + item + "), 0) WHERE scope = 1");
        db.execSQL("DELETE FROM " + table + " WHERE scope = 0");
    }

    void record(boolean hidden, long day, String track, long milliseconds, boolean newWorkPlay) {
        worker.execute(() -> {
            try {
                SQLiteDatabase db = getWritableDatabase();
                int scope = hidden ? 1 : 0;
                db.beginTransaction();
                try {
                    db.execSQL("INSERT OR IGNORE INTO listening(scope, day, track, milliseconds) VALUES (?, ?, ?, 0)",
                            new Object[]{scope, day, track});
                    db.execSQL("UPDATE listening SET milliseconds = milliseconds + ?"
                                    + " WHERE scope = ? AND day = ? AND track = ?",
                            new Object[]{milliseconds, scope, day, track});
                    if (newWorkPlay) {
                        String work = track.substring(0, track.indexOf(':'));
                        Object[] key = {scope, day, work};
                        db.execSQL("INSERT OR IGNORE INTO work_plays VALUES (?, ?, ?, 0)", key);
                        db.execSQL("UPDATE work_plays SET plays = plays + 1 WHERE scope = ? AND day = ? AND work = ?", key);
                    }
                    db.setTransactionSuccessful();
                } finally {
                    db.endTransaction();
                }
            } catch (RuntimeException error) {
                Log.w("MIMI", "Unable to save listening statistics", error);
            }
        });
    }

    private static long firstDay(String period, long today) {
        if ("today".equals(period)) return today;
        if ("week".equals(period)) return today - 6;
        if ("month".equals(period)) return LocalDate.ofEpochDay(today).withDayOfMonth(1).toEpochDay();
        return Long.MIN_VALUE;
    }

    JSONObject snapshot(LibraryStore store, boolean hidden, String period) {
        long today = LocalDate.now().toEpochDay();
        String[] range = {hidden ? "1" : "0", Long.toString(firstDay(period, today)), Long.toString(today)};
        SQLiteDatabase db = getReadableDatabase();
        long listened;
        long tracks;
        try (Cursor row = db.rawQuery("SELECT COALESCE(SUM(total), 0), COUNT(CASE WHEN total >= 1000 THEN 1 END)"
                + " FROM (SELECT SUM(milliseconds) AS total FROM listening WHERE scope = ? AND day BETWEEN ? AND ? GROUP BY track)",
                range)) {
            row.moveToFirst();
            listened = row.getLong(0);
            tracks = row.getLong(1);
        }
        return LibraryStore.obj("milliseconds", listened, "tracks", tracks, "top", workRanking(db, store, hidden, range));
    }

    private static JSONArray workRanking(SQLiteDatabase db, LibraryStore store, boolean hidden, String[] range) {
        final Set<String> visibleWorks = new HashSet<>();
        synchronized (store) {
            JSONArray projects = store.projects();
            for (int i = 0; i < projects.length(); i++) {
                String id = projects.optJSONObject(i).optString("id");
                if (store.isHidden(id) == hidden) visibleWorks.add(id);
            }
        }
        JSONArray top = new JSONArray();
        try (Cursor row = db.rawQuery("SELECT work, SUM(plays) AS total FROM work_plays"
                + " WHERE scope = ? AND day BETWEEN ? AND ? GROUP BY work"
                + " ORDER BY total DESC, MAX(day) DESC, work", range)) {
            while (top.length() < 10 && row.moveToNext()) {
                String id = row.getString(0);
                if (visibleWorks.contains(id)) top.put(LibraryStore.obj("id", id, "count", row.getLong(1)));
            }
        }
        return top;
    }
}
