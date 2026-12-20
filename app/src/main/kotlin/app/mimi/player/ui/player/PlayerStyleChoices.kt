package app.mimi.player.ui.player

import android.graphics.Paint
import android.os.Trace
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.mimi.player.ui.press.PressSpring
import app.mimi.player.ui.press.PressText
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.PressType

/** Neutral sample avoids ever showing a hidden title or cover in public settings. */
private val sample = PlayerModel("sample", "sample", "Solstice", "Afterglow · Nagi", 2, 12, 0, albumTitle = "Afterglow")

@Composable
internal fun PlayerStyleChoices(modifier: Modifier = Modifier) {
    val style = PlayerStyles.current()
    Column(modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PressText("唱片材质", PressType.Body)
        Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            discStyles.forEach { disc ->
                Choice(disc.name, disc == style.material, Modifier.weight(1f), { PlayerStyles.material(disc) }) {
                    SampleDisc(disc, style.layout)
                }
            }
        }
        PressText("标题排版", PressType.Body)
        Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            titleLayouts.forEach { title ->
                Choice(title.name, title == style.layout, Modifier.weight(1f), { PlayerStyles.title(title) }) {
                    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 5.dp)) {
                        val scale = LocalDensity.current.density * maxWidth.value / 374f
                        CompositionLocalProvider(LocalDensity provides Density(scale)) {
                            title.Print(sample, null) {}
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Choice(name: String, selected: Boolean, modifier: Modifier, select: () -> Unit, preview: @Composable () -> Unit) {
    val colors = PressTheme.colors
    val background by animateColorAsState(
        if (selected) colors.ink else colors.inset, PressSpring.spec(), label = "Style",
        finishedListener = { if (selected) markStyleChange("mimi:player-style:end") },
    )
    val previous = remember { mutableStateOf(selected) }
    LaunchedEffect(selected) {
        if (selected && !previous.value) markStyleChange("mimi:player-style:motion")
        previous.value = selected
    }
    Column(modifier.background(background, RoundedCornerShape(14.dp))
        .selectable(selected, role = Role.RadioButton) {
            if (!selected) {
                markStyleChange("mimi:player-style:press")
                select()
            }
        }.padding(3.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().height(62.dp).background(colors.paper, RoundedCornerShape(11.dp))
            .clearAndSetSemantics { }, contentAlignment = Alignment.Center) { preview() }
        PressText(name, PressType.Meta, Modifier.padding(vertical = 5.dp),
            color = if ((background.luminance() < .2f) == colors.dark) colors.ink else colors.paper, maxLines = 1)
    }
}

@Composable
private fun SampleDisc(disc: DiscStyle, layout: TitleLayout) {
    val spec = playerDiscSpec(sample, false, PressTheme.colors, PressTheme.tint, 62f, LocalDensity.current.density)
        .copy(material = disc.id, ringTitle = layout.inscription(sample.title))
    val artwork by produceState<PlayerDiscArtwork?>(null, spec) { value = preparePlayerDisc(spec) }
    val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG) }
    Canvas(Modifier.size(56.dp)) {
        artwork?.draw(drawContext.canvas.nativeCanvas, size.width, 0f, paint, 1f)
    }
}

private fun markStyleChange(name: String) {
    if (Trace.isEnabled()) {
        Trace.beginSection(name)
        Trace.endSection()
    }
}
