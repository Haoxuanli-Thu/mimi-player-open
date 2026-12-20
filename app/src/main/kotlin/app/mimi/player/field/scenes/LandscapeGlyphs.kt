package app.mimi.player.field.scenes

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.*
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.cos

/** Instrument drawings use a 28-unit grid. No asset player, bitmap sequence or idle
 * redraw: their only inputs are the key travel, the shared selector and a press impulse. */
internal fun DrawScope.instrument(
    glyph:String,f:KeyFinish,engagement:Float,depth:Float,pulse:Float
) {
    val amount=engagement.coerceIn(0f,1f)
    val pressure=depth.coerceIn(0f,1f)
    val flash=sin(PI*pulse).toFloat().coerceAtLeast(0f)
    val c=f.ink
    val a=f.accent
    val o=Offset(14f,14f)
    val pen=Stroke(1.7f,cap=StrokeCap.Round,join=StrokeJoin.Round)
    val fine=Stroke(1.12f,cap=StrokeCap.Round,join=StrokeJoin.Round)
    fun line(x:Float,y:Float,b:Float,d:Float,color:Color=c,w:Float=1.65f) =
        drawLine(color,Offset(x,y),Offset(b,d),w,StrokeCap.Round)
    fun loop(r:Float,tone:Color=c,width:Float=1.6f,origin:Offset=o) =
        drawCircle(tone,r,origin,style=Stroke(width))
    fun glint(x:Float,y:Float,r:Float) {
        line(x-r,y,x+r,y,a,1.25f)
        line(x,y-r,x,y+r,a,1.25f)
    }
    val s=size.minDimension/28f
    scale(s,s,Offset.Zero) {
        when(glyph) {
            "back" -> {
                val travel=pressure*3f+flash*1.5f
                // A lowered record comes to rest on a narrow shelf.
                line(5f,9f+travel,14f,16.5f+travel,c,2.05f)
                line(14f,16.5f+travel,23f,9f+travel,c,2.05f)
                line(8f-3*pressure,22f,20f+3*pressure,22f,a,1.65f)
            }
            "album" -> {
                val d=pressure*3f+flash*.85f
                val hub=Offset(16.4f+d*.55f,12f-d*.45f)
                loop(8.4f,c,1.6f,hub)
                rotate(d*18f,hub){
                    drawArc(a,-65f,100f,false,hub-Offset(5.6f,5.6f),Size(11.2f,11.2f),style=fine)
                }
                drawCircle(a,1.6f,hub)
                translate(-d*.6f,d*.34f) {
                    drawRoundRect(f.well,Offset(4f,9f),Size(14.7f,15f),CornerRadius(2.35f))
                    drawRoundRect(c,Offset(4f,9f),Size(14.7f,15f),CornerRadius(2.35f),style=pen)
                    line(7.6f,9.8f,7.6f,23f,c,.95f)
                    line(11f,13f,15.3f,13f,a,1.3f)
                }
            }
            "search" -> {
                val p=Offset(12f,11.9f)
                val scale=1f+.10f*pressure+.045f*flash
                scale(scale,scale,p) {
                    drawCircle(a.copy(.12f+pressure*.22f),7.8f,p)
                    loop(8.1f,c,1.8f,p)
                    rotate(80f*pressure,p) {
                        drawArc(a,193f,68f,false,p-Offset(5f,5f),Size(10f,10f),style=pen)
                    }
                }
                line(18f,17.9f,23.3f,23.3f,c,2.25f)
            }
            "settings" -> {
                // One tooth per full depression. The axle stays still.
                rotate(45f*pressure+8f*flash,o) {
                    val gear=Path()
                    for(i in 0 until 8) {
                        for(j in 0 until 6) {
                            val t=(i*45.0+j*7.5-7.5)*PI/180.0
                            val radius=when(j){0,1,2->10.3;else->8.25}
                            val x=14f+(cos(t)*radius).toFloat()
                            val y=14f+(sin(t)*radius).toFloat()
                            if(i==0&&j==0)gear.moveTo(x,y) else gear.lineTo(x,y)
                        }
                    }
                    gear.close();drawPath(gear,c,style=pen)
                }
                loop(3.65f,a,1.7f);drawCircle(c,1.05f,o)
            }
            "ost" -> {
                val r=10.05f+.5f*amount
                loop(r,c,1.65f)
                rotate(125f*amount+72f*flash+32f*pressure,o){
                    for (angle in listOf(-66f,114f)){
                        drawArc(c,angle,56f,false,Offset(6.5f,6.5f),Size(15f,15f),style=fine)
                        drawArc(a,angle+12f,48f,false,Offset(8.6f,8.6f),Size(10.8f,10.8f),style=fine)
                    }
                }
                drawCircle(a,3.55f,o)
                drawCircle(f.well,1.2f,o)
            }
            "ambient" -> {
                val levels=floatArrayOf(2.1f,4.7f,8.3f,5.1f,7.0f,3.7f,1.7f)
                for (i in levels.indices) {
                    val beat=sin(PI*(pulse*3.3-i*.30)).toFloat()*flash
                    val half=levels[i]*(.79f+amount*.20f)+2.05f*beat+pressure*.85f
                    val x=3.8f+i*3.4f
                    line(x,14f-half,x,14f+half,if(i==2 || i==4)a else c,2.08f)
                }
            }
            "favorite" -> {
                val contour=Path().apply {
                    moveTo(14f,23.4f)
                    cubicTo(8.1f,19.3f,3.3f,15.3f,3.3f,10.2f)
                    cubicTo(3.3f,4.4f,10.3f,2.1f,14f,7.5f)
                    cubicTo(17.7f,2.1f,24.7f,4.4f,24.7f,10.2f)
                    cubicTo(24.7f,15.3f,19.9f,19.3f,14f,23.4f)
                    close()
                }
                val spring=1f+flash*.085f-pressure*.077f
                scale(spring,spring,o){
                    clipPath(contour) {
                        drawRect(a.copy(alpha=.13f))
                        val y=24f-21*amount
                        val fill=Path().apply {
                            moveTo(2f,y);cubicTo(9f,y-3.5f,17f,y+3.5f,26f,y)
                            lineTo(26f,26f);lineTo(2f,26f);close()
                        }
                        drawPath(fill,if(f.light)Color(0xffff8391)else Color(0xffb32849))
                    }
                    drawPath(contour,c,style=pen)
                }
                if(flash>.05f)glint(23f,5f-flash*1.5f,flash*2.25f)
            }
            "works" -> for(i in 0..2) {
                val y=19f-7*i
                val start=4f+(i%2)*1.45f+i*amount
                drawRoundRect(c,Offset(start,y),Size(20f-i,4f),CornerRadius(1.35f),style=pen)
                line(start+4f,y+.8f,start+4f,y+3.2f,a)
            }
            "lock" -> {
                val y=4f+pressure*2f
                drawArc(c,180f,180f,false,Offset(8.8f,y),Size(10.4f,10.4f),style=pen)
                line(8.8f,y+5f,8.8f,12f);line(19.2f,y+5f,19.2f,12f)
                drawRoundRect(c,Offset(5.2f,12f),Size(17.6f,12.3f),CornerRadius(3f),style=pen)
                drawCircle(a,2f,Offset(14f,17f));line(14f,17f,14f,20.5f,a)
            }
        }
    }
}
