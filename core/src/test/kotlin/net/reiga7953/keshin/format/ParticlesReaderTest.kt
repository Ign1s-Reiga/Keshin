package net.reiga7953.keshin.format

import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.Avatar
import net.reiga7953.keshin.model.FloatRange
import net.reiga7953.keshin.model.ParticleBlend
import net.reiga7953.keshin.model.ParticleGradientMode
import net.reiga7953.keshin.model.ParticleScaling
import net.reiga7953.keshin.model.ParticleShapeType
import net.reiga7953.keshin.model.ParticleSpace
import net.reiga7953.keshin.model.Particles
import net.reiga7953.keshin.model.Rgba
import net.reiga7953.keshin.model.TrackKind
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** particles.json と、ギミックのパーティクルの曲線 */
class ParticlesReaderTest {
    private val inf = Float.POSITIVE_INFINITY

    @Test
    fun readsTheParticles() = checkParticles(KeshinReader.read(TestKeshin().withParticles().build()))

    /** [TestKeshin.withParticles] のパーティクルを読んだ値。C# が書いた見本（[SampleFilesTest]）にも使う */
    fun checkParticles(a: Avatar) {
        val (sparkle, dust) = a.particles.systems
        assertEquals("Sparkle", sparkle.name)
        assertEquals(0, sparkle.node)
        assertEquals(2f, sparkle.duration)
        assertTrue(sparkle.loop)
        assertEquals(FloatRange(0.5f, 1f), sparkle.lifetime)
        assertEquals(FloatRange(1f, 2f), sparkle.speed)
        assertEquals(FloatRange(0.125f, 0.25f), sparkle.size)
        assertEquals(Rgba(1f, 0.5f, 0f, 1f), sparkle.colorMin)
        assertEquals(Rgba(1f, 1f, 0f, 1f), sparkle.colorMax)
        assertEquals(0.25f, sparkle.gravity)
        assertEquals(ParticleSpace.WORLD, sparkle.space)
        assertEquals(ParticleScaling.HIERARCHY, sparkle.scaling)
        assertEquals(200, sparkle.maxParticles)
        assertEquals(20f, sparkle.rate)
        val burst = sparkle.bursts.single()
        assertEquals(listOf(0f, 5f, 10f, 2f, 0.5f, 0.5f), listOf(burst.time, burst.minCount.toFloat(), burst.maxCount.toFloat(), burst.cycles.toFloat(), burst.interval, burst.probability))
        val cone = sparkle.shape!!
        assertEquals(ParticleShapeType.CONE, cone.type)
        assertEquals(0.0625f, cone.radius)
        assertEquals(1f, cone.radiusThickness)
        assertEquals(15f, cone.angle)
        assertEquals(Quat(0.5f, 0.5f, 0.5f, 0.5f), cone.rotation)
        assertEquals(Vec3.ZERO, cone.position)
        assertEquals(Vec3.ONE, cone.scale)
        val g = sparkle.colorOverLifetime!!
        assertEquals(ParticleGradientMode.BLEND, g.mode)
        assertContentEquals(floatArrayOf(0f, 1f, 1f, 1f, 1f, 1f, 0f, 0f), g.colors)
        assertContentEquals(floatArrayOf(0f, 1f, 0.75f, 1f, 1f, 0f), g.alphas)
        assertContentEquals(floatArrayOf(0f, 1f, 0f, -1f, 1f, 0f, -1f, 0f), sparkle.sizeOverLifetime)
        assertEquals(0, sparkle.image)
        assertTrue(sparkle.clamp)
        assertEquals(ParticleBlend.ADDITIVE, sparkle.blend)
        assertEquals(Rgba(1.25f, 1.25f, 1.25f, 2f), sparkle.tint)
        // 書いていない欄は Unity の ParticleSystem の初期値
        assertEquals("Dust", dust.name)
        assertEquals(4, dust.node)
        assertEquals(1f, dust.duration)
        assertFalse(dust.loop)
        assertEquals(0.25f, dust.startDelay)
        assertEquals(FloatRange(5f), dust.lifetime)
        assertEquals(FloatRange(5f), dust.speed)
        assertEquals(FloatRange(1f), dust.size)
        assertEquals(Rgba.WHITE, dust.colorMin)
        assertEquals(0f, dust.gravity)
        assertEquals(ParticleSpace.LOCAL, dust.space)
        assertEquals(1.5f, dust.simulationSpeed)
        assertEquals(ParticleScaling.SHAPE, dust.scaling)
        assertEquals(1000, dust.maxParticles)
        assertEquals(10f, dust.rate)
        assertTrue(dust.bursts.isEmpty())
        assertEquals(ParticleShapeType.SPHERE, dust.shape!!.type)
        assertEquals(0.25f, dust.shape!!.radius)
        assertEquals(0f, dust.shape!!.radiusThickness)
        assertNull(dust.colorOverLifetime)
        assertNull(dust.sizeOverLifetime)
        assertEquals(-1, dust.image)
        assertFalse(dust.clamp)
        assertEquals(ParticleBlend.ALPHA, dust.blend)
        assertEquals(Rgba.WHITE, dust.tint)
        assertEquals(setOf(0), a.particles.usedImages)
        assertContentEquals(intArrayOf(1), a.gimmick.disabledParticleEmissions)
        assertContentEquals(IntArray(0), a.gimmick.disabledParticleRenderers)
        val t = a.gimmick.clips[0].tracks.single { it.kind == TrackKind.PARTICLE_EMISSION }
        assertEquals(1, t.target)
        assertContentEquals(floatArrayOf(0f, 1f, inf, inf), t.keys)
    }

    @Test
    fun anAvatarWithoutParticlesHasNone() {
        assertSame(Particles.EMPTY, KeshinReader.read(TestKeshin().build()).particles)
        assertTrue(KeshinReader.read(TestKeshin().apply { particles = obj("systems" to arr()) }.build()).particles.isEmpty)
    }

    @Test
    fun readsTheOtherShapesAndTracks() {
        val a = KeshinReader.read(
            TestKeshin().withParticles().apply {
                particles.a("systems").at(1)["shape"] = obj("type" to "boxShell", "position" to arr(0, 1, 0), "scale" to arr(1, 2, 3))
                particles.a("systems") += obj("name" to "Volume", "node" to "4-Head", "shape" to obj("type" to "coneVolume", "length" to 2, "radiusThickness" to 0.5f))
                gimmick!!["disabledParticleRenderers"] = arr(0, 2)
                gimmick.a("clips").at(0).a("tracks") += obj("kind" to "particleRenderer", "node" to "4-Head", "particle" to 2, "keys" to arr(0, 0, null, null))
            }.build(),
        )
        val box = a.particles.systems[1].shape!!
        assertEquals(ParticleShapeType.BOX_SHELL, box.type)
        assertEquals(Vec3(0f, 1f, 0f), box.position)
        assertEquals(Vec3(1f, 2f, 3f), box.scale)
        val volume = a.particles.systems[2].shape!!
        assertEquals(ParticleShapeType.CONE_VOLUME, volume.type)
        assertEquals(2f, volume.length)
        assertEquals(0.5f, volume.radiusThickness)
        assertEquals(25f, volume.angle)
        assertContentEquals(intArrayOf(0, 2), a.gimmick.disabledParticleRenderers)
        assertEquals(2, a.gimmick.clips[0].tracks.single { it.kind == TrackKind.PARTICLE_RENDERER }.target)
    }

    @Test
    fun rejectsBrokenParticles() {
        fun bad(contains: String, limits: KeshinLimits = KeshinLimits.DEFAULT, edit: TestKeshin.() -> Unit) = assertRejects(contains, limits) {
            withParticles()
            edit()
        }
        fun TestKeshin.sparkle() = particles.a("systems").at(0)
        bad("particles.json.systems[0].node の参照 \"0-Head\" の名前が") { sparkle()["node"] = "0-Head" }
        bad("particles.json.systems[0].duration の値 0.0 が範囲外です（0 より大きく") { sparkle()["duration"] = 0 }
        bad("particles.json.systems[0].startDelay が範囲外です") { sparkle()["startDelay"] = -1 }
        bad("particles.json.systems[0].lifetime[0] の値 0.0 が範囲外です（0 より大きく") { sparkle()["lifetime"] = arr(0, 1) }
        bad("particles.json.systems[0].speed の最大 1.0 が最小 2.0 より小さいです") { sparkle()["speed"] = arr(2, 1) }
        bad("particles.json.systems[0].size の要素は 2 個です") { sparkle()["size"] = arr(1) }
        bad("particles.json.systems[0].color の要素は 2 個です") { sparkle()["color"] = arr(arr(1, 1, 1, 1)) }
        bad("particles.json.systems[0].color[1][2] が範囲外です") { sparkle()["color"] = arr(arr(1, 1, 1, 1), arr(1, 1, 2, 1)) }
        bad("particles.json.systems[0].simulationSpace") { sparkle()["simulationSpace"] = "custom" }
        bad("particles.json.systems[0].simulationSpeed の値 0.0 が範囲外です") { sparkle()["simulationSpeed"] = 0 }
        bad("particles.json.systems[0].maxParticles が範囲外です", KeshinLimits(maxParticlesPerSystem = 100)) {}
        bad("particles.json.systems[0].rate が範囲外です") { sparkle()["rate"] = -1 }
        bad("particles.json.systems[0].bursts のバーストが多すぎます", KeshinLimits(maxParticleBursts = 0)) {}
        bad("particles.json.systems のパーティクルが多すぎます", KeshinLimits(maxParticleSystems = 1)) {}
        bad("particles.json.systems[0].bursts[0].count の最大 5 が最小 6 より小さいです") { sparkle().a("bursts").at(0)["count"] = arr(6, 5) }
        bad("particles.json.systems[0].bursts[0].cycles が範囲外です") { sparkle().a("bursts").at(0)["cycles"] = 0 }
        bad("particles.json.systems[0].bursts[0].interval の値 0.0 が範囲外です") { sparkle().a("bursts").at(0)["interval"] = 0 }
        bad("particles.json.systems[0].bursts[0].probability が範囲外です") { sparkle().a("bursts").at(0)["probability"] = 2 }
        bad("particles.json.systems[0].shape.radius は書けません（type が box のとき）") { sparkle()["shape"] = obj("type" to "box", "radius" to 1) }
        bad("particles.json.systems[0].shape.length は書けません（type が cone のとき）") { sparkle().o("shape")["length"] = 2 }
        bad("particles.json.systems[0].shape.angle が範囲外です") { sparkle().o("shape")["angle"] = 95 }
        bad("particles.json.systems[0].shape.rotation が単位クォータニオンではありません") { sparkle().o("shape")["rotation"] = arr(0, 0, 0, 2) }
        bad("particles.json.systems[0].shape.type") { sparkle().o("shape")["type"] = "mesh" }
        bad("particles.json.systems[0].colorOverLifetime.colors の色のキーの数 0 が範囲外です（1～8 個）") { sparkle().o("colorOverLifetime")["colors"] = arr() }
        bad("particles.json.systems[0].colorOverLifetime.alphas[1] の時刻 0.5 が前のキーの時刻 0.75 より前です") {
            sparkle().o("colorOverLifetime")["alphas"] = arr(arr(0.75f, 1), arr(0.5f, 0))
        }
        bad("particles.json.systems[0].sizeOverLifetime[4] が範囲外です") { sparkle()["sizeOverLifetime"] = arr(0, 1, 0, 0, 2, 0, 0, 0) }
        bad("particles.json.systems[0].image の番号 2 が範囲外です（画像 は 2 個）") { sparkle()["image"] = 2 }
        bad("particles.json.systems[0].tint[0] が範囲外です") { sparkle()["tint"] = arr(17, 1, 1, 1) }
        bad("gimmick.json.disabledParticleEmissions[0] の番号 2 が範囲外です（パーティクル は 2 個）") { gimmick!!["disabledParticleEmissions"] = arr(2) }
        bad("gimmick.json.disabledParticleRenderers に同じパーティクル（0 番）が 2 回あります") { gimmick!!["disabledParticleRenderers"] = arr(0, 0) }
        fun TestKeshin.track() = gimmick.a("clips").at(0).a("tracks").let { it.at(it.size - 1) }
        bad("の番号 2 が範囲外です（パーティクル は 2 個）") { track()["particle"] = 2 }
        bad("のノード 0 番は、パーティクル 1 番「Dust」を出すノード（4 番）ではありません") { track()["node"] = "0-Hat" }
        bad("の値 0.5 は 0 か 1 にします") { track()["keys"] = arr(0, 0.5f, null, null) }
        bad("particle は書けません（kind が active のとき）") { gimmick.a("clips").at(0).a("tracks").at(0)["particle"] = 0 }
    }
}
