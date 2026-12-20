package app.mimi.player.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import app.mimi.player.core.MimiCore
import app.mimi.player.core.PublicTab
import app.mimi.player.core.Space as CoreSpace
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** The core is the only authority on a hidden session. A new epoch invalidates saved UI. */
@Composable
fun rememberCoreNavigator(core: MimiCore): Navigator {
    val navigator = remember(core) {
        val tab = when (core.settings.preferences.value.publicTab) {
            PublicTab.OST -> Tab.Ost
            PublicTab.AMBIENT -> Tab.Ambient
        }
        Navigator(tab).also {
            val privacy = core.hidden.privacy.value
            if (privacy.space == CoreSpace.HIDDEN) it.enterHidden(privacy.epoch)
        }
    }
    LaunchedEffect(core, navigator) {
        core.hidden.privacy.collect { privacy ->
            when (privacy.space) {
                CoreSpace.PUBLIC -> navigator.lockHidden()
                CoreSpace.HIDDEN -> navigator.enterHidden(privacy.epoch)
            }
        }
    }
    LaunchedEffect(core, navigator) {
        navigator.state.map { state ->
            if (state.space == Space.Public) when (state.selectedTab) {
                Tab.Ost -> PublicTab.OST
                Tab.Ambient -> PublicTab.AMBIENT
                else -> null
            } else null
        }.distinctUntilChanged().collectLatest { tab ->
            if (tab != null && core.settings.preferences.value.publicTab != tab) {
                // Match the legacy app's deferred preference write after the page spring.
                delay(900)
                core.settings.setPublicTab(tab)
            }
        }
    }
    return navigator
}
