package app.mimi.player.field.scenes

import kotlin.math.*

/** A dark stage for the hanging strings. World-space ripples below the instrument and
 * directional sky above it are tied to the physical camera, including the hand-held zoom. */
internal class Nocturne {
    private val veil=Pipeline(Shaders.fullscreen,SKY)
    private var height=0f
    private var tilt=0f
    private fun heightAt(view:Sheet,x:Double):V{
        val q=V(x,-2.70,0.0)
        return view.vp.transform(q) / max(.1,view.depth(q))
    }
    fun draw(s:Stage) {
        val v=s.view
        val m=v.view
        val ux=V(m[0].toDouble(),m[4].toDouble(),m[8].toDouble())
        val uy=V(m[1].toDouble(),m[5].toDouble(),m[9].toDouble())
        val a=heightAt(v,-1.0)
        val b=heightAt(v,1.0)
        tilt=((b.y-a.y)/max(.01,b.x-a.x)).toFloat()
        height=((a.y-tilt*a.x+1.0)*.5).toFloat()
        with(veil){
            use()
            vec("eye",v.eye);vec("forward",v.towards)
            vec("rightRay",ux/v.proj[0].toDouble());vec("upRay",uy/v.proj[5].toDouble())
            f("tick",s.time.toFloat())
            f("gain",s.state.pulse.toFloat())
            f("closeup",s.focus.toFloat())
            f("night",if(s.dark)1f else 0f)
            f("travel",(s.lane*.41).toFloat())
        }
    }
    fun surface(post:Pipeline,s:Stage,crop:CameraWindow){
        post.pair("shore",(height*crop.virtualHeight-crop.bottom)/crop.height,
            tilt*crop.virtualHeight/crop.height)
        post.f("movement",s.time.toFloat())
    }
    companion object {
        // Textureless dark silk, a torn band of pearl dust, and a quiet dark pool.
        private const val SKY="""#version 300 es
precision highp float;
in vec2 uv;
out vec4 frag;
uniform vec3 eye,forward,rightRay,upRay;
uniform float tick,gain,night,closeup,travel;
float rnd(vec2 p){
    vec3 q=fract(vec3(p.xyx)*vec3(.1031,.11369,.13787));
    q+=dot(q,q.yzx+33.33);
    return fract((q.x+q.y)*q.z);
}
float valueNoise(vec2 x){
    vec2 i=floor(x),a=fract(x);
    a=a*a*(3.-2.*a);
    return mix(mix(rnd(i),rnd(i+vec2(1.,0.)),a.x),
               mix(rnd(i+vec2(0.,1.)),rnd(i+1.),a.x),a.y);
}
float cloud(vec2 x) {
    const mat2 r=mat2(1.8,-.97,1.01,1.76);
    float n=0.,f=.55;
    for(int i=0;i<5;i++) { n+=valueNoise(x)*f;x=r*x+vec2(17.11,49.);f*=.501; }
    return n;
}
vec3 sparks(vec2 at,float seed,float weight){
    vec2 cell=floor(at);
    float g=rnd(cell+seed);
    vec2 d=fract(at)-.5+vec2(rnd(cell+9.)-.5,rnd(cell-21.04)-.5)*.74;
    float r=dot(d,d);
    float k=smoothstep(.73,.999,g);
    vec3 tone=mix(vec3(.53,.73,.78),vec3(1.,.89,.74),rnd(cell-14.6));
    float glow=.17*exp(-r*90.)+.64*exp(-r*2200.);
    float axes=exp(-abs(d.x*d.y)*1940.-r*42.);
    float soft=(.6+.4*sin(g*104.+tick*(.39+.33*g)));
    return tone*(glow+axes*smoothstep(.985,.999,g)*.56)*k*soft*weight;
}
vec3 velvet(vec3 ray){
    vec2 p=ray.xy/max(.15,-ray.z);
    p.x+=.026*travel+.00065*tick;
    vec2 a=p*2.55+vec2(.26,-.18);
    vec2 q=mat2(.76,-.65,.65,.76)*a;
    float coarse=cloud(q*vec2(2.95,3.2)+vec2(-8.7,23.));
    float haze=cloud(q*vec2(6.,8.4)+coarse*.90+vec2(15.,16.13));
    float w=q.y+.11+.19*sin(3.3*q.x+1.65)+.35*(coarse-.5);
    float wrinkle=cloud(q*vec2(18.,41.)+haze*3.);
    float lobe=exp(-w*w*2.4);
    float band=exp(-abs(w)*3.)*(haze*.69+wrinkle*.31);
    float gas=smoothstep(.29,.82,coarse*.54+haze*.31+wrinkle*.15);
    vec3 c=mix(vec3(.013,.010,.028),vec3(.041,.046,.084),coarse);
    c+=vec3(.093,.068,.164)*lobe*gas;
    c+=mix(vec3(.081,.12,.165),vec3(.224,.149,.26),coarse)*band;
    c+=vec3(.147,.28,.32)*smoothstep(.48,.82,haze)*smoothstep(.0,.46,-p.x+.5*p.y)*.7;
    c+=vec3(.20,.146,.103)*pow(max(.0,(wrinkle-.36)*1.43),2.0)*lobe;
    c*=.87-.35*night;
    c*=.88+.10*smoothstep(.03,.38,abs(p.x))-.08*closeup;
    c+=vec3(.06,.065,.07)*smoothstep(.25,.79,p.y+.16*p.x)*haze;
    c+=sparks(p*80.+vec2(5.,27.),7.,.32+.69*band);
    c+=sparks(p*29.+vec2(4.,82.),16.,.70+.23*lobe);
    c+=sparks(p*13.+vec2(8.,17.),4.7,.89);
    c+=sparks(p*59.+vec2(4.,10.),1.0,.45);
    float shaft=abs(p.x-.19*p.y+.118+.026*travel);
    c+=vec3(.19,.22,.24)*exp(-shaft*12.)*smoothstep(-.33,.34,p.y)*(.56+.36*haze);
    return c;
}
void main(){
    vec3 ray=normalize(forward+rightRay*(2.*uv.x-1.)+upRay*(2.*uv.y-1.));
    vec3 c=velvet(ray);
    float y=eye.y+2.70;
    float z=y/max(.002,-ray.y);
    vec2 ground=eye.xz+ray.xz*z;
    float pool=(1.-smoothstep(28.,57.,z))*smoothstep(.001,.06,-ray.y);
    if(pool>.001){
        vec2 ripple=ground*vec2(.83,6.);
        float h=valueNoise(ripple+vec2(.1,.32)*tick);
        float w=valueNoise(ripple*2.32-vec2(.11,.23)*tick+h*1.25);
        float r=length(ground*vec2(.9,1.0));
        float broken=valueNoise(ground*vec2(1.7,1.1)+.083*tick);
        float drift=r-.19*tick+.127*w+.094*h+.17*broken;
        float line=.50+.50*cos(14.823*drift+1.15*sin(2.3*drift));
        float bright=exp(-abs(ground.x)*.73)*(.28+.49*gain);
        float darken=.64+.19*h+.14*w;
        vec3 water=vec3(.022,.022,.042)+c*darken*.35;
        water+=vec3(.25,.29,.32)*bright*(.31+.69*w)*smoothstep(.28,.91,h);
        water+=vec3(.125,.15,.207)*pow(line,6.)*exp(-.18*r)*(.14+bright)*smoothstep(.2,.84,h+w*.32);
        float wave=r-.90-(1.-gain)*1.5+.082*w;
        water+=vec3(.27,.34,.35)*exp(-240.*wave*wave)*gain*.28;
        water+=vec3(.32,.35,.41)*pow(h,6.)*pow(w,2.);
        c=mix(c,water,pool);
    }
    float vignette=dot(uv-.5,uv-.5);
    c*=1.-.66*vignette;
    frag=vec4(c,1.);
}
"""
    }
}
