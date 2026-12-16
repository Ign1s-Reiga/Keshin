package net.reiga7953.keshin.shader

import net.reiga7953.keshin.model.DefaultTexture
import java.security.MessageDigest

/** テクスチャのある 2D の欄。[levels] はミップマップを含めた段の数（`textureQueryLevels` の値） */
class BoundTexture(val srgb: Boolean, val levels: Int)

/**
 * マテリアル 1 つ・パス 1 つの書き換えの元。
 * [values] は uniform の名前ごとのマテリアルの値（1〜4 個）、[textures] はテクスチャのある 2D の欄、[defaults] はテクスチャの無い 2D の欄の色。
 * [flipFacing] は、三角形の向きを逆にして描く（裏を消す代わりに表を消す）パスか
 */
class RewriteInput(
    val pass: UnityPass,
    val values: Map<String, FloatArray>,
    val textures: Map<String, BoundTexture>,
    val defaults: Map<String, DefaultTexture>,
    val flipFacing: Boolean,
) {
    /** 書き換えた結果を見分ける名前（SHA-256 の小文字 16 進）。同じ名前なら同じ GLSL になる */
    fun digest(target: ShaderTarget): String {
        val md = MessageDigest.getInstance("SHA-256")
        fun put(s: String) {
            md.update(s.toByteArray(Charsets.UTF_8))
            md.update(0)
        }
        put(target.id)
        put(pass.digest)
        put(flipFacing.toString())
        for ((name, v) in values.toSortedMap()) put(name + "=" + v.joinToString(",") { java.lang.Float.floatToIntBits(it).toString() })
        for ((name, t) in textures.toSortedMap()) put(name + ":" + t.srgb + ":" + t.levels)
        for ((name, d) in defaults.toSortedMap()) put(name + "~" + floatArrayOf(d.r, d.g, d.b, d.a).joinToString(",") { java.lang.Float.floatToIntBits(it).toString() })
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}

/**
 * 書き換えた GLSL。[samplers] はテクスチャを結ぶ 2D の欄（頂点と画素の段に出てくる順）、
 * [warnings] は値の分からなかった uniform（0 にした）
 */
class RewrittenPass(val vertex: String, val fragment: String, val samplers: List<String>, val warnings: List<String>)

/**
 * Unity が OpenGL 向けに変換した GLSL を、別の環境（[ShaderTarget]）で使える GLSL に書き換える（設計書「変換シェーダーの本番の作り」）。
 *
 * - uniform はすべて定数か大域変数にする（Vulkan の GLSL は塊の外の uniform を許さない）。毎フレーム変わる Unity の入力は大域変数にして
 *   main の初めに入れ、決まった Unity の入力とマテリアルの値は定数にし、どれでもないものは 0 にする。Unity の uniform の塊の中身も同じく決める
 * - テクスチャのある 2D の欄だけ `sampler2D` に残す。テクスチャは画像の上の行が v = 0 で、sRGB の画像も値をそのまま持つ前提なので、
 *   読む関数を v を反転して読む関数に替え、sRGB の画像は読んだ値を線形に戻す。テクスチャの無い欄は既定の色、キューブマップは環境の色、
 *   3D・配列・整数のテクスチャは 0 にする
 * - 頂点の入力（`in_POSITION0` など）は環境の入力に当てる。足りない成分は (0, 0, 0, 1) で埋める
 * - main を `unity_main` にし、新しい main で「毎フレームの値を入れる → `unity_main` → 環境の最後の処理」を行う
 *
 * Unity の文章は 1 パス 100 KB を超えるので、宣言は行ごとに見て（宣言は 1 行に 1 つ）、名前は手で 1 度だけ拾う（正規表現で文章全体を何度も探すと遅いため）
 */
class UnityGlslRewriter(private val target: ShaderTarget) {

    fun rewrite(input: RewriteInput): RewrittenPass {
        val warnings = ArrayList<String>()
        val samplers = LinkedHashSet<String>()
        val vertex = Stage(ShaderStage.VERTEX, input.pass.vertex, input, warnings, samplers)
        val fragment = Stage(ShaderStage.FRAGMENT, input.pass.fragment, input, warnings, samplers)
        val missing = fragment.inputs - vertex.outputs
        if (missing.isNotEmpty()) throw ShaderRewriteException("画素の段の入力が頂点の段の出力にありません（${missing.sorted().joinToString()}）")
        return RewrittenPass(vertex.result, fragment.result, samplers.toList(), warnings.distinct())
    }

    private inner class Stage(
        private val stage: ShaderStage,
        source: String,
        private val input: RewriteInput,
        private val warnings: MutableList<String>,
        private val samplers: MutableSet<String>,
    ) {
        private var lines: MutableList<String> = source.split('\n').toMutableList()
        private val setup = StringBuilder()
        private val defines = StringBuilder()
        private val used = HashSet<String>()
        private var srgbUsed = false
        private var output: String? = null

        /** 画素の段の入力と、頂点の段の出力（Unity の文章で宣言したもの） */
        val inputs = HashSet<String>()
        val outputs = HashSet<String>()

        /** テクスチャの欄の型（宣言の順）。キューブマップの `<名前>_HDR` は、値が無ければ Unity の既定 (1, 1, 0, 0) にする */
        private val samplerTypes = LinkedHashMap<String, String>()

        val result: String

        init {
            checkNames(source)
            directives()
            findSamplers()
            blocks()
            uniforms()
            textures()
            if (stage == ShaderStage.VERTEX) vertexInputs() else fragmentOutput()
            varyings()
            if (stage == ShaderStage.FRAGMENT && input.flipFacing) mapLines { if (it.contains("gl_FrontFacing")) FRONT_FACING.replace(it, "(!gl_FrontFacing)") else it }
            renameMain()
            result = assemble()
        }

        /** 行ごとに替える。null を返した行は消す */
        private inline fun mapLines(transform: (String) -> String?) {
            val out = ArrayList<String>(lines.size)
            for (line in lines) transform(line)?.let { out += it }
            lines = out
        }

        /** 前置きと書き換えで使う名前が Unity の文章に無いか */
        private fun checkNames(source: String) {
            val clash = sortedSetOf<String>()
            // 名前を全部切り出すと遅いので、前置きの名前の頭の文字で先に絞る
            val heads = target.reservedNames.mapTo(hashSetOf('k', 'u')) { it[0] }
            forEachIdentifier(source) { start, end ->
                if (source[start] in heads) {
                    val word = source.substring(start, end)
                    if (word in target.reservedNames || word.startsWith("keshin") || word == "unity_main") clash += word
                }
            }
            if (clash.isNotEmpty()) throw ShaderRewriteException("前置きの名前と同じ名前があります（${clash.joinToString()}）")
        }

        /** `#version` と `#extension` を外す（`#version` は組み立てるときに書く） */
        private fun directives() {
            val first = lines.indexOfFirst { it.isNotBlank() }
            if (first < 0 || !VERSION.matches(lines[first])) throw ShaderRewriteException("${name()}の段が #version で始まっていません")
            lines.removeAt(first)
            mapLines { line ->
                if (!line.trimStart().startsWith("#")) return@mapLines line
                if (VERSION.matches(line)) throw ShaderRewriteException("${name()}の段に #version が 2 つあります")
                if (EXTENSION.matches(line)) null else line
            }
        }

        private fun findSamplers() {
            for (line in lines) {
                if (!line.contains("sampler")) continue
                val m = SAMPLER.matchEntire(line) ?: continue
                val (type, name) = m.destructured
                if (samplerTypes.put(name, type) != null) throw ShaderRewriteException("テクスチャ $name が 2 回宣言されています")
                if (input.textures[name] != null && type != "sampler2D") throw ShaderRewriteException("テクスチャのある欄 $name が 2D ではありません（$type）")
            }
        }

        /** Unity の uniform の塊（VRChat の Light Volumes など）。中身を塊の外の uniform と同じく決める（[declare]） */
        private fun blocks() {
            val out = ArrayList<String>(lines.size)
            var i = 0
            while (i < lines.size) {
                val line = lines[i]
                val m = if (line.contains("uniform") && line.contains("{")) BLOCK_START.matchEntire(line) else null
                if (m == null) {
                    out += line
                    i++
                    continue
                }
                var j = i + 1
                while (j < lines.size && !BLOCK_END.matches(lines[j])) j++
                if (j == lines.size) throw ShaderRewriteException("uniform の塊 ${m.groupValues[1]} が閉じていません")
                for (k in i + 1 until j) {
                    if (lines[k].isBlank()) continue
                    val member = MEMBER.matchEntire(lines[k]) ?: throw ShaderRewriteException("uniform の塊 ${m.groupValues[1]} の中を読めません（${lines[k].trim()}）")
                    val (type, name, length) = member.destructured
                    out += declare(type, name, length.toIntOrNull())
                }
                i = j + 1
            }
            lines = out
        }

        /** 塊の外の uniform（テクスチャは [textures] で扱う）。読めない書き方の uniform があれば書き換えない */
        private fun uniforms() {
            mapLines { line ->
                // #define UNITY_UNIFORM uniform のような前処理の行は数えない
                if (!line.contains("uniform") || line.trimStart().startsWith("#") || !UNIFORM_WORD.containsMatchIn(line)) return@mapLines line
                val m = UNIFORM.matchEntire(line)
                when {
                    m != null && !SAMPLER_TYPE.matches(m.groupValues[1]) -> declare(m.groupValues[1], m.groupValues[2], m.groupValues[3].toIntOrNull())
                    SAMPLER.matches(line) -> line
                    else -> throw ShaderRewriteException("扱えない uniform の書き方です（${line.trim()}）")
                }
            }
        }

        /** uniform 1 つの代わりの宣言。毎フレームの値は大域変数、決まった値とマテリアルの値は定数、どれでもなければ 0 の定数 */
        private fun declare(type: String, name: String, length: Int?): String {
            when (val b = target.builtin(name)) {
                is Builtin.Dynamic -> {
                    setup.append("    ").append(b.assign).append('\n')
                    return "$type $name${if (length != null) "[$length]" else ""};"
                }
                is Builtin.Constant -> return constant(type, name, length, b.elements)
                null -> {}
            }
            val value = input.values[name]
            if (value != null && length == null && !MATRIX.matches(type)) return constant(type, name, null, listOf(value))
            if (value == null && name.endsWith("_HDR") && samplerTypes[name.removeSuffix("_HDR")] == "samplerCube") {
                return constant(type, name, length, listOf(floatArrayOf(1f, 1f, 0f, 0f)))
            }
            // Unity が使わない欄に付ける名前（Xhlslcc_UnusedX_…）と Unity の入力は、0 にしても記録に出さない
            if (value != null || !(name.startsWith("Xhlslcc_UnusedX") || target.isUnityInput(name))) warnings += name
            return constant(type, name, length, null)
        }

        /**
         * テクスチャの欄と、それを読む関数。宣言は目印にしておき、欄の名前が出てくるところを 1 度に拾って、どれも読む関数の最初の引数であることを確かめる。
         * テクスチャのある欄は、読む関数を v を反転するもの（と、sRGB なら線形に戻すもの）に替え、無い欄は呼び出しを値に替えて宣言を消す
         */
        private fun textures() {
            if (samplerTypes.isEmpty()) return
            mapLines { line -> if (line.contains("sampler")) SAMPLER.matchEntire(line)?.let { "\u0000${it.groupValues[2]}\u0000" } ?: line else line }
            val text = lines.joinToString("\n")
            // 欄の名前の出どころ（呼び出しの始まりと関数の名前）
            class Call(val start: Int, val fn: String, val name: String)
            val calls = ArrayList<Call>()
            val heads = samplerTypes.keys.mapTo(HashSet()) { it[0] }
            forEachIdentifier(text) { start, end ->
                if (text[start] !in heads) return@forEachIdentifier
                val name = text.substring(start, end)
                if (name !in samplerTypes) return@forEachIdentifier
                if (start > 0 && text[start - 1] == '\u0000') return@forEachIdentifier
                var k = start - 1
                while (k >= 0 && text[k].isWhitespace()) k--
                if (k < 0 || text[k] != '(') throw ShaderRewriteException("テクスチャ $name を読む関数のほかの使い方があります")
                k--
                while (k >= 0 && text[k].isWhitespace()) k--
                val fnEnd = k + 1
                while (k >= 0 && isIdentifierPart(text[k])) k--
                if (fnEnd == k + 1) throw ShaderRewriteException("テクスチャ $name を読む関数のほかの使い方があります")
                calls += Call(k + 1, text.substring(k + 1, fnEnd), name)
            }
            val sb = StringBuilder(text)
            // 後ろから替える（呼び出しの中の呼び出しも替えるため）
            for (c in calls.asReversed()) {
                val end = callEnd(sb, c.start + c.fn.length)
                val bound = input.textures[c.name]
                val replacement = if (bound != null) bound(c.name, bound, c.fn, sb.substring(c.start, end)) else fallback(samplerTypes.getValue(c.name), c.name, c.fn)
                sb.replace(c.start, end, replacement)
            }
            lines = MARK.replace(sb) { m ->
                val name = m.groupValues[1]
                if (input.textures[name] != null) {
                    samplers += name
                    "uniform sampler2D $name;"
                } else {
                    ""
                }
            }.split('\n').toMutableList()
        }

        /** テクスチャのある欄の呼び出し [call] の代わり */
        private fun bound(name: String, texture: BoundTexture, fn: String, call: String): String = when (fn) {
            in SAMPLE_FUNCTIONS -> {
                used += fn
                if (texture.srgb) {
                    srgbUsed = true
                    "keshin_srgb(keshin_$call)"
                } else {
                    "keshin_$call"
                }
            }
            "textureSize" -> call
            "textureQueryLevels" -> texture.levels.toString()
            else -> throw ShaderRewriteException("テクスチャ $name を $fn で読んでいます（扱っていない読み方）")
        }

        /** テクスチャの無い欄の呼び出しの代わりの値 */
        private fun fallback(type: String, name: String, fn: String): String {
            val dims3 = type.contains("3D") || type.contains("Array")
            return when (fn) {
                "textureSize" -> if (dims3) "ivec3(1)" else "ivec2(1)"
                "textureQueryLevels" -> "1"
                in SAMPLE_FUNCTIONS -> when {
                    type == "samplerCube" -> target.cubeColor
                    type.startsWith("isampler") -> "ivec4(0)"
                    type.startsWith("usampler") -> "uvec4(0u)"
                    type.endsWith("Shadow") -> "1.0"
                    type == "sampler2D" -> {
                        val d = input.defaults[name] ?: throw ShaderRewriteException("テクスチャ $name はマテリアルの欄にありません")
                        "vec4(${f(d.r)}, ${f(d.g)}, ${f(d.b)}, ${f(d.a)})"
                    }
                    else -> "vec4(0.0)"
                }
                else -> throw ShaderRewriteException("テクスチャ $name を $fn で読んでいます（扱っていない読み方）")
            }
        }

        /** 頂点の入力を、環境の入力の式にする */
        private fun vertexInputs() {
            mapLines { line ->
                val t = line.trimStart()
                if (!t.startsWith("in ") && !t.startsWith("in\t") && !t.startsWith("layout")) return@mapLines line
                val m = INPUT.matchEntire(line) ?: return@mapLines line
                val (type, name) = m.destructured
                if (!name.startsWith("in_")) throw ShaderRewriteException("頂点の入力 $name は Unity の名前ではありません")
                val n = VECTOR_SIZE[type] ?: throw ShaderRewriteException("頂点の入力 $name の型 $type は扱っていません")
                val given = target.vertexInput(name)
                defines.append("#define ").append(name).append(' ').append(given?.let { cast(it, type, n) } ?: zero(type)).append('\n')
                null
            }
        }

        /** 画素の段の出力（場所 0 の vec4 が 1 つ）。ほかの書き方なら書き換えない */
        private fun fragmentOutput() {
            val outs = lines.filter { it.trimStart().startsWith("layout") && it.contains("out") }.mapNotNull { OUTPUT.matchEntire(it) }
            if (outs.size != 1 || outs[0].groupValues[1] != "0" || outs[0].groupValues[2] != "vec4") {
                throw ShaderRewriteException("画素の段の出力が場所 0 の vec4 1 つではありません（${outs.size} 個）")
            }
            output = outs[0].groupValues[3]
        }

        /** 段の間を渡す変数の名前（画素の段の入力が頂点の段の出力にあるかを確かめる） */
        private fun varyings() {
            for (line in lines) {
                val t = line.trimStart()
                if (VARYING_START.none { t.startsWith(it) }) continue
                val m = VARYING.matchEntire(line) ?: continue
                val name = m.groupValues[4]
                if (m.groupValues[2] == "in") inputs += name else outputs += name
            }
            if (stage == ShaderStage.VERTEX && inputs.isNotEmpty()) throw ShaderRewriteException("頂点の段に Unity の名前でない入力があります（${inputs.sorted().joinToString()}）")
        }

        private fun renameMain() {
            var count = 0
            mapLines { line ->
                if (!line.contains("main")) return@mapLines line
                val m = MAIN.find(line) ?: return@mapLines line
                count++
                line.replaceRange(m.range, "void unity_main()")
            }
            if (count != 1) throw ShaderRewriteException("${name()}の段の main が $count 個あります")
        }

        private fun assemble(): String {
            val sb = StringBuilder()
            sb.append("#version ").append(target.version).append('\n')
            sb.append(target.prelude(stage).trimEnd()).append("\n\n")
            if (srgbUsed) sb.append(SRGB_FUNCTION)
            for (fn in listOf("texture", "textureLod", "textureGrad", "texelFetch")) {
                if (fn !in used) continue
                sb.append(SAMPLE_HELPERS.getValue(fn))
                if (fn == "texture" && stage == ShaderStage.FRAGMENT) sb.append(TEXTURE_BIAS_HELPER)
            }
            sb.append(defines)
            var end = lines.size
            while (end > 0 && lines[end - 1].isBlank()) end--
            for (i in 0 until end) sb.append(lines[i]).append('\n')
            sb.append('\n')
            sb.append("void keshin_setup() {\n").append(setup).append("}\n\n")
            sb.append("void main() {\n    keshin_setup();\n    unity_main();\n")
            for (line in target.epilogue(stage, output).trimEnd().lines()) sb.append("    ").append(line).append('\n')
            sb.append("}\n")
            return sb.toString()
        }

        /** 定数の宣言。[elements] が null なら 0。配列なら要素ごと */
        private fun constant(type: String, name: String, length: Int?, elements: List<FloatArray>?): String {
            if (length == null) return "const $type $name = ${literal(type, elements?.firstOrNull())};"
            val items = (0 until length).joinToString(", ") { literal(type, elements?.getOrNull(it)) }
            return "const $type $name[$length] = $type[$length]($items);"
        }

        private fun name() = if (stage == ShaderStage.VERTEX) "頂点" else "画素"
    }

    private companion object {
        val VERSION = Regex("""^\s*#\s*version\b.*$""")
        val EXTENSION = Regex("""^\s*#\s*extension\b.*$""")
        const val QUALIFIER = """(?:(?:highp|mediump|lowp)[ \t]+)?"""
        val BLOCK_START = Regex("""[ \t]*(?:UNITY_BINDING\(\d+\)[ \t]+|layout\([^)]*\)[ \t]+)?uniform[ \t]+(\w+)[ \t]*\{[ \t]*""")
        val BLOCK_END = Regex("""[ \t]*\}[ \t]*;[ \t]*""")
        val MEMBER = Regex("""\s*(?:UNITY_UNIFORM\s+)?$QUALIFIER(\w+)\s+(\w+)\s*(?:\[\s*(\d+)\s*\])?\s*;\s*""")
        val UNIFORM = Regex("""[ \t]*(?:UNITY_UNIFORM[ \t]+)?uniform[ \t]+$QUALIFIER(\w+)[ \t]+(\w+)[ \t]*(?:\[[ \t]*(\d+)[ \t]*\])?[ \t]*;[ \t]*""")
        val UNIFORM_WORD = Regex("""\buniform\b""")
        val SAMPLER_TYPE = Regex("""[iu]?sampler\w+""")
        val SAMPLER = Regex("""[ \t]*(?:UNITY_LOCATION\(\d+\)[ \t]+|layout\([^)]*\)[ \t]+)?uniform[ \t]+$QUALIFIER([iu]?sampler\w+)[ \t]+(\w+)[ \t]*;[ \t]*""")
        val INPUT = Regex("""[ \t]*(?:layout\([^)]*\)[ \t]+)?in[ \t]+$QUALIFIER(\w+)[ \t]+(\w+)[ \t]*;[ \t]*""")
        val OUTPUT = Regex("""[ \t]*layout\([ \t]*location[ \t]*=[ \t]*(\d+)[ \t]*\)[ \t]*out[ \t]+$QUALIFIER(\w+)[ \t]+(\w+)[ \t]*;[ \t]*""")
        val VARYING = Regex("""[ \t]*((?:(?:flat|noperspective|smooth|centroid)[ \t]+)*)(in|out)[ \t]+$QUALIFIER(\w+)[ \t]+(\w+)[ \t]*(?:\[[ \t]*\d+[ \t]*\])?[ \t]*;[ \t]*""")
        val VARYING_START = listOf("in ", "in\t", "out ", "out\t", "flat", "noperspective", "smooth", "centroid")
        val MAIN = Regex("""\bvoid[ \t]+main[ \t]*\([ \t]*(?:void[ \t]*)?\)""")
        val FRONT_FACING = Regex("""\bgl_FrontFacing\b""")

        /** テクスチャの宣言の目印 */
        val MARK = Regex("\u0000(\\w+)\u0000")

        val SAMPLE_FUNCTIONS = setOf("texture", "textureLod", "textureGrad", "texelFetch")

        val VECTOR_SIZE = mapOf("float" to 1, "vec2" to 2, "vec3" to 3, "vec4" to 4)

        /** v を反転して読む関数（テクスチャは画像の上の行が v = 0、Unity は下の行が v = 0） */
        val SAMPLE_HELPERS = mapOf(
            "texture" to "vec4 keshin_texture(sampler2D s, vec2 p) { return texture(s, vec2(p.x, 1.0 - p.y)); }\n",
            "textureLod" to "vec4 keshin_textureLod(sampler2D s, vec2 p, float lod) { return textureLod(s, vec2(p.x, 1.0 - p.y), lod); }\n",
            "textureGrad" to "vec4 keshin_textureGrad(sampler2D s, vec2 p, vec2 dx, vec2 dy) { return textureGrad(s, vec2(p.x, 1.0 - p.y), vec2(dx.x, -dx.y), vec2(dy.x, -dy.y)); }\n",
            "texelFetch" to "vec4 keshin_texelFetch(sampler2D s, ivec2 p, int lod) { return texelFetch(s, ivec2(p.x, textureSize(s, lod).y - 1 - p.y), lod); }\n",
        )

        /** ミップマップの段をずらす読み方は画素の段にしか無い */
        const val TEXTURE_BIAS_HELPER = "vec4 keshin_texture(sampler2D s, vec2 p, float bias) { return texture(s, vec2(p.x, 1.0 - p.y), bias); }\n"

        /** sRGB の画像から読んだ値を線形に戻す */
        const val SRGB_FUNCTION = """vec4 keshin_srgb(vec4 c) {
    vec3 lo = c.rgb / 12.92;
    vec3 hi = pow((c.rgb + 0.055) / 1.055, vec3(2.4));
    return vec4(mix(hi, lo, vec3(lessThanEqual(c.rgb, vec3(0.04045)))), c.a);
}
"""

        fun isIdentifierPart(c: Char) = c == '_' || c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9'

        /** 文章の中の名前（英字か _ で始まり、英数字と _ が続くもの）の始まりと終わり。数の中の文字（1e5f の e5f など）は拾わない */
        inline fun forEachIdentifier(text: CharSequence, action: (start: Int, end: Int) -> Unit) {
            var i = 0
            val n = text.length
            while (i < n) {
                val c = text[i]
                if (isIdentifierPart(c)) {
                    var j = i + 1
                    while (j < n && isIdentifierPart(text[j])) j++
                    if (c !in '0'..'9') action(i, j)
                    i = j
                } else {
                    i++
                }
            }
        }

        /** 呼び出しの閉じ括弧の次の位置。[from] は関数の名前の直後 */
        fun callEnd(text: CharSequence, from: Int): Int {
            var i = from
            while (i < text.length && text[i] != '(') i++
            var depth = 0
            while (i < text.length) {
                when (text[i]) {
                    '(' -> depth++
                    ')' -> if (--depth == 0) return i + 1
                }
                i++
            }
            throw ShaderRewriteException("括弧が閉じていません")
        }

        /** 浮動小数の書き方（GLSL の小数として読める形） */
        fun f(v: Float): String {
            if (!v.isFinite()) throw ShaderRewriteException("数でない値があります")
            if (v == Math.rint(v.toDouble()).toFloat() && kotlin.math.abs(v) < 1e7f) return v.toLong().toString() + ".0"
            return v.toString()
        }

        /** [type] の値の書き方。[value] が null なら 0 */
        fun literal(type: String, value: FloatArray?): String {
            if (value == null) {
                val m = VECTOR.matchEntire(type)
                if (m != null) return "$type(" + when (m.groupValues[1]) { "i" -> "0"; "u" -> "0u"; "b" -> "false"; else -> "0.0" } + ")"
            }
            val v = value ?: FloatArray(0)
            fun c(i: Int) = v.getOrElse(i) { 0f }
            return when (type) {
                "float" -> f(c(0))
                "int" -> Math.round(c(0)).toString()
                "uint" -> maxOf(0L, Math.round(c(0).toDouble())).toString() + "u"
                "bool" -> (c(0) != 0f).toString()
                else -> {
                    val m = VECTOR.matchEntire(type)
                    if (m != null) {
                        val n = m.groupValues[2].toInt()
                        val items = (0 until n).joinToString(", ") { i ->
                            when (m.groupValues[1]) {
                                "i" -> Math.round(c(i)).toString()
                                "u" -> maxOf(0L, Math.round(c(i).toDouble())).toString() + "u"
                                "b" -> (c(i) != 0f).toString()
                                else -> f(c(i))
                            }
                        }
                        "$type($items)"
                    } else if (MATRIX.matches(type)) {
                        if (value != null) throw ShaderRewriteException("行列の uniform に値は入れられません")
                        "$type(0.0)"
                    } else {
                        throw ShaderRewriteException("uniform の型 $type は扱っていません")
                    }
                }
            }
        }

        val VECTOR = Regex("""([ibu]?)vec([234])""")
        val MATRIX = Regex("""mat[234](x[234])?""")

        fun zero(type: String): String = literal(type, null)

        /** 環境の入力を [type]（成分 [n] 個）にする。足りない成分は (0, 0, 0, 1) で埋める */
        fun cast(input: VertexInput, type: String, n: Int): String {
            val swizzle = "xyzw"
            return when {
                input.components == n -> "(${input.expression})"
                input.components > n -> "(${input.expression}).${swizzle.substring(0, n)}"
                else -> {
                    val fill = (input.components until n).joinToString(", ") { if (it == 3) "1.0" else "0.0" }
                    "$type(${input.expression}, $fill)"
                }
            }
        }
    }
}
