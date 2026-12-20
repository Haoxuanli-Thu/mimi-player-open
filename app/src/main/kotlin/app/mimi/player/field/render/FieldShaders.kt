package app.mimi.player.field.render

// GLSL ES 3.00 from the 2.7.1 press-field.js.
internal object FieldShaders {
    private const val COMMON = """#version 300 es
precision highp float;
uniform mat4 uVP;
uniform vec3 uEye;
uniform float uTime;
uniform vec3 uSel;          // selected sleeve centre (x, y, z)
uniform float uThemeStart;  // seconds; theme wave origin is uSel
uniform vec3 uBgA, uBgB, uPaperA, uPaperB, uInkA, uInkB, uInsetA, uInsetB;
uniform float uDarkA, uDarkB;
uniform float uFogNear, uFogFar;
float themeAt(vec3 w) {
  float d = length((w.xz - uSel.xz) * vec2(.55, 1.0));
  return smoothstep(0.0, 1.0, clamp((uTime - uThemeStart - d * .055) / .5, 0.0, 1.0));
}
vec3 fogged(vec3 c, vec3 w, float t) {
  float dist = length(w - uEye);
  float f = smoothstep(uFogNear, uFogFar, dist);
  return mix(c, mix(uBgA, uBgB, t), f * f * (3.0 - 2.0 * f));
}
"""

    const val CASE_VS = """$COMMON
layout(location=0) in vec3 aPos;
layout(location=1) in vec3 aNormal;
layout(location=2) in vec2 aUv;
layout(location=3) in float aFace;
layout(location=4) in vec4 iA;   // x, z, lift, tilt
layout(location=5) in vec4 iB;   // grow, coverLayer, labelSlot, labelAlpha
layout(location=6) in vec4 iC;   // tint rgb, focus
layout(location=7) in vec4 iD;   // filler (0 = real, else the blank sleeve height), glow (filler: sink), thumbnail, spine light or filler seed
layout(location=9) in float iTitleWidth;
flat out float vTitleWidth;
out vec3 vWorld; out vec3 vNormal; out vec2 vUv; flat out float vFace; flat out vec4 vB; out vec4 vC; out vec4 vD; out float vLocalY; out float vLift;
const float W = 1.000, H = 1.000, D = 0.150;
void main() {
  float grow = max(iB.x, .001);
  float h = H * (iD.x > .05 ? iD.x : 1.0);
  vec3 p = aPos * vec3(W, h * grow, D);
  float a = iA.w;
  float pivot = a >= 0.0 ? D * .5 : -D * .5;
  float c = cos(a), s = sin(a);
  p.z -= pivot;
  p = vec3(p.x, p.y * c - p.z * s, p.y * s + p.z * c);
  p.z += pivot;
  vec3 n = vec3(aNormal.x, aNormal.y * c - aNormal.z * s, aNormal.y * s + aNormal.z * c);
  vec3 w = p + vec3(iA.x, iA.z, iA.y);
  vTitleWidth = iTitleWidth;
  vWorld = w; vNormal = n; vUv = aUv; vFace = aFace; vB = iB; vC = iC; vD = iD; vLocalY = aPos.y; vLift = iA.z;
  gl_Position = uVP * vec4(w, 1.0);
}"""

    const val CASE_FS = """$COMMON
uniform highp sampler2DArray uCovers;
uniform highp sampler2DArray uThumbs;
uniform sampler2D uAtlas, uFinish;
uniform vec2 uSlotGrid;
in vec3 vWorld; in vec3 vNormal; in vec2 vUv; flat in float vFace; flat in vec4 vB; in vec4 vC; in vec4 vD; in float vLocalY; in float vLift;
flat in float vTitleWidth;
out vec4 outColor;
float hash(vec2 p) { return fract(sin(dot(p, vec2(41.3, 289.1))) * 43758.5); }
float lettering(vec2 local) {
  float slot = floor(vB.z + .5);
  vec2 cell = vec2(mod(slot, uSlotGrid.x), floor(slot / uSlotGrid.x));
  vec2 rim = min(local, 1.0 - local) / vec2(.006, .05);
  vec2 uv = (cell + clamp(local, 0.0, 1.0)) / uSlotGrid;
  return texture(uAtlas, uv).r * vB.w * clamp(min(rim.x, rim.y), 0.0, 1.0);
}
vec4 finishAt(vec2 origin, float size) {
  vec2 pixel = origin + .5 + vUv * (size - 1.0);
  return texture(uFinish, pixel / vec2(1024.0, 512.0));
}
void main() {
  float t = themeAt(vWorld);
  float dark = mix(uDarkA, uDarkB, t);
  int face = int(vFace);
  if (face == ${ShelfJewel.GLASS}) {
    // Premultiplied smoke, highlights, clips and scratches, exactly as on the moving lid.
    vec4 lid = finishAt(vec2(0.0), 512.0);
    lid.rgb = max(vec3(0.0), lid.rgb - dark * (1.0 - lid.a) * vec3(.040,.041,.038));
    outColor = vec4(fogged(lid.rgb / max(.001, lid.a), vWorld, t) * lid.a, lid.a) * .985;
    return;
  }
  vec3 paper = mix(uPaperA, uPaperB, t), ink = mix(uInkA, uInkB, t), inset = mix(uInsetA, uInsetB, t);
  vec3 tint = vC.rgb;
  float filler = vD.x;
  vec3 sleeve = mix(paper, inset, .18 + dark * .1);
  vec3 col;
  if (filler > .05) {
    col = mix(mix(sleeve, inset, .55 + .3 * hash(vec2(vD.w, 3.0))), ink, .05 * (1.0 - dark));
    if (face == ${ShelfJewel.LABEL}) col = mix(col, paper, .55);
    col = mix(col, mix(mix(uBgA, uBgB, t), inset, .32), vD.y * .85);
  } else if (face == ${ShelfJewel.COVER}) {
    float layer = vB.y, thumb = floor(vD.z + .5);
    if (layer >= 0.0) {
      col = texture(uCovers, vec3(vUv, layer)).rgb;
    } else if (thumb >= 0.0) {
      col = texture(uThumbs, vec3(vUv, thumb)).rgb;
    } else {
      float r = length(vUv - vec2(.5, .58));
      col = mix(tint, tint * .62, smoothstep(.05, .7, vUv.y));
      col = mix(col, paper, .82 * (1.0 - smoothstep(.0, .012, abs(fract(r * 9.0) - .5) - .38)) * step(r, .44));
    }
    col *= .60 + .40 * smoothstep(.0, .020, vUv.x);
    col += vec3(.13,.12,.11) * (1.0 - smoothstep(.0, .020, abs(vUv.x - .020)));
  } else if (face == ${ShelfJewel.LABEL}) {
    col = vec3(.922,.882,.812);
    float stripe = .035 + .045 * clamp(vD.w, 0.0, 1.0);
    col = mix(col, tint, 1.0 - step(stripe, vUv.x));
    if (vB.z >= 0.0) {
      col = mix(col, vec3(.14,.12,.10), lettering(vec2((vUv.x - .05) / .93, vUv.y)));
    }
    col *= .74 + .26 * smoothstep(.02,.08,vUv.y);
  } else if (face == ${ShelfJewel.TRAY}) {
    col = finishAt(vec2(512.0, 0.0), 384.0).rgb;
    if (vB.z >= 0.0 && vUv.x < .060) {
      vec2 p = vec2((.5 - vUv.y) * 1.06 + vTitleWidth * .5, (vUv.x - .038) * 17.9 + .5);
      float a = lettering(p + vec2(.11328,0.0)) * step(0.0,p.x) * step(p.x,vTitleWidth);
      col = mix(col, vec3(.15,.13,.15), a);
    }
  } else if (face == ${ShelfJewel.BACK}) {
    col = sleeve * .96;
  } else {
    col = finishAt(vec2(512.0 + (vFace - ${ShelfJewel.EDGE}.0) * 64.0,448.0),
                   face == ${ShelfJewel.PAGES} ? 32.0 : 64.0).rgb;
  }
  // Finishes include their own studio illumination. Keep the low contact falloff
  // on the room floor, fading it out as the box comes up to meet the hand.
  float sky = max(dot(vNormal, normalize(vec3(-.45,.9,.55))), 0.0);
  float ao = mix(.70, 1.0, smoothstep(.0, .75, vLocalY));
  float light = mix(ao * (.87 + .13 * sky), 1.0, clamp(vLift * 2.4, 0.0, 1.0));
  if (filler < .05) {
    light = mix(light, 1.0, .65 + .35 * vC.a);
    col += tint * vD.y * .025;
  }
  outColor = vec4(fogged(col * light, vWorld, t), 1.0);
}"""

    const val FLOOR_VS = """$COMMON
layout(location=0) in vec2 aPos;
out vec3 vWorld;
void main() { vWorld = vec3(aPos.x, 0.0, aPos.y); gl_Position = uVP * vec4(vWorld, 1.0); }"""

    const val FLOOR_FS = """$COMMON
in vec3 vWorld; out vec4 outColor;
void main() {
  float t = themeAt(vWorld);
  float dark = mix(uDarkA, uDarkB, t);
  vec3 bg = mix(uBgA, uBgB, t), inset = mix(uInsetA, uInsetB, t);
  vec3 col = mix(bg, inset, .32);
  float pool = exp(-dot(vWorld.xz - uSel.xz, vWorld.xz - uSel.xz) / mix(5.0, 2.6, dark));
  col *= 1.0 + pool * mix(.05, .32, dark);
  // Fine pressing grain lines across the floor.
  float g = abs(fract(vWorld.z * 3.7037) - .5);
  col *= 1.0 - .025 * (1.0 - smoothstep(.0, .04, g)) * (1.0 - dark * .4);
  outColor = vec4(fogged(col, vWorld, t), 1.0);
}"""

    const val SHADOW_VS = """$COMMON
layout(location=0) in vec2 aPos;          // -0.5..0.5 quad
layout(location=4) in vec4 iA;            // x, z, lift, tilt
layout(location=5) in vec4 iB;            // grow
out vec2 vQ; out float vStrength; out vec3 vWorld;
void main() {
  float lift = iA.z, tilt = iA.w;
  vec2 size = vec2(1.000 + .22 + lift * .5, 0.150 + .2 + abs(tilt) * .9 + lift * .5);
  vec2 off = vec2(.16 + lift * .4, -.06 - lift * .3 + tilt * .4);
  vec3 w = vec3(iA.x + off.x + aPos.x * size.x, .002, iA.y + off.y + aPos.y * size.y);
  vQ = aPos * 2.0; vStrength = iB.x / (1.0 + lift * 2.2); vWorld = w;
  gl_Position = uVP * vec4(w, 1.0);
}"""

    const val SHADOW_FS = """$COMMON
in vec2 vQ; in float vStrength; in vec3 vWorld; out vec4 outColor;
void main() {
  vec2 q = abs(vQ);
  float a = (1.0 - smoothstep(.55, 1.0, q.x)) * (1.0 - smoothstep(.35, 1.0, q.y));
  float t = themeAt(vWorld);
  float dark = mix(uDarkA, uDarkB, t);
  float fog = 1.0 - smoothstep(uFogNear, uFogFar, length(vWorld - uEye));
  outColor = vec4(0.0, 0.0, 0.0, a * vStrength * mix(.22, .5, dark) * fog);
}"""

    const val TYPE_VS = """$COMMON
layout(location=0) in vec3 aCorner;
layout(location=4) in vec4 iP;            // lane x, slot, alpha, lines
layout(location=5) in vec4 iQ;            // tint rgb, focus
out vec2 vUv; out vec3 vWorld; flat out vec4 vP; flat out vec4 vQ;
const float TW = 1.3000, TH = 0.4469, ZF = 0.170;
void main() {
  vec2 c = aCorner.xy + .5;
  vec3 w = vec3(iP.x - .5 + c.x * TW, .002, ZF + (1.0 - c.y) * TH);
  vUv = vec2(c.x, 1.0 - c.y); vWorld = w; vP = iP; vQ = iQ;
  gl_Position = uVP * vec4(w, 1.0);
}"""

    const val TYPE_FS = """$COMMON
uniform sampler2D uTitles; uniform vec2 uSlotGrid; uniform float uDpr;
in vec2 vUv; in vec3 vWorld; flat in vec4 vP; flat in vec4 vQ;
out vec4 outColor;
float M(vec2 uv) {
  if (uv.x < 0.0 || uv.y < 0.0 || uv.x > 1.0 || uv.y > 1.0) return 0.0;
  vec2 cell = vec2(mod(vP.y, uSlotGrid.x), floor(vP.y / uSlotGrid.x));
  // The ink keeps a 10px margin inside its slot; the outermost texels are dropped so neighbouring slots can never bleed in
  // through the coarse mip levels.
  vec2 rim = min(uv, 1.0 - uv) / vec2(.011, .026);
  return texture(uTitles, (cell + uv) / uSlotGrid).r * clamp(min(rim.x, rim.y), 0.0, 1.0);
}
void main() {
  float t = themeAt(vWorld);
  float dark = mix(uDarkA, uDarkB, t);
  float fog = 1.0 - smoothstep(uFogNear, uFogFar, length(vWorld - uEye));
  vec3 ink = mix(uInkA, uInkB, t);
  float focus = vQ.a, A = vP.z * fog;
  vec2 Ld = normalize(vec2(-.45, .55));
  vec2 fw = max(fwidth(vUv), vec2(1.0 / 1024.0, 1.0 / 352.0));
  vec2 off = Ld * fw * max(uDpr * 1.05, 1.8);   // the relief keeps the same width in css px at any density
  float c = M(vUv), toward = M(vUv + off), away = M(vUv - off);
  float sh = clamp(c - toward, 0.0, 1.0), hi = clamp(c - away, 0.0, 1.0);
  float inkA = c * focus * .9;
  float recess = c * (1.0 - focus) * mix(.09, .24, dark);
  float shA = sh * mix(.58, .72, dark);
  float hiA = hi * mix(.95, .22, dark) * (1.0 - focus * .5);
  vec3 hiC = mix(vec3(1.0), vec3(.95, .9, .82), dark);
  outColor = vec4(hiC * hiA + ink * inkA, clamp(shA + hiA + inkA + recess, 0.0, 1.0)) * A;
}"""

    const val GLYPH_VS = """$COMMON
layout(location=0) in vec3 aCorner;
layout(location=4) in vec4 iG0;   // centre xyz, alpha
layout(location=5) in vec4 iG1;   // half w, half h, slot, selected
layout(location=6) in vec4 iG2;   // u0, u1, defocus, unused
out vec2 vUv; out vec3 vWorld; flat out vec4 vG0; flat out vec4 vG1; flat out vec4 vG2;
void main() {
  vec2 c = aCorner.xy;
  vec3 w = iG0.xyz + vec3(c.x * 2.0 * iG1.x, 0.0, -c.y * 2.0 * iG1.y);
  vUv = vec2(c.x + .5, .5 - c.y);
  vWorld = w; vG0 = iG0; vG1 = iG1; vG2 = iG2;
  gl_Position = uVP * vec4(w, 1.0);
}"""

    const val GLYPH_FS = """$COMMON
uniform sampler2D uGlyphs; uniform float uSlots; uniform vec3 uSecA, uSecB;
in vec2 vUv; in vec3 vWorld; flat in vec4 vG0; flat in vec4 vG1; flat in vec4 vG2;
out vec4 outColor;
void main() {
  float t = themeAt(vWorld);
  vec3 ink = mix(uInkA, uInkB, t), sec = mix(uSecA, uSecB, t);
  float sd = texture(uGlyphs, vec2(mix(vG2.x, vG2.y, vUv.x), (vG1.z + vUv.y) / uSlots), -.5).r;   // mip-mapped, biased towards the sharper level
  float defocus = vG2.z;
  float aa = max(length(vec2(dFdx(sd), dFdy(sd))), .0015), soft = aa * .62 + defocus * .17;   // one pixel of edge, exactly
  float c = smoothstep(.5 - soft, .5 + soft * .6, sd);
  float fog = 1.0 - smoothstep(uFogNear, uFogFar * 1.2, length(vWorld - uEye));
  outColor = vec4(mix(sec, ink, vG1.w), c * mix(1.0, .42, defocus) * mix(.86, 1.0, vG1.w) * vG0.w * fog);
}"""
}
