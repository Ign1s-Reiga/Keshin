package net.reiga7953.keshin.mod.client.render

import com.mojang.blaze3d.vertex.PoseStack
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.item.ItemStackRenderState
import net.minecraft.client.resources.model.cuboid.ItemTransform
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.item.ItemDisplayContext
import net.minecraft.world.item.ItemStack
import net.reiga7953.keshin.anim.FirstPersonArm
import net.reiga7953.keshin.math.Mat4
import net.reiga7953.keshin.mod.client.LoadedAvatar
import net.reiga7953.keshin.mod.mixin.ItemLayerRenderStateAccessor
import net.reiga7953.keshin.mod.mixin.ItemStackRenderStateAccessor
import net.reiga7953.keshin.scale.HeightScale
import org.joml.Matrix3f
import org.joml.Matrix4f
import kotlin.math.abs

/**
 * 一人称で柄のある持ち物を持つ手（設計書「一人称の腕」）。
 *
 * バニラは一人称で持ち物を持つと腕を描かず、持ち物だけを描く。持ち物のモデルが item/handheld と同じ置き方（つるはし・剣・斧・シャベル・クワ・棒など）なら、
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
        val transform = handheldTransform(entity, stack, context) ?: return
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

    /** 持ち物の 1 枚目のモデルが、絵から作った形（item/generated）で、一人称の置き方が item/handheld と同じなら、その置き方。違えば null */
    private fun handheldTransform(entity: LivingEntity, stack: ItemStack, context: ItemDisplayContext): ItemTransform? {
        Minecraft.getInstance().itemModelResolver.updateForTopItem(state, stack, context, entity.level(), entity, entity.id + context.ordinal)
        val s = state as ItemStackRenderStateAccessor
        if (s.`keshin$activeLayerCount`() < 1) return null
        val layer = s.`keshin$layers`()[0]
        val access = layer as ItemLayerRenderStateAccessor
        if (access.`keshin$specialRenderer`() != null || layer.prepareQuadList().isEmpty()) return null
        return access.`keshin$itemTransform`().takeIf { isHandheld(it, context.leftHand()) }
    }

    /**
     * item/handheld の一人称の置き方か（firstperson_righthand は回転 [0, −90, 25]、firstperson_lefthand は [0, 90, −25]、どちらも移動 [1.13, 3.2, 1.13]/16・大きさ 0.68）。
     * 握る点と柄の向きを、この置き方の絵（柄の端が左下で頭が右上）で決めているので、置き方が違う持ち物は握らない
     */
    private fun isHandheld(t: ItemTransform, left: Boolean): Boolean {
        fun near(a: Float, b: Float) = abs(a - b) < 1e-3f
        val r = t.rotation()
        val m = t.translation()
        val k = t.scale()
        val rr = t.rightRotation()
        return near(r.x(), 0f) && near(r.y(), if (left) 90f else -90f) && near(r.z(), if (left) -25f else 25f) &&
            near(m.x(), 1.13f / 16f) && near(m.y(), 3.2f / 16f) && near(m.z(), 1.13f / 16f) &&
            near(k.x(), 0.68f) && near(k.y(), 0.68f) && near(k.z(), 0.68f) && near(rr.x(), 0f) && near(rr.y(), 0f) && near(rr.z(), 0f)
    }
}
