package net.reiga7953.keshin.mod.client

import com.mojang.blaze3d.platform.InputConstants
import net.reiga7953.keshin.mod.KeshinMod
import net.reiga7953.keshin.mod.client.camera.PhotoCamera
import net.reiga7953.keshin.mod.client.camera.PhotoCameraOverlay
import net.reiga7953.keshin.mod.client.gui.AvatarScreen
import net.reiga7953.keshin.mod.client.mirror.FaceMirror
import net.reiga7953.keshin.mod.client.mirror.WallMirrors
import net.reiga7953.keshin.mod.client.mirror.PersonalMirror
import net.reiga7953.keshin.mod.client.particle.AvatarParticles
import net.reiga7953.keshin.mod.client.render.AvatarRenderHook
import net.reiga7953.keshin.mod.client.render.AvatarRenderTypes
import net.reiga7953.keshin.mod.client.render.MirrorRenderTypes
import net.reiga7953.keshin.mod.client.render.ParticleRenderTypes
import net.reiga7953.keshin.mod.client.render.WallMirrorRenderer
import net.reiga7953.keshin.mod.client.sound.AvatarSounds
import net.reiga7953.keshin.mod.registry.ModEntities
import net.minecraft.client.KeyMapping
import net.minecraft.client.renderer.entity.EntityRendererProvider
import net.neoforged.api.distmarker.Dist
import net.neoforged.bus.api.IEventBus
import net.neoforged.fml.ModContainer
import net.neoforged.fml.common.Mod
import net.neoforged.fml.config.ModConfig
import net.neoforged.neoforge.client.gui.ConfigurationScreen
import net.neoforged.neoforge.client.gui.IConfigScreenFactory
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent
import net.neoforged.neoforge.client.event.ClientTickEvent
import net.neoforged.neoforge.client.event.EntityRenderersEvent
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent
import net.neoforged.neoforge.client.event.RegisterRenderPipelinesEvent
import net.neoforged.neoforge.client.event.RenderFrameEvent
import net.neoforged.neoforge.client.event.SubmitCustomGeometryEvent
import net.neoforged.neoforge.client.network.event.RegisterClientPayloadHandlersEvent
import net.neoforged.neoforge.common.NeoForge
import org.lwjgl.glfw.GLFW

/** クライアントだけの入口。専用サーバーでは読み込まれない。 */
@Mod(value = KeshinMod.MOD_ID, dist = [Dist.CLIENT])
class KeshinModClient(modBus: IEventBus, container: ModContainer) {

    init {
        // P2P とホワイトリストの設定。Mod 一覧の「設定」から変えられるようにする（NeoForge の ConfigurationScreen）
        container.registerConfig(ModConfig.Type.CLIENT, KeshinClientConfig.SPEC)
        container.registerExtensionPoint(IConfigScreenFactory::class.java, IConfigScreenFactory { c, parent -> ConfigurationScreen(c, parent) })

        modBus.addListener(RegisterKeyMappingsEvent::class.java) { e ->
            e.registerCategory(KeshinKeys.CATEGORY)
            e.register(KeshinKeys.ACTION_MENU)
            e.register(KeshinKeys.AVATAR_SCREEN)
            e.register(KeshinKeys.GRAB)
        }
        modBus.addListener(RegisterClientPayloadHandlersEvent::class.java, ClientNetwork::register)
        modBus.addListener(RegisterGuiLayersEvent::class.java) { e ->
            // 後から登録したものが上に描かれるので、メニューを最後にする
            e.registerAboveAll(KeshinMod.id("face_mirror")) { graphics, _ -> FaceMirror.renderHud(graphics) }
            e.registerAboveAll(KeshinMod.id("grab_crosshair")) { graphics, _ -> SpringGrabs.renderCrosshair(graphics) }
            e.registerAboveAll(KeshinMod.id("grab_label")) { graphics, _ -> SpringGrabs.renderLabel(graphics) }
            e.registerAboveAll(KeshinMod.id("item_grab_label")) { graphics, _ -> ItemGrabs.renderLabel(graphics) }
            e.registerAboveAll(KeshinMod.id("personal_mirror_label")) { graphics, _ -> PersonalMirror.renderLabel(graphics) }
            e.registerAboveAll(KeshinMod.id("action_menu")) { graphics, delta -> ActionMenuOverlay.render(graphics, delta) }
            e.registerAboveAll(PhotoCamera.LAYER) { graphics, _ -> PhotoCameraOverlay.render(graphics) }
        }
        modBus.addListener(EntityRenderersEvent.RegisterRenderers::class.java) { e ->
            e.registerEntityRenderer(ModEntities.WALL_MIRROR.get(), EntityRendererProvider { context -> WallMirrorRenderer(context) })
        }
        modBus.addListener(RegisterRenderPipelinesEvent::class.java) { e ->
            AvatarRenderTypes.register(e)
            MirrorRenderTypes.register(e)
            ParticleRenderTypes.register(e)
        }

        val bus = NeoForge.EVENT_BUS
        // 描画状態を作り終え、描き始める前。フェイスミラーと、空と地形を映さない鏡（LQ）は、ここで今のフレームのカメラで描く。
        // フレームの初めの片付け（姿勢の計算の番号を進めるなど）と空と地形も映る鏡（HQ）は、その前の GameRenderer.extract の初めで行う（MirrorPass）
        bus.addListener(RenderFrameEvent.Pre::class.java) { e ->
            val partialTick = e.partialTick.getGameTimeDeltaPartialTick(false)
            PhotoCamera.frame(partialTick)
            FaceMirror.render(partialTick)
            WallMirrors.render(partialTick)
            HandContacts.poseSelf(partialTick)
            Pens.frame(partialTick)
        }
        // 世界の描画で、プレイヤー（アバター）を出したあと。掴んでいる揺れもの・アイテムを囲む箱と、手からの光線をここで Gizmo にする
        bus.addListener(SubmitCustomGeometryEvent::class.java) { e ->
            SpringGrabs.submitHeld()
            ItemGrabs.submitHeld()
            PersonalMirror.submit(e)
            AvatarParticles.submit(e)
            Stamps.submit(e)
            Stickers.submit(e)
            Pens.submit(e)
        }
        bus.addListener(ClientTickEvent.Post::class.java) { _ ->
            ActionMenuController.tick()
            AvatarScreen.openOnKey()
            ClientAvatarManager.tick()
            AvatarSounds.tick()
            SpringGrabs.tick()
            ItemGrabs.tick()
            TestNpc.tick()
            PhotoCamera.tick()
            Stickers.tick()
            Pens.tick()
        }
        bus.addListener(ClientPlayerNetworkEvent.LoggingIn::class.java) { _ -> ClientAvatarManager.onJoin() }
        bus.addListener(ClientPlayerNetworkEvent.LoggingOut::class.java) { _ ->
            ClientAvatarManager.onLeave()
            AvatarSounds.clear()
            Stickers.clear()
            Pens.clear()
            ItemGrabs.clear()
        }
        ActionMenuController.registerInputEvents(bus)
        SpringGrabs.registerInputEvents(bus)
        ItemGrabs.registerInputEvents(bus)
        AvatarRenderHook.register(bus)
        PhotoCamera.registerEvents(bus)
        PersonalMirror.registerEvents(bus)
    }
}

object KeshinKeys {
    val CATEGORY = KeyMapping.Category(KeshinMod.id("main"))

    /** 押すたびに ActionMenu を開閉する */
    val ACTION_MENU = KeyMapping("key.keshin.action_menu", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_R, CATEGORY)

    /** アバター選択画面を開く（開いているときは閉じる） */
    val AVATAR_SCREEN = KeyMapping("key.keshin.avatar_screen", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_K, CATEGORY)

    /** 押している間、画面の真ん中の揺れもの（[SpringGrabs]）か落ちているアイテム（[ItemGrabs]）を掴む */
    val GRAB = KeyMapping("key.keshin.grab", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_G, CATEGORY)
}
