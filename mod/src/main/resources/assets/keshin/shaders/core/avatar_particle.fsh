#version 330

#moj_import <minecraft:fog.glsl>
#moj_import <minecraft:dynamictransforms.glsl>

// アバターのパーティクル（keshin:pipeline/avatar_particle_alpha・avatar_particle_additive）。頂点はバニラのパーティクル（core/particle）と同じ。
// Unity のパーティクルのシェーダーと同じく 画像 × 色 で、透明度で切り抜かない。
// 色（粒の色 × マテリアルの色）は 1 を超えてもよいよう、半分にして頂点の色に入れてあり、ここで 2 倍に戻す
uniform sampler2D Sampler0;

in float sphericalVertexDistance;
in float cylindricalVertexDistance;
in vec2 texCoord0;
in vec4 vertexColor;

out vec4 fragColor;

void main() {
    vec4 color = texture(Sampler0, texCoord0) * vertexColor * 2.0 * ColorModulator;
#ifdef ADDITIVE
    // 足す描き方は、霧の中で霧の色ではなく黒（何も足さない）へ近づける
    fragColor = apply_fog(color, sphericalVertexDistance, cylindricalVertexDistance, FogEnvironmentalStart, FogEnvironmentalEnd, FogRenderDistanceStart, FogRenderDistanceEnd, vec4(0.0, 0.0, 0.0, 1.0));
#else
    fragColor = apply_fog(color, sphericalVertexDistance, cylindricalVertexDistance, FogEnvironmentalStart, FogEnvironmentalEnd, FogRenderDistanceStart, FogRenderDistanceEnd, FogColor);
#endif
}
