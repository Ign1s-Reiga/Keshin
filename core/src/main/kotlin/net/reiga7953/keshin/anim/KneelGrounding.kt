package net.reiga7953.keshin.anim

import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * 片膝立ち（[MotionSlot.CROUCH_BOW_RIGHT]・[MotionSlot.CROUCH_BOW_LEFT]）の膝と足を、アバターの脚の長さに合わせて地面に着け直す（設計書「物を使う腕」）。
 *
 * モーションは標準の体つき（太もも・すねが脚の長さの 0.46、足首の高さ 0.08）で膝と足を地面に合わせてあるが、アバターは太ももが短く足首が高いことが多く、
 * そのままでは膝が浮き、立てる足が地面にめり込む。そこで [MotionPlayer] がモーションを混ぜて置いた姿勢（モデル空間の回転と腰のずれ）を次の順に直す:
 * 1. つく膝の関節が地面から [KNEE_UP]（脚の長さに対する割合）の高さに来るよう、腰を上下にずらす（太ももの向きはそのまま）
 * 2. つく脚のすねを、膝の曲がる軸のまわりに膝ごと回して、母指球（つま先の骨の付け根。無ければ足首から、T ポーズで真下へ足首の高さ・前へ脚の長さの [BALL_FORWARD] の所）を
 *    T ポーズでの高さへ下ろす（足とつま先もすねについて回す。回すのは [SHIN_LIMIT] まで）
 * 3. 立てる脚は、足首を T ポーズでの高さ（足の裏が立っているときと同じく地面に着く）へ、前後左右はそのままに 2 本の骨の IK で置き直す
 *    （膝はモーションの膝の側へ曲げる。足とつま先の向きは変えない）
 * どれも片膝立ちの重みの割合だけ寄せる。地面は、T ポーズで足が立っている高さ（モデル空間の y = 0 に足首と母指球が T ポーズの高さで来る所）とする
 */
internal class KneelGrounding(private val rig: HumanoidRig) {
    /** 片方の脚の骨と、T ポーズでの足首の高さ、足の骨の空間（T ポーズの向き）での足首から母指球へのずれと、母指球の T ポーズでの高さ */
    private class Leg(val upper: HumanBone, val lower: HumanBone, val foot: HumanBone, val toes: HumanBone?, val ankleY: Float, val ball: Vec3, val ballY: Float)

    private val left = leg(left = true)
    private val right = leg(left = false)
    private val pos = arrayOfNulls<Vec3>(HumanBone.entries.size)

    /** [world]（[HumanBone] の番号ごとの、T ポーズからモデル空間で回った分）の脚を直し、腰のずれ [hips] を直したものを返す。[backLeft] はつく膝が左か、[weight] は片膝立ちの重み（0..1） */
    fun apply(world: Array<Quat>, hips: Vec3, backLeft: Boolean, weight: Float): Vec3 {
        val w = weight.coerceIn(0f, 1f)
        val back = (if (backLeft) left else right) ?: return hips
        val front = (if (backLeft) right else left) ?: return hips
        rig.posedPositions(world, hips, pos)
        val knee = pos[back.lower.ordinal] ?: return hips
        val moved = hips + Vec3(0f, (KNEE_UP * rig.legLength - knee.y) * w, 0f)
        rig.posedPositions(world, moved, pos)
        lowerBall(back, world, w)
        rig.posedPositions(world, moved, pos)
        plantFoot(front, world, w)
        return moved
    }

    private fun lowerBall(leg: Leg, world: Array<Quat>, w: Float) {
        val knee = pos[leg.lower.ordinal] ?: return
        val ankle = pos[leg.foot.ordinal] ?: return
        val ball = leg.toes?.let { pos[it.ordinal] } ?: (ankle + world[leg.foot.ordinal].rotate(leg.ball))
        // すねは膝の曲がる軸（T ポーズで X）のまわりに回る。母指球の高さが ballY になる角度を、今の向きからいちばん近い所で探す:
        // v を軸のまわりに t 回すと、高さは par.y + perp.y cos t + (axis × perp).y sin t
        val axis = world[leg.lower.ordinal].rotate(X).normalized()
        val v = ball - knee
        val par = axis * v.dot(axis)
        val perp = v - par
        val side = axis.cross(perp)
        val r = sqrt(perp.y * perp.y + side.y * side.y)
        if (r < EPS) return
        val c = ((leg.ballY - knee.y - par.y) / r).coerceIn(-1f, 1f)
        val phi = atan2(side.y, perp.y)
        val d = acos(c)
        val a = wrap(phi + d)
        val b = wrap(phi - d)
        val t = (if (abs(a) < abs(b)) a else b).coerceIn(-SHIN_LIMIT, SHIN_LIMIT) * w
        if (abs(t) < EPS) return
        val q = Quat.axisAngle(axis, t)
        for (bone in listOfNotNull(leg.lower, leg.foot, leg.toes)) world[bone.ordinal] = (q * world[bone.ordinal]).normalized()
    }

    private fun plantFoot(leg: Leg, world: Array<Quat>, w: Float) {
        val hip = pos[leg.upper.ordinal] ?: return
        val knee = pos[leg.lower.ordinal] ?: return
        val ankle = pos[leg.foot.ordinal] ?: return
        val thigh = (knee - hip).length()
        val shin = (ankle - knee).length()
        if (thigh < EPS || shin < EPS) return
        val toward = Vec3(ankle.x, leg.ankleY, ankle.z) - hip
        val dist = toward.length().coerceIn(abs(thigh - shin) + EPS, thigh + shin - EPS)
        val dir = toward.normalized()
        // 膝は、股関節から足首への線に直交する向きのうち、今の膝の側へ出す
        val bend = (knee - hip).let { it - dir * it.dot(dir) }
        if (bend.length() < EPS) return
        val along = (thigh * thigh - shin * shin + dist * dist) / (2f * dist)
        val kneeAt = hip + dir * along + bend.normalized() * sqrt((thigh * thigh - along * along).coerceAtLeast(0f))
        val q1 = Quat.fromTo((knee - hip).normalized(), (kneeAt - hip).normalized())
        val q2 = Quat.fromTo(q1.rotate(ankle - knee).normalized(), (hip + dir * dist - kneeAt).normalized())
        val u = leg.upper.ordinal
        val l = leg.lower.ordinal
        world[u] = Quat.slerp(world[u], (q1 * world[u]).normalized(), w).normalized()
        world[l] = Quat.slerp(world[l], (q2 * q1 * world[l]).normalized(), w).normalized()
    }

    private fun leg(left: Boolean): Leg? {
        val upper = if (left) HumanBone.LEFT_UPPER_LEG else HumanBone.RIGHT_UPPER_LEG
        val lower = if (left) HumanBone.LEFT_LOWER_LEG else HumanBone.RIGHT_LOWER_LEG
        val foot = if (left) HumanBone.LEFT_FOOT else HumanBone.RIGHT_FOOT
        val toes = if (left) HumanBone.LEFT_TOES else HumanBone.RIGHT_TOES
        if (rig.tposePosition(upper) == null || rig.tposePosition(lower) == null) return null
        val ankle = rig.tposePosition(foot) ?: return null
        val tip = rig.tposePosition(toes)
        val ball = tip?.let { it - ankle } ?: Vec3(0f, -ankle.y, BALL_FORWARD * rig.legLength)
        return Leg(upper, lower, foot, if (tip != null) toes else null, ankle.y, ball, tip?.y ?: 0f)
    }

    private fun wrap(a: Float): Float {
        var x = a
        while (x > PI.toFloat()) x -= 2f * PI.toFloat()
        while (x <= -PI.toFloat()) x += 2f * PI.toFloat()
        return x
    }

    internal companion object {
        /** つく膝の関節の地面からの高さ（脚の長さに対する割合。膝の皿の厚みの分）。make_motions.py の KNEEL_KNEE_UP と同じ */
        const val KNEE_UP = 0.035f

        /** つま先の骨が無いときの、足首から母指球までの前への長さ（脚の長さに対する割合） */
        const val BALL_FORWARD = 0.12f

        /** つく脚のすねを母指球を下ろすために回す角度の上限（ラジアン） */
        val SHIN_LIMIT = (45.0 * PI / 180.0).toFloat()

        private const val EPS = 1e-5f
        private val X = Vec3(1f, 0f, 0f)
    }
}
