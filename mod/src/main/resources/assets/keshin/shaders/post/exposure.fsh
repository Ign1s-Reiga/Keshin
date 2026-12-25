#version 330

// VRChat 風カメラの露出（設計書「VRChat 風カメラ」）。色を光の量に直して（2.2 乗）倍率を掛け、戻す。
// 倍率は post_effect の JSON で決まる値（exposure_m6〜exposure_p6 が 1/3 EV ずつ）

uniform sampler2D InSampler;

layout(std140) uniform ExposureConfig {
    float Multiplier;
};

in vec2 texCoord;

out vec4 fragColor;

void main() {
    vec4 color = texture(InSampler, texCoord);
    vec3 light = pow(color.rgb, vec3(2.2)) * Multiplier;
    fragColor = vec4(pow(min(light, vec3(1.0)), vec3(1.0 / 2.2)), 1.0);
}
