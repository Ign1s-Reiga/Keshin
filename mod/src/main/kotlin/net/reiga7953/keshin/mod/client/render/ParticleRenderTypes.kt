package net.reiga7953.keshin.mod.client.render

import com.mojang.blaze3d.pipeline.BlendFunction
import com.mojang.blaze3d.pipeline.ColorTargetState
import com.mojang.blaze3d.pipeline.DepthStencilState
import com.mojang.blaze3d.pipeline.RenderPipeline
import com.mojang.blaze3d.platform.CompareOp
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.client.renderer.rendertype.RenderSetup
import net.minecraft.client.renderer.rendertype.RenderType
import net.minecraft.resources.Identifier
import net.neoforged.neoforge.client.event.RegisterRenderPipelinesEvent
import net.reiga7953.keshin.mod.KeshinMod

/**
 * アバターのパーティクルの描き方。バニラのパーティクル（PARTICLE_SNIPPET。ライトマップと霧が効く）の頂点に、自前のシェーダー keshin:core/avatar_particle で色を付ける。
 * Unity のパーティクルと同じく、深度は比べるが書かず、裏も描き、透明度で切り抜かない。混ぜ方は透明度で混ぜる（SrcAlpha, OneMinusSrcAlpha）か足す（SrcAlpha, One）
 */
object ParticleRenderTypes {
    private fun pipeline(path: String, blend: BlendFunction, additive: Boolean): RenderPipeline {
        var b = RenderPipeline.builder(RenderPipelines.PARTICLE_SNIPPET)
            .withLocation(KeshinMod.id("pipeline/$path"))
            .withFragmentShader(KeshinMod.id("core/avatar_particle"))
            .withColorTargetState(ColorTargetState(blend))
            .withDepthStencilState(DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false))
            .withCull(false)
        if (additive) b = b.withShaderDefine("ADDITIVE")
        return b.build()
    }

    val ALPHA: RenderPipeline = pipeline("avatar_particle_alpha", BlendFunction.TRANSLUCENT, additive = false)
    val ADDITIVE: RenderPipeline = pipeline("avatar_particle_additive", BlendFunction.LIGHTNING, additive = true)

    fun register(e: RegisterRenderPipelinesEvent) {
        e.registerPipeline(ALPHA)
        e.registerPipeline(ADDITIVE)
    }

    private val alphaTypes = HashMap<Identifier, RenderType>()
    private val additiveTypes = HashMap<Identifier, RenderType>()

    /** [texture] を貼る描き方。透明度で混ぜるものは、遠いものから描くよう四角形を並べ替える */
    fun of(additive: Boolean, texture: Identifier): RenderType = if (additive) {
        additiveTypes.getOrPut(texture) {
            RenderType.create("keshin_avatar_particle_additive", RenderSetup.builder(ADDITIVE).withTexture("Sampler0", texture).useLightmap().createRenderSetup())
        }
    } else {
        alphaTypes.getOrPut(texture) {
            RenderType.create("keshin_avatar_particle_alpha", RenderSetup.builder(ALPHA).withTexture("Sampler0", texture).useLightmap().sortOnUpload().createRenderSetup())
        }
    }
}
