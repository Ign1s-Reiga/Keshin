package net.reiga7953.keshin.model

/**
 * 書き出しのときにアバターのマテリアルのシェーダーを変換したもの（設計書「変換シェーダー」。`shaders.json` と `shaders/<番号>.glsl`）。
 * GLSL は Unity が OpenGL 向けに変換したままで、Minecraft で使うための書き換えは読み込んだ側が行う。
 * 変換シェーダーの無いマテリアルは Mod 独自のシェーダーで描く
 */
class ConvertedShaders(
    val programs: List<ShaderProgram>,
    /** glTF のマテリアルの番号ごと。変換シェーダーの無いマテリアルは null */
    val materials: List<MaterialShader?>,
    /** 配布の表示（変換したシェーダーの著作権の表示など） */
    val notices: List<String>,
) {
    val isEmpty: Boolean get() = programs.isEmpty()

    /** マテリアル（番号）の変換シェーダー。無ければ null */
    operator fun get(material: Int): MaterialShader? = materials.getOrNull(material)

    /**
     * 変換シェーダーが使う画像のうち、[used]（Mod 独自のマテリアルが使う画像）に無いもの。
     * テクスチャのメモリの上限は、Mod 独自が使う画像とこれとで別に数える（Mod 独自で描くあいだは読み込まなくてよいため）
     */
    fun onlyImages(used: Set<Int>): Set<Int> = materials.asSequence().filterNotNull().flatMap { it.textures.values.asSequence() }.map { it.image }.filter { it !in used }.toSet()

    companion object {
        val EMPTY = ConvertedShaders(emptyList(), emptyList(), emptyList())
    }
}

/** シェーダーとキーワードの組 1 つ。マテリアルの値の違うものは同じプログラムを使う */
class ShaderProgram(
    /** 元のシェーダーの名前（lilToon は lilToonMulti に写したあとの名前） */
    val shader: String,
    val keywords: List<String>,
    /** 2D テクスチャの欄ごとの、テクスチャが無いときの色（Unity の既定のテクスチャ） */
    val defaults: Map<String, DefaultTexture>,
    /** 描く順のパス */
    val passes: List<ShaderPassSource>,
)

/** パス 1 つの GLSL（Unity が OpenGL 向けに変換したもの。頂点と画素の段が `#ifdef VERTEX`・`#ifdef FRAGMENT` で分かれている） */
class ShaderPassSource(val name: String, val source: String)

/**
 * Unity の既定のテクスチャを、シェーダーが読んだときの値。
 * Unity 2022.3（リニア色空間、Direct3D 11）で測った値で、説明書の値とは違う（black と red のアルファは 0、gray は sRGB の 127、bump のアルファは 1）。
 * sRGB のテクスチャは 8 ビットの画素の色だけをリニアに戻している（アルファは戻さない）。
 * 知らない名前と空の名前は、Unity では sRGB の 128 の灰色になる。ここでは gray と同じに扱う（差はリニアで 0.004）
 */
enum class DefaultTexture(val json: String, val r: Float, val g: Float, val b: Float, val a: Float) {
    WHITE("white", 1f, 1f, 1f, 1f),
    BLACK("black", 0f, 0f, 0f, 0f),
    GRAY("gray", srgbToLinear(127), srgbToLinear(127), srgbToLinear(127), 127f / 255f),
    BUMP("bump", 127f / 255f, 127f / 255f, 1f, 1f),
    RED("red", 1f, 0f, 0f, 0f),
}

/** 8 ビットの sRGB の値をリニアに戻す */
private fun srgbToLinear(v: Int): Float {
    val c = v / 255.0
    return (if (c <= 0.04045) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)).toFloat()
}

/** マテリアル 1 つの変換シェーダー */
class MaterialShader(
    /** [ConvertedShaders.programs] の番号 */
    val program: Int,
    /** Unity の描く順番（renderQueue。0〜5000。小さいものから描き、2500 より大きいものは半透明として不透明のあとに描く） */
    val queue: Int,
    /**
     * 書き出しで頂点の UV（TEXCOORD_0）に焼き込んだ拡大・ずらし（Unity の `_ST` と同じ並びで、拡大 U・V、ずらし U・V）。
     * glTF の UV を (u, 1 − v) に戻してから、ずらしを引いて拡大で割ると Unity のメッシュの UV になる。null なら焼き込んでいない
     */
    val uv: FloatArray?,
    /** プログラムのパスと同じ並びの描き方（lilToon は裏面や混ぜ方をマテリアルの欄で決める） */
    val passes: List<PassState>,
    /** GLSL の uniform の名前ごとの値（1〜4 個。色は線形にしてある。テクスチャの `_ST` なども入る） */
    val values: Map<String, FloatArray>,
    /** 2D テクスチャの欄ごとのテクスチャ。無い欄は [ShaderProgram.defaults] の色 */
    val textures: Map<String, ShaderTexture>,
)

class PassState(val cull: CullMode, val blend: BlendState?, val zWrite: Boolean)

enum class CullMode(val json: String) { OFF("off"), FRONT("front"), BACK("back") }

/** 色の混ぜ方（Unity の BlendMode。色とアルファを別に決める）。無ければ混ぜずに上書きする */
class BlendState(val src: BlendFactor, val dst: BlendFactor, val srcAlpha: BlendFactor, val dstAlpha: BlendFactor)

enum class BlendFactor(val json: String) {
    ZERO("zero"),
    ONE("one"),
    DST_COLOR("dstColor"),
    SRC_COLOR("srcColor"),
    ONE_MINUS_DST_COLOR("oneMinusDstColor"),
    SRC_ALPHA("srcAlpha"),
    ONE_MINUS_SRC_COLOR("oneMinusSrcColor"),
    DST_ALPHA("dstAlpha"),
    ONE_MINUS_DST_ALPHA("oneMinusDstAlpha"),
    SRC_ALPHA_SATURATE("srcAlphaSaturate"),
    ONE_MINUS_SRC_ALPHA("oneMinusSrcAlpha"),
}

/** テクスチャ 1 枚（glTF の images の番号と、読み方。[mipmaps] は Unity のテクスチャがミップマップを持っていたか） */
class ShaderTexture(val image: Int, val srgb: Boolean, val wrapU: TextureWrap, val wrapV: TextureWrap, val filter: TextureFilter, val mipmaps: Boolean)

enum class TextureWrap(val json: String) { REPEAT("repeat"), CLAMP("clamp"), MIRROR("mirror"), MIRROR_ONCE("mirrorOnce") }

enum class TextureFilter(val json: String) { POINT("point"), BILINEAR("bilinear"), TRILINEAR("trilinear") }
