package net.reiga7953.keshin.mod.registry

import net.reiga7953.keshin.mod.KeshinMod
import net.minecraft.core.registries.Registries
import net.minecraft.network.chat.Component
import net.minecraft.world.item.CreativeModeTab
import net.minecraft.world.item.ItemStack
import net.neoforged.neoforge.registries.DeferredHolder
import net.neoforged.neoforge.registries.DeferredRegister
import java.util.function.Supplier

object ModCreativeTabs {
    val TABS: DeferredRegister<CreativeModeTab> = DeferredRegister.create(Registries.CREATIVE_MODE_TAB, KeshinMod.MOD_ID)

    val MAIN: DeferredHolder<CreativeModeTab, CreativeModeTab> = TABS.register(
        "main",
        Supplier {
            CreativeModeTab.builder()
                .title(Component.translatable("itemGroup.keshin"))
                .icon { ItemStack(ModItems.PEN.get()) }
                .displayItems { _, output ->
                    output.accept(ModItems.MIRROR_BUTTON.get())
                    output.accept(ModItems.WALL_MIRROR_SMALL.get())
                    output.accept(ModItems.WALL_MIRROR_LARGE.get())
                    output.accept(ModItems.PEN.get())
                    output.accept(ModItems.ERASER.get())
                }
                .build()
        },
    )
}
