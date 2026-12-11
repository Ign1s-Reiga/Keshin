package net.reiga7953.keshin.anim

import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.math.Mat4
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Transform
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.Avatar
import net.reiga7953.keshin.skin.Skinner

/**
 * Humanoid ボーンを「モデル空間の回転」で動かすための補助。
 *
 * アバターごとにボーンのレスト時の向きが違う（T ポーズ / A ポーズ、ボーンの軸の取り方）ので、
 * アニメーションはモデル空間の軸（X: アバターの左、Y: 上、Z: 前）で回転を指定し、ここでローカルへ直す。
 * 骨の対応は manifest.json の humanoid から取る。
 */
class HumanoidRig(private val avatar: Avatar, private val skinner: Skinner) {
    private val nodes = avatar.nodes
    private val humanIndex: Map<HumanBone, Int> =
        HumanBone.entries.mapNotNull { bone -> avatar.humanoid[bone].takeIf { it >= 0 }?.let { bone to it } }.toMap()

    /** 初期姿勢でのモデル空間の回転と位置。位置は親の拡縮も含めた行列から出す */
    private val restGlobalRot: Array<Quat>
    private val restGlobalPos: Array<Vec3>
    private val restGlobal: Array<Mat4>

    init {
        val rots = arrayOfNulls<Quat>(nodes.size)
        val mats = arrayOfNulls<Mat4>(nodes.size)
        for (i in avatar.nodeOrder) {
            val n = nodes[i]
            val local = n.rest.toMatrix()
            if (n.parent < 0) {
                rots[i] = n.rest.r
                mats[i] = local
            } else {
                rots[i] = (rots[n.parent]!! * n.rest.r).normalized()
                mats[i] = mats[n.parent]!! * local
            }
        }
        restGlobalRot = Array(nodes.size) { rots[it]!! }
        restGlobal = Array(nodes.size) { mats[it]!! }
        restGlobalPos = Array(nodes.size) { restGlobal[it].translation() }
    }

    operator fun contains(bone: HumanBone) = bone in humanIndex

    fun restPosition(bone: HumanBone): Vec3? = humanIndex[bone]?.let { restGlobalPos[it] }

    /**
     * モデル空間の回転 [rot] を、このボーンのレスト姿勢に掛ける。
     * 子ボーンには、親に掛けた回転の後でさらに掛かる。
     */
    fun rotate(bone: HumanBone, rot: Quat) {
        val i = humanIndex[bone] ?: return
        val b = nodes[i]
        val parentRot = if (b.parent < 0) Quat.IDENTITY else restGlobalRot[b.parent]
        // local = Gp⁻¹ · R · Gp · Lrest
        val local = (parentRot.conjugate() * rot * parentRot * b.rest.r).normalized()
        skinner.pose[i] = Transform(skinner.pose[i].t, local, skinner.pose[i].s)
    }

    /**
     * [rotate] と同じ回転を、今の姿勢から weight の割合だけ寄せて掛ける。エモートの出入りを滑らかにする。
     */
    fun rotateBlend(bone: HumanBone, rot: Quat, weight: Float) {
        val i = humanIndex[bone] ?: return
        if (weight <= 0f) return
        val b = nodes[i]
        val parentRot = if (b.parent < 0) Quat.IDENTITY else restGlobalRot[b.parent]
        val target = (parentRot.conjugate() * rot * parentRot * b.rest.r).normalized()
        val cur = skinner.pose[i]
        skinner.pose[i] = Transform(cur.t, if (weight >= 1f) target else Quat.slerp(cur.r, target, weight), cur.s)
    }

    /** レストポーズでの、このボーンから子ボーンへの向き（モデル空間）。腕の向きの計算に使う。 */
    fun restDirection(bone: HumanBone, child: HumanBone): Vec3? {
        val a = restPosition(bone) ?: return null
        val b = restPosition(child) ?: return null
        return (b - a).normalized()
    }

    /** ルート（Hips）の位置をモデル空間でずらす。しゃがみなど。親の回転と拡縮を戻してローカルへ直す */
    fun offsetHips(delta: Vec3) {
        val i = humanIndex[HumanBone.HIPS] ?: return
        val b = nodes[i]
        val localDelta = if (b.parent < 0) delta else restGlobal[b.parent].inverse().transformDir(delta)
        skinner.pose[i] = Transform(b.rest.t + localDelta, skinner.pose[i].r, skinner.pose[i].s)
    }
}
