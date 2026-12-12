package net.reiga7953.keshin.anim

import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.Avatar
import net.reiga7953.keshin.skin.Skinner

/**
 * 今の姿勢での顔の位置と向き（モデル空間。+X がアバターの左、+Y が上、+Z が前）。フェイスミラーのカメラを頭に付けるのに使う。
 * [forward] と [up] は、T ポーズの前（+Z）と上（+Y）を頭の骨の回り方だけ回したもので、うなずき・首かしげ・振り向きがそのまま入る。
 */
class HeadFrame(val face: Vec3, val forward: Vec3, val up: Vec3) {
    companion object {
        /**
         * [skinner] の今の姿勢（update 済みの globals）での顔。顔の位置は、目の骨が両方あればその中点、
         * 無ければ頭の骨から目の高さ（[eyeHeight]。モデルの中の m）まで、頭の上の向きに上がった所。頭の骨が無ければ null
         */
        fun of(avatar: Avatar, skinner: Skinner, rig: HumanoidRig, eyeHeight: Float): HeadFrame? {
            val head = avatar.humanoid[HumanBone.HEAD]
            val tposeRotation = rig.tposeRotation(HumanBone.HEAD) ?: return null
            val tposePosition = rig.tposePosition(HumanBone.HEAD) ?: return null
            if (head < 0) return null
            val g = skinner.globals[head]
            // T ポーズからどれだけ回ったか（骨のモデル空間の回転 = これ × T ポーズの回転）
            val turn = (g.rotation() * tposeRotation.conjugate()).normalized()
            val left = avatar.humanoid[HumanBone.LEFT_EYE]
            val right = avatar.humanoid[HumanBone.RIGHT_EYE]
            val face = if (left >= 0 && right >= 0) {
                (skinner.globals[left].translation() + skinner.globals[right].translation()) * 0.5f
            } else {
                g.translation() + turn.rotate(Vec3(0f, eyeHeight - tposePosition.y, 0f))
            }
            return HeadFrame(face, turn.rotate(Vec3(0f, 0f, 1f)).normalized(), turn.rotate(Vec3.UP).normalized())
        }
    }
}
