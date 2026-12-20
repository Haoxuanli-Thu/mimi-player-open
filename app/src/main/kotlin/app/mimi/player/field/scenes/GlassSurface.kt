package app.mimi.player.field.scenes

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow

internal enum class GlassRole { Key, Channel, Thumb }

internal fun glassInk(light: Boolean) = if (light) Color.White else Color(0xff161719)

internal fun glassShadow(light: Boolean, dp: Float) = Shadow(
    if (light) Color.Black.copy(alpha = .76f) else Color.White.copy(alpha = .75f),
    Offset(0f, if (light) .7f * dp else .35f * dp),
    2.3f * dp,
)
