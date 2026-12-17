package net.reiga7953.keshin.mod.client.render

import net.reiga7953.keshin.anim.LimbAngles
import net.minecraft.client.Minecraft
import net.minecraft.client.model.HumanoidModel
import net.minecraft.client.model.geom.ModelLayers
import net.minecraft.client.model.geom.ModelPart
import net.minecraft.client.model.player.PlayerModel
import net.minecraft.client.renderer.entity.state.AvatarRenderState

/**
 * バニラがそのフレームのプレイヤーに決めた手足の角度（描画状態から読む）。アバターごとに 1 つ持ち、プレイヤーを描くたびに読み直す。
 * 姿勢の計算（[AvatarRenderHook.pose]）はこれを使う。描く前に姿勢を計算するところ（フェイスミラー）では、前のフレームの値になる。
 *
 * 角度は、描画に使うものとは別のプレイヤーのモデルに、同じ描画状態で HumanoidModel.setupAnim を計算させて読む
 * （物を使うあいだの腕の形は、Mod が足したものも含めてそこで決まる）。
 *
 * - 物を使うあいだの腕: 腕の形が「素手」「持っているだけ」でない腕と、両手で使う形（弓・クロスボウ）のときの反対の腕は、バニラの角度にする
 */
class VanillaBody {
    var rightArm: LimbAngles? = null
        private set
    var leftArm: LimbAngles? = null
        private set
    var rightLeg: LimbAngles? = null
        private set
    var leftLeg: LimbAngles? = null
        private set

    fun read(state: AvatarRenderState) {
        val right = posed(state.rightArmPose, state.leftArmPose)
        val left = posed(state.leftArmPose, state.rightArmPose)
        rightArm = null
        leftArm = null
        rightLeg = null
        leftLeg = null
        if (!right && !left) return
        val m = model
        m.setupAnim(state)
        if (right) rightArm = angles(m.rightArm)
        if (left) leftArm = angles(m.leftArm)
    }

    private companion object {
        /** 角度を計算させるためだけのモデル。描画スレッドで初めて使うときに作る */
        val model: PlayerModel by lazy(LazyThreadSafetyMode.NONE) { PlayerModel(Minecraft.getInstance().entityModels.bakeLayer(ModelLayers.PLAYER), false) }

        /** この腕の形がバニラの角度で腕を置くか。[other] は反対の腕の形 */
        fun posed(own: HumanoidModel.ArmPose, other: HumanoidModel.ArmPose): Boolean =
            (own != HumanoidModel.ArmPose.EMPTY && own != HumanoidModel.ArmPose.ITEM) || other.isTwoHanded

        fun angles(part: ModelPart, weight: Float = 1f) = LimbAngles(part.xRot, part.yRot, part.zRot, weight)
    }
}
