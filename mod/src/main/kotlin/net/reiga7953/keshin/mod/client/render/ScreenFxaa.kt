package net.reiga7953.keshin.mod.client.render

import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.resource.CrossFrameResourcePool
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.LevelTargetBundle
import net.reiga7953.keshin.mod.KeshinMod
import net.reiga7953.keshin.mod.client.KeshinClientConfig

/**
 * 画面の縁のギザギザを、後処理の FXAA（`keshin:post_effect/fxaa`）でなめらかにする（設計書「アンチエイリアス」）。
 * 26.2 の描画の仕組みには MSAA が無いので、描き終えた画面に掛ける。画面全体（ワールド・アバター・一人称の腕）に効く。
 * 掛けるのは GameRenderer.render がワールドと一人称の腕を描いた直後で、スクリーンショットを撮る前（GameRendererMixin）。
 * 後処理の途中の描画先は、自前の資源の置き場から借りる（GameRenderer のものは外から使えない）
 */
object ScreenFxaa {
    private val ID = KeshinMod.id("fxaa")

    /** 途中の描画先の置き場。使わなくなった描画先は 3 フレームで消える */
    private val pool = CrossFrameResourcePool(3)

    @JvmStatic
    fun apply(mainTarget: RenderTarget) {
        if (!KeshinClientConfig.fxaa()) return
        val chain = Minecraft.getInstance().shaderManager.getPostChain(ID, LevelTargetBundle.MAIN_TARGETS) ?: return
        chain.process(mainTarget, pool)
        pool.endFrame()
    }
}
