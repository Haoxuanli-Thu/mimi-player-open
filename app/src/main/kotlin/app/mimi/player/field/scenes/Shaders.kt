package app.mimi.player.field.scenes

internal object Shaders {
 const val vs="""#version 300 es
precision highp float;
layout(location=0) in vec3 aP;
layout(location=1) in vec3 aN;
layout(location=2) in vec3 aUV;
layout(location=3) in vec4 right;
layout(location=4) in vec4 up;
layout(location=5) in vec4 ahead;
layout(location=6) in vec4 centre;
layout(location=7) in vec4 dye;
layout(location=8) in vec4 prop;
layout(location=9) in vec4 label;
layout(location=10) in vec3 lastN;
uniform highp int kind;
uniform int pass;
uniform mat4 vp,lightVP,camera;
out vec3 pos;
out vec3 normal;
out vec2 uv;
out vec4 sunUV;
flat out vec4 base;
flat out vec4 finish;
flat out vec4 tex;
void main(){
    if(pass==1 && label.z<.5){
        gl_Position=vec4(3.,3.,3.,1.);
        return;
    }
    mat3 tr=mat3(right.xyz,up.xyz,ahead.xyz);
    vec3 sc=max(vec3(1.e-7),vec3(dot(tr[0],tr[0]),dot(tr[1],tr[1]),dot(tr[2],tr[2])));
    uv=aUV.xy;
    if(kind==7){
        int j=gl_VertexID;
        if(j==0||j==5){pos=aP;normal=up.xyz;uv=vec2(0.,0.);}
        else if(j==1){pos=aN;normal=ahead.xyz;uv=vec2(1.,0.);}
        else if(j==4){pos=right.xyz;normal=lastN;uv=vec2(0.,1.);}
        else {pos=aUV;normal=centre.xyz;uv=vec2(1.,1.);}
    }
    else if(kind==5){
        mat3 rot=mat3(tr[0]*inversesqrt(sc.x),tr[1]*inversesqrt(sc.y),tr[2]*inversesqrt(sc.z));
        normal=rot*aN;
        pos=tr*aP+centre.xyz+sqrt(sc.y)*normal;
    } else if(kind==6){
        normal=vec3(0.,0.,1.);
        pos=centre.xyz+transpose(mat3(camera))*aP*sqrt(sc.x);
    }else{
        normal=tr*(aN/sc);pos=tr*aP+centre.xyz;
    }
    base=dye;finish=prop;tex=label;
    sunUV=lightVP*vec4(pos,1.);
    gl_Position=pass==1 ? sunUV:vp*vec4(pos,1.);
}"""
 const val shadowFS="""#version 300 es
precision highp float;
void main(){}
"""
 const val fs="""#version 300 es
precision highp float;
in vec3 pos,normal;
in vec2 uv;
in vec4 sunUV;
flat in vec4 base;
flat in vec4 finish;
flat in vec4 tex;
uniform highp sampler2DArray covers,labels;

uniform highp sampler2DShadow shade;
uniform vec3 key,eye,tint,fogTint;
uniform float fill,power;
uniform vec2 falloff;
uniform highp int kind;
uniform int mirrorPass,seaMode;
uniform sampler2D mirror;
uniform vec2 mirrorSize;
uniform float direct;
uniform vec3 skyFill;
uniform int windowOn;
uniform vec3 winC,winU,winV;
uniform vec2 winGrid;
out vec4 frag;
float hash(vec2 p) {
    vec3 a=fract(vec3(p.xyx)*vec3(.1031,.1030,.0973));a+=dot(a,a.yzx+33.33);
    return fract((a.x+a.y)*a.z);
}
float noise(vec2 p) {
    vec2 i=floor(p),t=fract(p);t=t*t*(3.-2.*t);
    return mix(mix(hash(i),hash(i+vec2(1.,0.)),t.x),
        mix(hash(i+vec2(0.,1.)),hash(i+1.),t.x),t.y);
}
$ATMOSPHERE
float contact(float facing){
    vec3 v=sunUV.xyz*.5+.5;
    float edge=1.-smoothstep(.43,.498,max(abs(v.x-.5),abs(v.y-.5)));
    if(edge<.01||v.z>1.||v.z<0.)return 1.;
    v.z-=.00017+.00031*(1.-facing);
    vec2 d=1./vec2(textureSize(shade,0));
    vec2 dpdx=dFdx(v.xy),dpdy=dFdy(v.xy);
    float a=dpdx.x*dpdy.y-dpdx.y*dpdy.x;
    vec2 grad=abs(a)>1.e-10?(mat2(dpdy.y,-dpdy.x,-dpdx.y,dpdx.x)*vec2(dFdx(v.z),dFdy(v.z)))/a:vec2(0.);
    vec2 q=vec2(.723,.69);
    float vis=texture(shade,v)*.12;
    for(int j=0;j<8;j++){
        q=mat2(-.737369,.67549,-.67549,-.737369)*q;
        vec2 o=q*d*(.92+.63*float(j));
        vis+=texture(shade,vec3(v.xy+o,v.z+clamp(dot(o,grad),-.0012,.0012)))*.11;
    }
    return mix(1.,vis,edge);
}
// Indoor rooms: the key light passes a glass wall with glazing bars. Trace towards the
// sun or moon to that wall; outside its panes only the sky fill reaches the set.
float windowGate(){
    vec3 n=normalize(cross(winU,winV));
    float den=dot(key,n);
    if(abs(den)<1e-4) return 0.;
    float t=dot(winC-pos,n)/den;
    if(t<0.) return 0.;
    vec3 q=pos+key*t-winC;
    vec2 st=vec2(dot(q,winU)/dot(winU,winU),dot(q,winV)/dot(winV,winV));
    float soft=.012+t*.002;
    float inside=1.-smoothstep(1.-soft*3.,1.,max(abs(st.x),abs(st.y)));
    vec2 g=abs(fract((st*.5+.5)*winGrid)-.5)*2.;
    vec2 bar=smoothstep(.84-soft*6.,.93,g);
    return inside*(1.-bar.x)*(1.-bar.y);
}
float windowReflection(vec3 r){
    vec3 n=normalize(cross(winU,winV));
    float den=dot(r,n);
    if(abs(den)<1.e-4)return 0.;
    float t=dot(winC-pos,n)/den;
    if(t<0.)return 0.;
    vec3 q=pos+r*t-winC;
    vec2 st=vec2(dot(q,winU)/dot(winU,winU),dot(q,winV)/dot(winV,winV));
    vec2 grid=abs(fract((st*.5+.5)*winGrid)-.5)*2.;
    float inside=1.-smoothstep(.78,1.,max(abs(st.x),abs(st.y)));
    return inside*(.54-.36*smoothstep(.64,.98,max(grid.x,grid.y)));
}
// A thin spine can span many texels in one direction only. Split the longer footprint
// before selecting a mip so compression across the spine does not erase strokes along it.
vec4 ink(vec2 u,float layer){
    vec2 dx=dFdx(uv),dy=dFdy(uv);
    vec2 size=vec2(textureSize(labels,0).xy);
    float x=dot(dx*size,dx*size),y=dot(dy*size,dy*size);
    if(max(x,y)>4.*max(1.,min(x,y))){
        vec2 stepUV=.25*(x>y?dx:dy);
        dx*=x>y?.34:.68;
        dy*=x>y?.68:.34;
        return .5*(textureGrad(labels,vec3(u-stepUV,layer),dx,dy)+
                   textureGrad(labels,vec3(u+stepUV,layer),dx,dy));
    }
    return textureGrad(labels,vec3(u,layer),dx*.62,dy*.62);
}
// Summed directional swell. Each train contributes its analytic slope. Trains shorter than the
// pixel footprint fade out, and the slope variance they would have carried widens the glint.
vec3 swell(vec2 p,float footprint,out float variance,out float crest){
    vec2 slope=vec2(0.);variance=0.;crest=0.;
    for(int i=0;i<8;i++){
        float fi=float(i);
        float a=.35+fi*2.399;
        vec2 d=vec2(cos(a),sin(a));
        d=normalize(mix(d,vec2(.42,-.91),.55));
        float lambda=12.0*pow(.62,fi);
        float k=6.2832/lambda;
        float w=sqrt(9.8*k)*.62;
        float steep=.085*pow(.93,fi);
        float fade=1.-smoothstep(.22*lambda,.75*lambda,footprint);
        float ph=k*dot(d,p)-w*time+fi*1.7;
        slope+=d*steep*cos(ph)*fade;
        crest+=sin(ph)*steep*fade/.085;
        variance+=steep*steep*.5*(1.-fade);
    }
    vec2 q=p*2.1+vec2(.31,-.47)*time;
    float fine=1.-smoothstep(.06,.24,footprint);
    float e=.07;
    float n0=noise(q),nx=noise(q+vec2(e,0.)),nz=noise(q+vec2(0.,e));
    slope+=vec2(nx-n0,nz-n0)/e*.018*fine;
    variance+=.0009*(1.-fine);
    return normalize(vec3(-slope.x,1.,-slope.y));
}
vec4 water(){
    vec3 toEye=eye-pos;
    float dist=length(toEye);
    vec3 v=toEye/dist;
    vec2 fw=fwidth(pos.xz);
    float footprint=max(fw.x,fw.y);
    float variance,crest;
    vec3 n=swell(pos.xz,footprint,variance,crest);
    float nv=max(dot(n,v),.0);
    float fresnel=.03+.97*pow(1.-nv,5.);
    vec2 screen=gl_FragCoord.xy/mirrorSize;
    vec2 bend=n.xz*(.13/(1.+.09*dist));
    vec3 seen=textureLod(mirror,clamp(screen+vec2(bend.x,-abs(bend.y)*.6),.001,.999),.6+min(2.4,variance*900.)).rgb;
    vec3 deep=mix(vec3(.02,.27,.40),vec3(.01,.05,.12),nocturne);
    vec3 shallow=mix(vec3(.08,.66,.68),vec3(.05,.21,.33),nocturne);
    vec3 body=mix(deep,shallow,.34+.46*pow(nv,1.4));
    vec3 toSun=key;
    float scatter=pow(max(.0,dot(-v,toSun)*.5+.5),4.)*max(.0,crest)*.22;
    body+=shallow*scatter*(1.-nocturne)*direct;
    vec3 h=normalize(v+toSun);
    float nh=max(dot(n,h),.0);
    float sharp=2400./(1.+2400.*variance*4.);
    float glint=pow(nh,sharp)*(sharp*.0045)+pow(nh,90.)*.10;
    // The mirror contains the same sky and spheres. Only the small-scale
    // highlights unresolved by the mirror are added here.
    vec3 sunColor=tint*direct*(1.-.32*nocturne);
    vec3 c=mix(body,seen,fresnel)+sunColor*glint*(.25+.75*fresnel/(.03+fresnel));
    c+=vec3(.75,.95,.95)*smoothstep(.62,.95,crest*.5+.5)*.05*(1.-smoothstep(4.,40.,dist));
    c=mix(c,fogTint,smoothstep(falloff.x,falloff.y,dist)*.85);
    return vec4(c,base.w*mix(.76,1.,fresnel));
}
// Broken foam where the sea meets a wall. uv.y runs from the contact line outwards.
vec4 foam(){
    float d=clamp(uv.y,0.,1.);
    vec2 p=pos.xz;
    float a=noise(p*vec2(2.1,2.6)+vec2(.23*time,-.41*time));
    float b=noise(p*6.7-vec2(.6*time,.2*time));
    float lace=smoothstep(.42,.70,a*.62+b*.38+(1.-d)*.38-.18*sin(d*15.-2.1*time+a*6.));
    float edge=(1.-smoothstep(.0,1.,d))*lace;
    vec3 c=mix(vec3(.93,1.,.98),vec3(.62,.80,.86),nocturne);
    c*=fill*.65+power*.45;
    c=mix(c,fogTint,smoothstep(falloff.x,falloff.y,length(eye-pos)));
    return vec4(c,edge*base.w*.82);
}
void main(){
    if(mirrorPass==1 && (pos.y<-.015 || abs(tex.x+21.)<.1 || abs(tex.x+25.)<.1))discard;
    if(seaMode==1 && abs(tex.x+21.)<.1){frag=water();return;}
    if(abs(tex.x+25.)<.1){frag=foam();return;}
    if(abs(tex.x+23.)<.1){
        vec4 cloud=cumulus(uv);
        frag=vec4(cloud.rgb,cloud.a*base.w);return;
    }
    if(kind==6){
        float r=length(uv*2.-1.);
        float glow=(exp(-r*r*4.6)*.62+exp(-r*r*19.)*.38)*(1.-smoothstep(.75,1.,r));
        frag=vec4(base.rgb*glow*base.w,1.);return;
    }
    vec4 dye=base;
    vec2 u=clamp(uv,0.,1.);
    if(tex.x>-0.5){
        if(tex.x<999.5){
            dye*=texture(covers,vec3(u,tex.x));
        }else if(tex.x>=6999.5){
            vec4 p=ink(u,tex.x-7000.);
            dye.rgb*=p.rgb/max(.01,p.a);
            dye.a*=smoothstep(.015,.72,p.a);
        }else if(tex.x>=5999.5){
            dye*=ink(u,tex.x-6000.);
        }
    }
    if(tex.y>=.999 && tex.x>=0.){
        frag=vec4(mix(dye.rgb*(1.+finish.z),fogTint,smoothstep(falloff.x,falloff.y,length(eye-pos))),dye.a);
        return;
    }
    vec3 a=normalize(normal);
    vec3 v=normalize(eye-pos);
    if(dot(a,v)<0.)a=-a;
    float metallic=finish.x,rough=clamp(finish.y,.025,1.),gloss=1.-rough;
    float nv=max(.0,dot(a,v)),nl=max(0.,dot(a,key));
    float sky=a.y*.5+.5;
    float shadow=tex.y>.98?1.:contact(nl);
    if(windowOn==1 && tex.y<.98) shadow*=mix(.28,1.,windowGate());
    float skyShadow=mix(1.,shadow,clamp(direct,0.,1.));
    float viewEdge=pow(max(0.,1.-nv),3.);
    vec3 h=normalize(v+key);
    float nh=clamp(dot(a,h),0.,1.);
    // Narrow reflections on curved glass or brass need a wider, dimmer lobe when
    // the normal turns appreciably within one pixel. Planar faces are unaffected.
    vec3 dx=dFdx(a),dy=dFdy(a);
    float variance=min(.06,(dot(dx,dx)+dot(dy,dy))*.08333);
    float exponent=mix(8.,365.,gloss*gloss*gloss);
    float scale=1./(1.+variance*exponent);
    float specular=pow(nh,exponent*scale)*scale;
    vec3 r=reflect(-v,a);
    float width=1./(1.+variance*170.);
    // Broad sky reflections survive in shade. The narrow highlight follows
    // the same light as the projected shadows, including on curved brass.
    float window=windowOn==1 ? windowReflection(r) : .26*smoothstep(-.15,.55,r.y);
    float rim=exp(-160.*width*pow(abs(r.y-.15),2.))*.49*sqrt(width);
    float metalLight=smoothstep(-.12,.86,r.y)*.36+.14;
    float micro=hash(gl_FragCoord.xy)-.5;
    if(finish.w>.001){
        vec2 q=u*vec2(5.,89.);
        q.y+=1.0*sin(q.x*1.08+q.y*.081)+.95*noise(q*.19);
        float grain=(noise(q)+noise(q*vec2(1.2,3.4))*.52+noise(q*vec2(.6,.18))*.8-1.16);
        dye.rgb*=1.+(grain*.205+.029*micro)*finish.w;
    }
    vec3 albedo=dye.rgb;
    vec3 bounce=mix(vec3(.76,.708,.665), vec3(1.03,1.05,1.09),sky)*skyFill;
    vec3 diffuse=albedo*(fill*bounce*(.90+.10*skyShadow)+power*tint*(.073+.64*nl)*(.15+.85*shadow));
    vec3 fresnel=mix(vec3(1.),albedo,.63*metallic);
    vec3 refl=fresnel*(specular*shadow*tint*power*(.06+.55*gloss*gloss+.48*metallic)+
        (.16+.5*metallic)*gloss*(rim+window+.7*viewEdge)*skyFill*(.66+.34*skyShadow));
    diffuse=mix(diffuse,albedo*((.43+metalLight)*skyFill+.46*nl*shadow*power*tint),metallic*.69);
    vec3 c=mix(diffuse+refl,albedo,tex.y)+albedo*finish.z;
    if(abs(tex.x+20.)<.1){
        c+=vec3(.33,.61,.69)*rays(pos)*(.94-.87*rough)*(.80-.46*nocturne);
    }else if(abs(tex.x+21.)<.1){
        c=seaTone(c,pos,v);
    }else if(abs(tex.x+22.)<.1){
        vec2 salt=vec2(pos.x+pos.z*.94,pos.y+pos.z*.26);
        float corrosion=noise(salt*7.)*.6+noise(salt*33.)*.3+noise(salt*126.)*.1;
        c*=.876+.202*corrosion;
        c=mix(c,c*vec3(.56,.49,.36),smoothstep(.674,.795,corrosion)*.68);
        c+=max(.0,noise(salt*193.)-.77)*.24;
    }else if(abs(tex.x+24.)<.1){
        c=galaxy(a,v,albedo)+.096*refl;
    }
    if(dye.a<.55&&tex.y<.8){
        c+=vec3(.12,.15,.17)*gloss*viewEdge;
    }
    if(tex.x>=6999.5 && tex.y<.995)c=mix(c,vec3(.925,.80,.64),smoothstep(.05,.95,nocturne)*.89);
    float shoulder=max(c.r,max(c.g,c.b));
    if(shoulder>.85 && tex.x<0.0){
        c*=(.85+.154*(1.-exp(-6.15*(shoulder-.85))))/shoulder;
    }
    c=mix(c,fogTint,smoothstep(falloff.x,falloff.y,length(eye-pos)));
    frag=vec4(c,dye.a);
}"""
 const val fullscreen="""#version 300 es
precision highp float;
out vec2 uv;
void main(){
    uv=vec2(float((gl_VertexID << 1) & 2),float(gl_VertexID & 2));
    gl_Position=vec4(uv*2.-1.,.99999,1.);
}"""
 const val gradient="""#version 300 es
precision highp float;
in vec2 uv;
uniform vec3 top,bottom;
out vec4 frag;
void main(){
   frag=vec4(mix(bottom,top,smoothstep(.06,.97,uv.y)),1.);
}"""
 const val tone="""#version 300 es
precision highp float;
in vec2 uv;
uniform sampler2D scene;
uniform highp sampler2D depthTex;
uniform float grain,focusPoint,lens,movement,exposure;
uniform int waterMirror;
uniform int edgeFilter;
uniform vec2 shore;
uniform vec2 pixel;
out vec4 frag;
float hash(vec2 p){
    vec3 a=fract(vec3(p.xyx)*vec3(.1031,.1030,.0973));a+=dot(a,a.yzx+33.33);
    return fract((a.x+a.y)*a.z);
}
float lum(vec3 v){return dot(v,vec3(.299,.587,.114));}
float ao(float z,vec2 address) {
    float d=texture(depthTex,address).r;
    float dz=(z-d)*.045/max(.0000001,(1.-d)*(1.-z));
    return smoothstep(.006,.048,dz)*(1.-smoothstep(.05,.42,dz));
}
uniform vec4 glassRect[9];
uniform float glassDp;
uniform vec2 glassGap;

float glassSdf(vec2 p, vec2 b, float r, out vec2 q) {
    q = abs(p) - (b - r);
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
}

vec3 glassTap(vec2 baseUv, vec2 dir, float rad, float lod) {
    vec2 o = dir * rad * pixel;
    vec2 t = vec2(-dir.y, dir.x) * rad * pixel;
    return textureLod(scene, baseUv + o, lod).rgb
         + textureLod(scene, baseUv - o, lod).rgb
         + textureLod(scene, baseUv + t, lod).rgb
         + textureLod(scene, baseUv - t, lod).rgb;
}

vec3 glassScene(vec3 col, vec3 wide) {
    // Most fragments are in unobstructed scenery and need no optical tests.
    if (gl_FragCoord.y > glassGap.x && gl_FragCoord.y < glassGap.y) return col;
    float gMask = 0.0, tMask = 0.0, rim = 0.0;
    vec2 fc = gl_FragCoord.xy, nrm = vec2(0.0);
    for (int i = 0; i < 9; i++) {
        vec4 r = glassRect[i];
        vec2 h = r.zw, p = fc - r.xy;
        if (any(greaterThanEqual(abs(p), h))) continue;
        // The wide rocker and vertical well have larger radii than the portrait keys.
        bool landscape = pixel.x < pixel.y;
        float radiusDp = (i < 5) ? (landscape ? 19.0 : 14.0) : (landscape ? 22.0 : 13.0);
        float rad = (i < 6) ? min(radiusDp * glassDp, min(h.x, h.y)) : min(h.x, h.y);
        vec2 q;
        float d = glassSdf(p, h, rad, q);
        if (d >= 0.0) continue;
        if (i < 6) {
            float m = smoothstep(0.0, 1.0, -d);
            gMask = max(gMask, m);
            float rm = 1.0 - smoothstep(0.0, max(min(rad, 6.0 * glassDp), 1.0), -d);
            rm *= rm * m;
            if (rm > rim) {
                vec2 g = (q.x > 0.0 && q.y > 0.0) ? q : (q.x > q.y ? vec2(1.0, 0.0) : vec2(0.0, 1.0));
                rim = rm;
                nrm = normalize(g) * sign(p);
            }
        } else {
            float f = smoothstep(0.0, max(rad, 1.0), -d);
            tMask = max(tMask, f * 0.85);
        }
    }
    float mask = max(gMask, tMask);
    if (mask <= 0.001) return col;
    vec2 refUv = uv - nrm * (rim * 2.6 * glassDp) * pixel;
    float sc = mix(0.78, 1.0, gMask) * (1.0 - 0.12 * rim);
    float r1 = 2.1 * glassDp * sc, r2 = 4.6 * glassDp * sc;
    float l0 = clamp(log2(max(r1, 1.0)) - 1.1, 0.5, 2.4);
    float l1 = clamp(log2(max(r1, 1.0)) - 0.4, 1.0, 3.2);
    float l2 = clamp(log2(max(r2, 1.0)) - 0.45, 1.8, 4.2);
    vec3 blur = textureLod(scene, refUv, l0).rgb * 0.20
              + glassTap(refUv, vec2(0.9239, 0.3827), r1, l1) * 0.10
              + glassTap(refUv, vec2(0.3827, 0.9239), r2, l2) * 0.075
              + wide * 0.10;
    vec3 s0 = textureLod(scene, uv, 0.0).rgb;
    vec3 gain = clamp((col + 0.18) / (s0 + 0.18), 0.65, 1.40);
    vec3 outCol = max((blur + 0.18) * gain - 0.18, 0.0);
    return mix(col, outCol, mask);
}

vec3 filtered(vec3 center){
    vec3 a=texture(scene,uv+vec2(pixel.x,pixel.y)*.68).rgb;
    vec3 b=texture(scene,uv+vec2(-pixel.x,pixel.y)*.68).rgb;
    vec3 c=texture(scene,uv+vec2(pixel.x,-pixel.y)*.68).rgb;
    vec3 d=texture(scene,uv-vec2(pixel.x,pixel.y)*.68).rgb;
    vec4 l=vec4(lum(a),lum(b),lum(c),lum(d));
    float delta=max(max(l.x,l.y),max(l.z,l.w))-min(min(l.x,l.y),min(l.z,l.w));
    vec3 col=center;
    if(delta>.07){
       vec2 dir=vec2(l.z+l.w-l.x-l.y,l.x+l.z-l.y-l.w);
       dir=clamp(dir/(min(abs(dir.x),abs(dir.y))+.08),-3.0,3.0)*pixel;
       vec3 avg=.5*(textureLod(scene,uv+.32*dir,0.).rgb+textureLod(scene,uv-.32*dir,0.).rgb);
       col=mix(center,avg,.46);
    }
    return col;
}
void main(){
    // The scene is rendered below screen size; sample its base level and let the filter upscale.
    vec3 col=textureLod(scene,uv,0.).rgb;
    if(edgeFilter!=0)col=filtered(col);
    float shade=0.;
    float z=texture(depthTex,uv).r;
    if(z<.9994){
        vec2 rot=vec2(.5,.8660254);
        vec2 v=vec2(.802,-.597);
        for(int i=0;i<6;i++){
            v=mat2(rot,vec2(-rot.y,rot.x))*v;
            shade+=ao(z,uv+pixel*v*(3.2+float(i)*2.2));
        }
    }
    col*=1.-shade*.042;
    vec3 wide=textureLod(scene,uv,4.4).rgb;
    float farBlur=clamp(1.-focusPoint*(1.-z*(1.-.045/180.))/.045,.0,1.);
    float bokeh=smoothstep(.20,.58,farBlur)*lens;
    if (bokeh>.03) {
        vec3 distant=textureLod(scene,uv,min(4.55,1.+3.33*bokeh)).rgb;
        col=mix(col,distant,min(.56,bokeh*1.1));
    }
    if(waterMirror!=0){
        float depthUnder=shore.x+(uv.x-.5)*shore.y-uv.y;
        if(depthUnder>0. && z>.99995) {
            float ripple=sin(uv.y*735.+cos(uv.x*41.0+uv.y*77.)*.92-movement*1.86);
            float fine=hash(vec2(floor(uv.y*892.),floor(uv.x*32.+movement*.5)))-.5;
            vec2 reflected=vec2(uv.x+.006*(ripple+fine),uv.y+depthUnder*2.12+.006*ripple+.018*fine);
            vec3 ghost=textureLod(scene,reflected,1.6+depthUnder*6.).rgb;
            col+=max(vec3(0.),ghost-vec3(.06))*exp(-6.5*depthUnder)*vec3(.36,.41,.50);
        }
        col+=max(vec3(0.),textureLod(scene,uv,5.).rgb-.31)*.16;
    }
    vec3 glow=max(vec3(0.),wide-.68);
    col+=.22*glow*glow+.10*(1.-col)*smoothstep(.48,.94,lum(wide))*wide;
    col*=1.-.127*smoothstep(.21,.68,distance(uv,vec2(.50,.55)));
    // Gentle auto exposure for low sun and moonlight. Whites stay white.
    col=col*exposure/(1.+(exposure-1.)*col);
    col=glassScene(col,wide);
    col+=(hash(gl_FragCoord.xy)-.5)*grain;
    frag=vec4(col,1.);
}"""
}
