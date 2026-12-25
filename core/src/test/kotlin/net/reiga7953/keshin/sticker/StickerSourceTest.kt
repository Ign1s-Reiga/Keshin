package net.reiga7953.keshin.sticker

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StickerSourceTest {
    private fun png(image: BufferedImage): ByteArray = ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()

    private fun filled(w: Int, h: Int, argb: Int): BufferedImage {
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until h) for (x in 0 until w) img.setRGB(x, y, argb)
        return img
    }

    /**
     * 1 コマ: 画面の中の位置と大きさ、重ね方（GIF の番号: 0 指定なし・1 残す・2 背景に戻す・3 前に戻す）、長さ（1/100 秒）、
     * 色の番号（0 透明・1 赤・2 緑・3 青）
     */
    private class GifFrame(val left: Int, val top: Int, val width: Int, val height: Int, val disposal: Int, val delay: Int, val fill: (Int, Int) -> Int)

    /**
     * 動く GIF を書く（画面 [w] × [h]、画面全体の色表は透明・赤・緑・青の 4 色、番号 0 が透明）。
     * ImageIO の書き手はコマの色表を落として既定の色表で書くことがあるので、自前で書く。
     * 絵の圧縮（LZW）は、表が大きくならないうちに消去の符号を入れて色の番号をそのまま並べる（圧縮しないのと同じ。符号はいつも 3 ビット）
     */
    private fun gif(w: Int, h: Int, frames: List<GifFrame>): ByteArray {
        val out = ByteArrayOutputStream()
        fun u16(v: Int) {
            out.write(v and 0xFF)
            out.write((v shr 8) and 0xFF)
        }
        out.write("GIF89a".toByteArray())
        u16(w); u16(h)
        out.write(0x91) // 全体の色表あり・色の深さ 2・表は 4 色
        out.write(0); out.write(0)
        for (c in listOf(0x000000, 0xFF0000, 0x00FF00, 0x0000FF)) {
            out.write((c shr 16) and 0xFF); out.write((c shr 8) and 0xFF); out.write(c and 0xFF)
        }
        for (f in frames) {
            out.write(0x21); out.write(0xF9); out.write(4); out.write((f.disposal shl 2) or 1); u16(f.delay); out.write(0); out.write(0)
            out.write(0x2C); u16(f.left); u16(f.top); u16(f.width); u16(f.height); out.write(0)
            out.write(2) // LZW の最小の符号の長さ
            val codes = ArrayList<Int>()
            for (i in 0 until f.width * f.height) {
                if (i % 2 == 0) codes += 4 // 消去
                codes += f.fill(i % f.width, i / f.width)
            }
            codes += 5 // 終わり
            val data = ByteArrayOutputStream()
            var acc = 0
            var bits = 0
            for (c in codes) {
                acc = acc or (c shl bits)
                bits += 3
                while (bits >= 8) {
                    data.write(acc and 0xFF); acc = acc ushr 8; bits -= 8
                }
            }
            if (bits > 0) data.write(acc and 0xFF)
            val bytes = data.toByteArray()
            var p = 0
            while (p < bytes.size) {
                val n = minOf(255, bytes.size - p)
                out.write(n); out.write(bytes, p, n); p += n
            }
            out.write(0)
        }
        out.write(0x3B)
        return out.toByteArray()
    }

    private val RED = 0xFFFF0000.toInt()
    private val GREEN = 0xFF00FF00.toInt()
    private val BLUE = 0xFF0000FF.toInt()

    @Test
    fun formatsAreDetectedByTheirFirstBytes() {
        assertEquals(StickerFormat.PNG, StickerSource.detect(png(filled(2, 2, RED))))
        assertEquals(StickerFormat.JPEG, StickerSource.detect(byteArrayOf(-1, -40, -1, -32, 0)))
        assertEquals(StickerFormat.GIF, StickerSource.detect("GIF89a...".toByteArray()))
        assertEquals(StickerFormat.GIF, StickerSource.detect("GIF87a...".toByteArray()))
        assertNull(StickerSource.detect("RIFF....WEBP".toByteArray()))
        assertNull(StickerSource.detect(ByteArray(0)))
        assertFailsWith<StickerException> { StickerSource.read("hello".toByteArray()) }
    }

    @Test
    fun aStillPictureIsShrunkToTheStillSizeKeepingItsShape() {
        val img = filled(1000, 500, 0x80FF0000.toInt())
        val frames = StickerSource.read(png(img))
        assertFalse(frames.animated)
        assertEquals(512, frames.width)
        assertEquals(256, frames.height)
        assertEquals(1, frames.frames.size)
        val p = frames.frames[0].getRGB(100, 100)
        // 半透明の赤のまま（縁が黒ずまない）
        assertEquals(0x80, p ushr 24, "alpha")
        assertEquals(0xFF, (p shr 16) and 0xFF, "red")
        // 小さい絵は大きくしない
        val small = StickerSource.read(png(filled(40, 30, RED)))
        assertEquals(40, small.width)
        assertEquals(30, small.height)
    }

    @Test
    fun tooLargeOrTooBigFilesAreRejected() {
        val e = assertFailsWith<StickerException> { StickerSource.read(png(filled(5000, 4, RED))) }
        assertTrue(e.reason.contains("too large"), e.reason)
        val bytes = png(filled(64, 64, RED))
        assertFailsWith<StickerException> { StickerSource.read(bytes, StickerLimits(maxInputBytes = bytes.size - 1)) }
    }

    @Test
    fun gifFramesAreLaidOverEachOtherByTheirDisposal() {
        // 画面 4×2。1 コマ目: 全部赤（残す）。2 コマ目: (1,0) に 2×1 の緑（終わったら背景に戻す）。
        // 3 コマ目: (0,1) に 1×1 の青（終わったら前に戻す）。4 コマ目: (3,1) に 1×1 の透明（残す）
        val bytes = gif(4, 2, listOf(
            GifFrame(0, 0, 4, 2, 1, 0) { _, _ -> 1 },
            GifFrame(1, 0, 2, 1, 2, 5) { _, _ -> 2 },
            GifFrame(0, 1, 1, 1, 3, 20) { _, _ -> 3 },
            GifFrame(3, 1, 1, 1, 0, 1) { _, _ -> 0 },
        ))
        val frames = StickerSource.read(bytes)
        assertTrue(frames.animated)
        assertEquals(4, frames.width)
        assertEquals(2, frames.height)
        // 長さ: 0 と 1 は 0.1 秒、5 は 0.05 秒、20 は 0.2 秒
        assertContentEquals(intArrayOf(100, 50, 200, 100), frames.durationsMs)
        fun row(f: Int, y: Int) = IntArray(4) { x -> frames.frames[f].getRGB(x, y) }
        assertContentEquals(intArrayOf(RED, RED, RED, RED), row(0, 0))
        assertContentEquals(intArrayOf(RED, GREEN, GREEN, RED), row(1, 0))
        // 2 コマ目の場所は透明に戻り、3 コマ目の青が乗る
        assertContentEquals(intArrayOf(RED, 0, 0, RED), row(2, 0))
        assertContentEquals(intArrayOf(BLUE, RED, RED, RED), row(2, 1))
        // 3 コマ目は前に戻る（青が消える）。4 コマ目の透明は下の赤を消さない
        assertContentEquals(intArrayOf(RED, 0, 0, RED), row(3, 0))
        assertContentEquals(intArrayOf(RED, RED, RED, RED), row(3, 1))
    }

    @Test
    fun manyFramesAreThinnedAndTheirTimeIsKept() {
        val frames = StickerFrames(8, 8, List(250) { filled(8, 8, it or 0xFF000000.toInt()) }, IntArray(250) { 10 })
        val reduced = StickerSource.reduce(frames, 100)
        // 3 コマずつまとめる → 84 コマ（最後は 1 コマ）
        assertEquals(84, reduced.frames.size)
        assertEquals(2500, reduced.durationsMs.sum())
        assertEquals(30, reduced.durationsMs[0])
        assertEquals(10, reduced.durationsMs.last())
        assertEquals(frames.frames[3], reduced.frames[1])
        assertEquals(frames, StickerSource.reduce(frames, 300))
    }

    @Test
    fun animatedPicturesUseTheSmallerSize() {
        val fill = { x: Int, _: Int -> if (x < 300) 1 else 2 }
        val bytes = gif(600, 300, listOf(GifFrame(0, 0, 600, 300, 0, 10, fill), GifFrame(0, 0, 600, 300, 0, 10, fill)))
        val frames = StickerSource.read(bytes)
        assertEquals(256, frames.width)
        assertEquals(128, frames.height)
        assertEquals(RED, frames.frames[1].getRGB(10, 10))
        assertEquals(GREEN, frames.frames[1].getRGB(250, 10))
    }

    @Test
    fun fitKeepsTheLongSideWithinTheLimit() {
        assertEquals(512 to 256, StickerSource.fit(1024, 512, 512))
        assertEquals(1 to 512, StickerSource.fit(2, 4000, 512))
        assertEquals(300 to 200, StickerSource.fit(300, 200, 512))
    }
}
