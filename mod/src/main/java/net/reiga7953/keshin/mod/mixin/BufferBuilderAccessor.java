package net.reiga7953.keshin.mod.mixin;

import com.mojang.blaze3d.vertex.BufferBuilder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * 書いている頂点の先頭の位置。BufferBuilder は決まった名前の欄（Position・Color・UV0・UV1・UV2・Normal・LineWidth）しか埋めないので、
 * 変換シェーダーの頂点の形で足した欄（法線・接線・2 つ目の UV）は、ここから直に書く（{@link net.reiga7953.keshin.mod.client.render.ConvertedVertexSink}）
 */
@Mixin(BufferBuilder.class)
public interface BufferBuilderAccessor {
    @Accessor("vertexPointer")
    long keshin$vertexPointer();
}
