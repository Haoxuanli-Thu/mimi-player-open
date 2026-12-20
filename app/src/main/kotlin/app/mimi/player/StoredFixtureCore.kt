package app.mimi.player

import android.content.Context
import android.os.SystemClock
import app.mimi.player.core.Artwork
import app.mimi.player.core.FakeMimiCore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Deterministic QA rows backed only by the three public, app-bundled LibraryStore covers. */
suspend fun storedFixtureCore(context: Context): FakeMimiCore =
    withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val store = LibraryStore.get(app)
        store.installBundledAmbient()
        val access = HiddenAccess(store)
        val bySource =
            listOf("rain", "shore", "room").associate { slug ->
                val id = "mimi-ambient/$slug"
                val work = requireNotNull(store.project(id))
                check(work.optString("importMode") == "bundled-ambient")
                val ref = work.optString("cover")
                "ambient/$slug.png" to Artwork(id, ref, 0, ref.hashCode().toLong())
            }
        val byRef = bySource.values.associateBy { it.reference }
        val works =
            FakeMimiCore.fixture().map { work ->
                work.copy(cover = bySource[work.cover]?.reference.orEmpty())
            }
        FakeMimiCore(works, SystemClock::elapsedRealtimeNanos) { ref ->
            withContext(Dispatchers.IO) {
                byRef[ref]?.let { NativeCatalog.readArtwork(app, access, it) }
            }
        }
    }
