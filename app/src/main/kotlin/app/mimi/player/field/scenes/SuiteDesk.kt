package app.mimi.player.field.scenes

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import app.mimi.player.ui.press.PressSurface
import app.mimi.player.ui.press.pressSurface
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
internal fun DeskQuery(ui: SceneUi, query: String, edit: (String) -> Unit, close: () -> Unit) {
    val p = ui.paint
    val focus = LocalFocusManager.current
    Row(
        Modifier.fillMaxWidth().background(p.ground).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        BasicTextField(
            value = query, onValueChange = edit, singleLine = true,
            textStyle = ui.body.copy(color = p.ink), cursorBrush = SolidColor(p.accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
            modifier = Modifier.weight(1f).height(48.dp).testTag("scene-search"),
            decorationBox = { inner ->
                Box(
                    Modifier.fillMaxSize().pressSurface(PressSurface.Field, 13.dp)
                        .drawBehind { lead(ui.scene, p, Offset(20.dp.toPx(), size.height / 2f), 1.dp.toPx()) }
                        .padding(start = 40.dp, end = 14.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (query.isEmpty()) Text("查找作品、分组或曲名", style = ui.body, color = p.quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    inner()
                }
            }
        )
        SceneKey(p, "关闭", "back", true, false, { focus.clearFocus(); close() }, Modifier.size(48.dp).testTag("scene-close"))
    }
}

@Composable
internal fun DeskEmpty(ui: SceneUi, message: String, primary: String?, onPrimary: () -> Unit) {
    val p = ui.paint
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 320.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Canvas(Modifier.size(200.dp, 120.dp).clearAndSetSemantics {}) { vignette(ui.scene, p) }
            Text(message, style = ui.body, color = p.quiet, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (primary != null) SceneAction(ui, primary, onPrimary)
        }
    }
}

@Composable
internal fun DeskPeek(ui: SceneUi, work: String, title: String, collect: Boolean, onCollect: () -> Unit) {
    val p = ui.paint
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp, max = 126.dp).clip(shape).background(p.face).border(1.dp, p.line, shape)
            .padding(start = 14.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Canvas(Modifier.size(24.dp).clearAndSetSemantics {}) { lead(ui.scene, p, center, 1.dp.toPx()) }
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(work, style = ui.meta, color = p.quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(title, style = ui.body, color = p.ink, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        if (collect) SceneAction(ui, "取片", onCollect)
    }
}

@Composable
private fun SceneAction(ui: SceneUi, label: String, onClick: () -> Unit) {
    val p = ui.paint
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    Box(
        Modifier.defaultMinSize(minWidth = 72.dp, minHeight = 48.dp).widthIn(max = 200.dp)
            .sceneButtonFace(lit = true, down = pressed)
            .clickable(src, null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center
    ) { Text(label, style = ui.body, color = p.face, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

private fun DrawScope.lead(s: ShelfScene, p: SceneInk, c: Offset, k: Float) {
    val st = Stroke(1.3f * k, cap = StrokeCap.Round)
    when (s) {
        ShelfScene.Table -> {
            drawCircle(p.detail, 9f * k, c, style = st); drawCircle(p.detail, 4.5f * k, c, style = st)
            drawLine(p.accent, Offset(c.x + 6.4f * k, c.y - 6.4f * k), Offset(c.x + 8.6f * k, c.y - 8.6f * k), 2f * k, StrokeCap.Round)
        }
        ShelfScene.Garden -> {
            val leaf = Path().apply { moveTo(c.x - 8 * k, c.y + 7 * k); quadraticTo(c.x - 7 * k, c.y - 7 * k, c.x + 8 * k, c.y - 7 * k); quadraticTo(c.x + 7 * k, c.y + 7 * k, c.x - 8 * k, c.y + 7 * k); close() }
            drawPath(leaf, p.detail); drawLine(p.face, Offset(c.x - 5 * k, c.y + 4 * k), Offset(c.x + 5 * k, c.y - 4 * k), 1.1f * k)
        }
        ShelfScene.Rail -> {
            drawRoundRect(p.detail, Offset(c.x - 10 * k, c.y - 3.5f * k), Size(20 * k, 7 * k), CornerRadius(3.5f * k), style = st)
            drawLine(p.accent, Offset(c.x - 6 * k, c.y), Offset(c.x + 6 * k, c.y), 1.2f * k, StrokeCap.Round)
        }
        ShelfScene.Wind -> {
            drawLine(p.quiet, Offset(c.x, c.y - 11 * k), Offset(c.x, c.y - 5 * k), st.width)
            drawCircle(p.accent, 2f * k, Offset(c.x, c.y - 6 * k))
            drawArc(p.detail, 180f, 180f, false, Offset(c.x - 7 * k, c.y - 4 * k), Size(14 * k, 14 * k), style = st)
            drawLine(p.detail, Offset(c.x - 7 * k, c.y + 3 * k), Offset(c.x + 7 * k, c.y + 3 * k), st.width)
            drawLine(p.quiet, Offset(c.x, c.y + 3 * k), Offset(c.x, c.y + 10 * k), st.width)
        }
        ShelfScene.Pixel -> {
            val b = 3.5f * k; val o0 = Offset(c.x - 2.5f * b, c.y - 2.5f * b)
            listOf(0 to 0, 1 to 0, 2 to 0, 0 to 1, 2 to 1, 0 to 2, 1 to 2, 2 to 2).forEach { (x, y) -> drawRect(p.accent, Offset(o0.x + x * b, o0.y + y * b), Size(b, b)) }
            drawRect(p.detail, Offset(o0.x + 3 * b, o0.y + 3 * b), Size(b, b)); drawRect(p.detail, Offset(o0.x + 4 * b, o0.y + 4 * b), Size(b, b))
        }
        ShelfScene.Tide -> {
            val w = Path().apply { moveTo(c.x - 10 * k, c.y + 3 * k); quadraticTo(c.x - 5 * k, c.y - 3 * k, c.x, c.y + 3 * k); quadraticTo(c.x + 5 * k, c.y + 9 * k, c.x + 10 * k, c.y + 3 * k) }
            drawPath(w, p.detail, style = Stroke(2f * k, cap = StrokeCap.Round)); drawCircle(p.accent, 2.8f * k, Offset(c.x + 4 * k, c.y - 6 * k))
        }
        else -> drawCircle(p.quiet, 7f * k, c, style = st)
    }
}

private fun DrawScope.vignette(s: ShelfScene, p: SceneInk) {
    val u = size.height / 120f; val cx = size.width / 2f; val cy = size.height / 2f
    val st = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round)
    fun o(x: Float, y: Float) = Offset(cx + x * u, cy + y * u)
    when (s) {
        ShelfScene.Table -> {
            drawCircle(p.line, 52 * u, center, style = st); drawCircle(p.detail, 44 * u, center, style = st); drawCircle(p.detail, 14 * u, center, style = st)
            for (i in 0 until 10) { val a = (130 + i * 26) * PI.toFloat() / 180f; drawCircle(p.quiet, 5.5f * u, o(cos(a) * 30, sin(a) * 30), style = st) }
            val a = 60 * PI.toFloat() / 180f
            drawLine(p.accent, o(cos(a) * 40, sin(a) * 40), o(cos(a) * 56, sin(a) * 56), 3.dp.toPx(), StrokeCap.Round)
        }
        ShelfScene.Garden -> {
            val moss = Path().apply { moveTo(cx - 80 * u, cy + 22 * u); quadraticTo(cx - 48 * u, cy - 26 * u, cx - 8 * u, cy + 22 * u); close() }
            drawPath(moss, p.detail.copy(alpha = 0.28f)); drawPath(moss, p.detail, style = st)
            drawOval(p.quiet, o(14f, 8f), Size(36 * u, 18 * u), style = st); drawOval(p.line, o(4f, 2f), Size(56 * u, 30 * u), style = st)
            drawLine(p.line, o(-88f, 38f), o(88f, 38f), st.width); drawLine(p.line, o(-70f, 46f), o(70f, 46f), st.width)
            rotate(-8f, o(58f, -30f)) {
                drawRect(p.face, o(50f, -50f), Size(16 * u, 38 * u)); drawRect(p.quiet, o(50f, -50f), Size(16 * u, 38 * u), style = st)
                drawLine(p.accent, o(54f, -42f), o(62f, -42f), st.width)
            }
        }
        ShelfScene.Rail -> {
            drawArc(p.line, 200f, 140f, false, o(-90f, -56f), Size(180 * u, 60 * u), style = st)
            listOf(-16f, 16f).forEach { y -> drawLine(p.detail, o(-84f, y), o(84f, y), 2.dp.toPx(), StrokeCap.Round); drawCircle(p.line, 3 * u, o(-84f, y)); drawCircle(p.line, 3 * u, o(84f, y)) }
            drawLine(p.accent, o(-84f, 0f), o(84f, 0f), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6 * u, 4 * u)))
            drawRoundRect(p.face, o(8f, -26f), Size(30 * u, 52 * u), CornerRadius(3 * u)); drawRoundRect(p.quiet, o(8f, -26f), Size(30 * u, 52 * u), CornerRadius(3 * u), style = st)
            drawLine(p.accent, o(23f, -18f), o(23f, 18f), 2.dp.toPx(), StrokeCap.Round)
        }
        ShelfScene.Wind -> {
            drawLine(p.line, o(-92f, -52f), o(92f, -52f), 2.dp.toPx(), StrokeCap.Round)
            listOf(Triple(0f, 20f, 48f), Triple(-52f, 11f, 30f)).forEach { (x, r, tail) ->
                drawLine(p.quiet, o(x, -52f), o(x, -30f), st.width); drawCircle(p.accent, 3.5f * u, o(x, -34f))
                drawArc(p.detail, 180f, 180f, false, o(x - r, -30f), Size(2 * r * u, 2 * r * u), style = st); drawLine(p.detail, o(x - r, -30f + r), o(x + r, -30f + r), st.width)
                drawLine(p.quiet, o(x, -30f + r), o(x, -30f + r + tail * 0.4f), st.width)
                drawRect(p.quiet, o(x - 6f, -30f + r + tail * 0.4f), Size(12 * u, tail * 0.6f * u), style = st)
            }
            val vine = Path().apply { moveTo(cx + 92 * u, cy - 52 * u); quadraticTo(cx + 84 * u, cy - 30 * u, cx + 66 * u, cy - 22 * u) }
            drawPath(vine, p.line, style = st); drawCircle(p.detail, 11 * u, o(62f, -18f), style = st); drawCircle(p.quiet, 3 * u, o(62f, -18f))
        }
        ShelfScene.Pixel -> {
            val q = 6 * u; val l = cx - 60 * u; val t = cy - 46 * u; val r = cx + 60 * u; val b = cy + 30 * u
            val crt = Path().apply {
                moveTo(l + q, t); lineTo(r - q, t); lineTo(r - q, t + q); lineTo(r, t + q); lineTo(r, b - q); lineTo(r - q, b - q); lineTo(r - q, b)
                lineTo(l + q, b); lineTo(l + q, b - q); lineTo(l, b - q); lineTo(l, t + q); lineTo(l + q, t + q); close()
            }
            drawPath(crt, p.line, style = Stroke(2.dp.toPx()))
            var y = t + 2 * q; while (y < b - 3 * q) { drawLine(p.line.copy(alpha = 0.5f), Offset(l + 2 * q, y), Offset(r - 2 * q, y), 1.dp.toPx()); y += 8 * u }
            listOf(3 to 0, 4 to 0, 5 to 1, 5 to 2, 3 to 1, 3 to 2, 3 to 3, 3 to 4, 3 to 5, 3 to 6, 0 to 6, 1 to 6, 2 to 6, 0 to 7, 1 to 7, 2 to 7, 3 to 7)
                .forEach { (x, yy) -> drawRect(p.accent, o(-15f + x * 5, -34f + yy * 5), Size(5 * u, 5 * u)) }
            drawLine(p.detail, Offset(l + 2 * q, b - 2 * q), Offset(r - 2 * q, b - 2 * q), 2.dp.toPx())
            drawRect(p.detail, Offset(cx - 24 * u, b + 6 * u), Size(48 * u, 6 * u))
        }
        ShelfScene.Tide -> {
            drawCircle(p.accent, 10 * u, o(58f, -36f), style = st)
            for (i in 0..2) {
                val y = cy + (-14f + 12f * i) * u
                val wave = Path().apply { moveTo(cx - 90 * u, y); for (j in 0 until 9) quadraticTo(cx + (-80f + 20f * j) * u, y + (if (j % 2 == 0) -6f else 6f) * u, cx + (-70f + 20f * j) * u, y) }
                drawPath(wave, p.detail.copy(alpha = 1f - 0.28f * i), style = st)
            }
            for (j in 0 until 9) drawRect(p.line, o(-54f + 12f * j, 22f), Size(12 * u, 30 * u), style = st)
            listOf(0, 1, 3, 4, 5, 7).forEach { j -> drawRect(p.quiet, o(-54f + 12f * j + 8.5f, 22f), Size(7 * u, 18 * u)) }
        }
        else -> drawCircle(p.line, 40 * u, center, style = st)
    }
}
