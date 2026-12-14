#version 330

// アバターの頂点（設計書「自前のシェーダー」）。バニラの core/entity と同じ入力で、頂点の色にはマテリアルの番号が入っている（R と G で 0〜65535）。
// 影は画素ごとに avatar.fsh で計算するので、法線をそのまま渡す（法線は光の向き Light0_Direction・Light1_Direction と同じ空間）

#moj_import <minecraft:fog.glsl>
#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>
#moj_import <minecraft:sample_lightmap.glsl>

in vec3 Position;
in vec4 Color;
in vec2 UV0;
in ivec2 UV1;
in ivec2 UV2;
in vec3 Normal;

uniform sampler2D Sampler1;
uniform sampler2D Sampler2;

out float sphericalVertexDistance;
out float cylindricalVertexDistance;
out vec4 lightMapColor;
out vec4 overlayColor;
out vec2 texCoord0;
out vec3 normal;
flat out int material;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);

    sphericalVertexDistance = fog_spherical_distance(Position);
    cylindricalVertexDistance = fog_cylindrical_distance(Position);
    lightMapColor = sample_lightmap(Sampler2, UV2);
    overlayColor = texelFetch(Sampler1, UV1, 0);
    texCoord0 = UV0;
    normal = Normal;
    ivec4 c = ivec4(round(Color * 255.0));
    material = c.r + c.g * 256;
}
