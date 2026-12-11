package net.reiga7953.keshin.anim

import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.skin.Skinner
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sin

/**
 * Minecraft のプレイヤー状態から 1 フレーム分の姿勢を作る。
 *
 * 各クライアントがバニラの同期済み状態から同じ結果を作るので、姿勢は通信しない。
 * MVP では手続き的に動かし、後でクリップ再生（設計書「アニメーション」）に置き換える。
 */
data class MotionInput(
    /** バニラの WalkAnimationState の位置（歩いた距離に応じて進む） */
    val limbSwing: Float = 0f,
    /** 0..1。歩きの強さ */
    val limbSwingAmount: Float = 0f,
    /** 体に対する頭の左右（度）。正でアバターの左を向く */
    val headYawDeg: Float = 0f,
    /** 頭の上下（度）。正で下を向く */
    val headPitchDeg: Float = 0f,
    val crouching: Boolean = false,
    val sitting: Boolean = false,
    /** 0..1。攻撃・使用の腕振り */
    val attackProgress: Float = 0f,
    val rightHanded: Boolean = true,
    val ageSeconds: Float = 0f,
)

class ProceduralAnimator(private val skinner: Skinner, private val rig: HumanoidRig) {

    private val xAxis = Vec3(1f, 0f, 0f)
    private val yAxis = Vec3(0f, 1f, 0f)
    private val toRad = (PI / 180.0).toFloat()

    /** T ポーズの腕を下ろす回転。レストの腕の向きから一度だけ求める。 */
    private val armDownLeft = armDown(HumanBone.LEFT_UPPER_ARM, HumanBone.LEFT_LOWER_ARM, Vec3(0.18f, -1f, 0f))
    private val armDownRight = armDown(HumanBone.RIGHT_UPPER_ARM, HumanBone.RIGHT_LOWER_ARM, Vec3(-0.18f, -1f, 0f))

    private fun armDown(upper: HumanBone, lower: HumanBone, target: Vec3): Quat {
        val a = rig.restPosition(upper) ?: return Quat.IDENTITY
        val b = rig.restPosition(lower) ?: return Quat.IDENTITY
        return Quat.fromTo(b - a, target)
    }

    fun apply(input: MotionInput) {
        skinner.resetToRest()
        val amount = input.limbSwingAmount.coerceIn(0f, 1f)
        val phase = input.limbSwing * 0.6662f
        val swing = sin(phase) * amount

        // 呼吸
        val breath = sin(input.ageSeconds * 2.2f) * 0.015f
        rig.rotate(HumanBone.CHEST, Quat.axisAngle(xAxis, -breath))

        // 脚
        if (input.sitting) {
            rig.rotate(HumanBone.LEFT_UPPER_LEG, Quat.axisAngle(xAxis, -1.45f))
            rig.rotate(HumanBone.RIGHT_UPPER_LEG, Quat.axisAngle(xAxis, -1.45f))
            rig.rotate(HumanBone.LEFT_LOWER_LEG, Quat.axisAngle(xAxis, 1.45f))
            rig.rotate(HumanBone.RIGHT_LOWER_LEG, Quat.axisAngle(xAxis, 1.45f))
        } else {
            rig.rotate(HumanBone.LEFT_UPPER_LEG, Quat.axisAngle(xAxis, swing * 0.9f))
            rig.rotate(HumanBone.RIGHT_UPPER_LEG, Quat.axisAngle(xAxis, -swing * 0.9f))
            // 後ろへ振った脚の膝を曲げる
            rig.rotate(HumanBone.LEFT_LOWER_LEG, Quat.axisAngle(xAxis, max(0f, swing) * 0.7f))
            rig.rotate(HumanBone.RIGHT_LOWER_LEG, Quat.axisAngle(xAxis, max(0f, -swing) * 0.7f))
        }

        // しゃがみ: 上体を前に倒し、腰を落とす
        if (input.crouching && !input.sitting) {
            rig.rotate(HumanBone.SPINE, Quat.axisAngle(xAxis, 0.45f))
            rig.offsetHips(Vec3(0f, -0.08f, -0.04f))
        }

        // 腕: 下ろしてから、脚と逆に振る
        var leftArm = Quat.axisAngle(xAxis, -swing * 0.6f) * armDownLeft
        var rightArm = Quat.axisAngle(xAxis, swing * 0.6f) * armDownRight
        if (input.attackProgress > 0f) {
            val a = Quat.axisAngle(xAxis, -sin(input.attackProgress * PI.toFloat()) * 1.3f)
            if (input.rightHanded) rightArm = a * rightArm else leftArm = a * leftArm
        }
        rig.rotate(HumanBone.LEFT_UPPER_ARM, leftArm)
        rig.rotate(HumanBone.RIGHT_UPPER_ARM, rightArm)

        // 頭（首があれば首と頭で半分ずつ）
        val yaw = Quat.axisAngle(yAxis, input.headYawDeg.coerceIn(-85f, 85f) * toRad)
        val pitch = Quat.axisAngle(xAxis, input.headPitchDeg.coerceIn(-80f, 80f) * toRad)
        val look = yaw * pitch
        if (HumanBone.NECK in rig) {
            val half = Quat.slerp(Quat.IDENTITY, look, 0.5f)
            rig.rotate(HumanBone.NECK, half)
            rig.rotate(HumanBone.HEAD, half)
        } else {
            rig.rotate(HumanBone.HEAD, look)
        }
    }
}
