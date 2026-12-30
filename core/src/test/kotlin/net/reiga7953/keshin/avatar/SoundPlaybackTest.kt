package net.reiga7953.keshin.avatar

import net.reiga7953.keshin.format.KeshinReader
import net.reiga7953.keshin.format.TestKeshin
import net.reiga7953.keshin.format.a
import net.reiga7953.keshin.format.at
import net.reiga7953.keshin.gimmick.GimmickRuntime
import net.reiga7953.keshin.model.SoundRolloff
import net.reiga7953.keshin.model.SoundSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SoundPlaybackTest {
    private class Rig(k: TestKeshin) {
        val avatar = KeshinReader.read(k.build())
        val gimmicks = GimmickRuntime(avatar)
        val sounds = SoundPlayback(avatar)

        fun step() {
            gimmicks.update(0.016f)
            sounds.update(gimmicks)
        }
    }

    @Test
    fun playsWhenTheNodeIsShownAndTheSourceIsEnabled() {
        // HatSound は最初は隠れている帽子で、Chime は最初は無効。帽子を出すクリップが帽子を出して Chime を有効にする
        val r = Rig(TestKeshin().withSounds())
        r.step()
        assertFalse(r.sounds.playing(0), "帽子が隠れている")
        assertFalse(r.sounds.playing(1), "部品が無効")
        assertEquals(listOf(0, 0), listOf(r.sounds.starts(0), r.sounds.starts(1)))
        r.gimmicks.setParam("Hat", 1f)
        r.step()
        assertTrue(r.gimmicks.soundEnabled(1))
        assertTrue(r.sounds.playing(0) && r.sounds.playing(1))
        assertEquals(listOf(1, 1), listOf(r.sounds.starts(0), r.sounds.starts(1)))
        r.step()
        assertEquals(listOf(1, 1), listOf(r.sounds.starts(0), r.sounds.starts(1)), "出たままなら鳴らし直さない")
        r.gimmicks.setParam("Hat", 0f)
        r.step()
        assertFalse(r.sounds.playing(0) || r.sounds.playing(1), "隠れるか無効になると止める")
        r.gimmicks.setParam("Hat", 1f)
        r.step()
        assertEquals(listOf(2, 2), listOf(r.sounds.starts(0), r.sounds.starts(1)), "また出たら始めから鳴らす")
    }

    @Test
    fun aShownAndEnabledSourcePlaysFromTheStart() {
        // 帽子を最初から出しておけば、HatSound は最初の update で鳴らし始める
        val r = Rig(TestKeshin().withSounds().apply { gimmick!!.remove("hidden") })
        r.step()
        assertTrue(r.sounds.playing(0))
        assertEquals(1, r.sounds.starts(0))
    }

    @Test
    fun aSourceWithoutPlayOnAwakeNeverPlays() {
        val r = Rig(TestKeshin().withSounds().apply { sounds.a("sources").at(1)["playOnAwake"] = false })
        r.gimmicks.setParam("Hat", 1f)
        r.step()
        assertTrue(r.gimmicks.soundEnabled(1))
        assertFalse(r.sounds.playing(1))
        assertEquals(0, r.sounds.starts(1))
    }

    @Test
    fun theGainFollowsUnityRolloff() {
        fun s(rolloff: SoundRolloff, min: Float, max: Float, blend: Float = 1f) = SoundSource("s", 0, 0, spatialBlend = blend, rolloff = rolloff, minDistance = min, maxDistance = max)
        val log = s(SoundRolloff.LOGARITHMIC, 1f, 500f)
        assertEquals(1f, log.gain(0.5f), "最小距離より近いと 1")
        assertEquals(0.5f, log.gain(2f), "最小距離 ÷ 距離")
        assertEquals(1f / 500f, log.gain(1000f), "最大距離より遠くでは、最大距離での大きさのまま")
        val linear = s(SoundRolloff.LINEAR, 2f, 20f)
        assertEquals(1f, linear.gain(1f))
        assertEquals(0.5f, linear.gain(11f))
        assertEquals(0f, linear.gain(20f))
        assertEquals(0f, linear.gain(30f))
        assertEquals(0f, s(SoundRolloff.LINEAR, 3f, 3f).gain(3.5f), "最小距離と最大距離が同じなら、それより遠くは 0")
        assertEquals(0f, s(SoundRolloff.LOGARITHMIC, 0f, 10f).gain(1f), "最小距離が 0 なら、離れると 0")
        // spatialBlend で、距離によらない大きさ（1）と混ぜる
        assertEquals(0.625f, s(SoundRolloff.LOGARITHMIC, 1f, 500f, blend = 0.5f).gain(4f))
        assertEquals(1f, s(SoundRolloff.LINEAR, 2f, 20f, blend = 0f).gain(100f))
    }
}
