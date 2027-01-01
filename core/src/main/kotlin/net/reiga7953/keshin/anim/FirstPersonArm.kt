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
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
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
 * 柄のある持ち物を持つときは、バニラが描く持ち物の柄を拳の穴に通して握り、手首・前腕・肘ができるだけ楽な形になるように腕を置く（[holdItem]）。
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
     * [holdElbowHint] は、持ち物を握るとき（[holdItem]）に肘を出したい向き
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
        val holdElbowHint: Vec3 = Vec3(1f, -0.6f, 0f).normalized(),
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
        val (upper, lower) = bend(eyeHeight, target, elbowHint, twist)
        place(eyeHeight, upper, lower, hand, fingers, 1f)
    }

    /**
     * 柄のある持ち物を握らせる。[sprite] は持ち物の絵の空間（item/generated の形。絵が x・y とも 0〜1 の正方形で、厚みの真ん中が z = 0.5。柄の端が左下で頭が右上）から
     * カメラの空間（1 単位が 1 ブロック）への変換、[scale] はアバターを描く倍率（アバターの 1 m が何ブロックか）、[fingers] は握る手の指（グー）。
     * 握る点は絵の ([GRIP_UV], [GRIP_UV]) の厚みの真ん中、柄の向きは絵の右上から左下へ、面の向きは絵の +Z として [holdHandle] で握らせ、肘は [Tuning.holdElbowHint] の側へ出したい側にする
     */
    fun holdItem(eyeHeight: Float, sprite: Mat4, scale: Float, fingers: Array<Quat?>?) {
        val grip = sprite.transformPoint(Vec3(GRIP_UV, GRIP_UV, 0.5f)) * (1f / scale)
        val handle = sprite.transformDir(Vec3(-1f, -1f, 0f)).normalized()
        val face = sprite.transformDir(Vec3(0f, 0f, 1f)).normalized()
        holdHandle(eyeHeight, grip, handle, face, tuning.holdElbowHint, fingers)
    }

    /**
     * 持ち物の柄を握らせる。[grip] は握る点、[handle] は柄の向き（持ち物の頭から柄の端へ）、[face] は持ち物の絵の面の向き（絵の +Z）で、どれもカメラの空間（実際に描かれる位置と向きのまま）。
     * 指を [fingers]（グー）にしたときの拳の穴（[fistHole]）の真ん中を握る点に、穴の向き（人差し指の付け根から小指の付け根へ）を柄の向きに合わせ、柄のまわりは絵の面から [HOLD_ROLL] 回す
     * （持ち物に対して手は動かない）。バニラの左手の持ち物は、右手の持ち物を左右反転して表と裏を入れ替えた形（item/handheld の左手の置き方を ItemTransform.apply が左右反転して使うため）なので、
     * 左手は π − [HOLD_ROLL] 回す（右手を左右反転した握り方になる）。肘を出す側と、肩から手首までの距離（目を中心に腕ごと大きさを変えて変える。画面の上の見え方は変わらない）は、
     * 肘を出す側 [SIDE_STEPS] 通り × 距離 [REACH_STEPS] + 1 通り（腕の長さの [MIN_REACH]〜[MAX_REACH] 倍）を試してから、いちばん良いもののまわりを刻みを半分にしながら [REFINE_ROUNDS] 回詰めて、
     * [HoldTry.cost] がいちばん小さいものにする。[elbowHint] は肘を出したい側（右腕のカメラの空間。左腕は左右反転する）。腕は [hold] で曲げる
     */
    internal fun holdHandle(eyeHeight: Float, grip: Vec3, handle: Vec3, face: Vec3, elbowHint: Vec3, fingers: Array<Quat?>?) {
        val hole = fistHole(fingers)
        val roll = if (right) HOLD_ROLL else PI.toFloat() - HOLD_ROLL
        fun attempt(side: Float, ratio: Float) = tryHold(eyeHeight, grip, handle, face, roll, elbowHint, hole, side, ratio)
        var best = attempt(0f, HOLD_REACH)
        for (i in 0 until SIDE_STEPS) for (j in 0..REACH_STEPS) {
            val t = attempt(-PI.toFloat() + i * 2f * PI.toFloat() / SIDE_STEPS, MIN_REACH + (MAX_REACH - MIN_REACH) * j / REACH_STEPS)
            if (t.cost < best.cost) best = t
        }
        var ds = PI.toFloat() / SIDE_STEPS
        var dr = (MAX_REACH - MIN_REACH) / REACH_STEPS * 0.5f
        repeat(REFINE_ROUNDS) {
            val center = best
            for (i in -1..1) for (j in -1..1) {
                if (i == 0 && j == 0) continue
                val t = attempt(center.side + i * ds, (center.reachRatio + j * dr).coerceIn(MIN_REACH, MAX_REACH))
                if (t.cost < best.cost) best = t
            }
            ds *= 0.5f
            dr *= 0.5f
        }
        hold(eyeHeight, best.handWorld, best.handAt, grip, best.hint, fingers, best.reachRatio)
        heldFist = wrist + toModel(best.handWorld.rotate(hole.offset)) * heldScale
    }

    /**
     * 握り方を 1 つ試した結果。[side] は肘を出す側（肩と手首を結ぶ線のまわりの、出したい側からの角度）、[reachRatio] は肩から手首までの距離（腕の長さに対する割合）、
     * [handWorld]・[handAt]・[hint] は [hold] に渡す手の骨の回転・手の骨の付け根・肘を出す向き（カメラの空間）、[elbow]・[wrist] は肘と手首（カメラの空間。大きさを変える前）。
     * [flex] は手首を手のひらの側へ曲げる角度（負なら甲の側）、[deviation] は親指の側へ曲げる角度（負なら小指の側）、[twist] は前腕のひねり（親指が肘の曲がる側を向く中間位から）で、角度はどれもラジアン。
     * [cost] は楽な姿勢からの外れ具合（[tryHold]）
     */
    internal class HoldTry(
        val side: Float, val reachRatio: Float, val handWorld: Quat, val handAt: Vec3, val hint: Vec3, val elbow: Vec3, val wrist: Vec3,
        val flex: Float, val deviation: Float, val twist: Float, val cost: Float,
    )

    /**
     * 柄のまわりに手を絵の面から [roll] 回して握り、肘を [side]（肩と手首を結ぶ線のまわりの、出したい側 [elbowHint] からの角度）の側へ出し、
     * 肩から手首までを腕の長さの [reachRatio] 倍にしたときの腕を求める（頂点は変形しない）。ほかの引数は [holdHandle] と同じで、[hole] は [fistHole]。
     * コストは、次のそれぞれを楽な幅で割って 2 乗した和: 手首の曲がり（手のひらの側 [FLEX_EASE]・甲の側 [EXTEND_EASE]・親指の側 [RADIAL_EASE]・小指の側 [ULNAR_EASE]）、
     * 前腕のひねりの [FREE_TWIST] を超えた分（[TWIST_EASE]）、肘を出したい側からのずれ（[SIDE_EASE]）、肩から手首までの距離の [HOLD_REACH] との差（[REACH_EASE]）、
     * 肘が、肩より上腕の長さの [ELBOW_DROP] 倍下がった所より上へ出た分（上腕の長さの [RAISE_EASE] 倍）
     */
    internal fun tryHold(eyeHeight: Float, grip: Vec3, handle: Vec3, face: Vec3, roll: Float, elbowHint: Vec3, hole: FistHole, side: Float, reachRatio: Float): HoldTry {
        val s = toView(shoulderAt, eyeHeight)
        val a = hole.axis
        val b = perpendicular(hole.toWrist, a)
        val ta = toModel(handle).normalized()
        val e1 = perpendicular(toModel(face), ta)
        val tb = e1 * cos(roll) + ta.cross(e1) * sin(roll)
        val handWorld = (basis(ta, tb, ta.cross(tb)) * basis(a, b, a.cross(b)).conjugate()).normalized()
        val handAt = grip - toModel(handWorld.rotate(hole.offset))
        val target = holdTarget(handAt, grip, holdScale(s, handAt, grip, reachRatio))
        val u = (target - s).normalized()
        val preferred = perpendicular(mirror(elbowHint), u)
        val turn = wrapAngle(side)
        val hint = preferred * cos(turn) + u.cross(preferred) * sin(turn)
        val (upper, bent) = bend(eyeHeight, target, hint, 0f)
        val q = ((upper * bent).conjugate() * handWorld).normalized()
        val elbow = s + toModel(upper.rotate(if (right) -X_AXIS else X_AXIS)) * upperLength
        val flex = flexOf(q)
        val deviation = deviationOf(q)
        val twist = twistOf(q)
        val raise = max(0f, elbow.y - (s.y - ELBOW_DROP * upperLength)) / (RAISE_EASE * upperLength)
        fun sq(v: Float) = v * v
        val cost = sq(flex / (if (flex > 0f) FLEX_EASE else EXTEND_EASE)) + sq(deviation / (if (deviation > 0f) RADIAL_EASE else ULNAR_EASE)) +
            sq(max(0f, abs(twist) - FREE_TWIST) / TWIST_EASE) + sq(turn / SIDE_EASE) + sq((reachRatio - HOLD_REACH) / REACH_EASE) + sq(raise)
        return HoldTry(turn, reachRatio, handWorld, handAt, hint, elbow, target, flex, deviation, twist, cost)
    }

    /** 拳の穴。T ポーズで指だけを曲げたときの、手の骨の付け根から穴の真ん中への [offset]、穴の向き [axis]、穴の真ん中から手首への向き [toWrist]（どれもモデル空間） */
    internal class FistHole(val offset: Vec3, val axis: Vec3, val toWrist: Vec3)

    /**
     * 指を [fingers] にしたときの拳の穴（T ポーズの腕で、モデル空間）。真ん中は [ItemAnchors.fistCenter]（中指の付け根・中の関節・先の関節と、手の骨の付け根と中指の付け根の真ん中（手のひら）の平均。
     * 指の骨が無ければ、手首から前腕の向きに前腕の長さの 0.4 倍の所）。向きは人差し指の付け根から小指の付け根へで、指の骨が無ければモデルの後ろ（−Z。右手も左手も T ポーズの親指は前）
     */
    internal fun fistHole(fingers: Array<Quat?>?): FistHole {
        for (bone in HumanBone.entries) {
            val local = when (bone) {
                upperBone, lowerBone, handBone -> Quat.IDENTITY
                else -> fingers?.get(bone.ordinal) ?: handLocal[bone.ordinal] ?: Quat.IDENTITY
            }
            val parent = HumanBone.PARENT[bone]
            world[bone.ordinal] = (if (parent == null) local else world[parent.ordinal] * local).normalized()
        }
        skinner.resetToRest()
        rig.poseNormalized(world)
        skinner.update()
        fun at(b: HumanBone) = avatar.humanoid[b].takeIf { it >= 0 }?.let { skinner.globals[it].translation() }
        val hand = at(handBone)!!
        val r = right
        val center = ItemAnchors.fistCenter(
            hand,
            at(if (r) HumanBone.RIGHT_MIDDLE_PROXIMAL else HumanBone.LEFT_MIDDLE_PROXIMAL),
            at(if (r) HumanBone.RIGHT_MIDDLE_INTERMEDIATE else HumanBone.LEFT_MIDDLE_INTERMEDIATE),
            at(if (r) HumanBone.RIGHT_MIDDLE_DISTAL else HumanBone.LEFT_MIDDLE_DISTAL),
            (hand - at(lowerBone)!!).normalized(),
            lowerLength,
        )
        val index = at(if (r) HumanBone.RIGHT_INDEX_PROXIMAL else HumanBone.LEFT_INDEX_PROXIMAL)
        val little = at(if (r) HumanBone.RIGHT_LITTLE_PROXIMAL else HumanBone.LEFT_LITTLE_PROXIMAL)
        val axis = if (index != null && little != null && (little - index).length() > 1e-4f) (little - index).normalized() else Vec3(0f, 0f, -1f)
        return FistHole(center - hand, axis, (hand - center).normalized())
    }

    /**
     * 手の骨を [handWorld]（T ポーズが基準のモデル空間の回転）、手の骨の付け根を [handAt]（カメラの空間）にして、本当の肩から腕を曲げて握らせる。指は [fingers]（[pose] と同じ）。
     * [handAt] が腕の届かない所なら、目を中心に腕ごと f 倍に大きくして届かせる（目を中心に大きくしても画面の上の見え方は変わらない）。
     * 大きくすると手も大きくなるので、握る点 [grip]（カメラの空間。同じ大きさの手なら [handAt] から手と一緒に動く点）が動かないよう、手首は grip − f·(grip − handAt) に置く。
     * f は、そのときの手首を f で割った点（実際に腕を曲げて届かせる点）が肩から腕の長さの [reachRatio] 倍になる値（[holdScale]）。
     * 肘は [elbowHint]（この腕のカメラの空間）の側へ出し、手首の回転のうち前腕の軸のまわりの分は前腕のひねりに回す
     */
    internal fun hold(eyeHeight: Float, handWorld: Quat, handAt: Vec3, grip: Vec3, elbowHint: Vec3, fingers: Array<Quat?>?, reachRatio: Float) {
        val s = toView(shoulderAt, eyeHeight)
        val scale = holdScale(s, handAt, grip, reachRatio)
        heldScale = scale
        val target = holdTarget(handAt, grip, scale)
        val (upper, bent) = bend(eyeHeight, target, elbowHint, 0f)
        val q = ((upper * bent).conjugate() * handWorld).normalized()
        // 手首の回転 q を、前腕の軸（T ポーズの X）のまわりのひねりと、それ以外（手首の曲がり）に分ける
        val twist = Quat(q.x, 0f, 0f, q.w).normalized()
        heldWristBend = wristBendOf(q)
        heldFlex = flexOf(q)
        heldDeviation = deviationOf(q)
        heldTwist = twistOf(q)
        place(eyeHeight, upper, (bent * twist).normalized(), (twist.conjugate() * q).normalized(), fingers, scale)
    }

    /** 最後に [hold] で握らせたときの手首の曲がり（向きを問わない角度と、[HoldTry] と同じ手のひらの側・親指の側の分）と前腕のひねり（ラジアン） */
    internal var heldWristBend = 0f
        private set
    internal var heldFlex = 0f
        private set
    internal var heldDeviation = 0f
        private set
    internal var heldTwist = 0f
        private set

    /** 最後に [hold] で握らせたときの、腕を大きくした倍率と、[holdHandle] で握らせたときの拳の穴の真ん中（カメラの空間。握る点に来る） */
    internal var heldScale = 1f
        private set
    internal var heldFist = Vec3.ZERO
        private set

    /** 手首の回転 [q]（前腕に対する、T ポーズが基準の回転）から前腕の軸のまわりのひねりを除いた曲がりのうち、手のひらの側へ曲げる角度（負なら甲の側） */
    private fun flexOf(q: Quat): Float {
        val r = (Quat(q.x, 0f, 0f, q.w).normalized().conjugate() * q).normalized()
        return (if (right) 1f else -1f) * 2f * atan2(r.z, r.w)
    }

    /** [flexOf] と同じ曲がりのうち、親指の側へ曲げる角度（負なら小指の側） */
    private fun deviationOf(q: Quat): Float {
        val r = (Quat(q.x, 0f, 0f, q.w).normalized().conjugate() * q).normalized()
        return (if (right) 1f else -1f) * 2f * atan2(r.y, r.w)
    }

    /** [hold] で腕を大きくする倍率（肩が [s] のとき）。手首が肩から腕の長さの [ratio] 倍になる値を、[MIN_HOLD_SCALE]〜[MAX_HOLD_SCALE] で二分法で求める（倍率が大きいほど手首は肩に近づく） */
    private fun holdScale(s: Vec3, handAt: Vec3, grip: Vec3, ratio: Float): Float {
        val want = ratio * reach
        fun far(f: Float) = (holdTarget(handAt, grip, f) - s).length() > want
        if (!far(MIN_HOLD_SCALE)) return MIN_HOLD_SCALE
        if (far(MAX_HOLD_SCALE)) return MAX_HOLD_SCALE
        var lo = MIN_HOLD_SCALE
        var hi = MAX_HOLD_SCALE
        repeat(24) {
            val mid = sqrt(lo * hi)
            if (far(mid)) lo = mid else hi = mid
        }
        return hi
    }

    /** 手首を [target]（カメラの空間）に置く上腕と前腕のローカルの回転（T ポーズが基準）。肘は肩と手首を結ぶ線から [elbowHint] の側へ出し、前腕は [twist] ひねる */
    private fun bend(eyeHeight: Float, target: Vec3, elbowHint: Vec3, twist: Float): Pair<Quat, Quat> {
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
        return upper to lower
    }

    /** 上腕・前腕・手首の骨のローカルの回転（T ポーズが基準）で腕を曲げ、頂点を変形する。カメラの空間の頂点は、目を中心に [scale] 倍する */
    private fun place(eyeHeight: Float, upper: Quat, lower: Quat, hand: Quat, fingers: Array<Quat?>?, scale: Float) {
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
        shoulder = toView(skinner.globals[avatar.humanoid[upperBone]].translation(), eyeHeight) * scale
        elbow = toView(skinner.globals[avatar.humanoid[lowerBone]].translation(), eyeHeight) * scale
        wrist = toView(skinner.globals[avatar.humanoid[handBone]].translation(), eyeHeight) * scale
        for (part in parts) skin(part, eyeHeight, scale)
    }

    fun emit(part: Part, sink: VertexSink) {
        val p = part.positions
        val n = part.normals
        val t = part.uvs
        for (v in part.indices) sink.vertex(p[v * 3], p[v * 3 + 1], p[v * 3 + 2], t[v * 2], t[v * 2 + 1], n[v * 3], n[v * 3 + 1], n[v * 3 + 2])
    }

    /** 頂点を骨で変形し、カメラの空間へ直して目を中心に [scale] 倍する（Skinner.skin と同じ計算を、腕の頂点だけに行う） */
    private fun skin(part: Part, eyeHeight: Float, scale: Float) {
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
            part.positions[o] = -(m[0] * x + m[4] * y + m[8] * z + m[12]) * scale
            part.positions[o + 1] = (m[1] * x + m[5] * y + m[9] * z + m[13] - eyeHeight) * scale
            part.positions[o + 2] = -(m[2] * x + m[6] * y + m[10] * z + m[14]) * scale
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

        /** 持ち物を握るとき、肩から手首までのいちばん楽な距離（腕の長さに対する割合） */
        const val HOLD_REACH = 0.8f

        /** 持ち物を握る点（絵の左下の柄の端から、対角線の何割の所か）。2026-12-26 にユーザーが選んだ「柄の端を握る」 */
        const val GRIP_UV = 0.2f

        /** 持ち物を握るとき、肩から手首までの距離として試す範囲（腕の長さに対する割合） */
        const val MIN_REACH = 0.55f
        const val MAX_REACH = 0.95f

        /** 持ち物を握るとき、腕を大きくする倍率の上限 */
        const val MAX_HOLD_SCALE = 8f

        /** 持ち物を握るとき、腕を大きくする倍率の下限（1 より小さければ小さくする） */
        const val MIN_HOLD_SCALE = 0.25f

        /**
         * 柄を握る手の、柄のまわりの回し方（持ち物の絵の面から。ラジアン）。2026-12-26 に、ダイヤのつるはしを振る 1 回の各コマで肘の側と肩からの距離を選んだときの
         * コストの合計が最も小さかった値（10° おきに試した。設計書「一人称の腕」）
         */
        val HOLD_ROLL = Math.toRadians(270.0).toFloat()

        /** 柄を握るとき、肘を出す側を粗く何通り試すか（1 周を等分）、肩からの距離を何等分して試すか、そのあと何回細かく詰めるか */
        const val SIDE_STEPS = 24
        const val REACH_STEPS = 8
        const val REFINE_ROUNDS = 4

        /** 手首の曲がりの楽な幅（ラジアン。手のひらの側・甲の側・親指の側・小指の側。人が曲げられるのはおよそ 80°・70°・20°・30°） */
        val FLEX_EASE = Math.toRadians(50.0).toFloat()
        val EXTEND_EASE = Math.toRadians(45.0).toFloat()
        val RADIAL_EASE = Math.toRadians(15.0).toFloat()
        val ULNAR_EASE = Math.toRadians(25.0).toFloat()

        /** 前腕のひねりを、中間位からここまでは気にしない（ラジアン。人が回せるのは片側 80〜90° ほど）。超えた分の楽な幅は [TWIST_EASE] */
        val FREE_TWIST = Math.toRadians(60.0).toFloat()
        val TWIST_EASE = Math.toRadians(20.0).toFloat()

        /** 肘を出したい側からのずれの楽な幅（ラジアン） */
        val SIDE_EASE = Math.toRadians(90.0).toFloat()

        /** 肩から手首までの距離の、[HOLD_REACH] からの楽な幅（腕の長さに対する割合） */
        const val REACH_EASE = 0.22f

        /** 肘は肩より上腕の長さのこの倍だけ下げておき、それより上へ出た分の楽な幅は上腕の長さの [RAISE_EASE] 倍 */
        const val ELBOW_DROP = 0.15f
        const val RAISE_EASE = 0.1f

        private val X_AXIS = Vec3(1f, 0f, 0f)
        private val Y_AXIS = Vec3(0f, 1f, 0f)
        private val Z_AXIS = Vec3(0f, 0f, 1f)

        /** [hold] で腕を [f] 倍に大きくするとき、実際に腕を曲げて届かせる手首の位置 */
        private fun holdTarget(handAt: Vec3, grip: Vec3, f: Float) = (grip + (handAt - grip) * f) * (1f / f)

        /** 手首の回転 [q]（前腕に対する、T ポーズが基準の回転）の、前腕の軸（X）のまわりのひねりを除いた曲がりの角度 */
        private fun wristBendOf(q: Quat) = acos(q.rotate(X_AXIS).x.coerceIn(-1f, 1f))

        /** 手首の回転 [q] のうち、前腕の軸（X）のまわりのひねりの角度（−π〜π） */
        private fun twistOf(q: Quat) = wrapAngle(2f * atan2(q.x, q.w))

        /** 角度を −π〜π に直す */
        private fun wrapAngle(a: Float): Float {
            var t = a
            while (t > PI) t -= 2f * PI.toFloat()
            while (t < -PI) t += 2f * PI.toFloat()
            return t
        }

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
                        prim.positions.copyInto(pos, i * 3, v * 3, v * 3 + 3)
                        prim.normals.copyInto(nrm, i * 3, v * 3, v * 3 + 3)
                        uv[i * 2] = prim.uv0[v * 2]; uv[i * 2 + 1] = prim.uv0[v * 2 + 1]
                        if (vj != null && vw != null) {
                            joints!!.copyInto(vj, i * 4, v * 4, v * 4 + 4)
                            weights!!.copyInto(vw, i * 4, v * 4, v * 4 + 4)
                        }
                    }
                    // シェイプキーは、差分を持つ頂点のうち腕に使うものだけに、シェイプキーの番号の順に足す
                    for (mk in active) {
                        val wt = morphs[mesh.firstMorph + mk]
                        val target = prim.morphs[mk]
                        val tn = target.normals
                        for ((j, v) in target.vertices.withIndex()) {
                            val i = renumber[v]
                            if (i < 0) continue
                            for (c in 0 until 3) {
                                pos[i * 3 + c] += target.positions[j * 3 + c] * wt
                                if (tn != null) nrm[i * 3 + c] += tn[j * 3 + c] * wt
                            }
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
