package net.reiga7953.keshin.mod.client.render

import net.reiga7953.keshin.anim.LimbAngles
import net.minecraft.client.Minecraft
import net.minecraft.client.model.HumanoidModel
import net.minecraft.client.model.geom.ModelLayers
import net.minecraft.client.model.geom.ModelPart
import net.minecraft.client.model.player.PlayerModel
import net.minecraft.client.renderer.entity.state.AvatarRenderState
import net.minecraft.core.Direction
import net.minecraft.util.Mth
import net.minecraft.world.entity.Pose
import net.minecraft.world.entity.player.Player
import org.joml.Matrix4f
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sqrt

/**
 * バニラがそのフレームのプレイヤーに決めた体の置き方と手足の角度（描画状態から読む）。アバターごとに 1 つ持ち、プレイヤーを描くたびに読み直す。
 * 姿勢の計算（[AvatarRenderHook.pose]）と描画はこれを使う。描く前に姿勢を計算するところ（フェイスミラー）では、前のフレームの値になる。
 *
 * 体の置き方（[body]）は、バニラの LivingEntityRenderer・AvatarRenderer の setupRotations の式を写したもの（設計書「体の回し方」）。
 * バニラはモデルを −Z 向きに作って Y のまわりに 180° 回してから置くが、アバターは +Z 向きなので、その 180° を挟んだ形に直してある
 * （X と Z のまわりの回転は逆向き、ずらしは X と Z が逆）。寝る（ベッド）ときもバニラと同じく、ベッドの向きに仰向けで横にして置き、
 * 寝るモーション（右を下にした横向き）で横向きにする。体の高さは、胴と頭・腕と脚の付け根のいちばん低いところがベッドの上の面に来るようずらす（[bedLift]）。
 *
 * 手足の角度は、描画に使うものとは別のプレイヤーのモデルに、同じ描画状態で HumanoidModel.setupAnim を計算させて読む
 * （物を使うあいだの腕の形は、Mod が足したものも含めてそこで決まる）。
 *
 * - 物を使うあいだの腕: 腕の形が「素手」「持っているだけ」でない腕と、両手で使う形（弓・クロスボウ）のときの反対の腕は、バニラの角度にする
 * - 泳ぐ・這う: 手足を、泳ぐ度合い（swimAmount）の重みでバニラの角度に寄せる。頭の上下もバニラ
 * - エリトラ: 手足を、飛び始めの体の起こし方（fallFlyingScale）の重みでバニラの角度に寄せる。頭の上下もバニラ（前を見る）
 * - 激流の回転: 手足をバニラの角度にする
 */
class VanillaBody {
    /** アバターのモデル空間（大きさはまだ掛けない）から、エンティティの描画の空間（足元が原点、ブロック単位）への行列 */
    val body = Matrix4f()

    /** [body] を一度でも読んだか */
    var hasBody = false
        private set

    var rightArm: LimbAngles? = null
        private set
    var leftArm: LimbAngles? = null
        private set
    var rightLeg: LimbAngles? = null
        private set
    var leftLeg: LimbAngles? = null
        private set

    /** 体に対する頭の上下（度。正で下）。バニラが決めないときは NaN（視線のまま） */
    var headPitchDeg = Float.NaN
        private set

    /** ベッドで横になっている（寝ていて、ベッドの向きが分かり、倒れても激流で回ってもいない）。[body] に [bedLift] を入れる */
    var inBed = false
        private set

    /**
     * ベッドで横になっているあいだ、体をベッドの上の面に着けるため上へずらす量（ブロック。下へなら負）。
     * 描いた姿勢から測って決め（[fitToBed]）、次に [read] するときから [body] に入れる。横になっていなければ 0
     */
    var bedLift = 0f
        private set

    fun read(state: AvatarRenderState) {
        inBed = state.hasPose(Pose.SLEEPING) && state.bedOrientation != null && state.deathTime <= 0f && !state.isAutoSpinAttack
        if (!inBed) bedLift = 0f
        bodyMatrix(state, body, bedLift)
        hasBody = true
        rightArm = null
        leftArm = null
        rightLeg = null
        leftLeg = null
        headPitchDeg = Float.NaN
        val right = posed(state.rightArmPose, state.leftArmPose)
        val left = posed(state.leftArmPose, state.rightArmPose)
        val limbs = when {
            state.isAutoSpinAttack -> 1f
            state.isFallFlying -> state.fallFlyingScale()
            else -> state.swimAmount
        }
        if (!right && !left && limbs <= 0f) return
        val m = model
        m.setupAnim(state)
        rightArm = if (right) angles(m.rightArm, 1f) else angles(m.rightArm, limbs)
        leftArm = if (left) angles(m.leftArm, 1f) else angles(m.leftArm, limbs)
        rightLeg = angles(m.rightLeg, limbs)
        leftLeg = angles(m.leftLeg, limbs)
        if (state.isFallFlying || state.swimAmount > 0f) headPitchDeg = m.head.xRot * Mth.RAD_TO_DEG
    }

    /**
     * ベッドで横になっているとき、変形した姿勢から [bedLift] を測り直す。
     * [lowest] はモデルの空間の向き (dx, dy, dz) との内積がいちばん小さい頂点の値（胴と頭・腕と脚の付け根。[net.reiga7953.keshin.avatar.AvatarDriver.lowestTrunk]）、
     * [scale] はアバターを描く倍率（[AvatarRenderHook.applyModelTransform] で [body] のあとに掛けるもの）。
     * 描くときの点の高さは body·(scale·p) の y なので、body の 2 行目 × scale の向きに測る。body には今のずらしが入っているので、それを引いてからベッドの上の面に合わせる
     */
    fun fitToBed(scale: Float, lowest: (Float, Float, Float) -> Float) {
        if (!inBed) return
        val low = lowest(body.m01() * scale, body.m11() * scale, body.m21() * scale)
        if (!low.isNaN()) bedLift = BED_TOP - (low + body.m31() - bedLift)
    }

    /**
     * 描画状態を読む前（フェイスミラーが先に姿勢を計算するときの最初のフレーム）は、体の向きだけで置く
     */
    fun body(player: Player, partialTick: Float): Matrix4f {
        if (hasBody) return body
        return Matrix4f().rotateY(-Mth.rotLerp(partialTick, player.yBodyRotO, player.yBodyRot) * Mth.DEG_TO_RAD).scale(player.scale)
    }

    private companion object {
        /** 角度を計算させるためだけのモデル。描画スレッドで初めて使うときに作る */
        val model: PlayerModel by lazy(LazyThreadSafetyMode.NONE) { PlayerModel(Minecraft.getInstance().entityModels.bakeLayer(ModelLayers.PLAYER), false) }

        /** この腕の形がバニラの角度で腕を置くか。[other] は反対の腕の形 */
        fun posed(own: HumanoidModel.ArmPose, other: HumanoidModel.ArmPose): Boolean =
            (own != HumanoidModel.ArmPose.EMPTY && own != HumanoidModel.ArmPose.ITEM) || other.isTwoHanded

        fun angles(part: ModelPart, weight: Float): LimbAngles? = if (weight <= 0f) null else LimbAngles(part.xRot, part.yRot, part.zRot, weight)

        /**
         * 寝ているプレイヤーの位置（ベッドのブロックの底から 0.6875 上。LivingEntity.setPosToBed）から見た、ベッドの上の面（9/16。BedBlock の形）の高さ
         */
        const val BED_TOP = 9f / 16f - 0.6875f

        /**
         * バニラの setupRotations（LivingEntityRenderer の後に AvatarRenderer が足す分）を、アバターの向きに直して [m] に入れる。
         * [bedLift] はベッドで横になっているとき体を上へずらす量（[VanillaBody.bedLift]）
         */
        fun bodyMatrix(state: AvatarRenderState, m: Matrix4f, bedLift: Float = 0f) {
            var bodyRot = state.bodyRot
            // 凍えて震える
            if (state.isFullyFrozen) bodyRot += (cos(floor(state.ageInTicks) * 3.25) * PI * 0.4).toFloat()
            val sleeping = state.hasPose(Pose.SLEEPING)
            m.identity()
            // 寝ているときは、頭がベッドの頭の側に来るよう、ベッドの向きの逆へ（立ったときの目の高さ − 0.1）ずらす（LivingEntityRenderer.submit。大きさを掛ける前）。
            // 上へは、体をベッドの上の面に着ける分（bedLift）だけずらす
            val bed = state.bedOrientation
            if (sleeping && bed != null) {
                val headOffset = state.eyeHeight - 0.1f
                m.translate(-bed.stepX * headOffset, bedLift, -bed.stepZ * headOffset)
            }
            m.scale(state.scale)
            if (sleeping && state.deathTime <= 0f && !state.isAutoSpinAttack) {
                // バニラは Ry(ベッドの向き)·Rz(90°)·Ry(270°) で横にする。アバターは +Z 向きなので、最後に Ry(180°) を足して Ry(ベッドの向き)·Rz(90°)·Ry(90°)。顔は上を向く
                val angle = if (bed != null) sleepDirectionToRotation(bed) else bodyRot
                m.rotateY(angle * Mth.DEG_TO_RAD).rotateZ(PI.toFloat() / 2f).rotateY(PI.toFloat() / 2f)
            } else {
                // バニラの Ry(180° − bodyRot) に最後の Ry(180°) を畳んだもの。寝ているときはバニラも体の向きを使わないので、Ry(180°) だけ
                m.rotateY(if (sleeping) PI.toFloat() else -bodyRot * Mth.DEG_TO_RAD)
                when {
                    state.deathTime > 0f -> {
                        val fall = min(sqrt((state.deathTime - 1f) / 20f * 1.6f), 1f)
                        m.rotateZ(-fall * 90f * Mth.DEG_TO_RAD)
                    }
                    state.isAutoSpinAttack -> {
                        m.rotateX((90f + state.xRot) * Mth.DEG_TO_RAD)
                        m.rotateY(state.ageInTicks * -75f * Mth.DEG_TO_RAD)
                    }
                    state.isUpsideDown -> {
                        m.translate(0f, (state.boundingBoxHeight + 0.1f) / state.scale, 0f)
                        m.rotateZ(PI.toFloat())
                    }
                }
            }
            if (state.isFallFlying) {
                if (!state.isAutoSpinAttack) m.rotateX(state.fallFlyingScale() * (90f + state.xRot) * Mth.DEG_TO_RAD)
                if (state.shouldApplyFlyingYRot) m.rotateY(state.flyingYRot)
            } else if (state.swimAmount > 0f) {
                val target = if (state.isInWater) -90f - state.xRot else -90f
                m.rotateX(-Mth.lerp(state.swimAmount, 0f, target) * Mth.DEG_TO_RAD)
                if (state.isVisuallySwimming) m.translate(0f, -1f, -0.3f)
            }
        }

        /** ベッドの向きから、寝ている体の Y のまわりの角度（度。LivingEntityRenderer.sleepDirectionToRotation と同じ） */
        fun sleepDirectionToRotation(direction: Direction): Float = when (direction) {
            Direction.SOUTH -> 90f
            Direction.WEST -> 0f
            Direction.NORTH -> 270f
            Direction.EAST -> 180f
            else -> 0f
        }
    }
}
