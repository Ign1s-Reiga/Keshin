package net.reiga7953.keshin.mod.mixin;

import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import net.reiga7953.keshin.mod.client.KeshinCamera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * 寝姿勢のとき、視点の高さを寝姿勢の目の高さまで下げる（{@link KeshinCamera}）。
 * NeoForge のイベントには視点の位置を変えるものが無いので、Camera.alignWithEntity が視点を置く setPosition(x, y, z) の y を変える。
 * 三人称では、下げた位置から後ろへ引くことになる。トロッコに乗っているとき（setPosition(Vec3) を使う側）は変えない
 */
@Mixin(Camera.class)
public abstract class CameraMixin {
    @Shadow
    private Entity entity;

    @ModifyArg(method = "alignWithEntity", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;setPosition(DDD)V"), index = 1)
    private double keshin$lowerEye(double y) {
        return y + KeshinCamera.eyeOffset(this.entity);
    }
}
