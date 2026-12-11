package net.reiga7953.keshin.anim

import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.BodyMotion

/**
 * [MotionPlayer] が混ぜるモーション 1 つ（設計書「モーション」）。
 * 回転は、T ポーズを基準にした、決まった親子関係（[HumanBone.PARENT]）での親の骨に対する回転。
 * 腰のずれは、脚の長さ（T ポーズでの股関節の高さ）を 1 とするモデル空間のずれ。
 *
 * - [cycle] のもの: 時刻は足の運びの 1 周期を 0〜1 とした位相
 * - そうでないもの: 時刻は秒。[loop] なら [length] 秒ごとに繰り返し、そうでなければ [length] 秒で止まる
 */
interface MotionTrack {
    val cycle: Boolean

    /** cycle のもの: バニラの脚の振り 1 周期のあいだに進む周期の数 */
    val cadence: Float

    /** cycle でないものの長さ（秒） */
    val length: Float

    val loop: Boolean

    /** 骨 [bone] の時刻 [time] での回転。書かれていない骨なら null（T ポーズでの親との関係のまま） */
    fun rotation(bone: HumanBone, time: Float): Quat?

    /** 時刻 [time] での腰のずれを [out] に入れる。無ければ false */
    fun hips(time: Float, out: FloatArray): Boolean
}

/** Mod に同梱する、角度で書いたモーション */
class BodyMotionTrack(val motion: BodyMotion) : MotionTrack {
    override val cycle: Boolean get() = motion.cycle
    override val cadence: Float get() = motion.cadence
    override val length: Float get() = motion.length
    override val loop: Boolean get() = motion.loop

    override fun rotation(bone: HumanBone, time: Float): Quat? {
        val v = FloatArray(3)
        if (!motion.sampleBone(bone, time, v)) return null
        return euler(v)
    }

    override fun hips(time: Float, out: FloatArray): Boolean = motion.sampleHips(time, out)

    private companion object {
        val X = Vec3(1f, 0f, 0f)
        val Y = Vec3(0f, 1f, 0f)
        val Z = Vec3(0f, 0f, 1f)
        val TO_RAD = (Math.PI / 180.0).toFloat()

        /** [x, y, z]（度）を、z → y → x の順に回す回転にする（q = Rx·Ry·Rz） */
        fun euler(v: FloatArray): Quat =
            Quat.axisAngle(X, v[0] * TO_RAD) * Quat.axisAngle(Y, v[1] * TO_RAD) * Quat.axisAngle(Z, v[2] * TO_RAD)
    }
}
