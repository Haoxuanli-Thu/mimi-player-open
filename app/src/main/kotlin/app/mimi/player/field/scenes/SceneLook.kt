package app.mimi.player.field.scenes

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontFamily
import androidx.core.view.WindowCompat
import kotlinx.coroutines.delay
import app.mimi.player.ui.press.*
import app.mimi.player.ui.shell.LocalFieldDeck
import app.mimi.player.ui.shell.Route

@Immutable
internal data class SceneInk(
    val night:Boolean, val ground:Color, val face:Color, val ink:Color, val quiet:Color,
    val accent:Color, val line:Color, val detail:Color,
)
@Immutable
internal data class SceneLook(val scene:ShelfScene,val paint:SceneInk)
internal val LocalSceneLook=staticCompositionLocalOf<SceneLook?> { null }

/** Apply the artwork inside the existing deck, including the queue. The clock, cover,
 * seeking, captions and collapse controller are the same for every surface. */
@Composable
internal fun ScenePlayer(content:@Composable ()->Unit){
    val deck=LocalFieldDeck.current
    if(deck?.selected!=true || !deck.session.custom){content();return}
    ScenePaper(deck.session.arrangement,sceneDark(deck.session.arrangement,PressTheme.colors.dark),content)
}

@Composable
internal fun ScenePaper(scene:ShelfScene,dark:Boolean,content:@Composable ()->Unit){
    val look=remember(scene,dark){SceneLook(scene,sceneInk(scene,dark))}
    val p=look.paint
    val colors=remember(p){
        PressColors(p.ground,p.face,lerp(p.ground,p.face,.55f),lerp(p.face,p.ink,.06f),
            p.ink,p.quiet,lerp(p.quiet,p.face,.26f),p.line,p.detail,p.night)
    }
    val fonts=PressTheme.resources
    val type=remember(colors,scene,fonts){
        val serif=fonts?.serifFamily?:FontFamily.Serif
        val mono=fonts?.mono600Family?:FontFamily.Monospace
        PressTypography(colors,if(scene==ShelfScene.Pixel)mono else serif,FontFamily.SansSerif,mono,
            fonts?.mono500Family?:mono)
    }
    CompositionLocalProvider(LocalSceneLook provides look,
        LocalPressTypography provides type,LocalPressColors provides colors,
        LocalPressTint provides PressTintPair(p.accent,p.accent),content=content)
}

/** Whether a theme is at night. The six themes follow their own sky, switching at the midpoint
 * of the 07:00 and 19:00 crossfades; 素纸清音 keeps following the app's dark setting. */
@Composable
internal fun sceneDark(scene:ShelfScene,appDark:Boolean):Boolean{
    if(scene==ShelfScene.Native)return appDark
    var night by remember{mutableStateOf(SkyMoment(DayClock.local()).isNight)}
    LaunchedEffect(Unit){
        while(true){night=SkyMoment(DayClock.local()).isNight;delay(250)}
    }
    return night
}

/** Light or dark ink at the header and footer of a theme's shelf, from the measured brightness
 * of the picture behind them ([InkLight]), with hysteresis and a short hold so a passing cloud
 * never flickers the text. One shared state, so the shelf text and the system bars agree. */
internal object SceneEdges{
    var top by mutableStateOf(false)
    var bottom by mutableStateOf(false)
    var caption by mutableStateOf<Boolean?>(null)
}

@Composable
internal fun TrackSceneEdges(scene:ShelfScene,dark:Boolean){
    LaunchedEffect(scene){
        SceneEdges.top=lightHeader(scene,dark);SceneEdges.bottom=lightFooter(scene,dark)
        InkLight.header=-1f;InkLight.footer=-1f;InkLight.caption=-1f
        SceneEdges.caption=null
        var heldTop=0;var heldBottom=0;var heldCaption=0
        while(true){
            val t=InkLight.light(InkLight.header,SceneEdges.top)
            heldTop=if(t!=SceneEdges.top)heldTop+1 else 0
            if(heldTop>=6){SceneEdges.top=t;heldTop=0}
            val b=InkLight.light(InkLight.footer,SceneEdges.bottom)
            heldBottom=if(b!=SceneEdges.bottom)heldBottom+1 else 0
            if(heldBottom>=6){SceneEdges.bottom=b;heldBottom=0}
            val score=InkLight.caption
            val previous=SceneEdges.caption
            if(score<0f || previous==null) {
                SceneEdges.caption=if(score<0f)null else score<.50f
                heldCaption=0
            } else {
                val light=InkLight.light(score,previous)
                heldCaption=if(light!=previous)heldCaption+1 else 0
                if(heldCaption>=6){SceneEdges.caption=light;heldCaption=0}
            }
            delay(100)
        }
    }
}

// Foreground follows the scenery at each edge, independently of the paper palette.
internal fun lightHeader(scene:ShelfScene, dark:Boolean) =
    dark || scene==ShelfScene.Wind || scene==ShelfScene.Pixel || scene==ShelfScene.Tide

internal fun lightFooter(scene:ShelfScene, dark:Boolean) =
    dark || scene==ShelfScene.Pixel || scene==ShelfScene.Wind || scene==ShelfScene.Tide

/** Do not hide the system clock or change the user's navigation mode. */
@Composable
internal fun SceneBars(scene:ShelfScene,dark:Boolean,route:Route) {
    if(scene==ShelfScene.Native || (route !is Route.Library && route !is Route.Player && route !is Route.Work))return
    val window=LocalActivity.current?.window?:return
    val late=sceneDark(scene,dark)
    val night=sceneInk(scene,late).night
    val top=if(route is Route.Library)SceneEdges.top else night
    val bottom=if(route is Route.Library)SceneEdges.bottom else night
    DisposableEffect(window,top,bottom){
        val bars=WindowCompat.getInsetsController(window,window.decorView)
        val status=bars.isAppearanceLightStatusBars
        val navigation=bars.isAppearanceLightNavigationBars
        bars.isAppearanceLightStatusBars=!top
        bars.isAppearanceLightNavigationBars=!bottom
        onDispose{
            bars.isAppearanceLightStatusBars=status
            bars.isAppearanceLightNavigationBars=navigation
        }
    }
}
