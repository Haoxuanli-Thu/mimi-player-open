package app.mimi.player.field.scenes

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mimi.player.core.PlaybackState
import app.mimi.player.field.ui.formatTrackTime
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** One unpainted plane over the live scene. Only the keys and glyphs request optical glass. */
@Composable
internal fun LandscapeShelf(
    ui: SceneUi, safe: WindowInsets, samples: StateFlow<PlaybackState>, cut: PlayingCut,
    desk: DeskMode, measured: (Int) -> Unit,
) {
    val reveal by animateFloatAsState(if (desk.hidden) 0f else 1f,
        tween(if (desk.hidden) 290 else 365, easing = LinearEasing), label = "shelfReveal")
    if (desk.hidden && reveal <= 0f) return
    val margin = safe.union(WindowInsets.systemGestures.only(WindowInsetsSides.Horizontal))
        .union(WindowInsets(left = 18.dp, right = 18.dp))
    BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(margin).padding(horizontal = 5.dp)
        .then(if (desk.hidden) Modifier.clearAndSetSemantics {} else Modifier)) {
        val compact = maxHeight < 268.dp
        LandscapeKeys(ui,reveal)
        if (ui.now != null) {
            val display = phase(reveal,0f)
            val footer = margin.getBottom(LocalDensity.current)
            ShelfTransport(ui,ui.now,samples,cut,compact,Modifier.align(Alignment.BottomCenter)
                .width((maxWidth-158.dp).coerceIn(minOf(192.dp,maxWidth),596.dp))
                .onSizeChanged { measured(it.height+footer) }
                .graphicsLayer { alpha=display;translationY=(1-display)*9.dp.toPx() })
        } else SideEffect { measured(0) }
    }
}

internal fun phase(value:Float,delay:Float) =
    FastOutSlowInEasing.transform(((value-delay)/.76f).coerceIn(0f,1f))

/** One text pass. The renderer softens only the measured text footprint. */
@Composable
private fun LetteringLine(text:String,style:TextStyle,ink:Color,lines:Int=1) {
    val density=LocalDensity.current.density
    val shade=if(ink.red>.5f)Color.Black.copy(alpha=.42f) else Color.White.copy(alpha=.38f)
    Text(text,color=ink,maxLines=lines,overflow=TextOverflow.Ellipsis,
        style=style.copy(textAlign=TextAlign.Center,
            shadow=Shadow(shade,Offset(0f,density*.45f),density*1.65f)))
}

@Composable
private fun ShelfTransport(
    ui:SceneUi,entry:UiKey,samples:StateFlow<PlaybackState>,cut:PlayingCut,
    compact:Boolean,modifier:Modifier
) {
    val light=SceneEdges.caption ?: ui.bottomLight
    val ink=if(light)Color(0xfffaf8f1) else Color(0xff1c1d1b)
    val motion=rememberThread(samples,cut,entry.enabled,entry.selected)
    val title=ui.song.ifBlank { ui.playingWork }.ifBlank { entry.label }
    val source=ui.playingWork.takeIf { it.isNotBlank() && it!=title }
    Column(modifier.testTag("scene-player")
        .semantics(mergeDescendants=true){role=Role.Button;stateDescription=ui.status}
        .openPlayer(entry).heightIn(min=56.dp).padding(top=5.dp,bottom=5.dp),
        verticalArrangement=Arrangement.Center,
        horizontalAlignment=Alignment.CenterHorizontally) {
        Box(Modifier.optics(ui.glass,6,-7f).threadLight(ui.scene,motion,entry.selected)) {
            LetteringLine(title,ui.body.copy(fontSize=17.sp,lineHeight=23.sp,
                letterSpacing=.25.sp,fontWeight=FontWeight.Medium),ink,if(compact)1 else 2)
        }
        if(source!=null && !compact) Box(Modifier.optics(ui.glass,7,-6f)) {
            LetteringLine(source,ui.meta.copy(fontSize=12.sp,lineHeight=17.sp,
                letterSpacing=.45.sp,fontWeight=FontWeight.Normal),ink.copy(alpha=.88f))
        }
        ShelfProgress(ui,cut,motion,samples,glassInk(ui.bottomLight))
    }
}

private data class Readout(val second:Long,val duration:Long)
private fun PlayingCut.reading(sample:PlaybackState):Readout? {
    if(!matches(sample) || sample.error.isNotBlank() || sample.positionMs<0)return null
    val end=sample.durationMs.takeIf{it>0} ?: durationMs
    if(end<=0L)return null
    return Readout(sample.positionMs.coerceAtMost(end)/1000,end)
}

@Composable
private fun ShelfProgress(ui:SceneUi,cut:PlayingCut,motion:ThreadMotion,samples:StateFlow<PlaybackState>,ink:Color) {
    val flow=remember(samples,cut){samples.map { cut.reading(it) }.distinctUntilChanged()}
    val value by flow.collectAsState(cut.reading(samples.value))
    val clock=value ?: return
    val time=ui.mark.copy(fontSize=12.sp,lineHeight=16.sp,fontWeight=FontWeight.Normal)
    Row(Modifier.fillMaxWidth().height(23.dp).optics(ui.glass,8,-2f),verticalAlignment=Alignment.CenterVertically) {
        LetteringLine(if(clock.second==0L)"0:00" else formatTrackTime(clock.second*1000),time,ink.copy(alpha=.9f))
        Box(Modifier.weight(1f).padding(horizontal=6.dp),contentAlignment=Alignment.Center) {
            Canvas(Modifier.fillMaxWidth().height(20.dp)) {
                val edge=7.dp.toPx()
                val fraction=motion.fraction
                if(fraction !in 0f..1f || size.width<=edge*2)return@Canvas
                val tip=Offset(edge+(size.width-2*edge)*fraction,center.y)
                val a=Offset(edge,center.y)
                val b=Offset(size.width-edge,center.y)
                val contrast=if(ink==Color.White)Color.Black else Color.White
                // Each strand already carries its own cursor at this fraction.
                drawLine(contrast.copy(alpha=.26f),a,b,3.dp.toPx(),StrokeCap.Round)
                drawLine(ink.copy(alpha=.24f),a,b,2.dp.toPx(),StrokeCap.Round)
                drawLine(ink.copy(alpha=.72f),a,tip,2.dp.toPx(),StrokeCap.Round)
            }
            Strand(ui,motion)
        }
        LetteringLine(formatTrackTime(clock.duration),time,ink.copy(alpha=.9f))
    }
}
