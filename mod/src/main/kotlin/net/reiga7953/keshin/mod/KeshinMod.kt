package net.reiga7953.keshin.mod

import com.mojang.logging.LogUtils
import net.reiga7953.keshin.mod.network.KeshinNetwork
import net.reiga7953.keshin.mod.registry.ModBlocks
import net.reiga7953.keshin.mod.registry.ModCreativeTabs
import net.reiga7953.keshin.mod.registry.ModEntities
import net.reiga7953.keshin.mod.registry.ModItems
import net.reiga7953.keshin.mod.server.AvatarServerService
import net.reiga7953.keshin.mod.server.ItemGrabService
import net.reiga7953.keshin.mod.server.PenService
import net.reiga7953.keshin.mod.server.StickerService
import net.minecraft.resources.Identifier
import net.neoforged.bus.api.IEventBus
import net.neoforged.fml.ModContainer
import net.neoforged.fml.common.Mod
import net.neoforged.fml.config.ModConfig
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent
import org.slf4j.Logger

/**
 * 共通（クライアントとサーバーの両方）の入口。
 *
 * Kotlin for Forge は Kotlin の標準ライブラリを用意するためだけに使い、Mod 自体は javafml で読み込ませる。
 * こうするとコンストラクタ引数（IEventBus, ModContainer）を NeoForge の通常の仕組みで受け取れる。
 */
@Mod(KeshinMod.MOD_ID)
class KeshinMod(modBus: IEventBus, container: ModContainer) {

    init {
        ModBlocks.BLOCKS.register(modBus)
        ModItems.ITEMS.register(modBus)
        ModEntities.ENTITIES.register(modBus)
        ModCreativeTabs.TABS.register(modBus)
        // Kotlin のラムダはイベント型を推論できないことがあるので、型を明示して登録する
        modBus.addListener(RegisterPayloadHandlersEvent::class.java, KeshinNetwork::register)
        container.registerConfig(ModConfig.Type.SERVER, KeshinConfig.SPEC)
        AvatarServerService.registerEvents(NeoForge.EVENT_BUS)
        StickerService.registerEvents(NeoForge.EVENT_BUS)
        PenService.registerEvents(NeoForge.EVENT_BUS)
        ItemGrabService.registerEvents(NeoForge.EVENT_BUS)
        LOGGER.info("Keshin loaded")
    }

    companion object {
        const val MOD_ID = "keshin"
        val LOGGER: Logger = LogUtils.getLogger()

        fun id(path: String): Identifier = Identifier.fromNamespaceAndPath(MOD_ID, path)
    }
}
