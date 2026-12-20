package app.mimi.player.ui.settings

import android.content.Context
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.test.core.app.ApplicationProvider
import app.mimi.player.R
import app.mimi.player.core.FakeMimiCore
import app.mimi.player.core.LibraryStyle
import app.mimi.player.core.MimiCore
import app.mimi.player.core.SettingsCore
import app.mimi.player.core.Space
import app.mimi.player.core.Theme
import app.mimi.player.ui.press.PressPaperGrain
import app.mimi.player.ui.press.PressIcon
import app.mimi.player.ui.press.PressRoundButton
import app.mimi.player.ui.press.PressText
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.PressTint
import app.mimi.player.ui.press.PressType
import app.mimi.player.ui.press.awaitPressSurfaceBakes
import app.mimi.player.ui.press.preloadPressResources
import app.mimi.player.ui.press.recordPressScreenshot
import app.mimi.player.ui.queue.PaperSheetHost
import app.mimi.player.ui.queue.SleepTimerSheet
import app.mimi.player.ui.queue.paperSheetBackdrop
import app.mimi.player.ui.queue.rememberPaperSheetState
import kotlinx.coroutines.CompletableDeferred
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
class SettingsParityTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun publicLight() = capture(SettingsRoom.Public, dark = false)

    @Test
    fun publicDark() = capture(SettingsRoom.Public, dark = true)

    @Test
    fun hiddenLight() = capture(SettingsRoom.Hidden, dark = false)

    @Test
    fun hiddenDark() = capture(SettingsRoom.Hidden, dark = true)

    @Test
    fun settingsEditsAndUnlockRouteReachTheirOwners() {
        val core = FakeMimiCore()
        var lastSheet: SettingsDestination? = null
        compose.setContent {
            PressTheme(dark = false) {
                MimiSettingsBody(core, SettingsRoom.Public, true, 0.dp, { Modifier }, { lastSheet = it })
            }
        }
        compose.onNodeWithText("深色").performClick()
        compose.onNodeWithText("经典").performClick()
        compose.onNodeWithText("1.25×").performClick()
        compose.onNodeWithText("点击音效").performClick()
        compose.onNodeWithText("进入隐藏空间").performClick()
        compose.waitForIdle()
        assertEquals(Theme.DARK, core.settings.preferences.value.theme)
        assertEquals(LibraryStyle.CLASSIC, core.settings.preferences.value.libraryStyle)
        assertEquals(1.25f, core.playback.state.value.speed)
        assertEquals(false, core.settings.preferences.value.clickSounds)
        assertEquals(SettingsDestination.OpenHidden, lastSheet)
    }

    @Test
    fun libraryStyleSelectionWaitsForCoreAndRemountsWithTheCurrentRoomsPreference() {
        val backingCore = FakeMimiCore()
        val writeStarted = CompletableDeferred<LibraryStyle>()
        val allowWrite = CompletableDeferred<Unit>()
        val core = object : MimiCore by backingCore {
            override val settings = object : SettingsCore by backingCore.settings {
                override suspend fun setLibraryStyle(value: LibraryStyle) {
                    writeStarted.complete(value)
                    allowWrite.await()
                    backingCore.settings.setLibraryStyle(value)
                }
            }
        }
        val room = mutableStateOf<SettingsRoom?>(SettingsRoom.Public)
        compose.setContent {
            PressTheme(dark = false) {
                room.value?.let { MimiSettingsBody(core, it, true, 0.dp, { Modifier }, {}) }
            }
        }

        compose.onNodeWithText("经典").performClick()
        compose.waitUntil { writeStarted.isCompleted }
        assertEquals(LibraryStyle.CLASSIC, runBlocking { writeStarted.await() })
        compose.onNodeWithText("立体").assertIsSelected()
        compose.onNodeWithText("经典").assertIsNotSelected()

        allowWrite.complete(Unit)
        compose.waitUntil { core.settings.preferences.value.libraryStyle == LibraryStyle.CLASSIC }
        compose.onNodeWithText("经典").assertIsSelected()

        compose.runOnIdle { room.value = null }
        runBlocking {
            core.hidden.prepare()
            core.hidden.setupPin("258036", "258036")
        }
        compose.runOnIdle { room.value = SettingsRoom.Hidden }
        compose.onNodeWithText("立体").assertIsSelected()
        compose.onNodeWithText("经典").assertIsNotSelected()

        runBlocking { core.hidden.lock() }
        compose.runOnIdle { room.value = SettingsRoom.Public }
        compose.onNodeWithText("经典").assertIsSelected()
    }

    @Test
    fun lockingThePrivateRoomRemovesItsNativeSettings() {
        val core = FakeMimiCore()
        runBlocking {
            core.hidden.prepare()
            core.hidden.setupPin("258036", "258036")
        }
        compose.setContent {
            PressTheme(dark = true) {
                MimiSettingsBody(core, SettingsRoom.Hidden, true, 0.dp, { Modifier }, {})
            }
        }
        compose.onNodeWithText("锁定隐藏空间").performClick()
        compose.waitForIdle()
        assertEquals(Space.PUBLIC, core.hidden.privacy.value.space)
        compose.onNodeWithText("字幕与翻译").assertDoesNotExist()
        compose.onNodeWithText("锁定隐藏空间").assertDoesNotExist()
    }

    private fun capture(room: SettingsRoom, dark: Boolean) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        runBlocking { preloadPressResources(context) }
        val style = mutableStateOf(SettingsLibraryStyle.Field)
        val showSleep = mutableStateOf(false)
        val scroll = ScrollState(0)
        val sleepTint = if (room == SettingsRoom.Public) PressTint.Citron else PressTint.Persimmon
        compose.setContent {
            PressTheme(dark, tint = sleepTint) {
                val colors = PressTheme.colors
                val sleep = if (showSleep.value) rememberPaperSheetState() else null
                LaunchedEffect(sleep) {
                    sleep?.show("睡眠定时") {
                        SleepTimerSheet(lastMinutes = 30, remainingSeconds = 0, configuredMinutes = 0, onSetMinutes = {})
                    }
                }
                Box(Modifier.size(424.dp, 852.dp).background(colors.canvas).testTag("settings-fixture")) {
                    val backdrop = if (sleep == null) Modifier else Modifier.paperSheetBackdrop(sleep)
                        .semantics { hideFromAccessibility() }
                    Box(Modifier.matchParentSize().then(backdrop)) {
                        PressPaperGrain(Modifier.matchParentSize())
                        Column {
                            Row(
                                Modifier.fillMaxWidth().height(64.dp).zIndex(1f).drawBehind {
                                    if (scroll.value > 0) drawRect(
                                        colors.hair, topLeft = Offset(0f, size.height), size = Size(size.width, .6.dp.toPx()),
                                    )
                                }.padding(horizontal = 20.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                PressRoundButton({}, contentDescription = "返回") { color, size ->
                                    PressIcon(R.drawable.pr_ic_back, size, color = color)
                                }
                                PressText("设置", PressType.Title)
                            }
                            SettingsContent(
                                values = SettingsValues(
                                    room = room,
                                    theme = if (dark) SettingsTheme.Dark else SettingsTheme.Light,
                                    libraryStyle = style.value,
                                    clickSounds = true,
                                    speed = 1.0,
                                    repeat = SettingsRepeat.Sequential,
                                    offline = SettingsOfflineUsage(0, 0),
                                    transcriptionModel = "Whisper large-v3",
                                    translationModel = "腾讯 Hy-MT2",
                                    fingerprint = SettingsFingerprint.Unavailable,
                                ),
                                onAction = {},
                                modifier = Modifier.weight(1f),
                                groupModifier = {
                                    Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                                },
                                scroll = scroll,
                            )
                        }
                    }
                    if (sleep != null) PaperSheetHost(sleep)
                }
            }
        }
        val theme = if (dark) "dark" else "light"
        val space = if (room == SettingsRoom.Public) "public" else "hidden"
        for (libraryStyle in SettingsLibraryStyle.entries) {
            compose.runOnIdle { style.value = libraryStyle }
            val mode = if (libraryStyle == SettingsLibraryStyle.Field) "field" else "classic"
            for ((name, offset) in listOf("top" to 0, "groups" to 1500, "groups-bottom" to Int.MAX_VALUE)) {
                compose.waitForIdle()
                runBlocking {
                    scroll.scrollTo(offset.coerceAtMost(scroll.maxValue))
                    awaitPressSurfaceBakes()
                }
                compose.waitForIdle()
                compose.recordPressScreenshot("settings-fixture", "$space/$mode/$theme/settings/$name")
            }
            if (room == SettingsRoom.Hidden && libraryStyle == SettingsLibraryStyle.Classic) {
                // The legacy hidden classic capture returns to the caption controls before opening sleep.
                runBlocking { scroll.scrollTo(1500.coerceAtMost(scroll.maxValue)) }
            }
            compose.runOnIdle { showSleep.value = true }
            compose.recordPressScreenshot("settings-fixture", "$space/$mode/$theme/settings/sleep")
            compose.runOnIdle { showSleep.value = false }
        }
    }
}
