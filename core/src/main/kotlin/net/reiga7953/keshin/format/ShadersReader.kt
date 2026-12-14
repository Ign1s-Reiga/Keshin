package net.reiga7953.keshin.format

import net.reiga7953.keshin.model.BlendFactor
import net.reiga7953.keshin.model.BlendState
import net.reiga7953.keshin.model.ConvertedShaders
import net.reiga7953.keshin.model.CullMode
import net.reiga7953.keshin.model.DefaultTexture
import net.reiga7953.keshin.model.MaterialShader
import net.reiga7953.keshin.model.PassState
import net.reiga7953.keshin.model.ShaderPassSource
import net.reiga7953.keshin.model.ShaderProgram
import net.reiga7953.keshin.model.ShaderTexture
import net.reiga7953.keshin.model.TextureFilter
import net.reiga7953.keshin.model.TextureWrap

/**
 * `shaders.json` と `shaders/<番号>.glsl` を読む（設計書「変換シェーダー」）。
 * 知らない欄・範囲外の番号・有限の数でない値・重なったマテリアル・どのパスも使わない GLSL のファイルを拒む。
 * GLSL は ASCII の文字（タブと改行を含む）だけを許す。中身が Minecraft で使える形かは、使う側が書き換えるときに確かめる
 */
internal object ShadersReader {
    const val SOURCE = "shaders.json"
    const val VERSION = 1
    private const val MAX_NOTICES = 64
    private const val MAX_NOTICE_LENGTH = 4096
    private const val MAX_KEYWORDS = 256
    private const val MAX_SHADER_NAME = 256

    private val FIELDS = setOf("version", "notices", "programs", "materials")
    private val PROGRAM_FIELDS = setOf("shader", "keywords", "defaults", "passes")
    private val PASS_FIELDS = setOf("name", "source")
    private val MATERIAL_FIELDS = setOf("material", "program", "queue", "uv", "passes", "values", "textures")
    private val STATE_FIELDS = setOf("cull", "blend", "zWrite")
    private val TEXTURE_FIELDS = setOf("image", "srgb", "wrap", "filter", "mipmaps")

    /** uniform・テクスチャの欄・キーワード・パスの名前（GLSL の名前として使えるもの） */
    private val NAME = Regex("[A-Za-z_][A-Za-z0-9_]{0,63}")

    fun read(bytes: ByteArray, sources: List<ByteArray>, materialCount: Int, imageCount: Int, limits: KeshinLimits): ConvertedShaders {
        // 配布の表示はライセンスの全文（MIT で 1 KB ほど）を入れるので、文字列の上限を表示の上限（UTF-8 で 1 文字 4 バイトまで）に合わせる
        val o = StrictJson.parse(bytes, SOURCE, maxStringBytes = MAX_NOTICE_LENGTH * 4)
        o.onlyKnown(FIELDS)
        val version = o.int("version", 1..Int.MAX_VALUE)
        if (version != VERSION) reject("${o.at("version")} の $version は読めない版です（$VERSION だけ読めます）")
        val notices = o.arrayOrNull("notices")?.limit(MAX_NOTICES, "配布の表示")?.let { a ->
            a.strings().onEachIndexed { i, s -> if (s.length > MAX_NOTICE_LENGTH) reject("${a.at(i)} が長すぎます（$MAX_NOTICE_LENGTH 文字まで）") }
        } ?: emptyList()

        val texts = sources.mapIndexed { i, b -> text(b, "shaders/$i.glsl") }
        val used = BooleanArray(sources.size)
        val programs = o.array("programs").limit(limits.maxShaderPrograms, "変換シェーダーのプログラム").objects().map { p ->
            p.onlyKnown(PROGRAM_FIELDS)
            val shader = p.string("shader")
            if (shader.isEmpty() || shader.length > MAX_SHADER_NAME) reject("${p.at("shader")} の長さが 1〜$MAX_SHADER_NAME 文字ではありません")
            val keywords = p.arrayOrNull("keywords")?.limit(MAX_KEYWORDS, "キーワード")?.let { a ->
                a.strings().onEachIndexed { i, k -> name(k, a.at(i)) }
            } ?: emptyList()
            val defaults = LinkedHashMap<String, DefaultTexture>()
            p.objOrNull("defaults")?.let { d ->
                if (d.keys.size > limits.maxShaderTextures) reject("${d.path} のテクスチャの欄が多すぎます（${limits.maxShaderTextures} 個まで）")
                for (k in d.keys) {
                    name(k, d.at(k))
                    val v = d.string(k)
                    defaults[k] = DefaultTexture.entries.find { it.json == v } ?: reject("${d.at(k)} の \"$v\" は知らない既定のテクスチャです")
                }
            }
            val passes = p.array("passes").limit(limits.maxShaderPasses, "パス").objects().map { s ->
                s.onlyKnown(PASS_FIELDS)
                val name = s.string("name")
                name(name, s.at("name"))
                val source = s.int("source", 0 until sources.size)
                used[source] = true
                ShaderPassSource(name, texts[source])
            }
            if (passes.isEmpty()) reject("${p.at("passes")} が空です")
            ShaderProgram(shader, keywords, defaults, passes)
        }
        for (i in used.indices) if (!used[i]) reject("shaders/$i.glsl を使うパスがありません")

        val materials = arrayOfNulls<MaterialShader>(materialCount)
        for (m in o.array("materials").limit(limits.maxMaterials, "変換シェーダーのマテリアル").objects()) {
            m.onlyKnown(MATERIAL_FIELDS)
            val index = m.int("material", 0 until materialCount)
            if (materials[index] != null) reject("${m.at("material")} のマテリアル $index がほかの欄と重なっています")
            val programIndex = m.int("program", 0 until programs.size)
            val program = programs[programIndex]
            val queue = m.int("queue", 0..5000)
            val uv = m.arrayOrNull("uv")?.let { a ->
                if (a.size != 4) reject("${a.path} の数（${a.size}）が 4 ではありません")
                val f = a.floats()
                if (f.any { !it.isFinite() }) reject("${a.path} に有限でない数があります")
                if (f[0] == 0f || f[1] == 0f) reject("${a.path} の拡大が 0 です（元の UV に戻せません）")
                f
            }
            val states = m.array("passes")
            if (states.size != program.passes.size) reject("${states.path} の数（${states.size}）がプログラムのパスの数（${program.passes.size}）と違います")
            val passes = states.objects().map { state(it) }
            val v = m.obj("values")
            if (v.keys.size > limits.maxShaderValues) reject("${v.path} の値が多すぎます（${limits.maxShaderValues} 個まで）")
            val values = LinkedHashMap<String, FloatArray>()
            for (k in v.keys) {
                name(k, v.at(k))
                values[k] = value(v[k]!!, v.at(k))
            }
            val textures = LinkedHashMap<String, ShaderTexture>()
            m.objOrNull("textures")?.let { t ->
                for (k in t.keys) {
                    if (k !in program.defaults) reject("${t.at(k)} はプログラムの 2D テクスチャの欄（defaults）にありません")
                    textures[k] = texture(t.obj(k), imageCount)
                }
            }
            materials[index] = MaterialShader(programIndex, queue, uv, passes, values, textures)
        }
        return ConvertedShaders(programs, materials.toList(), notices)
    }

    /** GLSL の文章。ASCII の印字できる文字とタブ・改行だけ */
    private fun text(bytes: ByteArray, path: String): String {
        if (bytes.isEmpty()) reject("$path が空です")
        for ((i, b) in bytes.withIndex()) {
            val c = b.toInt() and 0xFF
            if (c != 0x09 && c != 0x0A && c != 0x0D && c !in 0x20..0x7E) reject("$path の ${i + 1} バイト目に使えない文字（0x${c.toString(16)}）があります")
        }
        return String(bytes, Charsets.US_ASCII)
    }

    private fun name(s: String, where: String) {
        if (!NAME.matches(s)) reject("$where の \"$s\" は名前として使えません（英字か _ で始まる英数字と _、64 文字まで）")
    }

    /** 数 1 つか、2〜4 個の数の配列 */
    private fun value(v: JsonValue, where: String): FloatArray {
        val out = when (v) {
            is JsonNumber -> floatArrayOf(v.asFloat(where))
            is JsonArray -> {
                if (v.size !in 2..4) reject("$where の数（${v.size}）が 2〜4 ではありません")
                v.floats()
            }
            else -> reject("$where は数か数の配列ではありません")
        }
        if (out.any { !it.isFinite() }) reject("$where に有限でない数があります")
        return out
    }

    private fun state(s: JsonObject): PassState {
        s.onlyKnown(STATE_FIELDS)
        val c = s.string("cull")
        val cull = CullMode.entries.find { it.json == c } ?: reject("${s.at("cull")} の \"$c\" は知らない裏面の消し方です")
        val blend = s.arrayOrNull("blend")?.let { b ->
            if (b.size != 4) reject("${b.path} の数（${b.size}）が 4 ではありません")
            val f = b.strings()
            BlendState(factor(f[0], b.at(0)), factor(f[1], b.at(1)), factor(f[2], b.at(2)), factor(f[3], b.at(3)))
        }
        return PassState(cull, blend, s.bool("zWrite", true))
    }

    private fun factor(s: String, where: String): BlendFactor = BlendFactor.entries.find { it.json == s } ?: reject("$where の \"$s\" は知らない混ぜ方です")

    private fun texture(x: JsonObject, imageCount: Int): ShaderTexture {
        x.onlyKnown(TEXTURE_FIELDS)
        val wrap = x.array("wrap")
        if (wrap.size != 2) reject("${wrap.path} の数（${wrap.size}）が 2 ではありません")
        val w = wrap.strings()
        fun wrapOf(s: String, where: String) = TextureWrap.entries.find { it.json == s } ?: reject("$where の \"$s\" は知らない繰り返し方です")
        val f = x.string("filter")
        val filter = TextureFilter.entries.find { it.json == f } ?: reject("${x.at("filter")} の \"$f\" は知らない補間です")
        return ShaderTexture(x.int("image", 0 until imageCount), x.bool("srgb", false), wrapOf(w[0], wrap.at(0)), wrapOf(w[1], wrap.at(1)), filter, x.bool("mipmaps", true))
    }

    private fun JsonObject.onlyKnown(fields: Set<String>) {
        for (k in keys) if (k !in fields) reject("${at(k)} は知らない欄です")
    }
}
