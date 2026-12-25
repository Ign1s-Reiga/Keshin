package net.reiga7953.keshin.mod.mixin;

import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.phys.Vec3;
import net.reiga7953.keshin.mod.client.mirror.MirrorPass;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 鏡の中のワールドを描いている間（{@link MirrorPass}）は、区画の並び（ViewArea）の中心と、半透明の区画を並べ直す基準を、本当のカメラのままにする。
 * 鏡の中のカメラで動かすと、毎フレーム中心が行き来して、区画のつながり（SectionOcclusionGraph）の作り直しと並べ直しが毎回走ってしまう
 */
@Mixin(LevelRenderer.class)
public abstract class LevelRendererMixin {
    @Inject(method = "repositionCamera", at = @At("HEAD"), cancellable = true)
    private void keshin$keepViewArea(CameraRenderState camera, CallbackInfo ci) {
        if (MirrorPass.isActive()) ci.cancel();
    }

    @Inject(method = "scheduleTranslucentSectionResort", at = @At("HEAD"), cancellable = true)
    private void keshin$keepTranslucentOrder(Vec3 cameraPos, CallbackInfo ci) {
        if (MirrorPass.isActive()) ci.cancel();
    }
}
