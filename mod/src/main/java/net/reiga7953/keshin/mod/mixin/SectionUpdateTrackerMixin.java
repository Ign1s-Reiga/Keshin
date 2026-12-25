package net.reiga7953.keshin.mod.mixin;

import net.minecraft.client.SectionUpdateTracker;
import net.minecraft.core.SectionPos;
import net.reiga7953.keshin.mod.client.mirror.MirrorPass;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 鏡の中のワールドを描いている間（{@link MirrorPass}）は、作り直しが要る区画の一覧の中心を、本当のカメラのままにする（LevelRendererMixin と同じ理由）
 */
@Mixin(SectionUpdateTracker.class)
public abstract class SectionUpdateTrackerMixin {
    @Inject(method = "repositionCamera", at = @At("HEAD"), cancellable = true)
    private void keshin$keepCenter(SectionPos cameraSectionPos, CallbackInfo ci) {
        if (MirrorPass.isActive()) ci.cancel();
    }
}
