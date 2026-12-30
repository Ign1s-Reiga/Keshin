package net.reiga7953.keshin.avatar

import net.reiga7953.keshin.format.KeshinReader
import net.reiga7953.keshin.format.TestKeshin
import net.reiga7953.keshin.format.a
import net.reiga7953.keshin.format.at
import net.reiga7953.keshin.gimmick.GimmickRuntime
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.skin.Skinner
import net.reiga7953.keshin.spring.Placement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ParticlePlaybackTest {
    /** Sparkle は最初は隠れている帽子（0 番）から、Dust は頭（4 番）から最初は粒を出さない。帽子を出すクリップが帽子を出して Dust を出し始める */
    private class Rig(k: TestKeshin, val placement: Placement = Placement.ORIGIN) {
        val avatar = KeshinReader.read(k.build())
        val gimmicks = GimmickRuntime(avatar)
        val skinner = Skinner(avatar).also { it.update() }
        val particles = ParticlePlayback(avatar, seed = 1)

        fun step(dt: Float = 0.05f) {
            gimmicks.update(dt)
            particles.update(gimmicks, skinner, placement, dt)
        }
    }

    private fun TestKeshin.plain() = apply {
        // 確かめやすいよう、1 秒に 20 個・一生 100 秒・バースト無し・遅れ無し・ループする
        particles.a("systems").at(0).apply {
            remove("bursts")
            this["lifetime"] = arr(100, 100)
            this["simulationSpace"] = "local"
        }
        particles.a("systems").at(1).apply {
            remove("startDelay")
            remove("loop")
            remove("simulationSpeed")
            this["rate"] = 20
            this["lifetime"] = arr(100, 100)
        }
    }

    private fun arr(vararg items: Any?) = net.reiga7953.keshin.format.arr(*items)

    @Test
    fun playsWhileTheNodeIsShownAndClearsWhenItIsHidden() {
        val r = Rig(TestKeshin().withParticles().plain())
        r.step()
        assertEquals(0, r.particles.simulators[0].count, "帽子が隠れている")
        assertFalse(r.particles.simulators[0].playing)
        assertEquals(0, r.particles.simulators[1].count, "Dust は粒を出さない")
        assertTrue(r.particles.simulators[1].playing, "粒を出さなくても再生はしている")
        r.gimmicks.setParam("Hat", 1f)
        repeat(20) { r.step() }
        // 1 秒で 20 個（ちょうど 1 秒の 20 個目は次のフレーム）
        assertTrue(r.particles.simulators[0].count in 19..20, "帽子が出たら出し始める（${r.particles.simulators[0].count}）")
        assertTrue(r.particles.simulators[1].count in 19..20, "Dust も出し始める（${r.particles.simulators[1].count}）")
        assertTrue(r.particles.visible(0))
        r.gimmicks.setParam("Hat", 0f)
        r.step()
        assertEquals(0, r.particles.simulators[0].count, "隠れると粒をすべて消す")
        assertFalse(r.particles.visible(0))
        assertTrue(r.particles.simulators[1].count >= 19, "出すのを止めても、出ている粒は残る")
        r.gimmicks.setParam("Hat", 1f)
        r.step()
        assertEquals(0f + 0.05f, r.particles.simulators[0].time, 1e-6f, "また出たら始めから再生する")
    }

    @Test
    fun theRendererOnlyHidesTheParticles() {
        val r = Rig(TestKeshin().withParticles().plain().apply { gimmick!!.remove("hidden"); gimmick!!["disabledParticleRenderers"] = arr(0) })
        repeat(10) { r.step() }
        assertTrue(r.particles.simulators[0].count > 0, "描かなくても粒は出て動く")
        assertFalse(r.particles.visible(0))
    }

    @Test
    fun keepsTheTotalUnderTheLimit() {
        val r = Rig(TestKeshin().withParticles().plain().apply { gimmick!!.remove("hidden"); gimmick!!.remove("disabledParticleEmissions") })
        r.particles.maxParticles = 15
        repeat(40) { r.step() }
        assertEquals(15, r.particles.count)
    }

    @Test
    fun updatingWithoutAPoseOnlyFollowsTheVisibility() {
        val r = Rig(TestKeshin().withParticles().plain())
        r.gimmicks.setParam("Hat", 1f)
        r.gimmicks.update(0.05f)
        r.particles.updateActivity(r.gimmicks)
        assertTrue(r.particles.simulators[0].playing, "出たら始める")
        assertEquals(0, r.particles.simulators[0].count, "粒は進めない")
        r.gimmicks.setParam("Hat", 0f)
        r.gimmicks.update(0.05f)
        r.particles.updateActivity(r.gimmicks)
        assertFalse(r.particles.simulators[0].playing)
    }

    @Test
    fun worldParticlesStayWhereTheAvatarLeftThem() {
        // Sparkle を世界の空間で、速さ 0 で出し、アバターを x へ 10 動かす。W は世界を置き方の倍率（2）で割ったもの
        val k = TestKeshin().withParticles().plain().apply {
            gimmick!!.remove("hidden")
            particles.a("systems").at(0)["simulationSpace"] = "world"
            particles.a("systems").at(0)["speed"] = arr(0, 0)
            particles.a("systems").at(0)["gravity"] = 0
        }
        val r = Rig(k)
        fun step(x: Double): List<Float> {
            r.gimmicks.update(0.1f)
            r.particles.update(r.gimmicks, r.skinner, Placement(x, 64.0, -20.0, Quat.IDENTITY, 2f), 0.1f)
            val xs = ArrayList<Float>()
            r.particles.forEach(0) { px, _, _, _, _, _, _, _, _ -> xs += px }
            return xs
        }
        step(100.0)
        step(100.0)
        val first = step(100.0)
        assertTrue(first.isNotEmpty())
        val after = step(110.0)
        assertEquals(100.0, r.particles.anchorX)
        assertEquals(2f, r.particles.scale)
        // 前の粒はそのまま、新しい粒はアバターの動いた道（W で 5）に並ぶ
        for (x in first) assertTrue(after.any { kotlin.math.abs(it - x) < 1e-5f }, "前の粒が動いています（$x）")
        val born = after.filter { a -> first.none { kotlin.math.abs(it - a) < 1e-5f } }
        assertTrue(born.isNotEmpty())
        for (x in born) assertTrue(x > first.max() && x <= first.max() + 5f + 1e-3f, "新しい粒の場所 $x")
    }
}
