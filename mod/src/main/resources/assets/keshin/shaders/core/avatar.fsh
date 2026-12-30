#version 330

// アバターの画素（設計書「自前のシェーダー」）。マテリアルの値は KeshinMaterials の、マテリアルの番号の行にある（AvatarTextures.materials）。
//   0: 基本の色（線形 RGBA）
//   1: 影の色（線形 RGB）と影の強さ
//   2: 影の境目、ぼかし、境目の色の幅、描き方（0 バニラの光、1 lilToon の影、2 光らない）
//   3: 2 段目の影の色（線形 RGB）と強さ
//   4: 2 段目の影の境目、ぼかし
//   5: 影の境目の色（線形 RGB）
//   6: 発光の色（線形 RGB）と、影のテクスチャがあるか（1 ならある）
// 色は線形で計算し（テクスチャの色を 2.2 乗する）、最後に 1/2.2 乗で戻す。ダメージの赤・昼夜とブロックの明るさ・霧はバニラの core/entity と同じに掛ける。
// 影のテクスチャ（KeshinShade）があれば、影の色は「基本の色の係数 × 影の色 × 影のテクスチャ」（MToon の shadeMultiplyTexture）で、
// 元の色に掛ける比はそれを基本の色で割ったもの（1 まで）。発光（発光の色 × KeshinEmissive）は昼夜とブロックの明るさのあとに足す

#moj_import <minecraft:light.glsl>
#moj_import <minecraft:fog.glsl>
#moj_import <minecraft:dynamictransforms.glsl>

uniform sampler2D Sampler0;
uniform sampler2D KeshinMaterials;
uniform sampler2D KeshinShade;
uniform sampler2D KeshinEmissive;

in float sphericalVertexDistance;
in float cylindricalVertexDistance;
in vec4 lightMapColor;
in vec4 overlayColor;
in vec2 texCoord0;
in vec3 normal;
flat in int material;

out vec4 fragColor;

vec4 param(int slot) {
    return texelFetch(KeshinMaterials, ivec2(slot, material), 0);
}

// lilToon の lilTooningNoSaturateScale（_AAStrength は 1）。画面の 1 画素での v の変わり方 dv を分母に足して、境目をなめらかにする。
// range は境目の色の幅（_ShadowBorderRange）で、下の端だけを広げる
float tooning(float v, float dv, float border, float blur, float range) {
    float lo = clamp(border - blur * 0.5 - range, 0.0, 1.0);
    float hi = clamp(border + blur * 0.5, 0.0, 1.0);
    return clamp((v - lo) / max(clamp(hi - lo + dv, 0.0, 1.0), 0.0001), 0.0, 1.0);
}

// lilToon 2.4.1 の影（lil_common_frag.hlsl の lilGetShading。core の ToonShading と同じ式）。元の色に掛ける色（線形 RGB）。
// shadeColor は 1 段目の影の色（元の色に掛ける比）
vec3 toon(float v, float dv, vec3 shadeColor) {
    vec4 shade1 = param(1);
    vec4 border1 = param(2);
    vec4 shade2 = param(3);
    vec4 border2 = param(4);
    vec3 borderColor = param(5).rgb;
    float t1 = mix(1.0, tooning(v, dv, border1.x, border1.y, 0.0), shade1.a);
    float y = shade2.a - tooning(v, dv, border2.x, border2.y, 0.0) * shade2.a;
    float w = tooning(v, dv, border1.x, border1.y, border1.z);
    vec3 shade = min(mix(shadeColor, shade2.rgb, y), vec3(1.0));
    shade = mix(shade, vec3(1.0), w * borderColor);
    return mix(shade, vec3(1.0), t1);
}

void main() {
    // 光の当たり具合: バニラの生き物の 2 つの光のうち明るいほう。画面上の変わり方（fwidth）は、discard と分岐より前に求める（そのあとでは隣の画素が欠けて決まらない）
    vec3 n = normal * inversesqrt(max(dot(normal, normal), 1e-12));
    float v = clamp(max(dot(Light0_Direction, n), dot(Light1_Direction, n)) * 0.5 + 0.5, 0.0, 1.0);
    float dv = fwidth(v);

    vec4 tex = texture(Sampler0, texCoord0);
    // 影と発光のテクスチャも、discard と分岐より前に読む（画面上の変わり方でミップマップを選ぶため）
    vec3 shadeTex = texture(KeshinShade, texCoord0).rgb;
    vec3 emissiveTex = texture(KeshinEmissive, texCoord0).rgb;
#ifdef ALPHA_CUTOUT
    if (tex.a < ALPHA_CUTOUT) {
        discard;
    }
#endif

    vec4 base = param(0);
    vec4 extra = param(6);
    int mode = int(param(2).w + 0.5);
    vec3 texLin = pow(tex.rgb, vec3(2.2));
    vec3 lin = texLin * base.rgb;
    if (mode == 1) {
        vec3 shadeColor = param(1).rgb;
        if (extra.a > 0.5) {
            shadeColor = min(shadeColor * pow(shadeTex, vec3(2.2)) / max(texLin, vec3(0.0001)), vec3(1.0));
        }
        lin *= toon(v, dv, shadeColor);
    }
    vec4 color = vec4(pow(lin, vec3(1.0 / 2.2)), tex.a * base.a);
    if (mode == 0) {
        // バニラの生き物と同じ（裏から見た面は法線を裏返す。core/entity の PER_FACE_LIGHTING）
        vec3 face = gl_FrontFacing ? n : -n;
        color.rgb = minecraft_mix_light(Light0_Direction, Light1_Direction, face, vec4(color.rgb, 1.0)).rgb;
    }

    color *= ColorModulator;
    color.rgb = mix(overlayColor.rgb, color.rgb, overlayColor.a);
    color *= lightMapColor;
    vec3 emissive = extra.rgb * pow(emissiveTex, vec3(2.2));
    if (emissive.r + emissive.g + emissive.b > 0.0) {
        color.rgb = pow(pow(max(color.rgb, vec3(0.0)), vec3(2.2)) + emissive, vec3(1.0 / 2.2));
    }
    fragColor = apply_fog(color, sphericalVertexDistance, cylindricalVertexDistance, FogEnvironmentalStart, FogEnvironmentalEnd, FogRenderDistanceStart, FogRenderDistanceEnd, FogColor);
}
