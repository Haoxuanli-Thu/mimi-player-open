package app.mimi.player.ui.press

import android.content.Context
import android.graphics.drawable.Drawable
import android.os.Trace
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import app.mimi.player.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

private val vectorStates = ConcurrentHashMap<Int, Drawable.ConstantState>()

suspend fun preloadPressIcons(context: Context, @DrawableRes vararg drawableIds: Int) {
    withContext(Dispatchers.IO) {
        Trace.beginSection("Mimi.Press.PreloadIcons")
        try {
            for (id in drawableIds) loadPressIcon(context, id)
        } finally {
            Trace.endSection()
        }
    }
}

internal suspend fun preloadCommonPressIcons(context: Context) = preloadPressIcons(
    context,
    R.drawable.pr_ic_back,
    R.drawable.pr_ic_chart,
    R.drawable.pr_ic_close,
    R.drawable.pr_ic_disc,
    R.drawable.pr_ic_down,
    R.drawable.pr_ic_forward,
    R.drawable.pr_ic_grid,
    R.drawable.pr_ic_library,
    R.drawable.pr_ic_link,
    R.drawable.pr_ic_lock,
    R.drawable.pr_ic_moon,
    R.drawable.pr_ic_play,
    R.drawable.pr_ic_repeat,
    R.drawable.pr_ic_search,
    R.drawable.pr_ic_sound,
    R.drawable.pr_ic_stack,
    R.drawable.pr_ic_subtitle,
    R.drawable.pr_ic_tab_disc,
    R.drawable.pr_ic_tab_heart,
    R.drawable.pr_ic_tab_library,
    R.drawable.pr_ic_tab_stack,
    R.drawable.pr_ic_tab_waves,
)

private fun loadPressIcon(context: Context, id: Int): Drawable.ConstantState =
    vectorStates.computeIfAbsent(id) {
        checkNotNull(context.resources.getDrawable(it, null).constantState)
    }

@Composable
fun PressIcon(
    @DrawableRes drawable: Int,
    size: Dp,
    modifier: Modifier = Modifier,
    color: Color = PressTheme.colors.ink,
    description: String? = null,
) {
    val context = LocalContext.current.applicationContext
    var loaded by remember(drawable) { mutableStateOf(vectorStates[drawable]) }
    LaunchedEffect(drawable) {
        if (loaded == null) loaded = withContext(Dispatchers.IO) { loadPressIcon(context, drawable) }
    }
    val asset = remember(loaded, context) { loaded?.newDrawable(context.resources)?.mutate() }
    val tint = color.toArgb()
    val named = if (description == null) Modifier else Modifier.semantics { contentDescription = description }
    Canvas(modifier.size(size).then(named)) {
        if (asset != null) {
            asset.setTint(tint)
            val width = this.size.width.toInt()
            val height = this.size.height.toInt()
            if (asset.bounds.width() != width || asset.bounds.height() != height) {
                asset.setBounds(0, 0, width, height)
            }
            drawIntoCanvas { asset.draw(it.nativeCanvas) }
        }
    }
}
