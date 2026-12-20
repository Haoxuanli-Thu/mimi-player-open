package app.mimi.player.field.scenes

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

private val ChannelInset = 5.dp
private val ThumbSpring = spring<Float>(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow)

@Composable
internal fun InsetNavigation(ui: SceneUi, modifier: Modifier = Modifier) {
    val tabs = ui.tabs
    if (tabs.isEmpty()) return
    val count = tabs.size
    val last = (count - 1).toFloat()
    val selected = tabs.indexOfFirst { it.selected }
    val position by animateFloatAsState(selected.coerceAtLeast(0).toFloat(), ThumbSpring, label = "navThumbX")
    val shown by animateFloatAsState(if (selected >= 0) 1f else 0f, label = "navThumbAlpha")
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f

    SeatGroup(selected) {
        Box(modifier.optics(ui.glass, 5, ChannelInset.value)) {
            Box(
                Modifier.matchParentSize()
                    .padding(ChannelInset)
                    .lensSurface(GlassRole.Channel, ui.bottomLight)
            ) {
                Box(
                    Modifier.fillMaxWidth(1f / count)
                        .fillMaxHeight()
                        .graphicsLayer {
                            translationX = size.width * position.coerceIn(0f, last) * direction
                            alpha = shown
                        }
                        .padding(SeatInset)
                        .lensSurface(GlassRole.Thumb, !ui.bottomLight)
                )
            }
            Row(
                Modifier.fillMaxSize()
                    .padding(horizontal = ChannelInset)
                    .selectableGroup()
            ) {
                tabs.forEach { k -> ui.key(k, Modifier.weight(1f).fillMaxHeight(), caption = true) }
            }
        }
    }
}
