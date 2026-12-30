package net.reiga7953.keshin.format

import net.reiga7953.keshin.audio.ImaAdpcm
import net.reiga7953.keshin.model.SoundClip
import net.reiga7953.keshin.model.SoundRolloff
import net.reiga7953.keshin.model.SoundSource
import net.reiga7953.keshin.model.Sounds

/**
 * `sounds.json` と `sounds/<番号>.wav` を読む（設計書「sounds.json」）。音のファイルは IMA ADPCM の WAV（[ImaAdpcm]）で、
 * どの音のファイルもどこかの音が使う。場所から聞こえる音（spatialBlend が 0 より大きい）の音のファイルは 1 チャンネル
 */
internal object SoundsReader {
    const val SOURCE = "sounds.json"

    fun read(bytes: ByteArray, wavs: List<ByteArray>, nodeNames: List<String>, limits: KeshinLimits): Sounds {
        val o = StrictJson.parse(bytes, SOURCE)
        val clipArray = o.arrayOrNull("clips")?.limit(limits.maxSoundClips, "音のファイル")
        val clipObjects = clipArray?.objects() ?: emptyList()
        if (clipObjects.size != wavs.size) reject("${clipArray?.path ?: o.at("clips")} の数（${clipObjects.size} 個）が sounds/ の WAV の数（${wavs.size} 個）と違います")
        val clips = clipObjects.mapIndexed { i, c ->
            val info = ImaAdpcm.info(wavs[i]) ?: reject("sounds/$i.wav が決まりどおりの IMA ADPCM の WAV ではありません（1 か 2 チャンネル、${ImaAdpcm.MIN_SAMPLE_RATE}～${ImaAdpcm.MAX_SAMPLE_RATE} Hz）")
            SoundClip(c.text("name", limits.maxStringBytes), wavs[i], info)
        }
        val sources = o.arrayOrNull("sources")?.limit(limits.maxSoundSources, "音")?.objects()?.map { s ->
            val clip = s.index("clip", clips.size, "音のファイル")
            val spatialBlend = s.floatOrNull("spatialBlend", 0f..1f) ?: 0f
            if (spatialBlend > 0f && clips[clip].info.channels != 1) reject("${s.at("clip")} の音のファイル $clip 番は 2 チャンネルですが、場所から聞こえる音（spatialBlend が 0 より大きい）には 1 チャンネルの音のファイルを使います")
            val minDistance = s.floatOrNull("minDistance", 0f..MAX_DISTANCE) ?: 1f
            val maxDistance = s.floatOrNull("maxDistance", 0f..MAX_DISTANCE) ?: 500f
            if (maxDistance < minDistance) reject("${s.at("maxDistance")} の値 $maxDistance が minDistance の $minDistance より小さいです")
            SoundSource(
                s.text("name", limits.maxStringBytes),
                s.namedRef("node", nodeNames, "ノード"),
                clip,
                s.floatOrNull("volume", 0f..1f) ?: 1f,
                s.floatOrNull("pitch", 0.5f..2f) ?: 1f,
                s.bool("loop", false),
                s.bool("playOnAwake", true),
                spatialBlend,
                s.choiceOrNull("rolloff", ROLLOFFS) ?: SoundRolloff.LOGARITHMIC,
                minDistance,
                maxDistance,
            )
        } ?: emptyList()
        val used = BooleanArray(clips.size).also { u -> for (s in sources) u[s.clip] = true }
        used.forEachIndexed { i, u -> if (!u) reject("${clipArray!!.at(i)} の音のファイルをどの音も使っていません") }
        return Sounds(sources, clips)
    }

    private const val MAX_DISTANCE = 1_000_000f

    private val ROLLOFFS = mapOf("logarithmic" to SoundRolloff.LOGARITHMIC, "linear" to SoundRolloff.LINEAR)
}
