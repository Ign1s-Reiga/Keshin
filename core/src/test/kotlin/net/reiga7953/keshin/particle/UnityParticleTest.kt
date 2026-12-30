package net.reiga7953.keshin.particle

import net.reiga7953.keshin.format.JsonArray
import net.reiga7953.keshin.format.JsonNumber
import net.reiga7953.keshin.format.JsonObject
import net.reiga7953.keshin.format.StrictJson
import net.reiga7953.keshin.format.asArray
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.FloatRange
import net.reiga7953.keshin.model.ParticleBurst
import net.reiga7953.keshin.model.ParticleGradient
import net.reiga7953.keshin.model.ParticleGradientMode
import net.reiga7953.keshin.model.ParticleScaling
import net.reiga7953.keshin.model.ParticleShape
import net.reiga7953.keshin.model.ParticleShapeType
import net.reiga7953.keshin.model.ParticleSpace
import net.reiga7953.keshin.model.ParticleSystemDef
import net.reiga7953.keshin.model.Rgba
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Unity 2022.3 の ParticleSystem を動かした記録と、[ParticleSimulator] を 1 フレームずつ比べる。
 * 記録は tools/unity-probe の ParticleProbe.cs（結果は src/test/resources/unity-probe/particles.json）。
 * 実験の物体は、記録の名前ごとに ParticleProbe.cs と同じ組み立てにする（どれも Unity の初期値ではなく、ParticleProbe.Make の値から始める）。
 * 座標は Unity のまま（左手系）で比べる（回転の式は右手系と同じなので、変換は要らない）
 */
class UnityParticleTest {
    private val data = StrictJson.parse(javaClass.getResourceAsStream("/unity-probe/particles.json")!!.readBytes(), "particles.json")

    /** ParticleProbe.Make と同じ初期値 */
    private fun probe(
        duration: Float = 5f, loop: Boolean = true, startDelay: Float = 0f, lifetime: Float = 100f, speed: Float = 0f, size: Float = 1f,
        gravity: Float = 0f, space: ParticleSpace = ParticleSpace.LOCAL, scaling: ParticleScaling = ParticleScaling.LOCAL, maxParticles: Int = 1000,
        rate: Float = 0f, bursts: List<ParticleBurst> = emptyList(), shape: ParticleShape? = null, simulationSpeed: Float = 1f,
        color: Rgba = Rgba.WHITE, colorOverLifetime: ParticleGradient? = null, sizeOverLifetime: FloatArray? = null,
    ) = ParticleSystemDef(
        "probe", 0, duration = duration, loop = loop, startDelay = startDelay, lifetime = FloatRange(lifetime), speed = FloatRange(speed), size = FloatRange(size),
        colorMin = color, colorMax = color, gravity = gravity, space = space, simulationSpeed = simulationSpeed, scaling = scaling, maxParticles = maxParticles,
        rate = rate, bursts = bursts, shape = shape, colorOverLifetime = colorOverLifetime, sizeOverLifetime = sizeOverLifetime,
    )

    private class Particle(val x: Float, val y: Float, val z: Float, val halfWidth: Float, val halfHeight: Float, val r: Float, val g: Float, val b: Float, val a: Float)

    /** 1 フレームの終わりの様子。[remaining] は [particles] と同じ順の残りの一生 */
    private class Frame(val time: Float, val count: Int, val particles: List<Particle>, val remaining: List<Float>, val velocities: List<Vec3>)

    /** ParticleProbe.Record と同じく、フレームごとに [each] を呼んでから [dt] 秒進め、粒の数と粒を記録する */
    private fun run(
        def: ParticleSystemDef, dt: Float, frames: Int, emitter: ParticleEmitter = ParticleEmitter(), seed: Int = 1,
        each: (Int, ParticleSimulator, ParticleEmitter) -> Boolean = { _, _, _ -> true },
    ): List<Frame> {
        val sim = ParticleSimulator(def, Random(seed))
        sim.restart()
        emitter.forgetPrevious()
        val out = ArrayList<Frame>()
        for (f in 1..frames) {
            emitter.forgetPrevious()
            val emitting = each(f, sim, emitter)
            sim.step(dt, emitter, emitting)
            val list = ArrayList<Particle>()
            sim.forEach(emitter) { x, y, z, hw, hh, r, g, b, a -> list += Particle(x, y, z, hw, hh, r, g, b, a) }
            out += Frame(sim.time, sim.count, list, sim.remainingLifetimes(), sim.velocities())
        }
        return out
    }

    private fun JsonArray.floatAt(i: Int): Float = (items[i] as JsonNumber).float

    private fun JsonArray.intAt(i: Int): Int = (items[i] as JsonNumber).float.toInt()

    /**
     * 粒の数を比べる。数が変わるフレームの境目（ちょうどフレームの終わりの時刻に生まれる粒や消える粒を、前後どちらのフレームで数えるかは、
     * 32 ビットの実数の足し算の丸めで決まる）だけは 1 つの違いを許し、それも全体の 1 割（少なくとも 3 フレーム）までにする
     */
    private fun assertCounts(name: String, def: ParticleSystemDef, dt: Float, each: (Int, ParticleSimulator, ParticleEmitter) -> Boolean = { _, _, _ -> true }) {
        val rec = data.obj("counts").obj(name)
        val want = rec.array("n")
        val times = rec.array("time")
        val frames = run(def, dt, want.size, each = each)
        var boundary = 0
        for (f in 0 until want.size) {
            val w = want.intAt(f)
            val g = frames[f].count
            if (w != g) {
                val edge = (f > 0 && want.intAt(f - 1) != w) || (f + 1 < want.size && want.intAt(f + 1) != w)
                if (abs(w - g) != 1 || !edge) fail("$name のフレーム ${f + 1} の粒の数: Unity は $w、こちらは $g（${frames.map { it.count }}）")
                boundary++
            }
            assertEquals(times.floatAt(f), frames[f].time, 2e-5f, "$name のフレーム ${f + 1} の再生の時刻")
        }
        assertTrue(boundary <= maxOf(3, want.size / 10), "$name で境目の違いが多すぎます（$boundary フレーム）")
    }

    @Test
    fun emitsAsManyParticlesAsUnity() {
        val dt = 1f / 60f
        assertCounts("pa01_rate", probe(rate = 10f), dt)
        // 0.1 秒の刻みは 0.025 秒ずつ 4 回に分けて進める（0.03 秒を超えないよう等分）
        assertCounts("pa02_rate_coarse", probe(rate = 7f), 0.1f)
        assertCounts("pa03_delay", probe(startDelay = 0.25f, rate = 10f), dt)
        assertCounts("pa04_bursts", probe(duration = 2f, bursts = listOf(ParticleBurst(0f, 2, 2), ParticleBurst(0.5f, 3, 3, cycles = 3, interval = 0.2f))), dt)
        assertCounts("pa05_once", probe(duration = 1f, loop = false, lifetime = 0.5f, rate = 10f), dt)
        assertCounts("pa09_max", probe(maxParticles = 5, rate = 100f), dt)
        assertCounts("pa15_speed", probe(simulationSpeed = 2f, rate = 10f), dt)
        assertCounts("pa18_loop_burst", probe(duration = 0.5f, lifetime = 0.3f, bursts = listOf(ParticleBurst(0f, 4, 4))), dt)
        assertCounts("pa22_loop_rate", probe(duration = 0.5f, rate = 7f), dt)
        assertCounts("pa22b_loop_rate_coarse", probe(duration = 0.5f, rate = 7f), 0.1f)
        // 輪の長さより後になる回（1.0 と 1.1）は出さない
        assertCounts("pa23_burst_loop_cycles", probe(duration = 1f, bursts = listOf(ParticleBurst(0.8f, 2, 2, cycles = 4, interval = 0.1f))), dt)
        // 開始の遅れは最初の 1 回だけ
        assertCounts("pe02_delay_loops", probe(duration = 0.3f, startDelay = 0.2f, lifetime = 0.1f, bursts = listOf(ParticleBurst(0f, 1, 1))), dt)
    }

    @Test
    fun keepsTheEmissionClockWhileTheEmissionIsOff() {
        // 出すのを止めているあいだは出している時間が進まず、再開すると止めたところから続ける
        var on = true
        assertCounts("pa16_emission_toggle", probe(rate = 10f), 1f / 60f) { f, _, _ ->
            if (f == 31) on = false
            if (f == 61) on = true
            on
        }
        on = true
        assertCounts("pa21_emission_toggle_coarse", probe(rate = 7f), 0.1f) { f, _, _ ->
            if (f == 6) on = false
            if (f == 14) on = true
            on
        }
    }

    /** 粒 1 つずつの値の記録（位置・速度・残りの一生・一生・大きさ・色（0～255）・開始の大きさ） */
    private fun states(name: String): List<Triple<Int, Int, List<FloatArray>>> = data.obj("states").array(name).items.mapIndexed { i, v ->
        val fr = v.asArray("$name[$i]")
        val ps = fr.items[2].asArray("$name[$i][2]").items.mapIndexed { k, p -> p.asArray("$name[$i][2][$k]").floats() }
        Triple(fr.intAt(0), fr.intAt(1), ps)
    }

    /** 粒の残りの一生（Unity の記録の 6 番目）が一致する粒を探す（粒の順番は Unity と違うことがある） */
    private fun match(want: FloatArray, got: List<Pair<Particle, Float>>, tolerance: Float): Pair<Particle, Float> =
        got.minByOrNull { abs(it.second - want[6]) }?.takeIf { abs(it.second - want[6]) <= tolerance } ?: fail("残りの一生が ${want[6]} の粒がありません（${got.map { it.second }}）")

    @Test
    fun movesTheParticlesLikeUnity() {
        // 速度 += 重力 × 刻み、位置 += 速度 × 刻み（0.1 秒の刻みも 0.025 秒ずつに分ける）
        for ((name, dt) in listOf("pa06_motion" to 1f / 60f, "pa06b_motion_coarse" to 0.1f)) {
            val rec = states(name)
            val frames = run(probe(speed = 3f, gravity = 0.5f, lifetime = 1.5f, bursts = listOf(ParticleBurst(0f, 1, 1))), dt, rec.size)
            for ((f, n, ps) in rec) {
                val fr = frames[f - 1]
                if (n == 0) {
                    // 一生の終わりの境目（残りの一生が -1e-6 ほどで消えたフレーム）は 1 フレームの違いを許す
                    assertTrue(fr.count == 0 || fr.remaining.single() < 1e-5f, "$name のフレーム $f では粒が消えています")
                    continue
                }
                val p = ps.single()
                val q = fr.particles.single()
                assertEquals(p[0], q.x, 1e-4f, "$name のフレーム $f の x")
                assertEquals(p[1], q.y, 1e-4f, "$name のフレーム $f の y")
                assertEquals(p[2], q.z, 1e-4f, "$name のフレーム $f の z")
                assertEquals(p[6], fr.remaining.single(), 1e-4f, "$name のフレーム $f の残りの一生")
            }
        }
    }

    @Test
    fun agesTheNewParticlesFromTheirBirthInsideTheStep() {
        // バーストの時刻がフレームの途中なら、粒の年はそこからフレームの終わりまで。重力もその年の分だけ 1 回で進める
        checkBirths("pb18b_burst_inside_frame", probe(speed = 1f, gravity = 1f, bursts = listOf(ParticleBurst(0.013f, 1, 1))), 1f / 60f, 2e-5f)
        checkBirths("pb18c_burst_inside_frame_coarse", probe(speed = 1f, gravity = 1f, bursts = listOf(ParticleBurst(0.13f, 1, 1))), 0.1f, 2e-5f)
        // 1 秒あたりの数で出す粒も、出している時間の中で生まれた時刻から数える
        checkBirths("pb19_rate_birth", probe(speed = 1f, gravity = 1f, rate = 7f), 1f / 60f, 2e-5f)
        checkBirths("pb19b_rate_birth_coarse", probe(speed = 1f, gravity = 1f, rate = 7f), 0.1f, 2e-5f)
        // 輪の切れ目をまたいでも途切れない
        checkBirths("pb19c_loop_rate_birth", probe(duration = 0.47f, speed = 1f, rate = 7f), 1f / 60f, 2e-5f)
        // 輪の切れ目のあとのバーストは、切れ目のあとの時間の割合を刻みの長さに掛けた年（0 のバーストは刻みの長さ）
        checkBirths("pb18_loop_burst_ages", probe(duration = 0.47f, lifetime = 0.3f, speed = 1f, bursts = listOf(ParticleBurst(0f, 1, 1))), 1f / 60f, 2e-5f)
        checkBirths("pe01_burst_after_wrap", probe(duration = 0.47f, lifetime = 0.3f, speed = 1f, bursts = listOf(ParticleBurst(0.005f, 1, 1))), 1f / 60f, 2e-5f)
        // 切れ目の前のバーストは同じ割合の決め方で近い年になる（Unity は 0.0102、こちらは 0.0100）
        checkBirths("pe06_burst_before_wrap", probe(duration = 0.47f, lifetime = 0.3f, speed = 1f, bursts = listOf(ParticleBurst(0.468f, 1, 1))), 1f / 60f, 3e-4f)
    }

    private fun checkBirths(name: String, def: ParticleSystemDef, dt: Float, tolerance: Float) {
        val rec = states(name)
        val frames = run(def, dt, rec.size)
        for ((f, n, ps) in rec) {
            val fr = frames[f - 1]
            // 一生の終わりの境目（残りの一生がほぼ 0）の粒は、片方にだけあってもよい。記録は先頭の何個かだけ
            val pairs = fr.particles.zip(fr.remaining)
            if (n != fr.count) assertTrue(abs(n - fr.count) == 1 && fr.remaining.any { it < 1e-4f } || ps.any { it[6] < 1e-4f }, "$name のフレーム $f の粒の数（Unity は $n、こちらは ${fr.count}）")
            for (p in ps.filter { it[6] > 1e-4f }) {
                val (q, rem) = match(p, pairs, tolerance)
                assertEquals(p[6], rem, tolerance, "$name のフレーム $f の残りの一生")
                assertEquals(p[1], q.y, tolerance, "$name のフレーム $f の y")
                assertEquals(p[2], q.z, tolerance, "$name のフレーム $f の z")
            }
        }
    }

    @Test
    fun changesTheSizeAndColorOverTheLifetimeLikeUnity() {
        val one = listOf(ParticleBurst(0f, 1, 1))
        // 曲線の傾きは Linear（前後のキーへの傾き）。倍率は曲線の値に掛け込む
        val linear = floatArrayOf(0f, 0.5f, 0f, 1f, 0.5f, 1f, 1f, -2f, 1f, 0f, -2f, 0f)
        checkLooks("pa07_size", probe(size = 2f, lifetime = 1f, bursts = one, sizeOverLifetime = linear))
        val smooth = floatArrayOf(0f, 0f, 0f, 2f * 1.5f, 1f, 1f * 1.5f, 0f, 0f)
        checkLooks("pa07b_size_smooth", probe(size = 2f, lifetime = 1f, bursts = one, sizeOverLifetime = smooth))
        // Unity のグラデーションのキーの時刻は 16 ビット（65535 分の 1）で持つ。書き出しで読む時刻もこの値になる
        fun key(t: Float) = (t * 65535f).roundToInt() / 65535f
        val blend = ParticleGradient(ParticleGradientMode.BLEND, floatArrayOf(0f, 1f, 0f, 0f, key(0.4f), 0f, 1f, 0f, 1f, 0f, 0f, 1f), floatArrayOf(key(0.2f), 1f, 1f, 0f))
        checkLooks("pa08_color", probe(lifetime = 1f, bursts = one, color = Rgba(1f, 0.5f, 0.25f, 0.8f), colorOverLifetime = blend))
        val fixed = ParticleGradient(ParticleGradientMode.FIXED, floatArrayOf(key(0.3f), 1f, 0f, 0f, key(0.7f), 0f, 0f, 1f), floatArrayOf(0f, 1f, key(0.5f), 0.5f))
        checkLooks("pa08b_color_fixed", probe(lifetime = 1f, bursts = one, colorOverLifetime = fixed))
    }

    private fun checkLooks(name: String, def: ParticleSystemDef) {
        val rec = states(name)
        val frames = run(def, 1f / 60f, rec.size)
        for ((f, n, ps) in rec) {
            if (n == 0) continue
            val p = ps.single()
            val q = frames[f - 1].particles.single()
            // 大きさは板の幅
            assertEquals(p[8], q.halfWidth * 2f, 1e-4f, "$name のフレーム $f の大きさ")
            // 色は Unity の Color32（0～255）
            assertEquals(p[9], (q.r * 255f).roundToInt().toFloat(), 1f, "$name のフレーム $f の赤")
            assertEquals(p[10], (q.g * 255f).roundToInt().toFloat(), 1f, "$name のフレーム $f の緑")
            assertEquals(p[11], (q.b * 255f).roundToInt().toFloat(), 1f, "$name のフレーム $f の青")
            assertEquals(p[12], (q.a * 255f).roundToInt().toFloat(), 1f, "$name のフレーム $f の透明度")
        }
    }

    @Test
    fun keepsWorldParticlesWhereTheyWereBorn() {
        // 31 フレーム目に物体を (10, 0, 0) へ動かし、Y 軸のまわりに 90 度回す。世界の空間の粒はそのまま、物体の空間の粒は付いていく
        for ((name, space) in listOf("pa10_world" to ParticleSpace.WORLD, "pa10b_local" to ParticleSpace.LOCAL)) {
            val rec = states(name)
            val turn = Quat(0f, sin(PI.toFloat() / 4f), 0f, cos(PI.toFloat() / 4f))
            val frames = run(probe(speed = 1f, space = space, bursts = listOf(ParticleBurst(0f, 1, 1))), 1f / 60f, rec.size) { f, _, e ->
                if (f == 31) {
                    e.x = 10f
                    e.rotation = turn
                }
                true
            }
            for ((f, _, ps) in rec) {
                val p = ps.single()
                val q = frames[f - 1].particles.single()
                // Unity の記録は計算の空間（物体の空間なら物体から見た位置）
                val want = if (space == ParticleSpace.WORLD || f < 31) Vec3(p[0], p[1], p[2]) else turn.rotate(Vec3(p[0], p[1], p[2])) + Vec3(10f, 0f, 0f)
                assertEquals(want.x, q.x, 1e-4f, "$name のフレーム $f の x")
                assertEquals(want.z, q.z, 1e-4f, "$name のフレーム $f の z")
            }
        }
    }

    @Test
    fun scalesLikeTheScalingMode() {
        // 親の拡縮 2、自分の拡縮 3。形は大きさ 0 の箱を (0, 1, 0) に置いたもの。速さ 1、重力 1
        for (mode in ParticleScaling.entries) {
            for (space in ParticleSpace.entries) {
                val name = "pa11_scale_${mode.name.lowercase()}_${space.name.lowercase()}"
                val rec = states(name)
                val e = ParticleEmitter().apply {
                    lossyX = 6f; lossyY = 6f; lossyZ = 6f
                    localX = 3f; localY = 3f; localZ = 3f
                }
                val box = ParticleShape(ParticleShapeType.BOX, position = Vec3(0f, 1f, 0f), scale = Vec3.ZERO)
                val frames = run(probe(speed = 1f, gravity = 1f, scaling = mode, space = space, shape = box, bursts = listOf(ParticleBurst(0f, 1, 1))), 1f / 60f, rec.size, e)
                // 物体の空間の記録は物体から見た位置なので、拡縮の効き方の拡縮を掛けて W にする
                val k = if (space == ParticleSpace.WORLD) 1f else when (mode) {
                    ParticleScaling.HIERARCHY -> 6f
                    ParticleScaling.LOCAL -> 3f
                    ParticleScaling.SHAPE -> 1f
                }
                for ((f, _, ps) in rec) {
                    val p = ps.single()
                    val q = frames[f - 1].particles.single()
                    assertEquals(p[1] * k, q.y, 2e-4f * k, "$name のフレーム $f の y")
                    assertEquals(p[2] * k, q.z, 2e-4f * k, "$name のフレーム $f の z")
                }
            }
        }
    }

    @Test
    fun drawsTheBoardsAsLargeAsUnity() {
        // 大きさ 1 の粒を、親の拡縮 2 × 自分の拡縮で描いた板（BakeMesh）の半分の幅と高さ
        fun drawn(mode: ParticleScaling, own: Vec3): Particle {
            val e = ParticleEmitter().apply {
                lossyX = 2f * own.x; lossyY = 2f * own.y; lossyZ = 2f * own.z
                localX = own.x; localY = own.y; localZ = own.z
            }
            return run(probe(scaling = mode, bursts = listOf(ParticleBurst(0f, 1, 1))), 0.1f, 1, e).single().particles.single()
        }
        val drawnData = data.obj("drawn")
        for (mode in ParticleScaling.entries) {
            for (space in ParticleSpace.entries) {
                val corner = drawnData.array("pc26_drawn_${mode.name.lowercase()}_${space.name.lowercase()}").items[1].asArray("corner").floats()
                val q = drawn(mode, Vec3(3f, 3f, 3f))
                assertEquals(corner[0], q.halfWidth, 1e-5f, "$mode の幅")
                assertEquals(corner[1], q.halfHeight, 1e-5f, "$mode の高さ")
            }
        }
        val nonUniform = drawnData.array("pc27_drawn_nonuniform").items[1].asArray("corner").floats()
        drawn(ParticleScaling.HIERARCHY, Vec3(1f, 2f, 3f)).let {
            assertEquals(nonUniform[0], it.halfWidth, 1e-5f)
            assertEquals(nonUniform[1], it.halfHeight, 1e-5f)
        }
        val nonUniformLocal = drawnData.array("pc27b_drawn_nonuniform_local").items[1].asArray("corner").floats()
        drawn(ParticleScaling.LOCAL, Vec3(1f, 2f, 3f)).let {
            assertEquals(nonUniformLocal[0], it.halfWidth, 1e-5f)
            assertEquals(nonUniformLocal[1], it.halfHeight, 1e-5f)
        }
    }

    @Test
    fun spreadsWorldBirthsAlongTheWayTheEmitterMoved() {
        // 世界の空間で、1 フレーム（0.1 秒）に x へ 1 m 動く物体から 1 秒に 70 個出す。生まれた場所は前の位置から今の位置へ、生まれた時刻に合わせて並ぶ
        val rec = states("pe05_moving_emitter")
        val e = ParticleEmitter()
        val frames = run(probe(space = ParticleSpace.WORLD, rate = 70f), 0.1f, rec.size, e) { f, _, em ->
            em.x = f.toFloat()
            if (f == 1) em.forgetPrevious()
            true
        }
        for ((f, n, ps) in rec) {
            val fr = frames[f - 1]
            val want = ps.map { it[0] to it[6] }.sortedBy { it.second }
            val ours = fr.particles.map { it.x }.zip(fr.remaining).sortedBy { it.second }
            assertTrue(abs(n - fr.count) <= 1, "pe05 のフレーム $f の粒の数（Unity は $n、こちらは ${fr.count}）")
            for ((x, rem) in want) {
                val (qx, _) = ours.minByOrNull { abs(it.second - rem) }!!
                if (abs(ours.minOf { abs(it.second - rem) }) > 1e-4f) continue
                assertEquals(x, qx, 1e-3f, "pe05 のフレーム $f の残りの一生 $rem の粒の x")
            }
        }
    }

    /** 形の記録（位置と速度。速さ 1、出した直後 [time] 秒） */
    private fun shapeRecord(name: String): Pair<List<Vec3>, List<Vec3>> {
        val o = data.obj("shapes").obj(name)
        val t = o.float("time")
        val ps = o.array("p").items.mapIndexed { i, v -> v.asArray("$name[$i]").floats() }
        val pos = ps.map { Vec3(it[0] - it[3] * t, it[1] - it[4] * t, it[2] - it[5] * t) }
        val dir = ps.map { Vec3(it[3], it[4], it[5]).normalized() }
        return pos to dir
    }

    /** こちらの形から出した 2000 個の粒（位置と向き） */
    private fun ours(shape: ParticleShape, scaling: ParticleScaling = ParticleScaling.LOCAL, emitter: ParticleEmitter = ParticleEmitter()): Pair<List<Vec3>, List<Vec3>> {
        val def = probe(speed = 1f, maxParticles = 2000, shape = shape, scaling = scaling, bursts = listOf(ParticleBurst(0f, 2000, 2000)))
        val sim = ParticleSimulator(def, Random(7))
        sim.restart()
        sim.step(1e-6f, emitter, true)
        val pos = ArrayList<Vec3>()
        sim.forEach(emitter) { x, y, z, _, _, _, _, _, _ -> pos += Vec3(x, y, z) }
        return pos to sim.velocities().map { it.normalized() }
    }

    /** 2 つの並びの分布の違い（コルモゴロフ–スミルノフの統計量。どちらかの値ごとに、その値以下の割合の差のいちばん大きいもの） */
    private fun ks(a: List<Float>, b: List<Float>): Float {
        val x = a.sorted()
        val y = b.sorted()
        fun below(s: List<Float>, v: Float): Int {
            var lo = 0
            var hi = s.size
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (s[mid] <= v) lo = mid + 1 else hi = mid
            }
            return lo
        }
        return (x + y).maxOf { v -> abs(below(x, v).toFloat() / x.size - below(y, v).toFloat() / y.size) }
    }

    /** 120 個と 2000 個の比べで、0.001 の有意水準よりゆるい値 */
    private val ksLimit = 0.19f

    private fun checkShape(name: String, shape: ParticleShape, relation: (Vec3, Vec3) -> Float, scalar: (Vec3, Vec3) -> Float) {
        val (up, ud) = shapeRecord(name)
        val (op, od) = ours(shape)
        // Unity の記録は小数 4 桁に丸めてあるので、中心に近い粒の向きは少しずれる
        for (i in up.indices) assertTrue(relation(up[i], ud[i]) < 1e-2f, "$name: Unity の粒 $i が場所と向きの決まりに合いません（${relation(up[i], ud[i])}）")
        for (i in op.indices) assertTrue(relation(op[i], od[i]) < 1e-4f, "$name: こちらの粒 $i が場所と向きの決まりに合いません（${relation(op[i], od[i])}）")
        val d = ks(up.indices.map { scalar(up[it], ud[it]) }, op.indices.map { scalar(op[it], od[it]) })
        assertTrue(d < ksLimit, "$name: 散らばり方が違います（KS $d）")
    }

    private fun coneDirection(p: Vec3, radius: Float, angle: Float): Vec3 {
        val t = tan(angle * PI.toFloat() / 180f)
        return Vec3(p.x / radius * t, p.y / radius * t, 1f).normalized()
    }

    private fun diff(a: Vec3, b: Vec3) = (a - b).length()

    @Test
    fun spawnsFromTheShapesLikeUnity() {
        checkShape("pa12_cone", ParticleShape(ParticleShapeType.CONE, radius = 1f, angle = 30f), { p, d -> diff(coneDirection(p, 1f, 30f), d) + abs(p.z) }) { p, _ -> hypot(p.x, p.y) }
        checkShape("pe08_cone_thickness", ParticleShape(ParticleShapeType.CONE, radius = 1f, radiusThickness = 0.5f, angle = 30f), { p, d -> diff(coneDirection(p, 1f, 30f), d) }) { p, _ -> hypot(p.x, p.y) }
        checkShape("pa12c_cone_volume", ParticleShape(ParticleShapeType.CONE_VOLUME, radius = 1f, angle = 30f, length = 2f), { p, d ->
            // 底の点から向きにそって進んだ場所
            val base = p - d * (p.z / d.z)
            diff(coneDirection(base, 1f, 30f), d)
        }) { p, _ -> p.z }
        for ((name, shape) in listOf(
            "pa12d_sphere" to ParticleShape(ParticleShapeType.SPHERE, radius = 2f),
            "pe07_sphere_thickness" to ParticleShape(ParticleShapeType.SPHERE, radius = 2f, radiusThickness = 0.5f),
        )) checkShape(name, shape, { p, d -> diff(p.normalized(), d) }) { p, _ -> p.length() }
        // 厚み 0 は面の上だけ（半径はどれも同じなので、向きの散らばり方で比べる）
        checkShape("pa12i_sphere_shell", ParticleShape(ParticleShapeType.SPHERE, radius = 2f, radiusThickness = 0f), { p, d -> diff(p.normalized(), d) + abs(p.length() - 2f) }) { p, _ -> p.z / p.length() }
        for ((name, shape) in listOf(
            "pa12e_hemisphere" to ParticleShape(ParticleShapeType.HEMISPHERE, radius = 2f),
            "pe10_hemisphere_thickness" to ParticleShape(ParticleShapeType.HEMISPHERE, radius = 2f, radiusThickness = 0.5f),
        )) checkShape(name, shape, { p, d -> diff(p.normalized(), d) + maxOf(0f, -p.z) }) { p, _ -> p.length() }
        for ((name, shape) in listOf(
            "pa12g_circle" to ParticleShape(ParticleShapeType.CIRCLE, radius = 1.5f),
            "pe09_circle_thickness" to ParticleShape(ParticleShapeType.CIRCLE, radius = 1.5f, radiusThickness = 0.5f),
        )) checkShape(name, shape, { p, d -> diff(Vec3(p.x, p.y, 0f).normalized(), d) + abs(p.z) }) { p, _ -> hypot(p.x, p.y) }
        val box = ParticleShape(ParticleShapeType.BOX, scale = Vec3(1f, 2f, 3f))
        checkShape("pa12f_box", box, { p, d -> diff(Vec3(0f, 0f, 1f), d) + maxOf(0f, abs(p.x) - 0.5f) + maxOf(0f, abs(p.y) - 1f) + maxOf(0f, abs(p.z) - 1.5f) }) { p, _ -> p.y }
        val shell = ParticleShape(ParticleShapeType.BOX_SHELL, scale = Vec3(1f, 2f, 3f))
        // 面の上にあること（どれかの軸で端）
        checkShape("pa12j_box_shell", shell, { p, d -> diff(Vec3(0f, 0f, 1f), d) + minOf(abs(abs(p.x) - 0.5f), abs(abs(p.y) - 1f), abs(abs(p.z) - 1.5f)) }) { p, _ ->
            // どの軸の面か（面の広さによらず同じ割合で選ぶ）
            listOf(abs(abs(p.x) - 0.5f), abs(abs(p.y) - 1f), abs(abs(p.z) - 1.5f)).let { it.indexOf(it.min()).toFloat() }
        }
    }

    @Test
    fun movesTurnsAndScalesTheShape() {
        // 円錐を Z のまわりに 45 度回し、(2, 1, 0.5) に拡縮する。向きにも拡縮を掛けてから長さを 1 にする
        val turn = Quat(0f, 0f, sin(PI.toFloat() / 8f), cos(PI.toFloat() / 8f))
        val scale = Vec3(2f, 1f, 0.5f)
        val relation = { p: Vec3, d: Vec3 ->
            val local = turn.conjugate().rotate(p)
            val base = Vec3(local.x / scale.x, local.y / scale.y, 0f)
            val d0 = coneDirection(base, 1f, 30f)
            diff(turn.rotate(Vec3(d0.x * scale.x, d0.y * scale.y, d0.z * scale.z)).normalized(), d)
        }
        checkShape("pa12k_cone_scaled", ParticleShape(ParticleShapeType.CONE, radius = 1f, angle = 30f, rotation = turn, scale = scale), relation) { p, _ -> p.length() }
        // 半径の小さい円錐を (0, 1, 0) に置き、X のまわりに 90 度回して -Y へ向ける
        val (up, ud) = shapeRecord("pa12h_cone_moved")
        val down = Quat(sin(PI.toFloat() / 4f), 0f, 0f, cos(PI.toFloat() / 4f))
        val (op, od) = ours(ParticleShape(ParticleShapeType.CONE, radius = 0.0001f, angle = 0f, position = Vec3(0f, 1f, 0f), rotation = down, scale = Vec3(1f, 1f, 2f)))
        assertEquals(ud[0].y, od[0].y, 1e-5f)
        assertEquals(up[0].y, op[0].y, 1e-3f)
    }

    @Test
    fun scalesTheSpawnsLikeUnityWhenTheScaleIsNotEven() {
        // 親 (1, 2, 3)・自分 (1, 1, 2)。円錐を (0.5, 1, 0) に置き X のまわりに 45 度回す。
        // 拡縮の効き方が hierarchy と local なら、物体の空間の場所と向きは拡縮しない（世界では速度にも拡縮が掛かる）。shape なら、親を含めた拡縮を場所と向きに掛ける
        val turn = Quat(sin(PI.toFloat() / 8f), 0f, 0f, cos(PI.toFloat() / 8f))
        val shape = ParticleShape(ParticleShapeType.CONE, radius = 1f, angle = 30f, position = Vec3(0.5f, 1f, 0f), rotation = turn)
        val lossy = Vec3(1f, 2f, 6f)
        val local = Vec3(1f, 1f, 2f)
        for (mode in ParticleScaling.entries) {
            for (space in ParticleSpace.entries) {
                val name = "pe11_nonuniform_${mode.name.lowercase()}_${space.name.lowercase()}"
                val k = when (mode) {
                    ParticleScaling.HIERARCHY -> lossy
                    ParticleScaling.LOCAL -> local
                    ParticleScaling.SHAPE -> Vec3.ONE
                }
                val rec = states(name).single().third
                // W の位置と速度から、形の空間の点と向きを戻す
                fun shapePoint(w: Vec3, v: Vec3): Pair<Vec3, Vec3> {
                    var p = Vec3(w.x / k.x, w.y / k.y, w.z / k.z)
                    var d = Vec3(v.x / k.x, v.y / k.y, v.z / k.z)
                    if (mode == ParticleScaling.SHAPE) {
                        p = Vec3(p.x / lossy.x, p.y / lossy.y, p.z / lossy.z)
                        d = Vec3(d.x / lossy.x, d.y / lossy.y, d.z / lossy.z)
                    }
                    return turn.conjugate().rotate(p - shape.position) to turn.conjugate().rotate(d).normalized()
                }
                // Unity の記録は計算の空間（物体の空間なら物体から見た位置と速度）
                for (p in rec) {
                    val w = if (space == ParticleSpace.WORLD) Vec3(p[0], p[1], p[2]) else Vec3(p[0] * k.x, p[1] * k.y, p[2] * k.z)
                    val v = if (space == ParticleSpace.WORLD) Vec3(p[3], p[4], p[5]) else Vec3(p[3] * k.x, p[4] * k.y, p[5] * k.z)
                    val (p0, d0) = shapePoint(w, v)
                    assertTrue(abs(p0.z) < 1e-3f, "$name: Unity の粒が円錐の底にありません（${p0.z}）")
                    assertTrue(diff(coneDirection(p0, 1f, 30f), d0) < 3e-3f, "$name: Unity の粒の向きが決まりに合いません")
                }
                val e = ParticleEmitter().apply {
                    lossyX = lossy.x; lossyY = lossy.y; lossyZ = lossy.z
                    localX = local.x; localY = local.y; localZ = local.z
                }
                val def = probe(speed = 1f, scaling = mode, space = space, shape = shape, bursts = listOf(ParticleBurst(0f, 50, 50)))
                val sim = ParticleSimulator(def, Random(3))
                sim.restart()
                sim.step(1e-6f, e, true)
                val ws = ArrayList<Vec3>()
                sim.forEach(e) { x, y, z, _, _, _, _, _, _ -> ws += Vec3(x, y, z) }
                val vs = sim.velocities().map { v -> if (space == ParticleSpace.WORLD) v else Vec3(v.x * k.x, v.y * k.y, v.z * k.z) }
                for (i in ws.indices) {
                    val (p0, d0) = shapePoint(ws[i], vs[i])
                    assertTrue(abs(p0.z) < 1e-4f, "$name: こちらの粒が円錐の底にありません")
                    assertTrue(diff(coneDirection(p0, 1f, 30f), d0) < 1e-4f, "$name: こちらの粒の向きが決まりに合いません")
                }
            }
        }
    }

    @Test
    fun picksTheStartValuesLikeUnity() {
        // 一生・速さ・大きさは範囲の中で一様。色は 2 つの色を 1 つの乱数で混ぜる（赤 + 青 = 255、透明度 = 255 − 青 / 2）
        val rec = data.obj("shapes").obj("pa13_ranges").array("p").items.mapIndexed { i, v -> v.asArray("pa13[$i]").floats() }
        for (p in rec) {
            assertEquals(255f, p[5] + p[7], 1f)
            assertEquals(255f - p[7] / 2f, p[8], 1f)
        }
        val def = ParticleSystemDef(
            "ranges", 0, lifetime = FloatRange(0.5f, 1.5f), speed = FloatRange(1f, 2f), size = FloatRange(0.1f, 0.3f), colorMin = Rgba(1f, 0f, 0f, 1f), colorMax = Rgba(0f, 0f, 1f, 0.5f),
            rate = 0f, maxParticles = 2000, bursts = listOf(ParticleBurst(0f, 2000, 2000)),
        )
        val sim = ParticleSimulator(def, Random(11))
        sim.restart()
        val e = ParticleEmitter()
        sim.step(1e-4f, e, true)
        val looks = ArrayList<Particle>()
        sim.forEach(e) { x, y, z, hw, hh, r, g, b, a -> looks += Particle(x, y, z, hw, hh, r, g, b, a) }
        assertTrue(ks(rec.map { sqrt(it[0] * it[0] + it[1] * it[1] + it[2] * it[2]) }, sim.velocities().map { it.length() }) < ksLimit, "速さ")
        assertTrue(ks(rec.map { it[3] }, sim.lifetimes()) < ksLimit, "一生")
        assertTrue(ks(rec.map { it[4] }, looks.map { it.halfWidth * 2f }) < ksLimit, "大きさ")
        assertTrue(ks(rec.map { it[7] }, looks.map { it.b * 255f }) < ksLimit, "色")
        for (q in looks) {
            assertEquals(1f, q.r + q.b, 1e-5f)
            assertEquals(1f - q.b / 2f, q.a, 1e-5f)
        }
    }

    @Test
    fun drawsTheBurstCountsAndProbabilitiesLikeUnity() {
        // 数の範囲 5～10 は両端を含めて一様（Unity で 400 回）
        val counts = data.obj("random").array("pe03_count_range_many").items.map { (it as JsonNumber).float.toInt() }
        assertEquals(5, counts.min())
        assertEquals(10, counts.max())
        val ours = (1..400).map { seed ->
            ParticleSimulator(probe(bursts = listOf(ParticleBurst(0f, 5, 10))), Random(seed)).run {
                restart()
                step(1f / 60f, ParticleEmitter(), true)
                count
            }
        }
        for (n in 5..10) {
            val u = counts.count { it == n }
            val o = ours.count { it == n }
            assertTrue(abs(u - o) < 40, "数 $n の回数（Unity は $u、こちらは $o）")
        }
        // 確率 0.25 のバースト 2 つ（0 秒に 3 個、0.5 秒に 1 個）は、それぞれ別に決める
        val pairs = data.obj("random").array("pe04_probability_many").items.map { it.asArray("pe04").floats() }
        val first = pairs.count { it[0] == 3f }
        val second = pairs.count { it[1] - it[0] == 1f }
        assertTrue(first in 70..130 && second in 70..130, "Unity の確率（$first・$second）")
        var oursFirst = 0
        var oursSecond = 0
        for (seed in 1..400) {
            val sim = ParticleSimulator(probe(bursts = listOf(ParticleBurst(0f, 3, 3, probability = 0.25f), ParticleBurst(0.5f, 1, 1, probability = 0.25f))), Random(seed))
            sim.restart()
            val e = ParticleEmitter()
            sim.step(1f / 60f, e, true)
            val a = sim.count
            repeat(40) { sim.step(1f / 60f, e, true) }
            if (a == 3) oursFirst++
            if (sim.count - a == 1) oursSecond++
        }
        assertTrue(abs(first - oursFirst) < 40 && abs(second - oursSecond) < 40, "確率（Unity は $first・$second、こちらは $oursFirst・$oursSecond）")
    }
}
