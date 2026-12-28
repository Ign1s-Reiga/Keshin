package net.reiga7953.keshin.anim

import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.math.Mat4
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.skin.Skinner
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sin

/**
 * Minecraft のプレイヤー状態。各クライアントがバニラの同期済み状態から作るので、姿勢は通信しない。
 */
data class MotionInput(
    /** バニラの WalkAnimationState の位置（歩いた距離に応じて進む） */
    val limbSwing: Float = 0f,
    /** 0..1。歩きの強さ（バニラでは歩きで 0.86、ダッシュで 1、しゃがみ歩きで 0.26 ほど） */
    val limbSwingAmount: Float = 0f,
    /** 体に対する頭の左右（度）。正でアバターの左を向く */
    val headYawDeg: Float = 0f,
    /** 頭の上下（度）。正で下を向く */
    val headPitchDeg: Float = 0f,
    val crouching: Boolean = false,
    val sitting: Boolean = false,
    /** 生き物（馬・ブタ・ラクダなど）にまたがって乗っている。[sitting] より先に見る（またがるモーションにする） */
    val riding: Boolean = false,
    /**
     * またがっている動物の、乗る位置での胴の半分の幅（アバターのモデル空間の長さ）。脚の開きをこれに合わせる（[MotionPlayer] の RIDE_WIDTH_NARROW・RIDE_WIDTH_WIDE）。
     * 0 以下なら馬の幅の形（[MotionSlot.RIDE]）にする
     */
    val rideWidth: Float = 0f,
    /** ベッドで寝ている（体はバニラと同じく横にして置く）。寝るモーションにし、頭の向き（[headYawDeg]・[headPitchDeg]）は使わない */
    val sleeping: Boolean = false,
    /**
     * 0..1。水の中でダッシュ泳ぎをしている度合い（バニラの swimAmount。水の外で這うときは 0）。この重みで泳ぐモーション（平泳ぎ）にする。
     * 体を水平にするのは Mod（バニラと同じ置き方）
     */
    val swimming: Float = 0f,
    /**
     * 0..1。水の外で這っている（1 ブロックの隙間などで泳ぐ姿勢）度合い（バニラの swimAmount。水の中では 0）。この重みで這うモーション（ほふく前進）にする。
     * 体を腹ばいに寝かせて床に着けるのは Mod（バニラと同じ置き方）
     */
    val crawling: Float = 0f,
    /**
     * 0..1。エリトラで飛んでいる度合い（バニラの fallFlyingScale。飛び始めに 0 から 1 へ上がる）。この重みで滑空するモーションにする（[MotionSlot.GLIDE] ほか）。
     * 体を飛ぶ向きへ倒すのは Mod（バニラと同じ置き方）
     */
    val gliding: Float = 0f,
    /** 0..1。滑空で両腕を翼のように広げる度合い（Mod が視線の上下から決める。水平より下を見ると 0、上を向くほど 1） */
    val glideSpread: Float = 0f,
    /** −1..1。滑空で曲がっている向きと強さ（正でアバターの左へ。Mod はバニラが体を傾ける角度から決める）。外側の腕を広げ、内側の腕を締める（[MotionPlayer] で少しなめらかにする） */
    val glideTurn: Float = 0f,
    /** 0..1。激流で回っている度合い（Mod は回っているあいだ 1）。ほかの状態より優先して、トライデントを突き出すモーションにする（[MotionSlot.RIPTIDE_RIGHT]・[MotionSlot.RIPTIDE_LEFT]） */
    val riptide: Float = 0f,
    /** 激流で回るとき、トライデントを持っているのが右手か（Mod が持ち物から決める） */
    val riptideRight: Boolean = true,
    /** 水の中にいる（足元が水に入っている）。地面を離れて少し（[MotionPlayer] の TREAD_DELAY 秒）たつと立ち泳ぎにする（[MotionSlot.TREAD]） */
    val inWater: Boolean = false,
    /** はしご・つたに掴まって地面を離れている。登るモーションにし、上下の速さ（[verticalSpeed]）で手足を進める（[MotionSlot.CLIMB]） */
    val climbing: Boolean = false,
    val sprinting: Boolean = false,
    val onGround: Boolean = true,
    /** 地面に立っていなくても体が支えられている（水の中・はしご・エリトラ）。跳ぶ・落ちる・飛ぶのモーションにしない */
    val supported: Boolean = false,
    /** 自分がクリエイティブなどで飛んでいる。そのクライアントのプレイヤーにしか分からない（ほかのプレイヤーは宙で止まっているかで見分ける） */
    val flying: Boolean = false,
    /** 上下の速さ（ブロック/秒。上が正） */
    val verticalSpeed: Float = 0f,
    /** 体の前への速さ（ブロック/秒）。負なら後ろへ歩いている */
    val forwardSpeed: Float = 0f,
    /** 0..1。攻撃・使用の腕振り */
    val attackProgress: Float = 0f,
    val rightHanded: Boolean = true,
    /** 右手・左手に持ち物を持っている（ジェスチャーなしの手をグーにする。[HandShapes.setHolding]） */
    val holdingRight: Boolean = false,
    val holdingLeft: Boolean = false,
    /** 物を使っている腕の形（盾を構える・弓を引く・食べる）。null なら使っていない。モーションの腕の上に重ねる（[ItemUsePose]） */
    val use: ArmUse? = null,
    /** 使っている持ち物を持つのが右手か */
    val useRight: Boolean = true,
    /** 使い始めてからの時間（tick。小数を含む）。弓を引く手と、食べる手の揺れに使う */
    val useTicks: Float = 0f,
    /**
     * 持ち物の 1 ブロックの、アバターのモデルの中での長さ（m）。持ち物はバニラのプレイヤーの大きさで描くので、持ち物の点（弓の矢筈・食べ物の真ん中）を手へ寄せるのに使う。
     * 0 以下なら頭の高さから見積もる
     */
    val itemScale: Float = 0f,
    /** バニラのモデルが決めた腕と脚の角度。null の手足はモーションのまま（[LimbAngles]） */
    val rightArm: LimbAngles? = null,
    val leftArm: LimbAngles? = null,
    val rightLeg: LimbAngles? = null,
    val leftLeg: LimbAngles? = null,
)

/**
 * バニラのモデル（HumanoidModel）が計算した腕か脚の角度。アバターの手足を、この角度でまっすぐ伸ばして置く（[MotionPlayer]）。
 * 物を使うあいだの腕（弓・盾など）と、泳ぐ・エリトラの手足に使う。
 *
 * 角度はバニラのモデル空間（+X がモデルの左、+Y が下、−Z が前）の xRot・yRot・zRot（ラジアン）で、ModelPart と同じく X・Y・Z の順に回す。
 * バニラの腕と脚は、角度が 0 のとき真下を向く。[weight] は 0..1 で、モーションの姿勢からこの姿勢へ寄せる割合
 */
class LimbAngles(val xRot: Float, val yRot: Float, val zRot: Float, val weight: Float = 1f) {
    /** モデル空間（+X が左、+Y が上、+Z が前）での回転。バニラのモデル空間とは Y と Z が逆なので、Y と Z のまわりは逆に回す */
    fun rotation(): Quat = Quat.axisAngle(Vec3(0f, 0f, 1f), -zRot) * Quat.axisAngle(Vec3(0f, 1f, 0f), -yRot) * Quat.axisAngle(Vec3(1f, 0f, 0f), xRot)
}

/**
 * プレイヤーの状態からモーションを選んで混ぜ、Humanoid ボーンを置く（設計書「モーション」）。
 * モーションは、アバター自身のものがあればそれ、無ければ同梱のもの（[MotionLibrary.withAvatar]）。
 *
 * 1. 状態から、モーションごとの目標の重みを決める
 * 2. 重みを目標へなめらかに近づける
 * 3. 歩く・走るの位相を、バニラの脚の振りの進みで進める
 * 4. 骨ごとに、重みで回転と腰のずれを混ぜる
 * 5. 親から順にモデル空間の回転にし、頭の向きと攻撃・使用の腕振りを重ねる。バニラの手足の角度（[LimbAngles]）があれば、その手足をそこへ寄せる
 * 6. 物を使っていれば、その腕を物を使う形（[ItemUsePose]。[anchors] があるときだけ）へ寄せる
 */
class MotionPlayer(
    private val skinner: Skinner,
    private val rig: HumanoidRig,
    private val library: MotionLibrary = MotionLibrary.builtIn,
    anchors: ItemAnchors? = null,
) {
    private val slots = MotionSlot.entries
    private val weights = FloatArray(slots.size)
    private val targets = FloatArray(slots.size)
    private val usePose = anchors?.let { ItemUsePose(rig, it) }

    /** cycle でないモーションの再生位置（秒） */
    private val times = FloatArray(slots.size)
    private var started = false

    /** 歩く・走るの位相（0..1。0 で左足が着く） */
    var phase = 0f
        private set
    private var lastLimbSwing = Float.NaN

    /** 跳んだり落ちたりしている（跳ぶ・落ちるのモーションを使う） */
    var airborne = false
        private set

    /** 飛んでいる、または宙で止まっている（fly のモーションがあれば使う） */
    var floating = false
        private set
    private var airTime = 0f
    private var hoverTime = 0f

    /** 水の中で地面を離れている時間（秒） */
    private var waterTime = 0f

    /** なめらかにした、滑空で曲がっている向きと強さ（[MotionInput.glideTurn]。時定数 [GLIDE_TURN_TIME]） */
    private var glideTurn = 0f

    /** 物を使う腕の形の重み（時定数 [USE_TIME] で 0..1 を行き来する）と、最後に使っていた形・手・使い始めてからの時間（使い終わって戻るあいだも使う） */
    private var useWeight = 0f
    private var use: ArmUse? = null
    private var useRight = true
    private var useTicks = 0f
    private var lastDt = 0f

    /**
     * しゃがんで止まったまま弓を引くあいだの片膝立ちの度合い（時定数 [KNEEL_TIME] で 0..1 を行き来する。[MotionSlot.CROUCH_BOW_RIGHT]・[MotionSlot.CROUCH_BOW_LEFT]）と、
     * 膝を立てる側（弓を持つのが右手か）、弓を放してからも膝をついている残りの時間（秒。[KNEEL_HOLD]）
     */
    private var kneel = 0f
    private var kneelRight = true
    private var kneelHold = 0f
    private val kneelGrounding = KneelGrounding(rig)

    private val local = Array(HumanBone.entries.size) { Quat.IDENTITY }
    private val world = Array(HumanBone.entries.size) { Quat.IDENTITY }
    private val sample = FloatArray(3)

    fun weight(slot: MotionSlot): Float = weights[slot.ordinal]

    /**
     * 弓を引く・盾を構えるあいだ、[right] の手（弓・盾を持つ手）の持ち物に掛ける変換（手の座標を持ち物の 1 ブロックの長さ倍した空間で、持ち物の置き方より先に掛ける。
     * 弓は大きくして矢が拳の上を通るようずらし、盾は手首を前腕に揃えた手の中でバニラの向きに戻す。[ItemUsePose.heldItem]）。
     * その手で弓を引いても盾を構えてもいなければ null。[update] の後に読む
     */
    fun heldItemTransform(right: Boolean): Mat4? =
        if (usePose != null && (use == ArmUse.BOW || use == ArmUse.BLOCK) && useRight == right && useWeight > MIN_WEIGHT) usePose.heldItem() else null

    fun update(input: MotionInput, dt: Float) {
        lastDt = dt.coerceAtLeast(0f)
        updateAir(input, dt)
        waterTime = if (input.inWater && !input.onGround) waterTime + dt.coerceAtLeast(0f) else 0f
        glideTurn = if (input.gliding > 0f) glideTurn + (input.glideTurn.coerceIn(-1f, 1f) - glideTurn) * (1f - exp(-dt.coerceAtLeast(0f) / GLIDE_TURN_TIME)) else 0f
        updateUse(input, dt)
        updateKneel(input, dt)
        chooseTargets(input)
        blendWeights(dt)
        advance(input, dt)
        pose(input)
    }

    /** 物を使い始めたら（形か手が変われば）その形へ、使い終わったら元の腕へ、[USE_TIME] で寄せる。寝ているあいだは使わない */
    private fun updateUse(input: MotionInput, dt: Float) {
        val now = input.use.takeUnless { input.sleeping }
        if (now != null && (now != use || input.useRight != useRight)) {
            if (use != null && useWeight > MIN_WEIGHT) useWeight = 0f
            use = now
            useRight = input.useRight
        }
        if (now != null) useTicks = input.useTicks
        val k = 1f - exp(-dt.coerceAtLeast(0f) / USE_TIME)
        useWeight += ((if (now != null) 1f else 0f) - useWeight) * k
        if (now == null && useWeight < MIN_WEIGHT) use = null
    }

    /**
     * しゃがんで弓を引いているあいだと、弓を放してから [KNEEL_HOLD] 秒のあいだは片膝立ちへ、それ以外は元のしゃがみへ、時定数 [KNEEL_TIME] で寄せる
     * （続けて射るたびに立ち上がらないように）。しゃがむのをやめるか、歩き出すと待たずに戻す。歩いているあいだの形は [chooseTargets] が混ぜる
     */
    private fun updateKneel(input: MotionInput, dt: Float) {
        val d = dt.coerceAtLeast(0f)
        val bowing = input.use == ArmUse.BOW && !input.sleeping
        if (bowing) {
            kneelRight = input.useRight
            kneelHold = KNEEL_HOLD
        } else {
            kneelHold = (kneelHold - d).coerceAtLeast(0f)
        }
        if (!input.crouching || input.limbSwingAmount >= CROUCH_WALK_FULL * 0.5f) kneelHold = 0f
        val target = if (input.crouching && (bowing || kneelHold > 0f)) 1f else 0f
        kneel += (target - kneel) * (1f - exp(-d / KNEEL_TIME))
    }

    /**
     * 足が地面を離れたら、上へ速く動いていれば跳んだとみなし、下へ速く動き続けていれば落ちているとみなす。
     * 段差を下りるときの短い落下ではモーションを変えない。宙で止まっている（ほかのプレイヤーの飛行は分からない）ときは戻す。
     * 自分が飛んでいるとき、または離れてから [FALL_DELAY] 秒たっても跳ぶ・落ちるとみなしていないときは、宙に浮いているとする。
     */
    private fun updateAir(input: MotionInput, dt: Float) {
        if (input.onGround || input.supported || input.sitting || input.riding || input.sleeping || input.climbing) {
            airborne = false
            floating = false
            airTime = 0f
            hoverTime = 0f
            return
        }
        if (input.flying) {
            airborne = false
            floating = true
            airTime = 0f
            hoverTime = 0f
            return
        }
        airTime += dt
        val vy = input.verticalSpeed
        if (!airborne && (vy > JUMP_SPEED || (airTime >= FALL_DELAY && vy < -FALL_SPEED))) {
            airborne = true
            hoverTime = 0f
        }
        if (airborne) {
            hoverTime = if (abs(vy) < HOVER_SPEED) hoverTime + dt else 0f
            if (hoverTime >= HOVER_DELAY) airborne = false
        }
        floating = !airborne && airTime >= FALL_DELAY
    }

    private fun chooseTargets(input: MotionInput) {
        targets.fill(0f)
        val amount = input.limbSwingAmount.coerceIn(0f, 1f)
        when {
            input.sleeping -> targets[MotionSlot.SLEEP.ordinal] = 1f
            input.riding -> {
                // 胴の幅を脚の長さで割った値で、馬の幅の形とストライダーの幅の形を混ぜる（範囲の外はどちらかの形のまま）
                val wide = if (input.rideWidth > 0f && rig.legLength > 0f) ((input.rideWidth / rig.legLength - RIDE_WIDTH_NARROW) / (RIDE_WIDTH_WIDE - RIDE_WIDTH_NARROW)).coerceIn(0f, 1f) else 0f
                targets[MotionSlot.RIDE.ordinal] = 1f - wide
                targets[MotionSlot.RIDE_WIDE.ordinal] = wide
            }
            input.sitting -> targets[MotionSlot.SIT.ordinal] = 1f
            input.climbing -> targets[MotionSlot.CLIMB.ordinal] = 1f
            // 浅い水で跳んだだけでは変えない
            waterTime >= TREAD_DELAY -> targets[MotionSlot.TREAD.ordinal] = 1f
            airborne -> {
                val up = (input.verticalSpeed / JUMP_FALL_SPAN + 0.5f).coerceIn(0f, 1f)
                targets[MotionSlot.JUMP.ordinal] = up
                targets[MotionSlot.FALL.ordinal] = 1f - up
            }
            floating && library[MotionSlot.FLY] != null -> targets[MotionSlot.FLY.ordinal] = 1f
            input.crouching -> {
                val walk = (amount / CROUCH_WALK_FULL).coerceIn(0f, 1f)
                targets[MotionSlot.CROUCH_WALK.ordinal] = walk
                // 止まっている分は、片膝立ちの度合いで片膝立ちと混ぜる
                targets[(if (kneelRight) MotionSlot.CROUCH_BOW_RIGHT else MotionSlot.CROUCH_BOW_LEFT).ordinal] = (1f - walk) * kneel
                targets[MotionSlot.CROUCH_IDLE.ordinal] = (1f - walk) * (1f - kneel)
            }
            else -> {
                val walk = (amount / WALK_FULL).coerceIn(0f, 1f)
                targets[(if (input.sprinting) MotionSlot.RUN else MotionSlot.WALK).ordinal] = walk
                targets[MotionSlot.IDLE.ordinal] = 1f - walk
            }
        }
        // ダッシュ泳ぎは、体が水平になっていく度合いで、ほかの状態から泳ぐモーションへ寄せる
        val swim = input.swimming.coerceIn(0f, 1f)
        if (swim > 0f) {
            for (i in targets.indices) targets[i] *= 1f - swim
            targets[MotionSlot.SWIM.ordinal] += swim
        }
        // 這うのも同じく、体が腹ばいになっていく度合いで這うモーションへ寄せる
        val crawl = input.crawling.coerceIn(0f, 1f)
        if (crawl > 0f) {
            for (i in targets.indices) targets[i] *= 1f - crawl
            targets[MotionSlot.CRAWL.ordinal] += crawl
        }
        // エリトラも同じく、飛び始めに体を起こしていく度合いで滑空するモーションへ寄せる。左右の腕の広げ方（0..1）は、上を向くほど両方を広げ、
        // 曲がる向きの外側を広げ足して内側を締める。両腕を広げた形・片腕を広げた形・締めた形を、それぞれの腕の広げ方になるよう混ぜる
        val glide = input.gliding.coerceIn(0f, 1f)
        if (glide > 0f) {
            val spread = input.glideSpread.coerceIn(0f, 1f)
            val left = (spread - glideTurn * GLIDE_TURN_SPREAD).coerceIn(0f, 1f)
            val right = (spread + glideTurn * GLIDE_TURN_SPREAD).coerceIn(0f, 1f)
            val both = minOf(left, right)
            for (i in targets.indices) targets[i] *= 1f - glide
            targets[MotionSlot.GLIDE_WIDE.ordinal] += glide * both
            targets[MotionSlot.GLIDE_LEFT.ordinal] += glide * (left - both)
            targets[MotionSlot.GLIDE_RIGHT.ordinal] += glide * (right - both)
            targets[MotionSlot.GLIDE.ordinal] += glide * (1f - maxOf(left, right))
        }
        // 激流で回るあいだは、エリトラで飛んでいても泳いでいても、トライデントを持つ手で突き出すモーションにする
        val spin = input.riptide.coerceIn(0f, 1f)
        if (spin > 0f) {
            for (i in targets.indices) targets[i] *= 1f - spin
            targets[(if (input.riptideRight) MotionSlot.RIPTIDE_RIGHT else MotionSlot.RIPTIDE_LEFT).ordinal] += spin
        }
        // 止まる姿勢（繰り返さないもの）は、使い始めるときに頭から流す
        for (s in slots) {
            val i = s.ordinal
            val m = library[s] ?: continue
            if (!m.cycle && !m.loop && weights[i] < MIN_WEIGHT && targets[i] > 0f) times[i] = 0f
        }
    }

    /** 目標の重みへ、時定数 [BLEND_TIME] で近づける。目標の合計は 1 なので、重みの合計も 1 のまま */
    private fun blendWeights(dt: Float) {
        if (!started) {
            targets.copyInto(weights)
            started = true
            return
        }
        val k = 1f - exp(-dt.coerceAtLeast(0f) / BLEND_TIME)
        for (i in weights.indices) weights[i] += (targets[i] - weights[i]) * k
    }

    private fun advance(input: MotionInput, dt: Float) {
        // 足の運び: バニラの脚の振りが進んだ分だけ、混ぜている cycle のモーションの cadence で位相を進める。
        // 登るモーションだけは脚の振りが進まないので、その重みの分は上下に動いた距離で進める（下りるときは逆に回る）
        val swing = if (lastLimbSwing.isNaN()) 0f else (input.limbSwing - lastLimbSwing).coerceIn(0f, MAX_SWING_STEP)
        lastLimbSwing = input.limbSwing
        var w = 0f
        var c = 0f
        for (s in slots) {
            if (s == MotionSlot.CLIMB) continue
            val m = library[s] ?: continue
            if (!m.cycle) continue
            w += weights[s.ordinal]
            c += weights[s.ordinal] * m.cadence
        }
        val cadence = if (w > MIN_WEIGHT) c / w else 1f
        val direction = if (input.forwardSpeed < -BACKWARD_SPEED) -1f else 1f
        val climb = weights[MotionSlot.CLIMB.ordinal]
        val p = phase + swing * SWING_TO_CYCLE * cadence * direction * (1f - climb) + climb * input.verticalSpeed * dt.coerceAtLeast(0f) / CLIMB_CYCLE
        phase = p - floor(p)

        for (s in slots) {
            val m = library[s] ?: continue
            if (m.cycle) continue
            val i = s.ordinal
            val t = times[i] + dt.coerceAtLeast(0f)
            times[i] = if (m.loop && m.length > 0f) t % m.length else minOf(t, m.length)
        }
    }

    private fun pose(input: MotionInput) {
        skinner.resetToRest()

        // 骨ごとに、重みで回転を混ぜる（書かれていない骨は T ポーズのまま）
        for (bone in HumanBone.entries) {
            var q = Quat.IDENTITY
            var acc = 0f
            for (s in slots) {
                val w = weights[s.ordinal]
                if (w < MIN_WEIGHT) continue
                val m = library[s] ?: continue
                val r = m.rotation(bone, timeOf(s)) ?: Quat.IDENTITY
                acc += w
                q = if (acc <= w) r else Quat.slerp(q, r, w / acc)
            }
            local[bone.ordinal] = q
        }
        var hx = 0f
        var hy = 0f
        var hz = 0f
        var total = 0f
        for (s in slots) {
            val w = weights[s.ordinal]
            if (w < MIN_WEIGHT) continue
            val m = library[s] ?: continue
            total += w
            if (!m.hips(timeOf(s), sample)) continue
            hx += sample[0] * w
            hy += sample[1] * w
            hz += sample[2] * w
        }

        // 親から順にモデル空間の回転へ。アバターに無い骨の回転も、ここで子の骨へ持ち越される。
        // 寝ているときは頭の向きを重ねない（横向きの体では、モデル空間の X のまわりの回転が頭の上下にならない）
        val look = if (input.sleeping) Quat.IDENTITY else Quat.axisAngle(Y, input.headYawDeg.coerceIn(-85f, 85f) * TO_RAD) * Quat.axisAngle(X, input.headPitchDeg.coerceIn(-80f, 80f) * TO_RAD)
        val half = Quat.slerp(Quat.IDENTITY, look, 0.5f)
        val attack = input.attackProgress.coerceIn(0f, 1f)
        val swing = if (attack > 0f) Quat.axisAngle(X, -sin(attack * PI.toFloat()) * ATTACK_SWING) else null
        val swingArm = if (input.rightHanded) HumanBone.RIGHT_UPPER_ARM else HumanBone.LEFT_UPPER_ARM
        for (bone in HumanBone.entries) {
            val parent = PARENT[bone.ordinal]
            var w = if (parent < 0) local[bone.ordinal] else world[parent] * local[bone.ordinal]
            // 頭の向きは首と頭で半分ずつ。首が無ければ頭が両方を持つ
            if (bone == HumanBone.NECK || bone == HumanBone.HEAD) w = half * w
            if (swing != null && bone == swingArm) w = swing * w
            val limb = limbOf(bone, input)
            if (limb != null && limb.weight > 0f) {
                val k = limb.weight.coerceAtMost(1f)
                val down = LIMB_DOWN[bone.ordinal]
                w = if (down != null) {
                    // 付け根の骨: T ポーズの向きから真下へ向けてから、バニラの角度で回す
                    Quat.slerp(w, limb.rotation() * down, k)
                } else {
                    // その先の骨: 親に対する曲がりをなくしてまっすぐにする
                    world[parent] * Quat.slerp(local[bone.ordinal], Quat.IDENTITY, k)
                }
            }
            world[bone.ordinal] = w.normalized()
        }
        val blended = if (total > MIN_WEIGHT) Vec3(hx, hy, hz) * (rig.legLength / total) else Vec3.ZERO
        // 片膝立ちは、膝と足をアバターの脚の長さに合わせて地面に着け直す（膝をつくのは引く手の側）
        val kneeling = weights[MotionSlot.CROUCH_BOW_RIGHT.ordinal] + weights[MotionSlot.CROUCH_BOW_LEFT.ordinal]
        val hips = if (kneeling > MIN_WEIGHT) kneelGrounding.apply(world, blended, backLeft = kneelRight, weight = kneeling) else blended
        val u = use
        if (usePose != null && u != null && useWeight > MIN_WEIGHT) {
            // 弓で横向きに立つのは、足を止めて立つ・しゃがむモーションの分だけ（歩く・泳ぐ・乗るあいだは胸だけひねる）。片膝立ちのモーションは自分で腰を回すので入れない
            val stance = weights[MotionSlot.IDLE.ordinal] + weights[MotionSlot.CROUCH_IDLE.ordinal]
            usePose.apply(world, local, hips, u, useRight, useTicks, input.headYawDeg, input.headPitchDeg, input.itemScale, useWeight, stance, lastDt)
        }
        rig.poseNormalized(world)
        if (total > MIN_WEIGHT) rig.offsetHips(hips)
    }

    private fun timeOf(s: MotionSlot): Float = if (library[s]?.cycle == true) phase else times[s.ordinal]

    private fun limbOf(bone: HumanBone, input: MotionInput): LimbAngles? = when (bone) {
        HumanBone.RIGHT_UPPER_ARM, HumanBone.RIGHT_LOWER_ARM, HumanBone.RIGHT_HAND -> input.rightArm
        HumanBone.LEFT_UPPER_ARM, HumanBone.LEFT_LOWER_ARM, HumanBone.LEFT_HAND -> input.leftArm
        HumanBone.RIGHT_UPPER_LEG, HumanBone.RIGHT_LOWER_LEG, HumanBone.RIGHT_FOOT -> input.rightLeg
        HumanBone.LEFT_UPPER_LEG, HumanBone.LEFT_LOWER_LEG, HumanBone.LEFT_FOOT -> input.leftLeg
        else -> null
    }

    internal companion object {
        val X = Vec3(1f, 0f, 0f)
        val Y = Vec3(0f, 1f, 0f)
        val TO_RAD = (PI / 180.0).toFloat()

        /**
         * 手足の付け根の骨を、T ポーズの向き（腕は横、脚は下）から真下へ向ける回転。付け根でない骨は null。
         * 右腕（−X）と左腕（+X）は前後の軸のまわりに回して下ろすので、手のひらは体の側を向く（バニラの腕と同じ）
         */
        val LIMB_DOWN: Array<Quat?> = arrayOfNulls<Quat>(HumanBone.entries.size).also {
            it[HumanBone.RIGHT_UPPER_ARM.ordinal] = Quat.axisAngle(Vec3(0f, 0f, 1f), (PI / 2).toFloat())
            it[HumanBone.LEFT_UPPER_ARM.ordinal] = Quat.axisAngle(Vec3(0f, 0f, 1f), (-PI / 2).toFloat())
            it[HumanBone.RIGHT_UPPER_LEG.ordinal] = Quat.IDENTITY
            it[HumanBone.LEFT_UPPER_LEG.ordinal] = Quat.IDENTITY
        }

        /** バニラの脚の振り（limbSwing × 0.6662 ラジアン）を、周期の数へ直す係数 */
        val SWING_TO_CYCLE = (0.6662 / (2 * PI)).toFloat()

        /** 1 フレームで進める脚の振りの上限（アバターを作り直したときなどの飛びを抑える） */
        const val MAX_SWING_STEP = 3f

        /** 重みを目標へ近づける時定数（秒）。0.15 秒で 95% */
        const val BLEND_TIME = 0.05f
        const val MIN_WEIGHT = 1e-3f

        /** 物を使う腕の形へ寄せる・戻す時定数（秒） */
        const val USE_TIME = 0.05f

        /** 片膝立ちへ寄せる・戻す時定数（秒。0.36 秒で 95%）と、弓を放してからも膝をついている時間（秒） */
        const val KNEEL_TIME = 0.12f
        const val KNEEL_HOLD = 1f

        /** 歩きの強さがこの値で、歩く・走るのモーションだけになる */
        const val WALK_FULL = 0.6f
        const val CROUCH_WALK_FULL = 0.2f

        /** 跳んだとみなす上向きの速さ、落ちているとみなす下向きの速さ（ブロック/秒）と、落ちるとみなすまでの時間（秒） */
        const val JUMP_SPEED = 2f
        const val FALL_SPEED = 2f
        const val FALL_DELAY = 0.25f

        /** この幅の上下の速さで、跳ぶと落ちるのモーションを混ぜる（ブロック/秒） */
        const val JUMP_FALL_SPAN = 6f

        /** 宙で止まっているとみなす上下の速さと時間 */
        const val HOVER_SPEED = 1f
        const val HOVER_DELAY = 0.3f

        /** この速さより速く後ろへ動いていれば、足の運びを逆に回す（ブロック/秒） */
        const val BACKWARD_SPEED = 0.5f

        /** 攻撃・使用で腕を前へ振り上げるいちばん大きい角度（ラジアン） */
        const val ATTACK_SWING = 1.3f

        /**
         * またがるモーションが合わせた、乗る位置での動物の胴の半分の幅（脚の長さを 1 とする）。[MotionSlot.RIDE] は馬、[MotionSlot.RIDE_WIDE] はストライダーで、
         * すねの内側が胴の横にちょうど沿う（tools/motions/make_motions.py の RIDE・RIDE_WIDE）
         */
        const val RIDE_WIDTH_NARROW = 0.36f
        const val RIDE_WIDTH_WIDE = 0.52f

        /** 水の中で地面を離れてから立ち泳ぎにするまでの時間（秒） */
        const val TREAD_DELAY = 0.3f

        /** はしご・つたを上下にこれだけ動くと、登るモーションが 1 周する（ブロック。両手を 1 回ずつ上の段へ伸ばす） */
        const val CLIMB_CYCLE = 1.2f

        /** 滑空で曲がる向き（[MotionInput.glideTurn]）をなめらかにする時定数（秒） */
        const val GLIDE_TURN_TIME = 0.3f

        /** 滑空でいっぱいに曲がったときに、外側の腕を広げ足し、内側の腕を締める量（腕の広げ方 0..1 に対して） */
        const val GLIDE_TURN_SPREAD = 0.6f

        /** Humanoid の骨の親の番号（アバターが持っていない骨も含めた、決まった親子関係）。無ければ -1 */
        val PARENT: IntArray = IntArray(HumanBone.entries.size) { i -> HumanBone.PARENT[HumanBone.entries[i]]?.ordinal ?: -1 }
    }
}
