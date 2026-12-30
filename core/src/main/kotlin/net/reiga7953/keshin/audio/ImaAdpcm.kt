package net.reiga7953.keshin.audio

/**
 * IMA ADPCM の WAV（設計書「sounds/<番号>.wav」）。C# の Keshin.Format.Audio.ImaAdpcm と同じ決まりで読む。
 *
 * - ファイルは RIFF の見出し・fmt（20 バイト）・fact（4 バイト。1 チャンネルあたりのサンプルの数）・data の順で、ほかのチャンクは無い
 * - fmt は WAVE_FORMAT_IMA_ADPCM（0x0011）、1 か 2 チャンネル、8000～96000 Hz、1 サンプル 4 ビット。
 *   ブロックはチャンネルあたり 4 × (k + 1) バイト（k は 1～2047）で、1 ブロックのサンプルの数は 8k + 1
 * - ブロックは Microsoft の決まりの形（チャンネルごとに 4 バイトの見出し（最初のサンプル・ステップの番号 0～88・0）、
 *   そのあとチャンネルごとに 4 バイト（8 サンプル。下位の 4 ビットが先）ずつ交互に並べる）。最後のブロックの fact より後ろのサンプルは捨てる
 */
object ImaAdpcm {
    const val MIN_SAMPLE_RATE = 8000
    const val MAX_SAMPLE_RATE = 96000

    /** data の始まり（RIFF 12・fmt 28・fact 12・data の見出し 8 バイト） */
    const val HEADER_BYTES = 60

    private const val FORMAT_IMA_ADPCM = 0x0011

    private val INDEX_TABLE = intArrayOf(-1, -1, -1, -1, 2, 4, 6, 8, -1, -1, -1, -1, 2, 4, 6, 8)

    private val STEP_TABLE = intArrayOf(
        7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97, 107, 118, 130, 143,
        157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658, 724, 796, 876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878,
        2066, 2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358, 5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899, 15289,
        16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767,
    )

    /** WAV の形。[frames] は 1 チャンネルあたりのサンプルの数 */
    class Info(val channels: Int, val sampleRate: Int, val frames: Int, val blockAlign: Int, val samplesPerBlock: Int) {
        val blocks: Int get() = (frames + samplesPerBlock - 1) / samplesPerBlock

        /** 秒 */
        val seconds: Double get() = frames.toDouble() / sampleRate
    }

    /** 決まりどおりの IMA ADPCM の WAV ならその形、そうでなければ null。どのブロックの見出しも、ステップの番号が 0～88 で予備のバイトが 0 か見る */
    fun info(wav: ByteArray): Info? {
        if (wav.size < HEADER_BYTES) return null
        fun u16(at: Int) = (wav[at].toInt() and 0xFF) or ((wav[at + 1].toInt() and 0xFF) shl 8)
        fun u32(at: Int) = u16(at).toLong() or (u16(at + 2).toLong() shl 16)
        fun tag(at: Int, s: String) = (0..3).all { wav[at + it].toInt() == s[it].code }
        if (!tag(0, "RIFF") || u32(4) != wav.size - 8L || !tag(8, "WAVE")) return null
        if (!tag(12, "fmt ") || u32(16) != 20L || u16(20) != FORMAT_IMA_ADPCM) return null
        val channels = u16(22)
        val rate = u32(24)
        val blockAlign = u16(32)
        val samplesPerBlock = u16(38)
        if (channels !in 1..2 || rate !in MIN_SAMPLE_RATE.toLong()..MAX_SAMPLE_RATE.toLong() || u16(34) != 4 || u16(36) != 2) return null
        if (blockAlign % (4 * channels) != 0) return null
        val k = blockAlign / (4 * channels) - 1
        if (k !in 1..2047 || samplesPerBlock != 8 * k + 1) return null
        if (u32(28) != blockAlign.toLong() * rate / samplesPerBlock) return null
        if (!tag(40, "fact") || u32(44) != 4L) return null
        val frames = u32(48)
        if (frames < 1) return null
        if (!tag(52, "data")) return null
        val blocks = (frames + samplesPerBlock - 1) / samplesPerBlock
        if (u32(56) != blocks * blockAlign || HEADER_BYTES + blocks * blockAlign != wav.size.toLong()) return null
        for (b in 0 until blocks.toInt()) {
            for (c in 0 until channels) {
                val at = HEADER_BYTES + b * blockAlign + c * 4
                if ((wav[at + 2].toInt() and 0xFF) > 88 || wav[at + 3].toInt() != 0) return null
            }
        }
        return Info(channels, rate.toInt(), frames.toInt(), blockAlign, samplesPerBlock)
    }

    /**
     * [block] 番目のブロックを、チャンネルを交互に並べた 16 ビットのサンプルにして [out] に書く（[Info.samplesPerBlock] × チャンネルの数）。
     * [wav] は [info] を通したもの
     */
    fun decodeBlock(wav: ByteArray, info: Info, block: Int, out: ShortArray) {
        val ch = info.channels
        val at = HEADER_BYTES + block * info.blockAlign
        val predictor = IntArray(ch)
        val index = IntArray(ch)
        for (c in 0 until ch) {
            predictor[c] = ((wav[at + c * 4].toInt() and 0xFF) or (wav[at + c * 4 + 1].toInt() shl 8)).toShort().toInt()
            index[c] = wav[at + c * 4 + 2].toInt() and 0xFF
            out[c] = predictor[c].toShort()
        }
        var p = at + 4 * ch
        for (g in 0 until (info.samplesPerBlock - 1) / 8) {
            for (c in 0 until ch) {
                for (k in 0 until 4) {
                    val v = wav[p++].toInt() and 0xFF
                    val i = 1 + g * 8 + k * 2
                    out[i * ch + c] = step(v and 0x0F, predictor, index, c)
                    out[(i + 1) * ch + c] = step(v shr 4, predictor, index, c)
                }
            }
        }
    }

    /** 1 つの 4 ビットで予測とステップを進め、復号したサンプルを返す（IMA の決まりの計算） */
    private fun step(nibble: Int, predictor: IntArray, index: IntArray, c: Int): Short {
        val step = STEP_TABLE[index[c]]
        var diff = step shr 3
        if (nibble and 1 != 0) diff += step shr 2
        if (nibble and 2 != 0) diff += step shr 1
        if (nibble and 4 != 0) diff += step
        val p = (if (nibble and 8 != 0) predictor[c] - diff else predictor[c] + diff).coerceIn(-32768, 32767)
        predictor[c] = p
        index[c] = (index[c] + INDEX_TABLE[nibble]).coerceIn(0, 88)
        return p.toShort()
    }

    /** すべてのサンプル（チャンネルを交互に並べたもの、fact の数まで） */
    fun decode(wav: ByteArray, info: Info): ShortArray {
        val ch = info.channels
        val out = ShortArray(info.frames * ch)
        val block = ShortArray(info.samplesPerBlock * ch)
        for (b in 0 until info.blocks) {
            decodeBlock(wav, info, b, block)
            val count = minOf(info.samplesPerBlock, info.frames - b * info.samplesPerBlock)
            block.copyInto(out, b * info.samplesPerBlock * ch, 0, count * ch)
        }
        return out
    }
}
