package app.mimi.player.field.scenes

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

/** Never persist list indices, library IDs or listening activity with a visual preference. */
internal enum class ShelfScene(val code:String, val title:String, val model:Int){
    Native("native","素纸清音",-1),
    Table("table","架前一席",0),
    Garden("garden","盒中庭院",1),
    Rail("rail","回环木轨",2),
    Wind("wind","风铃回廊",3),
    // Renderer 4 is reserved. Existing "harp" preferences fall back to Native.
    Pixel("pixel","像素深处",5),
    Tide("tide","夏日潮汐",6);

    companion object{
        val labels=entries.map{it.title}
        fun resolve(code:String?)=entries.firstOrNull{it.code==code}?:Native
    }
}

internal class SceneSelection(val value:ShelfScene,val select:(ShelfScene)->Unit) {
    // The page can be replaced when the user changes tabs. Keep only the thumb's
    // physical position across that hand-off, scoped to this theme and library epoch.
    val verticalThumb = androidx.compose.animation.core.Animatable(-1f)
}
internal val LocalSceneSelection=compositionLocalOf<SceneSelection?>{null}

@Composable
internal fun rememberSceneSelection(hidden:Boolean,epoch:Long,canChange:()->Boolean,onSelected:()->Unit):SceneSelection{
    val app=LocalContext.current.applicationContext
    val store=remember(app){app.getSharedPreferences("shelf_presentation",Context.MODE_PRIVATE)}
    val key=if(hidden)"personal" else "public"
    var value by remember(store,key,epoch){mutableStateOf(ShelfScene.resolve(store.getString(key,null)))}
    val selected by androidx.compose.runtime.rememberUpdatedState(onSelected)
    return remember(value,key,epoch){
        SceneSelection(value){next->
            if(value!=next && canChange()){
                value=next
                store.edit().putString(key,next.code).apply()
                selected()
            }
        }
    }
}
