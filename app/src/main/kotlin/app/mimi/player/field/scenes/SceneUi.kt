package app.mimi.player.field.scenes

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle

/** Stateless presentation. Only the host can change rooms, select a tab or issue
 * transport commands. There is a single set of actions for all six compositions. */
@Immutable
internal data class UiKey(val label:String, val glyph:String, val enabled:Boolean,
    val selected:Boolean=false, val tap:()->Unit)

internal class SceneUi(
    val scene:ShelfScene,val paint:SceneInk,val title:String,val part:String?,val open:UiKey,
    val back:UiKey?,val search:UiKey,val settings:UiKey,val lock:UiKey?,
    val tabs:List<UiKey>,val now:UiKey?,val status:String,val song:String,val playingWork:String,
    val body:TextStyle,val meta:TextStyle,val head:TextStyle,val mark:TextStyle,
    val glass:GlassBounds,val topLight:Boolean,val bottomLight:Boolean,
)

@Composable
internal fun SceneUi.key(k:UiKey,modifier:Modifier,caption:Boolean=false,engagement:(()->Float)?=null){
    val tag=when(k.glyph){
        "search"->"scene-directory"
        "now"->"scene-player"
        else->"scene-action-"+k.glyph
    }
    SceneKey(paint,k.label,k.glyph,k.enabled,k.selected,k.tap,modifier.testTag(tag),caption,
        if(caption)bottomLight else topLight,engagement)
}

internal typealias PlayerCell = @Composable ()->Unit

/** Slots retain the live clock, queue and native media actions. The ordinary
 * shelf still measures the original two rows, with the original spacing. */
@Composable
internal fun PlayerStrip(modifier:Modifier,top:Boolean,vararg slots:PlayerCell){
    val look=LocalSceneLook.current
    if(look==null){
        Row(modifier,verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=if(top)Arrangement.Start else Arrangement.SpaceBetween){
            for(i in slots.indices){
                if(top && i==1)Box(Modifier.weight(1f),contentAlignment=Alignment.Center){slots[i]()}
                else slots[i]()
            }
        }
        return
    }
    Box(modifier){SharedDeck(top,slots.asList(),look.scene,look.paint)}
}

/** Dim the floating glyphs on touch without ever drawing a full-width ripple. */
@Composable
internal fun Modifier.openPlayer(now:UiKey):Modifier {
    val touch=remember { MutableInteractionSource() }
    val down=touch.collectIsPressedAsState()
    return clickable(interactionSource=touch, indication=null, enabled=now.enabled,
        onClickLabel=now.label, onClick=now.tap)
        .graphicsLayer { alpha=if(down.value) .74f else 1f }
}
