package net.reiga7953.keshin.mod.client.render

import com.mojang.blaze3d.vertex.PoseStack
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.item.ItemStackRenderState
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.item.ItemDisplayContext
import net.minecraft.world.item.ItemStack
import net.reiga7953.keshin.anim.FirstPersonArm
import net.reiga7953.keshin.math.Mat4
import net.reiga7953.keshin.mod.client.LoadedAvatar
import net.reiga7953.keshin.scale.HeightScale
import org.joml.Matrix3f
import org.joml.Matrix4f

/**
 * 一人称で柄のある持ち物を持つ手（設計書「一人称の腕」）。
 *
 * バニラは一人称で持ち物を持つと腕を描かず、持ち物だけを描く。持ち物のモデルが item/handheld と同じ置き方（[HandheldItem]。つるはし・剣・斧・シャベル・クワ・棒など）なら、
 * バニラが描く持ち物の柄をアバターの拳で握る腕（[FirstPersonArm.holdItem]）を、持ち物といっしょに描く。ほかの持ち物（ブロック・食べ物・弓など）は持ち物だけのまま。
 *
 * RenderHandEvent（その手を描く直前）で PoseStack（画面の揺れと視点の遅れまで入ったカメラの空間。1 単位が 1 ブロック）を覚えておき（[expect]）、
 * ItemInHandRenderer.renderItem の最初（ItemInHandRendererMixin。PoseStack には振る・食べる・持ち替えなど、バニラの腕の動きがすべて入っている）で、
 * 持ち物のモデルの置き方を ItemModelResolver で求めて ItemTransform.apply を掛け、持ち物の絵の空間から覚えたカメラの空間への変換を作る。
 * 腕は覚えた PoseStack にアバターを描く倍率を掛けて出す。持ち物が描かれない（遠眼鏡をのぞいている・地図など）ときは何もしない
 */
object FirstPersonTool {
    private class Pending(val right: Boolean, val avatar: LoadedAvatar, val arm: FirstPersonArm, val pose: Matrix4f, val normal: Matrix3f)

    private var pending: Pending? = null
    private val state = ItemStackRenderState()
    private val scratch = PoseStack()
    private val relative = Matrix4f()
    private val values = FloatArray(16)

    /** 右腕（[right]）なら右、の手で持ち物を描く直前に呼ぶ。[pose] はその手を描く PoseStack の今の姿勢（写しを持つ） */
    fun expect(right: Boolean, avatar: LoadedAvatar, arm: FirstPersonArm, pose: PoseStack.Pose) {
        pending = Pending(right, avatar, arm, Matrix4f(pose.pose()), Matrix3f(pose.normal()))
    }

    /** 覚えた PoseStack を捨てる（その手を描かなかったとき、次の手のイベントの前に） */
    fun forget() {
        pending = null
    }

    /** ItemInHandRenderer.renderItem の最初に呼ぶ。[expect] した手の一人称の持ち物で、置き方が item/handheld と同じなら、柄を握る腕を出す */
    @JvmStatic
    fun onRenderItem(entity: LivingEntity, stack: ItemStack, context: ItemDisplayContext, poseStack: PoseStack, collector: SubmitNodeCollector, light: Int) {
        val p = pending ?: return
        if (context != if (p.right) ItemDisplayContext.FIRST_PERSON_RIGHT_HAND else ItemDisplayContext.FIRST_PERSON_LEFT_HAND) return
        pending = null
        Minecraft.getInstance().itemModelResolver.updateForTopItem(state, stack, context, entity.level(), entity, entity.id + context.ordinal)
        val transform = HandheldItem.transform(state, context) ?: return
        // 持ち物の絵の空間 → 覚えたカメラの空間
        relative.set(p.pose).invert().mul(poseStack.last().pose())
        scratch.last().pose().set(relative)
        transform.apply(context.leftHand(), scratch.last())
        scratch.last().pose().get(values)
        val s = HeightScale.avatarRenderScaleForEye(p.avatar.eyeHeight)
        p.arm.holdItem(p.avatar.eyeHeight, Mat4(values), s, p.avatar.driver.hands.firstPersonFingers(p.right))
        poseStack.pushPose()
        poseStack.last().pose().set(p.pose)
        poseStack.last().normal().set(p.normal)
        poseStack.scale(s, s, s)
        AvatarRenderHook.submitFirstPersonArm(p.avatar, p.arm, poseStack, collector, light)
        poseStack.popPose()
    }
}
