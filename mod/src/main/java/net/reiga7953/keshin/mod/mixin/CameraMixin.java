package net.reiga7953.keshin.mod.mixin;

import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.reiga7953.keshin.camera.PhotoRig;
import net.reiga7953.keshin.mod.client.KeshinCamera;
import net.reiga7953.keshin.mod.client.camera.PhotoCamera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 寝姿勢のとき、視点の高さを寝姿勢の目の高さまで下げる（{@link KeshinCamera}）。
 * NeoForge のイベントには視点の位置を変えるものが無いので、Camera.alignWithEntity が視点を置く setPosition(x, y, z) の y を変える。
 * 三人称では、下げた位置から後ろへ引くことになる。トロッコに乗っているとき（setPosition(Vec3) を使う側）は変えない
 * <p>
 * VRChat 風カメラを開いている間は、alignWithEntity の終わりで視点をカメラの位置と向きに置き直し、detached を真にして自分のアバターも描かせる（{@link PhotoCamera}）。
 * alignWithEntity の後で視野角と視錐台を作るので、どちらもカメラの位置で作られる
 */
@Mixin(Camera.class)
public abstract class CameraMixin {
    @Shadow
    private Entity entity;

    @Shadow
    private boolean detached;

    @Shadow
    protected abstract void setPosition(Vec3 position);

    @Shadow
    protected abstract void setRotation(float yRot, float xRot, float roll);

    @ModifyArg(method = "alignWithEntity", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;setPosition(DDD)V"), index = 1)
    private double keshin$lowerEye(double y) {
        return y + KeshinCamera.eyeOffset(this.entity);
    }

    @Inject(method = "alignWithEntity", at = @At("TAIL"))
    private void keshin$photoCamera(float partialTicks, CallbackInfo ci) {
        PhotoRig.View view = PhotoCamera.view(partialTicks);
        if (view == null) return;
        this.setRotation(view.getYaw(), view.getPitch(), 0.0F);
        this.setPosition(new Vec3(view.getX(), view.getY(), view.getZ()));
        this.detached = true;
    }
}
