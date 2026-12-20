package app.mimi.player.ui.queue

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import app.mimi.player.ui.press.PressPrint
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.SleevePrint
import app.mimi.player.ui.press.awaitPressSurfaceBakes
import app.mimi.player.ui.press.preloadPressResources
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w424dp-h924dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorkMenuCaptureTest {
    @get:Rule val compose = createComposeRule()

    @Test fun light() = capture(false)
    @Test fun dark() = capture(true)

    private fun capture(dark: Boolean) {
        val stage = System.getenv("MIMI_MENU_CAPTURE") ?: return
        val folder = File(System.getenv("MIMI_BUILD_ROOT"), "${System.getenv("AO_SESSION_ID")}/$stage")
        folder.mkdirs()
        runBlocking { preloadPressResources(ApplicationProvider.getApplicationContext<Context>()) }
        lateinit var sheet: PaperSheetState
        compose.setContent {
            PressTheme(dark) {
                sheet = rememberPaperSheetState()
                Box(Modifier.fillMaxSize().background(PressTheme.colors.canvas)) { PaperSheetHost(sheet) }
            }
        }
        compose.mainClock.autoAdvance = false
        compose.runOnIdle {
            sheet.show("作品选项") {
                WorkMenuSheet(
                    "雨夜的列车", "26 轨 · 1:26:30 · 远程",
                    WorkMenuActions({}, {}, {}, {}, {}, {}, {}),
                    importIssueCount = 2,
                    offline = WorkMenuOffline(26, 12, true, {}, {}, {}, directory = "Music/MIMI/.隐藏/雨夜的列车"),
                    remoteRefresh = true,
                ) { SleevePrint(PressPrint.Rain, "雨", it) }
            }
        }
        var previous = 0
        for (time in if (dark || stage == "before") listOf(960) else listOf(32, 80, 128, 192, 288, 480, 960)) {
            compose.mainClock.advanceTimeBy((time - previous).toLong())
            previous = time
            compose.waitForIdle()
            runBlocking { awaitPressSurfaceBakes() }
            compose.waitForIdle()
            val output = File(folder, "${if (dark) "dark" else "light"}-$time.png")
            compose.onRoot().captureRoboImage(output.absolutePath)
            check(output.isFile)
        }
    }
}
