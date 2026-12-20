package app.mimi.player.ui.records

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.mimi.player.core.FakeMimiCore
import app.mimi.player.core.Listening
import app.mimi.player.core.MimiCore
import app.mimi.player.core.Period
import app.mimi.player.core.StatsCore
import app.mimi.player.core.WorkListening
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.preloadPressResources
import app.mimi.player.ui.press.recordPressScreenshot
import app.mimi.player.ui.queue.PaperSheetHost
import app.mimi.player.ui.queue.rememberPaperSheetState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w424dp-h924dp-480dpi")
class RecordsParityTest {
    @get:Rule val compose = createComposeRule()

    private fun hiddenCore() = FakeMimiCore().also { core ->
        runBlocking {
            core.hidden.prepare()
            core.hidden.setupPin("258036", "258036")
        }
    }

    @Test fun listeningDefaultsToTodayAndHasNoMonthTab() {
        val base = hiddenCore()
        val work = base.library.state.value.works.first()
        val calls = mutableListOf<Period>()
        val core = object : MimiCore by base {
            override val stats = object : StatsCore by base.stats {
                override suspend fun listening(period: Period): Listening {
                    calls += period
                    val top = if (period == Period.WEEK) listOf(WorkListening(work.id, 7)) else emptyList()
                    return Listening(3_720_000, 3, top)
                }
            }
        }
        compose.setContent { PressTheme(false) { RecordsBody(core) } }
        compose.onNodeWithText("今天").assertIsSelected()
        compose.onNodeWithText("本月").assertDoesNotExist()
        compose.onNodeWithText("单部最多播放").assertDoesNotExist()
        compose.onNodeWithText("近7天").performClick()
        compose.onNodeWithText("单部最多播放").assertExists()
        compose.onNodeWithText("7 次").assertExists()
        compose.onNodeWithText("累计").performClick()
        compose.onNodeWithText("累计").assertIsSelected()
        compose.onNodeWithText("7 次").assertDoesNotExist()
        assertEquals(listOf(Period.TODAY, Period.WEEK, Period.ALL), calls)
    }

    @Test fun lightAndDarkSettingsPages() {
        val core = hiddenCore()
        val context = ApplicationProvider.getApplicationContext<Context>()
        runBlocking { preloadPressResources(context) }
        val dark = mutableStateOf(false)
        compose.setContent {
            PressTheme(dark.value) {
                val host = rememberPaperSheetState()
                LaunchedEffect(core) { host.showRecords(core) }
                Box(Modifier.size(424.dp, 852.dp).testTag("records-page")) { PaperSheetHost(host) }
            }
        }
        for (theme in listOf("light", "dark")) {
            compose.runOnIdle { dark.value = theme == "dark" }
            compose.onNodeWithText("今天").assertIsSelected()
            // Both shelf modes open the same settings page.
            for (mode in listOf("field", "classic")) {
                compose.recordPressScreenshot("records-page", "hidden/$mode/$theme/statistics/listening")
            }
        }
    }
}
