package net.reiga7953.keshin.shader

import net.reiga7953.keshin.model.DefaultTexture
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Unity の GLSL の書き換え（手書きの、Unity が書く形をまねた GLSL で確かめる） */
class UnityGlslRewriterTest {
    private val values = mapOf(
        "_MainTex_ST" to floatArrayOf(2f, 1f, 0.5f, 0f),
        "_OutlineWidth" to floatArrayOf(0.25f),
        "_Color" to floatArrayOf(1f, 0.5f, 0.25f, 1f),
        "_UseRim" to floatArrayOf(1f),
        "_Count" to floatArrayOf(-2.6f),
    )
    private val textures = mapOf(
        "_OutlineWidthMask" to BoundTexture(srgb = false, levels = 1),
        "_MainTex" to BoundTexture(srgb = true, levels = 9),
        "_BumpMap" to BoundTexture(srgb = false, levels = 9),
    )
    private val defaults = mapOf(
        "_OutlineWidthMask" to DefaultTexture.WHITE,
        "_MainTex" to DefaultTexture.WHITE,
        "_BumpMap" to DefaultTexture.BUMP,
        "_RimMask" to DefaultTexture.GRAY,
    )

    private fun input(source: String = PASS, flipFacing: Boolean = false) = RewriteInput(UnityPass(source), values, textures, defaults, flipFacing)

    private fun rewrite(source: String = PASS, flipFacing: Boolean = false, premultiplied: Boolean = false) =
        UnityGlslRewriter(MinecraftShaderTarget(premultiplied)).rewrite(input(source, flipFacing))

    @Test
    fun splitsStages() {
        val pass = UnityPass(PASS.replace("\n", "\r\n"))
        assertTrue(pass.vertex.trimStart().startsWith("#version 330"))
        assertFalse(pass.vertex.contains("#ifdef FRAGMENT"))
        assertTrue(pass.fragment.contains("SV_Target0"))
        assertFalse(pass.fragment.trimEnd().endsWith("#endif"))
    }

    @Test
    fun rewritesVertexStage() {
        val v = rewrite().vertex
        assertTrue(v.startsWith("#version 330\n#moj_import <minecraft:globals.glsl>\n"))
        assertFalse(v.contains("#extension"))
        assertContains(v, "in vec4 KeshinTangent;\n")
        assertContains(v, "const vec4 hlslcc_mtx4x4unity_ObjectToWorld[4] = vec4[4](vec4(1.0, 0.0, 0.0, 0.0), vec4(0.0, 1.0, 0.0, 0.0), vec4(0.0, 0.0, 1.0, 0.0), vec4(0.0, 0.0, 0.0, 1.0));")
        assertContains(v, "\nvec4 hlslcc_mtx4x4unity_MatrixVP[4];\n")
        assertContains(v, "void keshin_setup() {\n    { mat4 m = ProjMat * ModelViewMat; for (int i = 0; i < 4; i++) hlslcc_mtx4x4unity_MatrixVP[i] = m[i]; }\n}")
        assertContains(v, "const vec4 _MainTex_ST = vec4(2.0, 1.0, 0.5, 0.0);")
        assertContains(v, "const float _OutlineWidth = 0.25;")
        assertContains(v, "\nuniform sampler2D _OutlineWidthMask;\n")
        assertContains(v, "u_xlat0 = keshin_textureLod(_OutlineWidthMask, in_TEXCOORD0.xy, 0.0);")
        assertContains(v, "vec4 keshin_textureLod(sampler2D s, vec2 p, float lod)")
        // 頂点の段にはミップマップの段をずらす読み方を置かない
        assertFalse(v.contains("float bias"))
        assertContains(v, "#define in_POSITION0 vec4(Position, 1.0)\n")
        assertContains(v, "#define in_NORMAL0 (KeshinNormal.xyz)\n")
        assertContains(v, "#define in_TANGENT0 (KeshinTangent)\n")
        assertContains(v, "#define in_TEXCOORD0 (UV0)\n")
        assertContains(v, "#define in_TEXCOORD2 vec2(0.0)\n")
        assertFalse(v.contains("in  vec4 in_POSITION0;"))
        assertContains(v, "void unity_main()")
        assertContains(v, "void main() {\n    keshin_setup();\n    unity_main();\n    keshinSpherical = fog_spherical_distance(Position);\n")
        assertContains(v, "    keshinLight = sample_lightmap(Sampler2, UV2);\n    keshinOverlay = texelFetch(Sampler1, UV1, 0);\n}\n")
    }

    @Test
    fun rewritesFragmentStage() {
        val r = rewrite()
        val f = r.fragment
        assertEquals(listOf("_OutlineWidthMask", "_MainTex", "_BumpMap"), r.samplers)
        // sRGB の画像は線形に戻し、そうでないものは v の反転だけ
        assertContains(f, "u_xlat0 = keshin_srgb(keshin_texture(_MainTex, vs_TEXCOORD0.xy));")
        assertContains(f, "u_xlat1 = keshin_textureGrad(_BumpMap, vs_TEXCOORD0.xy, dFdx(vs_TEXCOORD0.xy), dFdy(vs_TEXCOORD0.xy));")
        assertContains(f, "vec4 keshin_srgb(vec4 c)")
        assertContains(f, "vec4 keshin_texture(sampler2D s, vec2 p, float bias)")
        // テクスチャの無い欄は既定の色、キューブマップは環境の色、整数のテクスチャは 0
        assertContains(f, "u_xlat1 = u_xlat1 + vec4(0.21223076, 0.21223076, 0.21223076, 0.49803922) + vec4(0.4, 0.4, 0.4, 1.0);")
        assertContains(f, "u_xlati2 = ivec4(0);")
        assertContains(f, "u_xlat1.w = float(1) + float(textureSize(_MainTex, 0).x) + float(9);")
        for (name in listOf("_RimMask", "unity_SpecCube0", "_UdonClusterMask")) assertFalse(Regex("""\b$name\b""").containsMatchIn(f), name)
        // 値
        assertContains(f, "const vec4 _Color = vec4(1.0, 0.5, 0.25, 1.0);")
        assertContains(f, "const uint _UseRim = 1u;")
        assertContains(f, "const int _Count = -3;")
        assertContains(f, "const vec4 unity_SHAr = vec4(0.0, 0.0, 0.0, 0.4);")
        assertContains(f, "const float _UdonLightVolumeEnabled = 0.0;\nconst vec4 _UdonLightVolumeColor[3] = vec4[3](vec4(0.0), vec4(0.0), vec4(0.0));\n")
        assertContains(f, "const float _Mystery = 0.0;")
        // キューブマップの _HDR は値が無ければ Unity の既定
        assertContains(f, "const vec4 _ReflectionCubeTex_HDR = vec4(1.0, 1.0, 0.0, 0.0);")
        assertEquals(listOf("_Mystery"), r.warnings)
        assertContains(f, "\nvec4 _WorldSpaceLightPos0;\n")
        assertContains(f, "_WorldSpaceLightPos0 = vec4(length(d) > 0.0 ? normalize(d) : vec3(0.0, 1.0, 0.0), 0.0); }")
        assertContains(f, "SV_Target0 = gl_FrontFacing ? u_xlat0 : _WorldSpaceLightPos0;")
        assertContains(f, "    vec4 keshinColor = SV_Target0;\n    keshinColor.rgb = keshin_linear_to_srgb(clamp(keshinColor.rgb, 0.0, 1.0));\n")
        assertContains(f, "    SV_Target0 = keshinColor;\n}\n")
        assertFalse(f.contains("keshinPremultiplied"))
        assertFalse(f.contains("UNITY_BINDING(0) uniform"))
    }

    @Test
    fun flipsFacingAndPremultipliedAlpha() {
        val f = rewrite(flipFacing = true, premultiplied = true).fragment
        assertContains(f, "SV_Target0 = (!gl_FrontFacing) ? u_xlat0 : _WorldSpaceLightPos0;")
        assertContains(f, "bool keshinPremultiplied = keshinColor.a > 0.0;\n    if (keshinPremultiplied) keshinColor.rgb /= keshinColor.a;\n")
        assertContains(f, "if (keshinPremultiplied) keshinColor.rgb *= keshinColor.a;\n    SV_Target0 = keshinColor;")
    }

    @Test
    fun digestNamesTheResult() {
        val target = MinecraftShaderTarget(false)
        val a = input().digest(target)
        assertEquals(a, input().digest(target))
        assertNotEquals(a, input(flipFacing = true).digest(target))
        assertNotEquals(a, input().digest(MinecraftShaderTarget(true)))
        assertNotEquals(a, RewriteInput(UnityPass(PASS), values + ("_Color" to floatArrayOf(1f, 1f, 1f, 1f)), textures, defaults, false).digest(target))
        assertNotEquals(a, RewriteInput(UnityPass(PASS), values, textures - "_BumpMap", defaults, false).digest(target))
        assertNotEquals(a, RewriteInput(UnityPass(PASS), values, textures, defaults + ("_RimMask" to DefaultTexture.BLACK), false).digest(target))
    }

    @Test
    fun defaultTexturesAreWhatUnityShadersRead() {
        // Unity 2022.3（リニア色空間、Direct3D 11）で、既定のテクスチャをシェーダーで読んで測った値。gray は GPU の sRGB の戻し方の違いで 0.2119 だった
        fun rgba(d: DefaultTexture) = listOf(d.r, d.g, d.b, d.a)
        assertEquals(listOf(1f, 1f, 1f, 1f), rgba(DefaultTexture.WHITE))
        assertEquals(listOf(0f, 0f, 0f, 0f), rgba(DefaultTexture.BLACK))
        assertEquals(listOf(1f, 0f, 0f, 0f), rgba(DefaultTexture.RED))
        val measured = mapOf(DefaultTexture.GRAY to listOf(0.2119f, 0.2119f, 0.2119f, 0.4980f), DefaultTexture.BUMP to listOf(0.4980f, 0.4980f, 1f, 1f))
        for ((d, m) in measured) for ((v, e) in rgba(d).zip(m)) assertTrue(kotlin.math.abs(v - e) < 0.001f, "$d: $v（測った値 $e）")
    }

    @Test
    fun rejectsWhatItCannotRewrite() {
        fun fails(message: String, source: String) {
            val e = assertFailsWith<ShaderRewriteException> { rewrite(source) }
            assertContains(e.message!!, message)
        }
        fails("頂点と画素のほかの段があります", PASS + "#ifdef GEOMETRY\n#endif\n")
        fails("#ifdef FRAGMENT が 0 個あります", PASS.substringBefore("#ifdef FRAGMENT"))
        fails("画素の段の main が 2 個あります", PASS.replace("layout(location = 0) out", "void main() {}\nlayout(location = 0) out"))
        fails("画素の段の入力が頂点の段の出力にありません（vs_TEXCOORD1）", PASS.replace("out vec4 vs_TEXCOORD1;\n", "").replace("    vs_TEXCOORD1 = in_TANGENT0;\n", ""))
        fails("前置きの名前と同じ名前があります（Position）", PASS.replace("vec4 u_xlat1;\nvoid main()\n{\n    u_xlat0 = textureLod", "vec4 u_xlat1;\nvec4 Position;\nvoid main()\n{\n    u_xlat0 = textureLod"))
        fails("テクスチャ _MainTex を textureOffset で読んでいます", PASS.replace("texture(_MainTex, vs_TEXCOORD0.xy)", "textureOffset(_MainTex, vs_TEXCOORD0.xy, ivec2(1, 0))"))
        fails("テクスチャ _MainTex を float で読んでいます", PASS.replace("u_xlati2 = texelFetch", "u_xlat0.x = float(_MainTex);\n    u_xlati2 = texelFetch"))
        fails("テクスチャ _MainTex を読む関数のほかの使い方があります", PASS.replace("u_xlati2 = texelFetch", "u_xlat0.x = u_xlat0.x + (_MainTex == _MainTex ? 1.0 : 0.0);\n    u_xlati2 = texelFetch"))
        fails("画素の段の出力が場所 0 の vec4 1 つではありません", PASS.replace("layout(location = 0) out vec4 SV_Target0;", "layout(location = 0) out vec4 SV_Target0;\nlayout(location = 1) out vec4 SV_Target1;"))
        fails("扱えない uniform の書き方です", PASS.replace("uniform \tfloat _Mystery;", "uniform \tfloat _Mystery, _Other;"))
        fails("テクスチャ _Unknown はマテリアルの欄にありません", PASS.replace("UNITY_LOCATION(4)", "UNITY_LOCATION(5) uniform  sampler2D _Unknown;\nUNITY_LOCATION(4)").replace("u_xlati2 = texelFetch", "u_xlat0 = texture(_Unknown, vs_TEXCOORD0.xy);\n    u_xlati2 = texelFetch"))
    }

    companion object {
        private const val HEADER = """
#define HLSLCC_ENABLE_UNIFORM_BUFFERS 1
#if HLSLCC_ENABLE_UNIFORM_BUFFERS
#define UNITY_UNIFORM
#else
#define UNITY_UNIFORM uniform
#endif
#define UNITY_SUPPORTS_UNIFORM_LOCATION 1
#if UNITY_SUPPORTS_UNIFORM_LOCATION
#define UNITY_LOCATION(x) layout(location = x)
#define UNITY_BINDING(x) layout(binding = x, std140)
#else
#define UNITY_LOCATION(x)
#define UNITY_BINDING(x) layout(std140)
#endif"""

        /** Unity 2022.3 が OpenGL 向けに書く形をまねたパス（lilToon の輪郭線と主なパスの要素を混ぜたもの） */
        val PASS = """#ifdef VERTEX
#version 330
#extension GL_ARB_explicit_attrib_location : require
$HEADER
uniform 	vec4 hlslcc_mtx4x4unity_ObjectToWorld[4];
uniform 	vec4 hlslcc_mtx4x4unity_MatrixVP[4];
uniform 	vec4 _MainTex_ST;
uniform 	float _OutlineWidth;
UNITY_LOCATION(0) uniform  sampler2D _OutlineWidthMask;
in  vec4 in_POSITION0;
in  vec2 in_TEXCOORD0;
in  vec2 in_TEXCOORD2;
in  vec3 in_NORMAL0;
in  vec4 in_TANGENT0;
out vec2 vs_TEXCOORD0;
out vec4 vs_TEXCOORD1;
vec4 u_xlat0;
vec4 u_xlat1;
void main()
{
    u_xlat0 = textureLod(_OutlineWidthMask, in_TEXCOORD0.xy, 0.0);
    u_xlat1 = in_POSITION0.yyyy * hlslcc_mtx4x4unity_ObjectToWorld[1];
    u_xlat1 = hlslcc_mtx4x4unity_ObjectToWorld[0] * in_POSITION0.xxxx + u_xlat1;
    u_xlat1.xyz = in_NORMAL0.xyz * vec3(_OutlineWidth) * u_xlat0.xxx + u_xlat1.xyz;
    gl_Position = hlslcc_mtx4x4unity_MatrixVP[0] * u_xlat1.xxxx;
    vs_TEXCOORD0.xy = in_TEXCOORD0.xy * _MainTex_ST.xy + _MainTex_ST.zw + in_TEXCOORD2.xy;
    vs_TEXCOORD1 = in_TANGENT0;
    return;
}

#endif
#ifdef FRAGMENT
#version 330
#extension GL_ARB_explicit_attrib_location : require
#ifdef GL_ARB_texture_query_levels
#extension GL_ARB_texture_query_levels : enable
#endif
$HEADER
uniform 	vec4 _Color;
uniform 	vec4 _WorldSpaceLightPos0;
uniform 	uint _UseRim;
uniform 	int _Count;
uniform 	vec4 unity_SHAr;
uniform vec4 _ReflectionCubeTex_HDR;
uniform 	float _Mystery;
UNITY_BINDING(0) uniform LightVolumeUniforms {
	float                _UdonLightVolumeEnabled;
	vec4                _UdonLightVolumeColor[3];
};
UNITY_LOCATION(0) uniform  sampler2D _MainTex;
UNITY_LOCATION(1) uniform  sampler2D _BumpMap;
UNITY_LOCATION(2) uniform  sampler2D _RimMask;
UNITY_LOCATION(3) uniform  samplerCube unity_SpecCube0;
UNITY_LOCATION(4) uniform  isampler2D _UdonClusterMask;
UNITY_LOCATION(5) uniform  samplerCube _ReflectionCubeTex;
in  vec2 vs_TEXCOORD0;
in  vec4 vs_TEXCOORD1;
layout(location = 0) out vec4 SV_Target0;
vec4 u_xlat0;
vec4 u_xlat1;
ivec4 u_xlati2;
void main()
{
    u_xlat0 = texture(_MainTex, vs_TEXCOORD0.xy);
    u_xlat1 = textureGrad(_BumpMap, vs_TEXCOORD0.xy, dFdx(vs_TEXCOORD0.xy), dFdy(vs_TEXCOORD0.xy));
    u_xlat1 = u_xlat1 + texture(_RimMask, vs_TEXCOORD0.xy) + textureLod(unity_SpecCube0, vs_TEXCOORD1.xyz, 0.0);
    u_xlati2 = texelFetch(_UdonClusterMask, ivec2(0, 0), 0);
    u_xlat1.w = float(textureQueryLevels(unity_SpecCube0)) + float(textureSize(_MainTex, 0).x) + float(textureQueryLevels(_MainTex));
    u_xlat0 = u_xlat0 * _Color + u_xlat1 * float(_UseRim) * float(_Count) + unity_SHAr + _UdonLightVolumeColor[1] * _UdonLightVolumeEnabled + vec4(_Mystery) + texture(_ReflectionCubeTex, vs_TEXCOORD1.xyz) * _ReflectionCubeTex_HDR.x;
    SV_Target0 = gl_FrontFacing ? u_xlat0 : _WorldSpaceLightPos0;
    return;
}

#endif
"""
    }
}
