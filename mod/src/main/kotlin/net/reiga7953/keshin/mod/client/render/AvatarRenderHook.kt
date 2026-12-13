package net.reiga7953.keshin.mod.client.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import com.mojang.math.Axis
import net.reiga7953.keshin.anim.MotionInput
import net.reiga7953.keshin.avatar.BuiltinInput
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.mod.client.AvatarTextures
import net.reiga7953.keshin.mod.client.ClientAvatarManager
import net.reiga7953.keshin.mod.client.LoadedAvatar
import net.reiga7953.keshin.model.AlphaMode
import net.reiga7953.keshin.model.Material
import net.reiga7953.keshin.model.Shading
import net.reiga7953.keshin.scale.HeightScale
import net.reiga7953.keshin.shading.ToonLight
import net.reiga7953.keshin.shading.ToonTable
import net.reiga7953.keshin.skin.VertexSink
import net.reiga7953.keshin.spring.Placement
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.entity.LivingEntityRenderer
import net.minecraft.client.renderer.entity.state.AvatarRenderState
import net.minecraft.client.renderer.rendertype.RenderType
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.util.Mth
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.HumanoidArm
import net.minecraft.world.entity.player.Player
import net.neoforged.bus.api.IEventBus
import net.neoforged.neoforge.client.event.RenderArmEvent
import net.neoforged.neoforge.client.event.RenderHandEvent
import net.neoforged.neoforge.client.event.RenderPlayerEvent

/**
 * プレイヤーの描画をアバターに置き換える。
 *
 * NeoForge の RenderPlayerEvent.Pre（AvatarRenderer.submit の最初）で、アバターを読み込んでいるプレイヤーなら
 * 頂点を変形してプリミティブごとに submitCustomGeometry で出す。イベントは取り消さず、そのフレームの描画状態で
 * バニラの体（isInvisible）と重ね描き（防具・持ち物・マント。isSpectator で止まる）だけを止める。
 * 名前タグ・紐・影はバニラがそのまま出す。
 * 一人称の素手の腕は、バニラの腕の代わりにアバターの腕を出す（[onRenderHand]）。
 * lilToon の影を付けるマテリアルは、面の向きの明るさを付けない描き方（[AvatarRenderTypes]）で、頂点ごとの影の色（[ToonTable]）を頂点の色に入れる。
 * 光らないマテリアルも同じ描き方で、基本の色だけを入れる。ほかのマテリアルはバニラの生き物の描き方のまま
 *
 * 今は持ち物を手の骨に付けること、泳ぐ・寝る・エリトラの姿勢、発光を扱わない。
 */
object AvatarRenderHook {
    /** フレームの番号。姿勢の計算を 1 フレームに 1 回にするのに使う */
    var frame = 0L
        private set

    fun register(bus: IEventBus) {
        bus.addListener(RenderPlayerEvent.Pre::class.java) { e -> onRenderPlayer(e) }
        bus.addListener(RenderHandEvent::class.java) { e -> onRenderHand(e) }
        bus.addListener(RenderArmEvent::class.java) { e -> onRenderArm(e) }
    }

    /** フレームの初めに呼ぶ（RenderFrameEvent.Pre。鏡を描くより前） */
    fun beginFrame() {
        frame++
        AvatarTextures.beginFrame()
    }

    private fun onRenderPlayer(e: RenderPlayerEvent.Pre<*>) {
        val state = e.renderState
        val player = Minecraft.getInstance().level?.getEntity(state.id) as? Player ?: return
        val avatar = ClientAvatarManager.loaded[player.uuid] ?: return
        val invisible = state.isInvisible
        // バニラの体と重ね描きを止める。描画状態は毎フレーム作り直されるので、ここで変えてよい
        state.isInvisible = true
        state.isInvisibleToPlayer = true
        state.isSpectator = true
        if (invisible) return
        pose(avatar, player, e.partialTick)
        // アバターの高さは自分のモーション（しゃがみ・寝姿勢）で決まるので、AvatarRenderer.getRenderOffset が体に足すずれ（しゃがむと 2/16 ブロック下げる）を打ち消す。
        // 乗り物に乗っているときのずれ（passengerOffset）はそのまま使う
        val own = e.renderer.getRenderOffset(state).subtract(state.passengerOffset ?: net.minecraft.world.phys.Vec3.ZERO)
        e.poseStack.pushPose()
        e.poseStack.translate(-own.x, -own.y, -own.z)
        submit(avatar, state, e.poseStack, e.submitNodeCollector)
        e.poseStack.popPose()
    }

    /**
     * 一人称の素手の主の手。アバターを着ていればバニラの手を止め、アバターの腕（[net.reiga7953.keshin.anim.FirstPersonArm]）を描く。
     * PoseStack はカメラの空間（目が原点、+X が右、+Y が上、−Z が前。1 単位が 1 ブロック）で、画面の揺れと視点の遅れはもう入っている。
     * 腕はアバターの本当の肩の位置から曲げて置き、三人称と同じ倍率（目の高さを合わせる倍率）で描く。殴る動きは swingProgress（attackAnim）から腕を曲げて作る。
     * 持ち替えで腕が下がる分（equipProgress。1 で下がりきる）は、目のまわりに下へ回して出す。
     * バニラが素手の腕を描かないとき（遠眼鏡をのぞいている・透明）は、何もしない
     */
    private fun onRenderHand(e: RenderHandEvent) {
        if (e.hand != InteractionHand.MAIN_HAND || !e.itemStack.isEmpty) return
        val player = Minecraft.getInstance().player ?: return
        if (player.isScoping || player.isInvisible) return
        val avatar = ClientAvatarManager.loaded[player.uuid] ?: return
        val right = player.mainArm == HumanoidArm.RIGHT
        val arm = avatar.firstPersonArm(right) ?: return
        e.isCanceled = true
        arm.pose(avatar.eyeHeight, e.swingProgress, avatar.driver.hands.firstPersonFingers(right))
        val poseStack = e.poseStack
        poseStack.pushPose()
        poseStack.mulPose(Axis.XP.rotationDegrees(-EQUIP_DROP_DEG * e.equipProgress))
        val s = HeightScale.avatarRenderScaleForEye(avatar.eyeHeight)
        poseStack.scale(s, s, s)
        val light = e.packedLight
        for (part in arm.parts) {
            if (!avatar.driver.skinned.meshVisible[part.mesh]) continue
            val index = avatar.driver.materialOf(part.primitive)
            val material = avatar.avatar.materials.getOrNull(index)
            val texture = when {
                material == null || material.image < 0 -> AvatarTextures.white()
                else -> AvatarTextures.texture(avatar, material.image, material.sampler) ?: continue
            }
            val color = material?.let { color(it) } ?: -0x1
            val toon = avatar.toonTable(index)
            e.submitNodeCollector.submitCustomGeometry(poseStack, renderType(material, toon, texture)) { pose, buffer ->
                arm.emit(part, VertexConsumerSink(pose, buffer, light, OverlayTexture.NO_OVERLAY, color, toon, toon?.let { ToonLights.inModel(pose) }))
            }
        }
        poseStack.popPose()
    }

    /** 素手のほかでバニラが腕を描くとき（地図を持っているとき）は、アバターを着ていればバニラの腕（スキン）を出さない */
    private fun onRenderArm(e: RenderArmEvent<*>) {
        if (ClientAvatarManager.loaded[e.avatar.uuid] != null) e.isCanceled = true
    }

    /** 持ち替えで腕が下がりきったときに、目のまわりに下へ回す角度 */
    private const val EQUIP_DROP_DEG = 30f

    /**
     * 変形した頂点を、プリミティブ（通し番号）ごとにマテリアルの描画の種類で出す。
     * ギミックで隠れているプリミティブは飛ばし、そのテクスチャも作らない（見えたときに初めて広げる）
     */
    private fun submit(avatar: LoadedAvatar, state: AvatarRenderState, poseStack: PoseStack, collector: SubmitNodeCollector) {
        val a = avatar.avatar
        val skinned = avatar.driver.skinned
        val light = state.lightCoords
        val overlay = LivingEntityRenderer.getOverlayCoords(state, 0f)
        poseStack.pushPose()
        applyModelTransform(poseStack, avatar, state.bodyRot, state.scale)
        for (primitive in 0 until a.primitiveCount) {
            if (!skinned.primitiveVisible(primitive)) continue
            val index = avatar.driver.materialOf(primitive)
            val material = a.materials.getOrNull(index)
            val texture = when {
                material == null || material.image < 0 -> AvatarTextures.white()
                else -> AvatarTextures.texture(avatar, material.image, material.sampler) ?: continue
            }
            val color = material?.let { color(it) } ?: -0x1
            val toon = avatar.toonTable(index)
            collector.submitCustomGeometry(poseStack, renderType(material, toon, texture)) { pose, buffer ->
                skinned.emitPrimitive(primitive, VertexConsumerSink(pose, buffer, light, overlay, color, toon, toon?.let { ToonLights.inModel(pose) }))
            }
        }
        poseStack.popPose()
    }

    /**
     * 半透明は両面なら entityTranslucent・片面なら裏面を消す半透明（[AvatarRenderTypes.litTranslucentCull]）、切り抜きと不透明は両面なら entityCutout・片面なら entityCutoutCull。
     * 半透明でも片面なら裏面を消す（裏向きの面を重ねたメッシュ、たとえば外向きと内向きの 2 枚を重ねたサングラスのレンズを、Unity と同じく見ている側だけ描く）。
     * 影の表（[toon]）があるか光らないマテリアルなら、それぞれを面の向きの明るさを付けない形（[AvatarRenderTypes]）にする。
     * 切り抜きのしきい値はバニラの描画の種類に決まっている 0.1 になる（マテリアルの alphaCutoff は使えない）
     */
    private fun renderType(material: Material?, toon: ToonTable?, texture: net.minecraft.resources.Identifier): RenderType {
        val flat = toon != null || material?.shading == Shading.UNLIT
        val doubleSided = material?.doubleSided == true
        return when {
            material?.alphaMode == AlphaMode.BLEND && doubleSided -> if (flat) AvatarRenderTypes.translucent(texture) else RenderTypes.entityTranslucent(texture)
            material?.alphaMode == AlphaMode.BLEND -> if (flat) AvatarRenderTypes.translucentCull(texture) else AvatarRenderTypes.litTranslucentCull(texture)
            doubleSided -> if (flat) AvatarRenderTypes.cutout(texture) else RenderTypes.entityCutout(texture)
            else -> if (flat) AvatarRenderTypes.cutoutCull(texture) else RenderTypes.entityCutoutCull(texture)
        }
    }

    /** 基本の色（線形）を頂点の色（ARGB、sRGB）にする。テクスチャに掛かる */
    private fun color(material: Material): Int {
        val c = material.baseColor
        fun srgb(v: Float) = (Math.pow(v.coerceIn(0f, 1f).toDouble(), 1.0 / 2.2) * 255.0 + 0.5).toInt()
        val alpha = (c[3].coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        return (alpha shl 24) or (srgb(c[0]) shl 16) or (srgb(c[1]) shl 8) or srgb(c[2])
    }

    /**
     * バニラの同期済み状態から、アバターの姿勢・エモート・ギミックを進めて頂点を変形する。
     * 1 フレームに何度呼ばれても（ワールドと鏡の両方に描くときなど）、計算は最初の 1 回だけ行う。
     */
    fun pose(avatar: LoadedAvatar, player: Player, partialTick: Float) {
        if (avatar.posedFrame == frame) return
        avatar.posedFrame = frame
        val now = System.nanoTime()
        // 長く描かれなかった（画面の外にいた）あとは、0.25 秒より先へは飛ばさない
        val dt = if (avatar.lastFrameNanos == 0L) 0f else ((now - avatar.lastFrameNanos) / 1e9f).coerceAtMost(0.25f)
        avatar.lastFrameNanos = now
        avatar.driver.update(motionInput(player, partialTick), builtins(player), dt, placement(avatar, player, partialTick))
    }

    /** 描くときと同じ置き方（[applyModelTransform]）。揺れものが、プレイヤーの移動と回転に遅れてついてくるのに使う */
    private fun placement(avatar: LoadedAvatar, player: Player, partialTick: Float): Placement {
        val p = player.getPosition(partialTick)
        val bodyYaw = Mth.rotLerp(partialTick, player.yBodyRotO, player.yBodyRot)
        val scale = player.scale * HeightScale.avatarRenderScaleForEye(avatar.eyeHeight)
        return Placement(p.x, p.y, p.z, Quat.axisAngle(Vec3.UP, Math.toRadians(-bodyYaw.toDouble()).toFloat()), scale)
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
        // 速さは 1 tick の位置の差から出す（ほかのプレイヤーには deltaMovement が届かないことがある）。ブロック/秒、+Z が体の前
        val yaw = Math.toRadians(bodyYaw.toDouble())
        val forward = (-(player.x - player.xo) * Math.sin(yaw) + (player.z - player.zo) * Math.cos(yaw)) * 20.0
        return MotionInput(
            limbSwing = player.walkAnimation.position(partialTick),
            limbSwingAmount = player.walkAnimation.speed(partialTick),
            headYawDeg = -netHeadYaw,
            headPitchDeg = player.getViewXRot(partialTick),
            crouching = player.isCrouching,
            sitting = player.isPassenger,
            sprinting = player.isSprinting,
            onGround = player.onGround(),
            supported = player.isInWater || player.onClimbable() || player.isFallFlying,
            // 飛行はそのクライアントのプレイヤーにしか分からない。ほかのプレイヤーは MotionPlayer が宙で止まっているかで見分ける
            flying = player.abilities.flying,
            verticalSpeed = ((player.y - player.yo) * 20.0).toFloat(),
            forwardSpeed = forward.toFloat(),
            attackProgress = player.getAttackAnim(partialTick),
            rightHanded = player.mainArm == HumanoidArm.RIGHT,
        )
    }

    /**
     * アバターのモデル空間（+Z 前、足元 y=0）からエンティティの描画空間（足元が原点）への変換を積む。
     * バニラのモデルは −Z を向くので 180° − 体の向き で回すが、アバターは +Z を向くので −体の向き で回す。
     * 大きさは、アバターの目（[LoadedAvatar.eyeHeight]）がバニラの目の高さに来るように決める。
     * scale 属性の倍率（[entityScale]）は、バニラでは LivingEntityRenderer が掛けるので、ここで掛ける。
     */
    fun applyModelTransform(poseStack: PoseStack, avatar: LoadedAvatar, bodyYawDeg: Float, entityScale: Float) {
        poseStack.mulPose(com.mojang.math.Axis.YP.rotationDegrees(-bodyYawDeg))
        val s = entityScale * HeightScale.avatarRenderScaleForEye(avatar.eyeHeight)
        poseStack.scale(s, s, s)
    }
}

/**
 * core の [VertexSink] を Minecraft の [VertexConsumer] へ流す。
 * エンティティの描画は四角形単位なので、三角形ごとに 3 つ目の頂点をもう一度書いて四角形にする。
 * 影の表 [toon] と光 [toonLight] があれば、頂点の色を法線に当たる光の具合から表で引く（基本の色はもう表に入っている）
 */
class VertexConsumerSink(
    private val pose: PoseStack.Pose,
    private val consumer: VertexConsumer,
    private val light: Int,
    private val overlay: Int = OverlayTexture.NO_OVERLAY,
    private val argb: Int = -0x1,
    private val toon: ToonTable? = null,
    private val toonLight: ToonLight? = null,
) : VertexSink {
    private var count = 0

    override fun vertex(x: Float, y: Float, z: Float, u: Float, v: Float, nx: Float, ny: Float, nz: Float) {
        val color = if (toon != null && toonLight != null) toon.color(toonLight.amount(nx, ny, nz)) else argb
        write(x, y, z, u, v, nx, ny, nz, color)
        if (++count % 3 == 0) write(x, y, z, u, v, nx, ny, nz, color)
    }

    private fun write(x: Float, y: Float, z: Float, u: Float, v: Float, nx: Float, ny: Float, nz: Float, color: Int) {
        consumer.addVertex(pose, x, y, z)
            .setColor(color)
            .setUv(u, v)
            .setOverlay(overlay)
            .setLight(light)
            .setNormal(pose, nx, ny, nz)
    }
}
