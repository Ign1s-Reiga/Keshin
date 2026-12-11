package net.reiga7953.keshin.anim

import net.reiga7953.keshin.humanoid.HumanBone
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
    val sprinting: Boolean = false,
    val onGround: Boolean = true,
    /** 地面に立っていなくても体が支えられている（水の中・はしご・飛行・エリトラ）。跳ぶ・落ちるのモーションにしない */
    val supported: Boolean = false,
    /** 上下の速さ（ブロック/秒。上が正） */
    val verticalSpeed: Float = 0f,
    /** 体の前への速さ（ブロック/秒）。負なら後ろへ歩いている */
    val forwardSpeed: Float = 0f,
    /** 0..1。攻撃・使用の腕振り */
    val attackProgress: Float = 0f,
    val rightHanded: Boolean = true,
)

/**
 * プレイヤーの状態から同梱のモーションを選んで混ぜ、Humanoid ボーンを置く（設計書「モーション」）。
 *
 * 1. 状態から、モーションごとの目標の重みを決める
 * 2. 重みを目標へなめらかに近づける
 * 3. 歩く・走るの位相を、バニラの脚の振りの進みで進める
 * 4. 骨ごとに、重みで回転と腰のずれを混ぜる
 * 5. 親から順にモデル空間の回転にし、頭の向きと攻撃・使用の腕振りを重ねる
 */
class MotionPlayer(
    private val skinner: Skinner,
    private val rig: HumanoidRig,
    private val library: MotionLibrary = MotionLibrary.builtIn,
) {
    private val slots = MotionSlot.entries
    private val weights = FloatArray(slots.size)
    private val targets = FloatArray(slots.size)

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
    private var airTime = 0f
    private var hoverTime = 0f

    /** 脚の長さ（T ポーズでの股関節の高さ）。モーションの腰のずれはこれを 1 として書く */
    private val legLength = listOfNotNull(rig.tposePosition(HumanBone.LEFT_UPPER_LEG), rig.tposePosition(HumanBone.RIGHT_UPPER_LEG))
        .map { it.y }.average().toFloat().takeIf { it > 0.05f } ?: 0.8f

    private val local = Array(HumanBone.entries.size) { Quat.IDENTITY }
    private val world = Array(HumanBone.entries.size) { Quat.IDENTITY }
    private val sample = FloatArray(3)

    fun weight(slot: MotionSlot): Float = weights[slot.ordinal]

    fun update(input: MotionInput, dt: Float) {
        updateAir(input, dt)
        chooseTargets(input)
        blendWeights(dt)
        advance(input, dt)
        pose(input)
    }

    /**
     * 足が地面を離れたら、上へ速く動いていれば跳んだとみなし、下へ速く動き続けていれば落ちているとみなす。
     * 段差を下りるときの短い落下ではモーションを変えない。宙で止まっている（ほかのプレイヤーの飛行は分からない）ときは戻す。
     */
    private fun updateAir(input: MotionInput, dt: Float) {
        if (input.onGround || input.supported || input.sitting) {
            airborne = false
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
    }

    private fun chooseTargets(input: MotionInput) {
        targets.fill(0f)
        val amount = input.limbSwingAmount.coerceIn(0f, 1f)
        when {
            input.sitting -> targets[MotionSlot.SIT.ordinal] = 1f
            airborne -> {
                val up = (input.verticalSpeed / JUMP_FALL_SPAN + 0.5f).coerceIn(0f, 1f)
                targets[MotionSlot.JUMP.ordinal] = up
                targets[MotionSlot.FALL.ordinal] = 1f - up
            }
            input.crouching -> {
                val walk = (amount / CROUCH_WALK_FULL).coerceIn(0f, 1f)
                targets[MotionSlot.CROUCH_WALK.ordinal] = walk
                targets[MotionSlot.CROUCH_IDLE.ordinal] = 1f - walk
            }
            else -> {
                val walk = (amount / WALK_FULL).coerceIn(0f, 1f)
                targets[(if (input.sprinting) MotionSlot.RUN else MotionSlot.WALK).ordinal] = walk
                targets[MotionSlot.IDLE.ordinal] = 1f - walk
            }
        }
        // 止まる姿勢（繰り返さないもの）は、使い始めるときに頭から流す
        for (s in slots) {
            val i = s.ordinal
            if (!library[s].cycle && !library[s].loop && weights[i] < MIN_WEIGHT && targets[i] > 0f) times[i] = 0f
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
        // 足の運び: バニラの脚の振りが進んだ分だけ、混ぜている cycle のモーションの cadence で位相を進める
        val swing = if (lastLimbSwing.isNaN()) 0f else (input.limbSwing - lastLimbSwing).coerceIn(0f, MAX_SWING_STEP)
        lastLimbSwing = input.limbSwing
        var w = 0f
        var c = 0f
        for (s in slots) {
            val m = library[s]
            if (!m.cycle) continue
            w += weights[s.ordinal]
            c += weights[s.ordinal] * m.cadence
        }
        val cadence = if (w > MIN_WEIGHT) c / w else 1f
        val direction = if (input.forwardSpeed < -BACKWARD_SPEED) -1f else 1f
        val p = phase + swing * SWING_TO_CYCLE * cadence * direction
        phase = p - floor(p)

        for (s in slots) {
            val m = library[s]
            if (m.cycle) continue
            val i = s.ordinal
            val t = times[i] + dt.coerceAtLeast(0f)
            times[i] = if (m.loop) t % m.length else minOf(t, m.length)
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
                val r = if (library[s].sampleBone(bone, timeOf(s), sample)) euler(sample) else Quat.IDENTITY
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
            total += w
            if (!library[s].sampleHips(timeOf(s), sample)) continue
            hx += sample[0] * w
            hy += sample[1] * w
            hz += sample[2] * w
        }

        // 親から順にモデル空間の回転へ。アバターに無い骨の回転も、ここで子の骨へ持ち越される
        val look = Quat.axisAngle(Y, input.headYawDeg.coerceIn(-85f, 85f) * TO_RAD) * Quat.axisAngle(X, input.headPitchDeg.coerceIn(-80f, 80f) * TO_RAD)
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
            world[bone.ordinal] = w.normalized()
        }
        rig.poseNormalized(world)
        if (total > MIN_WEIGHT) rig.offsetHips(Vec3(hx, hy, hz) * (legLength / total))
    }

    private fun timeOf(s: MotionSlot): Float = if (library[s].cycle) phase else times[s.ordinal]

    /** [x, y, z]（度）を、z → y → x の順に回す回転にする（q = Rx·Ry·Rz） */
    private fun euler(v: FloatArray): Quat =
        Quat.axisAngle(X, v[0] * TO_RAD) * Quat.axisAngle(Y, v[1] * TO_RAD) * Quat.axisAngle(Z, v[2] * TO_RAD)

    private companion object {
        val X = Vec3(1f, 0f, 0f)
        val Y = Vec3(0f, 1f, 0f)
        val Z = Vec3(0f, 0f, 1f)
        val TO_RAD = (PI / 180.0).toFloat()

        /** バニラの脚の振り（limbSwing × 0.6662 ラジアン）を、周期の数へ直す係数 */
        val SWING_TO_CYCLE = (0.6662 / (2 * PI)).toFloat()

        /** 1 フレームで進める脚の振りの上限（アバターを作り直したときなどの飛びを抑える） */
        const val MAX_SWING_STEP = 3f

        /** 重みを目標へ近づける時定数（秒）。0.15 秒で 95% */
        const val BLEND_TIME = 0.05f
        const val MIN_WEIGHT = 1e-3f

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

        /** Humanoid の骨の親（アバターが持っていない骨も含めた、決まった親子関係）。無ければ -1 */
        val PARENT: IntArray = IntArray(HumanBone.entries.size) { i ->
            when (HumanBone.entries[i]) {
                HumanBone.HIPS -> null
                HumanBone.SPINE -> HumanBone.HIPS
                HumanBone.CHEST -> HumanBone.SPINE
                HumanBone.UPPER_CHEST -> HumanBone.CHEST
                HumanBone.NECK -> HumanBone.UPPER_CHEST
                HumanBone.HEAD -> HumanBone.NECK
                HumanBone.LEFT_SHOULDER, HumanBone.RIGHT_SHOULDER -> HumanBone.UPPER_CHEST
                HumanBone.LEFT_UPPER_ARM -> HumanBone.LEFT_SHOULDER
                HumanBone.LEFT_LOWER_ARM -> HumanBone.LEFT_UPPER_ARM
                HumanBone.LEFT_HAND -> HumanBone.LEFT_LOWER_ARM
                HumanBone.RIGHT_UPPER_ARM -> HumanBone.RIGHT_SHOULDER
                HumanBone.RIGHT_LOWER_ARM -> HumanBone.RIGHT_UPPER_ARM
                HumanBone.RIGHT_HAND -> HumanBone.RIGHT_LOWER_ARM
                HumanBone.LEFT_UPPER_LEG, HumanBone.RIGHT_UPPER_LEG -> HumanBone.HIPS
                HumanBone.LEFT_LOWER_LEG -> HumanBone.LEFT_UPPER_LEG
                HumanBone.LEFT_FOOT -> HumanBone.LEFT_LOWER_LEG
                HumanBone.LEFT_TOES -> HumanBone.LEFT_FOOT
                HumanBone.RIGHT_LOWER_LEG -> HumanBone.RIGHT_UPPER_LEG
                HumanBone.RIGHT_FOOT -> HumanBone.RIGHT_LOWER_LEG
                HumanBone.RIGHT_TOES -> HumanBone.RIGHT_FOOT
            }?.ordinal ?: -1
        }
    }
}
