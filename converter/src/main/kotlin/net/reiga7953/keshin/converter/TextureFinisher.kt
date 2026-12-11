package net.reiga7953.keshin.converter

import net.reiga7953.keshin.format.EncodedImage
import net.reiga7953.keshin.format.ImageFormat
import net.reiga7953.keshin.format.KeshinLimits
import net.reiga7953.keshin.format.Texture
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 変換の最後にテクスチャを仕上げる。
 *
 * 1. 展開後のメモリの合計が予算を超えていたら、大きい画像から半分にしていく
 * 2. 保存形式を選ぶ。JPEG のときは色を JPEG、透明度があれば別のグレースケール PNG にする。
 *    JPEG の方が大きくなる画像（単色に近いものなど）は PNG のままにする
 * 3. 軽量版用の縮小画像（1辺 [AvatarConfig.TextureOptions.previewSize] 以下）を付ける
 */
class TextureFinisher(
    private val options: AvatarConfig.TextureOptions,
    private val limits: KeshinLimits,
    private val warnings: MutableList<String>,
) {
    fun finish(textures: List<Texture>): List<Texture> {
        val images = textures.map { decode(it) }
        val sizes = images.map { (it?.width ?: 1) to (it?.height ?: 1) }.toMutableList()
        val budget = minOf(limits.maxTextureMemoryBytes, options.budgetMiB.toLong() * 1024 * 1024)
        fun total() = sizes.sumOf { (w, h) -> w.toLong() * h * 4 }
        while (total() > budget) {
            val i = sizes.indices.filter { max(sizes[it].first, sizes[it].second) > 64 }
                .maxByOrNull { sizes[it].first.toLong() * sizes[it].second } ?: break
            sizes[i] = max(1, sizes[i].first / 2) to max(1, sizes[i].second / 2)
        }
        return textures.mapIndexed { i, t ->
            val img = images[i] ?: return@mapIndexed t
            val (w, h) = sizes[i]
            val src = if (w != img.width || h != img.height) {
                warnings += "画像のメモリの予算（${budget / (1024 * 1024)} MB）に収めるため、${t.name} を ${img.width}x${img.height} から ${w}x$h に縮小しました"
                resize(img, w, h)
            } else img
            val main = encode(src, options.format == "jpeg", options.quality)
            val preview = if (max(w, h) > options.previewSize) {
                val s = options.previewSize.toDouble() / max(w, h)
                encode(resize(src, max(1, (w * s).roundToInt()), max(1, (h * s).roundToInt())), true, 0.8f)
            } else null
            Texture(t.name, main, preview)
        }
    }

    private fun decode(t: Texture): BufferedImage? =
        runCatching { ImageIO.read(ByteArrayInputStream(t.image.bytes)) }.getOrNull()

    private fun encode(img: BufferedImage, jpeg: Boolean, quality: Float): EncodedImage {
        val png = EncodedImage(ImageFormat.PNG, pngBytes(img), img.width, img.height)
        if (!jpeg) return png
        val rgb = BufferedImage(img.width, img.height, BufferedImage.TYPE_INT_RGB)
        var hasAlpha = false
        val alpha = BufferedImage(img.width, img.height, BufferedImage.TYPE_BYTE_GRAY)
        val raster = alpha.raster
        for (y in 0 until img.height) for (x in 0 until img.width) {
            val c = img.getRGB(x, y)
            val a = c ushr 24
            if (a != 255) hasAlpha = true
            rgb.setRGB(x, y, c and 0xFFFFFF)
            raster.setSample(x, y, 0, a)
        }
        val j = EncodedImage(ImageFormat.JPEG, jpegBytes(rgb, quality), img.width, img.height, if (hasAlpha) pngBytes(alpha) else null)
        return if (j.storedBytes < png.storedBytes) j else png
    }

    private fun pngBytes(img: BufferedImage): ByteArray = ByteArrayOutputStream().also { ImageIO.write(img, "png", it) }.toByteArray()

    private fun jpegBytes(img: BufferedImage, quality: Float): ByteArray {
        val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
        val out = ByteArrayOutputStream()
        ImageIO.createImageOutputStream(out).use { ios ->
            writer.output = ios
            val p = writer.defaultWriteParam.apply {
                compressionMode = ImageWriteParam.MODE_EXPLICIT
                compressionQuality = quality.coerceIn(0.1f, 1f)
            }
            writer.write(null, IIOImage(img, null, null), p)
        }
        writer.dispose()
        return out.toByteArray()
    }

    private fun resize(img: BufferedImage, w: Int, h: Int): BufferedImage =
        BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB).also { dst ->
            val g = dst.createGraphics()
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            g.drawImage(img, 0, 0, w, h, null)
            g.dispose()
        }
}
