package net.reiga7953.keshin.mod.mixin;

import net.minecraft.client.renderer.item.ItemStackRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** 持ち物の描画状態の、使っているモデルの枚数と各モデル。一人称で持ち物の置き方を調べるのに使う（{@link net.reiga7953.keshin.mod.client.render.FirstPersonTool}） */
@Mixin(ItemStackRenderState.class)
public interface ItemStackRenderStateAccessor {
    @Accessor("activeLayerCount")
    int keshin$activeLayerCount();

    @Accessor("layers")
    ItemStackRenderState.LayerRenderState[] keshin$layers();
}
