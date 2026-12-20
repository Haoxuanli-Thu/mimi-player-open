package app.mimi.player.field.scenes

import android.opengl.GLES30.*
import android.opengl.Matrix
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

/** The shared dome. Its scattering is baked into a 128 x 64 sky-frame panorama about once a
 * second, two keyframes apart; every frame only samples and blends them. Sun, moon, stars and
 * the two cloud decks are resolved per pixel from fixed textures, so the frame cost stays a few
 * texture reads. The same pass draws the mirrored sky for the tide water. */
internal class SkyDome(private val setting: SkySetting) {
    private lateinit var bake: Pipeline
    private lateinit var dome: Pipeline
    private lateinit var room: Pipeline
    private val fbo = IntArray(2)
    private val panorama = IntArray(2)
    private val decks = IntArray(2)
    private val keyLocal = DoubleArray(2) { Double.NaN }
    private val inverse = FloatArray(16)
    private val star = FloatArray(9)
    var bakes = 0; private set
    fun create() {
        room = Pipeline(Shaders.fullscreen, ROOM)
        if (!setting.showsSky) return
        bake = Pipeline(Shaders.fullscreen, BAKE)
        dome = Pipeline(Shaders.fullscreen, DOME)
        glGenFramebuffers(2, fbo, 0)
        glGenTextures(2, panorama, 0)
        for (k in 0..1) {
            glBindTexture(GL_TEXTURE_2D, panorama[k])
            glTexStorage2D(GL_TEXTURE_2D, 1, GL_RGBA8, W, H)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_REPEAT)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
            glBindFramebuffer(GL_FRAMEBUFFER, fbo[k])
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, panorama[k], 0)
            check(glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE) { "sky target" }
        }
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
        glGenTextures(2, decks, 0)
        for (k in 0..1) {
            glBindTexture(GL_TEXTURE_2D, decks[k])
            val n = CLOUD
            glTexStorage2D(GL_TEXTURE_2D, 1 + (31 - Integer.numberOfLeadingZeros(n)), GL_RGBA8, n, n)
            glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, n, n, GL_RGBA, GL_UNSIGNED_BYTE, cloudDeck(k))
            glGenerateMipmap(GL_TEXTURE_2D)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_REPEAT)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_REPEAT)
        }
        keyLocal.fill(Double.NaN)
    }

    /** Keep two panoramas around the current instant. A jump (slider, clock or zone change)
     * re-bakes both at once, so nothing lags behind the scene light. */
    fun advance(now: Double, step: Double, restoreFbo: Int) {
        val a = keyLocal[0]; val b = keyLocal[1]
        val jumped = a.isNaN() || now < a - .001 || now > b + step || b - a <= 0.0 || abs((b - a) - step) > step * .5 + .001
        if (jumped) {
            render(0, now); render(1, now + step)
        } else if (now >= b) {
            panorama.reverse(); fbo.reverse(); keyLocal[0] = b
            render(1, b + step)
        }
        glBindFramebuffer(GL_FRAMEBUFFER, restoreFbo)
    }
    private fun IntArray.reverse() { val t = this[0]; this[0] = this[1]; this[1] = t }

    private fun render(k: Int, local: Double) {
        val m = SkyMoment(local)
        keyLocal[k] = local
        glBindFramebuffer(GL_FRAMEBUFFER, fbo[k])
        glViewport(0, 0, W, H)
        glDisable(GL_DEPTH_TEST); glDisable(GL_BLEND)
        bake.use()
        with(bake) {
            vec("sunDir", m.sunDir); vec("moonDir", m.moonDir)
            f("night", m.night.toFloat()); f("sunHigh", m.sunHigh.toFloat())
            f("moonLight", m.moonLight.toFloat()); f("moonHigh", m.moonHigh.toFloat())
            rgb("zenith", m.zenith); rgb("horizon", m.horizon); rgb("glow", m.sunGlow); rgb("warm", m.warm)
            rgb("nZenith", m.nZenith); rgb("nHorizon", m.nHorizon)
        }
        glDrawArrays(GL_TRIANGLES, 0, 3)
        bakes++
    }

    fun mix(now: Double): Float {
        val a = keyLocal[0]; val b = keyLocal[1]
        return if (b > a) ((now - a) / (b - a)).coerceIn(.0, 1.0).toFloat() else 0f
    }

    /** Draw the backdrop of one pass into the bound target and viewport. */
    fun draw(s: Stage, vp: FloatArray, eye: V, now: Double, m: SkyMoment, viewport: IntArray, mirrored: Boolean) {
        glBindVertexArray(0)
        glDisable(GL_DEPTH_TEST)
        val top = if (mirrored) s.ground else s.sky
        val bottom = if (mirrored) s.sky else s.ground
        if (!setting.showsSky || s.skyOpen <= .001) {
            // Indoor rooms keep their wall; underwater the tide keeps its pool gradient.
            room.use()
            room.rgb("top", top); room.rgb("bottom", bottom)
            val electronic = setting.view == SkyView.ELECTRONIC
            room.rgb("tint", if (electronic) 0xffffff else m.fillTint)
            room.f("gain", if (electronic) 1f else (.94 + .06 * m.fillGain).toFloat())
            glDrawArrays(GL_TRIANGLES, 0, 3)
            return
        }
        bind(dome, s, vp, eye, now, m, viewport, mirrored)
        glDrawArrays(GL_TRIANGLES, 0, 3)
    }

    private fun bind(p: Pipeline, s: Stage, vp: FloatArray, eye: V, now: Double, m: SkyMoment,
                     viewport: IntArray, mirrored: Boolean) {
        val top = if (mirrored) s.ground else s.sky
        val bottom = if (mirrored) s.sky else s.ground
        Matrix.invertM(inverse, 0, vp, 0)
        starFrame(now / 3600.0)
        bindTex(8, panorama[0]); bindTex(9, panorama[1])
        bindTex(10, decks[0]); bindTex(11, decks[1])
        p.use()
        with(p) {
            i("skyA", 8); i("skyB", 9); i("deckLow", 10); i("deckHigh", 11)
            f("skyMix", mix(now))
            mat("inverseVP", inverse)
            glUniformMatrix3fv(glGetUniformLocation(id, "basis"), 1, false, setting.basis, 0)
            glUniformMatrix3fv(glGetUniformLocation(id, "stars"), 1, false, star, 0)
            vec("eye", eye)
            glUniform4f(glGetUniformLocation(id, "viewport"), viewport[0].toFloat(), viewport[1].toFloat(),
                viewport[2].toFloat(), viewport[3].toFloat())
            vec("sunDir", m.sunDir); vec("moonDir", m.moonDir); vec("moonPath", m.moonPath)
            // Scattered sunlight lingers in high clouds after sunset.
            pair("beam", (m.sunGain + .28 * (1.0 - m.night)).toFloat(), m.moonGain.toFloat())
            f("moonAge", m.moonAge.toFloat())
            rgb("sunColor", m.sunColor); rgb("glow", m.sunGlow)
            rgb("cloudLit", m.cloudLit); rgb("cloudShade", m.cloudShade)
            f("starVis", m.starVis.toFloat())
            f("time", s.time.toFloat())
            pair("heights", setting.low.toFloat(), setting.high.toFloat())
            f("tile", setting.tile.toFloat())
            i("bodies", if (setting.showsBodies && s.seaMode == 1) 1 else 0)
            f("open", s.skyOpen.toFloat())
            f("haze", setting.haze.toFloat())
            rgb("hazeTint", s.mist)
            rgb("top", top); rgb("bottom", bottom)
        }
    }

    /** Stars turn about a pole 35 degrees above the northern horizon, one turn per sidereal day. */
    private fun starFrame(hours: Double) {
        val lat = 35.0 * PI / 180.0
        val ax = .0; val ay = sin(lat); val az = -cos(lat)
        val w = -TAU * (hours % 23.9345) / 23.9345
        val c = cos(w); val s = sin(w); val t = 1 - c
        // Column-major Rodrigues rotation.
        star[0] = (t * ax * ax + c).toFloat(); star[1] = (t * ax * ay + s * az).toFloat(); star[2] = (t * ax * az - s * ay).toFloat()
        star[3] = (t * ax * ay - s * az).toFloat(); star[4] = (t * ay * ay + c).toFloat(); star[5] = (t * ay * az + s * ax).toFloat()
        star[6] = (t * ax * az + s * ay).toFloat(); star[7] = (t * ay * az - s * ax).toFloat(); star[8] = (t * az * az + c).toFloat()
    }

    fun release() {
        if (!setting.showsSky) return
        glDeleteFramebuffers(2, fbo, 0)
        glDeleteTextures(2, panorama, 0)
        glDeleteTextures(2, decks, 0)
    }

    companion object {
        const val W = 128
        const val H = 64
        const val CLOUD = 256

        /** Tileable decks. R density, G and B the density slope, A unused. */
        private fun cloudDeck(layer: Int): ByteBuffer {
            val n = CLOUD
            val lattice = java.util.Random(if (layer == 0) 0x51C0FFL else 0xC1E2L).let { r -> FloatArray(4096) { r.nextFloat() } }
            fun h(x: Int, y: Int, p: Int): Float {
                val xi = ((x % p) + p) % p; val yi = ((y % p) + p) % p
                return lattice[(xi * 73 + yi * 151 + p * 19) and 4095]
            }
            fun value(x: Double, y: Double, px: Int, py: Int): Double {
                val ix = floor(x).toInt(); val iy = floor(y).toInt()
                val fx = x - ix; val fy = y - iy
                val ux = fx * fx * (3 - 2 * fx); val uy = fy * fy * (3 - 2 * fy)
                fun g(a: Int, b: Int) = lattice[((((ix + a) % px + px) % px) * 73 + (((iy + b) % py + py) % py) * 151 + px * 19 + py * 7) and 4095].toDouble()
                val a = g(0, 0) + (g(1, 0) - g(0, 0)) * ux
                val b = g(0, 1) + (g(1, 1) - g(0, 1)) * ux
                return a + (b - a) * uy
            }
            val d = DoubleArray(n * n)
            for (y in 0 until n) for (x in 0 until n) {
                val u = x.toDouble() / n; val v = y.toDouble() / n
                var sum = 0.0; var amp = .5; var px = if (layer == 0) 5 else 3; var py = if (layer == 0) 5 else 14
                // Domain warp keeps the low deck in rounded heaps and the high deck in combed streaks.
                val warp = value(u * 4, v * 4, 4, 4) - .5
                for (o in 0 until 5) {
                    sum += amp * value((u + .08 * warp) * px, (v + .05 * warp) * py, px, py)
                    amp *= .5; px *= 2; py *= 2
                }
                d[y * n + x] = if (layer == 0) {
                    val big = value(u * 2, v * 2, 2, 2)
                    smooth(.45, .69, sum + .24 * (big - .5))
                } else smooth(.53, .8, sum) * .7
            }
            val out = ByteBuffer.allocateDirect(n * n * 4).order(ByteOrder.nativeOrder())
            for (y in 0 until n) for (x in 0 until n) {
                val c = d[y * n + x]
                val gx = d[y * n + (x + 1) % n] - d[y * n + (x + n - 1) % n]
                val gy = d[((y + 1) % n) * n + x] - d[((y + n - 1) % n) * n + x]
                out.put((c * 255).roundToInt().coerceIn(0, 255).toByte())
                out.put(((.5 + gx * 2.5) * 255).roundToInt().coerceIn(0, 255).toByte())
                out.put(((.5 + gy * 2.5) * 255).roundToInt().coerceIn(0, 255).toByte())
                out.put(255.toByte())
            }
            out.rewind()
            return out
        }

        private const val COMMON = """
const float PI=3.14159265;
vec3 skyDir(vec2 uv){
    float az=(uv.x-.5)*2.*PI, el=(uv.y-.5)*PI;
    return vec3(cos(el)*sin(az),sin(el),cos(el)*cos(az));
}
vec2 skyUV(vec3 d){ return vec2(atan(d.x,d.z)/(2.*PI)+.5, asin(clamp(d.y,-1.,1.))/PI+.5); }
"""
        /** Scattering only: the low-frequency part of the sky, baked once a second. */
        const val BAKE = """#version 300 es
precision highp float;
in vec2 uv;
uniform vec3 sunDir,moonDir;
uniform float night,sunHigh,moonLight,moonHigh;
uniform vec3 zenith,horizon,glow,warm,nZenith,nHorizon;
out vec4 frag;
$COMMON
void main(){
    vec3 d=skyDir(uv);
    float up=max(d.y,0.);
    float cs=clamp(dot(d,sunDir),0.,1.);
    float low=1.-smoothstep(.0,.5,sunHigh);
    vec3 day=mix(horizon,zenith,pow(up,.50))*(1.-.16*low);
    day*=1.-.21*low*(1.-pow(cs,3.));
    day+=glow*(pow(cs,6.)*(.052+.036*low)+pow(cs,48.)*.064);
    vec3 dark=mix(nHorizon,nZenith,pow(up,.46));
    float cm=clamp(dot(d,moonDir),0.,1.);
    dark+=vec3(.13,.18,.32)*moonLight*pow(cm,11.)*(.18+.39*moonHigh);
    vec3 sky=mix(day,dark,night);
    // The afterglow stays above the horizon on the side where the sun set.
    vec2 toSun=normalize(sunDir.xz);
    float side=clamp(dot(normalize(d.xz+vec2(1.e-6)),toSun)*.5+.5,0.,1.);
    sky+=warm*pow(side,3.)*exp(-abs(d.y)*6.5)*.29;
    sky=mix(sky,mix(horizon,nHorizon,night)*.65,smoothstep(0.,.32,-d.y));
    frag=vec4(sky,1.);
}"""
        /** Per-frame backdrop: blends the panoramas, then discs, stars and the two cloud decks. */
        const val DOME = """#version 300 es
precision highp float;
in vec2 uv;
uniform sampler2D skyA,skyB,deckLow,deckHigh;
uniform float skyMix;
uniform mat4 inverseVP;
uniform mat3 basis,stars;
uniform vec3 eye;
uniform vec4 viewport;
uniform int bodies;
uniform vec3 sunDir,moonDir,moonPath,sunColor,glow,cloudLit,cloudShade,hazeTint,top,bottom;
uniform float moonAge,starVis,time,tile,open,haze;
uniform vec2 heights,beam;
out vec4 frag;
$COMMON
float hash1(vec3 p){ p=fract(p*vec3(.1031,.1030,.0973)); p+=dot(p,p.yxz+33.33); return fract((p.x+p.y)*p.z); }
vec3 hash3(vec3 p){ return vec3(hash1(p),hash1(p+17.31),hash1(p-41.7)); }
float vnoise(vec2 p){
    vec2 i=floor(p),f=fract(p); f=f*f*(3.-2.*f);
    float a=hash1(vec3(i,1.)),b=hash1(vec3(i+vec2(1.,0.),1.)),c=hash1(vec3(i+vec2(0.,1.),1.)),d=hash1(vec3(i+1.,1.));
    return mix(mix(a,b,f.x),mix(c,d,f.x),f.y);
}
vec4 deck(sampler2D t,float h,float scale,vec2 drift,vec3 rd,vec3 eyeS,float thin){
    if(rd.y<.012) return vec4(0.);
    float dist=(h-eyeS.y)/rd.y;
    vec2 q=(eyeS.xz+rd.xz*dist)/scale+drift;
    vec4 c=texture(t,q);
    vec4 curl=texture(t,q*3.61+vec2(.27,-.16));
    // Feather edges and preserve small tufts when looking up into a cloud.
    float d=clamp(c.r*(.66+.38*curl.r)+.16*(curl.r-.45),0.,1.);
    c.gb+=.32*(curl.gb-.5);
    if(d<.004) return vec4(0.);
    vec3 n=normalize(vec3(-(c.g-.5)*5.,1.,-(c.b-.5)*5.));
    vec3 irradiance=sunDir*beam.x+moonDir*beam.y;
    float facing=clamp(.52+.42*dot(n,irradiance),0.,1.);
    float lit=clamp(facing*(1.-.5*d*(1.-thin))+.3*(1.-d),0.,1.);
    float forward=pow(min(1.,abs(dot(rd,sunDir))),7.)*(1.-d)*max(dot(rd,irradiance),0.);
    vec3 col=mix(cloudShade,cloudLit,lit)+cloudLit*forward*.55;
    float fade=exp(-dist/(h*16.));
    float a=d*smoothstep(.012,.13,rd.y)*(.35+.65*fade);
    return vec4(col,a);
}
// Intersect a view ray with a sphere at unit celestial distance. Impact and
// radius are sines of angular distances. This is independent of the lens, viewport
// and mirror. Taking the cross product avoids subtracting two nearly equal depths.
vec3 celestial(vec3 col,vec3 rd,float aa){
    float horizon=smoothstep(-aa,aa,rd.y);
    if(horizon<=0.) return col;
    float cs=dot(rd,sunDir);
    float impact=length(cross(rd,sunDir));
    if(cs>0. && impact<.24){
        const float radius=.012;
        float r=impact/radius;
        float mu=sqrt(max(0.,1.-r*r));
        float cover=1.-smoothstep(radius-aa,radius+aa,impact);
        // Forward scattering has a broad shoulder and a compact white centre.
        float air=1.-smoothstep(.0,.35,sunDir.y);
        float strength=smoothstep(-.018,.014,sunDir.y);
        float glare=(.13*exp(-r*.26)+.24*exp(-max(0.,r-1.)*1.16))*(1.-smoothstep(.16,.24,impact));
        col+=glow*glare*strength*horizon;
        vec3 limb=mix(vec3(1.,.99,.94),sunColor,.23+.46*air);
        vec3 sun=limb*(1.05+.27*mu)+vec3(.03,.07,.075)*mu;
        // Keep the photosphere brighter than its surrounding haze at low altitude.
        sun=max(sun,min(col,vec3(1.))*.92+vec3(.08,.055,.0));
        col=mix(col,sun,cover*horizon);
    }else if(cs<0. && impact<.20){
        const float radius=.016;
        float r=impact/radius;
        float cover=1.-smoothstep(radius-aa,radius+aa,impact);
        float high=smoothstep(-.01,.13,moonDir.y);
        float phase=moonAge*2.*PI;
        float full=.5-.5*cos(phase);
        float halo=(.016+.16*full)*exp(-r*.50)*high*(1.-smoothstep(.12,.20,impact));
        col+=vec3(.62,.74,1.)*halo*horizon;
        if(cover>0.){
            vec3 side=cross(moonDir,moonPath);
            vec2 p=vec2(dot(rd,moonPath),dot(rd,side))/radius;
            float z=sqrt(max(0.,1.-dot(p,p)));
            vec3 normal=normalize(vec3(p,z));
            vec3 sunlight=vec3(sin(phase),0.,-cos(phase));
            float incidence=dot(normal,sunlight);
            float lit=smoothstep(-.025,.045,incidence)*sqrt(max(0.,incidence));
            // The same terrain follows the moon as the terminator crosses it.
            vec2 q=p+vec2(.28,-.18)*z;
            float relief=vnoise(q*3.1+9.3)*.50+vnoise(q*7.6-4.2)*.31+vnoise(q*19.)*.19;
            float albedo=.91-.24*smoothstep(.42,.66,relief)+.085*vnoise(q*49.);
            vec3 earth=vec3(.040,.059,.094)*(.48+.52*z)*(1.-.54*full);
            vec3 rock=(earth+vec3(1.,.975,.87)*pow(lit,.62)*1.21)*albedo;
            // Scattered light in front of the moon also lifts its unlit limb at dusk.
            vec3 air=col*vec3(.75,.81,.92);
            col=mix(col,air+rock*(.59+.41*high),cover*horizon);
        }
    }
    return col;
}
void main(){
    vec2 fc=gl_FragCoord.xy;
    vec2 ndc=(fc-viewport.xy)/viewport.zw*2.-1.;
    vec4 far=inverseVP*vec4(ndc,1.,1.);
    vec3 rd=basis*normalize(far.xyz/far.w-eye);
    vec3 eyeS=basis*eye;
    vec3 col=mix(texture(skyA,skyUV(rd)).rgb,texture(skyB,skyUV(rd)).rgb,skyMix);
    // Angular footprint for both the full and half resolution passes.
    vec3 rayX=(inverseVP*vec4(2./viewport.z,0.,0.,0.)).xyz;
    float aa=max(1.e-5,length(rayX)*.7/length(far.xyz-eye*far.w));
    if(bodies==1) col=celestial(col,rd,aa);
    if(starVis>.002 && rd.y>0. && (bodies==0 || dot(rd,moonDir)<.99986)){
        vec3 cs=stars*rd;
        vec3 id=floor(cs*150.);
        vec3 h=hash3(id);
        if(h.x>.82){
            vec3 sd=normalize(id+.25+.5*h);
            float ang=length(cross(cs,sd));
            float size=mix(.00028,.0009,pow(h.y,6.));
            float glint=1.-smoothstep(max(size-aa,0.),size+aa,ang);
            float tw=.78+.22*sin(time*(1.3+2.7*h.z)+h.y*61.);
            float sky=dot(col,vec3(.3,.55,.15));
            col+=mix(vec3(.75,.82,1.),vec3(1.,.9,.78),h.z)*glint*tw*starVis*
                (.35+.65*pow(h.y,2.))*(1.-smoothstep(.05,.28,sky))*smoothstep(.0,.08,rd.y);
        }
    }
    // Real cloud coverage attenuates both discs, also in the reflected pass.
    vec4 hi=deck(deckHigh,heights.y,tile*2.3,vec2(time*.0021,time*.0006),rd,eyeS,1.);
    col=mix(col,hi.rgb,hi.a*.68);
    vec4 lo=deck(deckLow,heights.x,tile,vec2(time*.0042,-time*.0013),rd,eyeS,0.);
    col=mix(col,lo.rgb,lo.a*.94);
    col=mix(col,hazeTint,haze*(1.-smoothstep(.0,.5,rd.y)));
    vec3 wall=mix(bottom,top,smoothstep(.06,.97,uv.y));
    col=mix(wall,col,open);
    frag=vec4(col,1.);
}"""
        /** Indoor rooms keep their wall gradient, warmed or cooled by the light outside. */
        const val ROOM = """#version 300 es
precision highp float;
in vec2 uv;
uniform vec3 top,bottom,tint;
uniform float gain;
out vec4 frag;
void main(){
   vec3 c=mix(bottom,top,smoothstep(.06,.97,uv.y));
   frag=vec4(c*mix(vec3(1.),tint,.35)*gain,1.);
}"""
    }
}
