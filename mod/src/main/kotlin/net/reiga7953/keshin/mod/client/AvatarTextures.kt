package net.reiga7953.keshin.mod.client

import com.mojang.blaze3d.platform.NativeImage
import net.reiga7953.keshin.mod.KeshinMod
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.resources.Identifier
import net.reiga7953.keshin.model.Image
import net.reiga7953.keshin.model.ImageFormat
import org.lwjgl.stb.STBImage
import org.lwjgl.system.MemoryStack
import org.lwjgl.system.MemoryUtil
import java.nio.ByteBuffer

/**
 * アバターに入っている画像（メニューのアイコンなど）を Minecraft のテクスチャとして登録する。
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
     * 符号化された画像を展開する。PNG は NativeImage.read、JPEG は LWJGL の stb_image で読み、
     * 透明度の PNG があれば合わせる。描画スレッドで呼び、使い終わったら close する。
     * （26.2 要確認: NativeImage の setPixel が ARGB か、stb の読み込み関数の名前）
     */
    fun decode(image: Image): NativeImage {
        if (image.format == ImageFormat.PNG) return NativeImage.read(image.bytes)
        val rgba = stbLoad(image.bytes, 4) ?: error("JPEG を展開できません")
        val alpha = image.alpha?.let { stbLoad(it, 1) }
        try {
            val out = NativeImage(image.width, image.height, false)
            for (y in 0 until image.height) for (x in 0 until image.width) {
                val i = (y * image.width + x)
                val r = rgba.get(i * 4).toInt() and 0xFF
                val g = rgba.get(i * 4 + 1).toInt() and 0xFF
                val b = rgba.get(i * 4 + 2).toInt() and 0xFF
                val a = alpha?.get(i)?.toInt()?.and(0xFF) ?: 0xFF
                out.setPixel(x, y, (a shl 24) or (r shl 16) or (g shl 8) or b)
            }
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
