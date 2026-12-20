package app.mimi.player.ui.shell

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.offset
import app.mimi.player.ui.press.PressShadowOutset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/** Modules register a stable instance with a predicate over typed routes. */
class MimiScreen(
    val matches: (Route) -> Boolean,
    val content: @Composable MimiScreenScope.(Route) -> Unit,
)

/** Supplies the existing Now Playing cell in the floating capsule. */
class MimiNowPlaying(
    val title: String,
    val onOpen: () -> Unit,
    val icon: @Composable (Modifier) -> Unit,
)

@Stable
class MimiScreenScope internal constructor(
    val navigator: Navigator,
    val entry: NavEntry,
    val windowInsets: WindowInsets,
    val cover: CoverLayer,
    private val enabled: State<Boolean>,
    val settingsGearRotation: State<Float>,
    val tabChromeTopInWindow: State<Float>,
    val pageTransitionRunning: State<Boolean>,
    val viewportMeasurementStable: State<Boolean>,
    val mode: LibraryMode,
    private val pageMotion: PageMotion,
    private val directFieldHeading: State<Boolean>,
    private val stageDirection: State<Int>,
) {
    val interactive: Boolean get() = enabled.value
    internal val isOutgoingPage: Boolean get() = pageMotion.outgoing == entry

    /** For a full-screen child such as the queue, composed above this screen. */
    @Composable
    fun rememberOverlayCover(): CoverLayer {
        val layer = remember(cover) { cover.child() }
        DisposableEffect(layer) {
            layer.attach()
            onDispose { layer.close() }
        }
        return layer
    }

    /** The first five main-content headers arrive horizontally during a 立体 tab swap. */
    fun tabHeader(index: Int): Modifier = if (index in 0..4) {
        tabArrival(delay = 60 + index * 45, horizontal = true, fieldHeading = index == 0)
    } else Modifier

    /** The first seven visible rows or cards follow the header. */
    fun tabItem(index: Int): Modifier = if (index in 0..6) {
        tabArrival(delay = 120 + index * 38, horizontal = false)
    } else Modifier

    private fun tabArrival(delay: Int, horizontal: Boolean, fieldHeading: Boolean = false): Modifier {
        val outset = if (fieldHeading) PressShadowOutset else 0.dp
        val reserve = if (!fieldHeading) Modifier else Modifier.layout { measurable, constraints ->
            val edge = outset.roundToPx()
            val child = measurable.measure(constraints.offset(horizontal=edge*2,vertical=edge*2))
            layout(child.width - edge*2, child.height - edge*2) { child.place(-edge,-edge) }
        }
        return reserve.graphicsLayer {
            val direction = if (pageMotion.incoming == entry) pageMotion.direction else stageDirection.value
            val age = when {
                direction == 0 -> 1_000f
                pageMotion.incoming == entry -> (pageMotion.arrivalsAge - delay).coerceAtLeast(0f)
                else -> 0f
            }
            val spring = cssSpringRemaining(age)
            translationX = if (horizontal) 30.dp.toPx() * direction * spring else 0f
            translationY = if (horizontal) 0f else 14.dp.toPx() * spring
            alpha = if (fieldHeading && directFieldHeading.value) 1f else PressFade.transform((age / 260f).coerceAtMost(1f))
        }.then(if(fieldHeading) Modifier.padding(outset) else Modifier)
    }
}

/** Settings content owns its scrolling and groups; the shell owns the back/title bar and turn. */
class MimiSettings(
    val content: @Composable MimiSettingsScope.() -> Unit,
)

class MimiSettingsScope internal constructor(
    val screen: MimiScreenScope,
    private val groupMotion: @Composable (Int) -> Modifier,
    val onScrolled: (Boolean) -> Unit,
    val offscreen: State<Boolean>,
) {
    val space: Space get() = screen.entry.route.space
    val navigator: Navigator get() = screen.navigator

    @Composable
    fun group(index: Int): Modifier = groupMotion(index)
}
