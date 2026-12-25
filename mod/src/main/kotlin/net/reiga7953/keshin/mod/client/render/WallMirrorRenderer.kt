package net.reiga7953.keshin.mod.client.render

import com.mojang.blaze3d.vertex.PoseStack
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.entity.EntityRenderer
import net.minecraft.client.renderer.entity.EntityRendererProvider
import net.minecraft.client.renderer.entity.state.EntityRenderState
import net.minecraft.client.renderer.state.level.CameraRenderState
import net.minecraft.core.Direction
import net.reiga7953.keshin.mod.client.AvatarTextures
import net.reiga7953.keshin.mod.client.mirror.MirrorPass
import net.reiga7953.keshin.mod.client.mirror.WallMirrorGeometry
import net.reiga7953.keshin.mod.client.mirror.WallMirrors
import net.reiga7953.keshin.mod.entity.MirrorSize
import net.reiga7953.keshin.mod.entity.WallMirrorEntity

class WallMirrorRenderState : EntityRenderState() {
    var entityId = -1
    var direction: Direction = Direction.SOUTH
    var size = MirrorSize.SMALL
}

/**
 * 壁ミラーの面を描く。映り込みを描いている鏡なら WallMirrors のテクスチャを明るさそのまま・不透明で貼り（MirrorRenderTypes）、
 * ほかの鏡は暗い面にする。映り込みはフレームの描画の前に描いてあるので、UV はそのときのものを使う。
 * 鏡の中のワールド（MirrorPass）を描いている間は、描いている鏡そのものは描かない（鏡の面は仮のカメラの手前の切り口にある）
 */
class WallMirrorRenderer(context: EntityRendererProvider.Context) : EntityRenderer<WallMirrorEntity, WallMirrorRenderState>(context) {

    override fun createRenderState(): WallMirrorRenderState = WallMirrorRenderState()

    override fun extractRenderState(entity: WallMirrorEntity, state: WallMirrorRenderState, partialTicks: Float) {
        super.extractRenderState(entity, state, partialTicks)
        state.entityId = entity.id
        state.direction = entity.direction
        state.size = entity.size
    }

    override fun submit(state: WallMirrorRenderState, poseStack: PoseStack, collector: SubmitNodeCollector, camera: CameraRenderState) {
        if (MirrorPass.isRendering(state.entityId)) return
        val active = WallMirrors.isActive(state.entityId)
        val texture = if (active) WallMirrors.texture else AvatarTextures.white()
        val uv = if (active) WallMirrors.uv.copyOf() else IDLE_UV
        val color = if (active) -0x1 else IDLE_COLOR
        val light = if (active) FULL_BRIGHT else state.lightCoords
        val corners = WallMirrorGeometry.corners(state.direction, state.size)
        collector.submitCustomGeometry(poseStack, MirrorRenderTypes.surface(texture)) { pose, buffer ->
            for ((i, c) in corners.withIndex()) {
                buffer.addVertex(pose, c.x.toFloat(), c.y.toFloat(), c.z.toFloat())
                    .setUv(uv[i * 2], uv[i * 2 + 1])
                    .setLight(light)
                    .setColor(color)
            }
        }
        super.submit(state, poseStack, collector, camera)
    }

    private companion object {
        const val FULL_BRIGHT = 0xF000F0
        val IDLE_COLOR = 0xFF2A3038.toInt()
        val IDLE_UV = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)
    }
}
