package net.reiga7953.keshin.mod.client.mirror

import com.mojang.blaze3d.GpuFormat
import com.mojang.blaze3d.ProjectionType
import com.mojang.blaze3d.platform.Lighting
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.textures.AddressMode
import com.mojang.blaze3d.textures.FilterMode
import com.mojang.blaze3d.textures.GpuSampler
import com.mojang.blaze3d.textures.GpuTexture
import com.mojang.blaze3d.textures.GpuTextureView
import com.mojang.blaze3d.vertex.PoseStack
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.ProjectionMatrixBuffer
import net.minecraft.client.renderer.SubmitNodeStorage
import net.minecraft.client.renderer.fog.FogRenderer
import net.minecraft.client.renderer.state.level.CameraRenderState
import net.minecraft.client.renderer.texture.AbstractTexture
import net.minecraft.world.entity.Entity
import net.minecraft.world.phys.Vec3
import org.joml.Matrix4f
import org.joml.Quaternionf
import org.joml.Vector4fc

/**
 * 画面の外のテクスチャに、指定したエンティティ（プレイヤーならアバター）だけを描く。鏡に使う。
 *
 * GUI の人物プレビュー（PictureInPictureRenderer）と同じく、描画の出力先を自前の色と深度のテクスチャに差し替え、
 * 自前の SubmitNodeStorage に集めたものを FeatureRenderDispatcher で描く。違いは透視投影で、
 * ワールドと同じく「位置はカメラからの相対、向きは model-view 行列」で描くので、光の向きがワールドと合う。
 * 26.2 の深度は逆向き（手前が 1、奥が 0）なので、深度は 0 で消し、投影行列も手前と奥を入れ替えて作る。
 *
 * 描画スレッドで、フレームの描画の前（RenderFrameEvent.Pre）に呼ぶ。
 */
class OffscreenView(private val label: String) : AutoCloseable {
    private var color: GpuTexture? = null
    private var colorView: GpuTextureView? = null
    private var depth: GpuTexture? = null
    private var depthView: GpuTextureView? = null
    private val projectionBuffer = ProjectionMatrixBuffer("Keshin $label")
    private val storage = SubmitNodeStorage()

    /** ワールドの描画の種類から名前で使うためのテクスチャ */
    val texture = ViewTexture()

    val view: GpuTextureView? get() = colorView
    val sampler: GpuSampler get() = texture.getSampler()
    var width = 0
        private set
    var height = 0
        private set

    /**
     * [eye] から見た [entities] を描く。[viewRotation] はワールドの向きからカメラの向きへの回転、
     * [projection] は [frustum] か [perspective] で作った逆向き深度の投影行列。背景は [background]（RGBA 0〜1）で塗る。
     */
    fun render(
        width: Int,
        height: Int,
        eye: Vec3,
        viewRotation: Matrix4f,
        projection: Matrix4f,
        entities: List<Entity>,
        partialTick: Float,
        background: Vector4fc,
    ) {
        resize(width, height)
        RenderSystem.getDevice().createCommandEncoder().clearColorAndDepthTextures(color!!, background, depth!!, 0.0)
        if (entities.isEmpty()) return

        val mc = Minecraft.getInstance()
        val dispatcher = mc.entityRenderDispatcher
        val camera = CameraRenderState()
        camera.pos = eye
        camera.orientation = Quaternionf().setFromUnnormalized(viewRotation).conjugate()
        val previousProjection = RenderSystem.getProjectionMatrixBuffer()
        val previousProjectionType = RenderSystem.getProjectionType()
        val previousFog = RenderSystem.getShaderFog()
        val modelView = RenderSystem.getModelViewStack()
        modelView.pushMatrix()
        try {
            RenderSystem.setProjectionMatrix(projectionBuffer.getBuffer(projection), ProjectionType.PERSPECTIVE)
            RenderSystem.setShaderFog(noFog().getBuffer(FogRenderer.FogMode.NONE))
            mc.gameRenderer.lighting().setupFor(Lighting.Entry.LEVEL)
            RenderSystem.outputColorTextureOverride = colorView
            RenderSystem.outputDepthTextureOverride = depthView
            modelView.set(viewRotation)
            val poseStack = PoseStack()
            for (entity in entities) {
                val state = dispatcher.extractEntity(entity, partialTick)
                // 鏡の中では名前・影・紐は出さない
                state.nameTag = null
                state.scoreText = null
                state.leashStates = null
                state.shadowPieces.clear()
                dispatcher.submit(state, camera, state.x - eye.x, state.y - eye.y, state.z - eye.z, poseStack, storage)
            }
            mc.gameRenderer.featureRenderDispatcher().renderAllFeatures(storage)
        } finally {
            RenderSystem.outputColorTextureOverride = null
            RenderSystem.outputDepthTextureOverride = null
            modelView.popMatrix()
            if (previousProjection != null) RenderSystem.setProjectionMatrix(previousProjection, previousProjectionType)
            if (previousFog != null) RenderSystem.setShaderFog(previousFog)
        }
    }

    private fun resize(w: Int, h: Int) {
        if (color != null && width == w && height == h) return
        releaseTextures()
        val device = RenderSystem.getDevice()
        val depthFormat = Minecraft.getInstance().gameRenderer.mainRenderTarget().depthTexture!!.format
        val c = device.createTexture({ "Keshin $label color" }, COLOR_USAGE, GpuFormat.RGBA8_UNORM, w, h, 1, 1)
        val d = device.createTexture({ "Keshin $label depth" }, DEPTH_USAGE, depthFormat, w, h, 1, 1)
        val cv = device.createTextureView(c)
        color = c
        depth = d
        colorView = cv
        depthView = device.createTextureView(d)
        width = w
        height = h
        texture.attach(c, cv)
    }

    private fun releaseTextures() {
        colorView?.close()
        color?.close()
        depthView?.close()
        depth?.close()
        colorView = null
        color = null
        depthView = null
        depth = null
    }

    override fun close() {
        releaseTextures()
        projectionBuffer.close()
    }

    /** 描いたテクスチャを、テクスチャの名前で使えるようにする（線形補間、端は伸ばす）。中身は [OffscreenView] が持つ */
    class ViewTexture : AbstractTexture() {
        init {
            sampler = RenderSystem.getSamplerCache().getSampler(AddressMode.CLAMP_TO_EDGE, AddressMode.CLAMP_TO_EDGE, FilterMode.LINEAR, FilterMode.LINEAR, false)
        }

        val ready: Boolean get() = textureView != null

        fun attach(texture: GpuTexture, view: GpuTextureView) {
            this.texture = texture
            this.textureView = view
        }

        /** 中身は OffscreenView が閉じるので、ここでは手放すだけ */
        override fun close() {
            texture = null
            textureView = null
        }
    }

    companion object {
        private const val COLOR_USAGE = GpuTexture.USAGE_COPY_DST or GpuTexture.USAGE_TEXTURE_BINDING or GpuTexture.USAGE_RENDER_ATTACHMENT
        private const val DEPTH_USAGE = GpuTexture.USAGE_COPY_DST or GpuTexture.USAGE_RENDER_ATTACHMENT
        private var fog: FogRenderer? = null

        /** 霧なしの設定を取るための FogRenderer（ゲームのものは外から取れないので 1 つ持つ） */
        private fun noFog(): FogRenderer = fog ?: FogRenderer().also { fog = it }

        /**
         * 逆向き深度の透視投影。[left]〜[top] は [near] の距離での視野の端（カメラ空間、x 右・y 上）。
         * 壁の鏡は視野の窓を鏡の四隅に合わせるので、左右・上下が非対称になる。
         */
        fun frustum(left: Float, right: Float, bottom: Float, top: Float, near: Float, far: Float): Matrix4f {
            // JOML の setFrustum は 5 番目の引数の距離で端を受け取るので、奥の距離まで引き延ばしてから手前と奥を入れ替える
            val k = far / near
            val zeroToOne = RenderSystem.getDevice().deviceInfo.isZZeroToOne
            return Matrix4f().setFrustum(left * k, right * k, bottom * k, top * k, far, near, zeroToOne)
        }

        /** 逆向き深度の、左右対称の透視投影（[fovDegrees] は縦の視野角） */
        fun perspective(fovDegrees: Float, aspect: Float, near: Float, far: Float): Matrix4f {
            val zeroToOne = RenderSystem.getDevice().deviceInfo.isZZeroToOne
            return Matrix4f().setPerspective(Math.toRadians(fovDegrees.toDouble()).toFloat(), aspect, far, near, zeroToOne)
        }
    }
}
