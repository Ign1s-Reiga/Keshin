package net.reiga7953.keshin.mod.client.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import com.mojang.math.Axis
import net.reiga7953.keshin.anim.ArmUse
import net.reiga7953.keshin.anim.FirstPersonArm
import net.reiga7953.keshin.anim.HeadFrame
import net.reiga7953.keshin.anim.MotionInput
import net.reiga7953.keshin.avatar.BuiltinInput
import net.reiga7953.keshin.mod.client.camera.PhotoCamera
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Mat4
import net.reiga7953.keshin.mod.client.AvatarTextures
import net.reiga7953.keshin.mod.client.ClientAvatarManager
import net.reiga7953.keshin.mod.client.HandContacts
import net.reiga7953.keshin.mod.client.LoadedAvatar
import net.reiga7953.keshin.mod.client.SpringGrabs
import net.reiga7953.keshin.mod.mixin.ItemLayerRenderStateAccessor
import net.reiga7953.keshin.mod.mixin.ItemStackRenderStateAccessor
import net.reiga7953.keshin.mod.mixin.LivingEntityRendererAccessor
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.AlphaMode
import net.reiga7953.keshin.model.Material
import net.reiga7953.keshin.scale.HeightScale
import net.reiga7953.keshin.skin.VertexSink
import net.reiga7953.keshin.spring.Placement
import net.minecraft.client.Minecraft
import net.minecraft.client.model.HumanoidModel
import net.minecraft.client.model.effects.SpearAnimations
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.entity.LivingEntityRenderer
import net.minecraft.client.renderer.entity.layers.CustomHeadLayer
import net.minecraft.client.renderer.entity.layers.RenderLayer
import net.minecraft.client.renderer.entity.layers.WingsLayer
import net.minecraft.client.renderer.entity.state.AvatarRenderState
import net.minecraft.client.renderer.item.ItemStackRenderState
import net.minecraft.client.renderer.rendertype.RenderType
import net.minecraft.client.renderer.special.TridentSpecialRenderer
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.resources.Identifier
import net.minecraft.util.Mth
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.HumanoidArm
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Pose
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemDisplayContext
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.ItemUseAnimation
import net.minecraft.world.item.SwingAnimationType
import net.minecraft.world.item.TridentItem
import net.neoforged.bus.api.IEventBus
import net.neoforged.neoforge.client.event.RenderArmEvent
import net.neoforged.neoforge.client.event.RenderHandEvent
import net.neoforged.neoforge.client.event.RenderPlayerEvent
import org.joml.Matrix4f
import org.joml.Matrix4fc
import org.joml.Quaternionf
import org.joml.Vector3f

/**
 * プレイヤーの描画をアバターに置き換える。
 *
 * NeoForge の RenderPlayerEvent.Pre（AvatarRenderer.submit の最初）で、アバターを読み込んでいるプレイヤーなら
 * 頂点を変形してプリミティブごとに submitCustomGeometry で出す。イベントは取り消さず、そのフレームの描画状態で
 * バニラの体（isInvisible）と重ね描き（防具・持ち物・マント。isSpectator で止まる）だけを止める。
 * 名前タグ・紐・影はバニラがそのまま出す。
 * 持ち物はバニラの代わりにアバターの手に付けて出す（[submitHeldItems]）。透明なプレイヤーも、バニラと同じく持ち物だけは見せる。
 * エリトラの翼も、バニラの重ね描き（WingsLayer）をアバターの背中に合わせて出す（[submitWings]）。
 * 体の置き方（泳ぐ・エリトラ・激流・倒れるなど）と、物を使うあいだの腕の角度は、バニラが決めたものを写す（[VanillaBody]）。
 * 激流で回るあいだは、トライデントを持つ腕を頭の上へ突き出すモーションにし、トライデントを腕の先の向きへ持ち直す（[tridentThrust]）。
 * 一人称の素手の腕は、バニラの腕の代わりにアバターの腕を出す（[onRenderHand]）。
 * 一人称で柄のある持ち物を持つ手は、バニラが描く持ち物の柄をアバターの拳で握る腕を出す（[FirstPersonTool]）。
 * 変換シェーダー（[ConvertedAvatar]）で描かないマテリアルは自前のシェーダー（[AvatarRenderTypes]）で描き、頂点の色にはマテリアルの番号を入れる。
 * シェーダーがその番号でマテリアルの値（[AvatarTextures.materials]）を読み、lilToon の影・バニラの光・光らない、のどれかで画素ごとに色を付ける
 *
 * 寝る（ベッド）ときは、バニラと同じくベッドの向きに横にして置き（[VanillaBody]）、寝るモーションで右を下にした横向きで少し丸まる。
 * 体の高さは、描いた姿勢の胴と頭・腕と脚の付け根のいちばん低いところがベッドの上の面に来るよう、毎フレーム測って合わせる（[pose]）。今は発光を扱わない。
 * 乗るときは、生き物にはまたがり（脚の開きは胴の幅に合わせる。[MountWidth]）、乗り物と背中が広すぎる生き物には座る。
 * どちらも、描いた姿勢の腰のいちばん低いところがプレイヤーの乗る点に来るよう、毎フレーム測って合わせる（[pose]）。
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

    /** フレームの初めに呼ぶ（GameRenderer.extract の初め。MirrorPass から。鏡を描くより前） */
    fun beginFrame() {
        frame++
        AvatarTextures.beginFrame()
        ConvertedPipelines.compileNext()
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
        if (invisible && state.rightHandItemState.isEmpty && state.leftHandItemState.isEmpty && state.chestEquipment.isEmpty) return
        // 変換シェーダーは接線を使う（用意しているあいだから変形しておく）
        avatar.driver.skinned.skinTangents = avatar.wantsConverted
        avatar.vanilla.read(state)
        pose(avatar, player, e.partialTick)
        // アバターの高さは自分のモーション（しゃがみ・寝姿勢）で決まるので、AvatarRenderer.getRenderOffset が体に足すずれ（しゃがむと 2/16 ブロック下げる）を打ち消す。
        // 乗り物に乗っているときのずれ（passengerOffset）はそのまま使う
        val own = e.renderer.getRenderOffset(state).subtract(state.passengerOffset ?: net.minecraft.world.phys.Vec3.ZERO)
        val poseStack = e.poseStack
        poseStack.pushPose()
        poseStack.translate(-own.x, -own.y, -own.z)
        applyModelTransform(poseStack, avatar, avatar.vanilla.body)
        if (!invisible) submit(avatar, state, poseStack, e.submitNodeCollector)
        submitHeldItems(avatar, state, poseStack, e.submitNodeCollector)
        submitWings(avatar, state, e.renderer, poseStack, e.submitNodeCollector)
        poseStack.popPose()
    }

    /**
     * 一人称の手。素手の主の手は、アバターを着ていればバニラの手を止め、アバターの腕（[net.reiga7953.keshin.anim.FirstPersonArm]）を描く。
     * PoseStack はカメラの空間（目が原点、+X が右、+Y が上、−Z が前。1 単位が 1 ブロック）で、画面の揺れと視点の遅れはもう入っている。
     * 腕はアバターの本当の肩の位置から曲げて置き、三人称と同じ倍率（目の高さを合わせる倍率）で描く。殴る動き（拳でペチペチ叩く）は swingProgress（attackAnim）から腕を曲げて作る。
     * 指は手の形（ジェスチャー 0 はグー）で、叩くあいだはグーへ寄せる。
     * 持ち替えで腕が下がる分（equipProgress。1 で下がりきる）は、目のまわりに下へ回して出す。
     * 持ち物を持つ手（主の手・もう片方の手）は止めずにバニラに持ち物を描かせ、柄のある持ち物ならその腕を [FirstPersonTool] が描けるよう、この PoseStack を渡しておく。
     * バニラが素手の腕を描かないとき（遠眼鏡をのぞいている・透明）は、どちらの手も何もしない
     */
    private fun onRenderHand(e: RenderHandEvent) {
        // VRChat 風カメラを開いている間は、一人称の手も持ち物も出さない
        if (PhotoCamera.active) {
            e.isCanceled = true
            return
        }
        FirstPersonTool.forget()
        val main = e.hand == InteractionHand.MAIN_HAND
        if (!main && e.itemStack.isEmpty) return
        val player = Minecraft.getInstance().player ?: return
        if (player.isScoping || player.isInvisible) return
        val avatar = ClientAvatarManager.loaded[player.uuid] ?: return
        val right = (player.mainArm == HumanoidArm.RIGHT) == main
        val arm = avatar.firstPersonArm(right) ?: return
        // 三人称で描かないあいだも、持ち物を持つ手のグーを今の持ち物に合わせる
        avatar.driver.hands.setHolding(!player.getItemHeldByArm(HumanoidArm.LEFT).isEmpty, !player.getItemHeldByArm(HumanoidArm.RIGHT).isEmpty)
        if (!e.itemStack.isEmpty) {
            FirstPersonTool.expect(right, avatar, arm, e.poseStack.last())
            return
        }
        e.isCanceled = true
        arm.pose(avatar.eyeHeight, e.swingProgress, avatar.driver.hands.firstPersonFingers(right), avatar.driver.hands.firstPersonFist(right))
        val poseStack = e.poseStack
        poseStack.pushPose()
        poseStack.mulPose(Axis.XP.rotationDegrees(-EQUIP_DROP_DEG * e.equipProgress))
        val s = HeightScale.avatarRenderScaleForEye(avatar.eyeHeight)
        poseStack.scale(s, s, s)
        submitFirstPersonArm(avatar, arm, poseStack, e.submitNodeCollector, e.packedLight)
        poseStack.popPose()
    }

    /** 一人称の腕 [arm]（もう曲げたもの）の三角形を、マテリアルごとに出す。[poseStack] は、カメラの空間をアバターを描く倍率で大きくしたもの */
    internal fun submitFirstPersonArm(avatar: LoadedAvatar, arm: net.reiga7953.keshin.anim.FirstPersonArm, poseStack: PoseStack, collector: SubmitNodeCollector, light: Int) {
        val materials = AvatarTextures.materials(avatar)
        for (part in arm.parts) {
            if (!avatar.driver.skinned.meshVisible[part.mesh]) continue
            val index = avatar.driver.materialOf(part.primitive)
            val material = avatar.avatar.materials.getOrNull(index)
            val textures = textures(avatar, material) ?: continue
            val row = if (material == null) AvatarTextures.noMaterialRow(avatar) else index
            collector.submitCustomGeometry(poseStack, renderType(material, textures, materials)) { pose, buffer ->
                arm.emit(part, VertexConsumerSink(pose, buffer, light, OverlayTexture.NO_OVERLAY, row))
            }
        }
    }

    /** マテリアルのテクスチャ（基本・影・発光）。無いものは白。このフレームでまだ作れないものがあれば null */
    private fun textures(avatar: LoadedAvatar, material: Material?): Triple<Identifier, Identifier, Identifier>? {
        fun of(image: Int, sampler: net.reiga7953.keshin.model.Sampler): Identifier? = if (image < 0) AvatarTextures.white() else AvatarTextures.texture(avatar, image, sampler)
        if (material == null) return Triple(AvatarTextures.white(), AvatarTextures.white(), AvatarTextures.white())
        val base = of(material.image, material.sampler) ?: return null
        val shade = of(material.shadeImage, material.shadeSampler) ?: return null
        val emissive = of(material.emissiveImage, material.emissiveSampler) ?: return null
        return Triple(base, shade, emissive)
    }

    /** 素手のほかでバニラが腕を描くとき（地図を持っているとき）は、アバターを着ていればバニラの腕（スキン）を出さない */
    private fun onRenderArm(e: RenderArmEvent<*>) {
        if (PhotoCamera.active || ClientAvatarManager.loaded[e.avatar.uuid] != null) e.isCanceled = true
    }

    /** 持ち替えで腕が下がりきったときに、目のまわりに下へ回す角度 */
    private const val EQUIP_DROP_DEG = 30f

    /** バニラのプレイヤーのモデルの大きさ（AvatarRenderer.scale）。持ち物はこの大きさで描く */
    private const val VANILLA_MODEL_SCALE = 0.9375f

    /** バニラのモデルで、頭の付け根から目までの高さ（立っているときの目の高さ 1.62 ブロックを、モデルの単位に直したもの） */
    private const val VANILLA_EYE_ABOVE_NECK = 1.62f / VANILLA_MODEL_SCALE - 1.501f

    /** バニラのモデルで、頭の付け根から顔の面までの奥行き（頭は 8 ピクセル角） */
    private const val VANILLA_FACE_FRONT = 4f / 16f

    /** バニラのモデルで、体の上の端から腕の付け根までの高さ */
    private const val VANILLA_ARM_BELOW_NECK = 2f / 16f

    /** バニラのモデルで、体の真ん中から背中の面までの奥行き（体は 4 ピクセルの厚み） */
    private const val VANILLA_BACK = 2f / 16f

    /** バニラのエリトラのモデルが、しゃがんだとき翼を下げる高さ（ElytraModel） */
    private const val VANILLA_ELYTRA_CROUCH_DROP = 3f / 16f

    /** エリトラで滑空するとき、腕を目いっぱい片寄せる体の傾き（度） */
    private const val GLIDE_FULL_BANK = 30f

    /** TridentModel で、拳で握る所（柄の端から 2 ピクセル）と真ん中の穂先の、モデルの空間の高さ（ブロック。穂先が −Y） */
    private const val TRIDENT_GRIP = 25f / 16f
    private const val TRIDENT_TIP = -4f / 16f

    /**
     * エリトラで滑空するとき、両腕を翼のように広げる度合い（0..1）。視線の上下 [pitch]（度。正で下）が水平より下なら体に沿わせたまま、
     * 上を向くほど広げて 40° 上で広げきる（その間は smoothstep）
     */
    private fun glideSpread(pitch: Float): Float {
        val s = (-pitch / 40f).coerceIn(0f, 1f)
        return s * s * (3f - 2f * s)
    }

    /** 持ち物の座標（[net.reiga7953.keshin.anim.ItemAnchors.hand] の結果）を受け取る作業用の配列。描画スレッドだけで使う */
    private val grip = FloatArray(12)

    /** 柄のある持ち物の、絵の空間からモデル空間への変換を作る作業用の PoseStack と、その値（列優先）。描画スレッドだけで使う */
    private val spriteScratch = PoseStack()
    private val spriteValues = FloatArray(16)

    /** 最後に翼を探したプレイヤーの描画と、その翼の重ね描き（資源の読み直しで描画が作り直されたら探し直す） */
    private var wingsRenderer: Any? = null
    private var wingsLayer: WingsLayer<*, *>? = null

    /**
     * 変形した頂点を、プリミティブ（通し番号）ごとにマテリアルの描画の種類で出す。
     * ギミックで隠れているプリミティブは飛ばし、そのテクスチャも作らない（見えたときに初めて広げる）
     * 変換シェーダーで描くアバターは、用意ができていれば変換シェーダーのあるマテリアルをそれで出し（[ConvertedAvatar]）、ほかは Mod 独自で出す
     * [poseStack] はアバターのモデル空間（[applyModelTransform] を積んだもの）
     */
    private fun submit(avatar: LoadedAvatar, state: AvatarRenderState, poseStack: PoseStack, collector: SubmitNodeCollector) {
        val a = avatar.avatar
        val skinned = avatar.driver.skinned
        val light = state.lightCoords
        val overlay = LivingEntityRenderer.getOverlayCoords(state, 0f)
        val materials = AvatarTextures.materials(avatar)
        val wanted = avatar.converted?.takeIf { avatar.wantsConverted }
        val converted = wanted?.takeIf { it.prepare() }
        for (primitive in 0 until a.primitiveCount) {
            if (!skinned.primitiveVisible(primitive)) continue
            val index = avatar.driver.materialOf(primitive)
            wanted?.noteVisible(index)
            if (converted != null && converted.submit(primitive, index, poseStack, collector, light, overlay)) continue
            val material = a.materials.getOrNull(index)
            val textures = textures(avatar, material) ?: continue
            val row = if (material == null) AvatarTextures.noMaterialRow(avatar) else index
            collector.submitCustomGeometry(poseStack, renderType(material, textures, materials)) { pose, buffer ->
                skinned.emitPrimitive(primitive, VertexConsumerSink(pose, buffer, light, overlay, row))
            }
        }
        converted?.submitOrdered(poseStack, collector, light, overlay)
    }

    /**
     * 手に持っている物を、バニラの ItemInHandLayer と同じ描き方でアバターの手に付けて出す。[poseStack] はアバターのモデル空間。
     * 手の座標（[net.reiga7953.keshin.anim.ItemAnchors]）は、バニラが腕の先に置く座標（腕を下ろしたとき x が右、y が前、z が上）と同じ向きなので、
     * そこでバニラのモデルの大きさに直せば、あとはバニラと同じ（槍の突き・使っているときの動き・持ち物そのものの向きと大きさ）。
     * 置き方が item/handheld と同じ持ち物（[HandheldItem]。つるはし・剣など）は、向きはそのままで、柄の握る点（一人称と同じ絵の (0.2, 0.2)）が拳の穴の真ん中に来るよう
     * 原点をずらす（[net.reiga7953.keshin.anim.ItemAnchors.handleShift]。バニラの腕の先の前の面のままだと、柄が拳の横を通るため）。
     * 望遠鏡をのぞいているあいだは、バニラの PlayerItemInHandLayer と同じく、手ではなく目の前に置く（[submitHeldToEye]）
     */
    private fun submitHeldItems(avatar: LoadedAvatar, state: AvatarRenderState, poseStack: PoseStack, collector: SubmitNodeCollector) {
        val k = VANILLA_MODEL_SCALE / HeightScale.avatarRenderScaleForEye(avatar.eyeHeight)
        for (arm in HumanoidArm.entries) {
            val right = arm == HumanoidArm.RIGHT
            val item = if (right) state.rightHandItemState else state.leftHandItemState
            if (item.isEmpty) continue
            val hand = if (arm == state.mainArm) InteractionHand.MAIN_HAND else InteractionHand.OFF_HAND
            if (state.isUsingItem && state.useItemHand == hand && state.attackTime < 1.0E-5f && !state.heldOnHead.isEmpty) {
                submitHeldToEye(avatar, state, arm, k, poseStack, collector)
                continue
            }
            if (!avatar.driver.anchors.hand(avatar.driver.skinned.skinner, right, grip)) continue
            val g = grip
            val frame = Matrix4f(g[3], g[4], g[5], 0f, g[6], g[7], g[8], 0f, g[9], g[10], g[11], 0f, 0f, 0f, 0f, 1f)
            var ox = g[0]
            var oy = g[1]
            var oz = g[2]
            val context = if (right) ItemDisplayContext.THIRD_PERSON_RIGHT_HAND else ItemDisplayContext.THIRD_PERSON_LEFT_HAND
            val handheld = HandheldItem.transform(item, context)
            if (handheld != null) {
                // 持ち物の絵の空間 → ずらす前のモデル空間
                val sprite = spriteScratch.last()
                sprite.pose().translation(g[0], g[1], g[2]).mul(frame).scale(k)
                handheld.apply(context.leftHand(), sprite)
                sprite.pose().get(spriteValues)
                avatar.driver.anchors.handleShift(avatar.driver.skinned.skinner, right, Mat4(spriteValues), FirstPersonArm.GRIP_UV)?.let {
                    ox += it.x
                    oy += it.y
                    oz += it.z
                }
            }
            poseStack.pushPose()
            poseStack.translate(ox, oy, oz)
            poseStack.mulPose(frame)
            poseStack.scale(k, k, k)
            if (state.isAutoSpinAttack && arm == tridentArm(state.mainArm) { if (it == HumanoidArm.RIGHT) state.rightHandItemStack else state.leftHandItemStack }) {
                tridentThrust(avatar, item, context, right, k)?.let { poseStack.mulPose(it) }
            }
            // 物を使うあいだは、物を使う腕の形が決めた変換を掛ける（弓は腕を伸ばすと矢筈が顎に来る大きさにして矢を拳の上に通し、盾は手首を前腕に揃えた手の中でバニラの向きに戻し、食べ物は絵の表を前へ向けて斜めに持つ）
            avatar.driver.motions.heldItemTransform(right)?.let { poseStack.mulPose(Matrix4f().set(it.m)) }
            if (state.attackTime > 0f && state.attackArm == arm && state.swingAnimationType == SwingAnimationType.STAB) {
                SpearAnimations.thirdPersonAttackItem(state, poseStack)
            }
            val ticksUsingItem = state.ticksUsingItem(arm)
            if (ticksUsingItem != 0f) {
                val armPose = if (right) state.rightArmPose else state.leftArmPose
                armPose.animateUseItem(state, poseStack, ticksUsingItem, arm, if (right) state.rightHandItemStack else state.leftHandItemStack)
            }
            item.submit(poseStack, collector, state.lightCoords, OverlayTexture.NO_OVERLAY, state.outlineColor)
            poseStack.popPose()
        }
    }

    /** 激流で回るとき、トライデントを突き出す腕。利き手から見て、トライデントを持つ手（どちらも持っていなければ利き手）。[held] は腕ごとの持ち物 */
    private inline fun tridentArm(mainArm: HumanoidArm, held: (HumanoidArm) -> ItemStack): HumanoidArm = when {
        held(mainArm).item is TridentItem -> mainArm
        held(mainArm.opposite).item is TridentItem -> mainArm.opposite
        else -> mainArm
    }

    /**
     * 激流で回るときに突き出すトライデントの持ち直し（手の座標を [k] 倍した空間で、持ち物の置き方より先に掛ける）。TridentModel の柄の端から 2 ピクセルの所を拳で握り、
     * 真ん中の穂先の向きを体の芯（腰から頭へ。回す軸と同じ向き）に平行にする（[net.reiga7953.keshin.anim.ItemAnchors.thrust]）。2 つの点は、バニラと同じ置き方（その場面の display と、
     * items の定義の変換。トライデントは scale(1, −1, −1)）で手の座標へ移してから渡す。描き方がトライデントのモデルでなければ（資源パックで変わっていれば）null
     */
    private fun tridentThrust(avatar: LoadedAvatar, item: ItemStackRenderState, context: ItemDisplayContext, right: Boolean, k: Float): Matrix4f? {
        val s = item as ItemStackRenderStateAccessor
        if (s.`keshin$activeLayerCount`() < 1) return null
        val layer = s.`keshin$layers`()[0] as ItemLayerRenderStateAccessor
        if (layer.`keshin$specialRenderer`() !is TridentSpecialRenderer) return null
        val pose = spriteScratch.last()
        pose.pose().identity()
        layer.`keshin$itemTransform`().apply(context.leftHand(), pose)
        val m = pose.pose().mul(layer.`keshin$localTransform`())
        val gripAt = m.transformPosition(Vector3f(0f, TRIDENT_GRIP, 0f))
        val tipAt = m.transformPosition(Vector3f(0f, TRIDENT_TIP, 0f))
        val skinner = avatar.driver.skinned.skinner
        val axis = avatar.driver.anchors.bodyAxis(skinner) ?: return null
        val thrust = avatar.driver.anchors.thrust(skinner, right, k, Vec3(gripAt.x, gripAt.y, gripAt.z), Vec3(tipAt.x, tipAt.y, tipAt.z), axis) ?: return null
        return Matrix4f().set(thrust.m)
    }

    /**
     * 望遠鏡（state.heldOnHead）を目の前に置く。バニラは頭の付け根から CustomHeadLayer の頭の座標へ移して置くので、
     * バニラの顔の面の目の高さの点を、アバターの顔（[HeadFrame]。両目の中点）に重ねてから、バニラと同じ手順で置く。
     * 向きはアバターの頭の向き。軸はバニラのモデル空間に合わせて、上と前を逆にする（バニラのモデルは +Y が下、−Z が前）
     */
    private fun submitHeldToEye(avatar: LoadedAvatar, state: AvatarRenderState, arm: HumanoidArm, k: Float, poseStack: PoseStack, collector: SubmitNodeCollector) {
        val driver = avatar.driver
        val head = HeadFrame.of(avatar.avatar, driver.skinned.skinner, driver.rig, avatar.eyeHeight) ?: return
        val f = head.forward
        val u = head.up
        val l = u.cross(f)
        poseStack.pushPose()
        poseStack.translate(head.face.x, head.face.y, head.face.z)
        poseStack.mulPose(Matrix4f(l.x, l.y, l.z, 0f, -u.x, -u.y, -u.z, 0f, -f.x, -f.y, -f.z, 0f, 0f, 0f, 0f, 1f))
        poseStack.scale(k, k, k)
        poseStack.translate(0f, VANILLA_EYE_ABOVE_NECK, VANILLA_FACE_FRONT)
        CustomHeadLayer.translateToHead(poseStack, CustomHeadLayer.Transforms.DEFAULT)
        poseStack.translate((if (arm == HumanoidArm.LEFT) -2.5f else 2.5f) / 16f, -0.0625f, 0f)
        state.heldOnHead.submit(poseStack, collector, state.lightCoords, OverlayTexture.NO_OVERLAY, state.outlineColor)
        poseStack.popPose()
    }

    /**
     * エリトラの翼を背中に出す。バニラの WingsLayer は、体の上の端の真ん中（バニラのモデルの原点）から背中の面へずらして翼を置く。
     * アバターの背中の座標（[net.reiga7953.keshin.anim.ItemAnchors.back]。腕の付け根の高さの背中の面）をバニラのモデルの原点へ戻してから、
     * そのまま WingsLayer に描かせる（翼の広げ方・テクスチャ・マントの絵もバニラのまま）。
     * しゃがんだときにバニラの翼が下がる分は、アバターの胸の骨がもう下がっているので打ち消す
     */
    private fun submitWings(avatar: LoadedAvatar, state: AvatarRenderState, renderer: Any, poseStack: PoseStack, collector: SubmitNodeCollector) {
        if (state.chestEquipment.isEmpty) return
        val layer = wings(renderer) ?: return
        val driver = avatar.driver
        if (!driver.anchors.back(driver.skinned.skinner, driver.skinned.meshVisible, grip)) return
        val g = grip
        val k = VANILLA_MODEL_SCALE / HeightScale.avatarRenderScaleForEye(avatar.eyeHeight)
        poseStack.pushPose()
        poseStack.translate(g[0], g[1], g[2])
        poseStack.mulPose(Matrix4f(g[3], g[4], g[5], 0f, g[6], g[7], g[8], 0f, g[9], g[10], g[11], 0f, 0f, 0f, 0f, 1f))
        poseStack.scale(k, k, k)
        poseStack.translate(0f, -VANILLA_ARM_BELOW_NECK - (if (state.isCrouching) VANILLA_ELYTRA_CROUCH_DROP else 0f), -VANILLA_BACK)
        @Suppress("UNCHECKED_CAST")
        (layer as RenderLayer<AvatarRenderState, *>).submit(poseStack, collector, state.lightCoords, state, state.yRot, state.xRot)
        poseStack.popPose()
    }

    private fun wings(renderer: Any): WingsLayer<*, *>? {
        if (wingsRenderer !== renderer) {
            wingsRenderer = renderer
            wingsLayer = (renderer as? LivingEntityRendererAccessor)?.`keshin$layers`()?.firstNotNullOfOrNull { it as? WingsLayer<*, *> }
        }
        return wingsLayer
    }

    /**
     * 半透明・切り抜き（不透明も含む）のそれぞれを、両面なら裏面も描き、片面なら裏面を消す。
     * 半透明でも片面なら裏面を消す（裏向きの面を重ねたメッシュ、たとえば外向きと内向きの 2 枚を重ねたサングラスのレンズを、Unity と同じく見ている側だけ描く）。
     * 切り抜きのしきい値はバニラと同じ 0.1（マテリアルの alphaCutoff は使わない）
     */
    private fun renderType(material: Material?, textures: Triple<Identifier, Identifier, Identifier>, materials: Identifier): RenderType {
        val doubleSided = material?.doubleSided == true
        val kind = when {
            material?.alphaMode == AlphaMode.BLEND && doubleSided -> AvatarRenderTypes.Kind.TRANSLUCENT
            material?.alphaMode == AlphaMode.BLEND -> AvatarRenderTypes.Kind.TRANSLUCENT_CULL
            doubleSided -> AvatarRenderTypes.Kind.CUTOUT
            else -> AvatarRenderTypes.Kind.CUTOUT_CULL
        }
        return AvatarRenderTypes.of(kind, textures.first, textures.second, textures.third, materials)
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
        val where = placement(avatar, player, partialTick)
        avatar.placement = where
        // 掴んでいる揺れものの目標を、このフレームのカメラと置き方に合わせる
        SpringGrabs.beforeUpdate(player.uuid, avatar, where)
        // 近くの人の手と指を揺れものに当てる
        HandContacts.beforeUpdate(player.uuid, avatar, where)
        avatar.driver.update(motionInput(avatar, player, partialTick), builtins(player), dt, where)
        // ベッドで横になっているときや乗り物に乗っているときは、体が面に着く高さを、いま変形した姿勢で測り直す（体つきで違うため）
        avatar.vanilla.fit(HeightScale.avatarRenderScaleForEye(avatar.eyeHeight), avatar.driver)
        HandContacts.afterUpdate(avatar, where)
        // 掴んでいる揺れものを囲む箱を、動かしたあとの位置で作る
        SpringGrabs.afterUpdate(player.uuid, avatar, where)
    }

    /** 描くときと同じ置き方（[applyModelTransform]）。揺れものが、プレイヤーの移動と回転に遅れてついてくるのに使う（重力の向きもこれで決まる） */
    private fun placement(avatar: LoadedAvatar, player: Player, partialTick: Float): Placement {
        val p = player.getPosition(partialTick)
        val body = avatar.vanilla.body(player, partialTick)
        val t = body.getTranslation(Vector3f())
        val q = body.getNormalizedRotation(Quaternionf())
        val scale = player.scale * HeightScale.avatarRenderScaleForEye(avatar.eyeHeight)
        return Placement(p.x + t.x, p.y + t.y, p.z + t.z, Quat(q.x, q.y, q.z, q.w), scale)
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

    /** プレイヤーの状態。手足の角度は、最後に描いたときにバニラが決めたもの（[LoadedAvatar.vanilla]） */
    private fun motionInput(avatar: LoadedAvatar, player: Player, partialTick: Float): MotionInput {
        val bodyYaw = Mth.rotLerp(partialTick, player.yBodyRotO, player.yBodyRot)
        // 生き物にはまたがり、脚の開きを胴の幅（アバターのモデル空間の長さに直す）に合わせる。乗り物と、背中が広すぎる生き物には座る
        val mountWidth = (player.vehicle as? LivingEntity)?.let { MountWidth.of(it) }
        val avatarScale = player.scale * HeightScale.avatarRenderScaleForEye(avatar.eyeHeight)
        // Minecraft のヨーは右回りが正。アバター側は左を向くのが正なので符号を反転する
        val netHeadYaw = Mth.wrapDegrees(player.getViewYRot(partialTick) - bodyYaw)
        // 速さは 1 tick の位置の差から出す（ほかのプレイヤーには deltaMovement が届かないことがある）。ブロック/秒、+Z が体の前
        val yaw = Math.toRadians(bodyYaw.toDouble())
        val forward = (-(player.x - player.xo) * Math.sin(yaw) + (player.z - player.zo) * Math.cos(yaw)) * 20.0
        // 激流で回るあいだは、頭を体にまっすぐ揃える（体はバニラが視線の向きへ倒して回す）
        val spinning = player.isAutoSpinAttack
        val use = armUse(avatar.vanilla, player)
        return MotionInput(
            limbSwing = player.walkAnimation.position(partialTick),
            limbSwingAmount = player.walkAnimation.speed(partialTick),
            headYawDeg = if (spinning) 0f else -netHeadYaw,
            headPitchDeg = if (spinning) 0f else avatar.vanilla.headPitchDeg.takeUnless { it.isNaN() } ?: player.getViewXRot(partialTick),
            crouching = player.isCrouching,
            sitting = player.isPassenger,
            riding = mountWidth != null,
            rideWidth = (mountWidth ?: 0f) / avatarScale,
            sleeping = player.hasPose(Pose.SLEEPING),
            // ダッシュ泳ぎは水の中だけ泳ぐモーションにし、水の外で泳ぐ姿勢（1 ブロックの隙間を這う）は這うモーションにする
            swimming = if (player.isInWater) player.getSwimAmount(partialTick) else 0f,
            crawling = if (player.isInWater) 0f else player.getSwimAmount(partialTick),
            // エリトラは、飛び始めの体の起こし方（バニラの fallFlyingScale と同じ式）の重みで滑空するモーションにする。腕は、視線の上下（[glideSpread]）と、
            // バニラが曲がるときに体を傾ける角度（[VanillaBody.flyingRollRad]。負で左へ傾く。30° で目いっぱい）で広げる。core の曲がる向きは左が正
            gliding = if (player.isFallFlying) (player.fallFlyingTicks + partialTick).let { it * it / 100f }.coerceIn(0f, 1f) else 0f,
            glideSpread = glideSpread(player.getViewXRot(partialTick)),
            glideTurn = (-avatar.vanilla.flyingRollRad * Mth.RAD_TO_DEG / GLIDE_FULL_BANK).coerceIn(-1f, 1f),
            riptide = if (spinning) 1f else 0f,
            riptideRight = tridentArm(player.mainArm) { player.getItemHeldByArm(it) } == HumanoidArm.RIGHT,
            inWater = player.isInWater,
            climbing = player.onClimbable() && !player.onGround() && !player.isPassenger,
            sprinting = player.isSprinting,
            onGround = player.onGround(),
            supported = player.isInWater || player.onClimbable() || player.isFallFlying,
            // 飛行はそのクライアントのプレイヤーにしか分からない。ほかのプレイヤーは MotionPlayer が宙で止まっているかで見分ける
            flying = player.abilities.flying,
            verticalSpeed = ((player.y - player.yo) * 20.0).toFloat(),
            forwardSpeed = forward.toFloat(),
            attackProgress = player.getAttackAnim(partialTick),
            rightHanded = player.mainArm == HumanoidArm.RIGHT,
            // 弓の弦を引く手は、何も持っていなくても握る
            holdingRight = !player.getItemHeldByArm(HumanoidArm.RIGHT).isEmpty || use?.draws(HumanoidArm.RIGHT) == true,
            holdingLeft = !player.getItemHeldByArm(HumanoidArm.LEFT).isEmpty || use?.draws(HumanoidArm.LEFT) == true,
            use = use?.kind,
            useRight = use?.arm != HumanoidArm.LEFT,
            useTicks = if (use != null && player.isUsingItem) player.ticksUsingItem + partialTick else 0f,
            itemScale = VANILLA_MODEL_SCALE / HeightScale.avatarRenderScaleForEye(avatar.eyeHeight),
            // 物を使う腕の形（core の ItemUsePose）で置く腕には、バニラの角度を渡さない
            rightArm = avatar.vanilla.rightArm.takeUnless { use?.covers(HumanoidArm.RIGHT) == true },
            leftArm = avatar.vanilla.leftArm.takeUnless { use?.covers(HumanoidArm.LEFT) == true },
        )
    }

    /** 物を使っている腕の形と、使っている持ち物を持つ腕 */
    private class Use(val kind: ArmUse, val arm: HumanoidArm) {
        /** この腕を物を使う形で置くか（弓は両腕、ほかは持つ腕だけ） */
        fun covers(a: HumanoidArm) = a == arm || kind == ArmUse.BOW

        /** この腕が弓の弦を引くか */
        fun draws(a: HumanoidArm) = kind == ArmUse.BOW && a != arm
    }

    /**
     * 物を使っている腕の形（[ArmUse]）。盾と弓は、バニラがその腕に決めた形（BLOCK・BOW_AND_ARROW。Mod の持ち物が決めた形も含む。[VanillaBody.rightArmPose]）から、
     * 食べる・飲むは使っている持ち物の使い方から決める（バニラは三人称でこの腕の形を持たない）。使っていなければ null
     */
    private fun armUse(vanilla: VanillaBody, player: Player): Use? {
        fun kind(p: HumanoidModel.ArmPose) = when (p) {
            HumanoidModel.ArmPose.BLOCK -> ArmUse.BLOCK
            HumanoidModel.ArmPose.BOW_AND_ARROW -> ArmUse.BOW
            else -> null
        }
        kind(vanilla.rightArmPose)?.let { return Use(it, HumanoidArm.RIGHT) }
        kind(vanilla.leftArmPose)?.let { return Use(it, HumanoidArm.LEFT) }
        if (!player.isUsingItem) return null
        val anim = player.useItem.useAnimation
        if (anim != ItemUseAnimation.EAT && anim != ItemUseAnimation.DRINK) return null
        return Use(ArmUse.EAT, if (player.usedItemHand == InteractionHand.MAIN_HAND) player.mainArm else player.mainArm.opposite)
    }

    /**
     * アバターのモデル空間（+Z 前、足元 y=0）からエンティティの描画空間（足元が原点）への変換を積む。
     * 体の向きと回し方、scale 属性の倍率は、バニラが決めたもの（[VanillaBody.body]）。
     * 大きさは、アバターの目（[LoadedAvatar.eyeHeight]）がバニラの目の高さに来るように決める。
     */
    fun applyModelTransform(poseStack: PoseStack, avatar: LoadedAvatar, body: Matrix4fc) {
        poseStack.mulPose(body)
        val s = HeightScale.avatarRenderScaleForEye(avatar.eyeHeight)
        poseStack.scale(s, s, s)
    }
}

/**
 * core の [VertexSink] を Minecraft の [VertexConsumer] へ流す。
 * エンティティの描画は四角形単位なので、三角形ごとに 3 つ目の頂点をもう一度書いて四角形にする。
 * 頂点の色には、シェーダー keshin:core/avatar が読むマテリアルの行 [material] を入れる（R が下の 8 ビット、G が上の 8 ビット）
 */
class VertexConsumerSink(
    private val pose: PoseStack.Pose,
    private val consumer: VertexConsumer,
    private val light: Int,
    private val overlay: Int,
    material: Int,
) : VertexSink {
    private var count = 0
    private val color = -0x1000000 or ((material and 0xFF) shl 16) or (((material shr 8) and 0xFF) shl 8)

    override fun vertex(x: Float, y: Float, z: Float, u: Float, v: Float, nx: Float, ny: Float, nz: Float) {
        write(x, y, z, u, v, nx, ny, nz)
        if (++count % 3 == 0) write(x, y, z, u, v, nx, ny, nz)
    }

    private fun write(x: Float, y: Float, z: Float, u: Float, v: Float, nx: Float, ny: Float, nz: Float) {
        consumer.addVertex(pose, x, y, z)
            .setColor(color)
            .setUv(u, v)
            .setOverlay(overlay)
            .setLight(light)
            .setNormal(pose, nx, ny, nz)
    }
}
