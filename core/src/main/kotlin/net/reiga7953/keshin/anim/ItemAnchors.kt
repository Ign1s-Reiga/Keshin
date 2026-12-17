package net.reiga7953.keshin.anim

import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.Avatar
import net.reiga7953.keshin.skin.Skinner

/**
 * 持ち物を付ける場所（モデル空間。+X がアバターの左、+Y が上、+Z が前）。
 *
 * バニラの ItemInHandLayer は、腕の先の前の面（腕を下ろしたとき前を向く面）の真ん中を原点にして、
 * 腕を下ろしたとき「x: 右、y: 前、z: 上」になる軸で持ち物を置く（左右の腕で同じ向き）。ここではそれと同じ意味の座標をアバターの手に作る。
 *
 * - 軸は、指の向き d（手首から中指の付け根へ）と、親指の向き f（小指の付け根から人差し指の付け根へ。d に直交させる）から、
 *   x = d × f、y = f、z = −d とする。腕を下ろして手のひらを体に向けると d が下、f が前になり、バニラの軸と一致する
 * - 原点は、中指の付け根から f の向きへ手の幅（人差し指と小指の付け根の間）の半分だけ出た所。バニラの腕の先の前の面に当たる
 * - 初期姿勢の骨の位置から、手の骨のローカルの原点と軸を一度だけ求め、毎フレーム手の骨の今の姿勢（[Skinner.globals]）で動かす
 * - 指の骨が無いときは、d を前腕の向き、f をモデルの前（初期姿勢の手のひらは下か内を向き、親指は前を向く）とし、
 *   中指の付け根の代わりに手首から前腕の長さの [HAND_LENGTH] 倍の所、手の幅の代わりに前腕の長さの [HAND_WIDTH] 倍を使う
 */
class ItemAnchors(private val avatar: Avatar, rig: HumanoidRig) {
    /** 手の骨のノードと、そのローカルの原点と軸 */
    private class Hand(val node: Int, val origin: Vec3, val x: Vec3, val y: Vec3, val z: Vec3)

    private val right: Hand? = hand(rig, rightHand = true)
    private val left: Hand? = hand(rig, rightHand = false)

    /**
     * [skinner] の今の姿勢（update 済みの globals）での手の持ち物の座標。
     * [out] に原点の xyz と、軸 x・y・z の xyz を順に 12 個入れる。手の骨が無ければ false
     */
    fun hand(skinner: Skinner, rightHand: Boolean, out: FloatArray): Boolean {
        val h = (if (rightHand) right else left) ?: return false
        val g = skinner.globals[h.node]
        val r = g.rotation()
        put(out, 0, g.transformPoint(h.origin))
        put(out, 3, r.rotate(h.x))
        put(out, 6, r.rotate(h.y))
        put(out, 9, r.rotate(h.z))
        return true
    }

    private fun put(out: FloatArray, at: Int, v: Vec3) {
        out[at] = v.x; out[at + 1] = v.y; out[at + 2] = v.z
    }

    private fun hand(rig: HumanoidRig, rightHand: Boolean): Hand? {
        val handBone = if (rightHand) HumanBone.RIGHT_HAND else HumanBone.LEFT_HAND
        val node = avatar.humanoid[handBone].takeIf { it >= 0 } ?: return null
        val rest = rig.restMatrix(handBone) ?: return null
        val wrist = rig.restPosition(handBone) ?: return null
        fun pos(b: HumanBone) = rig.restPosition(b)
        val elbow = pos(if (rightHand) HumanBone.RIGHT_LOWER_ARM else HumanBone.LEFT_LOWER_ARM)
        val forearm = if (elbow == null) 0f else (wrist - elbow).length()
        val index = pos(if (rightHand) HumanBone.RIGHT_INDEX_PROXIMAL else HumanBone.LEFT_INDEX_PROXIMAL)
        val middle = pos(if (rightHand) HumanBone.RIGHT_MIDDLE_PROXIMAL else HumanBone.LEFT_MIDDLE_PROXIMAL)
        val ring = pos(if (rightHand) HumanBone.RIGHT_RING_PROXIMAL else HumanBone.LEFT_RING_PROXIMAL)
        val little = pos(if (rightHand) HumanBone.RIGHT_LITTLE_PROXIMAL else HumanBone.LEFT_LITTLE_PROXIMAL)

        // 指の付け根（中指が無ければ薬指・人差し指）。指が無ければ前腕を伸ばした所
        val knuckle = middle ?: ring ?: index
        val base: Vec3
        val d: Vec3
        if (knuckle != null && (knuckle - wrist).length() > EPS) {
            base = knuckle
            d = (knuckle - wrist).normalized()
        } else {
            if (elbow == null || forearm < EPS) return null
            d = (wrist - elbow).normalized()
            base = wrist + d * (forearm * HAND_LENGTH)
        }
        val width = if (index != null && little != null) (index - little).length() else forearm * HAND_WIDTH
        val across = if (index != null && little != null) index - little else FORWARD
        val f = orthogonal(across, d) ?: orthogonal(FORWARD, d) ?: orthogonal(UP, d) ?: return null
        val origin = base + f * (width * 0.5f)

        val inverse = rest.inverse()
        val restRot = rest.rotation().conjugate()
        return Hand(node, inverse.transformPoint(origin), restRot.rotate(d.cross(f)), restRot.rotate(f), restRot.rotate(-d))
    }

    /** [v] から [d] の向きの成分を除いて長さ 1 にしたもの。ほぼ平行なら null */
    private fun orthogonal(v: Vec3, d: Vec3): Vec3? {
        val p = v - d * v.dot(d)
        return if (p.length() < EPS) null else p.normalized()
    }

    companion object {
        /** 指の骨が無いときの、手首から指の付け根までの長さ（前腕の長さに対する割合） */
        const val HAND_LENGTH = 0.4f

        /** 指の骨が無いときの、手の幅（前腕の長さに対する割合） */
        const val HAND_WIDTH = 0.22f

        private const val EPS = 1e-5f
        private val FORWARD = Vec3(0f, 0f, 1f)
        private val UP = Vec3(0f, 1f, 0f)
    }
}
