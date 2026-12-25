package net.reiga7953.keshin.mod.mixin;

import com.mojang.blaze3d.resource.CrossFrameResourcePool;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.GlobalSettingsUniform;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * 鏡の中のワールド（{@link net.reiga7953.keshin.mod.client.mirror.MirrorPass}）を描くのに使う、GameRenderer の中身。
 * カメラの描画状態を作り直す extractCamera、地形の頂点シェーダーが読むカメラの位置を持つ globalSettingsUniform、
 * ワールドを描くときの中間の画像を貸す resourcePool
 */
@Mixin(GameRenderer.class)
public interface GameRendererAccessor {
    @Invoker("extractCamera")
    void keshin$extractCamera(DeltaTracker deltaTracker, float worldPartialTicks, float cameraEntityPartialTicks);

    @Accessor("globalSettingsUniform")
    GlobalSettingsUniform keshin$globalSettingsUniform();

    @Accessor("resourcePool")
    CrossFrameResourcePool keshin$resourcePool();
}
