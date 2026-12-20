package app.mimi.player.field.scenes

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterIsInstance
import kotlin.math.abs

/** Fixed hit cells. The glass and the moving parts share one centre line per side. */
@Composable
internal fun BoxWithConstraintsScope.LandscapeKeys(ui: SceneUi, reveal: Float) {
    val tools = listOfNotNull(ui.search, ui.settings, ui.lock)
    val shelf = listOfNotNull(ui.back, ui.open.takeIf { it.enabled && ui.scene != ShelfScene.Wind })
    val gap = if (shelf.isEmpty()) 0.dp else if (maxHeight < 270.dp) 8.dp else 14.dp
    val cell = minOf(53.dp, (maxHeight - gap) / (tools.size + shelf.size))
    val left = keyFinish(ui.scene, ui.topLight)
    val right = keyFinish(ui.scene, ui.bottomLight)
    Column(Modifier.align(Alignment.CenterStart).width(56.dp),
        verticalArrangement = Arrangement.spacedBy(gap)) {
        if (shelf.isNotEmpty()) Rocker(shelf, ui.glass, 0, cell, left, reveal)
        Rocker(tools, ui.glass, 3, cell, left, reveal)
    }
    if (ui.tabs.isNotEmpty()) {
        val height = minOf(maxHeight, (ui.tabs.size * 72 + 10).dp)
        val show = phase(reveal,.045f)
        LibrarySelector(ui, right, reveal, Modifier.align(Alignment.CenterEnd)
            .size(72.dp,height)
            .offset(x = (16f * (1f - show)).dp)
            .graphicsLayer { alpha = show })
    }
}

@Composable
private fun Rocker(
    actions: List<UiKey>, glass: GlassBounds, slot: Int, cell: Dp,
    finish: KeyFinish, reveal: Float
) {
    val arrival = if (slot == 0) .02f else .115f
    val show = phase(reveal,arrival)
    // The two ends have separate contacts and a single bevel. No shared click region.
    Column(Modifier.fillMaxWidth().offset(x = (-16f * (1f - show)).dp)
        .graphicsLayer { alpha = show }
        .optics(glass,slot,1f)
        .drawWithCache {
            val shape = keyOutline(1f,19f)
            onDrawBehind { glassWell(finish,shape,19f,actions.size) }
        }) {
        actions.forEachIndexed { i, k ->
            key(k.glyph) {
                val amount = phase(reveal,arrival+i*.05f)
                RockerEnd(k,finish,i,actions.size,amount,Modifier.fillMaxWidth().height(cell))
            }
        }
    }
}

@Composable
private fun RockerEnd(key: UiKey, finish: KeyFinish, index: Int, count: Int,
                      arrival: Float, modifier: Modifier) {
    val source = remember { MutableInteractionSource() }
    val down by source.collectIsPressedAsState()
    val depth = animateFloatAsState(if (down && key.enabled) 1f else 0f,
        spring(dampingRatio=.68f,stiffness=820f), label="keyTravel")
    val highlight = remember { Animatable(1f) }
    var point by remember { mutableStateOf(Offset.Unspecified) }
    LaunchedEffect(source) {
        source.interactions.filterIsInstance<PressInteraction.Press>().collectLatest {
            point=it.pressPosition
            highlight.snapTo(0f)
            highlight.animateTo(1f,tween(430,easing=LinearEasing))
        }
    }
    val tag=if(key.glyph=="search")"scene-directory" else "scene-action-"+key.glyph
    Box(modifier.testTag(tag).graphicsLayer { alpha=if(key.enabled) 1f else .42f }
        .testTag("scene_key_"+key.glyph)
        .semantics { contentDescription=key.label }
        .clickable(source,indication=null,enabled=key.enabled,role=Role.Button,onClick=key.tap)
        .drawWithCache {
            val mask=rockerOutline(index,count)
            onDrawBehind { contactLight(finish,mask,point,depth.value,highlight.value) }
        },contentAlignment=Alignment.Center) {
        Canvas(Modifier.size(26.dp).graphicsLayer {
            alpha=arrival
            translationX=-(1f-arrival)*6.dp.toPx()
            translationY=1.65.dp.toPx()*depth.value
        }) {
            instrument(key.glyph,finish,0f,depth.value,highlight.value)
        }
    }
}

/** The index deliberately does not wrap. It is a spatial control, not the looping catalogue. */
internal object SelectorTrack {
    fun position(y:Float, height:Float, count:Int):Float {
        if(height<=0f || count<2)return 0f
        return (y*count/height-.5f).coerceIn(0f,count-1f)
    }
    fun hit(x:Float,y:Float,width:Float,height:Float,count:Int):Int {
        if (x<0 || y<0 || x>=width || y>=height || count<1) return -1
        return (y*count/height).toInt().coerceIn(0,count-1)
    }
    fun influence(position:Float, index:Int):Float {
        val x=(1f-abs(position-index)).coerceIn(0f,1f)
        return x*x*(3f-2f*x)
    }
}

/** Preview movement never changes a library or starts playback. Only one successful
 * single-pointer release inside a cell can call the host. Back gestures stay outside. */
@Composable
private fun LibrarySelector(ui:SceneUi, finish:KeyFinish, reveal:Float, modifier:Modifier) {
    val count=ui.tabs.size
    val current=ui.tabs.indexOfFirst { it.selected }
    val liveTabs by rememberUpdatedState(ui.tabs)
    val enabled=ui.tabs.any { it.enabled }
    val thumb = LocalSceneSelection.current?.verticalThumb ?: remember { Animatable(-1f) }
    var finger by remember { mutableStateOf<Float?>(null) }
    var contact by remember { mutableIntStateOf(-1) }
    var pulse by remember { mutableIntStateOf(0) }
    val glow=remember { Animatable(1f) }
    val depth=animateFloatAsState(if(finger!=null)1f else 0f,
        spring(dampingRatio=.75f,stiffness=790f),label="selectorDepth")
    LaunchedEffect(pulse) {
        if(pulse>0) {
            glow.snapTo(0f)
            glow.animateTo(1f,tween(510,easing=LinearEasing))
        }
    }
    LaunchedEffect(thumb,current,count) {
        if(current !in ui.tabs.indices)return@LaunchedEffect
        if(thumb.value<0f || thumb.value>count-1f)thumb.snapTo(current.toFloat())
        snapshotFlow { finger }.collectLatest { target ->
            if(target==null)thumb.animateTo(current.toFloat(),spring(.79f,410f))
            else thumb.animateTo(target,spring(.88f,1120f))
        }
    }
    fun commit(index:Int):Boolean {
        val action=liveTabs.getOrNull(index)?.takeIf { it.enabled } ?: return false
        if (!action.selected) action.tap()
        return true
    }
    // Keep the 3.5 dp inset even when the trailing edge catches up with the leading one.
    Box(modifier.padding(horizontal=3.dp,vertical=2.dp)
        .optics(ui.glass,5)
        .drawWithCache {
            val shape=keyOutline(0f,22f)
            onDrawBehind {
                glassWell(finish,shape,22f,0)
                if(current>=0){
                    val position=thumb.value.takeIf { it>=0f } ?: current.toFloat()
                    selectorLens(finish,count,position,finger ?: current.toFloat(),depth.value,glow.value)
                }
            }
        }) {
        Column(Modifier.fillMaxSize().padding(vertical=3.dp).selectableGroup()
            .pointerInput(count,enabled,current) {
                if(!enabled)return@pointerInput
                awaitEachGesture {
                    val first=awaitFirstDown(pass=PointerEventPass.Initial)
                    first.consume()
                    val width=size.width.toFloat()
                    val height=size.height.toFloat()
                    fun at(p:Offset)=SelectorTrack.hit(p.x,p.y,width,height,count)
                    val initial=at(first.position)
                    if (initial<0 || !liveTabs[initial].enabled) return@awaitEachGesture
                    var slid=false
                    var result=-1
                    finger=initial.toFloat()
                    contact=initial
                    pulse++
                    try {
                        while(true){
                            val event=awaitPointerEvent(PointerEventPass.Initial)
                            val change=event.changes.singleOrNull() ?: break
                            if(change.id!=first.id || change.isConsumed)break
                            val point=change.position
                            val next=at(point)
                            if(!change.pressed){
                                if(change.previousPressed)result=next
                                change.consume()
                                break
                            }
                            if(abs(point.y-first.position.y)>viewConfiguration.touchSlop)slid=true
                            if(next!=contact && next>=0)pulse++
                            contact=next
                            finger=when {
                                next<0 || !liveTabs[next].enabled -> null
                                slid -> SelectorTrack.position(point.y,height,count)
                                else -> next.toFloat()
                            }
                            change.consume()
                        }
                    } finally {
                        finger=null
                        contact=-1
                    }
                    if(result>=0)commit(result)
                }
            }) {
            ui.tabs.forEachIndexed { i, tab ->
                val amount=phase(reveal,.075f+i*.072f)
                val labelInk=finish.ink
                val fontScale=LocalDensity.current.fontScale.coerceAtMost(1.25f)
                val captionSize=with(LocalDensity.current){(12f*fontScale).dp.toSp()}
                Column(Modifier.fillMaxWidth().weight(1f)
                    .testTag("scene_key_"+tab.glyph)
                    .semantics(mergeDescendants=true) {
                        role=Role.Tab
                        selected=tab.selected
                        contentDescription=tab.label
                        if(!tab.enabled)disabled()
                        onClick { commit(i) }
                    }
                    .onKeyEvent { event ->
                        when(event.key){
                            Key.Enter,Key.NumPadEnter,Key.DirectionCenter,Key.Spacebar ->
                                if(event.type==KeyEventType.KeyUp)commit(i) else tab.enabled
                            else -> false
                        }
                    }
                    .focusable(tab.enabled)
                    .graphicsLayer {
                        alpha=amount*(if(tab.enabled)1f else .46f)
                        translationX=(1-amount)*8.dp.toPx()
                        translationY=1.6.dp.toPx()*depth.value*SelectorTrack.influence(thumb.value,i)
                    },
                    horizontalAlignment=Alignment.CenterHorizontally,
                    verticalArrangement=Arrangement.Center) {
                    Canvas(Modifier.size(26.dp)) {
                        val focus=SelectorTrack.influence(thumb.value,i)
                        instrument(tab.glyph,finish,focus,depth.value*focus,
                            if(i==contact || contact<0 && tab.selected)glow.value else 1f)
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(tab.label,Modifier.clearAndSetSemantics{},maxLines=1,softWrap=false,
                        style=ui.meta.copy(fontSize=captionSize,lineHeight=captionSize*1.22f,letterSpacing=.3.sp,
                            fontWeight=if(tab.selected)FontWeight.SemiBold else FontWeight.Normal),
                        color=labelInk.copy(alpha=if(tab.selected)1f else .9f))
                }
            }
        }
    }
}
