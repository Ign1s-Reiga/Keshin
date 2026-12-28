package net.reiga7953.keshin.anim

import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.math.Mat4
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.scale.HeightScale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/** 三人称で物を使っている腕の形の種類。Mod が、バニラの腕の形（盾・弓）と持ち物の使い方（食べる・飲む）から決める（[MotionInput.use]） */
enum class ArmUse {
    /** 盾を構える（バニラの BLOCK）。持つ腕だけ */
    BLOCK,

    /** 弓を引く（バニラの BOW_AND_ARROW）。弓を持つ腕を視線の向きへ伸ばし、反対の手で弦を引く */
    BOW,

    /** 食べる・飲む（バニラは三人称の腕の形を持たない）。持つ手を口へ運び、かじる */
    EAT,
}

/**
 * 物を使っている腕を、アバターの体つきに合わせて置く（設計書「物を使う腕」）。[MotionPlayer] が、モーションで置いた姿勢の上に重ねる。
 *
 * バニラの腕は肩から手の先までまっすぐな 1 本の箱で、物を使うあいだは腕の角度だけを決める。アバターの腕にその角度をそのまま使うと、肘が伸びきり、
 * 肩幅に対して腕の長いアバターでは盾の手が反対の肩の前へ出て、弓は両腕が顔の前で交わる。しゃがむとバニラは腕を 0.4 ラジアン前へ出すので、弓が下を向く。
 * ここでは持ち物の向き（手の持ち物の座標の軸。[ItemAnchors]）をバニラと同じにし、手の位置はアバターの肩と顔から決めて、肘を曲げて届かせる。
 *
 * - 盾: 拳を胸の前に置き、上腕は体の横から少し前へ下ろして肘を曲げる。盾の向きはバニラの BLOCK の腕のもの。
 *   手首は前腕にまっすぐ揃え（バニラの持ち物の座標の指の向きを前腕の向きへ回した手にする）、そのぶん盾を手の中で逆に回してバニラの向きに戻す。
 *   盾は拳の原点のまわりに回すので、置く所はバニラのまま（[heldItem]）。
 *   視線の上下・左右（バニラと同じく上へ 80°・下へ 25°・左右へ 30° まで）で、肩を中心に腕ごと回す
 * - 弓: アーチェリーの引き方に合わせて、弓を持つ腕の側を的へ向けて横向きに立つ（止まっているあいだは腰ごと [BOW_STANCE]、さらに胸を [BOW_TWIST] ひねる。
 *   頭は的を向いたまま。しゃがんで止まっていれば片膝立ちのモーション（[MotionSlot.CROUCH_BOW_RIGHT]・[MotionSlot.CROUCH_BOW_LEFT]）が腰を回すので、胸だけをひねる）。
 *   弓を持つ腕は肩から的へほぼまっすぐ伸ばし、弓の絵の矢が視線の向きに顎の下（[ANCHOR]）を通るよう置き、引く手を矢筈（矢の後ろの端）に置く。
 *   バニラの弓は実際の弓より小さく（引ける長さが 7 割ほど）、矢が拳の下を通るので、引いているあいだは弓を大きくし（腕を伸ばしたとき矢筈がちょうど顎に来る倍率。[heldItem]）、
 *   矢が拳のすぐ上を通るようずらす。
 *   引く手は、使い始めから弓の絵が引ききる（18 tick）まで、絵の弦の位置に合わせて下げる。肘は肩の高さで外へ張り、手首は前腕にまっすぐ揃える。
 *   持ち物の向きはバニラの BOW_AND_ARROW の弓の腕のもの（しゃがんだ分は入れない）を、矢がちょうど視線の向きになるよう少し回したもの
 * - 食べる: 食べ物の絵の表を前へ向けて上の端を顔の側へ少し倒し、牛肉の絵の長い向きを縦から体の内へ倒して斜めに持ち、上の端（先）を口の前に置く。
 *   拳は下の端の近くを持つ（手は指を体の内へ向けて前腕にまっすぐ揃え、食べ物はそのぶん手の中で回す。[heldItem]）。
 *   使い始めから [EAT_BOB_DELAY] tick たつと、バニラの一人称と同じ周期（4 tick）で先を口へ寄せては離す（かじる）。
 *   絵を体の前後へ向けると、細い縁を顔へ向けて縦に持っているように見えた
 *
 * 位置は、腕の骨の長さと、モーションで置いた姿勢での肩・頭・目の骨の位置（[HumanoidRig.posedPositions]）から決めるので、体つきの違うアバターでも同じ形になる。
 * 持ち物の大きさはバニラと同じ（アバターの大きさに合わせない）なので、持ち物の点（弓の矢筈・食べ物の真ん中）は、持ち物の 1 ブロックの長さ（[MotionInput.itemScale]）で直す
 */
class ItemUsePose(private val rig: HumanoidRig, anchors: ItemAnchors) {
    /** 片方の腕の骨と長さ、T ポーズでの手の持ち物の座標、手の下の指の骨（親が先の順） */
    private class Arm(
        val right: Boolean,
        val upper: HumanBone,
        val lower: HumanBone,
        val hand: HumanBone,
        val upperLength: Float,
        val lowerLength: Float,
        val rest: ItemAnchors.Rest,
        val fingers: List<HumanBone>,
    ) {
        /** 肩から持ち物の座標の原点までの、腕を伸ばしたときの長さ */
        val reach = upperLength + lowerLength + rest.offset.length()

        /** T ポーズの腕の向き（右腕は −X、左腕は +X）。体の外向きでもある */
        val out = if (right) Vec3(-1f, 0f, 0f) else Vec3(1f, 0f, 0f)
    }

    /**
     * 顔（モーションで置いた姿勢）。[head] は頭の骨の付け根、[height] は頭の骨の付け根から目までの顔の上への長さ、[turn] は頭の骨が T ポーズからモデル空間で回った分。
     * 目の骨は目玉の真ん中（顔の奥）にあるので、顔の前の面の見当にも目の高さを使う
     */
    private class Face(val head: Vec3, val height: Float, val turn: Quat) {
        /** 頭の骨の付け根から、顔の上へ [up]、前へ [ahead]、横（+X がアバターの左）へ [side]（どれも目の高さを 1 とする）の所 */
        fun at(up: Float, ahead: Float, side: Float): Vec3 = head + turn.rotate(Vec3(side, up, ahead) * height)
    }

    private val rightArm = arm(anchors, right = true)
    private val leftArm = arm(anchors, right = false)
    private val pos = arrayOfNulls<Vec3>(HumanBone.entries.size)
    private var hipsNow = Vec3.ZERO
    private var dtNow = 0f

    /** 弓を引いているか（前のフレームで [bow] を通ったか）と、なめらかにした横向きの度合い（0..1）・弓の倍率 */
    private var bowing = false
    private var stanceNow = 0f
    private var bowScale = 1f

    /** 最後に [bow] で決めた、弓の持ち物の倍率と、手の座標でのずらし（ブロック。重みを掛けたもの） */
    private var bowSigma = 1f
    private var bowDelta = Vec3.ZERO

    /** 最後に [bow]・[block] で決めた、持ち物を持つ手の持ち物に掛ける変換（[heldItem]） */
    private var itemFix = Mat4.fromTRS(Vec3.ZERO, Quat.IDENTITY, Vec3(1f, 1f, 1f))

    /** [bend] が出した上腕・前腕・手のモデル空間の回転（T ポーズが基準） */
    private val solved = Array(3) { Quat.IDENTITY }

    /**
     * [world]（[HumanBone] の番号ごとの、T ポーズからモデル空間で回った分。腰は [hips] だけずらす）の腕を、[use] の形へ [weight]（0..1）の割合だけ寄せる。
     * [right] は使っている持ち物を持つのが右手か、[ticks] は使い始めてからの tick、[yawDeg]・[pitchDeg] は体に対する頭の左右と上下（[MotionInput.headYawDeg]・
     * [MotionInput.headPitchDeg]）、[itemScale] は持ち物の 1 ブロックのモデルの中での長さ（0 以下なら頭の高さから見積もる）、[stance] は足を止めて立つ・しゃがむモーションの重み
     * （弓で横向きに立つ度合い）、[dt] はフレームの秒数。
     * 動かした手の下の指は、[local]（親に対する回転）で手について動かす
     */
    fun apply(world: Array<Quat>, local: Array<Quat>, hips: Vec3, use: ArmUse, right: Boolean, ticks: Float, yawDeg: Float, pitchDeg: Float, itemScale: Float, weight: Float, stance: Float, dt: Float) {
        val w = weight.coerceIn(0f, 1f)
        if (w <= 0f || use != ArmUse.BOW) bowing = false
        if (w <= 0f) return
        hipsNow = hips
        dtNow = dt.coerceAtLeast(0f)
        rig.posedPositions(world, hips, pos)
        val k = if (itemScale > 0f) itemScale else (rig.tposePosition(HumanBone.HEAD)?.y ?: 0f) * EYE_PER_HEAD * VANILLA_MODEL_SCALE / HeightScale.VANILLA_EYE_M
        val yaw = yawDeg * TO_RAD
        val pitch = pitchDeg * TO_RAD
        val holding = if (right) rightArm else leftArm
        when (use) {
            ArmUse.BLOCK -> holding?.let { block(it, yaw, pitch, world, local, w) }
            ArmUse.BOW -> holding?.let { bow(it, if (right) leftArm else rightArm, ticks, yaw, pitch, k, stance.coerceIn(0f, 1f), world, local, w) }
            ArmUse.EAT -> holding?.let { eat(it, ticks, k, world, local, w) }
        }
    }

    /**
     * 物を使うあいだ、持ち物を持つ手の持ち物に掛ける変換（手の座標を持ち物の 1 ブロックの長さ倍した空間で、持ち物の置き方より先に掛ける）。
     * 弓は [bow] で決めた倍率にし、矢が拳のすぐ上を通るよう親指の向きへずらす。盾は、手首を前腕に揃えて回した手の中で逆に回し、バニラの向きに戻す。
     * 食べ物は、絵の表を前へ向けて斜めに持つよう手の中で回し、拳が下の端の近くを持つようずらす。
     * 腕の形の重みが小さいほど、元の大きさと置き方に近づく
     */
    fun heldItem(): Mat4 = itemFix

    private fun block(arm: Arm, yaw: Float, pitch: Float, world: Array<Quat>, local: Array<Quat>, w: Float) {
        val s = pos[arm.upper.ordinal] ?: return
        val look = Quat.axisAngle(Y, yaw.coerceIn(-BLOCK_YAW, BLOCK_YAW)) * Quat.axisAngle(X, pitch.coerceIn(-BLOCK_PITCH_UP, BLOCK_PITCH_DOWN))
        // バニラの BLOCK の腕（前へ 54° 上げ、内へ 30° 向ける）の持ち物の座標
        val frame = (look * Quat.axisAngle(Y, if (arm.right) BLOCK_INWARD else -BLOCK_INWARD) * Quat.axisAngle(X, -BLOCK_RAISE) * HANGING).normalized()
        val fist = s + look.rotate(arm.out * (BLOCK_FIST.x * arm.reach) + Vec3(0f, BLOCK_FIST.y * arm.reach, BLOCK_FIST.z * arm.reach))
        val hint = look.rotate(arm.out * BLOCK_ELBOW.x + Vec3(0f, BLOCK_ELBOW.y, BLOCK_ELBOW.z))
        // 手首を前腕にまっすぐ揃える: 手は、持ち物の座標の指の向き（－z）を前腕の向きへいちばん小さく回したものにし、盾はそのぶん手の中で逆に回す。
        // 前腕の向きは腕を曲げてみないと決まらないので、曲げ直して合わせる
        var grip = frame
        repeat(BLOCK_ALIGN_STEPS) {
            val hand = (grip * arm.rest.frame.conjugate()).normalized()
            bend(arm, s, fist - hand.rotate(arm.rest.offset), hint, hand)
            grip = (Quat.fromTo(frame.rotate(-Z), solved[1].rotate(arm.out).normalized()) * frame).normalized()
        }
        place(arm, s, fist, grip, hint, world, local, w)
        val turn = Quat.slerp(Quat.IDENTITY, (grip.conjugate() * frame).normalized(), w).normalized()
        itemFix = Mat4.fromTRS(Vec3.ZERO, turn, Vec3(1f, 1f, 1f))
    }

    private fun bow(bowArm: Arm, drawArm: Arm?, ticks: Float, yaw: Float, pitch: Float, k: Float, stance: Float, world: Array<Quat>, local: Array<Quat>, w: Float) {
        // 弓を持つ腕の側を的へ向けて横向きに立つ。足を止めているあいだは腰ごと回し（歩くと弱める。なめらかに [STANCE_TIME]）、胸をさらにひねる。頭の向きは変えない。
        // 骨の位置が変わるので測り直す
        val start = !bowing
        bowing = true
        stanceNow = if (start) 0f else stanceNow + (stance - stanceNow) * (1f - exp(-dtNow / STANCE_TIME))
        val side = if (bowArm.right) 1f else -1f
        turnBody(world, side * BOW_STANCE * stanceNow * w, side * BOW_TWIST * w)
        rig.posedPositions(world, hipsNow, pos)
        val s = pos[bowArm.upper.ordinal] ?: return
        val face = face(world, k) ?: return
        val turn = Quat.axisAngle(Y, yaw.coerceIn(-BOW_YAW, BOW_YAW))
        val look = turn * Quat.axisAngle(X, pitch.coerceIn(-BOW_PITCH, BOW_PITCH))
        val aim = look.rotate(Z)
        // バニラの BOW_AND_ARROW の弓の腕（視線の向きへまっすぐ上げる）の持ち物の座標を、弓の絵の矢がちょうど視線の向きになるよう回す
        val raw = look * Quat.axisAngle(X, (-PI / 2).toFloat()) * HANGING
        val frame = (Quat.fromTo(raw.rotate(sprite(BOW_ARROW, bowArm.right)), aim) * raw).normalized()
        val drawOut = drawArm?.out ?: -bowArm.out
        val anchor = face.at(ANCHOR.y, ANCHOR.z, ANCHOR.x * drawOut.x)
        val r = BOW_REACH * bowArm.reach
        // 矢は顎の下を通る。弓を持つ手は、その線から拳の原点への矢に直交するずれだけ離した線の上で、肩から腕の長さの BOW_REACH 倍の所（[reachAlong]）。
        // 弓の倍率は、そのとき矢筈が顎に来る値（[BOW_SCALE_MIN]〜[BOW_SCALE_MAX]。なめらかに [BOW_SCALE_TIME]）
        val at = sprite(ARROW_AT_FIST, bowArm.right)
        var target = bowScale
        repeat(2) { target = (reachAlong(s, anchor, aim, frame, at, target, k, r) / (ARROW_ALONG * k)).coerceIn(BOW_SCALE_MIN, BOW_SCALE_MAX) }
        bowScale = if (start) target else bowScale + (target - bowScale) * (1f - exp(-dtNow / BOW_SCALE_TIME))
        val sigma = 1f + (bowScale - 1f) * w
        bowSigma = sigma
        bowDelta = Vec3(0f, (ARROW_LIFT - sigma * ARROW_AT_FIST.y) * w, 0f)
        itemFix = Mat4.fromTRS(bowDelta, Quat.IDENTITY, Vec3(sigma, sigma, sigma))
        // 矢筈が顎より後ろへ行かないよう、腕が長くて倍率が足りなければ肘を曲げて弓を手前に持つ
        val t = minOf(reachAlong(s, anchor, aim, frame, at, sigma, k, r), sigma * ARROW_ALONG * k)
        val grip = anchor + aim * t - lateral(frame, at, sigma, k, aim)
        val bowHint = turn.rotate(bowArm.out * BOW_ELBOW.x + Vec3(0f, BOW_ELBOW.y, BOW_ELBOW.z))
        place(bowArm, s, grip, frame, bowHint, world, local, w)
        if (drawArm != null) draw(drawArm, bowArm.right, grip, frame, ticks, k, sigma, aim, turn, world, local, w)
    }

    /** 倍率 [sigma] の弓の矢の線の、拳の原点からの矢に直交するずれ（モデル空間）。[at] は弓を持つ手の側の [ARROW_AT_FIST]（[sprite]） */
    private fun lateral(frame: Quat, at: Vec3, sigma: Float, k: Float, aim: Vec3): Vec3 {
        val o = frame.rotate(Vec3(sigma * at.x, ARROW_LIFT, 0f)) * k
        return o - aim * o.dot(aim)
    }

    /** [anchor] を [aim] の向きに通る矢の線の上で、弓を持つ手の拳の原点が肩 [s] から [r] 離れる所までの、[anchor] からの長さ（届かなければいちばん近い所） */
    private fun reachAlong(s: Vec3, anchor: Vec3, aim: Vec3, frame: Quat, at: Vec3, sigma: Float, k: Float, r: Float): Float {
        val c = anchor - lateral(frame, at, sigma, k, aim) - s
        val b = aim.dot(c)
        val disc = b * b - c.dot(c) + r * r
        return -b + if (disc > 0f) sqrt(disc) else 0f
    }

    /** 弦を引く手。拳の原点を、倍率 [sigma] の弓の絵の今の矢筈（[ticks] から。絵は 13・18 tick で切り替わる。[bowRight] は弓を持つのが右手か）に置き、肘を矢の後ろへ張る */
    private fun draw(arm: Arm, bowRight: Boolean, grip: Vec3, frame: Quat, ticks: Float, k: Float, sigma: Float, aim: Vec3, turn: Quat, world: Array<Quat>, local: Array<Quat>, w: Float) {
        val s = pos[arm.upper.ordinal] ?: return
        val at = when {
            ticks <= 0f -> BOW_NOCK[0]
            ticks < BOW_PULL_1 -> BOW_NOCK[0] + (BOW_NOCK[1] - BOW_NOCK[0]) * (ticks / BOW_PULL_1)
            ticks < BOW_PULL_2 -> BOW_NOCK[1] + (BOW_NOCK[2] - BOW_NOCK[1]) * ((ticks - BOW_PULL_1) / (BOW_PULL_2 - BOW_PULL_1))
            else -> BOW_NOCK[2]
        }
        val nock = grip + frame.rotate(bowDelta + sprite(at, bowRight) * sigma) * k
        val out = turn.rotate(arm.out)
        val hint = out * DRAW_ELBOW.x + Vec3(0f, DRAW_ELBOW.y, 0f) + aim * DRAW_ELBOW.z
        // 手首を前腕にまっすぐ揃える。前腕の向きは腕を曲げてみないと決まらないので、肘の見当から始めて 2 回曲げ直す
        var along = (nock - (s + out * (arm.upperLength * 0.7f))).normalized()
        repeat(2) {
            val hand = handAlong(arm, along)
            bend(arm, s, nock - hand.rotate(arm.rest.offset), hint, hand)
            along = solved[1].rotate(arm.out)
        }
        blend(arm, world, local, w)
    }

    private fun eat(arm: Arm, ticks: Float, k: Float, world: Array<Quat>, local: Array<Quat>, w: Float) {
        val s = pos[arm.upper.ordinal] ?: return
        val face = face(world, k) ?: return
        val inward = face.turn.rotate(-arm.out)
        // 食べ物の絵の表を前へ向けて上の端を顔の側へ [EAT_FACE] 倒し、牛肉の絵の長い向き（[BEEF_AXIS]）を縦から体の内へ [EAT_LEAN] 倒す
        val front = face.turn.rotate(Vec3(0f, sin(EAT_FACE), cos(EAT_FACE)))
        val up = face.turn.rotate(Vec3(0f, cos(EAT_FACE), -sin(EAT_FACE)))
        val long = up * cos(EAT_LEAN) + inward * sin(EAT_LEAN)
        // 手は指を体の内へ向け（前腕にまっすぐ）、親指を食べ物の上の向きへ向ける
        val frame = ItemAnchors.basis(inward.cross(up), up, -inward)
        // 食べ物は手の中で回し、真ん中を拳から長い向きへ [EAT_GRIP] の所に置く（拳が牛肉の下の端の近くを持つ）
        val inv = frame.conjugate()
        val along = inv.rotate(long)
        val shown = inv.rotate(front)
        val spin = Quat.slerp(Quat.IDENTITY, (ItemAnchors.basis(along, shown.cross(along), shown) * BEEF_FRAME.conjugate()).normalized(), w).normalized()
        val center = FOOD_CENTER + (along * EAT_GRIP - FOOD_CENTER) * w
        itemFix = Mat4.fromTRS(center - spin.rotate(FOOD_CENTER), spin, Vec3(1f, 1f, 1f))
        // 牛肉の先を口の前に置いて、かじる: 口へ寄せては離す。口へいちばん寄ったところで向きを返す（1 － |sin|）
        val bite = if (ticks >= EAT_BOB_DELAY) (1f - abs(sin(ticks * PI.toFloat() / 4f))) * EAT_BITE else 0f
        val tip = face.at(MOUTH.y, MOUTH.z, 0f) + face.turn.rotate(Vec3(0f, 0f, EAT_TIP - bite) * k)
        val food = tip - long * (BEEF_HALF * k)
        val fist = food - frame.rotate(center) * k
        val hint = face.turn.rotate(arm.out * EAT_ELBOW.x + Vec3(0f, 0f, EAT_ELBOW.z)) + Vec3(0f, EAT_ELBOW.y, 0f)
        place(arm, s, fist, frame, hint, world, local, w)
    }

    /** 今の姿勢の顔。目の高さは、目の骨が両方あればその真ん中まで、無ければ持ち物の大きさ [k] から出した目の高さまで。頭の骨が無ければ null */
    private fun face(world: Array<Quat>, k: Float): Face? {
        val head = pos[HumanBone.HEAD.ordinal] ?: return null
        val turn = world[HumanBone.HEAD.ordinal]
        val l = pos[HumanBone.LEFT_EYE.ordinal]
        val r = pos[HumanBone.RIGHT_EYE.ordinal]
        val height = if (l != null && r != null) ((l + r) * 0.5f - head).dot(turn.rotate(Y)) else k * HeightScale.VANILLA_EYE_M / VANILLA_MODEL_SCALE - (rig.tposePosition(HumanBone.HEAD)?.y ?: 0f)
        return Face(head, height.coerceAtLeast(1e-3f), turn)
    }

    /**
     * 体を縦の軸のまわりに回す（ラジアン。正でアバターの左へ）。[hipsAngle] は腰ごと（脚も）、[chestAngle] は胸だけ（背骨・胸・上の胸で 1/3 ずつ）の分。
     * 腕と肩は上の胸について回る。首で合わせた分の半分を戻し、頭（とその下の骨）はモデル空間の向きを変えない
     */
    private fun turnBody(world: Array<Quat>, hipsAngle: Float, chestAngle: Float) {
        if (abs(hipsAngle) < 1e-5f && abs(chestAngle) < 1e-5f) return
        for (bone in HumanBone.entries) {
            val angle = hipsAngle * HIPS_SHARE[bone.ordinal] + chestAngle * TWIST_SHARE[bone.ordinal]
            if (angle != 0f) world[bone.ordinal] = (Quat.axisAngle(Y, angle) * world[bone.ordinal]).normalized()
        }
    }

    /** 拳の原点を [fist]、持ち物の座標の軸を [frame] にするよう腕を曲げ、[world] の腕の骨をその割合 [w] だけ寄せる */
    private fun place(arm: Arm, shoulder: Vec3, fist: Vec3, frame: Quat, hint: Vec3, world: Array<Quat>, local: Array<Quat>, w: Float) {
        val hand = (frame * arm.rest.frame.conjugate()).normalized()
        bend(arm, shoulder, fist - hand.rotate(arm.rest.offset), hint, hand)
        blend(arm, world, local, w)
    }

    /** 指を [along] へ向け、親指を上へ向けた手の骨の回転（T ポーズが基準のモデル空間） */
    private fun handAlong(arm: Arm, along: Vec3): Quat {
        val thumb = perpendicular(Y, along)
        return (ItemAnchors.basis(along.cross(thumb), thumb, -along) * arm.rest.frame.conjugate()).normalized()
    }

    /**
     * 手首を [wrist] へ届かせる上腕と前腕、手の骨を [hand] にする回転（T ポーズが基準のモデル空間）を [solved] に入れる。肘は肩と手首を結ぶ線から [hint] の側へ出す。
     * T ポーズの腕は外（±X）へ伸び、肘で前（+Z）へ曲がる（[FirstPersonArm] と同じ）。手の骨の回転のうち前腕の軸のまわりのひねりは、前腕に回す
     */
    private fun bend(arm: Arm, s: Vec3, wrist: Vec3, hint: Vec3, hand: Quat) {
        val a = arm.upperLength
        val b = arm.lowerLength
        val toward = wrist - s
        val u = if (toward.length() > 1e-5f) toward.normalized() else Vec3(0f, -1f, 0f)
        val d = toward.length().coerceIn(abs(a - b) + 1e-4f, a + b - 1e-4f)
        val along = (a * a - b * b + d * d) / (2f * d)
        val off = sqrt((a * a - along * along).coerceAtLeast(0f))
        val h = perpendicular(hint, u)
        val e = s + u * along + h * off
        val d1 = (e - s).normalized()
        val d2 = (s + u * d - e).normalized()
        // 前腕が曲がっていく向き（上腕に直交）。腕がまっすぐでも決まるよう、肘を出した向きの反対から取る
        val toward2 = perpendicular(-h, d1)
        val theta = acos(d1.dot(d2).coerceIn(-1f, 1f))
        val upper = if (arm.right) ItemAnchors.basis(-d1, d1.cross(toward2), toward2) else ItemAnchors.basis(d1, toward2.cross(d1), toward2)
        val lower = (upper * Quat.axisAngle(Y, if (arm.right) theta else -theta)).normalized()
        val q = (lower.conjugate() * hand).normalized()
        val twist = Quat(q.x, 0f, 0f, q.w).normalized()
        solved[0] = upper
        solved[1] = (lower * twist).normalized()
        solved[2] = hand
    }

    /** [solved] の上腕・前腕・手を [world] へ [w] の割合だけ寄せ、指を手について動かす */
    private fun blend(arm: Arm, world: Array<Quat>, local: Array<Quat>, w: Float) {
        for ((i, bone) in listOf(arm.upper, arm.lower, arm.hand).withIndex()) {
            val o = bone.ordinal
            world[o] = if (w >= 1f) solved[i] else Quat.slerp(world[o], solved[i], w).normalized()
        }
        for (f in arm.fingers) world[f.ordinal] = (world[HumanBone.PARENT[f]!!.ordinal] * local[f.ordinal]).normalized()
    }

    private fun arm(anchors: ItemAnchors, right: Boolean): Arm? {
        val upper = if (right) HumanBone.RIGHT_UPPER_ARM else HumanBone.LEFT_UPPER_ARM
        val lower = if (right) HumanBone.RIGHT_LOWER_ARM else HumanBone.LEFT_LOWER_ARM
        val hand = if (right) HumanBone.RIGHT_HAND else HumanBone.LEFT_HAND
        val s = rig.tposePosition(upper) ?: return null
        val e = rig.tposePosition(lower) ?: return null
        val h = rig.tposePosition(hand) ?: return null
        val rest = anchors.tposeHand(right) ?: return null
        val fingers = HumanBone.entries.filter { b -> b != hand && generateSequence(b) { HumanBone.PARENT[it] }.any { it == hand } }
        return Arm(right, upper, lower, hand, (e - s).length(), (h - e).length(), rest, fingers)
    }

    internal companion object {
        val X = Vec3(1f, 0f, 0f)
        val Y = Vec3(0f, 1f, 0f)
        val Z = Vec3(0f, 0f, 1f)
        val TO_RAD = (PI / 180.0).toFloat()

        /** バニラのプレイヤーのモデルの大きさ（AvatarRenderer.scale） */
        const val VANILLA_MODEL_SCALE = 0.9375f

        /** 持ち物の大きさが分からないときに、目の高さを頭の骨の高さの何倍と見積もるか */
        const val EYE_PER_HEAD = 1.06f

        /** バニラの腕を下ろしたとき（角度 0）の手の持ち物の座標の軸（x: 右、y: 前、z: 上） */
        val HANGING: Quat = ItemAnchors.basis(Vec3(-1f, 0f, 0f), Vec3(0f, 0f, 1f), Vec3(0f, 1f, 0f))

        /** 盾を構える腕を前へ上げる角度・内へ向ける角度（バニラの BLOCK の腕の xRot と yRot。ラジアン） */
        const val BLOCK_RAISE = 0.9424779f
        val BLOCK_INWARD = (30.0 * PI / 180.0).toFloat()

        /** 盾が視線について回る範囲（バニラと同じ。上へ 80°・下へ 25°・左右へ 30°） */
        val BLOCK_PITCH_UP = (80.0 * PI / 180.0).toFloat()
        val BLOCK_PITCH_DOWN = (25.0 * PI / 180.0).toFloat()
        val BLOCK_YAW = (30.0 * PI / 180.0).toFloat()

        /** 盾の拳の原点の、肩からの位置（腕の長さを 1 として、x は外、y は上、z は前） */
        val BLOCK_FIST = Vec3(-0.05f, -0.5f, 0.55f)

        /** 盾の腕の肘を出す向き（x は外、y は上、z は前） */
        val BLOCK_ELBOW = Vec3(0.8f, -1f, -0.2f)

        /** 盾の手首を前腕に揃えるために、腕を曲げ直す回数 */
        const val BLOCK_ALIGN_STEPS = 3

        /** 弓が視線について回る範囲（左右・上下） */
        val BOW_YAW = (60.0 * PI / 180.0).toFloat()
        val BOW_PITCH = (80.0 * PI / 180.0).toFloat()

        /** 弓を持つ腕を伸ばす長さ（肩から拳の原点まで。腕を伸ばしたときの長さに対する割合。肘は少しだけ曲がる） */
        const val BOW_REACH = 0.99f

        /** 弓を引くとき、足を止めていれば腰ごと引く手の側へ回す角度と、さらに胸をひねる角度（ラジアン。合わせて両肩の線がほぼ的を指す） */
        val BOW_STANCE = (60.0 * PI / 180.0).toFloat()
        val BOW_TWIST = (25.0 * PI / 180.0).toFloat()

        /** 腰ごと回す度合いをなめらかにする時定数（秒。0.3 秒で 95%） */
        const val STANCE_TIME = 0.1f

        /** 体を回すとき（[turnBody]）の、腰ごと回す分の骨ごとの割合。腰の下はすべて 1、首 1/2、頭とその下 0 */
        val HIPS_SHARE = FloatArray(HumanBone.entries.size) { i ->
            val bone = HumanBone.entries[i]
            val chain = generateSequence(bone) { HumanBone.PARENT[it] }.toList()
            when {
                HumanBone.HEAD in chain -> 0f
                bone == HumanBone.NECK -> 0.5f
                HumanBone.HIPS in chain -> 1f
                else -> 0f
            }
        }

        /** 胴をひねるとき（[twist]）の骨ごとの回し方の割合。背骨 1/3・胸 2/3・上の胸とその下の肩と腕 1・首 1/2・頭とその下 0 */
        val TWIST_SHARE = FloatArray(HumanBone.entries.size) { i ->
            val bone = HumanBone.entries[i]
            val chain = generateSequence(bone) { HumanBone.PARENT[it] }.toList()
            when {
                HumanBone.HEAD in chain -> 0f
                bone == HumanBone.NECK -> 0.5f
                HumanBone.UPPER_CHEST in chain -> 1f
                bone == HumanBone.CHEST -> 2f / 3f
                bone == HumanBone.SPINE -> 1f / 3f
                else -> 0f
            }
        }

        /** 弓を持つ腕の肘を出す向き（x は外、y は上、z は前） */
        val BOW_ELBOW = Vec3(1f, -1f, 0f)

        /** 弦を引く腕の肘を出す向き（x は外、y は上、z は視線の向き）。矢の後ろへ張る */
        val DRAW_ELBOW = Vec3(0.3f, 0.1f, -1f)

        /**
         * 弓の絵の矢の向きと、矢筈（矢の後ろの端と弦が交わる所。bow_pulling_0・1・2 の絵の (10.5, 10.5)・(11.5, 11.5)・(12.5, 12) ピクセル）の、手の持ち物の座標での位置
         * （ブロック。bow の thirdperson_righthand の置き方を通したもの。x: 右、y: 親指、z: 肘の側）
         */
        val BOW_ARROW = Vec3(0.0105f, 0.1149f, -0.9933f)
        val BOW_NOCK = arrayOf(Vec3(-0.0655f, -0.1426f, 0.3543f), Vec3(-0.0667f, -0.1496f, 0.4335f), Vec3(-0.0711f, -0.1354f, 0.4947f))

        /**
         * 右手の弓の絵の点（[BOW_ARROW]・[BOW_NOCK]・[ARROW_AT_FIST]）を、弓を持つ手の側の点に直す。左手はバニラの bow の thirdperson_lefthand の置き方で、
         * 手の持ち物の座標では右手のものを x について裏返した所になる
         */
        fun sprite(p: Vec3, right: Boolean): Vec3 = if (right) p else Vec3(-p.x, p.y, p.z)

        /** 弓の絵の矢じり（bow_pulling_2 の絵の (3.5, 2.5) ピクセル。手の持ち物の座標。ブロック） */
        val BOW_TIP = Vec3(-0.0634f, -0.0508f, -0.2365f)

        /** 引ききった弓の絵の矢が拳の原点の高さ（手の座標の z = 0）を通る点と、そこから矢筈までの矢に沿った長さ（ブロック） */
        val ARROW_AT_FIST: Vec3 = BOW_NOCK[2] + (BOW_TIP - BOW_NOCK[2]) * (BOW_NOCK[2].z / (BOW_NOCK[2].z - BOW_TIP.z))
        val ARROW_ALONG: Float = (BOW_NOCK[2] - ARROW_AT_FIST).length()

        /** 引いているあいだ、矢を拳の原点（親指の側の拳の角）の上に通す高さ（ブロック。実際の弓の矢を置く所に当たる） */
        const val ARROW_LIFT = 0.04f

        /** 引いているあいだの弓の倍率の範囲と、それをなめらかにする時定数（秒） */
        const val BOW_SCALE_MIN = 1f
        const val BOW_SCALE_MAX = 2f
        const val BOW_SCALE_TIME = 0.3f

        /** 弓の絵が bow_pulling_1・bow_pulling_2 になる、使い始めからの tick（items/bow.json の use_duration × 0.05 が 0.65・0.9） */
        const val BOW_PULL_1 = 13f
        const val BOW_PULL_2 = 18f

        /**
         * 矢が通る顎の下の点（[Face.at] の、x は引く手の側への横、y は上、z は前）。アーチェリーの、引く手を顎の下に付ける形。引く腕の前腕が首に入らないよう、少し引く手の側へ寄せる
         */
        val ANCHOR = Vec3(0.5f, -0.3f, 1.2f)

        /** 口（[Face.at] の、y は上、z は前） */
        val MOUTH = Vec3(0f, 0.3f, 1.6f)

        /** 食べ物の絵の真ん中の、手の持ち物の座標での位置（ブロック。item/generated の thirdperson_righthand の置き方を通したもの） */
        val FOOD_CENTER = Vec3(0f, 0.1875f, 0.0625f)

        /** 牛肉の絵の長い向き（(2, 12) ピクセルから (14, 4) ピクセルへ。手の持ち物の座標で、絵の u は x、v は －y） */
        val BEEF_AXIS = Vec3(12f, 8f, 0f).normalized()

        /** 牛肉の絵の真ん中から先（(14, 4) ピクセル）までの長さ（ブロック。item/generated の thirdperson_righthand の置き方の大きさ 0.55 を掛けたもの） */
        val BEEF_HALF = Vec3(6f, 4f, 0f).length() / 16f * 0.55f

        /** 牛肉の絵の、長い向き・それに直交する絵の面の向き・絵の表（+z）を軸にした回転（手の持ち物の座標） */
        val BEEF_FRAME: Quat = ItemAnchors.basis(BEEF_AXIS, Z.cross(BEEF_AXIS), Z)

        /** 前へ向けた食べ物の絵の上の端を、縦から顔の側へ倒す角度（ラジアン） */
        val EAT_FACE = (15.0 * PI / 180.0).toFloat()

        /** 牛肉の絵の長い向きを、縦から体の内へ倒す角度（ラジアン）。腕の側の下の端を拳で持ち、上の端を口へ向ける */
        val EAT_LEAN = (40.0 * PI / 180.0).toFloat()

        /** 拳から食べ物の絵の真ん中までの、牛肉の絵の長い向きに沿った長さ（ブロック）。拳が下の端の近くを持つ */
        const val EAT_GRIP = 0.15f

        /** 牛肉の絵の先（上の端）を置く、口からの前への長さ（ブロック） */
        const val EAT_TIP = 0.08f

        /** かじり始める、使い始めからの tick（バニラの一人称が揺らし始めるのと同じく、32 tick の 2 割） */
        const val EAT_BOB_DELAY = 6.4f

        /** かじるときに食べ物の先を口へ寄せる長さ（ブロック） */
        const val EAT_BITE = 0.05f

        /** 食べる腕の肘を出す向き（x は外、y は上、z は前） */
        val EAT_ELBOW = Vec3(0.7f, -1f, -0.3f)

        /** [v] の [axis]（長さ 1）に直交する成分の向き。平行なら、ほかの軸から取る */
        fun perpendicular(v: Vec3, axis: Vec3): Vec3 {
            val p = v - axis * v.dot(axis)
            if (p.length() > 1e-5f) return p.normalized()
            val other = if (abs(axis.y) < 0.9f) Y else X
            return (other - axis * other.dot(axis)).normalized()
        }
    }
}
