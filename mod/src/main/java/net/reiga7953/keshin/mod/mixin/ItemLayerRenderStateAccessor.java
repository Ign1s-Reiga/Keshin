package net.reiga7953.keshin.mod.mixin;

import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.special.SpecialModelRenderer;
import net.minecraft.client.resources.model.cuboid.ItemTransform;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** 持ち物のモデル 1 枚の、置き方（display）と特別な描き方。一人称で持ち物の置き方を調べるのに使う（{@link net.reiga7953.keshin.mod.client.render.FirstPersonTool}） */
@Mixin(ItemStackRenderState.LayerRenderState.class)
public interface ItemLayerRenderStateAccessor {
    @Accessor("itemTransform")
    ItemTransform keshin$itemTransform();

    @Accessor("specialRenderer")
    @Nullable SpecialModelRenderer<Object> keshin$specialRenderer();
}
