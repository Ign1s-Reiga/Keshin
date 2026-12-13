#version 330

// 画面の縁のギザギザを後処理でなめらかにする（設計書「アンチエイリアス」）。FXAA 3.11 の考え方で書いたもの。
// 1. 上下左右との明るさの差が小さい画素はそのまま返す
// 2. 縁が横向きか縦向きかを、斜めも含めた明るさの変わり方で決め、縁のどちら側へずらすかを決める
// 3. 縁に沿って両側へ縁の終わりまで探し、近いほうの端からの距離で、縁をまたいで読む位置を決める
// 4. 1 画素より細いもの（細い線や点）は、周りの平均との差に合わせて混ぜる
// 入力は線形補間で読む（読む位置を画素の間にずらすと、隣の画素と混ざる）

uniform sampler2D InSampler;

layout(std140) uniform SamplerInfo {
    vec2 OutSize;
    vec2 InSize;
};

in vec2 texCoord;

out vec4 fragColor;

// 縁とみなす明るさの差（周りでいちばん明るいところに対する割合）。FXAA 3.11 の既定
const float EDGE_THRESHOLD = 0.166;
// 暗いところで、これより小さい差は縁とみなさない
const float EDGE_THRESHOLD_MIN = 0.0833;
// 1 画素より細いものを混ぜる強さ（0 で混ぜない）
const float SUBPIXEL = 0.75;
// 縁の終わりを探すときの歩幅（画素）。近くは 1 画素ずつ、遠くは大きく
const int STEPS = 12;
const float STEP_SIZES[12] = float[](1.0, 1.0, 1.0, 1.0, 1.0, 1.5, 2.0, 2.0, 2.0, 2.0, 4.0, 8.0);

float luma(vec3 c) {
    return dot(c, vec3(0.299, 0.587, 0.114));
}

float lumaAt(vec2 uv) {
    return luma(texture(InSampler, uv).rgb);
}

void main() {
    vec2 texel = 1.0 / InSize;
    vec4 center = texture(InSampler, texCoord);
    float lumaM = luma(center.rgb);
    float lumaN = lumaAt(texCoord + vec2(0.0, texel.y));
    float lumaS = lumaAt(texCoord - vec2(0.0, texel.y));
    float lumaE = lumaAt(texCoord + vec2(texel.x, 0.0));
    float lumaW = lumaAt(texCoord - vec2(texel.x, 0.0));
    float lumaMax = max(lumaM, max(max(lumaN, lumaS), max(lumaE, lumaW)));
    float lumaMin = min(lumaM, min(min(lumaN, lumaS), min(lumaE, lumaW)));
    float range = lumaMax - lumaMin;
    if (range < max(EDGE_THRESHOLD_MIN, lumaMax * EDGE_THRESHOLD)) {
        fragColor = center;
        return;
    }

    float lumaNE = lumaAt(texCoord + vec2(texel.x, texel.y));
    float lumaNW = lumaAt(texCoord + vec2(-texel.x, texel.y));
    float lumaSE = lumaAt(texCoord + vec2(texel.x, -texel.y));
    float lumaSW = lumaAt(texCoord + vec2(-texel.x, -texel.y));

    // 横向きの縁なら、上下の向きに明るさが大きく変わる
    float edgeH = abs(lumaN + lumaS - 2.0 * lumaM) * 2.0 + abs(lumaNW + lumaSW - 2.0 * lumaW) + abs(lumaNE + lumaSE - 2.0 * lumaE);
    float edgeV = abs(lumaE + lumaW - 2.0 * lumaM) * 2.0 + abs(lumaNW + lumaNE - 2.0 * lumaN) + abs(lumaSW + lumaSE - 2.0 * lumaS);
    bool horizontal = edgeH >= edgeV;

    // 縁のどちら側か: 明るさの差が大きいほう
    float luma1 = horizontal ? lumaS : lumaW;
    float luma2 = horizontal ? lumaN : lumaE;
    float gradient1 = luma1 - lumaM;
    float gradient2 = luma2 - lumaM;
    bool steepest1 = abs(gradient1) >= abs(gradient2);
    float gradientScaled = 0.25 * max(abs(gradient1), abs(gradient2));
    float stepLength = horizontal ? texel.y : texel.x;
    float lumaLocalAverage;
    if (steepest1) {
        stepLength = -stepLength;
        lumaLocalAverage = 0.5 * (luma1 + lumaM);
    } else {
        lumaLocalAverage = 0.5 * (luma2 + lumaM);
    }

    // 縁の上（画素の境目）に立って、縁に沿って両側へ探す
    vec2 edgeUv = texCoord;
    if (horizontal) {
        edgeUv.y += stepLength * 0.5;
    } else {
        edgeUv.x += stepLength * 0.5;
    }
    vec2 along = horizontal ? vec2(texel.x, 0.0) : vec2(0.0, texel.y);
    vec2 uv1 = edgeUv - along;
    vec2 uv2 = edgeUv + along;
    float lumaEnd1 = lumaAt(uv1) - lumaLocalAverage;
    float lumaEnd2 = lumaAt(uv2) - lumaLocalAverage;
    bool reached1 = abs(lumaEnd1) >= gradientScaled;
    bool reached2 = abs(lumaEnd2) >= gradientScaled;
    for (int i = 1; i < STEPS && !(reached1 && reached2); i++) {
        if (!reached1) {
            uv1 -= along * STEP_SIZES[i];
            lumaEnd1 = lumaAt(uv1) - lumaLocalAverage;
            reached1 = abs(lumaEnd1) >= gradientScaled;
        }
        if (!reached2) {
            uv2 += along * STEP_SIZES[i];
            lumaEnd2 = lumaAt(uv2) - lumaLocalAverage;
            reached2 = abs(lumaEnd2) >= gradientScaled;
        }
    }

    // 近いほうの端からの距離で、縁をまたいでずらす量を決める（端で 0.5、縁の真ん中で 0）
    float distance1 = horizontal ? texCoord.x - uv1.x : texCoord.y - uv1.y;
    float distance2 = horizontal ? uv2.x - texCoord.x : uv2.y - texCoord.y;
    bool nearer1 = distance1 < distance2;
    float edgeLength = distance1 + distance2;
    float pixelOffset = 0.5 - min(distance1, distance2) / edgeLength;
    // 近い端の明るさの変わり方が、この画素の側と合うときだけずらす
    bool centerDarker = lumaM < lumaLocalAverage;
    bool matches = ((nearer1 ? lumaEnd1 : lumaEnd2) < 0.0) != centerDarker;
    float offset = matches ? pixelOffset : 0.0;

    // 1 画素より細いもの: 周り 8 画素の平均との差が大きいほど混ぜる
    float lumaAverage = (2.0 * (lumaN + lumaS + lumaE + lumaW) + lumaNE + lumaNW + lumaSE + lumaSW) / 12.0;
    float subpixel = clamp(abs(lumaAverage - lumaM) / range, 0.0, 1.0);
    subpixel = (3.0 - 2.0 * subpixel) * subpixel * subpixel;
    offset = max(offset, subpixel * subpixel * SUBPIXEL);

    vec2 uv = texCoord;
    if (horizontal) {
        uv.y += offset * stepLength;
    } else {
        uv.x += offset * stepLength;
    }
    fragColor = vec4(texture(InSampler, uv).rgb, center.a);
}
