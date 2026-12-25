package net.reiga7953.keshin.mod.mixin;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.reiga7953.keshin.mod.client.render.ScreenFxaa;
import net.reiga7953.keshin.mod.client.camera.PhotoCamera;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ワールドと一人称の腕を描いた直後（スクリーンショットを撮る前）に、画面へ FXAA を掛ける（{@link ScreenFxaa}）。
 * NeoForge の RenderLevelStageEvent.AfterLevel は一人称の腕より前なので、腕にも効くよう GameRenderer.render の中で呼ぶ
 * <p>
 * VRChat 風カメラ（{@link PhotoCamera}）の露出・左右反転・写真も、FXAA の後のここで行う（GUI を描く前なので、写真に画面は写らない）。
 * カメラを開いている間は、歩くときと痛いときの視点の揺れ（bobView・bobHurt）を止める
 */
@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
    @Shadow
    @Final
    private RenderTarget mainRenderTarget;

    @Inject(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;tryTakeScreenshotIfNeeded()V"))
    private void keshin$antialias(DeltaTracker deltaTracker, boolean advanceGameTime, CallbackInfo ci) {
        ScreenFxaa.apply(this.mainRenderTarget);
        PhotoCamera.afterLevel(this.mainRenderTarget);
    }

    @Inject(method = "bobView", at = @At("HEAD"), cancellable = true)
    private void keshin$noBobView(CameraRenderState cameraState, PoseStack poseStack, CallbackInfo ci) {
        if (PhotoCamera.isActive()) ci.cancel();
    }

    @Inject(method = "bobHurt", at = @At("HEAD"), cancellable = true)
    private void keshin$noBobHurt(CameraRenderState cameraState, PoseStack poseStack, CallbackInfo ci) {
        if (PhotoCamera.isActive()) ci.cancel();
    }
}
