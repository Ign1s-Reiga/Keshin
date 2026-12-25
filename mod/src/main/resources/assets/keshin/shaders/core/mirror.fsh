#version 330

#moj_import <minecraft:fog.glsl>
#moj_import <minecraft:dynamictransforms.glsl>

// 鏡の面（keshin:pipeline/mirror）。映り込みは不透明として貼る。描いた画面のアルファは空などで 0 のことがあるので使わず、切り抜きもしない
uniform sampler2D Sampler0;

in float sphericalVertexDistance;
in float cylindricalVertexDistance;
in vec4 vertexColor;
in vec2 texCoord0;

out vec4 fragColor;

void main() {
    vec4 color = vec4(texture(Sampler0, texCoord0).rgb, 1.0) * vec4(vertexColor.rgb, 1.0) * vec4(ColorModulator.rgb, 1.0);
    fragColor = apply_fog(color, sphericalVertexDistance, cylindricalVertexDistance, FogEnvironmentalStart, FogEnvironmentalEnd, FogRenderDistanceStart, FogRenderDistanceEnd, FogColor);
}
