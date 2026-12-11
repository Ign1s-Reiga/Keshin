package net.reiga7953.keshin.converter

import net.reiga7953.keshin.format.ImageFormat
import net.reiga7953.keshin.format.KeshinLimits
import net.reiga7953.keshin.format.Texture
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TextureFinisherTest {
    private fun png(w: Int, h: Int, alpha: Boolean = false): Texture {
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until h) for (x in 0 until w) {
            val a = if (alpha && x < w / 2) 0x40 else 0xFF
            img.setRGB(x, y, (a shl 24) or ((x * 255 / w) shl 16) or ((y * 255 / h) shl 8) or ((x xor y) and 0xFF))
        }
        val bytes = ByteArrayOutputStream().also { ImageIO.write(img, "png", it) }.toByteArray()
        return Texture("t${w}x$h", bytes, w, h)
    }

    @Test
    fun fitsMemoryBudgetByShrinkingLargestFirst() {
        val warnings = ArrayList<String>()
        val src = listOf(png(1024, 1024), png(1024, 1024), png(1024, 1024), png(1024, 1024), png(1024, 1024), png(256, 256))
        val out = TextureFinisher(AvatarConfig.TextureOptions(budgetMiB = 16), KeshinLimits.DEFAULT, warnings).finish(src)
        val mem = out.sumOf { it.image.memoryBytes }
        assertTrue(mem <= 16L * 1024 * 1024, "合計 $mem")
        assertEquals(256, out.last().width, "小さい画像はそのまま")
        assertTrue(out.take(5).count { it.width == 512 } >= 1)
        assertTrue(warnings.any { "予算" in it })
    }

    @Test
    fun jpegWithSeparateAlphaAndPreview() {
        val warnings = ArrayList<String>()
        val src = listOf(png(512, 512, alpha = true), png(512, 512), png(128, 128))
        val out = TextureFinisher(AvatarConfig.TextureOptions(), KeshinLimits.DEFAULT, warnings).finish(src)
        assertEquals(ImageFormat.JPEG, out[0].image.format)
        assertNotNull(out[0].image.alpha, "透明度は別の PNG に")
        assertNull(out[1].image.alpha)
        assertEquals(256, out[0].preview!!.width)
        assertNull(out[2].preview, "小さい画像には縮小画像を付けない")
        // 非可逆にした方が小さい
        assertTrue(out[1].image.storedBytes < src[1].image.storedBytes)
        // 透明度の PNG を読み戻すと、左半分は 0x40
        val a = ImageIO.read(out[0].image.alpha!!.inputStream())
        assertEquals(0x40, a.raster.getSample(10, 10, 0))
        assertEquals(0xFF, a.raster.getSample(500, 10, 0))
    }

    @Test
    fun pngOptionKeepsLossless() {
        val src = listOf(png(300, 300))
        val out = TextureFinisher(AvatarConfig.TextureOptions(format = "png"), KeshinLimits.DEFAULT, ArrayList()).finish(src)
        assertEquals(ImageFormat.PNG, out[0].image.format)
        assertNotNull(out[0].preview)
    }
}
