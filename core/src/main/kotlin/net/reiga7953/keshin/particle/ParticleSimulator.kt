package net.reiga7953.keshin.particle

import net.reiga7953.keshin.gimmick.Curves
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.ParticleGradient
import net.reiga7953.keshin.model.ParticleGradientMode
import net.reiga7953.keshin.model.ParticleScaling
import net.reiga7953.keshin.model.ParticleShapeType
import net.reiga7953.keshin.model.ParticleSpace
import net.reiga7953.keshin.model.ParticleSystemDef
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.random.Random

/**
 * パーティクルを出す物体の、このフレームの置き方（粒を動かす空間 W の中）。
 * W は世界を、アバターの置き方の倍率で割ったもの（アバターの大きさに合わせて粒の大きさ・速さ・重力も変える）。
 * [previousX]・[previousY]・[previousZ] は前のフレームの位置（世界の空間の粒が生まれる場所を、フレームの中で前の位置から今の位置へまっすぐ動かす）
 */
class ParticleEmitter {
    var x = 0f
    var y = 0f
    var z = 0f
    var previousX = 0f
    var previousY = 0f
    var previousZ = 0f
    var rotation: Quat = Quat.IDENTITY

    /** 親を含めた拡縮（lossyScale） */
    var lossyX = 1f
    var lossyY = 1f
    var lossyZ = 1f

    /** 物体だけの拡縮（localScale） */
    var localX = 1f
    var localY = 1f
    var localZ = 1f

    /** 前の位置を今の位置にする（再生を始めたときや、フレームの初め） */
    fun forgetPrevious() {
        previousX = x
        previousY = y
        previousZ = z
    }

    /** W の基準を移したときに、同じ場所を指すよう動かす */
    fun shift(dx: Float, dy: Float, dz: Float) {
        x += dx; y += dy; z += dz
        previousX += dx; previousY += dy; previousZ += dz
    }
}

/** 描く粒 1 つ。位置は W の中、[halfWidth]・[halfHeight] はカメラに向けた板の半分の幅と高さ（W の長さ）、色はガンマ空間の 0～1 */
fun interface ParticleVisitor {
    fun particle(x: Float, y: Float, z: Float, halfWidth: Float, halfHeight: Float, r: Float, g: Float, b: Float, a: Float)
}

/**
 * パーティクル 1 つ（Unity の ParticleSystem）の粒を動かす。Unity 2022.3 で確かめた動き（tools/unity-probe の pa・pb・pc・pd・pe）をなぞる:
 *
 * - 1 回に進める時間は、再生の速さを掛けたうえで 0.03 秒（Unity の maximumParticleDeltaTime）を超えないよう等分して進める
 * - 開始の遅れ（startDelay）のあいだは再生の時刻が 0 のまま。遅れは輪ごとではなく始めの 1 回だけ
 * - 1 秒あたりの数（rate）で出す粒は、出している時間（出すのを止めているあいだは進まず、輪の切れ目でも途切れない）が k / rate を越えたときに出す（k = 1, 2, …）。
 *   生まれた粒の年は、出している時間の中で生まれた時刻からの時間
 * - バーストは輪の中の時刻で出す。輪の長さより後の回は出さない。数は最小から最大までの整数から一様に選び、1 回ごとに確率で出すかを決める。
 *   年は、その刻みの中のバーストの時刻から刻みの終わりまでの割合を、刻みの長さに掛けたもの（輪の切れ目をまたぐ刻みでは、切れ目の前と後で別に割合を出す）
 * - 動きは刻みごとに 速度 += 重力 × 刻み、位置 += 速度 × 刻み。生まれた粒は年の分だけ同じように 1 回進める。
 *   年を刻みごとに足していき（Unity の残りの一生は 一生 − 年 の丸めと同じになる）、一生 − 年 が 0 以下になると消える
 * - 世界の空間の粒が生まれる場所は、フレームの中の生まれた時刻に合わせて、前のフレームの物体の位置から今の位置へまっすぐ動かす
 * - 同時にある粒の数が上限に届いていると、新しい粒は出さない
 */
class ParticleSimulator(val def: ParticleSystemDef, private val random: Random) {
    /** 同時にある粒の数の上限（[ParticleSystemDef.maxParticles] と、アバター全体の上限の小さいほう） */
    var maxAlive: Int = def.maxParticles

    /** 再生しているか。隠れているあいだと、1 回きりのものが出し終わって粒が無くなったあとは偽 */
    var playing = false
        private set

    /** 輪の中の再生の時刻（秒） */
    var time = 0f
        private set

    private var delayLeft = 0f

    /** 出している時間（Unity と同じく 32 ビットの実数で足していく。ちょうど境目の時刻の粒を出すフレームが Unity と同じになる） */
    private var emitClock = 0f

    /** 1 回きりのものが輪の長さまで来た */
    private var finished = false

    private var capacity = 0
    var count = 0
        private set

    // 粒ごとの値。位置と速度は、物体の空間で動かすものは物体の空間（拡縮の効き方の拡縮を含む）、世界の空間で動かすものは W
    private var px = FloatArray(0)
    private var py = FloatArray(0)
    private var pz = FloatArray(0)
    private var vx = FloatArray(0)
    private var vy = FloatArray(0)
    private var vz = FloatArray(0)
    private var age = FloatArray(0)
    private var lifetime = FloatArray(0)
    private var startSize = FloatArray(0)
    private var cr = FloatArray(0)
    private var cg = FloatArray(0)
    private var cb = FloatArray(0)
    private var ca = FloatArray(0)

    private val world = def.space == ParticleSpace.WORLD
    private val gravity = -GRAVITY * def.gravity

    /** 始めから再生し直す（物体が表示されたとき） */
    fun restart() {
        count = 0
        playing = true
        time = 0f
        delayLeft = def.startDelay
        emitClock = 0f
        finished = false
    }

    /** 粒をすべて消して止める（物体が隠れたとき） */
    fun stop() {
        count = 0
        playing = false
    }

    /** W の基準を移したときに、世界の空間で動かす粒を同じ場所を指すよう動かす */
    fun shift(dx: Float, dy: Float, dz: Float) {
        if (!world) return
        for (i in 0 until count) {
            px[i] += dx
            py[i] += dy
            pz[i] += dz
        }
    }

    /** [dt] 秒進める。[emitting] は Emission モジュールが有効か（偽でも出ている粒は動く） */
    fun step(dt: Float, emitter: ParticleEmitter, emitting: Boolean) {
        if (!playing || !(dt > 0f)) return
        val scaled = dt * def.simulationSpeed
        val n = max(1, ceil(scaled / MAX_STEP).toInt())
        val sub = scaled / n
        // 重力（物体の空間で動かすものは、物体の回転と拡縮を戻した向き）
        var gx = 0f
        var gy = gravity
        var gz = 0f
        if (!world && gravity != 0f) {
            val (lx, ly, lz) = emitter.rotation.conjugate().rotate(Vec3(0f, gravity, 0f))
            val k = frameScale(emitter)
            gx = if (k[0] != 0f) lx / k[0] else 0f
            gy = if (k[1] != 0f) ly / k[1] else 0f
            gz = if (k[2] != 0f) lz / k[2] else 0f
        }
        for (i in 0 until n) substep(sub, i, n, gx, gy, gz, emitter, emitting)
        if (finished && count == 0) playing = false
    }

    private fun substep(sub: Float, index: Int, steps: Int, gx: Float, gy: Float, gz: Float, emitter: ParticleEmitter, emitting: Boolean) {
        // 出ている粒を動かす
        var i = 0
        while (i < count) {
            val a = age[i] + sub
            if (lifetime[i] - a <= 0f) {
                removeAt(i)
                continue
            }
            age[i] = a
            vx[i] += gx * sub
            vy[i] += gy * sub
            vz[i] += gz * sub
            px[i] += vx[i] * sub
            py[i] += vy[i] * sub
            pz[i] += vz[i] * sub
            i++
        }
        if (finished) return
        var seg = sub
        if (delayLeft > 0f) {
            delayLeft -= sub
            if (delayLeft >= 0f) return
            seg = -delayLeft
            delayLeft = 0f
        }
        val t0 = time
        val duration = def.duration
        // 輪の長さまでで止まる 1 回きりのものは、出す時間も輪の長さまで
        val emitSeg = if (def.loop) seg else min(seg, duration - t0)
        if (emitting && def.rate > 0f) emitRate(emitSeg, seg - emitSeg, index, steps, sub, gx, gy, gz, emitter)
        var t1 = t0 + seg
        if (t1 < duration) {
            if (emitting) bursts(t0, t1, sub, index, steps, gx, gy, gz, emitter)
            time = t1
            return
        }
        // 輪の切れ目
        if (emitting) bursts(t0, duration, sub, index, steps, gx, gy, gz, emitter)
        if (!def.loop) {
            time = duration
            finished = true
            return
        }
        t1 -= duration
        while (t1 >= duration) t1 -= duration
        if (emitting && t1 > 0f) bursts(0f, t1, sub, index, steps, gx, gy, gz, emitter)
        time = t1
    }

    /** 1 秒あたりの数で出す。[after] は出す時間の後に、刻みの中で残っている時間（1 回きりのものが輪の長さに届いたとき） */
    private fun emitRate(seg: Float, after: Float, index: Int, steps: Int, sub: Float, gx: Float, gy: Float, gz: Float, emitter: ParticleEmitter) {
        if (!(seg > 0f)) return
        val rate = def.rate
        val e0 = emitClock
        val e1 = e0 + seg
        emitClock = e1
        // k / rate < e の k（1, 2, …）の数
        val before = emitted(e0 * rate)
        val now = emitted(e1 * rate)
        for (k in before + 1..now) {
            val age = (e1 - k / rate).coerceIn(0f, seg) + after
            emit(age, index, steps, sub, gx, gy, gz, emitter)
        }
    }

    private fun emitted(x: Float): Long = if (x <= 0f) 0L else ceil(x.toDouble()).toLong() - 1

    /** 輪の中の [a] から [b] まで（[a] を含み [b] を含まない）にあるバーストを出す */
    private fun bursts(a: Float, b: Float, sub: Float, index: Int, steps: Int, gx: Float, gy: Float, gz: Float, emitter: ParticleEmitter) {
        if (!(b > a)) return
        for (burst in def.bursts) {
            for (c in 0 until burst.cycles) {
                val t = burst.time + c * burst.interval
                if (t >= def.duration || t >= b) break
                if (t < a) continue
                if (burst.probability < 1f && !(random.nextFloat() < burst.probability)) continue
                val n = if (burst.maxCount > burst.minCount) burst.minCount + random.nextInt(burst.maxCount - burst.minCount + 1) else burst.minCount
                val age = sub * (b - t) / (b - a)
                for (k in 0 until n) emit(age, index, steps, sub, gx, gy, gz, emitter)
            }
        }
    }

    /** 粒を 1 つ出す。[age] はこの刻みの終わりでの年。[index] 番目（[steps] 個のうち）の刻みの中で生まれた */
    private fun emit(age: Float, index: Int, steps: Int, sub: Float, gx: Float, gy: Float, gz: Float, emitter: ParticleEmitter) {
        if (count >= maxAlive) return
        val life = def.lifetime.pick(random.nextFloat())
        if (life - age <= 0f) return
        ensureCapacity(count + 1)
        val i = count++
        lifetime[i] = life
        this.age[i] = age
        startSize[i] = def.size.pick(random.nextFloat())
        val u = random.nextFloat()
        val c0 = def.colorMin
        val c1 = def.colorMax
        cr[i] = c0.r + (c1.r - c0.r) * u
        cg[i] = c0.g + (c1.g - c0.g) * u
        cb[i] = c0.b + (c1.b - c0.b) * u
        ca[i] = c0.a + (c1.a - c0.a) * u
        val speed = def.speed.pick(random.nextFloat())
        shapePoint()
        var x = sx
        var y = sy
        var z = sz
        var dx = dirX
        var dy = dirY
        var dz = dirZ
        if (def.scaling == ParticleScaling.SHAPE) {
            // 親を含めた拡縮は、生まれる場所と向きにだけ効く
            x *= emitter.lossyX
            y *= emitter.lossyY
            z *= emitter.lossyZ
            dx *= emitter.lossyX
            dy *= emitter.lossyY
            dz *= emitter.lossyZ
            val len = sqrt(dx * dx + dy * dy + dz * dz)
            if (len > 0f) {
                dx /= len
                dy /= len
                dz /= len
            }
        }
        var wx = dx * speed
        var wy = dy * speed
        var wz = dz * speed
        if (world) {
            // 物体の空間（拡縮の効き方の拡縮を含む）から W へ。場所はフレームの中で生まれた時刻に合わせて前の位置から動かす
            val k = frameScale(emitter)
            val q = emitter.rotation
            // フレームの始めから生まれた時刻までの割合
            val f = (((index + 1) * sub - age) / (steps * sub)).coerceIn(0f, 1f)
            rotate(q, x * k[0], y * k[1], z * k[2])
            x = emitter.previousX + (emitter.x - emitter.previousX) * f + rx
            y = emitter.previousY + (emitter.y - emitter.previousY) * f + ry
            z = emitter.previousZ + (emitter.z - emitter.previousZ) * f + rz
            rotate(q, wx * k[0], wy * k[1], wz * k[2])
            wx = rx
            wy = ry
            wz = rz
        }
        // 生まれてからこの刻みの終わりまでを 1 回で進める
        wx += gx * age
        wy += gy * age
        wz += gz * age
        px[i] = x + wx * age
        py[i] = y + wy * age
        pz[i] = z + wz * age
        vx[i] = wx
        vy[i] = wy
        vz[i] = wz
    }

    // 形の点（[shapePoint] が書く）。形の位置・回転・拡縮を入れたあとの、物体の空間の場所と向き（長さ 1）
    private var sx = 0f
    private var sy = 0f
    private var sz = 0f
    private var dirX = 0f
    private var dirY = 0f
    private var dirZ = 1f

    private fun shapePoint() {
        val shape = def.shape
        if (shape == null) {
            sx = 0f; sy = 0f; sz = 0f
            dirX = 0f; dirY = 0f; dirZ = 1f
            return
        }
        var x: Float
        var y: Float
        var z: Float
        var dx: Float
        var dy: Float
        var dz: Float
        val radius = shape.radius
        val thickness = shape.radiusThickness
        when (shape.type) {
            ParticleShapeType.CONE, ParticleShapeType.CONE_VOLUME -> {
                // 底の円の点（面積で一様。厚みは面積の割合）。向きは、円錐の頂点から底の点を通る線と同じ
                val r = sqrt((1f - thickness) + thickness * random.nextFloat())
                val phi = random.nextFloat() * TWO_PI
                val ux = r * cos(phi)
                val uy = r * sin(phi)
                val t = tan(shape.angle * DEG)
                x = ux * radius
                y = uy * radius
                z = 0f
                dx = ux * t
                dy = uy * t
                dz = 1f
                val len = sqrt(dx * dx + dy * dy + 1f)
                dx /= len
                dy /= len
                dz /= len
                if (shape.type == ParticleShapeType.CONE_VOLUME) {
                    val along = shape.length * random.nextFloat()
                    x += dx * along
                    y += dy * along
                    z += dz * along
                }
            }
            ParticleShapeType.SPHERE, ParticleShapeType.HEMISPHERE -> {
                // 体積で一様。内側の半径は 半径 × (1 − 厚み)
                unitVector()
                if (shape.type == ParticleShapeType.HEMISPHERE && uz < 0f) uz = -uz
                val inner = 1f - thickness
                val inner3 = inner * inner * inner
                val r = radius * Math.cbrt((inner3 + (1f - inner3) * random.nextFloat()).toDouble()).toFloat()
                x = ux * r
                y = uy * r
                z = uz * r
                dx = ux
                dy = uy
                dz = uz
            }
            ParticleShapeType.CIRCLE -> {
                // 面積で一様。内側の半径は 半径 × (1 − 厚み)
                val inner = 1f - thickness
                val r = radius * sqrt(inner * inner + (1f - inner * inner) * random.nextFloat())
                val phi = random.nextFloat() * TWO_PI
                dx = cos(phi)
                dy = sin(phi)
                dz = 0f
                x = dx * r
                y = dy * r
                z = 0f
            }
            ParticleShapeType.BOX -> {
                x = random.nextFloat() - 0.5f
                y = random.nextFloat() - 0.5f
                z = random.nextFloat() - 0.5f
                dx = 0f; dy = 0f; dz = 1f
            }
            ParticleShapeType.BOX_SHELL -> {
                // 6 つの面のどれかを同じ割合で選び（面の広さによらない。Unity で確かめた）、その面の上で一様
                val face = random.nextInt(6)
                val a = random.nextFloat() - 0.5f
                val b = random.nextFloat() - 0.5f
                val side = if (face % 2 == 0) 0.5f else -0.5f
                when (face / 2) {
                    0 -> { x = side; y = a; z = b }
                    1 -> { x = a; y = side; z = b }
                    else -> { x = a; y = b; z = side }
                }
                dx = 0f; dy = 0f; dz = 1f
            }
        }
        // 形の拡縮・回転・位置。向きにも拡縮を掛けてから長さを 1 にする
        val s = shape.scale
        rotate(shape.rotation, x * s.x, y * s.y, z * s.z)
        sx = rx + shape.position.x
        sy = ry + shape.position.y
        sz = rz + shape.position.z
        rotate(shape.rotation, dx * s.x, dy * s.y, dz * s.z)
        val len = sqrt(rx * rx + ry * ry + rz * rz)
        if (len > 0f) {
            dirX = rx / len
            dirY = ry / len
            dirZ = rz / len
        } else {
            dirX = 0f
            dirY = 0f
            dirZ = 1f
        }
    }

    private var ux = 0f
    private var uy = 0f
    private var uz = 1f

    /** 球の面の上で一様な向き */
    private fun unitVector() {
        val z = random.nextFloat() * 2f - 1f
        val phi = random.nextFloat() * TWO_PI
        val r = sqrt(max(0f, 1f - z * z))
        ux = r * cos(phi)
        uy = r * sin(phi)
        uz = z
    }

    /** 物体の空間の拡縮（拡縮の効き方による） */
    private fun frameScale(e: ParticleEmitter): FloatArray = when (def.scaling) {
        ParticleScaling.HIERARCHY -> scaleBuf.also { it[0] = e.lossyX; it[1] = e.lossyY; it[2] = e.lossyZ }
        ParticleScaling.LOCAL -> scaleBuf.also { it[0] = e.localX; it[1] = e.localY; it[2] = e.localZ }
        ParticleScaling.SHAPE -> scaleBuf.also { it[0] = 1f; it[1] = 1f; it[2] = 1f }
    }

    private val scaleBuf = FloatArray(3)

    /**
     * 粒を W の位置・板の大きさ・色にして渡す（色は開始の色 × 一生のあいだの色。描く側が [ParticleSystemDef.tint] と画像を掛ける）。
     * 板の大きさは 大きさ × 大きさの曲線 × 拡縮の効き方の拡縮の x と y（Unity で BakeMesh して確かめた）
     */
    fun forEach(emitter: ParticleEmitter, visit: ParticleVisitor) {
        if (count == 0) return
        val k = frameScale(emitter)
        val kx = k[0]
        val ky = k[1]
        val kz = k[2]
        val q = emitter.rotation
        val curve = def.sizeOverLifetime
        val gradient = def.colorOverLifetime
        for (i in 0 until count) {
            val t = age[i] / lifetime[i]
            val size = startSize[i] * (if (curve != null) Curves.evaluate(curve, t) else 1f)
            var x = px[i]
            var y = py[i]
            var z = pz[i]
            if (!world) {
                rotate(q, x * kx, y * ky, z * kz)
                x = emitter.x + rx
                y = emitter.y + ry
                z = emitter.z + rz
            }
            var r = cr[i]
            var g = cg[i]
            var b = cb[i]
            var a = ca[i]
            if (gradient != null) {
                gradientColor(gradient, t)
                r *= gradientOut[0]
                g *= gradientOut[1]
                b *= gradientOut[2]
                a *= gradientOut[3]
            }
            visit.particle(x, y, z, 0.5f * size * kx, 0.5f * size * ky, r, g, b, a)
        }
    }

    private val gradientOut = FloatArray(4)

    /** 粒ごとの残りの一生（確かめるとき用） */
    internal fun remainingLifetimes(): List<Float> = List(count) { lifetime[it] - age[it] }

    /** 粒ごとの一生 */
    internal fun lifetimes(): List<Float> = List(count) { lifetime[it] }

    /** 粒ごとの速度（計算の空間。物体の空間で動かすものは物体の空間） */
    internal fun velocities(): List<Vec3> = List(count) { Vec3(vx[it], vy[it], vz[it]) }

    // [rotate] が書く
    private var rx = 0f
    private var ry = 0f
    private var rz = 0f

    /** (x, y, z) を [q] で回して [rx]・[ry]・[rz] に書く（粒ごとに物を作らないため） */
    private fun rotate(q: Quat, x: Float, y: Float, z: Float) {
        val tx = 2f * (q.y * z - q.z * y)
        val ty = 2f * (q.z * x - q.x * z)
        val tz = 2f * (q.x * y - q.y * x)
        rx = x + q.w * tx + (q.y * tz - q.z * ty)
        ry = y + q.w * ty + (q.z * tx - q.x * tz)
        rz = z + q.w * tz + (q.x * ty - q.y * tx)
    }

    private fun gradientColor(g: ParticleGradient, t: Float) {
        val fixed = g.mode == ParticleGradientMode.FIXED
        sample(g.colors, 4, t, fixed, gradientOut, 0, 3)
        sample(g.alphas, 2, t, fixed, gradientOut, 3, 1)
    }

    private fun removeAt(i: Int) {
        val last = count - 1
        if (i != last) {
            px[i] = px[last]; py[i] = py[last]; pz[i] = pz[last]
            vx[i] = vx[last]; vy[i] = vy[last]; vz[i] = vz[last]
            age[i] = age[last]; lifetime[i] = lifetime[last]; startSize[i] = startSize[last]
            cr[i] = cr[last]; cg[i] = cg[last]; cb[i] = cb[last]; ca[i] = ca[last]
        }
        count = last
    }

    private fun ensureCapacity(n: Int) {
        if (n <= capacity) return
        val c = max(n, max(16, capacity * 2)).coerceAtMost(max(n, maxAlive))
        px = px.copyOf(c); py = py.copyOf(c); pz = pz.copyOf(c)
        vx = vx.copyOf(c); vy = vy.copyOf(c); vz = vz.copyOf(c)
        age = age.copyOf(c); lifetime = lifetime.copyOf(c); startSize = startSize.copyOf(c)
        cr = cr.copyOf(c); cg = cg.copyOf(c); cb = cb.copyOf(c); ca = ca.copyOf(c)
        capacity = c
    }

    companion object {
        /** Unity の maximumParticleDeltaTime の既定 */
        const val MAX_STEP = 0.03f

        const val GRAVITY = 9.81f

        private const val TWO_PI = (2.0 * PI).toFloat()
        private const val DEG = (PI / 180.0).toFloat()

        /**
         * グラデーションの [keys]（[width] 個ずつの組の先頭が時刻）の [t] での値を [out] の [offset] から [n] 個書く。
         * 混ぜるものはキーのあいだをまっすぐ混ぜ（端の外は端のキー）、混ぜないものは時刻以上で最初のキー（最後のキーより後は最後のキー）
         */
        internal fun sample(keys: FloatArray, width: Int, t: Float, fixed: Boolean, out: FloatArray, offset: Int, n: Int) {
            val count = keys.size / width
            var hi = 0
            while (hi < count && keys[hi * width] < t) hi++
            if (fixed || hi == 0 || hi == count) {
                val k = (if (hi == count) count - 1 else hi) * width
                for (c in 0 until n) out[offset + c] = keys[k + 1 + c]
                return
            }
            val a = (hi - 1) * width
            val b = hi * width
            val span = keys[b] - keys[a]
            val f = if (span > 0f) (t - keys[a]) / span else 1f
            for (c in 0 until n) out[offset + c] = keys[a + 1 + c] + (keys[b + 1 + c] - keys[a + 1 + c]) * f
        }
    }
}
