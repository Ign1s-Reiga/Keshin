package net.reiga7953.keshin.mod.mixin;

import net.minecraft.client.renderer.extract.LevelExtractor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * LevelExtractor は、カメラの向きが 2 度の刻みで変わったときだけ、見える区画の一覧を視錐台で作り直す（applyFrustum）。
 * 鏡の中のワールドを描く前と後でカメラが入れ替わるので、覚えている向きを捨てて、必ず作り直させる
 * （{@link net.reiga7953.keshin.mod.client.mirror.MirrorPass}）
 */
@Mixin(LevelExtractor.class)
public interface LevelExtractorAccessor {
    @Accessor("prevCamRotX")
    void keshin$setPrevCamRotX(double value);

    @Accessor("prevCamRotY")
    void keshin$setPrevCamRotY(double value);
}
