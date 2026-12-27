package net.reiga7953.keshin.mod.mixin;

import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.special.SpecialModelRenderer;
import net.minecraft.client.resources.model.cuboid.ItemTransform;
import org.joml.Matrix4f;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * 持ち物のモデル 1 枚の、置き方（display）と特別な描き方と、items の定義の変換（transformation。置き方のあとに掛ける）。
 * 一人称で持ち物の置き方を調べる（{@link net.reiga7953.keshin.mod.client.render.FirstPersonTool}）のと、激流で回るときにトライデントを持ち直す
 * （{@link net.reiga7953.keshin.mod.client.render.AvatarRenderHook}）のに使う
 */
@Mixin(ItemStackRenderState.LayerRenderState.class)
public interface ItemLayerRenderStateAccessor {
    @Accessor("itemTransform")
    ItemTransform keshin$itemTransform();

    @Accessor("specialRenderer")
    @Nullable SpecialModelRenderer<Object> keshin$specialRenderer();

    @Accessor("localTransform")
    Matrix4f keshin$localTransform();
}
