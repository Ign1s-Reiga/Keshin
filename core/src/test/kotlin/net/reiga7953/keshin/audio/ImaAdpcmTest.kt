package net.reiga7953.keshin.audio

import net.reiga7953.keshin.format.TestKeshin
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ImaAdpcmTest {
    @Test
    fun decodesTwoChannelsLikeTheStandardDecoder() {
        // 見出しは左が 1000（ステップの番号 20）、右が -2000（40）。4 ビットは j 番目のバイトを (j × 37 + 11) の下位 8 ビットにしたもの。
        // 答えは Python の audioop（IMA ADPCM の決まりの復号）で、チャンネルごとに 4 ビットを並べ替えて求めた
        val wav = TestKeshin.wav(17, channels = 2)
        wav[60] = 0xE8.toByte(); wav[61] = 0x03; wav[62] = 20
        wav[64] = 0x30; wav[65] = 0xF8.toByte(); wav[66] = 40
        for (j in 0 until 504) wav[68 + j] = (j * 37 + 11).toByte()
        val info = assertNotNull(ImaAdpcm.info(wav))
        assertEquals(listOf(2, 8000, 17, 512, 505), listOf(info.channels, info.sampleRate, info.frames, info.blockAlign, info.samplesPerBlock))
        val expected = shortArrayOf(
            1000, -2000, 957, -2631, 962, -2902, 967, -2162, 998, -3057, 1044, -3417, 1112, -4840, 1067, -7362, 1190, -7019,
            1313, -2335, 1426, -8362, 1412, -15656, 1558, -28403, 1343, -23192, 1773, -18455, 2081, 210, 1801, 18015,
        )
        assertContentEquals(expected, ImaAdpcm.decode(wav, info))
    }

    @Test
    fun cutsTheLastBlockAtTheFactCount() {
        val wav = TestKeshin.wav(506, first = 123)
        val info = assertNotNull(ImaAdpcm.info(wav))
        assertEquals(2, info.blocks)
        val pcm = ImaAdpcm.decode(wav, info)
        assertEquals(506, pcm.size)
        assertEquals(123, pcm[505].toInt(), "2 つ目のブロックの最初のサンプルは見出しの値")
    }

    @Test
    fun rejectsFilesThatAreNotTheAgreedShape() {
        val good = TestKeshin.wav(1100)
        fun with(at: Int, vararg bytes: Int) = good.copyOf().also { w -> bytes.forEachIndexed { i, b -> w[at + i] = b.toByte() } }
        assertNotNull(ImaAdpcm.info(good))
        assertNull(ImaAdpcm.info(ByteArray(0)))
        assertNull(ImaAdpcm.info(good.copyOf(good.size - 1)))
        assertNull(ImaAdpcm.info(good.copyOf(good.size + 1)))
        assertNull(ImaAdpcm.info(with(8, 'A'.code)), "WAVE でない")
        assertNull(ImaAdpcm.info(with(20, 1, 0)), "PCM")
        assertNull(ImaAdpcm.info(with(22, 3, 0)), "3 チャンネル")
        assertNull(ImaAdpcm.info(with(24, 0x3F, 0x1F, 0, 0)), "7999 Hz")
        assertNull(ImaAdpcm.info(with(28, 0, 0, 0, 0)), "1 秒あたりのバイト数が合わない")
        assertNull(ImaAdpcm.info(with(34, 8, 0)), "1 サンプル 8 ビット")
        assertNull(ImaAdpcm.info(with(38, 0, 1)), "1 ブロックのサンプルの数が合わない")
        assertNull(ImaAdpcm.info(with(40, 'L'.code, 'I'.code, 'S'.code, 'T'.code)), "fact の代わりにほかのチャンク")
        assertNull(ImaAdpcm.info(with(48, 0, 0, 0, 0)), "サンプルが 0 個")
        assertNull(ImaAdpcm.info(with(48, 0xF2, 0x03, 0, 0)), "1010 サンプルなら 2 ブロックで data と合わない")
        assertNotNull(ImaAdpcm.info(with(48, 0xF3, 0x03, 0, 0)), "1011 サンプルは 3 ブロック")
        assertNull(ImaAdpcm.info(with(60 + 2, 89)), "ステップの番号が 88 を超える")
        assertNull(ImaAdpcm.info(with(60 + 512 + 3, 1)), "3 つ目のブロックの見出しの予備のバイト")
    }
}
