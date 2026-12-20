package app.mimi.player.field.scenes

import java.nio.*
import java.util.Arrays
import kotlin.math.*

internal enum class Shape { BOX, PANEL, BALL, TUBE, ROD, RING, GLOW, CUSTOM }
internal const val STEP=28
internal const val RAW=36
internal fun directFloats(n:Int):FloatBuffer=ByteBuffer.allocateDirect(4*n).order(ByteOrder.nativeOrder()).asFloatBuffer()
// Work-name textures contain just the ink. Sort these panels with glass so the filtered
// glyph coverage blends against the wood, without writing the blank rectangle into depth.
private val M.opaque get()=alpha>=.998 && art<7000
internal class Packed(val stride:Int) {
    var f=FloatArray(128*stride)
    var size=0
    private var upload:FloatBuffer?=null
    fun ensure(extra:Int=1) {
        if((size+extra)*stride>f.size)f=f.copyOf(max(f.size*2,(size+extra)*stride))
    }
    fun data():FloatBuffer {
        val n=size*stride
        val buf=upload?.takeIf { it.capacity()>=n } ?: directFloats(f.size).also { upload=it }
        buf.clear()
        buf.put(f,0,n);buf.flip()
        return buf
    }
    fun put(i:Int,v:V) {
        f[i]=v.x.toFloat();f[i+1]=v.y.toFloat();f[i+2]=v.z.toFloat()
    }
    fun mat(i:Int,m:M){
        val color=m.color
        f[i]=((color shr 16) and 255)/255f
        f[i+1]=((color shr 8) and 255)/255f
        f[i+2]=(color and 255)/255f
        f[i+3]=m.alpha.toFloat()
        f[i+4]=m.metal.toFloat()
        f[i+5]=m.rough.toFloat()
        f[i+6]=m.emission.toFloat()
        f[i+7]=m.wood.toFloat()
        f[i+8]=m.art.toFloat()
        f[i+9]=m.unlit.toFloat()
        f[i+10]=if(m.shadow)1f else 0f
        f[i+11]=0f
    }
    fun instance(matrix:FloatArray,m:M){
        ensure()
        val i=size++ * STEP
        matrix.copyInto(f,i,0,16)
        mat(i+16,m)
    }
    // One instanced record per panel. The six corners share four positions and one material.
    fun face(a:V,b:V,c:V,d:V,na:V,nb:V,nc:V,nd:V,m:M){
        ensure()
        val i=size++ * RAW
        put(i,a);put(i+3,b);put(i+6,c);put(i+9,d)
        put(i+12,na);put(i+15,nb);put(i+18,nc);put(i+21,nd)
        mat(i+24,m)
    }
    fun add(from:Packed,at:Int,num:Int){
        ensure(num)
        from.f.copyInto(f,size*stride,at*stride,(at+num)*stride)
        size+=num
    }
}
internal class Batch(val sheet:Sheet) {
    val opaque=Array(Shape.entries.size){Packed(if(it==Shape.CUSTOM.ordinal)RAW else STEP)}
    private val alpha=Array(Shape.entries.size){Packed(if(it==Shape.CUSTOM.ordinal)RAW else STEP)}
    val ordered=Array(Shape.entries.size){Packed(if(it==Shape.CUSTOM.ordinal)RAW else STEP)}
    private var order=LongArray(2048)
    private var items=0
    var starts=IntArray(order.size)
    var sizes=IntArray(order.size)
    var kinds=IntArray(order.size)
    var runs=0
    fun clear(){
        for(i in opaque.indices){opaque[i].size=0;alpha[i].size=0;ordered[i].size=0}
        items=0;runs=0;waterFirst=false
    }
    /** Tide: the mirrored sea is blended before every other translucent face above it. */
    var waterFirst=false
    private fun array(shape:Shape,m:M,z:Double,num:Int):Packed {
        val k=shape.ordinal
        if(m.opaque || shape==Shape.GLOW)return opaque[k]
        if(items==order.size){
            order=order.copyOf(items*2);starts=starts.copyOf(items*2)
            sizes=sizes.copyOf(items*2);kinds=kinds.copyOf(items*2)
        }
        val a=alpha[k]
        // Quantisation is below ~1mm at a distance of six metres; preserve order for layers of glass.
        val bucket=(z*3500.0).roundToInt().toLong()
        order[items++]=(-bucket shl 32) or (k.toLong() shl 28) or (a.size.toLong() shl 4) or num.toLong()
        return a
    }
    fun arrange() {
        if(items==0)return
        Arrays.sort(order,0,items)
        for (i in 0 until items){
            val enc=order[i].toInt()
            val k=enc ushr 28
            val at=(enc ushr 4) and 0xffffff
            val num=enc and 15
            if(runs==0 || kinds[runs-1]!=k){
                starts[runs]=ordered[k].size
                kinds[runs]=k
                sizes[runs++]=0
            }
            sizes[runs-1]+=num
            ordered[k].add(alpha[k],at,num)
        }
    }
    fun shape(kind:Shape,pose:FloatArray,m:M) {
        if(m.alpha<.002)return
        val v=sheet.view
        val z=if(m.opaque || kind==Shape.GLOW)0.0 else -(v[2]*pose[12]+v[6]*pose[13]+v[10]*pose[14]+v[14]).toDouble()
        if(!z.isFinite())return
        array(kind,m,z,1).instance(pose,m)
    }
    fun patch(a:V,b:V,c:V,d:V?,m:M){
        if(m.alpha<.002)return
        val n=((b-a) cross (c-a)).norm()
        val z=if(m.opaque)0.0 else faceDepth(a,b,c,d?:c)+if(waterFirst && m.art==-21)500.0 else 0.0
        if(!z.isFinite())return
        array(Shape.CUSTOM,m,z,1).face(a,b,c,d?:c,n,n,n,n,m)
    }
    private fun faceDepth(a:V,b:V,c:V,d:V):Double{
        val v=sheet.towards
        val e=sheet.eye
        return v.x*((a.x+b.x+c.x+d.x)*.25-e.x)+v.y*((a.y+b.y+c.y+d.y)*.25-e.y)+
            v.z*((a.z+b.z+c.z+d.z)*.25-e.z)
    }
    fun curve(a:V,b:V,c:V,d:V,na:V,nb:V,nc:V,nd:V,m:M){
        if(m.alpha<.002)return
        val z=if(m.opaque)0.0 else faceDepth(a,b,c,d)
        if(!z.isFinite())return
        array(Shape.CUSTOM,m,z,1).face(a,b,c,d,na,nb,nc,nd,m)
    }
}

internal class MeshData(shape:Shape) {
    private val vs=ArrayList<Float>()
    private val indices=ArrayList<Short>()
    fun vertices()=vs.toFloatArray()
    fun faces()=indices.toShortArray()
    private fun write(p:V,n:V,u:Double,v:Double){
        for(x in listOf(p.x,p.y,p.z,n.x,n.y,n.z,u,v))vs.add(x.toFloat())
    }
    private fun rect(a:Int,b:Int,c:Int,d:Int){
        for(i in intArrayOf(a,b,c,c,d,a))indices.add(i.toShort())
    }
    private fun face(n:V,right:V,up:V){
        val p=if(shapeType==Shape.BOX)n*.5 else V(0.0,0.0,0.0)
        val x=right*.5;val y=up*.5
        val start=vs.size/8
        write(p-x+y,n,0.0,0.0);write(p+x+y,n,1.0,0.0)
        write(p+x-y,n,1.0,1.0);write(p-x-y,n,0.0,1.0)
        rect(start,start+1,start+2,start+3)
    }
    private val shapeType=shape
    init{
        val X=V(1.0,0.0,0.0);val Y=V(0.0,1.0,0.0);val Z=V(0.0,0.0,1.0)
        when(shape){
            Shape.BOX->{
                face(Z,X,Y);face(-Z,-X,Y);face(X,-Z,Y);face(-X,Z,Y)
                face(Y,X,-Z);face(-Y,X,Z)
            }
            Shape.GLOW,Shape.PANEL->face(Z,X,Y)
            Shape.BALL,Shape.RING->{
                val nu=if(shape==Shape.RING)64 else 20
                val nv=if(shape==Shape.RING)8 else 12
                for(i in 0..nu)for(j in 0..nv){
                    val a=i*TAU/nu
                    val b=if(shape==Shape.RING)j*TAU/nv else (j.toDouble()/nv-.5)*PI
                    val h=V(sin(a),0.0,cos(a))
                    val n=h*cos(b)+Y*sin(b)
                    val start=vs.size/8
                    write(if(shape==Shape.RING) h else n,n,i.toDouble()/nu,1-j.toDouble()/nv)
                    if(i<nu && j<nv)rect(start,start+nv+1,start+nv+2,start+1)
                }
            }
            Shape.TUBE,Shape.ROD->{
                val nu=if(shape==Shape.TUBE)56 else 12
                for(i in 0..nu){
                    val a=i*TAU/nu
                    val n=V(sin(a),0.0,cos(a))
                    val at=vs.size/8
                    write(n+Y*.5,n,i.toDouble()/nu,.0)
                    write(n-Y*.5,n,i.toDouble()/nu,1.0)
                    if(i<nu)rect(at,at+2,at+3,at+1)
                }
                for(sign in listOf(1.0,-1.0)){
                    val at=vs.size/8
                    write(Y*(.5*sign),Y*sign,.5,.5)
                    for(i in 0..nu){
                        val a=i*TAU/nu
                        val n=V(sin(a),.5*sign,cos(a))
                        write(n,Y*sign,.5+.5*n.x,.5+.5*n.z*sign)
                        if(i<nu)for(k in intArrayOf(at,at+i+1,at+i+2))indices.add(k.toShort())
                    }
                }
            }
            else->Unit
        }
    }
}
