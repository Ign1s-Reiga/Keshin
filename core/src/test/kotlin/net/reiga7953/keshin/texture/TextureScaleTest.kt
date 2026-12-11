package net.reiga7953.keshin.texture

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class TextureScaleTest {

    private fun pixels(vararg rgba: Int) = ByteArray(rgba.size) { rgba[it].toByte() }

    private fun ByteArray.ints() = map { it.toInt() and 0xFF }

    @Test
    fun fitKeepsTheAspectRatio() {
        assertEquals(512 to 256, TextureScale.fit(2048, 1024, 512))
        assertEquals(256 to 512, TextureScale.fit(1024, 2048, 512))
        assertEquals(100 to 50, TextureScale.fit(100, 50, 2048))
        assertEquals(2048 to 2048, TextureScale.fit(2048, 2048, 2048))
        // 細長い画像でも辺は 1 以上
        assertEquals(512 to 1, TextureScale.fit(4000, 3, 512))
    }

    @Test
    fun averagesByArea() {
        // 2×2 → 1×1: 赤の値 0・100・200・100 の平均
        val out = TextureScale.downscale(pixels(0, 0, 0, 255, 100, 0, 0, 255, 200, 0, 0, 255, 100, 0, 0, 255), 2, 2, 1, 1)
        assertEquals(listOf(100, 0, 0, 255), out.ints())
        // 3×1 → 2×1: 割り切れない比。左は 0 と 90 を 2:1、右は 90 と 180 を 1:2
        val out2 = TextureScale.downscale(pixels(0, 0, 0, 255, 90, 0, 0, 255, 180, 0, 0, 255), 3, 1, 2, 1)
        assertEquals(listOf(30, 0, 0, 255, 150, 0, 0, 255), out2.ints())
    }

    @Test
    fun transparentPixelsDoNotDarkenColors() {
        // 白と完全な透明（色は黒）の平均は、色は白のまま、透明度が半分
        val out = TextureScale.downscale(pixels(255, 255, 255, 255, 0, 0, 0, 0), 2, 1, 1, 1)
        assertEquals(listOf(255, 255, 255, 128), out.ints())
        // 全部透明なら 0
        assertContentEquals(ByteArray(4), TextureScale.downscale(ByteArray(16), 2, 2, 1, 1))
    }

    @Test
    fun sameSizeKeepsThePixels() {
        val src = ByteArray(4 * 3 * 4) { (it * 37).toByte() }.also { b -> for (i in 3 until b.size step 4) b[i] = -1 }
        assertContentEquals(src, TextureScale.downscale(src, 4, 3, 4, 3))
    }
}
