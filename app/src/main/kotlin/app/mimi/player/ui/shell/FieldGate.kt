package app.mimi.player.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import app.mimi.player.core.FakeMimiCore
import app.mimi.player.core.LibraryStyle
import app.mimi.player.core.Theme
import app.mimi.player.storedFixtureCore
import app.mimi.player.ui.press.preloadPressResources
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext

/** Deterministic public fixture for the early 120 Hz field gate. Never mounts the live library. */
@Composable
internal fun FieldGate(dark: Boolean, classic: Boolean = false) {
    val context = LocalContext.current.applicationContext
    val seeded by produceState<FakeMimiCore?>(null, context, classic, dark) {
        val fonts = async { preloadPressResources(context) }
        val fixture = withContext(Dispatchers.Default) {
            storedFixtureCore(context).also {
                it.settings.setLibraryStyle(if (classic) LibraryStyle.CLASSIC else LibraryStyle.FIELD)
                it.settings.setTheme(if (dark) Theme.DARK else Theme.LIGHT)
                it.playback.play("qa27-0", "qa27-t0-0")
                it.playback.toggle()
            }
        }
        fonts.await()
        value = fixture
    }
    val core = seeded ?: return
    MimiNativeApp(
        core = core,
        darkOverride = dark,
    )
}
