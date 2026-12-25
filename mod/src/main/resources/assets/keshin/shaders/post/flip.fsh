#version 330

// VRChat 風カメラの左右反転（設計書「VRChat 風カメラ」）

uniform sampler2D InSampler;

in vec2 texCoord;

out vec4 fragColor;

void main() {
    fragColor = vec4(texture(InSampler, vec2(1.0 - texCoord.x, texCoord.y)).rgb, 1.0);
}
