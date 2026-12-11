package net.reiga7953.keshin.mod.registry

import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.MobCategory
import net.neoforged.neoforge.registries.DeferredHolder
import net.neoforged.neoforge.registries.DeferredRegister
import net.reiga7953.keshin.mod.KeshinMod
import net.reiga7953.keshin.mod.entity.WallMirrorEntity

object ModEntities {
    val ENTITIES: DeferredRegister.Entities = DeferredRegister.createEntities(KeshinMod.MOD_ID)

    /** 絵画や額縁と同じ設定（動かないので位置の更新は送らない） */
    val WALL_MIRROR: DeferredHolder<EntityType<*>, EntityType<WallMirrorEntity>> =
        ENTITIES.registerEntityType("wall_mirror", ::WallMirrorEntity, MobCategory.MISC) { b ->
            b.noLootTable().sized(0.5f, 0.5f).eyeHeight(0f).clientTrackingRange(10).updateInterval(Int.MAX_VALUE)
        }
}
