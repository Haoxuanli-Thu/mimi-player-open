package app.mimi.player.field.scenes

import android.graphics.Bitmap
import app.mimi.player.field.ui.FieldCatalog
import app.mimi.player.field.ui.formatTrackTime

/** Compact geometry index, rebuilt only when the host changes its immutable catalogue.
 * Both open and play resolve through the source position. The index has no filesystem paths. */
internal data class Tune(val title:String,val ms:Long,val art:Int,val group:Int,val index:Int) {
    val duration get()=formatTrackTime(ms)
}
internal data class Section(val name:String,val first:Int,val size:Int,val art:Int)
/** [id] is the catalogue lane id; [work] is the game the lane belongs to (its own title when none). */
internal data class Game(val name:String,val sections:List<Section>,val tracks:List<Tune>,
    val id:String=name,val work:String=name)
internal fun Int.number()=(this+1).toString().padStart(2,'0')
internal fun Int.wrap(n:Int)=Math.floorMod(this,n)

internal class Library(val catalog:FieldCatalog) {
    private val images=LinkedHashMap<String?,Int>()
    private fun image(key:String?)=images.getOrPut(key){images.size}
    val games:List<Game> = catalog.lanes.map { lane ->
        val sections=lane.sections.map{ Section(it.title,it.start,it.count,image(it.cover?:lane.cover)) }
            .ifEmpty{listOf(Section(lane.title,0,lane.tracks.size,image(lane.cover)))}
        var current=0
        val tunes=lane.tracks.mapIndexed { i,t ->
            while(current<sections.lastIndex && i>=sections[current+1].first)current++
            val section=sections[current]
            Tune(t.item.title,t.item.durationMs,section.art,current,i-section.first)
        }
        Game(lane.title,sections,tunes,lane.id,lane.work?:lane.title)
    }
    val keys=images.keys.toList()
    val count=games.sumOf{it.tracks.size}
    val starts=IntArray(games.size).also{out->
        for(g in 1 until games.size)out[g]=out[g-1]+games[g-1].tracks.size
    }
}
