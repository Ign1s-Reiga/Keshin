package net.reiga7953.keshin.mod.registry

import net.reiga7953.keshin.mod.KeshinMod
import net.reiga7953.keshin.mod.entity.MirrorSize
import net.reiga7953.keshin.mod.item.PenItem
import net.reiga7953.keshin.mod.item.WallMirrorItem
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceKey
import net.minecraft.world.item.BlockItem
import net.minecraft.world.item.Item
import net.neoforged.neoforge.registries.DeferredItem
import net.neoforged.neoforge.registries.DeferredRegister

object ModItems {
    val ITEMS: DeferredRegister.Items = DeferredRegister.createItems(KeshinMod.MOD_ID)

    val MIRROR_BUTTON: DeferredItem<BlockItem> = ITEMS.register("mirror_button") { id ->
        BlockItem(
            ModBlocks.MIRROR_BUTTON.get(),
            Item.Properties().setId(ResourceKey.create(Registries.ITEM, id)).useBlockDescriptionPrefix(),
        )
    }

    val PEN: DeferredItem<PenItem> = ITEMS.register("pen") { id ->
        PenItem(Item.Properties().setId(ResourceKey.create(Registries.ITEM, id)).stacksTo(1))
    }

    val WALL_MIRROR_SMALL: DeferredItem<WallMirrorItem> = ITEMS.register("wall_mirror_small") { id ->
        WallMirrorItem(MirrorSize.SMALL, Item.Properties().setId(ResourceKey.create(Registries.ITEM, id)))
    }

    val WALL_MIRROR_LARGE: DeferredItem<WallMirrorItem> = ITEMS.register("wall_mirror_large") { id ->
        WallMirrorItem(MirrorSize.LARGE, Item.Properties().setId(ResourceKey.create(Registries.ITEM, id)))
    }
}
