package net.reiga7953.keshin.mod.client

import net.reiga7953.keshin.mod.network.AvatarActionS2C
import net.reiga7953.keshin.mod.network.AvatarAnnounceS2C
import net.reiga7953.keshin.mod.network.AvatarChunkS2C
import net.reiga7953.keshin.mod.network.AvatarParamsS2C
import net.reiga7953.keshin.mod.network.AvatarRulesS2C
import net.reiga7953.keshin.mod.network.AvatarUploadRequestS2C
import net.reiga7953.keshin.mod.network.ItemGrabRulesS2C
import net.reiga7953.keshin.mod.network.ItemGrabS2C
import net.reiga7953.keshin.mod.network.P2pInfoS2C
import net.reiga7953.keshin.mod.network.PeerAnswerS2C
import net.reiga7953.keshin.mod.network.PeerOfferS2C
import net.reiga7953.keshin.mod.network.PenPointsS2C
import net.reiga7953.keshin.mod.network.PenRemoveS2C
import net.reiga7953.keshin.mod.network.PenRulesS2C
import net.reiga7953.keshin.mod.network.SpringGrabS2C
import net.reiga7953.keshin.mod.network.StickerAddS2C
import net.reiga7953.keshin.mod.network.StickerDataS2C
import net.reiga7953.keshin.mod.network.StickerNeedS2C
import net.reiga7953.keshin.mod.network.StickerReadyS2C
import net.reiga7953.keshin.mod.network.StickerRemoveS2C
import net.reiga7953.keshin.mod.network.StickerRulesS2C
import net.minecraft.client.Minecraft
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.neoforged.neoforge.client.network.ClientPacketDistributor
import net.neoforged.neoforge.client.network.event.RegisterClientPayloadHandlersEvent

object ClientNetwork {
    fun register(event: RegisterClientPayloadHandlersEvent) {
        event.register(AvatarUploadRequestS2C.TYPE) { p, _ -> ClientAvatarManager.onUploadRequest(p) }
        event.register(AvatarAnnounceS2C.TYPE) { p, _ -> ClientAvatarManager.onAnnounce(p) }
        event.register(AvatarChunkS2C.TYPE) { p, _ -> ClientAvatarManager.onChunk(p) }
        event.register(AvatarParamsS2C.TYPE) { p, _ -> ClientAvatarManager.onParams(p) }
        event.register(AvatarActionS2C.TYPE) { p, _ -> ClientAvatarManager.onAction(p) }
        event.register(P2pInfoS2C.TYPE) { p, _ -> ClientAvatarManager.onP2pInfo(p) }
        event.register(AvatarRulesS2C.TYPE) { p, _ -> ClientAvatarManager.onRules(p) }
        event.register(PeerOfferS2C.TYPE) { p, _ -> ClientP2p.onOffer(p.from, p.offer) }
        event.register(PeerAnswerS2C.TYPE) { p, _ -> ClientP2p.onAnswer(p.from, p.accept, p.offer) }
        event.register(SpringGrabS2C.TYPE) { p, _ -> SpringGrabs.onGrab(p) }
        event.register(StickerRulesS2C.TYPE) { p, _ -> Stickers.onRules(p) }
        event.register(StickerNeedS2C.TYPE) { p, _ -> Stickers.onNeed(p) }
        event.register(StickerReadyS2C.TYPE) { p, _ -> Stickers.onReady(p) }
        event.register(StickerAddS2C.TYPE) { p, _ -> Stickers.onAdd(p) }
        event.register(StickerRemoveS2C.TYPE) { p, _ -> Stickers.onRemove(p) }
        event.register(StickerDataS2C.TYPE) { p, _ -> Stickers.onData(p) }
        event.register(PenRulesS2C.TYPE) { p, _ -> Pens.onRules(p) }
        event.register(PenPointsS2C.TYPE) { p, _ -> Pens.onPoints(p) }
        event.register(PenRemoveS2C.TYPE) { p, _ -> Pens.onRemove(p) }
        event.register(ItemGrabRulesS2C.TYPE) { p, _ -> ItemGrabs.onRules(p) }
        event.register(ItemGrabS2C.TYPE) { p, _ -> ItemGrabs.onResult(p) }
    }

    /** サーバーに Keshin が入っているときだけ送る（入っていないサーバーに送ると切断される）。 */
    fun sendToServer(payload: CustomPacketPayload): Boolean {
        val connection = Minecraft.getInstance().connection ?: return false
        if (!connection.hasChannel(payload.type())) return false
        ClientPacketDistributor.sendToServer(payload)
        return true
    }
}
