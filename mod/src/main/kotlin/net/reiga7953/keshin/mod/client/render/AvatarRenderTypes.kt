package net.reiga7953.keshin.mod.client.render

import com.mojang.blaze3d.pipeline.BindGroupLayout
import com.mojang.blaze3d.pipeline.BlendFunction
import com.mojang.blaze3d.pipeline.ColorTargetState
import com.mojang.blaze3d.pipeline.RenderPipeline
import net.minecraft.client.renderer.BindGroupLayouts
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.client.renderer.rendertype.RenderSetup
import net.minecraft.client.renderer.rendertype.RenderType
import net.minecraft.resources.Identifier
import net.neoforged.neoforge.client.event.RegisterRenderPipelinesEvent
import net.reiga7953.keshin.mod.KeshinMod

/**
 * アバターの描き方（両面の切り抜き・片面の切り抜き・両面の半透明・片面の半透明）。設計書「自前のシェーダー」。
 * バニラの生き物の描き方（ENTITY_SNIPPET）に、自前のシェーダー keshin:core/avatar と、マテリアルの値のテクスチャ（KeshinMaterials）、
 * 影のテクスチャ（KeshinShade）と発光のテクスチャ（KeshinEmissive）を足したもの。
 * 影はシェーダーが画素ごとに付け（lilToon の影・バニラの光・光らない、をマテリアルごとに選ぶ）、昼夜とブロックの明るさ（ライトマップ）と
 * ダメージの赤（オーバーレイ）はバニラと同じく効く。切り抜きのしきい値はバニラと同じ 0.1
 */
object AvatarRenderTypes {
    /** マテリアルの値（AvatarTextures.materials）を読むサンプラー */
    const val MATERIALS_SAMPLER = "KeshinMaterials"

    /** 影の側で基本のテクスチャの代わりに使うテクスチャ（無いマテリアルは白） */
    const val SHADE_SAMPLER = "KeshinShade"

    /** 発光のテクスチャ（無いマテリアルは白。マテリアルの発光の色に掛ける） */
    const val EMISSIVE_SAMPLER = "KeshinEmissive"

    private val MATERIALS_LAYOUT: BindGroupLayout = BindGroupLayout.builder().withSampler(MATERIALS_SAMPLER).withSampler(SHADE_SAMPLER).withSampler(EMISSIVE_SAMPLER).build()

    private fun pipeline(path: String, cull: Boolean, translucent: Boolean): RenderPipeline {
        var b = RenderPipeline.builder(RenderPipelines.ENTITY_SNIPPET)
            .withLocation(KeshinMod.id("pipeline/$path"))
            .withVertexShader(KeshinMod.id("core/avatar"))
            .withFragmentShader(KeshinMod.id("core/avatar"))
            .withShaderDefine("ALPHA_CUTOUT", 0.1f)
            .withBindGroupLayout(BindGroupLayouts.SAMPLER1)
            .withBindGroupLayout(MATERIALS_LAYOUT)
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

    /** 描き方の種類 */
    enum class Kind(val pipeline: RenderPipeline, val sort: Boolean) {
        CUTOUT(AvatarRenderTypes.CUTOUT, false),
        CUTOUT_CULL(AvatarRenderTypes.CUTOUT_CULL, false),
        TRANSLUCENT(AvatarRenderTypes.TRANSLUCENT, true),
        TRANSLUCENT_CULL(AvatarRenderTypes.TRANSLUCENT_CULL, true),
    }

    private data class Key(val kind: Kind, val texture: Identifier, val shade: Identifier, val emissive: Identifier, val materials: Identifier)

    private val types = HashMap<Key, RenderType>()

    /** [texture] を貼り、影の側で [shade]、発光に [emissive] を使い、マテリアルの値を [materials] から読む描き方 */
    fun of(kind: Kind, texture: Identifier, shade: Identifier, emissive: Identifier, materials: Identifier): RenderType = types.getOrPut(Key(kind, texture, shade, emissive, materials)) {
        var b = RenderSetup.builder(kind.pipeline)
            .withTexture("Sampler0", texture)
            .withTexture(MATERIALS_SAMPLER, materials)
            .withTexture(SHADE_SAMPLER, shade)
            .withTexture(EMISSIVE_SAMPLER, emissive)
            .useLightmap()
            .useOverlay()
            .affectsCrumbling()
        if (kind.sort) b = b.sortOnUpload()
        RenderType.create("keshin_avatar_${kind.name.lowercase()}", b.setOutline(RenderSetup.OutlineProperty.AFFECTS_OUTLINE).createRenderSetup())
    }
}
