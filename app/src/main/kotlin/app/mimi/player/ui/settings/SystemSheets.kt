package app.mimi.player.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.mimi.player.ui.press.*

@Composable
internal fun SystemCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val radius = PressTheme.radii.card
    Column(modifier.fillMaxWidth().pressSurface(PressSurface.Paper, radius).clip(RoundedCornerShape(radius)), content = content)
}

@Composable
internal fun Modifier.systemDivider(show: Boolean, start: Dp = 48.dp): Modifier {
    val color = PressTheme.colors.hair
    return if (!show) this else drawBehind {
        drawRect(color, Offset(start.toPx(), 0f), Size(size.width - start.toPx(), .6.dp.toPx()))
    }
}

@Composable
internal fun SystemRow(label: String, icon: Int, value: String, divider: Boolean = false, active: Boolean = false, onClick: (() -> Unit)? = null) {
    val colors = PressTheme.colors
    val body = PressTheme.typography.body
    val style = body.copy(lineHeight = body.fontSize * 1.3f)
    val row = Modifier.fillMaxWidth().heightIn(min = 56.dp).systemDivider(divider)
        .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
        .padding(horizontal = 16.dp)
    Row(
        row,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PressIcon(icon, 20.dp, color = colors.sec)
        PressStyledText(label, style, Modifier.weight(1f))
        if (value.isNotEmpty()) {
            Row(Modifier.fillMaxWidth(.58f), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically) {
                if (active) Box(Modifier.size(8.dp).background(colors.ink, CircleShape))
                PressStyledText(value, style.copy(color = if (active) colors.ink else colors.sec),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
