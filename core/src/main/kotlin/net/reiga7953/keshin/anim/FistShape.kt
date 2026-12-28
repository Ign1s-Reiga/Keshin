package net.reiga7953.keshin.anim

import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Vec3

/**
 * 「グー」の手の形（ジェスチャー 1）を持たない手のために、指の骨の T ポーズの位置から作るグー（[HandShapes]）。
 * VRM のアバターは手の形を持たないので、これが無いと持ち物を開いた手で持つ。
 *
 * 指の節ごとに、握ったときの向きを手の座標（指の向き・手のひら・横）で決めておき（[CHAINS]）、付け根の節から順に、その向きへいちばん小さく回す。
 * 向きは SELESTIA の「グー」の手の形を測ったもの（右手のもの。左手は横を裏返す）。回す角度ではなく向きで決めるので、
 * 指の初期姿勢の曲がり方が違うアバターでも同じ形に握る。指の先の節は子の骨が無いので、1 つ手前の節の T ポーズの向きへ伸びているものとして回す
 */
internal object FistShape {
    /** 作ったグー。[local] はノードのローカルの回転、[normalized] は T ポーズを基準にした、決まった親子関係での親に対する回転（[HandShapes] の手の形と同じ） */
    class Shape(val local: Array<Quat?>, val normalized: Array<Quat?>)

    /** 指の骨（右手の名前から「RIGHT_」を除いたもの。付け根から順）と、握ったときの節ごとの向き（x: 手の骨から中指の付け根への向き、y: 手のひら、z: 横） */
    private class Finger(val bones: List<String>, val aim: List<Vec3>)

    /**
     * 握ったときの節の向き（SELESTIA の右手のグーを測ったもの）。横（z）は、右手では指の向き × 手のひら、左手はその逆。
     * 人差し指から小指へ行くほど付け根で深く曲がり（38°・62°・71°・83°）、中の節・先の節は 67〜82° 曲がる。親指は手のひらの側へ倒して、ほかの指の上へ回す
     */
    private val CHAINS = listOf(
        Finger(listOf("THUMB_METACARPAL", "THUMB_PROXIMAL", "THUMB_DISTAL"), listOf(Vec3(0.83f, 0.37f, 0.42f), Vec3(0.87f, 0.29f, -0.41f), Vec3(0.93f, 0.33f, -0.17f))),
        Finger(listOf("INDEX_PROXIMAL", "INDEX_INTERMEDIATE", "INDEX_DISTAL"), listOf(Vec3(0.74f, 0.63f, -0.22f), Vec3(-0.56f, 0.82f, -0.11f), Vec3(-0.97f, -0.16f, 0.16f))),
        Finger(listOf("MIDDLE_PROXIMAL", "MIDDLE_INTERMEDIATE", "MIDDLE_DISTAL"), listOf(Vec3(0.40f, 0.90f, -0.15f), Vec3(-0.84f, 0.54f, -0.01f), Vec3(-0.77f, -0.62f, 0.12f))),
        Finger(listOf("RING_PROXIMAL", "RING_INTERMEDIATE", "RING_DISTAL"), listOf(Vec3(0.27f, 0.96f, -0.07f), Vec3(-0.91f, 0.40f, 0.09f), Vec3(-0.58f, -0.80f, 0.12f))),
        Finger(listOf("LITTLE_PROXIMAL", "LITTLE_INTERMEDIATE", "LITTLE_DISTAL"), listOf(Vec3(0.08f, 1.00f, 0.03f), Vec3(-0.96f, 0.22f, 0.15f), Vec3(-0.36f, -0.93f, 0.03f))),
    )

    /** 手の座標（指の向き・手のひら・横）。手・人差し指・中指・小指の付け根の骨が無ければ null */
    fun handFrame(rig: HumanoidRig, left: Boolean): Triple<Vec3, Vec3, Vec3>? {
        val prefix = if (left) "LEFT_" else "RIGHT_"
        val hand = rig.tposePosition(HumanBone.valueOf(prefix + "HAND")) ?: return null
        val index = rig.tposePosition(HumanBone.valueOf(prefix + "INDEX_PROXIMAL")) ?: return null
        val middle = rig.tposePosition(HumanBone.valueOf(prefix + "MIDDLE_PROXIMAL")) ?: return null
        val little = rig.tposePosition(HumanBone.valueOf(prefix + "LITTLE_PROXIMAL")) ?: return null
        val side = if (left) -1f else 1f
        val along = (middle - hand).normalized()
        val palm = (along.cross(little - index) * side).normalized()
        return Triple(along, palm, (along.cross(palm) * side).normalized())
    }

    /** 握ったときの節の向き（モデル空間の T ポーズ）。[finger] は 0 が親指、4 が小指、[joint] は 0 が付け根 */
    fun aim(frame: Triple<Vec3, Vec3, Vec3>, finger: Int, joint: Int): Vec3 {
        val a = CHAINS[finger].aim[joint]
        return (frame.first * a.x + frame.second * a.y + frame.third * a.z).normalized()
    }

    /** [bones]（その手の指の骨。[HandShapes] の並び）のグー。手の座標が決まらなければ null */
    fun make(rig: HumanoidRig, left: Boolean, bones: List<HumanBone>): Shape? {
        val frame = handFrame(rig, left) ?: return null
        val prefix = if (left) "LEFT_" else "RIGHT_"
        val local = arrayOfNulls<Quat>(bones.size)
        val normalized = arrayOfNulls<Quat>(bones.size)
        for ((f, finger) in CHAINS.withIndex()) {
            val chain = finger.bones.map { HumanBone.valueOf(prefix + it) }
            // 付け根から順に、今の節の向き（親の節で回った分を掛けた T ポーズの向き）を握ったときの向きへ回す。アバターに無い節は飛ばす
            var turned = Quat.IDENTITY
            var restBefore = frame.first
            for ((j, bone) in chain.withIndex()) {
                val at = rig.tposePosition(bone) ?: continue
                val next = chain.drop(j + 1).firstNotNullOfOrNull { rig.tposePosition(it) }
                val rest = next?.let { (it - at).normalized() } ?: restBefore
                restBefore = rest
                val now = (Quat.fromTo(turned.rotate(rest), aim(frame, f, j)) * turned).normalized()
                val rel = (turned.conjugate() * now).normalized()
                turned = now
                val k = bones.indexOf(bone)
                if (k < 0) continue
                normalized[k] = rel
                local[k] = rig.localFromRelative(bone, rel)
            }
        }
        return Shape(local, normalized)
    }
}
