package app.mimi.player.field.scenes

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.mimi.player.core.PlaybackState
import app.mimi.player.field.render.FieldScene
import app.mimi.player.field.ui.*
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.public.HiddenAction
import app.mimi.player.ui.shell.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

internal val LocalScenePlayer = compositionLocalOf<MimiNowPlaying?> { null }
internal val LocalScenePrivate = compositionLocalOf<((HiddenAction)->Unit)?> { null }
internal data class SceneReading(val work:String,val track:String,val message:String,val playing:Boolean)
internal fun PlaybackState.sceneReading()=SceneReading(workId,trackId,when {
    error.isNotBlank() -> "播放失败"
    ended -> "已结束"
    !playRequested -> "已暂停"
    buffering || preparingAudio -> "缓冲中"
    else -> "正在播放"
},rendering && !preparingAudio)

private class SceneHandle { var view:SceneCanvas?=null }

/** The empty shelf has the same navigation and live player as a populated shelf.
 * The OS cutout affects the controls, never the scene's coordinate system. */
@Composable
internal fun SevenField(
    catalog:FieldCatalog, memory:FieldMemory, scene:ShelfScene, now:FieldNow,
    prepared:FieldScene?, dark:Boolean, route:Route.Library,
    transport:SceneReading, playingTitle:String?, playingGame:String?, enabled:Boolean,
    samples:StateFlow<PlaybackState>, trackDuration:Long,
    fetch:(String,Int)->Bitmap?, onPlay:(FieldPlay)->Unit, onOpen:(FieldOpen)->Unit,
    onSettings:()->Unit, onTab:(Tab)->Unit, onSceneFrame:()->Unit, modifier:Modifier=Modifier,
) {
    val look=LocalSceneLook.current?:return
    val paint=look.paint
    val selection=LocalSceneSelection.current
    val type=PressTheme.typography
    val privateAction=LocalScenePrivate.current
    val player=LocalScenePlayer.current
    val safe=WindowInsets.systemBars.union(WindowInsets.displayCutout)
    TrackSceneEdges(scene,dark)
    key(catalog,scene,memory) {
        val generation=remember { memory.hiddenGeneration }
        val start=remember {
            val previous=memory.restore(catalog)
            when{
                catalog.isEmpty -> null
                previous!=null -> catalog.initialPosition(previous,null)
                else -> catalog.position(prepared?.selection) ?: catalog.initialPosition(null,catalog.find(now.projectId,now.trackId))
            }
        }
        val rows=remember {
            val previous=memory.restore(catalog)
            IntArray(catalog.lanes.size) { lane->
                val work=catalog.lanes[lane]
                val remembered=previous?.let {it.rows.getOrNull(it.catalog.laneIndex(work.id))}
                (remembered ?: prepared?.rememberedRows?.get(work.id) ?: -1).coerceIn(-1,work.tracks.lastIndex)
            }.also{ if(start!=null)it[start.lane]=start.row }
        }
        val index by produceState<Library?>(null) {
            if(start!=null)value=withContext(Dispatchers.Default){Library(catalog)}
        }
        val near=if(scene.model<3)2 else 1
        var status by remember { mutableStateOf(SceneStatus(start?.lane?:0,start?.row?:0,near)) }
        var browse by remember { mutableStateOf(false) }
        var failed by remember { mutableStateOf(false) }
        var dockPixels by remember { mutableIntStateOf(0) }
        val density=LocalDensity.current
        val dockContent=with(density){(dockPixels-safe.getBottom(this)).coerceAtLeast(0).toDp()}
        val handle=remember { SceneHandle() }
        val frameReady by rememberUpdatedState(onSceneFrame)
        val glass=remember(handle,density.density) {
            GlassBounds(density.density) { handle.view?.glass(it,density.density) }
        }
        val live=enabled && !browse && !failed
        val position=start?.let{catalog.position(status.lane,status.row)}
        val wide=LocalConfiguration.current.orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val desk=rememberDeskMode(wide && live && position!=null && index!=null &&
            LocalWindowInfo.current.isWindowFocused)
        val sleeping=desk.hidden
        val cut=PlayingCut(transport.work,transport.track,trackDuration)
        val lane=catalog.lanes.getOrNull(status.lane)
        val song=lane?.tracks?.getOrNull(status.row)
        val preview=catalog.lanes.getOrNull(status.previewLane)?.tracks?.getOrNull(status.previewRow)
        val latestActivate by rememberUpdatedState<(Int,Int)->Unit> { g,i ->
            if(live && (route.space!=Space.Hidden || generation==memory.hiddenGeneration)){
                catalog.lanes.getOrNull(g)?.tracks?.getOrNull(i)?.let {
                    onPlay(FieldPlay(it.projectId,it.item.id,false))
                }
            }
        }
        val inspect by rememberUpdatedState<(Int)->Unit> { g ->
            if (live && g in rows.indices && (route.space!=Space.Hidden || generation==memory.hiddenGeneration)) {
                val i=if (g==status.lane) status.row else rows[g].coerceAtLeast(0)
                onOpen(catalog.open(catalog.position(g,i)))
            }
        }
        BackHandler(enabled && (browse || (position!=null && !failed && (status.previewRow>=0 || status.level!=near-1)))){
            desk.wake()
            if(browse)browse=false else handle.view?.panel?.retreat()
        }
        Box(modifier.background(paint.ground).clipToBounds().testTag("scene-"+scene.code)
            .deskActivity(desk)
            .onGloballyPositioned { glass.attach(it) }){
            val library=index
            if(!failed && library!=null && position!=null){
                AndroidView(
                    factory={ ctx->
                        SceneCanvas(ctx,library,scene,status,rows,dark,fetch,
                            observe={next->
                                status=next
                                // A reversible lift can be cancelled without touching the saved shelf.
                                if(!next.inTransit) {
                                    rows[next.lane]=next.row
                                    memory.save(catalog,catalog.position(next.lane,next.row),rows,generation)
                                }
                            },failed={failed=true;frameReady()},firstFrame={frameReady()},
                            activate={g,i->latestActivate(g,i)},inspectWork={inspect(it)}
                        ).also{handle.view=it}
                    },
                    modifier=Modifier.fillMaxSize(),
                    update={
                        it.keepScreenOn=desk.active
                        it.painter.reservedBottomPx=if(wide && player!=null && !sleeping && !browse)
                            (dockPixels - with(density){14.dp.roundToPx()}).coerceAtLeast(0) else 0
                        it.glass(glass.values,density.density)
                        it.update(live,dark)
                    },
                    onRelease={ view->
                        if(handle.view===view)handle.view=null
                        view.release()
                    }
                )
            }
            SceneFinish(scene,paint,false,Modifier.matchParentSize())
            val ui=SceneUi(scene,paint,lane?.title?:route.tab.label,
                song?.section?.title?.takeIf{status.level>=near && scene!=ShelfScene.Wind && it!=lane?.title},
                open=UiKey("打开作品 "+lane?.title.orEmpty(),"album",live && position!=null){inspect(status.lane)},
                back=if(status.level==near-1 || position==null || failed)null else
                    UiKey("返回上一景","back",live){handle.view?.panel?.retreat()},
                search=UiKey("曲目目录与搜索","search",enabled && library!=null){browse=true},
                settings=UiKey("设置","settings",enabled,tap=onSettings),
                lock=privateAction?.let{action->UiKey("锁定","lock",enabled){action(HiddenAction.Lock)}},
                tabs=Tab.inSpace(route.space).filter { it!=Tab.NowPlaying }.map { tab->
                    val icon=when(tab){
                        Tab.Ost->"ost"
                        Tab.Ambient->"ambient"
                        Tab.Favorites->"favorite"
                        else->"works"
                    }
                    UiKey(tab.label,icon,enabled,tab==route.tab){ if(tab!=route.tab)onTab(tab) }
                },
                now=player?.let{UiKey("打开正在播放","now",enabled,transport.playing,it.onOpen)},
                status=transport.message,
                song=playingTitle.orEmpty(),
                playingWork=if(wide)landscapeWork(playingGame,player?.title.orEmpty(),playingTitle.orEmpty())
                    else playingSource(playingGame,player?.title.orEmpty(),playingTitle.orEmpty()),
                body=type.body,meta=type.meta,head=type.row,mark=type.time,
                glass=glass,
                topLight=if(failed || position==null)paint.night else SceneEdges.top,
                bottomLight=if(failed || position==null)paint.night else SceneEdges.bottom,
            )
            Box(Modifier.fillMaxSize().windowInsetsPadding(safe)){
                if(failed || catalog.isEmpty){
                    val message=when{
                        failed -> "场景暂时未能加载"
                        route.tab==Tab.Favorites -> "还没有收藏的作品"
                        route.tab==Tab.Ambient -> "还没有环境音"
                        else -> "还没有作品"
                    }
                    val action=when{
                        failed -> "切回素纸清音"
                        privateAction!=null && route.tab==Tab.Works -> "添加作品"
                        privateAction!=null -> "筛选"
                        else -> null
                    }
                    Box(Modifier.align(Alignment.Center)){
                        DeskEmpty(ui,message,action){
                            if(enabled)when{
                                failed->selection?.select?.invoke(ShelfScene.Native)
                                route.tab==Tab.Works->privateAction?.invoke(HiddenAction.Import)
                                else->privateAction?.invoke(HiddenAction.OpenFilters)
                            }
                        }
                    }
                }
                if(!browse && !wide)ShelfHeader(ui)
                if(preview!=null && live && !sleeping)Box(Modifier.align(Alignment.BottomCenter)
                    .padding(start=12.dp,end=12.dp,bottom=dockContent+6.dp).widthIn(max=490.dp).fillMaxWidth()){
                    DeskPeek(ui,catalog.lanes[status.previewLane].title,preview.item.title,status.collect){
                        handle.view?.panel?.collect()
                    }
                }
            }
            // The renderer stays edge-to-edge. Only interactive content observes insets.
            if(!browse) {
                if(wide) LandscapeShelf(ui,safe,samples,cut,desk){dockPixels=it}
                else SceneDock(ui,safe,samples,cut,Modifier.align(Alignment.BottomCenter)
                    .onSizeChanged{dockPixels=it.height})
            }
            if(sleeping) {
                BackHandler { desk.wake() }
                // The entire first tap, including its up event, belongs to this layer.
                Box(Modifier.matchParentSize().testTag("desk-wake")
                    .clickable(remember { MutableInteractionSource() },indication=null,
                        onClickLabel="显示控件"){desk.wake()})
            }
            if(browse && library!=null && position!=null){
                Box(Modifier.matchParentSize().background(paint.ground).windowInsetsPadding(safe)){
                    Column(Modifier.fillMaxSize()){
                        if(privateAction!=null)Row(Modifier.fillMaxWidth().padding(horizontal=12.dp)){
                            if(route.tab==Tab.Works)Text("添加作品",Modifier.clickable(enabled){privateAction(HiddenAction.Import)}.padding(12.dp),style=type.body)
                            Text("筛选",Modifier.clickable(enabled){privateAction(HiddenAction.OpenFilters)}.padding(12.dp),style=type.body)
                        }
                        SceneBrowser(ui,library,position,rows,Modifier.weight(1f).fillMaxWidth(),
                            onDismiss={browse=false},onSelect={g,i->
                                if(enabled){
                                    handle.view?.panel?.select(g,i)
                                    browse=false
                                }
                            })
                    }
                }
            }
        }
    }
}
