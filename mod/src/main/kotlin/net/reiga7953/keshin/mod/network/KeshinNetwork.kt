package net.reiga7953.keshin.mod.network

import net.reiga7953.keshin.mod.server.AvatarServerService
import net.reiga7953.keshin.mod.server.HeightService
import net.reiga7953.keshin.mod.server.ItemGrabService
import net.reiga7953.keshin.mod.server.PeerRelay
import net.reiga7953.keshin.mod.server.PenService
import net.reiga7953.keshin.mod.server.SpringGrabService
import net.reiga7953.keshin.mod.server.StickerService
import net.minecraft.server.level.ServerPlayer
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent

/**
 * パケットの登録。サーバー宛ての処理はここで、クライアント宛ての処理は
 * クライアント側の [net.reiga7953.keshin.mod.client.ClientNetwork] で登録する
 * （26.1 以降、クライアントの処理は RegisterClientPayloadHandlersEvent で別に登録する）。
 */
object KeshinNetwork {
    /** サーバーとクライアントで食い違ったら接続を断る。形式を変えたら上げる。 */
    private const val PROTOCOL = "7"

    fun register(event: RegisterPayloadHandlersEvent) {
        val r = event.registrar(PROTOCOL).optional() // 片方に Mod がなくても接続はできるように

        r.playToServer(AvatarPublishC2S.TYPE, AvatarPublishC2S.CODEC) { p, ctx -> AvatarServerService.onPublish(ctx.player() as ServerPlayer, p) }
        r.playToServer(AvatarChunkC2S.TYPE, AvatarChunkC2S.CODEC) { p, ctx -> AvatarServerService.onUploadChunk(ctx.player() as ServerPlayer, p) }
        r.playToServer(AvatarDownloadRequestC2S.TYPE, AvatarDownloadRequestC2S.CODEC) { p, ctx -> AvatarServerService.onDownloadRequest(ctx.player() as ServerPlayer, p) }
        r.playToServer(HeightRequestC2S.TYPE, HeightRequestC2S.CODEC) { p, ctx -> HeightService.apply(ctx.player() as ServerPlayer, p.meters) }
        r.playToServer(AvatarParamsC2S.TYPE, AvatarParamsC2S.CODEC) { p, ctx -> AvatarServerService.onParams(ctx.player() as ServerPlayer, p) }
        r.playToServer(AvatarActionC2S.TYPE, AvatarActionC2S.CODEC) { p, ctx -> AvatarServerService.onAction(ctx.player() as ServerPlayer, p) }
        r.playToServer(P2pStateC2S.TYPE, P2pStateC2S.CODEC) { p, ctx -> PeerRelay.onState(ctx.player() as ServerPlayer, p) }
        r.playToServer(PeerOfferC2S.TYPE, PeerOfferC2S.CODEC) { p, ctx -> PeerRelay.onOffer(ctx.player() as ServerPlayer, p) }
        r.playToServer(PeerAnswerC2S.TYPE, PeerAnswerC2S.CODEC) { p, ctx -> PeerRelay.onAnswer(ctx.player() as ServerPlayer, p) }
        r.playToServer(SpringGrabC2S.TYPE, SpringGrabC2S.CODEC) { p, ctx -> SpringGrabService.onGrab(ctx.player() as ServerPlayer, p) }
        r.playToServer(StickerPlaceC2S.TYPE, StickerPlaceC2S.CODEC) { p, ctx -> StickerService.onPlace(ctx.player() as ServerPlayer, p) }
        r.playToServer(StickerUploadC2S.TYPE, StickerUploadC2S.CODEC) { p, ctx -> StickerService.onUpload(ctx.player() as ServerPlayer, p) }
        r.playToServer(StickerClearC2S.TYPE, StickerClearC2S.CODEC) { p, ctx -> StickerService.onClear(ctx.player() as ServerPlayer, p) }
        r.playToServer(StickerFetchC2S.TYPE, StickerFetchC2S.CODEC) { p, ctx -> StickerService.onFetch(ctx.player() as ServerPlayer, p) }
        r.playToServer(PenDrawC2S.TYPE, PenDrawC2S.CODEC) { p, ctx -> PenService.onDraw(ctx.player() as ServerPlayer, p) }
        r.playToServer(PenEraseC2S.TYPE, PenEraseC2S.CODEC) { p, ctx -> PenService.onErase(ctx.player() as ServerPlayer, p) }
        r.playToServer(ItemGrabC2S.TYPE, ItemGrabC2S.CODEC) { p, ctx -> ItemGrabService.onGrab(ctx.player() as ServerPlayer, p) }

        // クライアント宛て: 型と形式だけ登録し、処理はクライアント側で RegisterClientPayloadHandlersEvent から付ける（専用サーバーにクライアントのクラスを読ませないため）
        r.playToClient(AvatarUploadRequestS2C.TYPE, AvatarUploadRequestS2C.CODEC)
        r.playToClient(AvatarAnnounceS2C.TYPE, AvatarAnnounceS2C.CODEC)
        r.playToClient(AvatarChunkS2C.TYPE, AvatarChunkS2C.CODEC)
        r.playToClient(AvatarParamsS2C.TYPE, AvatarParamsS2C.CODEC)
        r.playToClient(AvatarActionS2C.TYPE, AvatarActionS2C.CODEC)
        r.playToClient(P2pInfoS2C.TYPE, P2pInfoS2C.CODEC)
        r.playToClient(AvatarRulesS2C.TYPE, AvatarRulesS2C.CODEC)
        r.playToClient(PeerOfferS2C.TYPE, PeerOfferS2C.CODEC)
        r.playToClient(PeerAnswerS2C.TYPE, PeerAnswerS2C.CODEC)
        r.playToClient(SpringGrabS2C.TYPE, SpringGrabS2C.CODEC)
        r.playToClient(StickerRulesS2C.TYPE, StickerRulesS2C.CODEC)
        r.playToClient(StickerNeedS2C.TYPE, StickerNeedS2C.CODEC)
        r.playToClient(StickerReadyS2C.TYPE, StickerReadyS2C.CODEC)
        r.playToClient(StickerAddS2C.TYPE, StickerAddS2C.CODEC)
        r.playToClient(StickerRemoveS2C.TYPE, StickerRemoveS2C.CODEC)
        r.playToClient(StickerDataS2C.TYPE, StickerDataS2C.CODEC)
        r.playToClient(PenRulesS2C.TYPE, PenRulesS2C.CODEC)
        r.playToClient(PenPointsS2C.TYPE, PenPointsS2C.CODEC)
        r.playToClient(PenRemoveS2C.TYPE, PenRemoveS2C.CODEC)
        r.playToClient(ItemGrabRulesS2C.TYPE, ItemGrabRulesS2C.CODEC)
        r.playToClient(ItemGrabS2C.TYPE, ItemGrabS2C.CODEC)
    }
}
