package net.reiga7953.keshin.shader

import net.reiga7953.keshin.model.Avatar
import net.reiga7953.keshin.model.BlendFactor
import net.reiga7953.keshin.model.CullMode
import net.reiga7953.keshin.model.PassState
import net.reiga7953.keshin.model.ShaderTexture
import net.reiga7953.keshin.texture.TextureScale

/**
 * 変換シェーダーのマテリアルのパス 1 つ。Mod はこれから描き方（パイプライン）を作り、[input] を [target] で書き換えて使う。
 * [textures] は書き換えた GLSL に残る 2D の欄ごとのテクスチャ（[RewrittenPass.samplers] はこの一部）
 */
class ConvertedPass(
    val material: Int,
    /** プログラムのパスの番号（描く順） */
    val index: Int,
    val name: String,
    val queue: Int,
    val state: PassState,
    val input: RewriteInput,
    val target: MinecraftShaderTarget,
    val textures: Map<String, ShaderTexture>,
) {
    /** 書き換えた結果を見分ける名前（同じなら同じ GLSL。描き方は [state] で別に見分ける） */
    val digest: String by lazy { input.digest(target) }

    /** 三角形の向きを逆にして描くか（表を消すパス。裏を消すことしかできないため） */
    val flipWinding: Boolean get() = state.cull == CullMode.FRONT

    /** 色を混ぜるか。色が One・Zero の混ぜ方はアルファだけを混ぜるもので、Minecraft は画面のアルファを使わないので混ぜないとみなす */
    val blends: Boolean get() = state.blend.let { it != null && !(it.src == BlendFactor.ONE && it.dst == BlendFactor.ZERO) }

    fun rewrite(): RewrittenPass = UnityGlslRewriter(target).rewrite(input)
}

/**
 * アバターの変換シェーダーを、マテリアルとパスごとの書き換えの元にする（設計書「変換シェーダーの本番の作り」）。
 * 同じプログラムのパスは 1 度だけ分けて（[UnityPass]）マテリアルの間で使い回す。
 * [maxTextureSize] は描く側がテクスチャを縮める 1 辺の上限で、`_TexelSize` とミップマップの段の数を縮めたあとの大きさにする
 */
class ConvertedPasses(private val avatar: Avatar, private val maxTextureSize: Int = Int.MAX_VALUE) {
    private val shaders = avatar.shaders

    /** プログラムとパスごとに分けた GLSL。分けられなかったものは理由 */
    private val parsed: List<List<Result<UnityPass>>> = shaders.programs.map { p -> p.passes.map { runCatching { UnityPass(it.source) } } }

    /**
     * マテリアル（番号）のパス。変換シェーダーが無ければ null。プログラムのパスのどれかが分けられなければ
     * [ShaderRewriteException] を投げる（そのマテリアルは Mod 独自で描く）
     */
    fun of(material: Int): List<ConvertedPass>? {
        val m = shaders[material] ?: return null
        val program = shaders.programs[m.program]
        val values = HashMap(m.values)
        val bound = HashMap<String, BoundTexture>()
        for ((name, t) in m.textures) {
            val image = avatar.images.getOrNull(t.image) ?: throw ShaderRewriteException("テクスチャ $name の画像 ${t.image} がありません")
            val (w, h) = TextureScale.fit(image.width, image.height, maxTextureSize)
            bound[name] = BoundTexture(t.srgb, if (t.mipmaps) mipLevels(w, h) else 1)
            if (values.containsKey(name + "_TexelSize")) values[name + "_TexelSize"] = floatArrayOf(1f / w, 1f / h, w.toFloat(), h.toFloat())
        }
        return program.passes.indices.map { i ->
            val pass = parsed[m.program][i].getOrElse { throw it as? ShaderRewriteException ?: ShaderRewriteException(it.toString()) }
            val state = m.passes[i]
            val blend = state.blend
            val premultiplied = blend != null && blend.src == BlendFactor.ONE && blend.dst == BlendFactor.ONE_MINUS_SRC_ALPHA
            ConvertedPass(
                material = material,
                index = i,
                name = program.passes[i].name,
                queue = m.queue,
                state = state,
                input = RewriteInput(pass, values, bound, program.defaults, flipFacing = state.cull == CullMode.FRONT),
                target = MinecraftShaderTarget(premultiplied),
                textures = m.textures,
            )
        }
    }

    companion object {
        /** 1 × 1 の手前までの段を含めたミップマップの段の数（短い辺が 1 になるまで。Mod のテクスチャと同じ） */
        fun mipLevels(width: Int, height: Int): Int = 32 - Integer.numberOfLeadingZeros(maxOf(1, minOf(width, height)))
    }
}
