package net.reiga7953.keshin.mod.client.sound

import net.minecraft.client.sounds.AudioStream
import net.reiga7953.keshin.audio.ImaAdpcm
import net.reiga7953.keshin.model.SoundClip
import org.lwjgl.BufferUtils
import java.nio.ByteBuffer
import javax.sound.sampled.AudioFormat

/**
 * アバターの音（IMA ADPCM の WAV）を、16 ビットのサンプルにしながら Minecraft に流す。
 * [loop] なら最後まで流したら始めに戻る（流しながら鳴らす音は Minecraft がくり返さないので、ここでくり返す）
 */
class AdpcmAudioStream(private val clip: SoundClip, private val loop: Boolean) : AudioStream {
    private val info = clip.info
    private val format = AudioFormat(info.sampleRate.toFloat(), 16, info.channels, true, false)
    private val block = ShortArray(info.samplesPerBlock * info.channels)
    private var decoded = -1

    /** 次に流すサンプル（1 チャンネルあたりの位置） */
    private var position = 0

    override fun getFormat(): AudioFormat = format

    override fun read(expectedSize: Int): ByteBuffer {
        val ch = info.channels
        val spb = info.samplesPerBlock
        val want = maxOf(1, expectedSize / (2 * ch))
        // OpenAL に渡すので、ネイティブのバイト順の直接バッファ（バニラの JOrbisAudioStream と同じ）
        val out = BufferUtils.createByteBuffer(want * 2 * ch)
        var written = 0
        while (written < want) {
            if (position >= info.frames) {
                if (!loop) break
                position = 0
            }
            val b = position / spb
            if (b != decoded) {
                ImaAdpcm.decodeBlock(clip.wav, info, b, block)
                decoded = b
            }
            val inBlock = position - b * spb
            val n = minOf(spb - inBlock, info.frames - position, want - written)
            for (k in inBlock * ch until (inBlock + n) * ch) out.putShort(block[k])
            position += n
            written += n
        }
        out.flip()
        return out
    }

    override fun close() {}
}
