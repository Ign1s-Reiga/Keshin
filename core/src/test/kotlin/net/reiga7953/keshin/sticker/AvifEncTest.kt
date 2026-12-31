package net.reiga7953.keshin.sticker

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.jupiter.api.Assumptions.abort
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AvifEncTest {
    @Test
    fun platformsAreChosenFromTheOsAndCpu() {
        assertEquals(AvifEnc.Platform.WINDOWS_X64, AvifEnc.platform("Windows 11", "amd64"))
        assertEquals(AvifEnc.Platform.LINUX_X64, AvifEnc.platform("Linux", "amd64"))
        assertEquals(AvifEnc.Platform.LINUX_X64, AvifEnc.platform("Linux", "x86_64"))
        assertEquals(AvifEnc.Platform.MACOS_ARM64, AvifEnc.platform("Mac OS X", "aarch64"))
        assertNull(AvifEnc.platform("Mac OS X", "x86_64"))
        assertNull(AvifEnc.platform("Linux", "aarch64"))
        assertNull(AvifEnc.platform("Windows 11", "aarch64"))
        assertEquals("https://github.com/AOMediaCodec/libavif/releases/download/v1.4.2/linux-artifacts.zip", AvifEnc.downloadUrl(AvifEnc.Platform.LINUX_X64))
    }

    @Test
    fun argumentsPutEachDurationBeforeItsFrame() {
        val options = AvifEnc.Options(quality = 60, alphaQuality = 80, speed = 6, jobs = 2)
        val still = AvifEnc.arguments(listOf("f000.png"), null, "out.avif", options)
        assertEquals(listOf("-q", "60", "--qalpha", "80", "-s", "6", "-j", "2", "--ignore-exif", "--ignore-xmp", "f000.png", "out.avif"), still)
        val moving = AvifEnc.arguments(listOf("f000.png", "f001.png"), intArrayOf(100, 0), "out.avif", options)
        assertEquals(
            listOf("-q", "60", "--qalpha", "80", "-s", "6", "-j", "2", "--ignore-exif", "--ignore-xmp", "--timescale", "1000", "--duration", "100", "f000.png", "--duration", "1", "f001.png", "out.avif"),
            moving,
        )
        assertFailsWith<IllegalArgumentException> { AvifEnc.arguments(listOf("a.png", "b.png"), intArrayOf(1), "out.avif", options) }
    }

    @Test
    fun aZipThatDoesNotMatchThePinnedHashIsRefused() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry("avifenc.exe"))
            z.write("not the real avifenc".toByteArray())
            z.closeEntry()
        }
        val e = assertFailsWith<StickerException> { AvifEnc.extract(out.toByteArray(), AvifEnc.Platform.WINDOWS_X64) }
        assertTrue(e.reason.contains("zip hash mismatch"), e.reason)
    }

    @Test
    fun frameTimesRepeat() {
        val s = DecodedSticker(2, 2, List(3) { IntArray(4) }, intArrayOf(100, 250, 100))
        assertEquals(450, s.loopMs)
        assertEquals(0, s.frameAt(0))
        assertEquals(0, s.frameAt(99))
        assertEquals(1, s.frameAt(100))
        assertEquals(1, s.frameAt(349))
        assertEquals(2, s.frameAt(350))
        assertEquals(0, s.frameAt(450))
        assertEquals(2, s.frameAt(-1))
        assertEquals(0, DecodedSticker(2, 2, listOf(IntArray(4)), intArrayOf(0)).frameAt(1234))
    }

    /**
     * 手元の avifenc で、止まった絵と動く絵を AVIF にして javif で読み直す（avifenc の場所を渡したときだけ）:
     * ./gradlew :core:test --tests "*AvifEncTest*" -Dkeshin.avifenc=<avifenc の場所>
     * 渡さなければ、飛ばしたテストとして出る
     */
    @Test
    fun encodeAndDecodeWithARealAvifenc() {
        val exe = System.getProperty("keshin.avifenc")?.let { Path.of(it) } ?: abort("avifenc の場所（-Dkeshin.avifenc）を渡したときだけ走る")
        val work = Files.createTempDirectory("keshin-avifenc-test")
        fun frame(color: Int, alpha: Int): BufferedImage {
            val img = BufferedImage(64, 48, BufferedImage.TYPE_INT_ARGB)
            for (y in 0 until 48) for (x in 0 until 64) img.setRGB(x, y, if (x < 32) (alpha shl 24) or color else 0)
            return img
        }
        try {
            val moving = StickerFrames(64, 48, listOf(frame(0xFF0000, 0xFF), frame(0x00FF00, 0x80), frame(0x0000FF, 0xFF)), intArrayOf(100, 250, 100))
            val bytes = AvifEnc.encode(moving, exe, work.resolve("a"), maxBytes = 1024 * 1024)
            val decoded = StickerAvif.decode(bytes)
            assertEquals(64, decoded.width)
            assertEquals(48, decoded.height)
            assertEquals(3, decoded.frames.size)
            assertContentEquals(intArrayOf(100, 250, 100), decoded.durationsMs)
            // 左半分は色、右半分は透明（AVIF は少し色がずれるので幅を持たせる）
            val left = decoded.frames[1][24 * 64 + 8]
            assertTrue((left ushr 24) in 0x70..0x90, "alpha ${Integer.toHexString(left)}")
            assertTrue(((left shr 8) and 0xFF) > 0xC0, "green ${Integer.toHexString(left)}")
            assertEquals(0, decoded.frames[0][24 * 64 + 56] ushr 24)

            val still = StickerFrames(64, 48, listOf(frame(0xFF0000, 0xFF)), intArrayOf(0))
            val one = StickerAvif.decode(AvifEnc.encode(still, exe, work.resolve("b"), maxBytes = 1024 * 1024))
            assertEquals(1, one.frames.size)
            assertTrue(((one.frames[0][24 * 64 + 8] shr 16) and 0xFF) > 0xE0)
            // 上限より大きければ断る
            assertFailsWith<StickerException> { AvifEnc.encode(moving, exe, work.resolve("c"), maxBytes = 16) }
            // 作業フォルダは消える
            assertTrue(Files.notExists(work.resolve("a")))
        } finally {
            work.toFile().deleteRecursively()
        }
    }
}
