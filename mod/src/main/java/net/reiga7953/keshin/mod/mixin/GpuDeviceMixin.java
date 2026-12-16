package net.reiga7953.keshin.mod.mixin;

import com.mojang.blaze3d.systems.GpuDevice;
import net.reiga7953.keshin.mod.client.render.ConvertedPipelines;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * パイプラインの置き場が空になったこと（リソースの再読み込み）を、変換シェーダーのパイプラインに知らせる（{@link ConvertedPipelines}）。
 * 空になったあと作り直す前に描くと、既定の読み込み先で変換シェーダーの GLSL を探して壊れたパイプラインが残るため、作り直すまでは Mod 独自で描く
 */
@Mixin(GpuDevice.class)
public abstract class GpuDeviceMixin {
    @Inject(method = "clearPipelineCache", at = @At("HEAD"))
    private void keshin$pipelineCacheCleared(CallbackInfo ci) {
        ConvertedPipelines.INSTANCE.onPipelineCacheCleared();
    }
}
