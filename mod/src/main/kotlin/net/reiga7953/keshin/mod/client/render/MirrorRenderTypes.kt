package net.reiga7953.keshin.mod.client.render

import com.mojang.blaze3d.pipeline.ColorTargetState
import com.mojang.blaze3d.pipeline.RenderPipeline
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.client.renderer.rendertype.RenderSetup
import net.minecraft.client.renderer.rendertype.RenderType
import net.minecraft.resources.Identifier
import net.neoforged.neoforge.client.event.RegisterRenderPipelinesEvent
import net.reiga7953.keshin.mod.KeshinMod

/**
 * 鏡の面（壁ミラーとパーソナルミラー）の描き方。バニラの文字の描き方（ワールドの文字。ライトマップと霧が効く）と同じ頂点で、
 * 混ぜずに不透明で描き、テクスチャのアルファも使わない（keshin:core/mirror）。
 * 空と地形も描いた映り込み（HQ）は、描いた画面のアルファが空などで 0 のことがあり、文字の描き方では穴が開いたり透けたりするため
 */
object MirrorRenderTypes {
    val PIPELINE: RenderPipeline = RenderPipeline.builder(RenderPipelines.WORLD_TEXT_SNIPPET)
        .withLocation(KeshinMod.id("pipeline/mirror"))
        .withVertexShader(KeshinMod.id("core/mirror"))
        .withFragmentShader(KeshinMod.id("core/mirror"))
        .withColorTargetState(ColorTargetState.DEFAULT)
        .build()

    fun register(e: RegisterRenderPipelinesEvent) {
        e.registerPipeline(PIPELINE)
    }

    private val types = HashMap<Identifier, RenderType>()

    /** [texture] を不透明で貼る描き方。頂点は位置・UV・ライトマップ・色（RenderTypes.text と同じ） */
    fun surface(texture: Identifier): RenderType = types.getOrPut(texture) {
        RenderType.create("keshin_mirror", RenderSetup.builder(PIPELINE).withTexture("Sampler0", texture).useLightmap().createRenderSetup())
    }
}
