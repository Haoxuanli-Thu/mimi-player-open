package app.mimi.player.field.scenes

import androidx.compose.foundation.layout.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.DrawResult
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.floor

@Composable
private fun SceneUi.slot(index: Int, k: UiKey?) {
    val slot = Modifier.size(48.dp)
    Box(if (k == null) slot else slot.optics(glass, index, 2f)) {
        if (k != null) this@slot.key(k, Modifier.fillMaxSize())
    }
}

@Composable
internal fun ShelfHeader(ui: SceneUi) {
    val dp = LocalDensity.current.density
    Box(Modifier.fillMaxSize()) {
        Row(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().height(60.dp).padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ui.slot(0, ui.back)
            ui.slot(1, ui.open.takeIf { ui.scene != ShelfScene.Wind && it.enabled })
            Box(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                val part = ui.part?.trim()
                if (!part.isNullOrEmpty() && part != ui.title.trim()) Text(
                    part, modifier = Modifier.optics(ui.glass, 8, -6f),
                    style = ui.meta.copy(shadow = glassShadow(ui.topLight, dp)), color = glassInk(ui.topLight),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            ui.slot(2, ui.lock)
            ui.slot(3, ui.search)
            ui.slot(4, ui.settings)
        }
    }
}

@Composable
internal fun SharedDeck(top: Boolean, cells: List<PlayerCell>, scene: ShelfScene, p: SceneInk) {
    val base = Modifier.fillMaxWidth().height(if (top) 50.dp else 72.dp).drawWithCache { deckMark(scene, p, top) }
    if (top) Row(base, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp), Alignment.Center) { cells.getOrNull(0)?.invoke() }
        Box(Modifier.weight(1f).fillMaxHeight(), Alignment.Center) { cells.getOrNull(1)?.invoke() }
        Box(Modifier.size(48.dp), Alignment.Center) { cells.getOrNull(2)?.invoke() }
    } else Row(base, horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        listOf(46, 46, 66, 46, 46).forEachIndexed { i, w ->
            Box(Modifier.width(if (w == 66) 66.dp else 48.dp).fillMaxHeight(), Alignment.Center) {
                Box(Modifier.size(w.dp), Alignment.Center) { cells.getOrNull(i)?.invoke() }
            }
        }
    }
}

private fun CacheDrawScope.deckMark(scene: ShelfScene, p: SceneInk, top: Boolean): DrawResult {
    val u = 1.dp.toPx(); val w = size.width; val h = size.height; val cx = w / 2
    val y = h - (if (top) 2f else 3f) * u; val a = if (top) 0.45f else 0.7f
    val path = Path()
    when (scene) {
        ShelfScene.Tide -> {
            val s = 16f * u; var x = w * 0.06f; path.moveTo(x, y)
            while (x + s <= w * 0.8f) { path.quadraticTo(x + s / 4, y - 2f * u, x + s / 2, y); path.quadraticTo(x + 3 * s / 4, y + 2f * u, x + s, y); x += s }
        }
        ShelfScene.Wind -> { path.moveTo(w * 0.1f, y - 3f * u); path.quadraticTo(cx, y + 3f * u, w * 0.9f, y - 3f * u) }
        ShelfScene.Table -> { path.moveTo(cx - 2.5f * u, h); path.lineTo(cx + 2.5f * u, h); path.lineTo(cx, y - 2f * u); path.close() }
        else -> Unit
    }
    val n = floor(w * 0.38f / (8f * u)).toInt()
    return onDrawBehind {
        val ln = p.line.copy(alpha = a); val dt = p.detail.copy(alpha = a)
        when (scene) {
            ShelfScene.Table -> {
                drawLine(ln, Offset(cx - n * 8f * u, y), Offset(cx + n * 8f * u, y), u)
                for (k in -n..n) { val t = if (k % 5 == 0) 4f * u else 2f * u; drawLine(ln, Offset(cx + k * 8f * u, y), Offset(cx + k * 8f * u, y - t), 0.75f * u) }
                drawPath(path, p.accent)
            }
            ShelfScene.Garden -> {
                drawLine(ln, Offset(w * 0.06f, y), Offset(w * 0.62f, y), u)
                drawLine(ln, Offset(w * 0.06f, y - 3f * u), Offset(w * 0.6f, y - 3f * u), u)
                for (r in listOf(4f, 7f)) drawArc(ln, 180f, 180f, false, Offset(w * 0.74f - r * u, y - r * u), Size(2 * r * u, 2 * r * u), style = Stroke(u))
                drawCircle(dt, 2f * u, Offset(w * 0.74f, y))
                drawLine(ln, Offset(w * 0.84f, y), Offset(w * 0.94f, y), u)
            }
            ShelfScene.Rail -> {
                drawLine(ln, Offset(w * 0.04f, y), Offset(w * 0.96f, y), u)
                drawLine(ln, Offset(w * 0.04f, y - 3f * u), Offset(w * 0.96f, y - 3f * u), u)
                drawLine(dt, Offset(w * 0.3f, y - 1.5f * u), Offset(w * 0.7f, y - 1.5f * u), 0.6f * u)
                drawCircle(dt, 1.4f * u, Offset(w * 0.04f, y - 1.5f * u)); drawCircle(dt, 1.4f * u, Offset(w * 0.96f, y - 1.5f * u))
            }
            ShelfScene.Wind -> {
                drawPath(path, ln, style = Stroke(u))
                val d = Path().apply { moveTo(cx, y - 2.5f * u); lineTo(cx + 2.5f * u, y); lineTo(cx, y + 2.5f * u); lineTo(cx - 2.5f * u, y); close() }
                drawPath(d, p.accent)
                drawLine(p.accent, Offset(cx, y), Offset(cx - 2f * u, h), 0.75f * u); drawLine(p.accent, Offset(cx, y), Offset(cx + 2f * u, h), 0.75f * u)
            }
            ShelfScene.Pixel -> for (k in -n..n) {
                val c = if (k % 2 == 0) p.accent else p.detail
                drawRect(c.copy(alpha = a), Offset(cx + k * 9f * u - 1.5f * u, y - 1.5f * u), Size(3f * u, 3f * u))
            }
            ShelfScene.Tide -> { drawPath(path, dt, style = Stroke(u)); drawCircle(p.accent.copy(alpha = a), 2.5f * u, Offset(w * 0.88f, y - u), style = Stroke(u)) }
            ShelfScene.Native -> Unit
        }
    }
}
