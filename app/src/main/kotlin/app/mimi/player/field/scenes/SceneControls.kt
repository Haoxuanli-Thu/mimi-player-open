package app.mimi.player.field.scenes

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.roundToInt

private fun Color.f(a: Float) = copy(alpha = alpha * a)

@Composable internal fun SceneControls(
  work:String, track:String, duration:String, current:Int, count:Int, levels:List<String>, level:Int, playing:Boolean, enabled:Boolean,
  ink:Color, muted:Color, paper:Color, accent:Color, hair:Color, body:TextStyle, title:TextStyle,
  onScrub:(Int)->Unit, onLevel:(Int)->Unit, onOpen:()->Unit, onBrowse:()->Unit, onPlay:()->Unit, onPlayer:()->Unit,
  modifier:Modifier=Modifier, workLabel:String="打开专辑") {
  val n = max(count, 0)
  val cur = if (n > 0) current.coerceIn(0, n - 1) else 0
  val lv = if (levels.isEmpty()) -1 else level.coerceIn(0, levels.lastIndex)
  val a = if (enabled) 1f else 0.4f
  Box(
    modifier.fillMaxWidth().background(paper)
      .drawBehind { drawLine(hair, Offset(0f, 0f), Offset(size.width, 0f), 1f) }
      .padding(top = 2.dp),
    contentAlignment = Alignment.TopCenter
  ) {
    Column(Modifier.widthIn(max = 600.dp).fillMaxWidth().padding(horizontal = 8.dp)) {
      Row(Modifier.fillMaxWidth().heightIn(min = 62.dp), verticalAlignment = Alignment.CenterVertically) {
        PlayKnob(playing, enabled, ink, paper, a, onPlay)
        Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
          Line("scene-open", workLabel, enabled && work.isNotBlank(), 28.dp, onOpen) {
            Text(work.ifBlank { "—" }, color = muted.f(a), style = body, maxLines = 1, overflow = TextOverflow.Ellipsis)
          }
          Line("scene-player", "播放并打开播放器", enabled && track.isNotBlank(), 34.dp, onPlayer) {
            Row(Modifier.fillMaxWidth()) {
              Text(track.ifBlank { "—" }, Modifier.weight(1f, fill = false).alignByBaseline(), color = ink.f(a),
                style = title, maxLines = 1, overflow = TextOverflow.Ellipsis)
              if (duration.isNotBlank()) Text(duration, Modifier.padding(start = 8.dp).alignByBaseline(),
                color = muted.f(a), style = body, maxLines = 1, softWrap = false)
            }
          }
        }
        Box(
          Modifier.size(48.dp).clip(CircleShape).testTag("scene-browse")
            .clickable(enabled = enabled, onClickLabel = "浏览作品与曲目", role = Role.Button, onClick = onBrowse)
            .semantics { contentDescription = "浏览作品与曲目" },
          contentAlignment = Alignment.Center
        ) {
          Canvas(Modifier.size(18.dp)) {
            val sw = 1.5.dp.toPx()
            for (r in 0..2) {
              val y = size.height * (0.2f + 0.3f * r)
              drawCircle(ink.f(a), 1.4.dp.toPx(), Offset(1.5.dp.toPx(), y))
              drawLine(ink.f(a), Offset(5.dp.toPx(), y), Offset(size.width * if (r == 1) 0.75f else 1f, y), sw, StrokeCap.Round)
            }
          }
        }
      }
      Ruler(n, cur, enabled, muted, accent, hair, onScrub)
      Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
          levels.forEachIndexed { i, label ->
            LevelTab(i, label, i == lv, enabled, ink, muted, accent, body) { if (i != lv) onLevel(i) }
          }
        }
        if (n > 0) Text(
          "${(cur + 1).toString().padStart(2, '0')} / ${n.toString().padStart(2, '0')}",
          Modifier.padding(horizontal = 8.dp).clearAndSetSemantics { contentDescription = "第${cur + 1}首，共${n}首" },
          color = muted.f(a * 0.8f), style = body, maxLines = 1, softWrap = false
        )
      }
    }
  }
}

@Composable private fun Line(tag: String, label: String, on: Boolean, minH: Dp, onClick: () -> Unit, content: @Composable () -> Unit) {
  Box(
    Modifier.fillMaxWidth().heightIn(min = minH).testTag(tag)
      .clickable(enabled = on, onClickLabel = label, role = Role.Button, onClick = onClick),
    contentAlignment = Alignment.CenterStart
  ) { content() }
}

@Composable private fun PlayKnob(playing: Boolean, on: Boolean, ink: Color, paper: Color, a: Float, onPlay: () -> Unit) {
  val src = remember { MutableInteractionSource() }
  val pressed by src.collectIsPressedAsState()
  val s by animateFloatAsState(if (pressed) 0.9f else 1f, spring(0.55f, Spring.StiffnessMedium), label = "knob")
  Box(
    Modifier.size(48.dp)
      .graphicsLayer { scaleX = s; scaleY = s; shape = CircleShape; clip = true; shadowElevation = if (on) 3.dp.toPx() * s else 0f }
      .background(ink.f(a)).testTag("scene-play")
      .clickable(src, LocalIndication.current, enabled = on, onClickLabel = if (playing) "暂停" else "播放", role = Role.Button, onClick = onPlay)
      .semantics { contentDescription = if (playing) "暂停" else "播放" },
    contentAlignment = Alignment.Center
  ) {
    Canvas(Modifier.size(16.dp)) {
      val w = size.width; val h = size.height
      if (playing) {
        drawLine(paper, Offset(w * 0.3f, h * 0.12f), Offset(w * 0.3f, h * 0.88f), w * 0.2f, StrokeCap.Round)
        drawLine(paper, Offset(w * 0.7f, h * 0.12f), Offset(w * 0.7f, h * 0.88f), w * 0.2f, StrokeCap.Round)
      } else drawPath(Path().apply { moveTo(w * 0.22f, 0f); lineTo(w, h / 2); lineTo(w * 0.22f, h); close() }, paper)
    }
  }
}

@Composable private fun Ruler(n: Int, cur: Int, on: Boolean, muted: Color, accent: Color, hair: Color, onScrub: (Int) -> Unit) {
  val total by rememberUpdatedState(n)
  val now by rememberUpdatedState(cur)
  val scrub by rememberUpdatedState(onScrub)
  var drag by remember { mutableStateOf<Int?>(null) }
  var fine by remember { mutableStateOf(false) }
  val src = remember { MutableInteractionSource() }
  val focused by src.collectIsFocusedAsState()
  val live = on && n > 0
  val a = if (on) 1f else 0.4f
  val pos by animateFloatAsState(if (n > 1) (drag ?: cur) / (n - 1f) else 0f,
    if (drag != null) snap() else spring(0.8f, Spring.StiffnessMediumLow), label = "ruler")
  fun step(to: Int) { val i = to.coerceIn(0, max(total - 1, 0)); if (live && i != now) scrub(i) }
  Canvas(
    Modifier.fillMaxWidth().height(40.dp).testTag("scene-ruler")
      .semantics {
        contentDescription = "曲目定位"
        stateDescription = if (n > 0) "第${cur + 1}首，共${n}首" else "无曲目"
        progressBarRangeInfo = ProgressBarRangeInfo(cur.toFloat(), 0f..max(n - 1, 1).toFloat(), max(n - 2, 0))
        if (live) setProgress("定位曲目") { v -> step(v.roundToInt()); true } else disabled()
      }
      .onKeyEvent { e ->
        if (!live || e.type != KeyEventType.KeyDown) false else when (e.key) {
          Key.DirectionLeft -> { step(now - 1); true }
          Key.DirectionRight -> { step(now + 1); true }
          Key.PageUp -> { step(now - max(1, total / 10)); true }
          Key.PageDown -> { step(now + max(1, total / 10)); true }
          Key.MoveHome -> { step(0); true }
          Key.MoveEnd -> { step(total - 1); true }
          else -> false
        }
      }
      .focusable(live, src)
      .pointerInput(live) {
        if (!live) return@pointerInput
        val inset = 8.dp.toPx(); val fineAt = 28.dp.toPx()
        awaitEachGesture {
          val down = awaitFirstDown()
          val t = total
          if (t <= 0) return@awaitEachGesture
          val span = (size.width - 2 * inset).coerceAtLeast(1f)
          var x = down.position.x.coerceIn(inset, inset + span)
          var last = now
          val emit = {
            val i = if (t <= 1) 0 else (((x - inset) / span) * (t - 1)).roundToInt().coerceIn(0, t - 1)
            drag = i
            if (i != last) { last = i; scrub(i) }
          }
          down.consume(); emit()
          try {
            while (true) {
              val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
              if (!ch.pressed) { ch.consume(); break }
              fine = down.position.y - ch.position.y > fineAt
              x = (x + (ch.position.x - ch.previousPosition.x) * if (fine) 0.2f else 1f).coerceIn(inset, inset + span)
              ch.consume(); emit()
            }
          } finally { drag = null; fine = false }
        }
      }
  ) {
    val inset = 8.dp.toPx(); val span = (size.width - 2 * inset).coerceAtLeast(1f); val base = size.height * 0.72f
    drawLine(hair.f(a), Offset(inset, base), Offset(inset + span, base), 1.dp.toPx())
    if (n > 0) {
      val ticks = minOf(n, (span / 3.dp.toPx()).toInt().coerceAtLeast(2))
      for (t in 0 until ticks) {
        val idx = if (ticks <= 1) 0 else (t.toLong() * (n - 1) / (ticks - 1)).toInt()
        val x = inset + if (n > 1) span * idx / (n - 1f) else 0f
        val h = when { idx % 10 == 0 -> 10.dp; idx % 5 == 0 -> 7.dp; else -> 4.dp }.toPx()
        drawLine(muted.f(a * 0.7f), Offset(x, base - h), Offset(x, base), 1.dp.toPx())
      }
      val mx = inset + span * pos
      drawLine(accent.f(a), Offset(mx, base - 16.dp.toPx()), Offset(mx, base + 4.dp.toPx()), 2.dp.toPx(), StrokeCap.Round)
      drawCircle(accent.f(a), 2.5.dp.toPx(), Offset(mx, base - 18.dp.toPx()))
      if (fine) drawLine(accent.f(0.6f), Offset(mx - 14.dp.toPx(), base + 8.dp.toPx()), Offset(mx + 14.dp.toPx(), base + 8.dp.toPx()), 1.dp.toPx())
    }
    if (focused) drawLine(accent.f(0.5f), Offset(inset, size.height - 1f), Offset(inset + span, size.height - 1f), 1.dp.toPx())
  }
}

@Composable private fun LevelTab(i: Int, label: String, sel: Boolean, on: Boolean, ink: Color, muted: Color, accent: Color, body: TextStyle, onClick: () -> Unit) {
  val u by animateFloatAsState(if (sel) 1f else 0f, spring(0.6f, Spring.StiffnessMediumLow), label = "tab")
  val a = if (on) 1f else 0.4f
  Box(
    Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).testTag("scene-level-$i")
      .selectable(sel, on, Role.Tab, onClick = onClick).padding(horizontal = 8.dp)
      .drawBehind {
        val w = 14.dp.toPx() * u; val y = size.height / 2 + 12.dp.toPx()
        if (u > 0.01f) drawLine(accent.f(a * u), Offset(size.width / 2 - w / 2, y), Offset(size.width / 2 + w / 2, y), 1.5.dp.toPx(), StrokeCap.Round)
      },
    contentAlignment = Alignment.Center
  ) {
    Text(label, color = (if (sel) ink else muted).f(a), style = body, maxLines = 1, softWrap = false)
  }
}
