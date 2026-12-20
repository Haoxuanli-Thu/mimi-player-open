package app.mimi.player.field.scenes

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

private val Captions = mapOf(
    "search" to "搜索", "settings" to "设置", "list" to "列表", "book" to "目录", "back" to "收起",
    "now" to "在播", "pause" to "暂停", "play" to "播放", "ost" to "原声", "ambient" to "氛围",
    "favorite" to "收藏", "works" to "作品", "album" to "专辑", "heartOn" to "已收藏", "heartOff" to "收藏",
)

private fun captionFor(label: String, glyph: String) =
    if (label.length in 1..3) label else Captions[glyph] ?: label.take(3)

private fun Float.rad() = this * (PI.toFloat() / 180f)

@Composable
internal fun SceneKey(
    paint: SceneInk, label: String, glyph: String, enabled: Boolean,
    selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, caption: Boolean = false,
    lightInk: Boolean = paint.night, engagement: (() -> Float)? = null,
) {
    val source = rememberSeatSource(caption, selected)
    val pressed by source.collectIsPressedAsState()
    val press = animateFloatAsState(if (pressed && enabled) 1f else 0f, spring(0.5f, 900f), label = "keyPress")
    BoxWithConstraints(
        modifier = modifier
            .graphicsLayer { alpha = if (enabled) 1f else 0.42f }
            .testTag("scene_key_$glyph")
            .semantics { contentDescription = label; if (caption) this.selected = selected }
            .clickable(
                interactionSource = source, indication = null, enabled = enabled,
                role = if (caption) Role.Tab else Role.Button, onClick = onClick,
            )
            .then(if (caption) Modifier else Modifier.padding(2.dp)
                .lensSurface(GlassRole.Key, lightInk, depth = press))
            .seatContents(press, selectedCaption = caption && selected),
        contentAlignment = Alignment.Center,
    ) {
        val stacked = caption && maxWidth < 96.dp
        val text = if (caption) captionFor(label, glyph) else null
        val tone = glassInk(if (selected && caption) !lightInk else lightInk)
        val spin = selected && enabled && glyph == "now"
        when {
            text == null -> GlyphMark(glyph, paint, tone, spin, Modifier.size(if(engagement==null)22.dp else 24.dp),engagement,press)
            stacked -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                GlyphMark(glyph, paint, tone, spin, Modifier.size(if(engagement==null)17.dp else 22.dp),engagement,press)
                KeyCaption(text, tone, selected, if(engagement==null)11f else 12f)
            }
            else -> Row(
                Modifier.padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                GlyphMark(glyph, paint, tone, spin, Modifier.size(20.dp))
                KeyCaption(text, tone, selected, 12f)
            }
        }
    }
}

@Composable
private fun KeyCaption(text: String, color: Color, strong: Boolean, base: Float) {
    val density = LocalDensity.current
    val em = base * min(density.fontScale, 1.3f)
    val size = with(density) { em.dp.toSp() }
    val line = with(density) { (em * 1.2f).dp.toSp() }
    Text(
        text, Modifier.clearAndSetSemantics {}, color = color, fontSize = size, lineHeight = line,
        fontWeight = if (strong) FontWeight.SemiBold else FontWeight.Medium,
        style = androidx.compose.ui.text.TextStyle(shadow = glassShadow(color == Color.White, density.density)),
        maxLines = 1, softWrap = false, overflow = TextOverflow.Clip,
    )
}

@Composable
private fun GlyphMark(glyph: String, k: SceneInk, tone: Color, spin: Boolean, modifier: Modifier,
                      engagement:(()->Float)?=null,press:State<Float>?=null) {
    val angle: State<Float> = if (spin) {
        rememberInfiniteTransition(label = "vinyl")
            .animateFloat(0f, 360f, infiniteRepeatable(tween(4800, easing = LinearEasing)), label = "spin")
    } else remember { mutableFloatStateOf(0f) }
    // Drive the detail with the same spring as the moving seat. No idle loop or second clock.
    Canvas(modifier.graphicsLayer {
        val depth=if(engagement==null)0f else press?.value?.coerceIn(0f,1f)?:0f
        rotationZ = angle.value + if(glyph=="settings")45f*depth else 0f
        val scale = if(glyph=="search")1f+.12f*depth else 1f
        scaleX=scale;scaleY=scale
    }) {
        val s = size.minDimension / 24f
        val engaged=engagement?.invoke()?.coerceIn(0f,1f)?:0f
        val depth=if(engagement==null)0f else press?.value?.coerceIn(0f,1f)?:0f
        translate((size.width - 24f * s) / 2f, (size.height - 24f * s) / 2f) {
            scale(s, s, Offset.Zero) { drawGlyph(glyph, k, tone,engaged,depth) }
        }
    }
}

private fun heart() = Path().apply {
    moveTo(12f, 20f); cubicTo(6f, 16f, 3f, 12.6f, 3f, 8.9f); cubicTo(3f, 6.2f, 5.1f, 4.2f, 7.6f, 4.2f)
    cubicTo(9.4f, 4.2f, 11f, 5.2f, 12f, 6.8f); cubicTo(13f, 5.2f, 14.6f, 4.2f, 16.4f, 4.2f)
    cubicTo(18.9f, 4.2f, 21f, 6.2f, 21f, 8.9f); cubicTo(21f, 12.6f, 18f, 16f, 12f, 20f); close()
}

private fun DrawScope.drawGlyph(glyph: String, k: SceneInk, c: Color,engaged:Float,depth:Float) {
    val st = Stroke(1.7f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val o = Offset(12f, 12f)
    fun seg(x1: Float, y1: Float, x2: Float, y2: Float, w: Float = 1.7f) = drawLine(c, Offset(x1, y1), Offset(x2, y2), w, StrokeCap.Round)
    fun line(path: Path) = drawPath(path, c, style = st)
    when (glyph) {
        "search" -> { drawCircle(c, 6f, Offset(10.5f, 10.5f), style = st); seg(15f, 15f, 20f, 20f, 2.2f) }
        "settings" -> {
            for (i in 0 until 8) { val a = i * 45f.rad(); seg(12f + 6.3f * cos(a), 12f + 6.3f * sin(a), 12f + 8.6f * cos(a), 12f + 8.6f * sin(a), 2.4f) }
            drawCircle(c, 6.3f, o, style = st); drawCircle(c, 2.5f, o, style = st)
        }
        "list" -> for (y in floatArrayOf(7f, 12f, 17f)) { drawCircle(c, 1.2f, Offset(5f, y)); seg(9f, y, 20f, y) }
        "book" -> {
            line(Path().apply {
                moveTo(12f, 6.5f); cubicTo(9.5f, 4.8f, 6f, 4.6f, 3f, 5.6f); lineTo(3f, 18.6f); cubicTo(6f, 17.6f, 9.5f, 17.8f, 12f, 19.5f)
                cubicTo(14.5f, 17.8f, 18f, 17.6f, 21f, 18.6f); lineTo(21f, 5.6f); cubicTo(18f, 4.6f, 14.5f, 4.8f, 12f, 6.5f); close()
            })
            seg(12f, 6.5f, 12f, 19.5f, 1.2f)
        }
        "back" -> line(Path().apply { moveTo(6f, 9.5f); lineTo(12f, 15.5f); lineTo(18f, 9.5f) })
        "now" -> {
            drawCircle(c, 9f, o, style = st)
            drawArc(c, 205f, 70f, false, Offset(5.8f, 5.8f), Size(12.4f, 12.4f), style = Stroke(1f, cap = StrokeCap.Round))
            drawArc(c, 25f, 70f, false, Offset(5.8f, 5.8f), Size(12.4f, 12.4f), style = Stroke(1f, cap = StrokeCap.Round))
            drawCircle(k.accent, 2.8f, o); drawCircle(c, 2.8f, o, style = Stroke(1f)); drawCircle(k.face, 0.8f, o)
        }
        "pause" -> { drawRoundRect(c, Offset(6.5f, 5f), Size(3.6f, 14f), CornerRadius(1f)); drawRoundRect(c, Offset(13.9f, 5f), Size(3.6f, 14f), CornerRadius(1f)) }
        "play" -> { val p = Path().apply { moveTo(8f, 5f); lineTo(19f, 12f); lineTo(8f, 19f); close() }; drawPath(p, c); line(p) }
        "ost" -> {
            val travel=1.45f*(engaged-depth)
            line(Path().apply { moveTo(8f+travel, 8f); lineTo(8f+travel, 3.5f-travel); lineTo(20.5f+travel, 3.5f-travel); lineTo(20.5f+travel, 16f-travel); lineTo(16f, 16f-travel) })
            drawRect(c, Offset(3.5f, 8f), Size(12.5f, 12.5f), style = st)
            seg(6.3f, 8f, 6.3f, 20.5f, 1.1f); drawCircle(c, 2.8f, Offset(11.3f, 14.3f), style = Stroke(1.1f))
        }
        "ambient" -> for (y in floatArrayOf(7f, 12f, 17f)) line(Path().apply {
            moveTo(3f, y); var x = 3f
            repeat(3) {
                val rise=2.2f+engaged*(if(it==1)1.6f else .6f)-depth
                quadraticTo(x + 1.5f, y - rise, x + 3f, y); quadraticTo(x + 4.5f, y + rise, x + 6f, y); x += 6f
            }
        })
        "favorite", "heartOff" -> {
            val shape=heart()
            if(engaged>0f)drawPath(shape,k.accent,alpha=engaged*.92f)
            line(shape)
        }
        "heartOn" -> { drawPath(heart(), k.accent); line(heart()) }
        "works" -> listOf(Rect(3f, 16.2f, 21f, 20f), Rect(4.5f, 10.6f, 19.5f, 14.4f), Rect(3.5f, 5f, 17f, 8.8f)).forEach {
            drawRoundRect(c, it.topLeft, it.size, CornerRadius(1f), style = Stroke(1.5f)); seg(it.left + 3f, it.top, it.left + 3f, it.bottom, 1.1f)
        }
        "album" -> {
            drawArc(c, -90f, 180f, false, Offset(8.5f+1.6f*depth, 5.5f), Size(13f, 13f), style = st)
            drawArc(c, -90f, 180f, false, Offset(13f, 10f), Size(4f, 4f), style = Stroke(1.1f))
            line(Path().apply { moveTo(7f, 5f); lineTo(15f, 5f); lineTo(15f, 19f); lineTo(3f, 19f); lineTo(3f, 9f); close() })
            line(Path().apply { moveTo(7f, 5f); lineTo(7f, 9f); lineTo(3f, 9f) })
        }
        "lock" -> {
            drawRoundRect(c,Offset(5f,10f),Size(14f,11f),CornerRadius(2f),style=st)
            drawArc(c,180f,180f,false,Offset(8f,3f),Size(8f,9f),style=st)
            seg(8f,7f,8f,10f)
            seg(16f,7f,16f,10f)
            seg(12f,14f,12f,17f)
        }
        else -> drawCircle(c, 2f, o)
    }
}

/** On the player, directory and preview the surrounding deck supplies the base colour. */
@Composable
internal fun Modifier.sceneButtonFace(lit: Boolean, down: Boolean): Modifier {
    val night = LocalSceneLook.current?.paint?.night == true
    return seatedAction(lit, night != lit, down)
}
