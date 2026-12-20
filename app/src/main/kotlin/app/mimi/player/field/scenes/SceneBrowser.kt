package app.mimi.player.field.scenes

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.mimi.player.field.ui.Position
import app.mimi.player.ui.press.PressTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** The list never changes the playing item. Addresses include the lane and physical row,
 * so two albums with the same track title or local track ID remain distinguishable. */
@Composable
internal fun SceneBrowser(
    ui:SceneUi, index:Library, initial:Position, rows:IntArray, modifier:Modifier,
    onDismiss:()->Unit, onSelect:(Int,Int)->Unit,
){
    var query by remember { mutableStateOf("") }
    var lane by remember { mutableIntStateOf(initial.lane) }
    val needle=query.trim()
    val palette=PressTheme.colors
    val type=PressTheme.typography
    val accent=PressTheme.tint.deep
    val hits by produceState<List<Position>?>(null,index,needle){
        value=null
        if(needle.isNotEmpty())value=withContext(Dispatchers.Default) {
            buildList {
                index.games.forEachIndexed { g,work->
                    ensureActive()
                    val matched=work.name.contains(needle,true)
                    work.tracks.forEachIndexed { row,song->
                        if(matched || song.title.contains(needle,true) ||
                            work.sections[song.group].name.contains(needle,true))add(index.catalog.position(g,row))
                    }
                }
            }
        }
    }
    val current=index.games[lane]
    val sections=current.sections
    val selected=rows[lane].coerceIn(current.tracks.indices)
    Column(modifier.background(palette.canvas).imePadding().testTag("scene-browser")){
        DeskQuery(ui,query,{query=it.take(180)},onDismiss)
        if(needle.isNotEmpty()) {
            val result=hits
            key(needle) {
                if(result.isNullOrEmpty())Text(if(result==null)"查找中…" else "没有匹配的曲目",
                    Modifier.padding(18.dp),style=type.meta)
                else LazyColumn(Modifier.fillMaxSize()){
                    items(result.size){i->
                        val p=result[i]
                        val album=index.games[p.lane]
                        val tune=album.tracks[p.row]
                        val group=if(album.sections.size>1)"  ·  "+album.sections[tune.group].name else ""
                        Column(Modifier.fillMaxWidth().clickable { onSelect(p.lane,p.row) }
                            .padding(horizontal=18.dp,vertical=10.dp)){
                            Text(album.name+group,style=type.meta,maxLines=1,overflow=TextOverflow.Ellipsis)
                            Text((p.row+1).toString()+"   "+tune.title,style=type.body,
                                color=if(p==initial)accent else palette.ink,maxLines=2,overflow=TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        } else Row(Modifier.fillMaxSize()){
            val works=rememberLazyListState((initial.lane-2).coerceAtLeast(0))
            LazyColumn(Modifier.fillMaxHeight().weight(.35f).testTag("scene-works"),state=works) {
                items(index.games.size){g->
                    val work=index.games[g]
                    val active=g==lane
                    Column(Modifier.fillMaxWidth().background(if(active)palette.paper else palette.canvas)
                        .clickable { lane=g }.padding(horizontal=14.dp,vertical=12.dp)){
                        Text(work.name,style=type.body,color=if(active)accent else palette.ink,
                            maxLines=3,overflow=TextOverflow.Ellipsis)
                        Text(if(work.sections.size>1)"${work.sections.size} 组 · ${work.tracks.size} 首" else "${work.tracks.size} 首",
                            style=type.meta)
                    }
                }
            }
            key(lane){
                val tracks=rememberLazyListState((selected-2).coerceAtLeast(0))
                LazyColumn(Modifier.fillMaxHeight().weight(.65f).background(palette.paper).testTag("scene-tracks"),state=tracks){
                    items(current.tracks.size){row->
                        val tune=current.tracks[row]
                        val section=sections[tune.group]
                        Column(Modifier.fillMaxWidth()){
                            if(sections.size>1 && row==section.first){
                                Text(section.name,Modifier.fillMaxWidth().padding(start=13.dp,end=10.dp,top=15.dp,bottom=4.dp),
                                    style=type.meta,color=accent,maxLines=3,overflow=TextOverflow.Ellipsis)
                            }
                            Row(Modifier.fillMaxWidth().testTag("scene-row-$row").clickable {onSelect(lane,row)}
                                .padding(horizontal=12.dp,vertical=13.dp),verticalAlignment=Alignment.CenterVertically){
                                Text(row.number(),style=type.time,modifier=Modifier.widthIn(min=29.dp))
                                Text(tune.title,style=type.body,color=if(initial.lane==lane && initial.row==row)accent else palette.ink,
                                    maxLines=3,overflow=TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}
