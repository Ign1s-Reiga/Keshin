package net.reiga7953.keshin.shader

/**
 * Minecraft 26.2 で変換シェーダーを描くための決まり（設計書「変換シェーダーの本番の作り」）。Minecraft のクラスには依存しない。
 *
 * - 前置きはバニラの include を `#moj_import` で読む（Mod が Minecraft の GlslPreprocessor で展開する）。頂点の入力は [FORMAT_ELEMENTS] の並び
 * - 位置はカメラからの相対の世界の座標（向きは ModelViewMat）なので、Unity の物体と世界は同じとし（ObjectToWorld は単位行列）、カメラは原点に置く
 * - 光は、Minecraft の 2 つの光の向きのうちカメラの側から当たるほうを主な平行光（色は白）にし、環境光は [AMBIENT] の灰色にする
 * - 最後に、線形の色を sRGB に戻してから、バニラの生き物と同じく ColorModulator・ダメージの赤（オーバーレイ）・明るさ（ライトマップ）・霧を掛ける。
 *   [premultipliedAlpha]（混ぜ方が One・OneMinusSrcAlpha）のパスは、アルファで割ってから戻して掛け直す
 */
class MinecraftShaderTarget(private val premultipliedAlpha: Boolean) : ShaderTarget {
    override val id: String = "minecraft-26.2/1/" + if (premultipliedAlpha) "premultiplied" else "straight"

    override val version: Int = 330

    override fun prelude(stage: ShaderStage): String = when (stage) {
        ShaderStage.VERTEX -> VERTEX_PRELUDE
        ShaderStage.FRAGMENT -> FRAGMENT_PRELUDE
    }

    override val reservedNames: Set<String> = RESERVED

    override fun builtin(name: String): Builtin? = BUILTINS[name]

    override fun isUnityInput(name: String): Boolean = UNITY_INPUT.containsMatchIn(name)

    override fun vertexInput(name: String): VertexInput? = INPUTS[name]

    override val cubeColor: String = "vec4($AMBIENT, $AMBIENT, $AMBIENT, 1.0)"

    override fun epilogue(stage: ShaderStage, output: String?): String = when (stage) {
        ShaderStage.VERTEX -> """
            keshinSpherical = fog_spherical_distance(Position);
            keshinCylindrical = fog_cylindrical_distance(Position);
            keshinLight = sample_lightmap($LIGHTMAP_SAMPLER, $LIGHT);
            keshinOverlay = texelFetch($OVERLAY_SAMPLER, $OVERLAY, 0);
        """.trimIndent()
        ShaderStage.FRAGMENT -> buildString {
            val out = requireNotNull(output)
            append("vec4 keshinColor = $out;\n")
            if (premultipliedAlpha) append("bool keshinPremultiplied = keshinColor.a > 0.0;\nif (keshinPremultiplied) keshinColor.rgb /= keshinColor.a;\n")
            append(
                """
                keshinColor.rgb = keshin_linear_to_srgb(clamp(keshinColor.rgb, 0.0, 1.0));
                keshinColor *= ColorModulator;
                keshinColor.rgb = mix(keshinOverlay.rgb, keshinColor.rgb, keshinOverlay.a);
                keshinColor *= keshinLight;
                keshinColor = apply_fog(keshinColor, keshinSpherical, keshinCylindrical, FogEnvironmentalStart, FogEnvironmentalEnd, FogRenderDistanceStart, FogRenderDistanceEnd, FogColor);
                """.trimIndent(),
            )
            append('\n')
            if (premultipliedAlpha) append("if (keshinPremultiplied) keshinColor.rgb *= keshinColor.a;\n")
            append("$out = keshinColor;")
        }
    }

    companion object {
        /** 頂点の欄の名前。Position・Color・UV0・UV1・UV2 は Minecraft の BufferBuilder が埋め、残りは Mod が書く */
        const val POSITION = "Position"
        const val COLOR = "Color"
        const val UV0 = "UV0"
        const val OVERLAY = "UV1"
        const val LIGHT = "UV2"
        const val NORMAL = "KeshinNormal"
        const val TANGENT = "KeshinTangent"
        const val UV1 = "KeshinUV1"

        /** 頂点の欄の並び（名前と GLSL の型）。Mod の頂点の形と同じ順 */
        val FORMAT_ELEMENTS: List<Pair<String, String>> = listOf(
            POSITION to "vec3",
            COLOR to "vec4",
            UV0 to "vec2",
            OVERLAY to "ivec2",
            LIGHT to "ivec2",
            NORMAL to "vec4",
            TANGENT to "vec4",
            UV1 to "vec2",
        )

        /** ダメージの赤とライトマップのテクスチャ（バニラの RenderSetup の useOverlay・useLightmap が結ぶ） */
        const val OVERLAY_SAMPLER = "Sampler1"
        const val LIGHTMAP_SAMPLER = "Sampler2"

        /** 環境光（Unity の球面調和の定数項と反射）の明るさ（線形） */
        const val AMBIENT = 0.4f

        /** Unity の入力に見える名前（値が無ければ 0 にして記録に出さない） */
        private val UNITY_INPUT = Regex("""^(unity_|_Udon|_World|_Light(Color|Pos)|glstate_|hlslcc_mtx4x4|_Screen|_Projection|_ZBuffer|_SinTime|_CosTime|_Time)""")

        private val INCLUDES = """
            #moj_import <minecraft:globals.glsl>
            #moj_import <minecraft:projection.glsl>
            #moj_import <minecraft:dynamictransforms.glsl>
            #moj_import <minecraft:fog.glsl>
            #moj_import <minecraft:light.glsl>
        """.trimIndent()

        private val VERTEX_PRELUDE = INCLUDES + "\n#moj_import <minecraft:sample_lightmap.glsl>\n\n" +
            FORMAT_ELEMENTS.joinToString("") { (name, type) -> "in $type $name;\n" } +
            """
            |
            |uniform sampler2D $OVERLAY_SAMPLER;
            |uniform sampler2D $LIGHTMAP_SAMPLER;
            |
            |out float keshinSpherical;
            |out float keshinCylindrical;
            |out vec4 keshinLight;
            |out vec4 keshinOverlay;
            |""".trimMargin()

        private val FRAGMENT_PRELUDE = INCLUDES + "\n\n" +
            """
            |in float keshinSpherical;
            |in float keshinCylindrical;
            |in vec4 keshinLight;
            |in vec4 keshinOverlay;
            |
            |vec3 keshin_linear_to_srgb(vec3 c) {
            |    vec3 lo = c * 12.92;
            |    vec3 hi = 1.055 * pow(c, vec3(1.0 / 2.4)) - 0.055;
            |    return mix(hi, lo, vec3(lessThanEqual(c, vec3(0.0031308))));
            |}
            |""".trimMargin()

        private val INPUTS = mapOf(
            "in_POSITION0" to VertexInput(POSITION, 3),
            "in_NORMAL0" to VertexInput("$NORMAL.xyz", 3),
            "in_TANGENT0" to VertexInput(TANGENT, 4),
            "in_TEXCOORD0" to VertexInput(UV0, 2),
            "in_TEXCOORD1" to VertexInput(UV1, 2),
            "in_COLOR0" to VertexInput(COLOR, 4),
        )

        private fun columns(name: String, matrix: String) = "for (int i = 0; i < 4; i++) $name[i] = $matrix[i];"

        private val IDENTITY = Builtin.Constant(listOf(floatArrayOf(1f, 0f, 0f, 0f), floatArrayOf(0f, 1f, 0f, 0f), floatArrayOf(0f, 0f, 1f, 0f), floatArrayOf(0f, 0f, 0f, 1f)))

        private val BUILTINS: Map<String, Builtin> = mapOf(
            // 行列（hlslcc は行列を列ごとの vec4[4] にする）
            "hlslcc_mtx4x4unity_ObjectToWorld" to IDENTITY,
            "hlslcc_mtx4x4unity_WorldToObject" to IDENTITY,
            "hlslcc_mtx4x4unity_MatrixV" to Builtin.Dynamic(columns("hlslcc_mtx4x4unity_MatrixV", "ModelViewMat")),
            "hlslcc_mtx4x4unity_MatrixInvV" to Builtin.Dynamic("{ mat4 m = inverse(ModelViewMat); ${columns("hlslcc_mtx4x4unity_MatrixInvV", "m")} }"),
            "hlslcc_mtx4x4unity_MatrixVP" to Builtin.Dynamic("{ mat4 m = ProjMat * ModelViewMat; ${columns("hlslcc_mtx4x4unity_MatrixVP", "m")} }"),
            "hlslcc_mtx4x4glstate_matrix_projection" to Builtin.Dynamic(columns("hlslcc_mtx4x4glstate_matrix_projection", "ProjMat")),
            "unity_WorldTransformParams" to Builtin.Constant(0f, 0f, 0f, 1f),
            // カメラは原点。手前と奥の切り口は Minecraft の既定に近い値
            "_WorldSpaceCameraPos" to Builtin.Constant(0f, 0f, 0f),
            "_ProjectionParams" to Builtin.Constant(1f, 0.05f, 1024f, 1f / 1024f),
            "_ScreenParams" to Builtin.Dynamic("_ScreenParams = vec4(ScreenSize, 1.0 + 1.0 / ScreenSize);"),
            // 光。ModelViewMat の 3 行目がカメラへの向き（世界の空間）
            "_WorldSpaceLightPos0" to Builtin.Dynamic(
                "{ vec3 c = vec3(ModelViewMat[0][2], ModelViewMat[1][2], ModelViewMat[2][2]); " +
                    "vec3 d = dot(Light0_Direction, c) >= dot(Light1_Direction, c) ? Light0_Direction : Light1_Direction; " +
                    "_WorldSpaceLightPos0 = vec4(length(d) > 0.0 ? normalize(d) : vec3(0.0, 1.0, 0.0), 0.0); }",
            ),
            "_LightColor0" to Builtin.Constant(1f, 1f, 1f, 1f),
            "unity_SHAr" to Builtin.Constant(0f, 0f, 0f, AMBIENT),
            "unity_SHAg" to Builtin.Constant(0f, 0f, 0f, AMBIENT),
            "unity_SHAb" to Builtin.Constant(0f, 0f, 0f, AMBIENT),
            "unity_SpecCube0_HDR" to Builtin.Constant(1f, 1f, 0f, 0f),
            "unity_SpecCube1_HDR" to Builtin.Constant(1f, 1f, 0f, 0f),
            // 時間（GameTime は 1 日 24000 tick を 0〜1 にしたもの。1 日は 1200 秒）
            "_Time" to Builtin.Dynamic("{ float t = GameTime * 1200.0; _Time = vec4(t / 20.0, t, t * 2.0, t * 3.0); }"),
            "_SinTime" to Builtin.Dynamic("{ float t = GameTime * 1200.0; _SinTime = sin(vec4(t / 8.0, t / 4.0, t / 2.0, t)); }"),
            "_CosTime" to Builtin.Dynamic("{ float t = GameTime * 1200.0; _CosTime = cos(vec4(t / 8.0, t / 4.0, t / 2.0, t)); }"),
        )

        /** 前置きで使う名前（バニラの include が宣言するものと頂点の欄） */
        private val RESERVED: Set<String> = setOf(
            "Globals", "CameraBlockPos", "CameraOffset", "ScreenSize", "GlintAlpha", "GameTime", "MenuBlurRadius", "UseRgss",
            "Projection", "ProjMat", "projection_from_position",
            "DynamicTransforms", "ModelViewMat", "ColorModulator", "ModelOffset", "TextureMat",
            "Fog", "FogColor", "FogEnvironmentalStart", "FogEnvironmentalEnd", "FogRenderDistanceStart", "FogRenderDistanceEnd", "FogSkyEnd", "FogCloudsEnd",
            "linear_fog_value", "total_fog_value", "apply_fog", "fog_spherical_distance", "fog_cylindrical_distance",
            "Lighting", "Light0_Direction", "Light1_Direction", "MINECRAFT_LIGHT_POWER", "MINECRAFT_AMBIENT_LIGHT",
            "minecraft_compute_light", "minecraft_mix_light_separate", "minecraft_mix_light", "sample_lightmap",
            OVERLAY_SAMPLER, LIGHTMAP_SAMPLER,
        ) + FORMAT_ELEMENTS.map { it.first }
    }
}
