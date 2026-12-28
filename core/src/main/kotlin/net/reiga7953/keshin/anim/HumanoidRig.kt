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
 *
 * モーションには、腕を ±X、脚を −Y へ向けた T ポーズを基準にした回転を使う（[poseNormalized]）。
 * T ポーズへの補正は初期姿勢から一度だけ求める（設計書「モーション」の「骨の向きの決め方」）。
 */
class HumanoidRig(private val avatar: Avatar, private val skinner: Skinner) {
    private val nodes = avatar.nodes
    private val humanIndex: Map<HumanBone, Int> =
        HumanBone.entries.mapNotNull { bone -> avatar.humanoid[bone].takeIf { it >= 0 }?.let { bone to it } }.toMap()

    /** 初期姿勢でのモデル空間の回転と位置。位置は親の拡縮も含めた行列から出す */
    private val restGlobalRot: Array<Quat>
    private val restGlobalPos: Array<Vec3>
    private val restGlobal: Array<Mat4>

    /** T ポーズでのモデル空間の回転と位置（全ノード）。初期姿勢から変わるのは Humanoid の腕と脚だけ */
    private val tposeGlobalRot: Array<Quat>
    private val tposeGlobalPos: Array<Vec3>

    /** アバターが持っている Humanoid ボーン（ノード番号と、ノードの親をたどって最初に見つかる Humanoid ボーン） */
    private val placed: List<Placed>

    /** Humanoid の骨のノードと、その先祖のノード（親が先の順）。[normalizedFromLocal] はこれだけを計算する */
    private val chain: IntArray

    /** ノードごとの Humanoid の骨の番号。骨でなければ -1 */
    private val boneOfNodeIndex = IntArray(nodes.size) { -1 }
    private val scratchRot = arrayOfNulls<Quat>(nodes.size)

    private class Placed(val bone: HumanBone, val node: Int, val humanParent: HumanBone?)

    init {
        val locals = Array(nodes.size) { nodes[it].rest }
        val (rots, mats) = forward(locals)
        restGlobalRot = rots
        restGlobal = mats
        restGlobalPos = Array(nodes.size) { restGlobal[it].translation() }

        // 腕と脚を、親から順に、子の骨への向きが T ポーズの向きになるよう回す
        var tRots = rots
        var tMats = mats
        for ((bone, child, target) in LIMBS) {
            val i = humanIndex[bone] ?: continue
            val c = humanIndex[child] ?: continue
            val dir = tMats[c].translation() - tMats[i].translation()
            if (dir.length() < 1e-6f) continue
            val world = (Quat.fromTo(dir, target) * tRots[i]).normalized()
            val p = nodes[i].parent
            val parentRot = if (p < 0) Quat.IDENTITY else tRots[p]
            locals[i] = Transform(locals[i].t, (parentRot.conjugate() * world).normalized(), locals[i].s)
            val next = forward(locals)
            tRots = next.first
            tMats = next.second
        }
        tposeGlobalRot = tRots
        tposeGlobalPos = Array(nodes.size) { tMats[it].translation() }

        val boneOfNode = humanIndex.entries.associate { (b, i) -> i to b }
        placed = humanIndex.entries.sortedBy { it.key.ordinal }.map { (bone, i) ->
            var p = nodes[i].parent
            while (p >= 0 && p !in boneOfNode) p = nodes[p].parent
            Placed(bone, i, if (p < 0) null else boneOfNode.getValue(p))
        }

        for ((b, i) in humanIndex) boneOfNodeIndex[i] = b.ordinal
        val needed = BooleanArray(nodes.size)
        for (i in humanIndex.values) {
            var n = i
            while (n >= 0 && !needed[n]) {
                needed[n] = true
                n = nodes[n].parent
            }
        }
        chain = avatar.nodeOrder.filter { needed[it] }.toIntArray()
    }

    /** 脚の長さ（T ポーズでの股関節の高さ。左右の平均）。モーションの腰のずれはこれを 1 として書く */
    val legLength: Float = listOfNotNull(tposePosition(HumanBone.LEFT_UPPER_LEG), tposePosition(HumanBone.RIGHT_UPPER_LEG))
        .map { it.y }.average().toFloat().takeIf { it > 0.05f } ?: 0.8f

    /** ローカルの姿勢から、モデル空間の回転（拡縮は無視して回転だけを掛ける）と行列を出す */
    private fun forward(locals: Array<Transform>): Pair<Array<Quat>, Array<Mat4>> {
        val rots = arrayOfNulls<Quat>(nodes.size)
        val mats = arrayOfNulls<Mat4>(nodes.size)
        for (i in avatar.nodeOrder) {
            val p = nodes[i].parent
            val l = locals[i]
            if (p < 0) {
                rots[i] = l.r
                mats[i] = l.toMatrix()
            } else {
                rots[i] = (rots[p]!! * l.r).normalized()
                mats[i] = mats[p]!! * l.toMatrix()
            }
        }
        return Array(nodes.size) { rots[it]!! } to Array(nodes.size) { mats[it]!! }
    }

    operator fun contains(bone: HumanBone) = bone in humanIndex

    fun restPosition(bone: HumanBone): Vec3? = humanIndex[bone]?.let { restGlobalPos[it] }

    /** 初期姿勢でのモデル空間の行列（親の拡縮も含む） */
    fun restMatrix(bone: HumanBone): Mat4? = humanIndex[bone]?.let { restGlobal[it] }

    /** T ポーズでの位置（モデル空間） */
    fun tposePosition(bone: HumanBone): Vec3? = humanIndex[bone]?.let { tposeGlobalPos[it] }

    /** T ポーズでのモデル空間の回転 */
    fun tposeRotation(bone: HumanBone): Quat? = humanIndex[bone]?.let { tposeGlobalRot[it] }

    /**
     * [poseNormalized] で [world] に置き、腰を [hips] だけずらした（[offsetHips]）ときの、Humanoid の骨の付け根の位置（モデル空間）を [out] に入れる
     * （[HumanBone] の番号ごと。アバターに無い骨は null）。骨のあいだの長さと向きは T ポーズのものを、親の骨の回り方で回す。
     * 姿勢を置く前に骨の位置が要るとき（物を使う腕の形。[ItemUsePose]）に使う
     */
    fun posedPositions(world: Array<Quat>, hips: Vec3, out: Array<Vec3?>) {
        out.fill(null)
        for (b in placed) {
            val p = b.humanParent
            out[b.bone.ordinal] = if (p == null) {
                tposeGlobalPos[b.node] + if (b.bone == HumanBone.HIPS) hips else Vec3.ZERO
            } else {
                out[p.ordinal]!! + world[p.ordinal].rotate(tposeGlobalPos[b.node] - tposeGlobalPos[humanIndex.getValue(p)])
            }
        }
    }

    /**
     * 骨のローカルの回転 [local]（[HumanBone] の番号ごと。null の骨と Humanoid でないノードは初期姿勢のまま）で置いたときの、
     * T ポーズを基準にしたモデル空間の回転（骨のモデル空間の回転 = これ × T ポーズの回転）を [out] に入れる。アバターに無い骨は null。
     * [poseNormalized] の逆で、アバター自身のモーションを直すのに使う
     */
    fun normalizedFromLocal(local: Array<Quat?>, out: Array<Quat?>) {
        val rot = scratchRot
        for (i in chain) {
            val b = boneOfNodeIndex[i]
            val l = (if (b >= 0) local[b] else null) ?: nodes[i].rest.r
            val p = nodes[i].parent
            rot[i] = if (p < 0) l else (rot[p]!! * l).normalized()
        }
        out.fill(null)
        for ((bone, i) in humanIndex) out[bone.ordinal] = (rot[i]!! * tposeGlobalRot[i].conjugate()).normalized()
    }

    /** hips の骨のノードのローカルの位置 [t] を、初期姿勢からのモデル空間のずれにする（[offsetHips] の逆） */
    fun hipsOffset(t: Vec3): Vec3 {
        val i = humanIndex[HumanBone.HIPS] ?: return Vec3.ZERO
        val p = nodes[i].parent
        val pos = if (p < 0) t else restGlobal[p].transformPoint(t)
        return pos - restGlobalPos[i]
    }

    /**
     * Humanoid の親の骨（ノードの親をたどって最初に見つかる骨）を T ポーズのままにして、[bone] を親に対してモデル空間で [rel] だけ回したときの、
     * [bone] のノードのローカルの回転（[poseNormalized] で親の骨の回転を 1 にしたもの）。アバターに無い骨は null
     */
    fun localFromRelative(bone: HumanBone, rel: Quat): Quat? {
        val i = humanIndex[bone] ?: return null
        val p = nodes[i].parent
        val parentT = if (p < 0) Quat.IDENTITY else tposeGlobalRot[p]
        return (parentT.conjugate() * rel * tposeGlobalRot[i]).normalized()
    }

    /**
     * 正規化した回転で Humanoid ボーンを置く。[world] は [HumanBone] の番号ごとの、T ポーズからモデル空間でどれだけ回ったか。
     * 骨のモデル空間の回転は world × T ポーズの回転になる。アバターに無い骨の値は使わない
     * （その回転は、子の骨の world に入っているものとして扱う）。Humanoid でないノードはローカルの姿勢を変えない。
     */
    fun poseNormalized(world: Array<Quat>) {
        for (b in placed) {
            val p = nodes[b.node].parent
            val parentT = if (p < 0) Quat.IDENTITY else tposeGlobalRot[p]
            val up = b.humanParent?.let { world[it.ordinal] } ?: Quat.IDENTITY
            // 親ノードの今の回転は up × 親ノードの T ポーズの回転なので、その逆を掛けてローカルへ直す
            val local = (parentT.conjugate() * up.conjugate() * world[b.bone.ordinal] * tposeGlobalRot[b.node]).normalized()
            val cur = skinner.pose[b.node]
            skinner.pose[b.node] = Transform(cur.t, local, cur.s)
        }
    }

    /**
     * モデル空間の回転 [rot] をこのボーンのレスト姿勢に掛けた姿勢へ、今の姿勢から weight の割合だけ寄せる。
     * 子ボーンには、親に掛けた回転の後でさらに掛かる。エモートの出入りを滑らかにする。
     */
    fun rotateBlend(bone: HumanBone, rot: Quat, weight: Float) {
        val i = humanIndex[bone] ?: return
        if (weight <= 0f) return
        val b = nodes[i]
        val parentRot = if (b.parent < 0) Quat.IDENTITY else restGlobalRot[b.parent]
        // local = Gp⁻¹ · R · Gp · Lrest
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

    private companion object {
        /** T ポーズで向きをそろえる骨と、向きを測る子の骨と、その向き。親から順に並べる */
        val LIMBS = listOf(
            Triple(HumanBone.LEFT_UPPER_ARM, HumanBone.LEFT_LOWER_ARM, Vec3(1f, 0f, 0f)),
            Triple(HumanBone.LEFT_LOWER_ARM, HumanBone.LEFT_HAND, Vec3(1f, 0f, 0f)),
            Triple(HumanBone.RIGHT_UPPER_ARM, HumanBone.RIGHT_LOWER_ARM, Vec3(-1f, 0f, 0f)),
            Triple(HumanBone.RIGHT_LOWER_ARM, HumanBone.RIGHT_HAND, Vec3(-1f, 0f, 0f)),
            Triple(HumanBone.LEFT_UPPER_LEG, HumanBone.LEFT_LOWER_LEG, Vec3(0f, -1f, 0f)),
            Triple(HumanBone.LEFT_LOWER_LEG, HumanBone.LEFT_FOOT, Vec3(0f, -1f, 0f)),
            Triple(HumanBone.RIGHT_UPPER_LEG, HumanBone.RIGHT_LOWER_LEG, Vec3(0f, -1f, 0f)),
            Triple(HumanBone.RIGHT_LOWER_LEG, HumanBone.RIGHT_FOOT, Vec3(0f, -1f, 0f)),
        )
    }
}
