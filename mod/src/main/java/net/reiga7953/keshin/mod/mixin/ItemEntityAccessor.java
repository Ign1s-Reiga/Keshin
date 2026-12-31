package net.reiga7953.keshin.mod.mixin;

import net.minecraft.world.entity.item.ItemEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * 落ちているアイテムを拾えるまでの残り（{@link net.reiga7953.keshin.mod.server.ItemGrabService}）。
 * バニラには読む手段がなく、32767 は「誰も拾えない」（飾りに使うアイテムなど）なので、それを掴ませないために読む
 */
@Mixin(ItemEntity.class)
public interface ItemEntityAccessor {
    @Accessor("pickupDelay")
    int keshin$pickupDelay();
}
