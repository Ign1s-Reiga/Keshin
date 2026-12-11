package net.reiga7953.keshin.converter

import net.reiga7953.keshin.converter.gltf.bool
import net.reiga7953.keshin.converter.gltf.float
import net.reiga7953.keshin.converter.gltf.floats
import net.reiga7953.keshin.converter.gltf.int
import net.reiga7953.keshin.converter.gltf.obj
import net.reiga7953.keshin.converter.gltf.str
import net.reiga7953.keshin.converter.gltf.strings
import net.reiga7953.keshin.format.AlphaMode
import net.reiga7953.keshin.format.Shading
import net.reiga7953.keshin.humanoid.HumanBone
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import java.nio.file.Path

/**
 * 変換の設定ファイル（avatar.json）。すべて省略できる。
 *
 * ```json
 * {
 *   "name": "SELESTIA",
 *   "author": "...",
 *   "height": 1.45,
 *   "licenseConfirmed": true,
 *   "facing": "+z",
 *   "humanoid": { "HEAD": "Head", "LEFT_HAND": "Hand.L" },
 *   "materials": { "Body": { "alphaMode": "CUTOUT", "shading": "TOON", "shadeColor": [0.8, 0.7, 0.75] } },
 *   "springBones": [
 *     { "name": "hair", "bones": ["Hair_1", "Hair_2"], "stiffness": 0.6, "drag": 0.4, "gravity": 0.05, "radius": 0.02,
 *       "colliders": [ { "bone": "Head", "offset": [0, 0.08, 0], "radius": 0.1 } ] }
 *   ],
 *   "unity": { "project": "C:/Unity/MyAvatarProject", "avatar": "Assets/MyAvatar/MyAvatar.prefab" },
 *   "expressions": { "笑顔": { "eye_smile": 1.0, "mouth_smile": 0.8 } },
 *   "hidden": ["Outfit_B"]
 * }
 * ```
 */
data class AvatarConfig(
    val name: String? = null,
    val author: String? = null,
    val height: Float? = null,
    val licenseConfirmed: Boolean = false,
    /** モデルが向いている方向。"+z"（glTF の標準）か "-z"（VRM 0.x など）。 */
    val facing: String = "+z",
    val humanoid: Map<HumanBone, String> = emptyMap(),
    val materials: Map<String, MaterialOverride> = emptyMap(),
    val springBones: List<SpringConfig> = emptyList(),
    /** Unity のプロジェクトからギミック（表情メニュー・FX レイヤー）を取り込む */
    val unity: UnityConfig? = null,
    /** 表情名 → シェイプキー名 → 重み（0..1）。ハンドジェスチャーの表情がないアバター向け */
    val expressions: Map<String, Map<String, Float>> = emptyMap(),
    /** 最初は隠しておく物体（Unity のパス） */
    val hidden: List<String> = emptyList(),
    val textures: TextureOptions = TextureOptions(),
) {
    /**
     * テクスチャの保存方法。
     * [format] は "jpeg"（非可逆。透明度は別の可逆画像）か "png"（可逆）。
     * [budgetMiB] は展開後のメモリの合計の予算で、超えたら大きい画像から縮小する。
     */
    data class TextureOptions(
        val format: String = "jpeg",
        val quality: Float = 0.9f,
        val budgetMiB: Int = 256,
        val previewSize: Int = 256,
    ) {
        init {
            require(format == "jpeg" || format == "png") { "textures.format は \"jpeg\" か \"png\" です（指定: $format）" }
            require(quality in 0.1f..1f) { "textures.quality は 0.1〜1 です" }
            require(budgetMiB in 16..4096) { "textures.budgetMiB は 16〜4096 です" }
            require(previewSize in 16..256) { "textures.previewSize は 16〜256 です" }
        }
    }

    data class UnityConfig(
        /** Unity プロジェクトのフォルダ（Assets がある場所） */
        val project: String,
        /** アバターのプレハブかシーン（プロジェクトからの相対パス） */
        val avatar: String,
        /** シーンに複数のアバターがあるときのルートの物体名 */
        val avatarName: String? = null,
        val extraControllers: List<String> = emptyList(),
        val extraMenus: List<String> = emptyList(),
    )

    data class MaterialOverride(
        val alphaMode: AlphaMode? = null,
        val shading: Shading? = null,
        val shadeColor: FloatArray? = null,
        val alphaCutoff: Float? = null,
    )

    data class ColliderConfig(val bone: String, val offset: FloatArray, val radius: Float)

    data class SpringConfig(
        val name: String,
        val bones: List<String>,
        val stiffness: Float = 0.5f,
        val drag: Float = 0.4f,
        val gravity: Float = 0f,
        val radius: Float = 0.02f,
        val colliders: List<ColliderConfig> = emptyList(),
    )

    companion object {
        fun load(path: Path): AvatarConfig = parse(Files.readString(path))

        fun parse(text: String): AvatarConfig {
            val o = Json.parseToJsonElement(text).jsonObject
            val facing = o.str("facing") ?: "+z"
            require(facing == "+z" || facing == "-z") { "facing は \"+z\" か \"-z\" です（指定: $facing）" }
            return AvatarConfig(
                name = o.str("name"),
                author = o.str("author"),
                height = o.float("height"),
                licenseConfirmed = o.bool("licenseConfirmed") ?: false,
                facing = facing,
                humanoid = o.obj("humanoid")?.mapNotNull { (k, v) ->
                    val bone = HumanBone.entries.firstOrNull { it.name.equals(k, ignoreCase = true) }
                        ?: throw IllegalArgumentException("humanoid のキー '$k' は Humanoid ボーン名ではありません")
                    bone to v.jsonPrimitive.content
                }?.toMap() ?: emptyMap(),
                materials = o.obj("materials")?.mapValues { (_, v) ->
                    val m = v.jsonObject
                    MaterialOverride(
                        alphaMode = m.str("alphaMode")?.let { AlphaMode.valueOf(it.uppercase()) },
                        shading = m.str("shading")?.let { Shading.valueOf(it.uppercase()) },
                        shadeColor = m.floats("shadeColor"),
                        alphaCutoff = m.float("alphaCutoff"),
                    )
                } ?: emptyMap(),
                springBones = (o["springBones"] as? JsonArray)?.map { e ->
                    val s = e.jsonObject
                    SpringConfig(
                        name = s.str("name") ?: "spring",
                        bones = s["bones"]?.strings() ?: emptyList(),
                        stiffness = s.float("stiffness") ?: 0.5f,
                        drag = s.float("drag") ?: 0.4f,
                        gravity = s.float("gravity") ?: 0f,
                        radius = s.float("radius") ?: 0.02f,
                        colliders = (s["colliders"] as? JsonArray)?.map { c ->
                            val co = c.jsonObject
                            ColliderConfig(co.str("bone") ?: "", co.floats("offset") ?: FloatArray(3), co.float("radius") ?: 0.05f)
                        } ?: emptyList(),
                    )
                } ?: emptyList(),
                unity = o.obj("unity")?.let { u ->
                    UnityConfig(
                        project = u.str("project") ?: throw IllegalArgumentException("unity.project がありません"),
                        avatar = u.str("avatar") ?: throw IllegalArgumentException("unity.avatar がありません"),
                        avatarName = u.str("avatarName"),
                        extraControllers = u["extraControllers"]?.strings() ?: emptyList(),
                        extraMenus = u["extraMenus"]?.strings() ?: emptyList(),
                    )
                },
                expressions = o.obj("expressions")?.mapValues { (_, v) ->
                    v.jsonObject.mapValues { (_, w) -> w.jsonPrimitive.content.toFloatOrNull() ?: 0f }
                } ?: emptyMap(),
                hidden = o["hidden"]?.strings() ?: emptyList(),
                textures = o.obj("textures")?.let { t ->
                    TextureOptions(
                        format = t.str("format") ?: "jpeg",
                        quality = t.float("quality") ?: 0.9f,
                        budgetMiB = t.int("budgetMiB") ?: 256,
                        previewSize = t.int("previewSize") ?: 256,
                    )
                } ?: TextureOptions(),
            )
        }

        /** 推定したボーン対応を書き込んだ雛形を作る。`init-config` で使う。 */
        fun template(name: String, humanoid: Map<HumanBone, String>): String = buildString {
            appendLine("{")
            appendLine("  \"name\": ${quote(name)},")
            appendLine("  \"author\": \"\",")
            appendLine("  \"licenseConfirmed\": false,")
            appendLine("  \"facing\": \"+z\",")
            appendLine("  \"humanoid\": {")
            val entries = HumanBone.entries.mapNotNull { b -> humanoid[b]?.let { b to it } }
            entries.forEachIndexed { i, (b, n) -> appendLine("    \"${b.name}\": ${quote(n)}" + if (i < entries.size - 1) "," else "") }
            appendLine("  },")
            appendLine("  \"materials\": {},")
            appendLine("  \"textures\": { \"format\": \"jpeg\", \"quality\": 0.9, \"budgetMiB\": 256 },")
            appendLine("  \"springBones\": []")
            append("}")
        }

        private fun quote(s: String) = kotlinx.serialization.json.JsonPrimitive(s).toString()
    }
}
