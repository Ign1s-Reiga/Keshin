package net.reiga7953.keshin.mod.client.render

import com.mojang.blaze3d.GpuFormat
import com.mojang.blaze3d.PrimitiveTopology
import com.mojang.blaze3d.pipeline.BindGroupLayout
import com.mojang.blaze3d.pipeline.BlendFunction
import com.mojang.blaze3d.pipeline.ColorTargetState
import com.mojang.blaze3d.pipeline.DepthStencilState
import com.mojang.blaze3d.pipeline.RenderPipeline
import com.mojang.blaze3d.platform.CompareOp
import com.mojang.blaze3d.preprocessor.GlslPreprocessor
import com.mojang.blaze3d.shaders.ShaderSource
import com.mojang.blaze3d.shaders.ShaderType
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.VertexFormat
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.resources.Identifier
import net.reiga7953.keshin.mod.KeshinMod
import net.reiga7953.keshin.model.BlendFactor
import net.reiga7953.keshin.model.CullMode
import net.reiga7953.keshin.shader.ConvertedPass
import net.reiga7953.keshin.shader.MinecraftShaderTarget
import net.reiga7953.keshin.shader.ShaderRewriteException
import java.security.MessageDigest
import com.mojang.blaze3d.platform.BlendFactor as GlBlendFactor

/**
 * 変換シェーダーのパイプライン（設計書「変換シェーダーの本番の作り」）。
 *
 * - 書き換えた GLSL（[ConvertedPass.digest]）と描き方が同じものは 1 つにまとめ、プレイヤーをまたいで使い回す
 * - 作るのは重い（lilToon の 1 パスで 100 ms を超える）ので、フレームの初めに 1 つずつ作る（[compileNext]）。作ったものだけを描く
 * - 書き換えた GLSL は大きいので持たず、作るときに書き換える。バニラの include は Minecraft の GlslPreprocessor で展開する
 * - パイプラインの置き場が空になったら（[onPipelineCacheCleared]。リソースの再読み込み）、全部を作り直すまで描かない
 */
object ConvertedPipelines {
    /**
     * 変換シェーダーの頂点の形（[MinecraftShaderTarget.FORMAT_ELEMENTS] と同じ並び。法線と接線は 16 ビットの浮動小数、2 つ目の UV は 32 ビットの浮動小数）。
     * 法線と接線を RGBA16_SNORM にすると、26.2 の OpenGL の描き方は正規化しない（GlConst.isFormatNormalized に RGBA16_SNORM が無い）ので、
     * 値が 32767 倍になって輪郭線が画面いっぱいに広がる。浮動小数ならどちらの描き方でもそのまま読める
     */
    val FORMAT: VertexFormat = VertexFormat.builder(0)
        .addAttribute(MinecraftShaderTarget.POSITION, GpuFormat.RGB32_FLOAT)
        .addAttribute(MinecraftShaderTarget.COLOR, GpuFormat.RGBA8_UNORM)
        .addAttribute(MinecraftShaderTarget.UV0, GpuFormat.RG32_FLOAT)
        .addAttribute(MinecraftShaderTarget.OVERLAY, GpuFormat.RG16_SINT)
        .addAttribute(MinecraftShaderTarget.LIGHT, GpuFormat.RG16_SINT)
        .addAttribute(MinecraftShaderTarget.NORMAL, GpuFormat.RGBA16_FLOAT)
        .addAttribute(MinecraftShaderTarget.TANGENT, GpuFormat.RGBA16_FLOAT)
        .addAttribute(MinecraftShaderTarget.UV1, GpuFormat.RG32_FLOAT)
        .build()

    /** 頂点の中の、BufferBuilder が埋めない欄の位置（バイト） */
    val NORMAL_OFFSET: Long = FORMAT.getElement(MinecraftShaderTarget.NORMAL)!!.offset().toLong()
    val TANGENT_OFFSET: Long = FORMAT.getElement(MinecraftShaderTarget.TANGENT)!!.offset().toLong()
    val UV1_OFFSET: Long = FORMAT.getElement(MinecraftShaderTarget.UV1)!!.offset().toLong()

    /** パイプラインの置き場が空になった回数。作ったときの値と違えば、まだ作っていないのと同じ */
    var generation = 0
        private set

    /**
     * パイプライン 1 つ。[ordered] は半透明の段で順に描くもの（混ぜないパスにも、色を変えない混ぜ方を付けて半透明の段へ入れる）。
     * [pipeline] と [samplers]（テクスチャを結ぶ欄）は初めて作るときに決まる
     */
    class Entry internal constructor(val key: String, val pass: ConvertedPass, val ordered: Boolean) {
        var pipeline: RenderPipeline? = null
            internal set
        var samplers: List<String> = emptyList()
            internal set
        internal var compiledGeneration = -1
        var failed = false
            internal set
        internal var users = 0

        /** 描けるか */
        val ready: Boolean get() = !failed && compiledGeneration == generation && pipeline != null

        /** 作り終えたか（作れなかったものも含む） */
        val done: Boolean get() = failed || ready
    }

    private val entries = HashMap<String, Entry>()
    private val queue = ArrayDeque<Entry>()
    private var builtNanos = 0L
    private var builtCount = 0
    private var slowestNanos = 0L

    // 作る時間の内訳（ナノ秒）: GLSL の書き換え・バニラの include の展開・OpenGL か Vulkan でのコンパイル
    private var rewriteNanos = 0L
    private var preprocessNanos = 0L
    private var precompileNanos = 0L

    /** [pass] のパイプライン。無ければ作る順番に並べる。使わなくなったら [release] する */
    fun acquire(pass: ConvertedPass, ordered: Boolean): Entry {
        val key = pass.digest + "|" + stateKey(pass, ordered)
        val e = entries.getOrPut(key) { Entry(key, pass, ordered) }
        e.users++
        if (!e.done && e !in queue) queue += e
        return e
    }

    fun release(e: Entry) {
        if (--e.users > 0) return
        entries.remove(e.key)
        queue.remove(e)
    }

    /** パイプラインの置き場が空になった（GpuDeviceMixin が呼ぶ）。作ったものを全部作り直す */
    fun onPipelineCacheCleared() {
        generation++
        queue.clear()
        for (e in entries.values) if (!e.failed) queue += e
    }

    /** フレームの初めに呼ぶ。待っているパイプラインを 1 つ作る */
    fun compileNext() {
        while (true) {
            val e = queue.removeFirstOrNull() ?: return
            if (e.done) continue
            val start = System.nanoTime()
            compile(e)
            val nanos = System.nanoTime() - start
            builtNanos += nanos
            builtCount++
            slowestNanos = maxOf(slowestNanos, nanos)
            if (queue.isEmpty()) {
                KeshinMod.LOGGER.info(
                    "変換シェーダーのパイプラインを {} 個作りました（合計 {} ms: 書き換え {} ms・include の展開 {} ms・コンパイル {} ms。いちばん長いもの {} ms）",
                    builtCount, builtNanos / 1_000_000, rewriteNanos / 1_000_000, preprocessNanos / 1_000_000, precompileNanos / 1_000_000, slowestNanos / 1_000_000,
                )
                builtNanos = 0
                builtCount = 0
                slowestNanos = 0
                rewriteNanos = 0
                preprocessNanos = 0
                precompileNanos = 0
            }
            return
        }
    }

    private fun compile(e: Entry) {
        val t0 = System.nanoTime()
        val rewritten = try {
            e.pass.rewrite()
        } catch (ex: ShaderRewriteException) {
            fail(e, ex.message ?: ex.toString())
            return
        }
        val t1 = System.nanoTime()
        rewriteNanos += t1 - t0
        val shader = KeshinMod.id("converted/" + e.pass.digest.take(32))
        val pipeline = e.pipeline ?: build(e, shader, rewritten.samplers).also {
            e.pipeline = it
            e.samplers = rewritten.samplers
        }
        val vertex: String
        val fragment: String
        try {
            vertex = preprocess(rewritten.vertex)
            fragment = preprocess(rewritten.fragment)
        } catch (ex: Exception) {
            fail(e, "バニラの include を読めません: $ex")
            return
        }
        val t2 = System.nanoTime()
        preprocessNanos += t2 - t1
        val source = ShaderSource { id, type -> if (id == shader) (if (type == ShaderType.VERTEX) vertex else fragment) else null }
        val compiled = RenderSystem.getDevice().precompilePipeline(pipeline, source)
        precompileNanos += System.nanoTime() - t2
        if (compiled.isValid) e.compiledGeneration = generation else fail(e, "パイプラインを作れませんでした（ログの GLSL のエラーを見る）")
    }

    private fun fail(e: Entry, reason: String) {
        e.failed = true
        KeshinMod.LOGGER.warn("変換シェーダーのマテリアル {} の {} を使えません（Mod 独自で描きます）: {}", e.pass.material, e.pass.name, reason)
    }

    private fun build(e: Entry, shader: Identifier, samplers: List<String>): RenderPipeline {
        var layout = BindGroupLayout.builder()
        for (s in samplers) layout = layout.withSampler(s)
        layout = layout.withSampler(MinecraftShaderTarget.OVERLAY_SAMPLER).withSampler(MinecraftShaderTarget.LIGHTMAP_SAMPLER)
        val state = e.pass.state
        var b = RenderPipeline.builder(RenderPipelines.MATRICES_FOG_LIGHT_DIR_SNIPPET)
            .withLocation(KeshinMod.id("pipeline/converted/" + sha(e.key).take(32)))
            .withVertexShader(shader)
            .withFragmentShader(shader)
            .withBindGroupLayout(layout.build())
            .withVertexBinding(0, FORMAT)
            .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
            .withDepthStencilState(DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, state.zWrite))
        // 表を消すパスは三角形の向きを逆にして出す（ConvertedPass.flipWinding）ので、どちらも裏を消す
        if (state.cull == CullMode.OFF) b = b.withCull(false)
        blend(e)?.let { b = b.withColorTargetState(ColorTargetState(it)) }
        return b.build()
    }

    /** 色の混ぜ方。混ぜないパスでも、半透明の段で順に描くものは色を変えない混ぜ方にする（混ぜ方があると半透明の段へ入る） */
    private fun blend(e: Entry): BlendFunction? {
        val b = e.pass.state.blend
        return when {
            e.pass.blends && b != null -> BlendFunction(factor(b.src), factor(b.dst), factor(b.srcAlpha), factor(b.dstAlpha))
            e.ordered -> BlendFunction(GlBlendFactor.ONE, GlBlendFactor.ZERO, GlBlendFactor.ONE, GlBlendFactor.ZERO)
            else -> null
        }
    }

    private fun stateKey(pass: ConvertedPass, ordered: Boolean): String {
        val b = pass.state.blend
        val blend = when {
            pass.blends && b != null -> listOf(b.src, b.dst, b.srcAlpha, b.dstAlpha).joinToString(",") { it.json }
            ordered -> "ordered"
            else -> "none"
        }
        return "${pass.state.cull.json}|$blend|${pass.state.zWrite}"
    }

    private fun factor(f: BlendFactor): GlBlendFactor = when (f) {
        BlendFactor.ZERO -> GlBlendFactor.ZERO
        BlendFactor.ONE -> GlBlendFactor.ONE
        BlendFactor.DST_COLOR -> GlBlendFactor.DST_COLOR
        BlendFactor.SRC_COLOR -> GlBlendFactor.SRC_COLOR
        BlendFactor.ONE_MINUS_DST_COLOR -> GlBlendFactor.ONE_MINUS_DST_COLOR
        BlendFactor.SRC_ALPHA -> GlBlendFactor.SRC_ALPHA
        BlendFactor.ONE_MINUS_SRC_COLOR -> GlBlendFactor.ONE_MINUS_SRC_COLOR
        BlendFactor.DST_ALPHA -> GlBlendFactor.DST_ALPHA
        BlendFactor.ONE_MINUS_DST_ALPHA -> GlBlendFactor.ONE_MINUS_DST_ALPHA
        BlendFactor.SRC_ALPHA_SATURATE -> GlBlendFactor.SRC_ALPHA_SATURATE
        BlendFactor.ONE_MINUS_SRC_ALPHA -> GlBlendFactor.ONE_MINUS_SRC_ALPHA
    }

    /** `#moj_import` を、リソース（リソースパックを含む）の include で展開する。同じ include は 1 度だけ */
    private fun preprocess(source: String): String {
        val resources = Minecraft.getInstance().resourceManager
        val preprocessor = object : GlslPreprocessor() {
            private val imported = HashSet<Identifier>()

            override fun applyImport(isRelative: Boolean, path: String): String? {
                val id = Identifier.parse(path).withPrefix("shaders/include/")
                if (!imported.add(id)) return null
                val resource = resources.getResource(id).orElseThrow { IllegalStateException("$id がありません") }
                return resource.openAsReader().use { it.readText() }
            }
        }
        return preprocessor.process(source).joinToString("")
    }

    private fun sha(s: String): String = MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}
