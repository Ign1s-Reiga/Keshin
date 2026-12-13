package net.reiga7953.keshin.mod.client.render

import com.mojang.blaze3d.pipeline.BlendFunction
import com.mojang.blaze3d.pipeline.ColorTargetState
import com.mojang.blaze3d.pipeline.RenderPipeline
import net.minecraft.client.renderer.BindGroupLayouts
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.client.renderer.rendertype.RenderSetup
import net.minecraft.client.renderer.rendertype.RenderType
import net.minecraft.resources.Identifier
import net.neoforged.neoforge.client.NeoForgeRenderPipelines
import net.neoforged.neoforge.client.event.RegisterRenderPipelinesEvent
import net.reiga7953.keshin.mod.KeshinMod

/**
 * 面の向きの明るさを付けない生き物の描き方（両面の切り抜き・片面の切り抜き・両面の半透明・片面の半透明）。
 * バニラの entityCutout・entityCutoutCull・entityTranslucent と同じで、シェーダーの `PER_FACE_LIGHTING` の代わりに `NO_CARDINAL_LIGHTING` を付ける。
 * 頂点の色がそのまま使われ、昼夜とブロックの明るさ（ライトマップ）とダメージの赤（オーバーレイ）はバニラと同じく効く。
 * lilToon の影を頂点の色で付けるマテリアルと、光らない（unlit）マテリアルに使う（設計書「lilToon の影」）
 * バニラには片面の半透明が無いので、バニラの光で描く片面の半透明は NeoForge の ENTITY_TRANSLUCENT_CULL を使う（[litTranslucentCull]）
 */
object AvatarRenderTypes {
    private fun pipeline(path: String, cull: Boolean, translucent: Boolean): RenderPipeline {
        var b = RenderPipeline.builder(RenderPipelines.ENTITY_SNIPPET)
            .withLocation(KeshinMod.id("pipeline/$path"))
            .withShaderDefine("ALPHA_CUTOUT", 0.1f)
            .withShaderDefine("NO_CARDINAL_LIGHTING")
            .withBindGroupLayout(BindGroupLayouts.SAMPLER1)
        if (!cull) b = b.withCull(false)
        if (translucent) b = b.withColorTargetState(ColorTargetState(BlendFunction.TRANSLUCENT))
        return b.build()
    }

    val CUTOUT: RenderPipeline = pipeline("avatar_cutout", cull = false, translucent = false)
    val CUTOUT_CULL: RenderPipeline = pipeline("avatar_cutout_cull", cull = true, translucent = false)
    val TRANSLUCENT: RenderPipeline = pipeline("avatar_translucent", cull = false, translucent = true)
    val TRANSLUCENT_CULL: RenderPipeline = pipeline("avatar_translucent_cull", cull = true, translucent = true)

    fun register(e: RegisterRenderPipelinesEvent) {
        e.registerPipeline(CUTOUT)
        e.registerPipeline(CUTOUT_CULL)
        e.registerPipeline(TRANSLUCENT)
        e.registerPipeline(TRANSLUCENT_CULL)
    }

    private val cutout = HashMap<Identifier, RenderType>()
    private val cutoutCull = HashMap<Identifier, RenderType>()
    private val translucent = HashMap<Identifier, RenderType>()
    private val translucentCull = HashMap<Identifier, RenderType>()
    private val litTranslucentCull = HashMap<Identifier, RenderType>()

    private fun create(name: String, pipeline: RenderPipeline, texture: Identifier, sort: Boolean): RenderType {
        var b = RenderSetup.builder(pipeline)
            .withTexture("Sampler0", texture)
            .useLightmap()
            .useOverlay()
            .affectsCrumbling()
        if (sort) b = b.sortOnUpload()
        return RenderType.create(name, b.setOutline(RenderSetup.OutlineProperty.AFFECTS_OUTLINE).createRenderSetup())
    }

    /** 両面の切り抜き（バニラの entityCutout） */
    fun cutout(texture: Identifier): RenderType = cutout.getOrPut(texture) { create("keshin_avatar_cutout", CUTOUT, texture, sort = false) }

    /** 片面の切り抜き（バニラの entityCutoutCull） */
    fun cutoutCull(texture: Identifier): RenderType = cutoutCull.getOrPut(texture) { create("keshin_avatar_cutout_cull", CUTOUT_CULL, texture, sort = false) }

    /** 両面の半透明（バニラの entityTranslucent） */
    fun translucent(texture: Identifier): RenderType = translucent.getOrPut(texture) { create("keshin_avatar_translucent", TRANSLUCENT, texture, sort = true) }

    /** 片面の半透明（[translucent] で裏面を消すもの） */
    fun translucentCull(texture: Identifier): RenderType = translucentCull.getOrPut(texture) { create("keshin_avatar_translucent_cull", TRANSLUCENT_CULL, texture, sort = true) }

    /** バニラの光で描く片面の半透明（NeoForge の ENTITY_TRANSLUCENT_CULL。バニラの entityTranslucent で裏面を消すもの） */
    fun litTranslucentCull(texture: Identifier): RenderType =
        litTranslucentCull.getOrPut(texture) { create("keshin_avatar_lit_translucent_cull", NeoForgeRenderPipelines.ENTITY_TRANSLUCENT_CULL, texture, sort = true) }
}
