package app.mimi.player.ui.settings

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.mimi.player.R
import app.mimi.player.core.*
import app.mimi.player.ui.hidden.unlock.EnableFingerprintSheet
import app.mimi.player.ui.press.*
import app.mimi.player.ui.queue.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w424dp-h924dp-480dpi")
class SystemSheetTest {
    @get:Rule val compose = createComposeRule()

    @Test fun pairAndSync() {
        val calls = mutableListOf<String>()
        val remote = object : RemoteCore by FakeMimiCore().remote {
            override suspend fun pair(code: String): RemoteStatus {
                calls += code
                return RemoteStatus(true, "https://server.test:4400/index", 0, "局域网")
            }
            override suspend fun sync() { calls += "sync" }
        }
        compose.setContent { PressTheme(false) { RemoteSettings(remote) } }
        compose.onNodeWithText("未配对").assertExists()
        compose.onNodeWithText("连接资料库").performClick()
        compose.runOnIdle { assertTrue(calls.isEmpty()) }
        compose.onNodeWithContentDescription("资料库配对码").performTextInput("test-code")
        compose.onNodeWithText("连接资料库").performClick()
        compose.onNodeWithText("server.test:4400").assertExists()
        compose.onNodeWithText("使用中").assertExists()
        compose.onNodeWithText("立即同步").performClick()
        compose.runOnIdle { assertEquals(listOf("test-code", "sync"), calls) }
    }

    @Test fun fingerprintRequiresSixDigitsAndRetriesAfterInvalidPin() {
        val fake = FakeMimiCore()
        runBlocking {
            fake.hidden.prepare()
            fake.hidden.setupPin("258036", "258036")
        }
        val submitted = mutableListOf<String>()
        val core = object : MimiCore by fake {
            override val hidden = object : HiddenCore by fake.hidden {
                override suspend fun enableBiometric(pin: String) {
                    submitted += pin
                    if (pin != "258036") error("密码不正确")
                }
            }
        }
        var enabled = false
        compose.setContent { PressTheme(true) { EnableFingerprintSheet(core) { enabled = true } } }
        val input = compose.onNodeWithTag("mimi.fingerprint.pin")
        input.performTextInput("12")
        compose.onNodeWithText("验证密码").performClick()
        compose.onNodeWithText("请输入 6 位数字密码").assertExists()
        input.performTextReplacement("111111")
        compose.onNodeWithText("验证密码").performClick()
        compose.onNodeWithText("密码不正确").assertExists()
        input.performTextInput("258036")
        compose.onNodeWithText("验证密码").performClick()
        compose.runOnIdle {
            assertTrue(enabled)
            assertEquals(listOf("111111", "258036"), submitted)
        }
    }

    @Test fun lockedRoomCannotSubmitAnOldEnrollmentForm() {
        val fake = FakeMimiCore()
        runBlocking {
            fake.hidden.prepare()
            fake.hidden.setupPin("258036", "258036")
        }
        var submitted = false
        val core = object : MimiCore by fake {
            override val hidden = object : HiddenCore by fake.hidden {
                override suspend fun enableBiometric(pin: String) { submitted = true }
            }
        }
        compose.setContent { PressTheme(true) { EnableFingerprintSheet(core) { fail("stale success") } } }
        compose.onNodeWithTag("mimi.fingerprint.pin").performTextInput("258036")
        runBlocking { fake.hidden.lock() }
        compose.onNodeWithText("验证密码").performClick()
        compose.runOnIdle { assertFalse(submitted) }
    }

    @Test fun licenseResourceAndBackNavigation() {
        val resources = ApplicationProvider.getApplicationContext<Context>().resources
        val items = resources.openRawResource(R.raw.third_party).bufferedReader().use { readNotices(it.readText()) }
        assertEquals(31, items.size)
        assertTrue(items.all { it.text.isNotBlank() })
        assertTrue(items.first().text.contains("GNU LESSER GENERAL PUBLIC LICENSE"))
        lateinit var sheet: PaperSheetState
        compose.setContent {
            PressTheme(false) {
                sheet = rememberPaperSheetState()
                PaperSheetHost(sheet)
            }
        }
        compose.runOnIdle { sheet.showLicenses() }
        compose.waitUntil(15000) { compose.onAllNodesWithText(items.first().name).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(items.first().name).performClick()
        compose.onNodeWithText("许可证").assertExists()
        compose.runOnIdle { sheet.dismiss() }
        compose.onNodeWithText("开源组件").assertExists()
    }

    @Test fun light() = capture(false)
    @Test fun dark() = capture(true)

    private fun capture(dark: Boolean) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        runBlocking { preloadPressResources(context) }
        val fake = FakeMimiCore()
        val items = context.resources.openRawResource(R.raw.third_party).bufferedReader().use { readNotices(it.readText()) }
        lateinit var sheet: PaperSheetState
        var tall by mutableStateOf(false)
        compose.setContent {
            PressTheme(dark) {
                sheet = rememberPaperSheetState()
                Box(Modifier.size(424.dp, if (tall) 924.dp else 852.dp)
                    .background(PressTheme.colors.canvas).testTag("system-sheet")) {
                    PaperSheetHost(sheet)
                }
            }
        }
        val theme = if (dark) "dark" else "light"
        fun snap(key: String, show: PaperSheetState.() -> Unit) {
            compose.runOnIdle { sheet.clear() }
            compose.runOnIdle { show.invoke(sheet) }
            compose.recordPressScreenshot("system-sheet", key, parityDirectory("w5-303/compose"), preformatted = key.endsWith("/licenses/detail"))
        }
        val base = "public/field/$theme"
        snap("$base/remote/settings") { showRemoteSettings(fake.remote) }
        snap("$base/licenses/list") { show("开源组件", PaperSheetStyle.SettingsPage) { LicenseList(items) {} } }
        snap("$base/licenses/detail") { show("许可证", PaperSheetStyle.SettingsPage, "返回开源组件") { LicenseDetail(items.first()) } }
        compose.runOnIdle { tall = true }
        runBlocking {
            fake.hidden.prepare()
            fake.hidden.setupPin("258036", "258036")
        }
        snap("hidden/field/$theme/hidden-fingerprint") { show("启用指纹快捷解锁") { EnableFingerprintSheet(fake) {} } }
    }
}
