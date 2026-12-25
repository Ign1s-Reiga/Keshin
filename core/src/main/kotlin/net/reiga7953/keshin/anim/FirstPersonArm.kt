package net.reiga7953.keshin.anim

import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.math.Mat4
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.Avatar
import net.reiga7953.keshin.skin.Skinner
import net.reiga7953.keshin.skin.VertexSink
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 一人称で描くアバターの腕（設計書「一人称の腕」）。
 *
 * 上腕の骨とその下のノード（指・袖の揺れもの・手に付けた小物も含む）への重みの合計が [ARM_WEIGHT] 以上の頂点だけでできた三角形を持ち、
 * 描くたびに [pose] で腕を曲げて変形する。スキンの無いメッシュは、付いているノードが上腕の下にあれば使う。
 * 肩は、目（カメラ）から見たアバターの本当の肩の位置に置く。ふだんは肘を外へ張って前腕を画面の右下から斜めに出し、手首をまっすぐにして構える。
 * 殴るときは、手を少し持ち上げてから照準の少し右下へ弧を描いて下ろし、当たるところで手首を手のひらの側へ曲げて叩く（VR のマインクラフトのようにペチペチ叩く）。
 * 肘は 2 本の骨の IK で曲げる。指は手の形（[HandShapes]。一人称ではジェスチャー 0 もグー）、無ければ待機のモーションの最初の姿勢にし、叩くあいだはグーへ寄せる。
 * 出す座標はカメラの空間（目が原点、+X が右、+Y が上、−Z が前。1 単位がアバターの 1 m）。大きさは描く側で決める。
 * 形はシェイプキーの初期値で作る（ギミックで変わるシェイプキーは反映しない）。
 */
class FirstPersonArm private constructor(
    private val avatar: Avatar,
    private val skinner: Skinner,
    private val rig: HumanoidRig,
    private val right: Boolean,
    private val handLocal: Array<Quat?>,
    val parts: List<Part>,
) {
    /**
     * プリミティブ 1 つ分の、腕の三角形。[indices] は [positions] の頂点の番号で、3 つで 1 枚。
     * 頂点は、元の頂点の初期姿勢の位置（シェイプキーを掛けたもの）と骨の重みを持ち、[pose] で [positions] と [normals] に変形する。
     */
    class Part internal constructor(
        val mesh: Int,
        val primitive: Int,
        internal val skin: Int,
        internal val node: Int,
        internal val joints: IntArray?,
        internal val weights: FloatArray?,
        internal val restPositions: FloatArray,
        internal val restNormals: FloatArray,
        val uvs: FloatArray,
        val indices: IntArray,
    ) {
        val positions = FloatArray(restPositions.size)
        val normals = FloatArray(restNormals.size)
        val vertexCount: Int get() = positions.size / 3
        val triangleCount: Int get() = indices.size / 3
    }

    private val upperBone = if (right) HumanBone.RIGHT_UPPER_ARM else HumanBone.LEFT_UPPER_ARM
    private val lowerBone = if (right) HumanBone.RIGHT_LOWER_ARM else HumanBone.LEFT_LOWER_ARM
    private val handBone = if (right) HumanBone.RIGHT_HAND else HumanBone.LEFT_HAND

    /**
     * 腕の置き方。向きは右腕のカメラの空間（目から見た向き。左腕は左右反転して使う）、距離は肩から手首までの、腕の長さ（上腕と前腕の和）に対する割合。
     * 手首は、目から [restDirection] へ伸ばした線の上で肩から [restReach] のところに構え、殴るときは目から [tapDirection] へ伸ばした線の上で肩から [tapReach] のところを叩く。
     * そのあいだは 2 次のベジエで、間の点は 2 つの真ん中から [lift]（腕の長さに対する割合）だけ動かしたところ。
     * [restElbowHint]・[tapElbowHint] は肘を出す向き、[restTwist]・[tapTwist] は前腕のひねり（ラジアン。前腕の軸のまわり）、[tapWristBend] は叩いたときに手首を手のひらの側へ曲げる角度（ラジアン）
     *
     * 初期値では、ふだんの手首は画面の (0.55, −0.72)（縦の視野 70°・16:9 で −1〜1）に来て、前腕は右下から照準のほうへ斜めに伸びる。
     * 叩くところは画面の (0.12, −0.22)、間の点は腕の長さの 0.18 倍上・0.05 倍手前。2026-12-26 にユーザーが絵で選んだ形（設計書「一人称の腕」）
     */
    data class Tuning(
        val restDirection: Vec3 = Vec3(0.685f, -0.504f, -1f).normalized(),
        val restReach: Float = 0.75f,
        val restElbowHint: Vec3 = Vec3(1f, -0.4f, 0.2f).normalized(),
        val restTwist: Float = Math.toRadians(80.0).toFloat(),
        val tapDirection: Vec3 = Vec3(0.149f, -0.154f, -1f).normalized(),
        val tapReach: Float = 0.9f,
        val lift: Vec3 = Vec3(0f, 0.18f, 0.05f),
        val tapElbowHint: Vec3 = Vec3(0.9f, -0.3f, 0f).normalized(),
        val tapTwist: Float = Math.toRadians(40.0).toFloat(),
        val tapWristBend: Float = Math.toRadians(40.0).toFloat(),
    )

    var tuning = Tuning()

    /** T ポーズの肩（上腕の骨の付け根。モデル空間）。腕より上の骨は T ポーズのまま動かさない */
    private val shoulderAt = rig.tposePosition(upperBone)!!
    private val upperLength = (rig.tposePosition(lowerBone)!! - shoulderAt).length()
    private val lowerLength = (rig.tposePosition(handBone)!! - rig.tposePosition(lowerBone)!!).length()

    /** 上腕と前腕の長さの和（m） */
    internal val reach = upperLength + lowerLength
    private val world = Array(HumanBone.entries.size) { Quat.IDENTITY }
    private val blended = FloatArray(16)
    private val mixedFingers = arrayOfNulls<Quat>(HumanBone.entries.size)

    /** 最後の [pose] での肩・肘・手首の骨の位置（カメラの空間） */
    var shoulder = Vec3.ZERO
        private set
    var elbow = Vec3.ZERO
        private set
    var wrist = Vec3.ZERO
        private set

    /**
     * 腕を曲げて [Part.positions] と [Part.normals] を作る。[eyeHeight] はアバターのモデルの中での目（カメラ）の高さ（m）で、目は足元の真上にある。
     * [swing] は殴る動きの進み具合（0〜1。Minecraft の attackAnim）。進み具合を k = sin(√swing·π) にして（初めの 4 分の 1 で 1 になり、残りで 0 へ戻る。
     * バニラの腕を振る角度と同じ）、手首を構えから叩くところへ k で寄せる。手首は k³ で手のひらの側へ曲げ、指は k の 1.5 倍でグーへ寄せる。
     * [fingers] は手の形の指（[HandShapes.firstPersonFingers]）。入っている骨は、待機のモーションの代わりにそれを使う。[fist] はグーの指（[HandShapes.firstPersonFist]）
     */
    fun pose(eyeHeight: Float, swing: Float, fingers: Array<Quat?>? = null, fist: Array<Quat?>? = null) {
        val t = tuning
        val s = toView(shoulderAt, eyeHeight)
        val rest = reachAlong(s, mirror(t.restDirection.normalized()), t.restReach * reach)
        val tap = reachAlong(s, mirror(t.tapDirection.normalized()), t.tapReach * reach)
        val lift = (rest + tap) * 0.5f + mirror(t.lift) * reach
        val k = sin(sqrt(swing.coerceIn(0f, 1f)) * PI.toFloat())
        val wrist = rest * ((1f - k) * (1f - k)) + lift * (2f * (1f - k) * k) + tap * (k * k)
        val hint = (mirror(t.restElbowHint.normalized()) * (1f - k) + mirror(t.tapElbowHint.normalized()) * k).normalized()
        val bend = Quat.axisAngle(Z_AXIS, (if (right) 1f else -1f) * t.tapWristBend * k * k * k)
        solve(eyeHeight, wrist, hint, t.restTwist + (t.tapTwist - t.restTwist) * k, bend, fingersToward(fingers, fist, k * FIST_SPEED))
    }

    /** 指を [fingers]（null なら待機のモーション）から [fist] へ [w] だけ寄せる。[fist] に無い骨は [fingers] のまま */
    private fun fingersToward(fingers: Array<Quat?>?, fist: Array<Quat?>?, w: Float): Array<Quat?>? {
        if (fist == null || w <= 0f) return fingers
        for (i in mixedFingers.indices) {
            val q = fist[i]
            mixedFingers[i] = if (q == null) fingers?.get(i) else Quat.slerp(fingers?.get(i) ?: handLocal[i] ?: Quat.IDENTITY, q, w.coerceAtMost(1f))
        }
        return mixedFingers
    }

    /**
     * 手首を [target]（カメラの空間）に置いて腕を曲げ、頂点を変形する。肘は肩と手首を結ぶ線から [elbowHint] の側へ出し、前腕は [twist]（ラジアン）ひねる。
     * 手首は [hand]（T ポーズが基準の、前腕に対する回転。単位回転なら前腕の延長にまっすぐ。手のひらの側へ曲げるのは Z のまわりで、右手は正・左手は負）、
     * 指は [fingers]（[pose] と同じ）にする
     */
    internal fun solve(eyeHeight: Float, target: Vec3, elbowHint: Vec3, twist: Float, hand: Quat, fingers: Array<Quat?>?) {
        val s = toView(shoulderAt, eyeHeight)
        // 2 本の骨の IK。肘は肩と手首を結ぶ線から elbowHint の側へ出す
        val u = (target - s).normalized()
        val d = (target - s).length().coerceIn(abs(upperLength - lowerLength) + 1e-4f, reach - 1e-4f)
        val along = (upperLength * upperLength - lowerLength * lowerLength + d * d) / (2f * d)
        val off = sqrt((upperLength * upperLength - along * along).coerceAtLeast(0f))
        val hint = perpendicular(elbowHint, u)
        val e = s + u * along + hint * off
        val w = s + u * d
        val d1 = (e - s).normalized()
        val d2 = (w - e).normalized()
        // 前腕が曲がっていく向き（上腕に直交）。腕がまっすぐでも決まるよう、肘を出した向きの反対から取る
        val bend = perpendicular(-hint, d1)
        val theta = acos(d1.dot(d2).coerceIn(-1f, 1f))

        // T ポーズの腕は ±X へ伸び、肘で前（+Z）へ曲がる。上腕はその ±X を d1 へ、+Z を bend へ向ける
        val a = toModel(d1)
        val b = toModel(bend)
        val upper = if (right) basis(-a, a.cross(b), b) else basis(a, b.cross(a), b)
        val lower = (Quat.axisAngle(Y_AXIS, if (right) theta else -theta) * Quat.axisAngle(X_AXIS, twist)).normalized()
        for (bone in HumanBone.entries) {
            val local = when (bone) {
                upperBone -> upper
                lowerBone -> lower
                handBone -> hand
                else -> fingers?.get(bone.ordinal) ?: handLocal[bone.ordinal] ?: Quat.IDENTITY
            }
            val parent = HumanBone.PARENT[bone]
            world[bone.ordinal] = (if (parent == null) local else world[parent.ordinal] * local).normalized()
        }
        skinner.resetToRest()
        rig.poseNormalized(world)
        skinner.update()
        shoulder = toView(skinner.globals[avatar.humanoid[upperBone]].translation(), eyeHeight)
        elbow = toView(skinner.globals[avatar.humanoid[lowerBone]].translation(), eyeHeight)
        wrist = toView(skinner.globals[avatar.humanoid[handBone]].translation(), eyeHeight)
        for (part in parts) skin(part, eyeHeight)
    }

    fun emit(part: Part, sink: VertexSink) {
        val p = part.positions
        val n = part.normals
        val t = part.uvs
        for (v in part.indices) sink.vertex(p[v * 3], p[v * 3 + 1], p[v * 3 + 2], t[v * 2], t[v * 2 + 1], n[v * 3], n[v * 3 + 1], n[v * 3 + 2])
    }

    /** 頂点を骨で変形し、カメラの空間へ直す（Skinner.skin と同じ計算を、腕の頂点だけに行う） */
    private fun skin(part: Part, eyeHeight: Float) {
        val m = blended
        val matrices = if (part.skin >= 0) skinner.jointMatrices[part.skin] else null
        val joints = part.joints
        val weights = part.weights
        val skinned = matrices != null && joints != null && weights != null
        if (!skinned) skinner.globals[part.node].m.copyInto(m)
        val p = part.restPositions
        val n = part.restNormals
        for (v in 0 until part.vertexCount) {
            val o = v * 3
            if (skinned) {
                java.util.Arrays.fill(m, 0f)
                for (k in 0 until 4) {
                    val wt = weights!![v * 4 + k]
                    if (wt == 0f) continue
                    val jm = matrices!![joints!![v * 4 + k]].m
                    for (i in 0 until 16) m[i] += jm[i] * wt
                }
            }
            val x = p[o]; val y = p[o + 1]; val z = p[o + 2]
            val nx = n[o]; val ny = n[o + 1]; val nz = n[o + 2]
            part.positions[o] = -(m[0] * x + m[4] * y + m[8] * z + m[12])
            part.positions[o + 1] = m[1] * x + m[5] * y + m[9] * z + m[13] - eyeHeight
            part.positions[o + 2] = -(m[2] * x + m[6] * y + m[10] * z + m[14])
            var rx = m[0] * nx + m[4] * ny + m[8] * nz
            var ry = m[1] * nx + m[5] * ny + m[9] * nz
            var rz = m[2] * nx + m[6] * ny + m[10] * nz
            val len = sqrt(rx * rx + ry * ry + rz * rz)
            if (len > 1e-6f) { rx /= len; ry /= len; rz /= len }
            part.normals[o] = -rx; part.normals[o + 1] = ry; part.normals[o + 2] = -rz
        }
    }

    /** 右腕の向きを、左腕なら左右反転する */
    private fun mirror(v: Vec3) = if (right) v else Vec3(-v.x, v.y, v.z)

    companion object {
        /** 腕の頂点とみなす、上腕とその下のノードへの重みの合計 */
        const val ARM_WEIGHT = 0.5f

        /** 叩くとき、指をグーへ寄せる速さ（手首の進み具合の何倍か。1.5 なら 3 分の 2 で握りきる） */
        const val FIST_SPEED = 1.5f

        private val X_AXIS = Vec3(1f, 0f, 0f)
        private val Y_AXIS = Vec3(0f, 1f, 0f)
        private val Z_AXIS = Vec3(0f, 0f, 1f)

        /** 指を、アバター自身の待機のモーション（無ければ同梱のもの）の最初の姿勢にして作る。上腕・前腕・手の骨のどれかが無ければ null */
        fun build(avatar: Avatar, right: Boolean): FirstPersonArm? {
            val skinner = Skinner(avatar)
            val rig = HumanoidRig(avatar, skinner)
            return build(avatar, skinner, rig, right, MotionLibrary.builtIn.withAvatar(avatar.motions, rig)[MotionSlot.IDLE])
        }

        /** [idle] の時刻 0 の姿勢で指を曲げる腕を作る（手首は使わず、まっすぐにする）。[skinner] と [rig] は腕を曲げるのに使い続ける */
        fun build(avatar: Avatar, skinner: Skinner, rig: HumanoidRig, right: Boolean, idle: MotionTrack?): FirstPersonArm? {
            val upper = if (right) HumanBone.RIGHT_UPPER_ARM else HumanBone.LEFT_UPPER_ARM
            val lower = if (right) HumanBone.RIGHT_LOWER_ARM else HumanBone.LEFT_LOWER_ARM
            val hand = if (right) HumanBone.RIGHT_HAND else HumanBone.LEFT_HAND
            val s = rig.tposePosition(upper) ?: return null
            val e = rig.tposePosition(lower) ?: return null
            val w = rig.tposePosition(hand) ?: return null
            if ((e - s).length() < 1e-3f || (w - e).length() < 1e-3f) return null

            // 上腕とその下のノード
            val inArm = BooleanArray(avatar.nodes.size)
            val stack = ArrayDeque<Int>()
            stack.add(avatar.humanoid[upper])
            while (stack.isNotEmpty()) {
                val i = stack.removeLast()
                inArm[i] = true
                for (c in avatar.nodes[i].children) stack.add(c)
            }
            val handLocal = Array(HumanBone.entries.size) { i ->
                val b = HumanBone.entries[i]
                if (idle != null && b != hand && isUnder(b, hand)) idle.rotation(b, 0f) else null
            }

            val morphs = FloatArray(avatar.morphCount).also { out -> for (m in avatar.meshes) m.morphWeights.copyInto(out, m.firstMorph) }
            val parts = ArrayList<Part>()
            for ((mi, mesh) in avatar.meshes.withIndex()) {
                val skin = if (mesh.skin >= 0) avatar.skins[mesh.skin] else null
                for ((k, prim) in mesh.primitives.withIndex()) {
                    val n = prim.vertexCount
                    val joints = prim.joints
                    val weights = prim.weights
                    val skinned = skin != null && joints != null && weights != null
                    val arm = BooleanArray(n)
                    if (!skinned) {
                        if (!inArm[mesh.node]) continue
                        arm.fill(true)
                    } else {
                        for (v in 0 until n) {
                            var sum = 0f
                            for (q in 0 until 4) {
                                val wt = weights!![v * 4 + q]
                                if (wt != 0f && inArm[skin!!.joints[joints!![v * 4 + q]]]) sum += wt
                            }
                            arm[v] = sum >= ARM_WEIGHT
                        }
                    }
                    val idx = prim.indices
                    val tris = (0 until idx.size / 3).filter { t -> arm[idx[t * 3]] && arm[idx[t * 3 + 1]] && arm[idx[t * 3 + 2]] }
                    if (tris.isEmpty()) continue

                    // 使う頂点だけを、元の順に詰め直す
                    val renumber = IntArray(n) { -1 }
                    var count = 0
                    for (t in tris) for (c in 0 until 3) {
                        val v = idx[t * 3 + c]
                        if (renumber[v] < 0) renumber[v] = count++
                    }
                    val source = IntArray(count)
                    for (v in 0 until n) if (renumber[v] >= 0) source[renumber[v]] = v
                    val active = prim.morphs.indices.filter { morphs.getOrElse(mesh.firstMorph + it) { 0f } != 0f }
                    val pos = FloatArray(count * 3)
                    val nrm = FloatArray(count * 3)
                    val uv = FloatArray(count * 2)
                    val vj = if (skinned) IntArray(count * 4) else null
                    val vw = if (skinned) FloatArray(count * 4) else null
                    for ((i, v) in source.withIndex()) {
                        for (c in 0 until 3) {
                            var p = prim.positions[v * 3 + c]
                            var q = prim.normals[v * 3 + c]
                            for (mk in active) {
                                val wt = morphs[mesh.firstMorph + mk]
                                val target = prim.morphs[mk]
                                p += target.positions[v * 3 + c] * wt
                                target.normals?.let { q += it[v * 3 + c] * wt }
                            }
                            pos[i * 3 + c] = p
                            nrm[i * 3 + c] = q
                        }
                        uv[i * 2] = prim.uv0[v * 2]; uv[i * 2 + 1] = prim.uv0[v * 2 + 1]
                        if (vj != null && vw != null) {
                            joints!!.copyInto(vj, i * 4, v * 4, v * 4 + 4)
                            weights!!.copyInto(vw, i * 4, v * 4, v * 4 + 4)
                        }
                    }
                    val indices = IntArray(tris.size * 3) { renumber[idx[tris[it / 3] * 3 + it % 3]] }
                    parts += Part(mi, mesh.firstPrimitive + k, if (skinned) mesh.skin else -1, mesh.node, vj, vw, pos, nrm, uv, indices)
                }
            }
            return FirstPersonArm(avatar, skinner, rig, right, handLocal, parts)
        }

        /** モデル空間（+X が左、+Z が前）の点を、目を原点にしたカメラの空間（+X が右、−Z が前）へ */
        private fun toView(p: Vec3, eyeHeight: Float) = Vec3(-p.x, p.y - eyeHeight, -p.z)

        /** カメラの空間の向きをモデル空間へ（Y のまわりに半回転するだけなので、逆も同じ形） */
        private fun toModel(v: Vec3) = Vec3(-v.x, v.y, -v.z)

        /** 目から [dir] へ伸ばした線の上で、[from] からの距離が [distance] の点（前の側）。届かなければ [from] から [dir] へ [distance] 進んだ点 */
        private fun reachAlong(from: Vec3, dir: Vec3, distance: Float): Vec3 {
            val k = dir.dot(from)
            val disc = k * k - from.dot(from) + distance * distance
            if (disc < 0f) return from + dir * distance
            val t = k + sqrt(disc)
            return if (t > 0f) dir * t else from + dir * distance
        }

        /** [v] の [axis]（単位ベクトル）に直交する成分の向き。平行なら、ほかの軸から取る */
        private fun perpendicular(v: Vec3, axis: Vec3): Vec3 {
            val p = v - axis * v.dot(axis)
            if (p.length() > 1e-5f) return p.normalized()
            val other = if (abs(axis.y) < 0.9f) Vec3(0f, 1f, 0f) else Vec3(1f, 0f, 0f)
            return (other - axis * other.dot(axis)).normalized()
        }

        /** 軸 X・Y・Z をそれぞれ [x]・[y]・[z]（正規直交）へ向ける回転 */
        private fun basis(x: Vec3, y: Vec3, z: Vec3): Quat =
            Mat4(floatArrayOf(x.x, x.y, x.z, 0f, y.x, y.y, y.z, 0f, z.x, z.y, z.z, 0f, 0f, 0f, 0f, 1f)).rotation()

        /** [bone] が [root] か、決まった親子関係で [root] の下にあるか */
        private fun isUnder(bone: HumanBone, root: HumanBone): Boolean {
            var b: HumanBone? = bone
            while (b != null) {
                if (b == root) return true
                b = HumanBone.PARENT[b]
            }
            return false
        }
    }
}
