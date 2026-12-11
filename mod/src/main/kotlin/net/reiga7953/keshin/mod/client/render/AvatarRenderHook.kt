package net.reiga7953.keshin.mod.client.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import net.reiga7953.keshin.anim.MotionInput
import net.reiga7953.keshin.avatar.BuiltinInput
import net.reiga7953.keshin.mod.client.LoadedAvatar
import net.reiga7953.keshin.scale.HeightScale
import net.reiga7953.keshin.skin.VertexSink
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.util.Mth
import net.minecraft.world.entity.HumanoidArm
import net.minecraft.world.entity.player.Player
import net.neoforged.bus.api.IEventBus

/**
 * プレイヤーの描画をアバターに置き換える。
 *
 * まだ描画につないでいない。26.2 の描画 API を確かめてから仕上げる。
 * 姿勢の計算（[pose]）と頂点の書き出し（[VertexConsumerSink]）は完成していて、
 * 残りは「バニラのプレイヤーモデルを止めて、アバターの頂点を出す場所」をつなぐこと。
 *
 * 26.1 以降のエンティティ描画は extractRenderState → submit の 2 段階で、
 * 独自メッシュは SubmitNode と RenderTypeFeatureRenderer で出す（NeoForge 26.2 移行ガイド）。
 * 実装の手順案:
 *  1. プレイヤー描画の前に呼ばれるイベント（NeoForge の RenderPlayerEvent.Pre 相当）を購読する
 *  2. [net.reiga7953.keshin.mod.client.ClientAvatarManager.loaded] にそのプレイヤーがいれば、バニラの描画を止める
 *  3. [pose] で頂点を変形し、プリミティブ（通し番号）ごとに [net.reiga7953.keshin.avatar.AvatarDriver.materialOf] でマテリアル
 *     （ギミックで差し替えられていればそちら）を選び、RenderType（半透明・切り抜き）を決めて
 *     [net.reiga7953.keshin.skin.SkinnedAvatar.emitPrimitive] と [VertexConsumerSink] で書く。非表示のメッシュは何も出さない
 *  4. テクスチャは初回に NativeImage → DynamicTexture で登録し、[LoadedAvatar.gpu] に持たせる
 */
object AvatarRenderHook {

    fun register(@Suppress("UNUSED_PARAMETER") bus: IEventBus) {
        // TODO: 26.2 のプレイヤー描画イベントを購読する。上のコメントの手順 1〜4。
    }

    /**
     * バニラの同期済み状態から、アバターの姿勢・エモート・ギミックを進めて頂点を変形する。
     * 1 フレームに何度呼ばれても（影や鏡の描画など）、時間は 1 回分しか進めない。
     */
    fun pose(avatar: LoadedAvatar, player: Player, partialTick: Float) {
        val now = System.nanoTime()
        val dt = if (avatar.lastFrameNanos == 0L) 0f else ((now - avatar.lastFrameNanos) / 1e9f)
        if (avatar.lastFrameNanos != 0L && dt < 0.001f) return
        avatar.lastFrameNanos = now
        avatar.driver.update(motionInput(player, partialTick), builtins(player), dt)
    }

    /** VRChat が自動で入れるパラメーター（座っている・接地・速度など） */
    fun builtins(player: Player): BuiltinInput {
        val v = player.deltaMovement
        // 体の向きに合わせたローカルの速度（ブロック/秒）。+Z が前、+X が左
        val yaw = Math.toRadians(player.yBodyRot.toDouble())
        val sin = Math.sin(yaw); val cos = Math.cos(yaw)
        val forward = (-v.x * sin + v.z * cos) * 20.0
        val left = (v.x * cos + v.z * sin) * 20.0
        return BuiltinInput(
            isLocal = player === net.minecraft.client.Minecraft.getInstance().player,
            grounded = player.onGround(),
            seated = player.isPassenger,
            velocityX = (-left).toFloat(),
            velocityY = (v.y * 20.0).toFloat(),
            velocityZ = forward.toFloat(),
        )
    }

    fun motionInput(player: Player, partialTick: Float): MotionInput {
        val bodyYaw = Mth.rotLerp(partialTick, player.yBodyRotO, player.yBodyRot)
        // Minecraft のヨーは右回りが正。アバター側は左を向くのが正なので符号を反転する
        val netHeadYaw = Mth.wrapDegrees(player.getViewYRot(partialTick) - bodyYaw)
        return MotionInput(
            limbSwing = player.walkAnimation.position(partialTick),
            limbSwingAmount = player.walkAnimation.speed(partialTick),
            headYawDeg = -netHeadYaw,
            headPitchDeg = player.getViewXRot(partialTick),
            crouching = player.isCrouching,
            sitting = player.isPassenger,
            attackProgress = player.getAttackAnim(partialTick),
            rightHanded = player.mainArm == HumanoidArm.RIGHT,
            ageSeconds = (player.tickCount + partialTick) / 20f,
        )
    }

    /**
     * アバターのモデル空間（+Z 前、足元 y=0）からエンティティの描画空間への変換を積む。
     * 体の向きはバニラと同じく 180° − bodyYaw。scale 属性による拡大はバニラ側で掛かる想定。
     */
    fun applyModelTransform(poseStack: PoseStack, avatar: LoadedAvatar, bodyYawDeg: Float) {
        poseStack.mulPose(com.mojang.math.Axis.YP.rotationDegrees(180f - bodyYawDeg))
        val s = HeightScale.avatarRenderScale(avatar.avatar.meta.baseHeight)
        poseStack.scale(s, s, s)
    }
}

/** core の [VertexSink] を Minecraft の [VertexConsumer] へ流す。 */
class VertexConsumerSink(
    private val pose: PoseStack.Pose,
    private val consumer: VertexConsumer,
    private val light: Int,
    private val argb: Int = -0x1,
) : VertexSink {
    override fun vertex(x: Float, y: Float, z: Float, u: Float, v: Float, nx: Float, ny: Float, nz: Float) {
        consumer.addVertex(pose, x, y, z)
            .setColor(argb)
            .setUv(u, v)
            .setOverlay(OverlayTexture.NO_OVERLAY)
            .setLight(light)
            .setNormal(pose, nx, ny, nz)
    }
}
