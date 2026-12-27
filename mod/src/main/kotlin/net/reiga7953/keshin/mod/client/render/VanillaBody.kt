package net.reiga7953.keshin.mod.client.render

import net.reiga7953.keshin.anim.LimbAngles
import net.reiga7953.keshin.avatar.AvatarDriver
import net.minecraft.client.Minecraft
import net.minecraft.client.model.HumanoidModel
import net.minecraft.client.model.geom.ModelLayers
import net.minecraft.client.model.geom.ModelPart
import net.minecraft.client.model.player.PlayerModel
import net.minecraft.client.renderer.entity.state.AvatarRenderState
import net.minecraft.core.Direction
import net.minecraft.util.Mth
import net.minecraft.world.entity.Avatar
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
 * 寝るモーション（右を下にした横向き）で横向きにする。
 *
 * 体を面に着ける置き方（[contact]）では、体の高さを描いた姿勢から測って上下にずらす（[lift]・[fit]）。体つきで着く高さが違うため:
 * - ベッド: 胴と頭・腕と脚の付け根のいちばん低いところを、ベッドの上の面に合わせる
 * - 乗り物・動物: 腰のいちばん低いところ（尻と股）を、プレイヤーの乗る点（足元から 0.6 × 大きさ上。Avatar.DEFAULT_VEHICLE_ATTACHMENT）に合わせる。
 *   乗る点は乗り物の座面（馬なら背中の上の面）で、バニラのプレイヤーも前へ出した脚の裏がそこに着く
 * - 床（這う）: 体のいちばん低いところ（揺れものを除くすべての部位。胸か、肘と前腕か、膝）を、足元（床）に合わせる
 *
 * 手足の角度は、描画に使うものとは別のプレイヤーのモデルに、同じ描画状態で HumanoidModel.setupAnim を計算させて読む
 * （物を使うあいだの腕の形は、Mod が足したものも含めてそこで決まる）。
 *
 * - 物を使うあいだの腕: 腕の形が「素手」「持っているだけ」でない腕と、両手で使う形（弓・クロスボウ）のときの反対の腕は、バニラの角度にする
 * - 泳ぐ（水の中のダッシュ泳ぎ）: 手足は core の泳ぐモーション（平泳ぎ）のまま。頭の上下はバニラ（前を見る）
 * - 這う（水の外）: 手足は core の這うモーション（ほふく前進）のまま。頭の上下はバニラ（前を見る）
 * - エリトラ: 手足は core の滑空するモーションのまま。頭の上下はバニラ（前を見る）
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

    /**
     * エリトラで飛んでいるとき、バニラが体を長い軸のまわりに傾ける角度（ラジアン。flyingYRot。動く向きより左を見ると負で、体の左を下げる）。
     * 飛んでいないときは 0
     */
    var flyingRollRad = 0f
        private set

    /** 体を着ける面。[body] に [lift] を入れる */
    enum class Contact {
        NONE,

        /** ベッドで横になっている（寝ていて、ベッドの向きが分かり、倒れても激流で回ってもいない） */
        BED,

        /** 乗り物か動物に乗っている */
        SEAT,

        /** 水の外で腹ばいになって這っている（泳ぐ姿勢） */
        FLOOR,
    }

    var contact = Contact.NONE
        private set

    /** [contact] の面の高さ（足元からのブロック）。ベッドは [BED_TOP]、乗り物は乗る点、床は 0 */
    private var surface = 0f

    /**
     * 体を [contact] の面に着けるため上へずらす量（ブロック。下へなら負）。
     * 描いた姿勢から測って決め（[fit]）、次に [read] するときから [body] に入れる。面が変わると 0 から測り直す
     */
    var lift = 0f
        private set

    fun read(state: AvatarRenderState) {
        val next = when {
            state.hasPose(Pose.SLEEPING) -> if (state.bedOrientation != null && state.deathTime <= 0f && !state.isAutoSpinAttack) Contact.BED else Contact.NONE
            state.isPassenger -> Contact.SEAT
            state.isVisuallySwimming && !state.isInWater -> Contact.FLOOR
            else -> Contact.NONE
        }
        if (next != contact) lift = 0f
        contact = next
        surface = when (next) {
            Contact.BED -> BED_TOP
            Contact.FLOOR -> 0f
            else -> (Avatar.DEFAULT_VEHICLE_ATTACHMENT.y * state.scale).toFloat()
        }
        bodyMatrix(state, body, if (next == Contact.NONE) 0f else lift)
        hasBody = true
        flyingRollRad = if (state.isFallFlying && state.shouldApplyFlyingYRot) state.flyingYRot else 0f
        rightArm = null
        leftArm = null
        rightLeg = null
        leftLeg = null
        headPitchDeg = Float.NaN
        val right = posed(state.rightArmPose, state.leftArmPose)
        val left = posed(state.leftArmPose, state.rightArmPose)
        val limbs = when {
            state.isAutoSpinAttack -> 1f
            else -> 0f
        }
        if (!right && !left && limbs <= 0f && !state.isFallFlying && state.swimAmount <= 0f) return
        val m = model
        m.setupAnim(state)
        rightArm = if (right) angles(m.rightArm, 1f) else angles(m.rightArm, limbs)
        leftArm = if (left) angles(m.leftArm, 1f) else angles(m.leftArm, limbs)
        rightLeg = angles(m.rightLeg, limbs)
        leftLeg = angles(m.leftLeg, limbs)
        if (state.isFallFlying || state.swimAmount > 0f) headPitchDeg = m.head.xRot * Mth.RAD_TO_DEG
    }

    /**
     * 体を面に着けているとき、[driver] が変形した姿勢から [lift] を測り直す。測る頂点はベッドなら胴と頭・腕と脚の付け根（AvatarDriver.lowestTrunk）、
     * 乗り物なら腰（AvatarDriver.lowestSeat）、床なら体のすべての部位（AvatarDriver.lowestBody）。[scale] はアバターを描く倍率（[AvatarRenderHook.applyModelTransform] で [body] のあとに掛けるもの）。
     * 描くときの点の高さは body·(scale·p) の y なので、body の 2 行目 × scale の向きに測る。body には今のずらしが入っているので、それを引いてからベッドの上の面に合わせる
     */
    fun fit(scale: Float, driver: AvatarDriver) {
        val dx = body.m01() * scale
        val dy = body.m11() * scale
        val dz = body.m21() * scale
        val low = when (contact) {
            Contact.NONE -> return
            Contact.BED -> driver.lowestTrunk(dx, dy, dz)
            Contact.SEAT -> driver.lowestSeat(dx, dy, dz)
            Contact.FLOOR -> driver.lowestBody(dx, dy, dz)
        }
        if (!low.isNaN()) lift = surface - (low + body.m31() - lift)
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
         * [lift] は体を面に着けるため上へずらす量（[VanillaBody.lift]）
         */
        fun bodyMatrix(state: AvatarRenderState, m: Matrix4f, lift: Float = 0f) {
            var bodyRot = state.bodyRot
            // 凍えて震える
            if (state.isFullyFrozen) bodyRot += (cos(floor(state.ageInTicks) * 3.25) * PI * 0.4).toFloat()
            val sleeping = state.hasPose(Pose.SLEEPING)
            m.identity()
            // 乗り物では、まず体を乗る点に合わせてずらす（寝ているときは下でベッドの頭の側へのずらしと一緒に入れる）
            if (!sleeping && lift != 0f) m.translate(0f, lift, 0f)
            // 寝ているときは、頭がベッドの頭の側に来るよう、ベッドの向きの逆へ（立ったときの目の高さ − 0.1）ずらす（LivingEntityRenderer.submit。大きさを掛ける前）。
            // 上へは、体をベッドの上の面に着ける分（lift）だけずらす
            val bed = state.bedOrientation
            if (sleeping && bed != null) {
                val headOffset = state.eyeHeight - 0.1f
                m.translate(-bed.stepX * headOffset, lift, -bed.stepZ * headOffset)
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
