package net.reiga7953.keshin.anim

import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Transform
import net.reiga7953.keshin.model.Avatar
import net.reiga7953.keshin.model.AvatarMotions
import net.reiga7953.keshin.skin.Skinner

/**
 * ジェスチャーごとの手の形（motions.json の `hand.left.0`〜`7`・`hand.right.0`〜`7`、設計書「ギミックの作り方」）。
 *
 * - 三人称（[apply]）: 体のモーションとエモートの後に、その手の指の骨のローカルの回転を手の形にする。手の形はこのアバターに当てて取り出した回転なので、そのまま置く
 * - ジェスチャーが変わったら（[set]）、そのときの指の回転から [FADE] 秒で次の手の形へ寄せる（VRChat の Gesture レイヤーの切り替えと同じ長さ）
 * - 手の形が無いジェスチャーでは、指は体のモーションのまま。手の形を 1 つも持たない手は何も変えない
 * - 持ち物を持っている手（[setHolding]）は、ジェスチャーが 0（なし）なら「グー」（ジェスチャー 1）の手の形にする。
 *   ジェスチャーそのもの（[leftGesture]・[rightGesture]。表情に使う）は変えない
 * - グーの手の形を持たない手（VRM のアバターなど）は、指の骨の T ポーズの位置からグーを作る（[FistShape]）。手・人差し指・中指・小指の付け根の骨が無ければ作らない
 * - 一人称の腕（[FirstPersonArm]）には、同じ寄せ方で T ポーズを基準にした回転を渡す（[firstPersonFingers]）。手の形が無ければ待機のモーション [idle] の最初の姿勢。
 *   一人称では、ジェスチャー 0（なし）のときもグー（ジェスチャー 1）の手の形にする（その手の形があれば）。叩くときに握る指（[firstPersonFist]）も渡す
 * - 寄せる時間は [clock]（ナノ秒）で測る。一人称のときは三人称の姿勢を計算しないので、フレームの経過時間ではなく時刻で決める
 */
class HandShapes(private val avatar: Avatar, rig: HumanoidRig, private val idle: MotionTrack?, private val clock: () -> Long = System::nanoTime) {
    private inner class Side(val left: Boolean) {
        /** アバターが持っている、この手の指の骨と、そのノード */
        val bones: List<HumanBone> = HumanBone.entries.filter { AvatarMotions.isFingerOf(it, left) && avatar.humanoid[it] >= 0 }
        val nodes = IntArray(bones.size) { avatar.humanoid[bones[it]] }

        /** ジェスチャーごとの手の形（[bones] の順のローカルの回転と、T ポーズを基準にした回転）。無ければ null */
        val local = arrayOfNulls<Array<Quat?>>(GESTURES)
        val normalized = arrayOfNulls<Array<Quat?>>(GESTURES)

        /** 手の形が無いときの一人称の指（待機のモーションの最初の姿勢） */
        val idleNormalized: Array<Quat> = Array(bones.size) { idle?.rotation(bones[it], 0f) ?: Quat.IDENTITY }

        val isEmpty: Boolean get() = local.all { it == null }

        /** 選んでいるジェスチャー */
        var gesture = 0

        /** 持ち物を持っている */
        var holding = false

        /** 今出している手の形（ジェスチャーの番号。持ち物を持っていればグーのこともある） */
        var shown = 0
        var changedAt = Long.MIN_VALUE

        /** 寄せ始めの回転。三人称は最後に [apply] で置いた回転、一人称はそのときの寄せた結果 */
        val fromLocal = arrayOfNulls<Quat>(bones.size)
        val fromNormalized = arrayOfNulls<Quat>(bones.size)

        /** 一人称の寄せ始め（一人称はジェスチャー 0 をグーにするので、三人称とは別に持つ） */
        val fromFirstPerson = arrayOfNulls<Quat>(bones.size)

        /** 最後に [apply] で置いた回転 */
        val appliedLocal = arrayOfNulls<Quat>(bones.size)

        /** 一人称の腕に渡す回転（[HumanBone] の番号ごと。この手の指だけ） */
        val firstPerson = arrayOfNulls<Quat>(HumanBone.entries.size)

        /** 一人称の腕に渡すグーの指（[HumanBone] の番号ごと。この手の指だけ） */
        val firstPersonFist = arrayOfNulls<Quat>(HumanBone.entries.size)

        fun weight(now: Long): Float {
            if (changedAt == Long.MIN_VALUE) return 1f
            return ((now - changedAt).toFloat() / FADE_NANOS).coerceIn(0f, 1f)
        }

        fun normalizedAt(k: Int, w: Float): Quat {
            val target = normalized[shown]?.get(k) ?: idleNormalized[k]
            val from = fromNormalized[k] ?: return target
            return if (w >= 1f) target else Quat.slerp(from, target, w)
        }

        /** 一人称で出す手の形。ジェスチャー 0（なし）はグー（あれば） */
        fun firstPersonShape(): Int = if (shown == 0 && normalized[FIST] != null) FIST else shown

        fun firstPersonAt(k: Int, w: Float): Quat {
            val target = normalized[firstPersonShape()]?.get(k) ?: idleNormalized[k]
            val from = fromFirstPerson[k] ?: return target
            return if (w >= 1f) target else Quat.slerp(from, target, w)
        }
    }

    private val left = Side(true)
    private val right = Side(false)
    private val sides = arrayOf(left, right)

    init {
        for (motion in avatar.motions.motions) {
            val (isLeft, g) = AvatarMotions.handOf(motion.name) ?: continue
            val side = if (isLeft) left else right
            val norm = AvatarMotionTrack.of(motion, avatar.motions.fps, MotionSlot.IDLE, rig)
            side.local[g] = Array(side.bones.size) { k -> motion.rotations[side.bones[k].ordinal]?.let { Quat(it[0], it[1], it[2], it[3]).normalized() } }
            side.normalized[g] = Array(side.bones.size) { k -> if (motion.rotations[side.bones[k].ordinal] == null) null else norm.rotation(side.bones[k], 0f) }
        }
        // グーの手の形を持たない手は、指の骨から作る
        for (side in sides) {
            if (side.local[FIST] != null || side.bones.isEmpty()) continue
            val fist = FistShape.make(rig, side.left, side.bones) ?: continue
            side.local[FIST] = fist.local
            side.normalized[FIST] = fist.normalized
        }
    }

    /** 手の形を 1 つも持たない */
    val isEmpty: Boolean get() = left.isEmpty && right.isEmpty

    /** 今のジェスチャー（0〜7） */
    val leftGesture: Int get() = left.gesture
    val rightGesture: Int get() = right.gesture

    /** ジェスチャーを変える。変わった手は、今の指の回転から [FADE] 秒で次の手の形へ寄せる */
    fun set(leftGesture: Int, rightGesture: Int) {
        val now = clock()
        left.gesture = leftGesture.coerceIn(0, GESTURES - 1)
        right.gesture = rightGesture.coerceIn(0, GESTURES - 1)
        show(left, now)
        show(right, now)
    }

    /** それぞれの手が持ち物を持っているか。持ち始め・離したときも、ジェスチャーを変えたときと同じく寄せる */
    fun setHolding(leftHolding: Boolean, rightHolding: Boolean) {
        if (left.holding == leftHolding && right.holding == rightHolding) return
        val now = clock()
        left.holding = leftHolding
        right.holding = rightHolding
        show(left, now)
        show(right, now)
    }

    /** 出す手の形を決め直す。変わったら、今の指の回転から [FADE] 秒で寄せる */
    private fun show(side: Side, now: Long) {
        val shape = if (side.gesture == 0 && side.holding && side.local[FIST] != null) FIST else side.gesture
        if (side.shown == shape) return
        val w = side.weight(now)
        for (k in side.bones.indices) {
            side.fromNormalized[k] = side.normalizedAt(k, w)
            side.fromFirstPerson[k] = side.firstPersonAt(k, w)
        }
        side.appliedLocal.copyInto(side.fromLocal)
        side.shown = shape
        side.changedAt = now
    }

    /** 三人称の姿勢: 体のモーションとエモートで置いた [skinner] の指の骨を、手の形へ寄せる */
    fun apply(skinner: Skinner) {
        val now = clock()
        for (side in sides) {
            if (side.isEmpty) continue
            val w = side.weight(now)
            val shape = side.local[side.shown]
            for (k in side.bones.indices) {
                val node = side.nodes[k]
                val cur = skinner.pose[node]
                val target = shape?.get(k) ?: cur.r
                val from = side.fromLocal[k]
                val r = if (from == null || w >= 1f) target else Quat.slerp(from, target, w)
                skinner.pose[node] = Transform(cur.t, r, cur.s)
                side.appliedLocal[k] = r
            }
        }
    }

    /**
     * 一人称の腕の指（[HumanBone] の番号ごとの、T ポーズを基準にした親に対する回転。この手の指だけが入る）。
     * ジェスチャー 0（なし）はグーにする。その手に手の形が無ければ null（腕は待機のモーションの指のまま）
     */
    fun firstPersonFingers(rightHand: Boolean): Array<Quat?>? {
        val side = if (rightHand) right else left
        if (side.isEmpty) return null
        val w = side.weight(clock())
        for (k in side.bones.indices) side.firstPerson[side.bones[k].ordinal] = side.firstPersonAt(k, w)
        return side.firstPerson
    }

    /** 一人称の腕のグーの指（[firstPersonFingers] と同じ並び。グーの手の形が書いていない骨は null）。その手にグーの手の形が無ければ null */
    fun firstPersonFist(rightHand: Boolean): Array<Quat?>? {
        val side = if (rightHand) right else left
        val fist = side.normalized[FIST] ?: return null
        for (k in side.bones.indices) side.firstPersonFist[side.bones[k].ordinal] = fist[k]
        return side.firstPersonFist
    }

    companion object {
        const val GESTURES = 8

        /** 「グー」のジェスチャー。持ち物を持っている手に使う */
        const val FIST = 1

        /** 手の形を切り替える時間（秒） */
        const val FADE = 0.1f
        private const val FADE_NANOS = FADE * 1e9f
    }
}
