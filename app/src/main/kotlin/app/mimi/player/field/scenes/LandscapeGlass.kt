package app.mimi.player.field.scenes

import androidx.compose.runtime.Immutable
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sin

/** Enamel and inlay follow the material in the room. Ink is chosen against the scene. */
@Immutable
internal data class KeyFinish(val scene:ShelfScene,val light:Boolean,val accent:Color,val detail:Color) {
    val ink = if(light) Color(0xfff8f8f2) else Color(0xff1c2424)
    val well = if(light) Color(0xff071419) else Color(0xfffcf9f1)
}
internal fun keyFinish(scene:ShelfScene, light:Boolean):KeyFinish {
    fun metal(bright:Long,deep:Long,second:Long)=KeyFinish(scene,light,Color(if(light)bright else deep),Color(second))
    return when(scene) {
        ShelfScene.Tide -> metal(0xff91f5e5,0xff006568,0xffe9c58c)
        ShelfScene.Wind -> metal(0xffffaa87,0xff9f251a,0xffdfad63)
        ShelfScene.Pixel -> metal(0xff67ffe1,0xff00544b,0xffff82b1)
        ShelfScene.Garden -> metal(0xffffc4da,0xff993b60,0xff86bf94)
        ShelfScene.Rail -> metal(0xffffd498,0xff864111,0xffdeb46b)
        else -> metal(0xffffbb84,0xff973714,0xffcc9754)
    }
}

internal fun CacheDrawScope.keyOutline(inset:Float,radius:Float):Path {
    val r=Rect(Offset.Zero,size).deflate(inset*density)
    return Path().apply { addRoundRect(RoundRect(r,CornerRadius(radius*density))) }
}

internal fun CacheDrawScope.rockerOutline(index:Int,count:Int):Path {
    val u=density
    val top=if(index==0)CornerRadius(16*u) else CornerRadius(5*u)
    val bottom=if(index==count-1)CornerRadius(16*u) else CornerRadius(5*u)
    return Path().apply {
        addRoundRect(RoundRect(3.5f*u,if(index==0)3.5f*u else 1.2f*u,
            size.width-3.5f*u,size.height-(if(index==count-1)3.5f*u else 1.2f*u),top,top,bottom,bottom))
    }
}

private val clear=Color.Transparent
private val white=Color.White
private val black=Color.Black

/** A continuous polished edge around the group, a shadow cut into the upper edge
 * and a fine lower reflection. All strokes are inside the same contour as the GL lens. */
internal fun DrawScope.glassWell(f:KeyFinish,shape:Path,radius:Float,keys:Int) {
    val u=density
    val w=size.width
    val h=size.height
    val r=radius*u
    val a=if(f.light) .38f else .42f
    val rim=if(f.light) white else black
    clipPath(shape) {
        drawRect(Brush.linearGradient(
            0f to f.well.copy(alpha=a+.12f),.4f to f.well.copy(alpha=a-.10f),
            .74f to f.well.copy(alpha=a+.02f),1f to f.well.copy(alpha=a-.07f),
            start=Offset.Zero,end=Offset(w,h)))
        // Clear edge with two separated glints, like the bevel on the jewel cases.
        val edge=Brush.linearGradient(
            0f to white.copy(.86f),.21f to rim.copy(.32f),.47f to white.copy(.14f),
            .72f to f.accent.copy(.31f),1f to white.copy(.76f),
            start=Offset.Zero,end=Offset(w,h*.73f))
        drawPath(shape,edge,style=Stroke(1.65f*u))
        val inset=if(keys>0)2.2f*u else 1.25f*u
        val inner=Rect(Offset.Zero,size).deflate(inset)
        val radiusIn=CornerRadius(r-1.25f*u)
        drawRoundRect(Brush.verticalGradient(listOf(black.copy(.23f),black.copy(.042f),white.copy(.36f))),
            inner.topLeft,inner.size,radiusIn,style=Stroke(1.1f*u))
        val glow=Brush.radialGradient(listOf(white.copy(if(f.light).16f else .36f),clear),
            Offset(.20f*w,0f),w*.73f)
        drawRect(glow)
        if(keys>0) {
            for(i in 1 until keys) {
                val y=h*i/keys
                val left=w*.2f
                val right=w-left
                drawLine(Brush.horizontalGradient(listOf(clear,black.copy(.36f),clear),left,right),
                    Offset(left,y-.3f*u),Offset(right,y-.3f*u),.9f*u)
                drawLine(Brush.horizontalGradient(listOf(clear,white.copy(.52f),clear),left,right),
                    Offset(left,y+.5f*u),Offset(right,y+.5f*u),.7f*u)
            }
        } else {
            // Very small dial marks live on the inside wall, away from the captions.
            drawLine(f.ink.copy(.09f),Offset(3.8f*u,r),Offset(3.8f*u,h-r),.65f*u)
        }
        val mid=w*.5f
        fun dash(x:Float,y:Float,dx:Float,dy:Float,c:Color,b:Float=.95f) =
            drawLine(c,Offset(x,y),Offset(x+dx*u,y+dy*u),b*u,StrokeCap.Round)
        when(f.scene) {
            ShelfScene.Wind -> {
                val knot=Color(0xffd74430)
                for(sign in intArrayOf(-1,1)){
                    val p=Offset(mid+sign*2.8f*u,3.1f*u)
                    rotate(-sign*17f,p){
                        drawOval(knot,p-Offset(2.8f*u,1.4f*u),Size(5.6f*u,2.8f*u),style=Stroke(.95f*u))
                    }
                }
                drawCircle(f.detail,1.1f*u,Offset(mid,3.1f*u))
                for (i in -1..1) for(k in 0..1) {
                    val rad=(3.6f-k*1.6f)*u
                    drawArc(f.accent.copy(.68f),188f,164f,false,
                        Offset(mid+7.25f*i*u-rad,h-rad-u),Size(2*rad,2*rad),style=Stroke(.62f*u))
                }
            }
            ShelfScene.Pixel -> for(i in -2..2){
                drawRect((if(i%2==0)f.accent else f.detail).copy(.85f),
                    Offset(mid+(i*3-1)*u,h-4*u),Size(2*u,1.3f*u))
            }
            ShelfScene.Garden -> {
                val c=Offset(mid,h-3.35f*u)
                for(i in 0..4)rotate(72f*i,c) {
                    drawOval(f.accent.copy(.85f),c-Offset(.84f*u,2.65f*u),Size(1.68f*u,2.5f*u))
                }
                drawCircle(f.detail,.8f*u,c)
            }
            ShelfScene.Rail -> for(sign in intArrayOf(-1,1)) {
                val x=mid+sign*8*u
                drawCircle(f.detail,1.34f*u,Offset(x,h-3.7f*u))
                dash(x-.7f*u,h-3.2f*u,1.4f,-1f,black.copy(.54f),.52f)
            }
            ShelfScene.Tide -> for(i in -1..1){
                val rad=if(i==0)1.42f else .76f
                drawCircle(f.accent.copy(.88f),rad*u,Offset(mid+i*5.5f*u,h-3.1f*u),style=Stroke(.72f*u))
            }
            else -> for(i in -3..3)dash(mid+i*3*u,h-2*u,0f,if(i==0)-2.5f else -1.25f,f.accent.copy(.78f),.7f)
        }
    }
}

/** Pointer-local caustic and travelling inner shadow. The exterior never follows the finger. */
internal fun DrawScope.contactLight(f:KeyFinish,mask:Path,hit:Offset,depth:Float,phase:Float) {
    val p=depth.coerceIn(0f,1f)
    val burst=sin(PI*phase).toFloat().coerceAtLeast(0f)
    if(p<.002f && burst<.002f)return
    val u=density
    val centre=if(hit.isSpecified)hit else center
    clipPath(mask) {
        drawRect(Brush.verticalGradient(listOf(black.copy(.32f*p),black.copy(.09f*p),white.copy(.10f*p))))
        drawPath(mask,black.copy(.13f*p),style=Stroke((1.5f+4*p)*u))
        val radius=size.maxDimension*(.26f+.76f*phase)
        drawRect(Brush.radialGradient(listOf(f.accent.copy(.32f*burst),clear),centre,radius))
        drawCircle(f.accent.copy(.47f*burst),radius*.74f,centre,style=Stroke(1.25f*u))
        drawPath(mask,Brush.linearGradient(listOf(f.accent.copy(.7f*p),white.copy(.42f*burst))),
            style=Stroke(1.5f*u))
    }
}

internal fun DrawScope.selectorLens(
    f:KeyFinish, count:Int, position:Float, target:Float, depth:Float, pulse:Float
) {
    val u=density
    val p=depth.coerceIn(0f,1f)
    val step=(size.height-6*u)/count
    val index=position.coerceIn(0f,count-1f)
    val mid=3*u+(index+.5f)*step
    val topInset=SeatInset.toPx()
    val travel=(target-index).coerceIn(-1f,1f)
    val flex=abs(travel)*min(10*u,.16f*step)
    val y0=(mid-step*.5f+topInset-(if(travel<0)flex else 0f)).coerceAtLeast(topInset)
    val y1=(mid+step*.5f-topInset+(if(travel>0)flex else 0f)).coerceAtMost(size.height-topInset)
    val inset=topInset+flex*.09f
    val bounds=Rect(inset,y0,size.width-inset,y1)
    val radius=CornerRadius(min(18.5f*u,bounds.height*.46f))
    val skin=Path().apply { addRoundRect(RoundRect(bounds,radius)) }
    val peak=sin(pulse*PI).toFloat().coerceAtLeast(0f)
    clipPath(skin) {
        drawRect(f.well.copy(alpha=if(f.light).36f else .48f))
        drawRoundRect(Brush.linearGradient(
            0f to white.copy(if(f.light).22f else .68f),.46f to f.accent.copy(.10f),
            1f to f.accent.copy(.27f+.10f*p),start=bounds.topLeft,end=bounds.bottomRight),
            bounds.topLeft,bounds.size,radius)
        drawPath(skin,Brush.verticalGradient(listOf(black.copy(.18f+.16f*p),clear,white.copy(.16f)),
            startY=y0,endY=y1),style=Stroke((4f+4*p)*u))
        if (peak>.002f) {
            val x=bounds.left+bounds.width*(pulse*1.8f-.4f)
            drawRect(Brush.linearGradient(listOf(clear,white.copy(.25f*peak),clear),
                Offset(x-18*u,mid-7*u),Offset(x+18*u,mid+7*u)))
        }
        drawPath(skin,Brush.linearGradient(listOf(white.copy(.90f),f.accent.copy(.42f),white.copy(.63f)),
            bounds.topLeft,bounds.bottomRight),style=Stroke(1.65f*u))
        val center=Offset(inset+2.5f*u,mid)
        drawCircle(Brush.radialGradient(listOf(f.accent.copy(.40f+p*.15f),clear),center,15*u),15*u,center)
        val half=Offset(0f,(7.5f+3.5f*peak)*u+flex*.48f)
        drawLine(f.accent,center-half,center+half,2.35f*u,StrokeCap.Round)
    }
}
