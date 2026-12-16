package net.reiga7953.keshin.shader

import java.security.MessageDigest

/** 書き換えられない GLSL（その書き方を扱っていない）。そのマテリアルは Mod 独自のシェーダーで描く */
class ShaderRewriteException(message: String) : RuntimeException(message)

enum class ShaderStage { VERTEX, FRAGMENT }

/**
 * Unity が OpenGL 向けに変換したパス 1 つ（設計書「変換シェーダー」）。頂点と画素の段が `#ifdef VERTEX`・`#ifdef FRAGMENT` で分かれ、
 * それぞれ `#endif` で閉じている。ほかの段（幾何・テッセレーション）があれば拒む
 */
class UnityPass(source: String) {
    val vertex: String
    val fragment: String

    init {
        val lines = source.replace("\r\n", "\n").split('\n')
        for (line in lines) {
            if (OTHER_STAGE.matches(line.trim())) throw ShaderRewriteException("頂点と画素のほかの段があります（${line.trim()}）")
        }
        val v = single(lines, "#ifdef VERTEX")
        val f = single(lines, "#ifdef FRAGMENT")
        if (v > f) throw ShaderRewriteException("画素の段が頂点の段より前にあります")
        if (lines.subList(0, v).any { it.isNotBlank() }) throw ShaderRewriteException("#ifdef VERTEX の前に文があります")
        vertex = body(lines.subList(v + 1, f), "頂点")
        fragment = body(lines.subList(f + 1, lines.size), "画素")
    }

    /** 2 つの段の SHA-256（小文字 16 進）。書き換えた結果を見分ける名前に使う */
    val digest: String by lazy {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(vertex.toByteArray(Charsets.UTF_8))
        md.update(0)
        md.update(fragment.toByteArray(Charsets.UTF_8))
        md.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        val OTHER_STAGE = Regex("""#ifdef\s+(GEOMETRY|HULL|DOMAIN|TESSELLATION\w*)\b.*""")

        fun single(lines: List<String>, marker: String): Int {
            val found = lines.indices.filter { lines[it].trim() == marker }
            if (found.size != 1) throw ShaderRewriteException("$marker が ${found.size} 個あります")
            return found[0]
        }

        /** 段の中身。最後の `#endif`（段を閉じるもの）を外す */
        fun body(lines: List<String>, stage: String): String {
            var end = lines.size
            while (end > 0 && lines[end - 1].isBlank()) end--
            if (end == 0 || lines[end - 1].trim() != "#endif") throw ShaderRewriteException("${stage}の段が #endif で閉じていません")
            return lines.subList(0, end - 1).joinToString("\n")
        }
    }
}

/**
 * 書き換えた GLSL を使う環境（Minecraft 26.2 なら [MinecraftShaderTarget]）。
 * [UnityGlslRewriter] は環境に依らない書き換えを行い、前置き・Unity の入力の値・最後の処理をここから受け取る
 */
interface ShaderTarget {
    /** 書き換えた結果を見分ける名前に入れる、この環境と作り方の版 */
    val id: String

    /** `#version` の版 */
    val version: Int

    /** 段の頭（`#version` の直後）に置く宣言と関数 */
    fun prelude(stage: ShaderStage): String

    /** 前置きが使う名前。Unity の文章に同じ名前があれば書き換えない */
    val reservedNames: Set<String>

    /** Unity が入れる uniform（マテリアルの欄でないもの）の値。この環境が決めないものは null */
    fun builtin(name: String): Builtin?

    /** マテリアルの値の無い uniform のうち、Unity が入れるもの（0 にして記録に出さない）か */
    fun isUnityInput(name: String): Boolean

    /** Unity の頂点の入力（`in_POSITION0` など）に当てるもの。無ければ null（0 にする） */
    fun vertexInput(name: String): VertexInput?

    /** キューブマップ（反射）を読んだ値の代わりの式（vec4） */
    val cubeColor: String

    /** 新しい main の、Unity の main のあとに行う処理。画素の段では [output] が Unity の出力の変数 */
    fun epilogue(stage: ShaderStage, output: String?): String
}

/** Unity が入れる uniform の値 */
sealed interface Builtin {
    /** 決まった値。配列なら要素ごと（足りない要素は 0） */
    class Constant(val elements: List<FloatArray>) : Builtin {
        constructor(vararg values: Float) : this(listOf(values))
    }

    /** 毎フレーム決まる値。[assign] は、同じ名前の大域変数に値を入れる文（main の初めに行う） */
    class Dynamic(val assign: String) : Builtin
}

/** 頂点の入力に当てる式と、その成分の数 */
class VertexInput(val expression: String, val components: Int)
