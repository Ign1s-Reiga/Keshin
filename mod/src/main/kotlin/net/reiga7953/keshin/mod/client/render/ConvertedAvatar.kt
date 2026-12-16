package net.reiga7953.keshin.mod.client.render

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.textures.AddressMode
import com.mojang.blaze3d.textures.FilterMode
import com.mojang.blaze3d.textures.GpuSampler
import com.mojang.blaze3d.vertex.BufferBuilder
import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.rendertype.RenderSetup
import net.minecraft.client.renderer.rendertype.RenderType
import net.minecraft.resources.Identifier
import net.reiga7953.keshin.mod.KeshinMod
import net.reiga7953.keshin.mod.client.AvatarTextures
import net.reiga7953.keshin.mod.client.KeshinClientConfig
import net.reiga7953.keshin.mod.client.LoadedAvatar
import net.reiga7953.keshin.mod.client.PrepareExecutor
import net.reiga7953.keshin.mod.mixin.BufferBuilderAccessor
import net.reiga7953.keshin.model.ShaderTexture
import net.reiga7953.keshin.model.TextureFilter
import net.reiga7953.keshin.model.TextureWrap
import net.reiga7953.keshin.shader.ConvertedPass
import net.reiga7953.keshin.shader.ConvertedPasses
import net.reiga7953.keshin.shader.ShaderRewriteException
import net.reiga7953.keshin.skin.UnityVertexSink
import org.joml.Vector3f
import org.lwjgl.system.MemoryUtil
import java.util.concurrent.CompletableFuture
import java.util.function.Supplier
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * アバター 1 体の変換シェーダー（設計書「変換シェーダーの本番の作り」）。
 *
 * - 書き換えの元（[ConvertedPasses]）をバックグラウンドで作り、パイプライン（[ConvertedPipelines]）とテクスチャを用意する。
 *   パイプラインは全部、テクスチャは見えているマテリアルの分だけそろうまで Mod 独自で描く（[prepare]）。あとから見えたマテリアルは、
 *   テクスチャができるまで描かない。作れなかったパスのあるマテリアルは、そろってからも Mod 独自で描く
 * - 混ぜるパスのうちいちばん小さい描く順番（renderQueue）以上のパスは、半透明の段で `order` を 1 つずつ変えて Unity の順に描く
 *   （描く順番 → メッシュの中心までの距離（2500 以下は近い順、それより大きいものは遠い順）→ マテリアルの順 → パスの順）。
 *   それより小さいものは不透明の段で描く
 */
class ConvertedAvatar(private val loaded: LoadedAvatar) {
    private class Draw(val pass: ConvertedPass, val entry: ConvertedPipelines.Entry, val uvBake: FloatArray?) {
        var renderType: RenderType? = null

        /** [renderType] が結んだテクスチャ（描くたびに使ったことを AvatarTextures へ知らせる） */
        var textures: List<Identifier> = emptyList()
    }

    private val avatar = loaded.avatar
    private val limit = if (loaded.own) Int.MAX_VALUE else KeshinClientConfig.maxTextureSize()
    private var plan: CompletableFuture<List<List<ConvertedPass>?>>? = null

    /** マテリアルごとの、パスの描き方。変換シェーダーの無いもの・書き換えの元を作れなかったものは null */
    private var draws: Array<List<Draw>?>? = null
    private var released = false

    /** このフレームに半透明の段で順に描くもの（プリミティブとパス） */
    private val ordered = ArrayList<Pair<Int, Draw>>()

    /** 見えたことのあるマテリアル（[noteVisible]）。テクスチャはこれの分だけ作る（隠れている衣装のテクスチャは、見えるまで作らない） */
    private val wanted = HashSet<Int>()
    private var noted = false

    /** 使っていない Mod 独自のテクスチャを最後に手放そうとした時刻（[releaseIdleModTextures]） */
    private var lastReleaseNanos = 0L

    /** 最後の [prepare] で、変換シェーダーで描けるようになっていたか（アバター選択画面で「用意中」を出すのに使う） */
    var isReady = false
        private set

    // 用意にかかった時間を測る（[report]）。テクスチャの時間は全員ぶんを合わせて数えるので、2 体を同時に用意すると混ざる
    private var prepStartNanos = 0L
    private var prepStartFrame = 0L
    @Volatile
    private var planNanos = 0L
    private var readyNanos = 0L
    private var readyFrame = 0L
    private var reportStep = 0

    /** 用意を進める。変換シェーダーで描けるようになったら真（描画スレッドで、描くたびに呼ぶ） */
    fun prepare(): Boolean {
        if (prepStartNanos == 0L) {
            prepStartNanos = System.nanoTime()
            prepStartFrame = AvatarRenderHook.frame
            AvatarTextures.takeShaderTiming()
        }
        isReady = prepareNow()
        if (isReady && reportStep < 2) report()
        if (isReady) {
            val now = System.nanoTime()
            if (now - lastReleaseNanos >= 1_000_000_000L) {
                lastReleaseNanos = now
                releaseIdleModTextures()
            }
        }
        return isReady
    }

    /**
     * 変換シェーダーで描いているあいだ、[IDLE_NANOS] より長く使っていない Mod 独自のテクスチャを手放す。Mod 独自で描くマテリアル
     * （変換シェーダーの無いもの・作れなかったもの）の画像は残す。一人称の腕は Mod 独自で描くので、使っているあいだは残る
     */
    private fun releaseIdleModTextures() {
        if (draws == null) return
        val keep = HashSet<Int>()
        for ((m, material) in avatar.materials.withIndex()) if (usable(m) == null && material.image >= 0) keep += material.image
        AvatarTextures.releaseIdle(loaded.hash, IDLE_NANOS) { it !in keep }
    }

    /** マテリアル [material] のプリミティブが見えている（描くたびに、変換シェーダーで描くかどうかにかかわらず呼ぶ） */
    fun noteVisible(material: Int) {
        wanted += material
        noted = true
    }

    /**
     * 用意にかかった時間（秒・フレーム数・内訳）を、用意ができたときに 1 回ログに出す。
     * そのあと 10 秒たったら、用意ができてからの 1 フレームの平均の時間（用意しているあいだと比べるため）と、
     * そのとき描くのに使っているテクスチャと作ってあるテクスチャの量を出す
     */
    private fun report() {
        val now = System.nanoTime()
        val frame = AvatarRenderHook.frame
        if (reportStep == 0) {
            reportStep = 1
            readyNanos = now
            readyFrame = frame
            val frames = (frame - prepStartFrame).coerceAtLeast(1)
            val t = AvatarTextures.takeShaderTiming()
            KeshinMod.LOGGER.info(
                "アバター「{}」の変換シェーダーの用意: {} 秒・{} フレーム（1 フレーム平均 {} ms）。書き換えの元 {} ms（裏のスレッド）。テクスチャ {} 枚: 展開 {} ms・ミップマップ {} ms（裏のスレッドの合計）・転送 {} ms（いちばん長いもの {} ms）",
                avatar.meta.name, decimal((now - prepStartNanos) / 1e9), frames, decimal((now - prepStartNanos) / 1e6 / frames), planNanos / 1_000_000,
                t.count, t.decodeNanos / 1_000_000, t.mipmapNanos / 1_000_000, t.uploadNanos / 1_000_000, t.slowestUploadNanos / 1_000_000,
            )
        } else if (now - readyNanos >= 10_000_000_000L) {
            reportStep = 2
            val frames = (frame - readyFrame).coerceAtLeast(1)
            val u = AvatarTextures.usage(loaded.hash)
            KeshinMod.LOGGER.info(
                "アバター「{}」の変換シェーダーの用意ができてからの 1 フレーム平均: {} ms（{} フレーム）。描くのに使っているテクスチャ: 変換シェーダー {} 枚・{} MB、Mod 独自 {} 枚・{} MB。作ってあるテクスチャ: 変換シェーダー {} 枚・{} MB、Mod 独自 {} 枚・{} MB",
                avatar.meta.name, decimal((now - readyNanos) / 1e6 / frames), frames,
                u.shaderUsed, u.shaderUsedBytes / 1_048_576, u.modUsed, u.modUsedBytes / 1_048_576,
                u.shaderMade, u.shaderMadeBytes / 1_048_576, u.modMade, u.modMadeBytes / 1_048_576,
            )
        }
    }

    private fun decimal(v: Double): String = String.format(java.util.Locale.ROOT, "%.1f", v)

    private fun prepareNow(): Boolean {
        if (released) return false
        val d = draws ?: run {
            val f = plan ?: CompletableFuture.supplyAsync({ plan() }, PrepareExecutor.executor).also { plan = it }
            if (!f.isDone) return false
            val passes = try {
                f.join()
            } catch (e: Exception) {
                KeshinMod.LOGGER.warn("変換シェーダーの書き換えの元を作れません（Mod 独自で描きます）", e)
                emptyList()
            }
            acquire(passes).also { draws = it }
        }
        // パイプラインは全部、テクスチャは見えたことのあるマテリアルの分だけそろったら切り替える
        var ready = noted
        for (list in d) {
            if (list == null) continue
            for (draw in list) if (!draw.entry.done) ready = false
        }
        for (m in wanted) if (!ensureRenderTypes(d.getOrNull(m))) ready = false
        return ready
    }

    /** [list] の描き方（パイプラインとテクスチャ）をそろえる。そろったら真。作れなかったパスは飛ばす */
    private fun ensureRenderTypes(list: List<Draw>?): Boolean {
        if (list == null) return true
        var ok = true
        for (draw in list) {
            if (!draw.entry.done) {
                ok = false
                continue
            }
            if (draw.entry.failed || draw.renderType != null) continue
            draw.renderType = renderType(draw)
            if (draw.renderType == null) ok = false
        }
        return ok
    }

    private fun plan(): List<List<ConvertedPass>?> {
        val start = System.nanoTime()
        val passes = ConvertedPasses(avatar, limit)
        val out = avatar.materials.indices.map { m ->
            try {
                // 名前（SHA-256）もここで出しておく（大きな GLSL を読むので描画スレッドでは出さない）
                passes.of(m)?.onEach { it.digest }
            } catch (e: ShaderRewriteException) {
                KeshinMod.LOGGER.warn("マテリアル「{}」の変換シェーダーを使えません（Mod 独自で描きます）: {}", avatar.materials[m].name, e.message)
                null
            }
        }
        planNanos = System.nanoTime() - start
        return out
    }

    private fun acquire(passes: List<List<ConvertedPass>?>): Array<List<Draw>?> {
        val firstBlended = passes.asSequence().filterNotNull().flatten().filter { it.blends }.minOfOrNull { it.queue } ?: Int.MAX_VALUE
        return Array(passes.size) { m ->
            passes[m]?.map { p -> Draw(p, ConvertedPipelines.acquire(p, p.queue >= firstBlended), avatar.shaders[m]?.uv) }
        }
    }

    /** 描き方（パイプラインとテクスチャ）。テクスチャがこのフレームでは作れなければ null */
    private fun renderType(draw: Draw): RenderType? {
        val pipeline = draw.entry.pipeline ?: return null
        var b = RenderSetup.builder(pipeline)
        val ids = ArrayList<Identifier>()
        for (s in draw.entry.samplers) {
            val t = draw.pass.textures[s] ?: return null
            val id = AvatarTextures.shaderTexture(loaded, t.image, t.mipmaps, t.srgb) ?: return null
            b = b.withTexture(s, id, sampler(t))
            ids += id
        }
        draw.textures = ids
        b = b.useLightmap().useOverlay()
        return RenderType.create("keshin_converted", b.setOutline(RenderSetup.OutlineProperty.NONE).createRenderSetup())
    }

    /** Unity の繰り返しと補間（鏡写しの繰り返しは使えないので、ふつうの繰り返しにする） */
    private fun sampler(t: ShaderTexture): Supplier<GpuSampler> {
        fun address(w: TextureWrap) = if (w == TextureWrap.CLAMP) AddressMode.CLAMP_TO_EDGE else AddressMode.REPEAT
        val u = address(t.wrapU)
        val v = address(t.wrapV)
        val filter = if (t.filter == TextureFilter.POINT) FilterMode.NEAREST else FilterMode.LINEAR
        return Supplier { RenderSystem.getSamplerCache().getSampler(u, v, filter, filter, t.mipmaps) }
    }

    /** マテリアルの変換シェーダーのパス。作れなかったパスがあれば null（Mod 独自で描く） */
    private fun usable(material: Int): List<Draw>? = draws?.getOrNull(material)?.takeIf { list -> list.none { it.entry.failed } }

    /**
     * プリミティブを、マテリアル [material] の変換シェーダーで出す。変換シェーダーで描けないマテリアルなら偽（Mod 独自で描く）。
     * 不透明の段のパスはすぐ出し、半透明の段で順に描くパスはためておく（[submitOrdered] でまとめて出す）
     */
    fun submit(primitive: Int, material: Int, poseStack: PoseStack, collector: SubmitNodeCollector, light: Int, overlay: Int): Boolean {
        val list = usable(material) ?: return false
        // あとから見えたマテリアル（ギミックで出した衣装など）は、テクスチャができるまで描かない（Mod 独自のテクスチャと同じ）
        if (!ensureRenderTypes(list)) return true
        for (draw in list) AvatarTextures.markUsed(draw.textures)
        for (draw in list) {
            if (draw.entry.ordered) {
                ordered += primitive to draw
                continue
            }
            val type = draw.renderType!!
            collector.submitCustomGeometry(poseStack, type) { pose, buffer -> emit(primitive, draw, pose, buffer, light, overlay) }
        }
        return true
    }

    /** ためておいた半透明の段のパスを、Unity の順に 1 つずつ `order` を変えて出す */
    fun submitOrdered(poseStack: PoseStack, collector: SubmitNodeCollector, light: Int, overlay: Int) {
        if (ordered.isEmpty()) return
        val skinned = loaded.driver.skinned
        // メッシュの中心（変形した頂点を囲む箱の中心）からカメラまでの距離。位置はカメラからの相対なので、原点までの距離
        val distance = HashMap<Int, Float>()
        val pose = poseStack.last().pose()
        val box = FloatArray(6)
        val p = Vector3f()
        for ((primitive, _) in ordered) {
            val mesh = skinned.meshOf(primitive)
            if (mesh in distance) continue
            box.fill(Float.POSITIVE_INFINITY, 0, 3)
            box.fill(Float.NEGATIVE_INFINITY, 3, 6)
            val m = avatar.meshes[mesh]
            for (k in m.primitives.indices) skinned.extendBounds(m.firstPrimitive + k, box)
            pose.transformPosition((box[0] + box[3]) / 2f, (box[1] + box[4]) / 2f, (box[2] + box[5]) / 2f, p)
            distance[mesh] = p.length()
        }
        val sorted = ordered.sortedWith(
            compareBy<Pair<Int, Draw>> { it.second.pass.queue }
                .thenBy { (primitive, draw) -> distance.getValue(skinned.meshOf(primitive)).let { if (draw.pass.queue <= 2500) it else -it } }
                .thenBy { it.first }
                .thenBy { it.second.pass.index },
        )
        ordered.clear()
        for ((rank, pair) in sorted.withIndex()) {
            val (primitive, draw) = pair
            val type = draw.renderType ?: continue
            collector.order(ORDER_BASE + rank).submitCustomGeometry(poseStack, type) { pose, buffer -> emit(primitive, draw, pose, buffer, light, overlay) }
        }
    }

    private fun emit(primitive: Int, draw: Draw, pose: PoseStack.Pose, buffer: VertexConsumer, light: Int, overlay: Int) {
        if (buffer !is BufferBuilder) {
            if (!warnedConsumer) KeshinMod.LOGGER.warn("変換シェーダーの頂点を書けない書き先です: {}", buffer.javaClass.name)
            warnedConsumer = true
            return
        }
        loaded.driver.skinned.emitUnity(primitive, draw.pass.flipWinding, draw.uvBake, ConvertedVertexSink(pose, buffer, light, overlay))
    }

    /** パイプラインを返す（アバターを外すとき） */
    fun release() {
        released = true
        draws?.forEach { list -> list?.forEach { ConvertedPipelines.release(it.entry) } }
        draws = null
    }

    companion object {
        /** 半透明の段で順に描くものの、最初の `order`（バニラの生き物の重ね描きより後ろ） */
        const val ORDER_BASE = 100

        /** 変換シェーダーで描いているあいだ、Mod 独自のテクスチャをこれより長く使っていなければ手放す（ナノ秒） */
        private const val IDLE_NANOS = 5_000_000_000L

        private var warnedConsumer = false
    }
}

/**
 * core の [UnityVertexSink] を、変換シェーダーの頂点の形（[ConvertedPipelines.FORMAT]）で BufferBuilder に書く。
 * Position・Color・UV0・UV1（オーバーレイ）・UV2（明るさ）は BufferBuilder に書かせ、法線・接線・2 つ目の UV は頂点の位置から直に書く
 */
class ConvertedVertexSink(
    private val pose: PoseStack.Pose,
    private val buffer: BufferBuilder,
    private val light: Int,
    private val overlay: Int,
) : UnityVertexSink {
    private val v = Vector3f()

    override fun vertex(
        x: Float, y: Float, z: Float,
        nx: Float, ny: Float, nz: Float,
        tx: Float, ty: Float, tz: Float, tw: Float,
        u0: Float, v0: Float, u1: Float, v1: Float,
        r: Float, g: Float, b: Float, a: Float,
    ) {
        buffer.addVertex(pose, x, y, z)
        buffer.setColor(byte(r), byte(g), byte(b), byte(a))
        buffer.setUv(u0, v0)
        buffer.setOverlay(overlay)
        buffer.setLight(light)
        val at = (buffer as BufferBuilderAccessor).`keshin$vertexPointer`()
        direction(nx, ny, nz)
        putHalf(at + ConvertedPipelines.NORMAL_OFFSET, v.x, v.y, v.z, 0f)
        direction(tx, ty, tz)
        putHalf(at + ConvertedPipelines.TANGENT_OFFSET, v.x, v.y, v.z, tw)
        MemoryUtil.memPutFloat(at + ConvertedPipelines.UV1_OFFSET, u1)
        MemoryUtil.memPutFloat(at + ConvertedPipelines.UV1_OFFSET + 4, v1)
    }

    /** 向きを描く空間へ回して [v] に入れる（拡大はアバター全体で同じなので、長さを 1 に戻す） */
    private fun direction(x: Float, y: Float, z: Float) {
        pose.normal().transform(x, y, z, v)
        val len = sqrt(v.x * v.x + v.y * v.y + v.z * v.z)
        if (len > 1e-8f) v.div(len)
    }

    /** 16 ビットの浮動小数 4 つ（[ConvertedPipelines.FORMAT] の法線と接線） */
    private fun putHalf(at: Long, x: Float, y: Float, z: Float, w: Float) {
        MemoryUtil.memPutShort(at, java.lang.Float.floatToFloat16(x))
        MemoryUtil.memPutShort(at + 2, java.lang.Float.floatToFloat16(y))
        MemoryUtil.memPutShort(at + 4, java.lang.Float.floatToFloat16(z))
        MemoryUtil.memPutShort(at + 6, java.lang.Float.floatToFloat16(w))
    }

    private fun byte(c: Float): Int = (c.coerceIn(0f, 1f) * 255f).roundToInt()
}
