package app.mimi.player.ui.shell

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import app.mimi.player.core.Catalog
import app.mimi.player.core.FakeMimiCore
import app.mimi.player.core.Kind
import app.mimi.player.core.Track
import app.mimi.player.core.Work
import app.mimi.player.field.render.CasePrint
import app.mimi.player.field.render.FieldLayout
import app.mimi.player.field.ui.FieldNow
import app.mimi.player.field.ui.FieldPlay
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.preloadPressResources
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CaseLabelTest {
    @get:Rule val compose = createComposeRule()

    // Actual titles from the first two albums of the public OST. Track IDs repeat across albums.
    private val beastPath = Work("1", "兽道", Kind.OST, game = "海边小镇", albumOrder = 1, favorite = true,
        tracks = listOf(Track("1", "兽之道的清晨"), Track("2", "兽之道的清晨 (变奏)"), Track("3", "妖怪兽道-静夜伊始")))
    private val village = Work("2", "人间之里", Kind.OST, game = beastPath.game, albumOrder = 2, favorite = true,
        tracks = listOf(Track("1", "阳光洒满的人类集市"), Track("2", "阳光洒满的人类集市 (变奏)")))
    private val audio = Work("audio", "Series", Kind.ASMR, favorite = true, catalog = Catalog(titleZh = "雨夜"),
        tracks = listOf(Track("1", "Opening", displayTitle = "开场"), Track("2", "Rain", displayTitle = " ")))

    @Test fun groupedSoundtracksShowSongsAndRestartNumbersPerAlbum() =
        checkCases(listOf(village, beastPath), FieldTarget.Ost, FieldTarget.Favorites)

    @Test fun hiddenShelvesShowEachTrackAndPreferItsDisplayTitle() =
        checkCases(listOf(audio), FieldTarget.Works, FieldTarget.FavoriteWorks)

    @Test fun ambientShowsTracksUnderTheAlbumHeading() =
        checkCases(listOf(audio.copy(kind = Kind.AMBIENT)), FieldTarget.Ambient)

    @Test fun liftedSpinesFollowTheSelectedTrackWithinOneAlbum() =
        checkCases(listOf(beastPath))

    private fun checkCases(works: List<Work>, vararg targets: FieldTarget) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val core = FakeMimiCore(works)
        val fonts = runBlocking {
            if (targets.firstOrNull() == FieldTarget.Works) {
                core.hidden.prepare()
                core.hidden.setupPin("123456", "123456")
            }
            preloadPressResources(context)
        }
        val snapshot = core.library.state.value
        FieldSession(context, core, null).use { session ->
            val deck = FieldDeck(session, snapshot, snapshot.space, snapshot.epoch, true)
            val navigator = Navigator()
            lateinit var flight: CaseFlight
            compose.setContent {
                PressTheme(dark = false) {
                    CompositionLocalProvider(LocalFieldDeck provides deck) {
                        CaseHost(core, navigator) { flight = requireNotNull(LocalCaseFlight.current) }
                    }
                }
            }
            for (target in targets) {
                val catalog = runBlocking { session.catalog(snapshot, target) }
                val layout = FieldLayout(catalog.prepareScene(session.memory, FieldNow(null, null, false)))
                val floor = if (target == FieldTarget.Ost) listOf("海边小镇")
                    else works.map { it.catalog.titleZh.ifBlank { it.title } }
                assertEquals(floor, layout.titles.map { it.title })
                for (work in works) for ((index, track) in work.tracks.withIndex()) {
                    val key = requireNotNull(layout.locate(work.id, track.id)?.label)
                    assertEquals(track.displayTitle.ifBlank { track.title }, key.title)
                    assertEquals(index + 1, key.number)
                }
            }
            for (work in works) for ((index, track) in work.tracks.withIndex()) {
                val request = FieldPlay(work.id, track.id, true)
                compose.runOnIdle { flight.selection = request }
                compose.waitUntil(10_000) {
                    compose.runOnIdle { flight.prepared?.request == request }
                }
                val assets = requireNotNull(flight.prepared)
                val song = track.displayTitle.ifBlank { track.title }
                val album = work.catalog.titleZh.ifBlank { work.title }
                val tint = work.pressingTint().colors(false).tint.toArgb()
                val expected = CasePrint(null, song, tint, trackIndex = index, serif = fonts.serif)
                assertTrue("Lifted spine should read $song", expected.spine.sameAs(assets.print.spine))
                assertTrue("Tray should read $song", expected.tray.sameAs(assets.print.tray))
                val booklet = CasePrint(null, album, tint, tracks = work.tracks, trackIndex = index, serif = fonts.serif)
                assertTrue("Booklet should read $album", booklet.liner.sameAs(assets.print.liner))
                assertEquals(album, assets.model.disc?.spec?.album)
                assertEquals(song, assets.model.title)
            }
        }
    }
}
