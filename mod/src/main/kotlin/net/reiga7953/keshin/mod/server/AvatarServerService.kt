package net.reiga7953.keshin.mod.server

import net.reiga7953.keshin.format.KeshinFormatException
import net.reiga7953.keshin.format.KeshinHash
import net.reiga7953.keshin.format.KeshinReader
import net.reiga7953.keshin.mod.KeshinConfig
import net.reiga7953.keshin.mod.KeshinMod
import net.reiga7953.keshin.mod.network.ActionKind
import net.reiga7953.keshin.mod.network.AvatarActionC2S
import net.reiga7953.keshin.mod.network.AvatarActionS2C
import net.reiga7953.keshin.mod.network.AvatarAnnounceS2C
import net.reiga7953.keshin.mod.network.AvatarChunkC2S
import net.reiga7953.keshin.mod.network.AvatarChunkS2C
import net.reiga7953.keshin.mod.network.AvatarDownloadRequestC2S
import net.reiga7953.keshin.mod.network.AvatarParamsC2S
import net.reiga7953.keshin.mod.network.AvatarParamsS2C
import net.reiga7953.keshin.mod.network.AvatarPublishC2S
import net.reiga7953.keshin.mod.network.P2pInfoS2C
import net.reiga7953.keshin.mod.network.AvatarUploadRequestS2C
import net.reiga7953.keshin.net.ByteBudget
import net.reiga7953.keshin.p2p.AvatarManifest
import net.reiga7953.keshin.p2p.ManifestException
import net.reiga7953.keshin.net.ChunkAssembler
import net.reiga7953.keshin.net.ChunkSplitter
import net.reiga7953.keshin.store.HashStore
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.storage.LevelResource
import net.neoforged.bus.api.IEventBus
import net.neoforged.neoforge.event.entity.player.PlayerEvent
import net.neoforged.neoforge.event.server.ServerStartedEvent
import net.neoforged.neoforge.event.server.ServerStoppedEvent
import net.neoforged.neoforge.event.tick.ServerTickEvent
import net.neoforged.neoforge.network.PacketDistributor
import java.util.UUID
import java.util.concurrent.Executors

/**
 * サーバー側のアバターの受け付けと仲介。
 *
 * - 本体は P2P で配るので、サーバーが受け取るのは目録だけ。サーバー設定で中継が有効なときだけ本体も受け取る
 * - 中継する本体は別スレッドで KeshinReader.read を通してから保存する（壊れたデータや上限超えはここで止める）
 * - 中継しないときは本体の中身を見ないので、規約の申告と上限は入ったときに AvatarRulesS2C で知らせ、
 *   受け取ったクライアントが守る
 * - 保管庫はワールドフォルダの `keshin/avatars/<hash>.keshin`（中継用の本体）
 * - 知らせるのは「見えている人」だけ。中継で送る量は 1 tick ・1 人あたりの上限つき
 * - ギミックのパラメーター・表情・目の高さは最新の値を覚えておき、あとから見えるようになった人にも送る。エモートは一度きり
 * - 揺れものを掴む操作は [SpringGrabService] が仲介する（ポーズはここと同じく、あとから見えるようになった人にも送る）
 */
object AvatarServerService {

    private class Outgoing(val hash: String, val bytes: ByteArray) {
        var next = 0
        val total = ChunkSplitter.chunkCount(bytes.size)
    }

    /** 公開されたアバター。[avatarId] は目録の SHA-256 */
    private class Published(val avatarId: String, val manifest: AvatarManifest, val manifestBytes: ByteArray) {
        /** 本体の中継の準備ができたか（設定で中継が有効なときだけ） */
        var relayReady = false
        val fileHash: String get() = manifest.fileHashHex

        fun announce(player: UUID) = AvatarAnnounceS2C(player, avatarId, manifestBytes, relayReady && KeshinConfig.RELAY_FULL.get())
    }

    var server: MinecraftServer? = null
        private set
    private var store: HashStore? = null
    private val validator = Executors.newSingleThreadExecutor { r -> Thread(r, "keshin-avatar-validator").apply { isDaemon = true } }

    /** プレイヤー → 今知らせているアバター */
    private val selected = HashMap<UUID, Published>()

    private val uploads = HashMap<UUID, ChunkAssembler>()
    private val outgoing = HashMap<UUID, ArrayDeque<Outgoing>>()
    private val budgets = HashMap<UUID, ByteBudget>()

    /** プレイヤー → 同期パラメーターの最新値（番号 → 値） */
    private val params = HashMap<UUID, HashMap<Int, Float>>()

    /** プレイヤー → 今の表情（種類, 値） */
    private val expressions = HashMap<UUID, Pair<Int, Int>>()

    /** プレイヤー → アバターごとの設定（ActionKind.EYE_HEIGHT・ActionKind.SHADER の種類 → 値） */
    private val avatarSettings = HashMap<UUID, HashMap<Int, Int>>()

    /** プレイヤー → 最後にスタンプを配った時刻（System.currentTimeMillis） */
    private val lastStamp = HashMap<UUID, Long>()

    /** そのプレイヤーが今知らせているアバターの識別子 */
    fun avatarOf(player: UUID): String? = selected[player]?.avatarId

    fun registerEvents(bus: IEventBus) {
        bus.addListener(ServerStartedEvent::class.java) { e ->
            server = e.server
            val dir = e.server.getWorldPath(LevelResource.ROOT).resolve("keshin").resolve("avatars")
            store = HashStore(dir, KeshinConfig.STORE_MIB.get() * 1024L * 1024L)
            StunResponder.start(KeshinConfig.UDP_PORT.get())
        }
        bus.addListener(ServerStoppedEvent::class.java) { _ ->
            StunResponder.stop()
            server = null; store = null
            selected.clear(); uploads.clear(); outgoing.clear(); budgets.clear(); params.clear(); expressions.clear(); avatarSettings.clear()
            PeerRelay.clear()
            SpringGrabService.clear()
        }
        bus.addListener(PlayerEvent.PlayerLoggedInEvent::class.java) { e ->
            val player = e.entity as? ServerPlayer ?: return@addListener
            send(player, P2pInfoS2C(StunResponder.port))
            send(player, KeshinConfig.rules())
        }
        bus.addListener(PlayerEvent.PlayerLoggedOutEvent::class.java) { e ->
            val id = e.entity.uuid
            selected.remove(id); uploads.remove(id); outgoing.remove(id); budgets.remove(id)
            params.remove(id); expressions.remove(id); avatarSettings.remove(id); lastStamp.remove(id)
            PeerRelay.forget(id)
            SpringGrabService.forgetGrabber(id)
            SpringGrabService.forgetOwner(id)
        }
        // 誰かが見えるようになったら、その人のアバターを教える
        bus.addListener(PlayerEvent.StartTracking::class.java) { e ->
            val target = e.target as? ServerPlayer ?: return@addListener
            val viewer = e.entity as? ServerPlayer ?: return@addListener
            val pub = selected[target.uuid] ?: return@addListener
            send(viewer, pub.announce(target.uuid))
            params[target.uuid]?.takeIf { it.isNotEmpty() }?.let { m ->
                val keys = m.keys.toIntArray()
                send(viewer, AvatarParamsS2C(target.uuid, pub.avatarId, keys, FloatArray(keys.size) { m.getValue(keys[it]) }))
            }
            expressions[target.uuid]?.let { (kind, value) -> send(viewer, AvatarActionS2C(target.uuid, kind, value)) }
            avatarSettings[target.uuid]?.forEach { (kind, value) -> send(viewer, AvatarActionS2C(target.uuid, kind, value)) }
            SpringGrabService.sendPoses(viewer, target.uuid, pub.avatarId)
        }
        bus.addListener(ServerTickEvent.Post::class.java) { _ -> pumpDownloads() }
    }

    /** そのプレイヤーが Keshin の通信路を持っているときだけ送る（hasChannel は 26.2 では NeoForge の ICommonPacketListener にある） */
    fun send(player: ServerPlayer, payload: CustomPacketPayload) {
        if (player.connection.hasChannel(payload.type())) PacketDistributor.sendToPlayer(player, payload)
    }

    private fun sendToTracking(player: ServerPlayer, payload: CustomPacketPayload, andSelf: Boolean) {
        if (andSelf) PacketDistributor.sendToPlayersTrackingEntityAndSelf(player, payload)
        else PacketDistributor.sendToPlayersTrackingEntity(player, payload)
    }

    // ------------------------------------------------------------------ 受信

    fun onPublish(player: ServerPlayer, p: AvatarPublishC2S) {
        val store = store ?: return
        if (p.manifest.isEmpty()) {
            selected.remove(player.uuid); uploads.remove(player.uuid)
            params.remove(player.uuid); expressions.remove(player.uuid); avatarSettings.remove(player.uuid)
            SpringGrabService.forgetOwner(player.uuid)
            sendToTracking(player, AvatarAnnounceS2C.none(player.uuid), andSelf = true)
            return
        }
        if (!KeshinConfig.ALLOW_UPLOADS.get()) return
        val manifest = try {
            AvatarManifest.decode(p.manifest, KeshinConfig.limits().maxFileBytes.toLong())
        } catch (e: ManifestException) {
            KeshinMod.LOGGER.info("{} の目録を受け付けません: {}", player.name.string, e.message)
            return
        }
        setAvatar(player, Published(manifest.id, manifest, p.manifest), store)
    }

    fun onUploadChunk(player: ServerPlayer, p: AvatarChunkC2S) {
        val asm = uploads[player.uuid] ?: return
        if (asm.expectedHash != p.hash || asm.totalBytes != p.totalBytes) return
        when (val r = asm.accept(p.index, p.total, p.data)) {
            is ChunkAssembler.Result.Progress -> Unit
            is ChunkAssembler.Result.Rejected -> {
                uploads.remove(player.uuid)
                KeshinMod.LOGGER.warn("{} のアップロードを破棄しました: {}", player.name.string, r.reason)
            }
            is ChunkAssembler.Result.Complete -> {
                uploads.remove(player.uuid)
                validateAndStore(player.uuid, p.hash, r.bytes)
            }
        }
    }

    fun onDownloadRequest(player: ServerPlayer, p: AvatarDownloadRequestC2S) {
        if (!KeshinHash.isValid(p.hash)) return
        // 中継が有効で、今誰かが使っているものだけ配る（保管庫の中身を総当たりで抜かれないように）
        if (!KeshinConfig.RELAY_FULL.get()) return
        val allowed = selected.values.any { it.relayReady && it.fileHash == p.hash }
        if (!allowed) return
        val bytes = store?.read(p.hash) ?: return
        val queue = outgoing.getOrPut(player.uuid) { ArrayDeque() }
        if (queue.none { it.hash == p.hash }) queue.addLast(Outgoing(p.hash, bytes))
    }

    /** ギミックのパラメーター。今のアバター宛てのものだけ受け取り、見えている人へ配る */
    fun onParams(player: ServerPlayer, p: AvatarParamsC2S) {
        if (selected[player.uuid]?.avatarId != p.hash || p.indices.isEmpty()) return
        val m = params.getOrPut(player.uuid) { HashMap() }
        val okIdx = ArrayList<Int>(); val okVal = ArrayList<Float>()
        for (i in p.indices.indices) {
            val idx = p.indices[i]; val v = p.values[i]
            if (idx !in 0 until 256 || !v.isFinite()) continue
            m[idx] = v.coerceIn(-1f, 255f)
            okIdx += idx; okVal += m.getValue(idx)
        }
        if (okIdx.isEmpty()) return
        sendToTracking(player, AvatarParamsS2C(player.uuid, p.hash, okIdx.toIntArray(), okVal.toFloatArray()), andSelf = false)
    }

    /** エモート・表情・目の高さ・描き方。表情・目の高さ・描き方は覚えておき、あとから見えるようになった人にも送る */
    fun onAction(player: ServerPlayer, p: AvatarActionC2S) {
        when (p.kind) {
            ActionKind.EMOTE -> if (p.value !in 0..64) return
            ActionKind.EXPRESSION -> if (p.value !in -1..63) return else expressions[player.uuid] = p.kind to p.value
            ActionKind.GESTURE -> if (p.value !in 0..7) return else expressions[player.uuid] = p.kind to p.value
            ActionKind.EYE_HEIGHT, ActionKind.SHADER -> {
                val range = if (p.kind == ActionKind.EYE_HEIGHT) ActionKind.EYE_HEIGHT_RANGE else ActionKind.SHADER_MOD..ActionKind.SHADER_CONVERTED
                if (p.value !in range || selected[player.uuid] == null) return
                avatarSettings.getOrPut(player.uuid) { HashMap() }[p.kind] = p.value
            }
            ActionKind.STAMP -> {
                if (p.value !in 0 until ActionKind.STAMP_COUNT) return
                val now = System.currentTimeMillis()
                val last = lastStamp[player.uuid]
                if (last != null && now - last < ActionKind.STAMP_INTERVAL_MS) return
                lastStamp[player.uuid] = now
            }
            else -> return
        }
        sendToTracking(player, AvatarActionS2C(player.uuid, p.kind, p.value), andSelf = false)
    }

    // ------------------------------------------------------------------ 内部

    /** 中継する本体を検査して保存する（中継が有効なときだけ届く） */
    private fun validateAndStore(playerId: UUID, hash: String, bytes: ByteArray) {
        val pub = selected[playerId] ?: return
        if (hash != pub.fileHash) return
        val limits = KeshinConfig.limits()
        val requireLicense = KeshinConfig.REQUIRE_LICENSE_CONFIRMED.get()
        validator.execute {
            val error = try {
                val avatar = KeshinReader.read(bytes, limits)
                when {
                    requireLicense && !avatar.meta.licenseConfirmed -> "利用規約の確認が申告されていません"
                    !pub.manifest.verifyFile(bytes) -> "目録と中身が合いません"
                    else -> null
                }
            } catch (e: KeshinFormatException) {
                e.message
            }
            server?.execute {
                val player = server?.playerList?.getPlayer(playerId) ?: return@execute
                if (error != null) {
                    KeshinMod.LOGGER.warn("{} のアバターを中継しません: {}", player.name.string, error)
                    return@execute
                }
                store?.write(bytes)
                if (selected[playerId] === pub) {
                    pub.relayReady = true
                    sendToTracking(player, pub.announce(player.uuid), andSelf = true)
                }
            }
        }
    }

    private fun setAvatar(player: ServerPlayer, pub: Published, store: HashStore) {
        if (selected[player.uuid]?.avatarId != pub.avatarId) {
            params.remove(player.uuid); expressions.remove(player.uuid); avatarSettings.remove(player.uuid)
            SpringGrabService.forgetOwner(player.uuid)
        }
        selected[player.uuid] = pub
        uploads.remove(player.uuid)
        if (KeshinConfig.RELAY_FULL.get()) {
            if (store.contains(pub.fileHash)) pub.relayReady = true
            else {
                uploads[player.uuid] = ChunkAssembler(pub.fileHash, pub.manifest.fileSize.toInt(), maxBytes = KeshinConfig.limits().maxFileBytes)
                send(player, AvatarUploadRequestS2C(pub.fileHash))
            }
        }
        sendToTracking(player, pub.announce(player.uuid), andSelf = true)
    }

    private fun pumpDownloads() {
        val server = server ?: return
        val perTick = KeshinConfig.SEND_KIB_PER_TICK.get() * 1024
        val it = outgoing.entries.iterator()
        while (it.hasNext()) {
            val (id, queue) = it.next()
            val player = server.playerList.getPlayer(id)
            if (player == null || queue.isEmpty()) {
                it.remove(); continue
            }
            val budget = budgets.getOrPut(id) { ByteBudget(perTick) }.also { b -> b.refill() }
            while (queue.isNotEmpty()) {
                val o = queue.first()
                val chunk = ChunkSplitter.chunk(o.bytes, o.next)
                if (!budget.tryConsume(chunk.size)) break
                PacketDistributor.sendToPlayer(player, AvatarChunkS2C(o.hash, o.bytes.size, o.next, o.total, chunk))
                o.next++
                if (o.next >= o.total) queue.removeFirst()
            }
        }
    }
}
