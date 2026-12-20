package app.mimi.player

import android.content.Context
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteDatabase
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class ListeningUpgradeTest {
    private val marker = "retired-event-6d068acf504c"
    private val app: Context get() = RuntimeEnvironment.getApplication()

    private val stats by lazy { ListeningStats(app, "listening-stats.db") }

    @After fun close() {
        stats.worker.shutdownNow()
        stats.close()
    }

    private fun launch() {
        stats.migrateOnLaunch(app)
        stats.worker.submit {}.get(10, TimeUnit.SECONDS)
        assertTrue(app.getSharedPreferences("mimi-migrations", 0).getBoolean("stats-v5", false))
    }

    private fun SQLiteDatabase.number(sql: String) = DatabaseUtils.longForQuery(this, sql, null)

    private fun seed(version: Int) {
        app.openOrCreateDatabase("listening-stats.db", 0, null).use { db ->
            db.execSQL("CREATE TABLE listening(scope INTEGER, day INTEGER, track TEXT, milliseconds INTEGER, PRIMARY KEY(scope,day,track))")
            db.execSQL("INSERT INTO listening VALUES(0,1,'a',6500),(1,1,'a',2200)")
            if (version == 1) {
                db.execSQL("CREATE TABLE manual(scope INTEGER, day INTEGER, count INTEGER)")
                db.execSQL("INSERT INTO manual VALUES(1,1,10)")
            } else {
                db.execSQL("CREATE TABLE private_history(day INTEGER PRIMARY KEY, count INTEGER)")
                db.execSQL("CREATE TABLE private_events(day INTEGER, at INTEGER, volume_tenths INTEGER)")
                db.execSQL("CREATE INDEX private_events_by_day ON private_events(day,at)")
                db.execSQL("INSERT INTO private_history VALUES(1,2)")
                db.execSQL("INSERT INTO private_events VALUES(1,?,3)", arrayOf(marker))
                db.execSQL("CREATE TABLE work_plays(scope INTEGER, day INTEGER, work TEXT, plays INTEGER, PRIMARY KEY(scope,day,work))")
                db.execSQL("INSERT INTO work_plays VALUES(0,1,'b',3),(1,1,'c',4)")
            }
            db.version = version
        }
    }

    private fun verifyTables(): SQLiteDatabase {
        val db = stats.writableDatabase
        assertEquals(5, db.version)
        assertEquals(0L, db.number("SELECT count(*) FROM sqlite_master WHERE name LIKE 'private_%' OR name='manual'"))
        return db
    }

    @Test fun firstLaunchPreservesBothListeningScopesAndUnrelatedFiles() {
        seed(4)
        val file = app.getDatabasePath("listening-stats.db")
        fun hasMarker(bytes: ByteArray) = bytes.toString(Charsets.ISO_8859_1).contains(marker)
        assertTrue("Fixture missing from main database", hasMarker(file.readBytes()))
        val unrelated = app.getSharedPreferences("player-controls", 0)
        unrelated.edit().putBoolean("clickSounds", true).commit()
        app.openOrCreateDatabase("library-edits.db", 0, null).use {
            it.execSQL("CREATE TABLE sentinel(value INTEGER)")
            it.execSQL("INSERT INTO sentinel VALUES(73)")
        }
        val retired = "private-stats"
        app.getSharedPreferences(retired, 0).edit().putInt("count", 2).commit()
        app.openOrCreateDatabase("$retired.db", 0, null).use { it.execSQL("CREATE TABLE old(value INTEGER)") }
        launch()
        val db = verifyTables()
        for (suffix in listOf("", "-wal", "-journal", "-shm")) {
            val part = java.io.File(file.path + suffix)
            if (part.exists()) assertFalse("Retired bytes remain in ${part.name}", hasMarker(part.readBytes()))
        }
        assertEquals(2L, db.number("SELECT count(*) FROM listening"))
        assertEquals(2L, db.number("SELECT count(*) FROM work_plays"))
        assertEquals(6500L, db.number("SELECT milliseconds FROM listening WHERE scope=0 AND track='a'"))
        assertEquals(2200L, db.number("SELECT milliseconds FROM listening WHERE scope=1 AND track='a'"))
        assertEquals(3L, db.number("SELECT plays FROM work_plays WHERE scope=0 AND work='b'"))
        assertEquals(4L, db.number("SELECT plays FROM work_plays WHERE scope=1 AND work='c'"))
        assertTrue(app.getSharedPreferences(retired, 0).all.isEmpty())
        assertFalse(app.getDatabasePath("$retired.db").exists())
        assertTrue(unrelated.getBoolean("clickSounds", false))
        app.openOrCreateDatabase("library-edits.db", 0, null).use {
            assertEquals(73L, it.number("SELECT value FROM sentinel"))
        }
        val schema = db.number("PRAGMA schema_version")
        launch()
        assertEquals(schema, db.number("PRAGMA schema_version"))
    }

    @Test fun legacyUpgradeStillCombinesPreMusicListeningScopes() {
        seed(1)
        launch()
        val db = verifyTables()
        assertEquals(8700L, db.number("SELECT milliseconds FROM listening WHERE scope=1 AND track='a'"))
        assertEquals(0L, db.number("SELECT count(*) FROM listening WHERE scope=0"))
        assertEquals(0L, db.number("SELECT count(*) FROM work_plays"))
    }

    @Test fun freshInstallDoesNotCreateRetiredTables() {
        launch()
        val db = verifyTables()
        assertEquals(0L, db.number("SELECT count(*) FROM listening"))
        assertEquals(0L, db.number("SELECT count(*) FROM work_plays"))
    }
}
