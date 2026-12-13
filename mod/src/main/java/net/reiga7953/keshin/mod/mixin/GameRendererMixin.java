package net.reiga7953.keshin.mod.mixin;

import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.GameRenderer;
import net.reiga7953.keshin.mod.client.render.ScreenFxaa;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ワールドと一人称の腕を描いた直後（スクリーンショットを撮る前）に、画面へ FXAA を掛ける（{@link ScreenFxaa}）。
 * NeoForge の RenderLevelStageEvent.AfterLevel は一人称の腕より前なので、腕にも効くよう GameRenderer.render の中で呼ぶ
 */
@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
    @Shadow
    @Final
    private RenderTarget mainRenderTarget;

    @Inject(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;tryTakeScreenshotIfNeeded()V"))
    private void keshin$antialias(DeltaTracker deltaTracker, boolean advanceGameTime, CallbackInfo ci) {
        ScreenFxaa.apply(this.mainRenderTarget);
    }
}
