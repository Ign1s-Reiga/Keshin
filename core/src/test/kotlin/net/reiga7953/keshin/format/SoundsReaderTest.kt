package net.reiga7953.keshin.format

import net.reiga7953.keshin.model.Avatar
import net.reiga7953.keshin.model.SoundRolloff
import net.reiga7953.keshin.model.Sounds
import net.reiga7953.keshin.model.TrackKind
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** sounds.json と sounds/<番号>.wav、ギミックの音の曲線 */
class SoundsReaderTest {
    private val inf = Float.POSITIVE_INFINITY

    @Test
    fun readsTheSounds() = checkSounds(KeshinReader.read(TestKeshin().withSounds().build()))

    /** [TestKeshin.withSounds] の音を読んだ値。C# が書いた見本（[SampleFilesTest]）にも使う */
    fun checkSounds(a: Avatar) {
        val (hat, chime) = a.sounds.sources
        assertEquals("HatSound", hat.name)
        assertEquals(0, hat.node)
        assertEquals(0, hat.clip)
        assertEquals(0.5f, hat.volume)
        assertEquals(1.5f, hat.pitch)
        assertTrue(hat.loop)
        assertTrue(hat.playOnAwake)
        assertEquals(1f, hat.spatialBlend)
        assertEquals(SoundRolloff.LINEAR, hat.rolloff)
        assertEquals(2f, hat.minDistance)
        assertEquals(20f, hat.maxDistance)
        // 書いていない欄は Unity の AudioSource の初期値
        assertEquals("Chime", chime.name)
        assertEquals(4, chime.node)
        assertEquals(1f, chime.volume)
        assertEquals(1f, chime.pitch)
        assertFalse(chime.loop)
        assertTrue(chime.playOnAwake)
        assertEquals(0f, chime.spatialBlend)
        assertEquals(SoundRolloff.LOGARITHMIC, chime.rolloff)
        assertEquals(1f, chime.minDistance)
        assertEquals(500f, chime.maxDistance)
        val clip = a.sounds.clips.single()
        assertEquals("tone", clip.name)
        val info = clip.info
        assertEquals(listOf(1, 8000, 1100, 256, 505, 3), listOf(info.channels, info.sampleRate, info.frames, info.blockAlign, info.samplesPerBlock, info.blocks))
        assertContentEquals(intArrayOf(1), a.gimmick.disabledSounds)
        val t = a.gimmick.clips[0].tracks[2]
        assertEquals(TrackKind.SOUND_ENABLED, t.kind)
        assertEquals(1, t.target)
        assertContentEquals(floatArrayOf(0f, 1f, inf, inf), t.keys)
    }

    @Test
    fun anAvatarWithoutSoundsHasNone() {
        assertSame(Sounds.EMPTY, KeshinReader.read(TestKeshin().build()).sounds)
        assertTrue(KeshinReader.read(TestKeshin().apply { sounds = obj() }.build()).sounds.isEmpty)
    }

    @Test
    fun rejectsBrokenSounds() {
        fun bad(contains: String, limits: KeshinLimits = KeshinLimits.DEFAULT, edit: TestKeshin.() -> Unit) = assertRejects(contains, limits) {
            withSounds()
            edit()
        }
        bad("sounds/0.wav が決まりどおりの IMA ADPCM の WAV ではありません（1 か 2 チャンネル、8000～96000 Hz）") { soundClips[0] = TestKeshin.png(1, 1) }
        bad("sounds.json.clips の数（1 個）が sounds/ の WAV の数（2 個）と違います") { soundClips += TestKeshin.wav(10) }
        bad("sounds.json.sources[0].clip の音のファイル 0 番は 2 チャンネルですが、場所から聞こえる音（spatialBlend が 0 より大きい）には 1 チャンネルの音のファイルを使います") {
            soundClips[0] = TestKeshin.wav(10, channels = 2)
        }
        bad("sounds.json.clips[1] の音のファイルをどの音も使っていません") {
            sounds.a("clips") += obj("name" to "spare")
            soundClips += TestKeshin.wav(5)
        }
        bad("sounds.json.sources[0].clip の番号 1 が範囲外です（音のファイル は 1 個）") { sounds.a("sources").at(0)["clip"] = 1 }
        bad("sounds.json.sources[1].node の参照 \"4-Hat\" の名前が") { sounds.a("sources").at(1)["node"] = "4-Hat" }
        bad("sounds.json.sources[0].volume が範囲外です") { sounds.a("sources").at(0)["volume"] = 1.5f }
        bad("sounds.json.sources[0].pitch が範囲外です") { sounds.a("sources").at(0)["pitch"] = 0.25f }
        bad("sounds.json.sources[0].spatialBlend が範囲外です") { sounds.a("sources").at(0)["spatialBlend"] = 2 }
        bad("sounds.json.sources[0].minDistance が範囲外です") { sounds.a("sources").at(0)["minDistance"] = -1 }
        bad("sounds.json.sources[0].maxDistance の値 1.0 が minDistance の 2.0 より小さいです") { sounds.a("sources").at(0)["maxDistance"] = 1 }
        bad("sounds.json.sources[0].rolloff の値 \"custom\" は使えません") { sounds.a("sources").at(0)["rolloff"] = "custom" }
        bad("sounds.json.sources[1].name がありません") { sounds.a("sources").at(1).remove("name") }
        bad("sounds.json.sources の音が多すぎます", KeshinLimits.DEFAULT.copy(maxSoundSources = 1)) {}
        bad("sounds.json.clips の音のファイルが多すぎます", KeshinLimits.DEFAULT.copy(maxSoundClips = 1)) { sounds.a("clips") += obj("name" to "spare") }
    }

    @Test
    fun rejectsBadSoundEntries() {
        fun bad(contains: String, limits: KeshinLimits = KeshinLimits.DEFAULT, edit: (MutableList<Pair<String, ByteArray>>) -> Unit) =
            assertRejectsFile(contains, TestKeshin.pack(TestKeshin().withSounds().entries().also(edit)), limits)
        assertRejectsEntries("sounds/ の音のファイルがあるのに sounds.json がありません") { it += "sounds/0.wav" to TestKeshin.wav(10) }
        bad("sounds/1.wav の番号が飛んでいます（音のファイルは 0 番から隙間なく並べる）") { it[it.size - 1] = "sounds/1.wav" to it.last().second }
        bad("sounds.json の並びが決まりと違います（sounds/0.wav の後ろに置けません）") { it.add(it.removeAt(it.size - 2)) }
        bad("icons/0.png の並びが決まりと違います") { it.add(it.removeAt(it.indexOfFirst { e -> e.first == "icons/0.png" })) }
        bad("入れられないファイル") { it += "sounds/01.wav" to TestKeshin.wav(10) }
        bad("入れられないファイル") { it += "sounds/1.ogg" to ByteArray(4) }
        bad("sounds.json が大きすぎます", KeshinLimits.DEFAULT.copy(maxSoundsBytes = 16)) {}
        bad("sounds/0.wav が大きすぎます", KeshinLimits.DEFAULT.copy(maxSoundClipBytes = 100)) {}
        bad("sounds/ の音のファイルが多すぎます（0 個まで）", KeshinLimits.DEFAULT.copy(maxSoundClips = 0)) {}
        bad("sounds/ の音のファイルの合計が大きすぎます（1000 バイトまで）", KeshinLimits.DEFAULT.copy(maxSoundClipsBytes = 1000)) { it += "sounds/1.wav" to TestKeshin.wav(1100) }
    }

    @Test
    fun rejectsBadSoundTracks() {
        fun bad(contains: String, edit: TestKeshin.() -> Unit) = assertRejects(contains) {
            withSounds()
            edit()
        }
        fun TestKeshin.soundTrack() = gimmick.a("clips").at(0).a("tracks").at(2)
        bad("gimmick.json.disabledSounds[0] の番号 2 が範囲外です（音 は 2 個）") { gimmick!!["disabledSounds"] = arr(2) }
        bad("gimmick.json.disabledSounds に同じ音（1 番）が 2 回あります") { gimmick!!["disabledSounds"] = arr(1, 1) }
        bad("tracks[2].sound の番号 2 が範囲外です（音 は 2 個）") { soundTrack()["sound"] = 2 }
        bad("tracks[2].node のノード 0 番は、音 1 番「Chime」を鳴らすノード（4 番）ではありません") { soundTrack()["node"] = "0-Hat" }
        bad("tracks[2].keys[1] の値 0.5 は 0 か 1 にします") { soundTrack()["keys"] = arr(0, 0.5f, null, null) }
        bad("tracks[2].sound がありません") { soundTrack().remove("sound") }
        bad("tracks[0].sound は書けません（kind が active のとき）") { gimmick.a("clips").at(0).a("tracks").at(0)["sound"] = 0 }
        // sounds.json が無ければ、音を指せない
        assertRejects("tracks[2].sound の番号 1 が範囲外です（音 は 0 個）") {
            withSounds()
            sounds = null
            soundClips.clear()
            gimmick!!.remove("disabledSounds")
        }
    }
}
