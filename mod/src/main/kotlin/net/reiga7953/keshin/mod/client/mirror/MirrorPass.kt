package net.reiga7953.keshin.mod.client.mirror

import com.mojang.blaze3d.ProjectionType
import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.textures.GpuTexture
import com.mojang.blaze3d.textures.GpuTextureView
import net.minecraft.client.Camera
import net.minecraft.client.DeltaTracker
import net.minecraft.client.Minecraft
import net.minecraft.client.TextureFilteringMethod
import net.minecraft.client.renderer.GameRenderer
import net.minecraft.client.renderer.ProjectionMatrixBuffer
import net.minecraft.client.renderer.culling.Frustum
import net.minecraft.client.renderer.fog.FogRenderer
import net.minecraft.client.renderer.state.level.CameraRenderState
import net.minecraft.resources.Identifier
import net.minecraft.world.phys.Vec3
import net.reiga7953.keshin.mod.KeshinMod
import net.reiga7953.keshin.mod.client.ClientAvatarManager
import net.reiga7953.keshin.mod.client.KeshinClientConfig
import net.reiga7953.keshin.mod.client.render.AvatarRenderHook
import net.reiga7953.keshin.mod.mixin.GameRendererAccessor
import net.reiga7953.keshin.mod.mixin.LevelExtractorAccessor
import org.joml.Matrix4f
import org.joml.Quaternionf
import kotlin.math.atan2
import kotlin.math.max

/**
 * 空と地形も映る鏡（設計書「鏡（HQ）」）。鏡の奥の仮のカメラ（[WallMirrors.plan]）から、ワールドをまるごと描いて鏡に貼る。
 *
 * 1 フレームの流れ（GameRenderer.extract の初め。カメラは動かし終え、画面の真ん中の物も選び終えたところ）:
 * 1. 本当のカメラから見て描く鏡を選ぶ。なければ何もしない
 * 2. カメラを鏡の奥の仮のカメラに置き直す（CameraMixin。向きは鏡の表の向き、視錐台は鏡の窓に合わせる）。自分のアバターも描かれるよう detached にする
 * 3. 見える区画の一覧を作り直させてから、描画状態を作る（extractCamera と LevelExtractor.extract。投影と向きは鏡のもの）
 * 4. 地形のシェーダーが読むカメラの位置（GlobalSettingsUniform）を仮のカメラにして、ワールドを画面の画像（メインの描画先）に描き、それを鏡のテクスチャへ写す
 * 5. カメラを本当の位置に戻す。このあとバニラがいつもどおり描画状態を作り、画面を描く（画面の画像は初めに消されるので、鏡の絵は残らない）
 *
 * 区画のつながり（SectionOcclusionGraph）は本当のカメラのものをそのまま使い（isFrustumCaptured）、区画の並びの中心と半透明の並べ直しも動かさない
 * （LevelRendererMixin・SectionUpdateTrackerMixin）。毎フレームの作り直しを避けるため。半透明の水などは本当のカメラの向きで並んだまま映る。
 * 霧は自前の FogRenderer に書く（バニラのものは 1 フレームに 1 回書く作りなので、重ねて書かない）。
 * ライトマップは前のフレームのものを使う。描いている鏡そのものは描かない（WallMirrorRenderer・PersonalMirror）。
 * 描くのは画面と同じ大きさで、重さはワールドをもう 1 回描くのとほぼ同じ。鏡が見えていないフレームでは何もしない。
 * 設定（hqMirror）を切るか、描くのに失敗したら（そのあとずっと）、プレイヤーだけを描く LQ（[WallMirrors.render]）にする
 */
object MirrorPass {
    private val TEXTURE: Identifier = KeshinMod.id("mirror/world")

    /** 描いている鏡と仮のカメラ。描いている間だけ */
    private var plan: WallMirrors.Plan? = null
    private var rendering = false
    private var yaw = 0f
    private var frustum: Frustum? = null
    private val projection = Matrix4f()

    /** 一度失敗したら、このあとは LQ にする */
    private var failed = false

    private var color: GpuTexture? = null
    private var colorView: GpuTextureView? = null

    // 描画の道具（サンプラー）を使うので、初めて写すときに作る（タイトル画面のフレームでもこのオブジェクトは読まれる）
    private val texture by lazy { OffscreenView.ViewTexture() }
    private var registered = false
    private var projectionBuffer: ProjectionMatrixBuffer? = null
    private var fog: FogRenderer? = null

    /** 鏡の中のワールドを描いている間か（ミックスインが見る） */
    @JvmStatic
    fun isActive(): Boolean = rendering

    /** 描いている間の仮のカメラの位置。描いていなければ null */
    @JvmStatic
    fun eye(): Vec3? = if (rendering) plan?.eye else null

    /** 仮のカメラの向き（Minecraft の向き。鏡の表の向き） */
    @JvmStatic
    fun yaw(): Float = yaw

    /** 描いている間の視錐台（鏡の窓に合わせたもの）。描いていなければ null */
    @JvmStatic
    fun cullFrustum(): Frustum? = if (rendering) frustum else null

    /** Camera.extractRenderState の終わり。描いている間は、投影と向きを鏡の窓に合わせ、区画のつながりを作り直させない */
    @JvmStatic
    fun adjust(state: CameraRenderState) {
        if (!rendering) return
        val p = plan ?: return
        state.isFrustumCaptured = true
        state.viewRotationMatrix.set(p.rotation)
        state.orientation.set(Quaternionf().setFromUnnormalized(p.rotation).conjugate())
        state.projectionMatrix.set(OffscreenView.frustum(p.left, p.right, p.bottom, p.top, p.near, max(state.depthFar, p.near + 1f)))
        projection.set(state.projectionMatrix)
    }

    /** その鏡を今描いているか（描いている鏡そのものは、鏡の中に描かない） */
    fun isRendering(key: Any): Boolean = rendering && plan?.surface?.key == key

    /** 設定で HQ を選んでいるか（設定を読めないときはオン） */
    fun enabled(): Boolean = runCatching { KeshinClientConfig.HQ_MIRROR.get() }.getOrDefault(true)

    /** ActionMenu から HQ と LQ を切り替える（設定にも書く）。HQ に戻したときは、前に失敗していてももう一度試す */
    fun toggleQuality() {
        val on = !enabled()
        runCatching {
            KeshinClientConfig.HQ_MIRROR.set(on)
            KeshinClientConfig.HQ_MIRROR.save()
        }.onFailure { e -> KeshinMod.LOGGER.warn("鏡の設定を書けませんでした: {}", e.toString()) }
        if (on) failed = false
        ClientAvatarManager.toast(if (on) "message.keshin.mirror_hq_on" else "message.keshin.mirror_hq_off")
    }

    /** GameRenderer.extract の初め（ミックスイン）。フレームの初めの片付けもここで行う */
    @JvmStatic
    fun beforeExtract(renderer: GameRenderer, deltaTracker: DeltaTracker, advanceGameTime: Boolean) {
        AvatarRenderHook.beginFrame()
        WallMirrors.beginFrame()
        PersonalMirror.frame()
        if (failed || !advanceGameTime || !enabled()) return
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        if (!mc.isGameLoadFinished || mc.player == null) return
        val camera = renderer.mainCamera()
        if (!camera.isInitialized || camera.isPanoramicMode) return
        val target = renderer.mainRenderTarget()
        if (target.width <= 0 || target.height <= 0) return
        val p = WallMirrors.plan(camera.position(), camera.getViewRotationProjectionMatrix(Matrix4f()), camera.cullFrustum, intArrayOf(target.width, target.height)) ?: return
        try {
            render(mc, renderer, camera, deltaTracker, p, level.gameTime)
            WallMirrors.useWorld(p, TEXTURE)
        } catch (t: Throwable) {
            failed = true
            KeshinMod.LOGGER.error("鏡の中のワールドを描けなかったので、このあとはプレイヤーだけを映します", t)
            ClientAvatarManager.toast("message.keshin.mirror_hq_failed")
        }
    }

    private fun render(mc: Minecraft, renderer: GameRenderer, camera: Camera, deltaTracker: DeltaTracker, p: WallMirrors.Plan, gameTime: Long) {
        val accessor = renderer as GameRendererAccessor
        val extractor = mc.levelExtractor as LevelExtractorAccessor
        val n = p.surface.normal
        // Minecraft の向き: 前は (−sin, 0, cos)
        yaw = Math.toDegrees(atan2(-n.x, n.z)).toFloat()
        // 視錐台はバニラの間引き用と同じく、手前と奥を入れ替えない投影で作る。手前は鏡の面なので、鏡の裏（壁の中）は間引かれる
        val far = max(mc.options.effectiveRenderDistance * 64f, mc.options.cloudRange().get() * 16f)
        val zeroToOne = RenderSystem.getDevice().deviceInfo.isZZeroToOne
        frustum = Frustum(p.rotation, Matrix4f().setFrustum(p.left, p.right, p.bottom, p.top, p.near, far, zeroToOne)).also { it.prepare(p.eye.x, p.eye.y, p.eye.z) }
        plan = p
        rendering = true
        try {
            camera.update(deltaTracker)
            forgetRotation(extractor)
            val worldPartialTicks = deltaTracker.getGameTimeDeltaPartialTick(false)
            accessor.`keshin$extractCamera`(deltaTracker, worldPartialTicks, camera.getCameraEntityPartialTicks(deltaTracker))
            mc.levelExtractor.extract(deltaTracker, camera, worldPartialTicks)

            val state = renderer.gameRenderState()
            val cameraState = state.levelRenderState.cameraRenderState
            val options = state.optionsRenderState
            val target = renderer.mainRenderTarget()
            accessor.`keshin$globalSettingsUniform`().update(
                target.width, target.height, options.glintStrength, gameTime, deltaTracker, options.menuBackgroundBlurriness, cameraState.pos,
                options.textureFiltering == TextureFilteringMethod.RGSS,
            )
            RenderSystem.setProjectionMatrix(projectionBuffer().getBuffer(projection), ProjectionType.PERSPECTIVE)
            val fog = fogRenderer()
            fog.updateBuffer(cameraState.fogData)
            val terrainFog = fog.getBuffer(FogRenderer.FogMode.WORLD)
            val sky = !mc.gui.hud.bossOverlay.shouldCreateWorldFog()
            // 描く途中の線（揺れものを掴む光線など）は、描画用の集め先へ（ここはまだ描画状態を作る側の集め先になっている）
            mc.levelRenderer.collectPerFrameRenderThreadGizmos().use {
                mc.levelRenderer.render(accessor.`keshin$resourcePool`(), deltaTracker, false, cameraState, p.rotation, terrainFog, cameraState.fogData.color, sky)
            }
            fog.endFrame()
            capture(target)
        } finally {
            rendering = false
            plan = null
            frustum = null
            forgetRotation(extractor)
            camera.update(deltaTracker)
        }
    }

    /** 覚えているカメラの向きを捨て、次の描画状態づくりで見える区画の一覧を必ず作り直させる */
    private fun forgetRotation(extractor: LevelExtractorAccessor) {
        extractor.`keshin$setPrevCamRotX`(Double.MIN_VALUE)
        extractor.`keshin$setPrevCamRotY`(Double.MIN_VALUE)
    }

    /** 描いた画面の画像を、鏡のテクスチャへ写す（同じ大きさと形式で持つ） */
    private fun capture(target: RenderTarget) {
        val source = checkNotNull(target.colorTexture) { "画面の画像がありません" }
        val w = target.width
        val h = target.height
        var c = color
        if (c == null || c.getWidth(0) != w || c.getHeight(0) != h || c.format != source.format) {
            colorView?.close()
            c?.close()
            val device = RenderSystem.getDevice()
            c = device.createTexture({ "Keshin mirror world" }, GpuTexture.USAGE_COPY_DST or GpuTexture.USAGE_TEXTURE_BINDING, source.format, w, h, 1, 1)
            val v = device.createTextureView(c)
            color = c
            colorView = v
            texture.attach(c, v)
        }
        if (!registered) {
            Minecraft.getInstance().textureManager.register(TEXTURE, texture)
            registered = true
        }
        RenderSystem.getDevice().createCommandEncoder().copyTextureToTexture(source, c, 0, 0, 0, 0, 0, w, h)
    }

    private fun projectionBuffer(): ProjectionMatrixBuffer = projectionBuffer ?: ProjectionMatrixBuffer("Keshin mirror world").also { projectionBuffer = it }

    private fun fogRenderer(): FogRenderer = fog ?: FogRenderer().also { fog = it }
}
