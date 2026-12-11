package net.reiga7953.keshin.mod.registry

import net.reiga7953.keshin.mod.KeshinMod
import net.reiga7953.keshin.mod.block.MirrorButtonBlock
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceKey
import net.minecraft.world.level.block.SoundType
import net.minecraft.world.level.block.state.BlockBehaviour
import net.neoforged.neoforge.registries.DeferredBlock
import net.neoforged.neoforge.registries.DeferredRegister

object ModBlocks {
    val BLOCKS: DeferredRegister.Blocks = DeferredRegister.createBlocks(KeshinMod.MOD_ID)

    // ブロックとアイテムには登録名の ID を Properties に入れる必要がある（1.21.2 以降）
    val MIRROR_BUTTON: DeferredBlock<MirrorButtonBlock> = BLOCKS.register("mirror_button") { id ->
        MirrorButtonBlock(
            BlockBehaviour.Properties.of()
                .setId(ResourceKey.create(Registries.BLOCK, id))
                .strength(1.5f)
                .sound(SoundType.STONE),
        )
    }
}
