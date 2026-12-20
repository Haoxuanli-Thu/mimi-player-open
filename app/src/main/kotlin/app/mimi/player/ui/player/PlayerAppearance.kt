package app.mimi.player.ui.player

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

@Immutable
internal data class PlayerAppearance(
    val material: DiscStyle = discStyles.first(),
    val layout: TitleLayout = titleLayouts.first(),
) {
    companion object {
        fun decode(material: String?, layout: String?) = PlayerAppearance(
            discStyles.firstOrNull { it.id == material } ?: discStyles.first(),
            titleLayouts.firstOrNull { it.id == layout } ?: titleLayouts.first(),
        )
    }
}

/** Process-wide UI preferences, shared across both spaces. Never persist cover or title data. */
internal object PlayerStyles {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutations = Channel<(PlayerAppearance) -> PlayerAppearance>(Channel.UNLIMITED)
    private val state = MutableStateFlow(PlayerAppearance())
    private var started = false

    @Synchronized
    fun load(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        scope.launch {
            val prefs = app.getSharedPreferences("player_appearance", Context.MODE_PRIVATE)
            state.value = PlayerAppearance.decode(prefs.getString("material", null), prefs.getString("title", null))
            // Serialize writes behind initial load so a tap during startup preserves the other axis.
            for (change in mutations) {
                val next = change(state.value)
                if (next == state.value) continue
                state.value = next
                prefs.edit().putString("material", next.material.id).putString("title", next.layout.id).apply()
            }
        }
    }

    fun material(style: DiscStyle) { mutations.trySend { it.copy(material = style) } }
    fun title(layout: TitleLayout) { mutations.trySend { it.copy(layout = layout) } }

    @Composable
    fun current(): PlayerAppearance {
        val app = LocalContext.current.applicationContext
        remember(app) { load(app) }
        return state.collectAsState().value
    }
}
