package app.mimi.player.ui.subtitles

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import app.mimi.player.ui.press.PressSurface
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.pressSurface

@Composable
internal fun SubtitleInput(
    value: String,
    update: (String) -> Unit,
    label: String,
    hint: String,
    modifier: Modifier = Modifier,
    keyboard: KeyboardType = KeyboardType.Text,
    lines: Int = 1,
    search: Boolean = false,
) {
    val colors = PressTheme.colors
    val body = PressTheme.typography.body
    val style = body.copy(lineHeight = body.fontSize * 1.4f)
    val radius = if (lines == 1) PressTheme.radii.pill else PressTheme.radii.card
    var focused by remember { mutableStateOf(false) }
    BasicTextField(
        value = value,
        onValueChange = { update(if (lines == 1) it else it.take(2000)) },
        modifier = modifier.fillMaxWidth().heightIn(min = 46.dp)
            .semantics { contentDescription = label }
            .onFocusChanged { focused = it.isFocused }
            .drawBehind {
                if (focused) {
                    val gap = 3.dp.toPx()
                    drawRoundRect(
                        colors.ink, Offset(-gap, -gap), Size(size.width + 2 * gap, size.height + 2 * gap),
                        CornerRadius(radius.toPx() + gap), style = Stroke(2.dp.toPx()),
                    )
                }
            }.pressSurface(PressSurface.Field, radius).padding(horizontal = 18.dp, vertical = if (search) 10.dp else 12.dp),
        textStyle = style,
        cursorBrush = SolidColor(colors.ink),
        singleLine = lines == 1,
        minLines = lines,
        maxLines = lines,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, autoCorrectEnabled = false),
        visualTransformation = if (keyboard == KeyboardType.Password) PasswordVisualTransformation() else VisualTransformation.None,
        decorationBox = { input ->
            Box(contentAlignment = if (lines == 1) Alignment.CenterStart else Alignment.TopStart) {
                if (value.isEmpty() && hint.isNotEmpty()) {
                    val offset = when {
                        search -> (-2).dp
                        keyboard == KeyboardType.Password -> (-1f / 3f).dp
                        else -> 0.dp
                    }
                    BasicText(hint, Modifier.offset(y = offset),
                        style = style.copy(color = colors.ter))
                }
                input()
            }
        },
    )
}
