package net.reiga7953.keshin.mod.mixin;

import java.util.List;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * 生き物の描画の重ね描きの一覧。アバターを着たプレイヤーは重ね描きを止めているので、
 * エリトラの翼（WingsLayer）だけをここから取り出して、アバターの背中に合わせて描く。
 */
@Mixin(LivingEntityRenderer.class)
public interface LivingEntityRendererAccessor {
    @Accessor("layers")
    List<RenderLayer<?, ?>> keshin$layers();
}
