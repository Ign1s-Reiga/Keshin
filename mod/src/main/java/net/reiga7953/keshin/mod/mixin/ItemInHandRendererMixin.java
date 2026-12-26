package net.reiga7953.keshin.mod.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.reiga7953.keshin.mod.client.render.FirstPersonTool;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 一人称で持ち物を描く直前（renderItem の最初）に、柄のある持ち物ならそれを握るアバターの腕を出す（{@link FirstPersonTool}）。
 * このときの PoseStack には、振る・食べる・持ち替えなど、バニラの腕の動きがすべて入っている
 */
@Mixin(ItemInHandRenderer.class)
public abstract class ItemInHandRendererMixin {
    @Inject(method = "renderItem", at = @At("HEAD"))
    private void keshin$holdItem(LivingEntity mob, ItemStack itemStack, ItemDisplayContext type, PoseStack poseStack, SubmitNodeCollector submitNodeCollector, int lightCoords, CallbackInfo ci) {
        FirstPersonTool.onRenderItem(mob, itemStack, type, poseStack, submitNodeCollector, lightCoords);
    }
}
