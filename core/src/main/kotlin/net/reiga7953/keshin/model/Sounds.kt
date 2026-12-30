package net.reiga7953.keshin.model

import net.reiga7953.keshin.audio.ImaAdpcm
import kotlin.math.min

/** 音（sounds.json と sounds/）。Unity の AudioSource を写したもの（設計書「sounds.json」） */
class Sounds(val sources: List<SoundSource>, val clips: List<SoundClip>) {
    val isEmpty: Boolean get() = sources.isEmpty()

    companion object {
        val EMPTY = Sounds(emptyList(), emptyList())
    }
}

/** IMA ADPCM の WAV の音 1 つ（`sounds/<番号>.wav`）。[info] は読むときに確かめた形 */
class SoundClip(val name: String, val wav: ByteArray, val info: ImaAdpcm.Info)

/** 距離による小さくなり方（Unity の AudioRolloffMode） */
enum class SoundRolloff {
    /** 最小距離より遠いと 最小距離 ÷ 距離。最大距離より遠くでは最大距離での大きさのまま */
    LOGARITHMIC,

    /** 最小距離から最大距離までまっすぐ小さくなり、最大距離より遠くでは 0 */
    LINEAR,
}

/**
 * 鳴らす場所 1 つ（Unity の AudioSource）。[node] とその祖先が表示中で、部品が有効になったときに、[playOnAwake] なら始めから鳴らす。
 * 隠れるか無効になると止める（Unity と同じ）
 */
class SoundSource(
    val name: String,
    val node: Int,
    /** [Sounds.clips] の番号 */
    val clip: Int,
    /** 0～1 */
    val volume: Float = 1f,
    /** 再生の速さと音の高さ（0.5～2） */
    val pitch: Float = 1f,
    val loop: Boolean = false,
    val playOnAwake: Boolean = true,
    /** 0 なら距離と向きによらない音、1 なら場所から聞こえる音 */
    val spatialBlend: Float = 0f,
    val rolloff: SoundRolloff = SoundRolloff.LOGARITHMIC,
    /** m */
    val minDistance: Float = 1f,
    /** m（[minDistance] 以上） */
    val maxDistance: Float = 500f,
) {
    /**
     * 聞く人が [distance] m 離れているときの大きさの倍率（[volume] は掛けない）。
     * Unity の説明どおり、距離による倍率を [spatialBlend] で混ぜる（0 なら 1、1 なら距離による倍率そのまま）
     */
    fun gain(distance: Float): Float = (1f - spatialBlend) + spatialBlend * rolloffGain(distance)

    /** 距離による倍率。[minDistance] 以内は 1 */
    fun rolloffGain(distance: Float): Float {
        if (!(distance > minDistance)) return 1f
        return when (rolloff) {
            SoundRolloff.LOGARITHMIC -> minDistance / min(distance, maxDistance)
            SoundRolloff.LINEAR -> if (distance >= maxDistance) 0f else (maxDistance - distance) / (maxDistance - minDistance)
        }
    }
}
