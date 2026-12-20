package app.mimi.player.ui.settings

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp

private const val MaxScenes = 8

@Composable
internal fun ShelfSceneMenu(
    labels: List<String>,
    selected: Int,
    enabled: Boolean,
    ink: Color,
    muted: Color,
    paper: Color,
    inset: Color,
    accent: Color,
    hair: Color,
    textStyle: TextStyle,
    onPick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val count = labels.size.coerceAtMost(MaxScenes)
    val currentLabel = if (selected in 0 until count) labels[selected] else ""
    var expanded by remember { mutableStateOf(false) }
    val shown = expanded && enabled && count > 0
    LaunchedEffect(enabled, labels) { expanded = false }

    val sleeve = RoundedCornerShape(10.dp)
    val body = textStyle
    val rotation by animateFloatAsState(
        targetValue = if (shown) 180f else 0f,
        animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow),
        label = "shelfSceneChevron",
    )

    Box(
        modifier = modifier
            .width(144.dp)
            .heightIn(min = 48.dp)
            .clip(sleeve)
            .clearAndSetSemantics {
                testTag = "shelf-scene-selector"
                role = Role.DropdownList
                contentDescription = "原声架场景"
                stateDescription = if (currentLabel.isEmpty()) "未选择" else currentLabel
                if (enabled) {
                    onClick(label = if (shown) "收起场景列表" else "展开场景列表") {
                        expanded = !expanded
                        true
                    }
                } else {
                    disabled()
                }
            }
            .clickable(enabled = enabled) { expanded = !expanded },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 34.dp)
                .clip(sleeve)
                .background(inset)
                .border(1.dp, hair, sleeve)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Canvas(Modifier.size(12.dp)) {
                val r = size.minDimension / 2f
                drawCircle(color = hair, radius = r - 0.5.dp.toPx(), style = Stroke(1.dp.toPx()))
                drawCircle(color = hair, radius = r * 0.55f, style = Stroke(0.75.dp.toPx()))
                drawCircle(color = if (enabled) accent else muted, radius = r * 0.2f)
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = currentLabel,
                modifier = Modifier.weight(1f),
                color = if (enabled) ink else muted,
                style = body,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(6.dp))
            Canvas(Modifier.size(10.dp).graphicsLayer { rotationZ = rotation }) {
                val path = Path().apply {
                    moveTo(size.width * 0.18f, size.height * 0.36f)
                    lineTo(size.width * 0.5f, size.height * 0.66f)
                    lineTo(size.width * 0.82f, size.height * 0.36f)
                }
                drawPath(path, muted, style = Stroke(1.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }

        DropdownMenu(
            expanded = shown,
            onDismissRequest = { expanded = false },
            modifier = Modifier.width(212.dp),
            offset = DpOffset(0.dp, 4.dp),
            scrollState = rememberScrollState(),
            shape = RoundedCornerShape(14.dp),
            containerColor = paper,
            tonalElevation = 0.dp,
            shadowElevation = 8.dp,
            border = BorderStroke(1.dp, hair),
        ) {
            for (i in 0 until count) {
                if (i == 1) {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        thickness = 1.dp,
                        color = hair,
                    )
                }
                val isSel = i == selected
                DropdownMenuItem(
                    text = {
                        Text(
                            text = labels[i],
                            color = if (enabled) ink else muted,
                            style = body,
                            fontWeight = if (isSel) FontWeight.Medium else null,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    onClick = {
                        if (expanded) {
                            expanded = false
                            if (!isSel) onPick(i)
                        }
                    },
                    modifier = Modifier
                        .testTag("shelf-scene-$i")
                        .semantics { this.selected = isSel }
                        .padding(horizontal = 6.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (isSel) inset else Color.Transparent),
                    leadingIcon = { SceneCheck(visible = isSel, color = accent) },
                    enabled = enabled,
                    contentPadding = PaddingValues(horizontal = 10.dp),
                )
            }
        }
    }
}

@Composable
private fun SceneCheck(visible: Boolean, color: Color) {
    Canvas(Modifier.size(16.dp)) {
        if (!visible) return@Canvas
        val path = Path().apply {
            moveTo(size.width * 0.18f, size.height * 0.52f)
            lineTo(size.width * 0.42f, size.height * 0.74f)
            lineTo(size.width * 0.84f, size.height * 0.28f)
        }
        drawPath(path, color, style = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
