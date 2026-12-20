package app.mimi.player.ui.shell

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.mimi.player.core.LibraryStyle
import app.mimi.player.core.Theme
import app.mimi.player.storedFixtureCore
import app.mimi.player.ui.press.LocalPressRotorEvidence
import app.mimi.player.ui.press.preloadPressResources
import app.mimi.player.ui.press.parityDirectory
import app.mimi.player.ui.press.recordPressScreenshot
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Device-independent capture of the settled Compose text on the assembled public routes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w424dp-h852dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShellParityTest {
    @get:Rule val compose = createComposeRule()

    @Test fun publicClassicLight() = capturePublic(LibraryStyle.CLASSIC, dark = false)
    @Test fun publicClassicDark() = capturePublic(LibraryStyle.CLASSIC, dark = true)
    @Test fun publicFieldLight() = capturePublic(LibraryStyle.FIELD, dark = false)
    @Test fun publicFieldDark() = capturePublic(LibraryStyle.FIELD, dark = true)

    private fun capturePublic(style: LibraryStyle, dark: Boolean) {
        assumeTrue(System.getenv("MIMI_SHELL_PARITY") == "1")
        val context = ApplicationProvider.getApplicationContext<Context>()
        val core = runBlocking {
            preloadPressResources(context)
            storedFixtureCore(context).also { fixture ->
                fixture.settings.setLibraryStyle(style)
                fixture.settings.setTheme(if (dark) Theme.DARK else Theme.LIGHT)
                fixture.playback.play("qa27-0", "qa27-t0-0")
                fixture.playback.toggle()
            }
        }

        compose.setContent {
            CompositionLocalProvider(LocalPressRotorEvidence provides true) {
                MimiNativeApp(
                    core = core,
                    darkOverride = dark,
                    modifier = Modifier.testTag(ViewportTag),
                )
            }
        }
        val mode = if (style == LibraryStyle.CLASSIC) "classic" else "field"
        val theme = if (dark) "dark" else "light"
        val path = "public/$mode/$theme"
        val output = parityDirectory("gate-a")
        val settings = compose.onNodeWithContentDescription("设置")
        settings.assertExists()
        if (style == LibraryStyle.CLASSIC) {
            compose.recordPressScreenshot(
                ViewportTag,
                "$path/library/populated",
                output,
                dockCapsuleTag = "mimi.tabs.capsule",
            )
        }
        settings.performClick()
        compose.onNodeWithTag("mimi.settings.back").assertExists()
        compose.recordPressScreenshot(ViewportTag, "$path/settings/top", output)
    }

    private companion object {
        const val ViewportTag = "mimi.shell.parity.viewport"
    }
}
