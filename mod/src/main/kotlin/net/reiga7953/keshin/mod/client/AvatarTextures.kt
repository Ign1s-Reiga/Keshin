package net.reiga7953.keshin.mod.client

import com.mojang.blaze3d.GpuFormat
import com.mojang.blaze3d.buffers.GpuBuffer
import com.mojang.blaze3d.platform.NativeImage
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.textures.AddressMode
import com.mojang.blaze3d.textures.FilterMode
import com.mojang.blaze3d.textures.GpuTexture
import net.reiga7953.keshin.mod.KeshinMod
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.texture.AbstractTexture
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.client.renderer.texture.MipmapGenerator
import net.minecraft.client.renderer.texture.MipmapStrategy
import net.minecraft.resources.Identifier
import net.minecraft.util.ARGB
import net.reiga7953.keshin.model.Image
import net.reiga7953.keshin.model.ImageFormat
import net.reiga7953.keshin.model.Material
import net.reiga7953.keshin.model.Sampler
import net.reiga7953.keshin.model.Shading
import net.reiga7953.keshin.model.Wrap
import net.reiga7953.keshin.texture.TextureScale
import org.lwjgl.stb.STBImage
import org.lwjgl.system.MemoryStack
import org.lwjgl.system.MemoryUtil
import java.nio.ByteBuffer
import java.util.concurrent.CompletableFuture

/**
 * アバターに入っている画像（テクスチャとメニューのアイコン）を Minecraft のテクスチャとして登録する。
 * 描画スレッドから呼ぶこと。アバターを外したら [release] で消す。
 *
 * テクスチャは描画の途中で初めて使うときに作り始める。展開とミップマップは裏のスレッド（[PrepareExecutor]）で作り、
 * できたものを描画スレッドで GPU へ写す。大きなアバターで描画が長く止まらないよう、写すのは 1 フレームに [UPLOAD_BUDGET_NANOS] まで
 * （1 枚は必ず写す）にし、作りかけと写していないものは合わせて [MAX_PENDING] 枚までにする。間に合わないものはそのフレームでは描かない。
 * 描画はギミックで隠れているプリミティブを飛ばすので、隠れた衣装だけが使う画像は、
 * 見えるまで符号化したまま（[net.reiga7953.keshin.model.Avatar.images]）持っておくことになる。
 * 一度作ったテクスチャは、アバターを外すまで残す（隠すたびに作り直すと、切り替えのたびに止まるため）。
 * ただし変換シェーダーで描いているあいだは、そのマテリアルの Mod 独自のテクスチャのうち使っていないものを手放す（[releaseIdle]）。
 */
object AvatarTextures {
    /** 1 フレームに GPU へ写す時間（ナノ秒）。これを超えたら、残りは次のフレームに回す */
    private const val UPLOAD_BUDGET_NANOS = 8_000_000L

    /** 作りかけと、できて写していないテクスチャの数の上限（2048×2048 はミップマップ込みで 21 MB なので、170 MB ほど） */
    private const val MAX_PENDING = 8

    private val registered = HashMap<String, MutableList<Identifier>>()
    private val byKey = HashMap<String, Identifier?>()
    private var white: Identifier? = null

    /** 裏のスレッドで作っているテクスチャ（[hash] はアバターの識別子） */
    private class Pending(val hash: String, val levels: CompletableFuture<Array<NativeImage>>)

    private val pending = HashMap<String, Pending>()
    private var uploadNanosThisFrame = 0L
    private var uploadedThisFrame = 0

    /** 作ったテクスチャ 1 枚（[key] は byKey の鍵、[image] は glTF の images の番号、[bytes] はミップマップ込みの大きさ。最後に描くのに使ったフレームと時刻を持つ） */
    private class Info(val hash: String, val key: String, val image: Int, val shader: Boolean, val bytes: Long) {
        var lastUsedFrame = 0L
        var lastUsedNanos = 0L
    }

    private val infos = HashMap<Identifier, Info>()

    /** フレームの番号と、フレームの初めの時刻（[beginFrame] で進める） */
    private var frame = 0L
    private var frameNanos = 0L

    /** アバター 1 体のテクスチャの量。「使った」は前のフレームか今のフレームで描くのに使ったもの、「作った」は GPU に置いてあるもの */
    class Usage {
        var shaderUsed = 0
        var shaderUsedBytes = 0L
        var shaderMade = 0
        var shaderMadeBytes = 0L
        var modUsed = 0
        var modUsedBytes = 0L
        var modMade = 0
        var modMadeBytes = 0L
    }

    /** テクスチャを作るのにかかった時間（ナノ秒）。展開とミップマップは裏のスレッドでの合計、GPU への転送（作って写すまで）は描画スレッドでの時間 */
    class Timing {
        var count = 0
        var decodeNanos = 0L
        var mipmapNanos = 0L
        var uploadNanos = 0L
        var slowestUploadNanos = 0L
    }

    /** 変換シェーダーのテクスチャの時間（前に [takeShaderTiming] してから。ConvertedAvatar が用意できたときにログに出す）。裏のスレッドからも足すので [timingLock] で守る */
    private var shaderTiming = Timing()
    private val timingLock = Any()

    fun takeShaderTiming(): Timing = synchronized(timingLock) { shaderTiming.also { shaderTiming = Timing() } }

    /** フレームの初めに呼ぶ（RenderFrameEvent.Pre） */
    fun beginFrame() {
        frame++
        frameNanos = System.nanoTime()
        uploadNanosThisFrame = 0
        uploadedThisFrame = 0
    }

    /** 描くのに使ったテクスチャを記録する（変換シェーダーは描き方を作り置きするので、描くたびにここへ知らせる） */
    fun markUsed(ids: List<Identifier>) {
        for (id in ids) infos[id]?.let { used(it) }
    }

    private fun used(info: Info) {
        info.lastUsedFrame = frame
        info.lastUsedNanos = frameNanos
    }

    /**
     * アバター [hash] の Mod 独自のテクスチャのうち、[idleNanos] より長く描くのに使っておらず、画像の番号が [releasable] なものを手放す。
     * 変換シェーダーで描いているあいだに呼ぶ（Mod 独自に戻したら、要るときに作り直す）
     */
    fun releaseIdle(hash: String, idleNanos: Long, releasable: (Int) -> Boolean) {
        val tm = Minecraft.getInstance().textureManager
        var count = 0
        var bytes = 0L
        val it = infos.entries.iterator()
        while (it.hasNext()) {
            val (id, info) = it.next()
            if (info.hash != hash || info.shader || frameNanos - info.lastUsedNanos < idleNanos || !releasable(info.image)) continue
            it.remove()
            byKey.remove(info.key)
            registered[hash]?.remove(id)
            runCatching { tm.release(id) }
            count++
            bytes += info.bytes
        }
        if (count > 0) KeshinMod.LOGGER.info("変換シェーダーで描いているので、使っていない Mod 独自のテクスチャを {} 枚（{} MB）手放しました", count, bytes / 1_048_576)
    }

    /** アバター [hash] のテクスチャの量 */
    fun usage(hash: String): Usage {
        val u = Usage()
        for (info in infos.values) {
            if (info.hash != hash) continue
            val used = info.lastUsedFrame >= frame - 1
            if (info.shader) {
                u.shaderMade++
                u.shaderMadeBytes += info.bytes
                if (used) {
                    u.shaderUsed++
                    u.shaderUsedBytes += info.bytes
                }
            } else {
                u.modMade++
                u.modMadeBytes += info.bytes
                if (used) {
                    u.modUsed++
                    u.modUsedBytes += info.bytes
                }
            }
        }
        return u
    }

    /** マテリアルや画像のないところに使う 1×1 の白 */
    fun white(): Identifier = white ?: KeshinMod.id("avatar/white").also { id ->
        val image = NativeImage(1, 1, false)
        image.setPixel(0, 0, -0x1)
        Minecraft.getInstance().textureManager.register(id, DynamicTexture({ "keshin white" }, image))
        white = id
    }

    /** アイコン [index] のテクスチャ。読めなければ null */
    fun icon(avatar: LoadedAvatar, index: Int): Identifier? {
        val key = "${avatar.hash}/icon/$index"
        if (key in byKey) return byKey[key]
        val tex = avatar.avatar.icons.getOrNull(index)
        val id = tex?.let {
            runCatching {
                val id = KeshinMod.id("avatar/${avatar.hash.take(16)}/icon_$index")
                val image = NativeImage.read(it.bytes)
                Minecraft.getInstance().textureManager.register(id, DynamicTexture({ "keshin avatar icon" }, image))
                registered.getOrPut(avatar.hash) { ArrayList() } += id
                id
            }.onFailure { e -> KeshinMod.LOGGER.warn("アイコンを登録できません: {}", e.toString()) }.getOrNull()
        }
        byKey[key] = id
        return id
    }

    /**
     * テクスチャ（glTF の images の [index]）。ほかの人のアバターは、1 辺がクライアント設定の上限を
     * 超えるものを縮める（自分のアバターには掛けない）。線形補間で、繰り返しは [sampler] に合わせる。
     * このフレームではもう作れなければ null。読めなかった画像は白を返す
     */
    fun texture(avatar: LoadedAvatar, index: Int, sampler: Sampler = Sampler.DEFAULT): Identifier? {
        val u = address(sampler.wrapS)
        val v = address(sampler.wrapT)
        return create(avatar, "texture/$index/$u/$v", "texture_${index}_${u.ordinal}${v.ordinal}", index, u, v) { id, base -> mipmaps(id, base) }
    }

    /**
     * 変換シェーダーのテクスチャ（glTF の images の [index]）。繰り返しと補間は描き方のほうで決める（RenderSetup のサンプラー）。
     * ミップマップは Unity と同じく 4 画素の平均で作る（[srgb] の画像は線形にしてから平均する）。Mod 独自のテクスチャのように
     * 透明なところの色を埋めたり、切り抜きの見え方を保つために透明度を変えたりはしない（マスクなどの値をそのまま読むため）。
     * このフレームではもう作れなければ null。読めなかった画像は白を返す
     */
    fun shaderTexture(avatar: LoadedAvatar, index: Int, mipmaps: Boolean, srgb: Boolean): Identifier? {
        val kind = if (!mipmaps) "flat" else if (srgb) "srgb" else "linear"
        return create(avatar, "shader/$index/$kind", "shader_${index}_$kind", index, AddressMode.REPEAT, AddressMode.REPEAT) { _, base ->
            if (mipmaps) boxMipmaps(base, srgb) else arrayOf(base)
        }
    }

    private fun create(avatar: LoadedAvatar, key: String, name: String, index: Int, u: AddressMode, v: AddressMode, levels: (Identifier, NativeImage) -> Array<NativeImage>): Identifier? {
        val image = avatar.avatar.images.getOrNull(index) ?: return white()
        val limit = if (avatar.own) Int.MAX_VALUE else KeshinClientConfig.maxTextureSize()
        val fullKey = "${avatar.hash}/$key/$limit"
        if (fullKey in byKey) return byKey[fullKey]?.also { id -> infos[id]?.let { used(it) } } ?: white()
        val id = KeshinMod.id("avatar/${avatar.hash.take(16)}/${name}_$limit")
        val shader = key.startsWith("shader/")
        val job = pending[fullKey]
        if (job == null) {
            // 裏のスレッドで展開とミップマップを作り始める。作りかけと写していないものが多いときは、次のフレームに回す
            if (pending.size >= MAX_PENDING) return null
            pending[fullKey] = Pending(avatar.hash, CompletableFuture.supplyAsync({
                val t0 = System.nanoTime()
                val decoded = decode(image, limit)
                val t1 = System.nanoTime()
                val mips = try {
                    levels(id, decoded)
                } catch (e: Throwable) {
                    decoded.close()
                    throw e
                }
                if (shader) {
                    val t2 = System.nanoTime()
                    synchronized(timingLock) { shaderTiming.decodeNanos += t1 - t0; shaderTiming.mipmapNanos += t2 - t1 }
                }
                mips
            }, PrepareExecutor.executor))
            return null
        }
        if (!job.levels.isDone) return null
        if (uploadedThisFrame > 0 && uploadNanosThisFrame >= UPLOAD_BUDGET_NANOS) return null
        pending.remove(fullKey)
        val start = System.nanoTime()
        val created = runCatching {
            val mips = job.levels.join()
            val bytes = mips.sumOf { it.width.toLong() * it.height * 4 }
            Minecraft.getInstance().textureManager.register(id, AvatarTexture(mips, u, v))
            registered.getOrPut(avatar.hash) { ArrayList() } += id
            infos[id] = Info(avatar.hash, fullKey, index, shader, bytes).also { used(it) }
            id
        }.onFailure { e -> KeshinMod.LOGGER.warn("テクスチャを登録できません: {}", (e.cause ?: e).toString()) }.getOrNull()
        val nanos = System.nanoTime() - start
        uploadNanosThisFrame += nanos
        uploadedThisFrame++
        if (shader) synchronized(timingLock) {
            shaderTiming.count++
            shaderTiming.uploadNanos += nanos
            shaderTiming.slowestUploadNanos = maxOf(shaderTiming.slowestUploadNanos, nanos)
        }
        byKey[fullKey] = created
        return created ?: white()
    }

    /** 鏡写しの繰り返しは使えないので、ふつうの繰り返しにする */
    private fun address(wrap: Wrap): AddressMode = if (wrap == Wrap.CLAMP_TO_EDGE) AddressMode.CLAMP_TO_EDGE else AddressMode.REPEAT

    /** マテリアルの値のテクスチャの横の画素数（1 画素が RGBA の浮動小数 4 つ） */
    const val MATERIAL_TEXELS = 8

    /** シェーダーでの描き方（avatar.fsh の param(2).w） */
    private const val MODE_VANILLA = 0f
    private const val MODE_TOON = 1f
    private const val MODE_UNLIT = 2f

    /**
     * マテリアルの値を並べたテクスチャ（設計書「自前のシェーダー」）。1 行がマテリアル 1 つで、最後の行はマテリアルの無いプリミティブ用（白・バニラの光）。
     * シェーダー keshin:core/avatar が、頂点の色に入れたマテリアルの番号の行を読む。中身は avatar.fsh の先頭に書いた並び
     */
    fun materials(avatar: LoadedAvatar): Identifier {
        val key = "${avatar.hash}/materials"
        byKey[key]?.let { return it }
        val id = KeshinMod.id("avatar/${avatar.hash.take(16)}/materials")
        Minecraft.getInstance().textureManager.register(id, MaterialsTexture(avatar.avatar.materials))
        registered.getOrPut(avatar.hash) { ArrayList() } += id
        byKey[key] = id
        return id
    }

    /** マテリアルの無いプリミティブが読む行（[materials] の最後の行） */
    fun noMaterialRow(avatar: LoadedAvatar): Int = avatar.avatar.materials.size

    private class MaterialsTexture(materials: List<Material>) : AbstractTexture() {
        init {
            val device = RenderSystem.getDevice()
            val rows = materials.size + 1
            val t = device.createTexture({ "keshin avatar materials" }, GpuTexture.USAGE_COPY_DST or GpuTexture.USAGE_TEXTURE_BINDING, GpuFormat.RGBA32_FLOAT, MATERIAL_TEXELS, rows, 1, 1)
            texture = t
            textureView = device.createTextureView(t)
            sampler = RenderSystem.getSamplerCache().getSampler(AddressMode.CLAMP_TO_EDGE, AddressMode.CLAMP_TO_EDGE, FilterMode.NEAREST, FilterMode.NEAREST, false)
            val buffer = MemoryUtil.memAlloc(MATERIAL_TEXELS * rows * 16)
            try {
                val f = buffer.asFloatBuffer()
                for (row in 0 until rows) {
                    val values = FloatArray(MATERIAL_TEXELS * 4)
                    write(materials.getOrNull(row), values)
                    f.put(values)
                }
                // writeToTexture は OpenGL でいつも 8 ビットの整数として送るので、浮動小数は一時バッファから写す（どちらの描画の仕組みも、形式に合った型で写す）
                val encoder = device.createCommandEncoder()
                val staging = encoder.transientMemory().uploadStaging(buffer, 16L, GpuBuffer.USAGE_COPY_SRC)
                encoder.copyBufferToTexture(staging, 0, 0, MATERIAL_TEXELS, rows, t, 0, 0, MATERIAL_TEXELS, rows, 0, 0)
            } finally {
                MemoryUtil.memFree(buffer)
            }
        }

        /** 1 行ぶん（avatar.fsh の先頭に書いた並び） */
        private fun write(m: Material?, out: FloatArray) {
            fun texel(i: Int, a: Float, b: Float, c: Float, d: Float) {
                out[i * 4] = a; out[i * 4 + 1] = b; out[i * 4 + 2] = c; out[i * 4 + 3] = d
            }
            val base = m?.baseColor ?: floatArrayOf(1f, 1f, 1f, 1f)
            texel(0, base[0], base[1], base[2], base[3])
            // 発光の色と、影のテクスチャがあるか（avatar.fsh の param(6)）
            val emissive = m?.emissive ?: floatArrayOf(0f, 0f, 0f)
            texel(6, emissive[0], emissive[1], emissive[2], if (m != null && m.shadeImage >= 0) 1f else 0f)
            val shadow = m?.shadow?.takeIf { m.shading == Shading.TOON }
            val mode = when {
                m?.shading == Shading.UNLIT -> MODE_UNLIT
                shadow != null -> MODE_TOON
                else -> MODE_VANILLA
            }
            if (shadow == null) {
                texel(2, 0.5f, 0.1f, 0f, mode)
                return
            }
            texel(1, shadow.color[0], shadow.color[1], shadow.color[2], shadow.strength)
            texel(2, shadow.border, shadow.blur, shadow.borderRange, mode)
            texel(3, shadow.secondColor[0], shadow.secondColor[1], shadow.secondColor[2], shadow.secondColor[3])
            texel(4, shadow.secondBorder, shadow.secondBlur, 0f, 0f)
            texel(5, shadow.borderColor[0], shadow.borderColor[1], shadow.borderColor[2], 0f)
        }
    }

    /**
     * 1×1 になるまでの縮小版（ミップマップ）を作る。アバターは画面では小さく、大きなテクスチャをそのまま縮めて
     * 読むとちらついて粗く見えるため。縮め方はバニラのアトラスと同じ MipmapGenerator（透明なところがあれば
     * 切り抜きの見え方を保つやり方）
     */
    private fun mipmaps(name: Identifier, base: NativeImage): Array<NativeImage> {
        val levels = 31 - Integer.numberOfLeadingZeros(minOf(base.width, base.height))
        return MipmapGenerator.generateMipLevels(name, arrayOf(base), levels, MipmapStrategy.AUTO, 0f, base.computeTransparency())
    }

    /** 4 画素の平均で作るミップマップ（段の数は [mipmaps] と同じ。core の ConvertedPasses.mipLevels もこの数） */
    private fun boxMipmaps(base: NativeImage, srgb: Boolean): Array<NativeImage> {
        val levels = 31 - Integer.numberOfLeadingZeros(minOf(base.width, base.height))
        val out = ArrayList<NativeImage>(levels + 1)
        out += base
        for (level in 1..levels) {
            val last = out[level - 1]
            val next = NativeImage(last.width shr 1, last.height shr 1, false)
            for (y in 0 until next.height) {
                for (x in 0 until next.width) {
                    val c1 = last.getPixel(x * 2, y * 2)
                    val c2 = last.getPixel(x * 2 + 1, y * 2)
                    val c3 = last.getPixel(x * 2, y * 2 + 1)
                    val c4 = last.getPixel(x * 2 + 1, y * 2 + 1)
                    next.setPixel(x, y, if (srgb) ARGB.meanLinear(c1, c2, c3, c4) else mean(c1, c2, c3, c4))
                }
            }
            out += next
        }
        return out.toTypedArray()
    }

    /** 4 つの色を、成分ごとにそのまま平均する（線形の値の画像） */
    private fun mean(c1: Int, c2: Int, c3: Int, c4: Int): Int {
        var result = 0
        for (shift in 0 until 32 step 8) {
            val sum = ((c1 ushr shift) and 0xFF) + ((c2 ushr shift) and 0xFF) + ((c3 ushr shift) and 0xFF) + ((c4 ushr shift) and 0xFF)
            result = result or (((sum + 2) / 4) shl shift)
        }
        return result
    }

    /**
     * ミップマップ付きの線形補間のテクスチャ（DynamicTexture は最近傍・ミップマップなしに決まっている）。
     * 画像は GPU へ写した時点で手放す（どちらの描画の仕組みも、写すときに中身を写し取る）
     */
    private class AvatarTexture(levels: Array<NativeImage>, u: AddressMode, v: AddressMode) : AbstractTexture() {
        init {
            val device = RenderSystem.getDevice()
            val base = levels[0]
            val t = device.createTexture(
                { "keshin avatar texture" },
                GpuTexture.USAGE_COPY_DST or GpuTexture.USAGE_TEXTURE_BINDING,
                GpuFormat.RGBA8_UNORM,
                base.width,
                base.height,
                1,
                levels.size,
            )
            texture = t
            textureView = device.createTextureView(t)
            sampler = RenderSystem.getSamplerCache().getSampler(u, v, FilterMode.LINEAR, FilterMode.LINEAR, levels.size > 1)
            try {
                val encoder = device.createCommandEncoder()
                for ((level, image) in levels.withIndex()) encoder.writeToTexture(t, image, level, 0, 0, 0)
            } finally {
                levels.forEach { it.close() }
            }
        }
    }

    /**
     * 符号化された画像を展開する。PNG は NativeImage.read、JPEG は LWJGL の stb_image で読み、
     * 透明度の PNG があれば合わせる。どのスレッドから呼んでもよく、使い終わったら close する。
     * 長い辺が [maxSize] を超えるときは、縦横比を保って縮める（[TextureScale]）。
     */
    fun decode(image: Image, maxSize: Int = Int.MAX_VALUE): NativeImage {
        val (w, h) = TextureScale.fit(image.width, image.height, maxSize)
        val scaled = w != image.width || h != image.height
        if (image.format == ImageFormat.PNG && !scaled) return NativeImage.read(image.bytes)
        var rgba = readRgba(image)
        if (scaled) rgba = TextureScale.downscale(rgba, image.width, image.height, w, h)
        // NativeImage の RGBA はメモリ上で R・G・B・A の順なので、そのまま写す
        val out = NativeImage(w, h, false)
        out.pixelBytes.put(0, rgba)
        return out
    }

    /** stb_image で RGBA に展開する。JPEG の透明度の PNG があれば透明度に入れる */
    private fun readRgba(image: Image): ByteArray {
        val n = image.width * image.height
        val rgba = stbLoad(image.bytes, 4) ?: error("画像を展開できません")
        val alpha = image.alpha?.let { stbLoad(it, 1) }
        try {
            if (rgba.capacity() < n * 4 || (alpha != null && alpha.capacity() < n)) error("画像の大きさが見出しと合いません")
            val out = ByteArray(n * 4)
            rgba.get(0, out)
            if (alpha != null) for (i in 0 until n) out[i * 4 + 3] = alpha.get(i)
            return out
        } finally {
            STBImage.stbi_image_free(rgba)
            alpha?.let { STBImage.stbi_image_free(it) }
        }
    }

    private fun stbLoad(bytes: ByteArray, channels: Int): ByteBuffer? {
        val src = MemoryUtil.memAlloc(bytes.size)
        try {
            src.put(bytes).flip()
            MemoryStack.stackPush().use { st ->
                val w = st.mallocInt(1); val h = st.mallocInt(1); val c = st.mallocInt(1)
                return STBImage.stbi_load_from_memory(src, w, h, c, channels)
            }
        } finally {
            MemoryUtil.memFree(src)
        }
    }

    fun release(hash: String) {
        // 裏のスレッドで作りかけのものは、できたあとで捨てる
        val it = pending.entries.iterator()
        while (it.hasNext()) {
            val p = it.next().value
            if (p.hash != hash) continue
            it.remove()
            p.levels.whenComplete { levels, _ -> levels?.forEach { image -> image.close() } }
        }
        infos.entries.removeIf { it.value.hash == hash }
        val ids = registered.remove(hash) ?: return
        val tm = Minecraft.getInstance().textureManager
        ids.forEach { runCatching { tm.release(it) } }
        byKey.keys.removeIf { it.startsWith("$hash/") }
    }
}
