package app.mimi.player.field.scenes

/** Material passes specific to the submerged room, coastal daylight, and the suspended pearl. */
internal const val ATMOSPHERE="""
uniform float time;
uniform float nocturne;
uniform mat4 camera;
float fbm(vec2 p){
    float s=0.,a=.54;
    const mat2 R=mat2(1.72,1.12,-1.12,1.72);
    for(int i=0;i<6;i++){
        s+=a*noise(p);
        a*=.49;p=R*p+vec2(14.77,37.14);
    }
    return s;
}
vec4 cumulus(vec2 st){
    vec2 p=vec2((st.x-.5)*148.,(1.-st.y)*72.);
    vec2 d=p+vec2(-time*.032,0.);
    float left=exp(-.5*pow(abs((d.x+21.)/10.2),2.));
    float right=exp(-.5*pow(abs((d.x-28.)/9.),2.));
    float veil=fbm(d*vec2(.095,.11))-.49;
    float thick=fbm(d*.32+veil*1.75);
    float height=11.0+left*23.3+right*11.+14.*veil;
    float b=height-d.y+9.*(thick-.52);
    float alpha=smoothstep(-.7,.56,b)*smoothstep(4.7,11.5,d.y+3.*veil);
    float wisps=fbm(d*vec2(.042,.44)+.9*veil);
    alpha=max(alpha,.53*smoothstep(.67,.815,wisps)*smoothstep(11.,20.,d.y));
    float sun=clamp(.33+.7*thick+.26*veil-.25*(1.-smoothstep(.0,7.,b)),0.,1.);
    float shadow=smoothstep(.0,11.,b)*(.45+1.6*max(.0,.62-thick));
    vec3 under=mix(vec3(.52,.735,.92),vec3(.055,.102,.23),nocturne);
    vec3 milk=mix(vec3(.984,.988,.964),vec3(.124,.21,.36),nocturne);
    vec3 pearl=mix(vec3(1.,.978,.898),vec3(.22,.321,.54),nocturne);
    vec3 col=mix(under,milk,clamp(sun-.78*shadow,0.,1.));
    col=mix(col,pearl,.84*(1.-smoothstep(.0,4.9,b))+.15*sun);
    col+=vec3(.04,.031,.019)*smoothstep(.57,.77,thick);
    return vec4(col,alpha);
}
float rays(vec3 world){
    vec2 q=vec2(world.x+.48*world.y,world.z-.68*world.y)*3.02;
    q+=.31*vec2(noise(q*.84+time*.39),noise(q*.63-time*.65));
    vec2 w=q+.57*vec2(sin(1.79*q.y+.4*time),cos(1.63*q.x+.64*time));
    vec2 r=mat2(.86,.501,-.501,.86)*w;
    float m=sin(2.1*r.x+1.11*sin(r.y+.5*time)+.32*time)
           +cos(1.96*r.y+.66*sin(r.x+time*.31)-time*.58);
    float thin=pow(clamp(1.-abs(m)*2.3,.0,1.),2.);
    float broad=pow(1./(1.+3.5*abs(m)),2.);
    return thin*.42+broad*.58;
}
vec3 seaTone(vec3 color, vec3 world,vec3 toEye) {
    vec2 q=world.xz*vec2(1.3,6.0);
    vec2 wind=vec2(.245,-.282)*time;
    float ripple=noise(q*.525+wind);
    float crests=noise(q*1.25-wind+vec2(.0,ripple*3.5));
    float tiny=noise(q*3.20+wind*2.);
    float angle=1.-clamp(abs(toEye.y)*2.2,0.,1.);
    float sparkle=smoothstep(.746,.915,crests*.53+tiny*.24+ripple*.23);
    vec3 blue=mix(vec3(.043,.64,.73),vec3(.025,.19,.27),nocturne);
    vec3 cyan=mix(vec3(.55,1.,.962),vec3(.43,.77,.97),nocturne);
    color=mix(color,blue,.135+.27*ripple);
    color*=.83+.245*crests+.078*tiny;
    color+=cyan*(pow(max(.0,crests-.28),3.)*.425+sparkle*.67+.045*angle);
    return color;
}
vec3 galaxy(vec3 n, vec3 gaze, vec3 pigment){
    vec2 p=(mat3(camera)*n).xy;
    float edge=1.-clamp(dot(n,gaze),0.,1.);
    vec2 z=p-vec2(.08,-.25);
    z=mat2(.82,-.57,.57,.82)*z;
    z.y*=1.98;
    float radius=length(z);
    float angle=atan(z.y,z.x)+.042*time;
    float nebula=fbm(p*4.75+vec2(time*.015,.0));
    float spiral=cos(angle*2.+9.9*sqrt(radius)+1.55*nebula);
    float band=pow(max(0.,spiral),7.)*smoothstep(.25,.58,radius)*(1.-smoothstep(.96,1.92,radius));
    float dust=pow(noise(z*88.),5.);
    float hush=smoothstep(.19,.69,length(p-vec2(.0,.28)));
    vec3 darkness=pigment*.375+vec3(.016,.006,.053);
    vec3 c=darkness+vec3(.161,.126,.228)*nebula*nebula;
    c+=hush*(vec3(.255,.188,.334)*band*(.32+nebula)+vec3(.52,.44,.39)*dust*band);
    vec2 cell=p*23.;
    vec2 id=floor(cell);
    float size=hash(id+31.14);
    vec2 u=fract(cell)-.5+.45*vec2(hash(id+2.15)-.5,hash(id-5.5)-.5);
    float star=(1.-smoothstep(.015,.092,length(u)))*smoothstep(.831,1.,size);
    c+=vec3(.9,.905,1.)*star*(.57+.42*sin(1.64*time+id.y))*(.27+.73*hush);
    c+=vec3(.19,.145,.246)*pow(edge,1.55)+vec3(.38,.32,.24)*pow(edge,7.5);
    float pin=length((p-vec2(-.42,.64))*vec2(.75,2.4));
    c+=vec3(.35,.31,.36)*exp(-pin*10.);
    return c;
}
"""
