package net.reiga7953.keshin.anim

import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.AvatarMotion
import kotlin.math.abs
import kotlin.math.floor

/**
 * アバター自身のモーション（motions.json）を、[MotionTrack] の形へ直したもの（設計書「モーション」の「アバター自身のモーション」）。
 *
 * フレームごとに、骨のローカルの回転からモデル空間の回転を出し（[HumanoidRig.normalizedFromLocal]）、
 * 決まった親子関係での親に対する回転にする。アバターに無い骨は親の回転をそのまま持ち越すので、
 * [MotionPlayer] で置き直すと、書き出したときの骨のローカルの回転に戻る。
 * フレームの間は、回転を球面線形補間、腰のずれを線形補間でつなぐ。
 */
class AvatarMotionTrack private constructor(
    override val cycle: Boolean,
    override val cadence: Float,
    override val length: Float,
    override val loop: Boolean,
    private val frames: Int,
    private val fps: Int,
    /** [HumanBone] の番号ごとに x, y, z, w をフレームの数だけ（ずっと同じなら 1 つ）。アバターに無い骨は null */
    private val rotations: Array<FloatArray?>,
    /** 腰のずれ（脚の長さを 1）。x, y, z をフレームの数だけか 1 つ。無ければ null */
    private val hipsOffsets: FloatArray?,
) : MotionTrack {

    private val wraps = cycle || loop

    /** 時刻を、フレームの番号（小数）にする。繰り返すものは 0〜frames の間、そうでなければ 0〜frames − 1 の間 */
    private fun frameAt(time: Float): Float {
        if (frames == 1) return 0f
        val f = if (cycle) time * frames else time * fps
        if (!wraps) return f.coerceIn(0f, (frames - 1).toFloat())
        val n = frames.toFloat()
        return ((f % n) + n) % n
    }

    override fun rotation(bone: HumanBone, time: Float): Quat? {
        val v = rotations[bone.ordinal] ?: return null
        if (v.size == 4) return Quat(v[0], v[1], v[2], v[3])
        val f = frameAt(time)
        val i = minOf(floor(f).toInt(), frames - 1)
        val j = if (i + 1 < frames) i + 1 else if (wraps) 0 else i
        val a = Quat(v[i * 4], v[i * 4 + 1], v[i * 4 + 2], v[i * 4 + 3])
        val s = f - i
        if (s <= 0f || i == j) return a
        return Quat.slerp(a, Quat(v[j * 4], v[j * 4 + 1], v[j * 4 + 2], v[j * 4 + 3]), s)
    }

    override fun hips(time: Float, out: FloatArray): Boolean {
        val v = hipsOffsets ?: return false
        if (v.size == 3) {
            out[0] = v[0]; out[1] = v[1]; out[2] = v[2]
            return true
        }
        val f = frameAt(time)
        val i = minOf(floor(f).toInt(), frames - 1)
        val j = if (i + 1 < frames) i + 1 else if (wraps) 0 else i
        val s = f - i
        for (c in 0 until 3) out[c] = v[i * 3 + c] + (v[j * 3 + c] - v[i * 3 + c]) * s
        return true
    }

    companion object {
        /**
         * [motion] を状態 [slot] のモーションにする。cycle のものの cadence は [cadence]（同梱のモーションと同じ歩調。1 周期を左右 1 歩ずつとみなす）。
         * 書き出したときの速さで流すと、Minecraft の歩く速さ（4.3 m/s）に対して足の運びが遅く、画面の揺れの歩調ともずれるため。
         * [cadence] が無ければ、1 周期の長さ（frames ÷ fps 秒）とその状態のふつうの速さでのバニラの脚の振りの速さ（[MotionSlot.cyclesPerSecond]）から、
         * 書き出したときの速さで流れるように決める
         */
        fun of(motion: AvatarMotion, fps: Int, slot: MotionSlot, rig: HumanoidRig, cadence: Float? = null): AvatarMotionTrack {
            val n = motion.frames
            val bones = HumanBone.entries
            val local = arrayOfNulls<Quat>(bones.size)
            val world = arrayOfNulls<Quat>(bones.size)
            val out = arrayOfNulls<FloatArray>(bones.size)
            for (b in bones) if (b in rig) out[b.ordinal] = FloatArray(n * 4)
            val parentWorld = arrayOfNulls<Quat>(bones.size)
            for (f in 0 until n) {
                for (b in bones) local[b.ordinal] = motion.rotations[b.ordinal]?.let { quatAt(it, f) }
                rig.normalizedFromLocal(local, world)
                // 決まった親子関係で、親から順に「その骨までの回転」をたどる。アバターに無い骨は親の回転を持ち越す
                for (b in bones) {
                    val p = HumanBone.PARENT[b]
                    val up = if (p == null) Quat.IDENTITY else parentWorld[p.ordinal]!!
                    val w = world[b.ordinal]
                    parentWorld[b.ordinal] = w ?: up
                    val dst = out[b.ordinal] ?: continue
                    val r = (up.conjugate() * w!!).normalized()
                    dst[f * 4] = r.x; dst[f * 4 + 1] = r.y; dst[f * 4 + 2] = r.z; dst[f * 4 + 3] = r.w
                }
            }
            for (i in out.indices) out[i] = out[i]?.let { collapse(it, 4) }

            val hips = motion.hips?.let { h ->
                val offsets = FloatArray(n * 3)
                for (f in 0 until n) {
                    val k = if (h.size == 3) 0 else f * 3
                    val d = rig.hipsOffset(Vec3(h[k], h[k + 1], h[k + 2])) * (1f / rig.legLength)
                    offsets[f * 3] = d.x; offsets[f * 3 + 1] = d.y; offsets[f * 3 + 2] = d.z
                }
                collapse(offsets, 3)
            }

            val cycle = slot.cyclesPerSecond > 0f
            val loop = !cycle && motion.loop
            val period = n.toFloat() / fps
            return AvatarMotionTrack(
                cycle = cycle,
                cadence = if (cycle) cadence ?: (1f / (period * slot.cyclesPerSecond)) else 0f,
                length = if (cycle) 0f else if (loop) period else (n - 1).toFloat() / fps,
                loop = loop,
                frames = n,
                fps = fps,
                rotations = out,
                hipsOffsets = hips,
            )
        }

        private fun quatAt(v: FloatArray, f: Int): Quat {
            val k = if (v.size == 4) 0 else f * 4
            return Quat(v[k], v[k + 1], v[k + 2], v[k + 3])
        }

        /** どのフレームもほとんど同じなら 1 つにまとめる */
        private fun collapse(v: FloatArray, stride: Int): FloatArray {
            for (i in stride until v.size) if (abs(v[i] - v[i % stride]) > 1e-6f) return v
            return v.copyOf(stride)
        }
    }
}
