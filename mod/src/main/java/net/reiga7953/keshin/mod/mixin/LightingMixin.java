package net.reiga7953.keshin.mod.mixin;

import com.mojang.blaze3d.platform.Lighting;
import net.reiga7953.keshin.mod.client.render.ToonLights;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * いま生き物に使われている光の種類（ワールド・持ち物・インベントリの人形）を覚える（{@link ToonLights}）。
 * アバターの影を頂点の色で付けるとき、光の向きをバニラが使うものに合わせるのに使う。光の種類を知らせるイベントが無いので、Lighting.setupFor の初めで受け取る
 */
@Mixin(Lighting.class)
public abstract class LightingMixin {
    @Inject(method = "setupFor", at = @At("HEAD"))
    private void keshin$rememberEntry(Lighting.Entry entry, CallbackInfo ci) {
        ToonLights.setCurrent(entry);
    }
}
