package net.reiga7953.keshin.mod.client

import com.mojang.blaze3d.platform.NativeImage
import net.reiga7953.keshin.mod.KeshinMod
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.resources.Identifier
import net.reiga7953.keshin.model.Image
import net.reiga7953.keshin.model.ImageFormat
import net.reiga7953.keshin.texture.TextureScale
import org.lwjgl.stb.STBImage
import org.lwjgl.system.MemoryStack
import org.lwjgl.system.MemoryUtil
import java.nio.ByteBuffer

/**
 * アバターに入っている画像（テクスチャとメニューのアイコン）を Minecraft のテクスチャとして登録する。
 * 描画スレッドから呼ぶこと。アバターを外したら [release] で消す。
 *
 * DynamicTexture のコンストラクタは 1.21.5 以降「名前の Supplier と NativeImage」（26.2 要確認）。
 */
object AvatarTextures {
    private val registered = HashMap<String, MutableList<Identifier>>()
    private val byKey = HashMap<String, Identifier?>()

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
     * 超えるものを縮める（自分のアバターには掛けない）。読めなければ null
     */
    fun texture(avatar: LoadedAvatar, index: Int): Identifier? {
        val image = avatar.avatar.images.getOrNull(index) ?: return null
        val limit = if (avatar.own) Int.MAX_VALUE else KeshinClientConfig.maxTextureSize()
        val key = "${avatar.hash}/texture/$index/$limit"
        if (key in byKey) return byKey[key]
        val id = runCatching {
            val id = KeshinMod.id("avatar/${avatar.hash.take(16)}/texture_${index}_$limit")
            Minecraft.getInstance().textureManager.register(id, DynamicTexture({ "keshin avatar texture" }, decode(image, limit)))
            registered.getOrPut(avatar.hash) { ArrayList() } += id
            id
        }.onFailure { e -> KeshinMod.LOGGER.warn("テクスチャを登録できません: {}", e.toString()) }.getOrNull()
        byKey[key] = id
        return id
    }

    /**
     * 符号化された画像を展開する。PNG は NativeImage.read、JPEG は LWJGL の stb_image で読み、
     * 透明度の PNG があれば合わせる。描画スレッドで呼び、使い終わったら close する。
     * 長い辺が [maxSize] を超えるときは、縦横比を保って縮める（[TextureScale]）。
     * （26.2 要確認: NativeImage の setPixel が ARGB か、stb の読み込み関数の名前）
     */
    fun decode(image: Image, maxSize: Int = Int.MAX_VALUE): NativeImage {
        val (w, h) = TextureScale.fit(image.width, image.height, maxSize)
        val scaled = w != image.width || h != image.height
        if (image.format == ImageFormat.PNG && !scaled) return NativeImage.read(image.bytes)
        var rgba = readRgba(image)
        if (scaled) rgba = TextureScale.downscale(rgba, image.width, image.height, w, h)
        val out = NativeImage(w, h, false)
        for (y in 0 until h) for (x in 0 until w) {
            val i = (y * w + x) * 4
            val r = rgba[i].toInt() and 0xFF
            val g = rgba[i + 1].toInt() and 0xFF
            val b = rgba[i + 2].toInt() and 0xFF
            val a = rgba[i + 3].toInt() and 0xFF
            out.setPixel(x, y, (a shl 24) or (r shl 16) or (g shl 8) or b)
        }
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
