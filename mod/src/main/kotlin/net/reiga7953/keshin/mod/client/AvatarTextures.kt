package net.reiga7953.keshin.mod.client

import com.mojang.blaze3d.GpuFormat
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
import net.reiga7953.keshin.model.Image
import net.reiga7953.keshin.model.ImageFormat
import net.reiga7953.keshin.model.Sampler
import net.reiga7953.keshin.model.Wrap
import net.reiga7953.keshin.texture.TextureScale
import org.lwjgl.stb.STBImage
import org.lwjgl.system.MemoryStack
import org.lwjgl.system.MemoryUtil
import java.nio.ByteBuffer

/**
 * アバターに入っている画像（テクスチャとメニューのアイコン）を Minecraft のテクスチャとして登録する。
 * 描画スレッドから呼ぶこと。アバターを外したら [release] で消す。
 *
 * テクスチャは描画の途中で初めて使うときに作る。大きなアバターで描画が長く止まらないよう、
 * 1 フレームに作る数を [PER_FRAME] までにし、間に合わないものはそのフレームでは描かない。
 * 描画はギミックで隠れているプリミティブを飛ばすので、隠れた衣装だけが使う画像は、
 * 見えるまで符号化したまま（[net.reiga7953.keshin.model.Avatar.images]）持っておくことになる。
 * 一度作ったテクスチャは、アバターを外すまで残す（隠すたびに作り直すと、切り替えのたびに止まるため）。
 */
object AvatarTextures {
    /** 1 フレームに作るテクスチャの数 */
    private const val PER_FRAME = 2

    private val registered = HashMap<String, MutableList<Identifier>>()
    private val byKey = HashMap<String, Identifier?>()
    private var createdThisFrame = 0
    private var white: Identifier? = null

    /** フレームの初めに呼ぶ（RenderFrameEvent.Pre） */
    fun beginFrame() {
        createdThisFrame = 0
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
        val image = avatar.avatar.images.getOrNull(index) ?: return white()
        val limit = if (avatar.own) Int.MAX_VALUE else KeshinClientConfig.maxTextureSize()
        val u = address(sampler.wrapS)
        val v = address(sampler.wrapT)
        val key = "${avatar.hash}/texture/$index/$limit/$u/$v"
        if (key in byKey) return byKey[key] ?: white()
        if (createdThisFrame >= PER_FRAME) return null
        createdThisFrame++
        val id = runCatching {
            val id = KeshinMod.id("avatar/${avatar.hash.take(16)}/texture_${index}_${limit}_${u.ordinal}${v.ordinal}")
            Minecraft.getInstance().textureManager.register(id, AvatarTexture(mipmaps(id, decode(image, limit)), u, v))
            registered.getOrPut(avatar.hash) { ArrayList() } += id
            id
        }.onFailure { e -> KeshinMod.LOGGER.warn("テクスチャを登録できません: {}", e.toString()) }.getOrNull()
        byKey[key] = id
        return id ?: white()
    }

    /** 鏡写しの繰り返しは使えないので、ふつうの繰り返しにする */
    private fun address(wrap: Wrap): AddressMode = if (wrap == Wrap.CLAMP_TO_EDGE) AddressMode.CLAMP_TO_EDGE else AddressMode.REPEAT

    /**
     * 1×1 になるまでの縮小版（ミップマップ）を作る。アバターは画面では小さく、大きなテクスチャをそのまま縮めて
     * 読むとちらついて粗く見えるため。縮め方はバニラのアトラスと同じ MipmapGenerator（透明なところがあれば
     * 切り抜きの見え方を保つやり方）
     */
    private fun mipmaps(name: Identifier, base: NativeImage): Array<NativeImage> {
        val levels = 31 - Integer.numberOfLeadingZeros(minOf(base.width, base.height))
        return MipmapGenerator.generateMipLevels(name, arrayOf(base), levels, MipmapStrategy.AUTO, 0f, base.computeTransparency())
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
     * 透明度の PNG があれば合わせる。描画スレッドで呼び、使い終わったら close する。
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
        val ids = registered.remove(hash) ?: return
        val tm = Minecraft.getInstance().textureManager
        ids.forEach { runCatching { tm.release(it) } }
        byKey.keys.removeIf { it.startsWith("$hash/") }
    }
}
