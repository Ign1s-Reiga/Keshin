package net.reiga7953.keshin.mod.client

import net.reiga7953.keshin.mod.network.AvatarActionS2C
import net.reiga7953.keshin.mod.network.AvatarAnnounceS2C
import net.reiga7953.keshin.mod.network.AvatarChunkS2C
import net.reiga7953.keshin.mod.network.AvatarParamsS2C
import net.reiga7953.keshin.mod.network.AvatarRulesS2C
import net.reiga7953.keshin.mod.network.AvatarUploadRequestS2C
import net.reiga7953.keshin.mod.network.P2pInfoS2C
import net.reiga7953.keshin.mod.network.PeerAnswerS2C
import net.reiga7953.keshin.mod.network.PeerOfferS2C
import net.reiga7953.keshin.mod.network.SpringGrabS2C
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
    }

    /** サーバーに Keshin が入っているときだけ送る（入っていないサーバーに送ると切断される）。 */
    fun sendToServer(payload: CustomPacketPayload): Boolean {
        val connection = Minecraft.getInstance().connection ?: return false
        if (!connection.hasChannel(payload.type())) return false
        ClientPacketDistributor.sendToServer(payload)
        return true
    }
}
