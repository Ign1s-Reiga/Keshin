package net.reiga7953.keshin.mod.server

import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.ResourceKey
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.Level
import net.minecraft.world.phys.Vec3
import net.neoforged.bus.api.IEventBus
import net.neoforged.neoforge.event.entity.player.PlayerEvent
import net.neoforged.neoforge.event.server.ServerStartedEvent
import net.neoforged.neoforge.event.server.ServerStoppedEvent
import net.neoforged.neoforge.event.tick.ServerTickEvent
import net.neoforged.neoforge.network.PacketDistributor
import net.reiga7953.keshin.format.KeshinHash
import net.reiga7953.keshin.mod.KeshinConfig
import net.reiga7953.keshin.mod.KeshinMod
import net.reiga7953.keshin.mod.network.MAX_STICKERS_PER_PACKET
import net.reiga7953.keshin.mod.network.StickerAddS2C
import net.reiga7953.keshin.mod.network.StickerClearC2S
import net.reiga7953.keshin.mod.network.StickerDataS2C
import net.reiga7953.keshin.mod.network.StickerEntry
import net.reiga7953.keshin.mod.network.StickerFetchC2S
import net.reiga7953.keshin.mod.network.StickerNeedS2C
import net.reiga7953.keshin.mod.network.StickerPlaceC2S
import net.reiga7953.keshin.mod.network.StickerPlacement
import net.reiga7953.keshin.mod.network.StickerReadyS2C
import net.reiga7953.keshin.mod.network.StickerRemoveS2C
import net.reiga7953.keshin.mod.network.StickerRulesS2C
import net.reiga7953.keshin.mod.network.StickerUploadC2S
import net.reiga7953.keshin.net.ByteBudget
import net.reiga7953.keshin.net.ChunkAssembler
import net.reiga7953.keshin.net.ChunkSplitter
import net.reiga7953.keshin.sticker.AvifEnc
import net.reiga7953.keshin.sticker.StickerException
import net.reiga7953.keshin.sticker.StickerLimits
import net.reiga7953.keshin.sticker.StickerSource
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.math.sqrt

/**
 * サーバー側のステッカー（設計書「ステッカー」）。元のファイルを受け取って AVIF に変え、同じディメンションの人へ配る。
 *
 * - 変換は 1 本の別スレッドで行う（[AvifencTool] で avifenc を用意し、core の StickerSource でコマにして AvifEnc で AVIF にする）
 * - 同じ元のファイル（SHA-256 が同じ）は 1 度だけ変える。変えられなかったファイルは覚えておき、もう変えない（avifenc が使えなかったときは除く）
 * - ステッカーは置いた人がいる間だけ残す（抜けるか「すべて消す」で消える。保存しない）。1 人 [KeshinConfig.STICKERS_PER_PLAYER] 枚まで
 *   （超えたら一番古いものを消す）、1 つのディメンションで [MAX_PER_DIMENSION] 枚まで
 * - 置く場所は置いた人の目から [REACH] 以内でないと断る。向きは整えてから配る
 * - 絵（AVIF）は使っているステッカーがある間は持ち、それ以外は合わせて [BLOB_CACHE_BYTES] まで新しいものから残す
 */
object StickerService {
    private const val MAX_PER_DIMENSION = 200
    private const val REACH = 16.0
    private const val PLACE_INTERVAL_MS = 300L
    private const val BLOB_CACHE_BYTES = 64L * 1024 * 1024

    private class Converted(val avif: String, val width: Int, val height: Int)

    private class Pending(val source: String, val placement: StickerPlacement, val dimension: ResourceKey<Level>)

    private class Outgoing(val hash: String, val bytes: ByteArray) {
        var next = 0
        val total = ChunkSplitter.chunkCount(bytes.size)
    }

    private class Encoded(val avif: ByteArray, val width: Int, val height: Int)

    private var server: MinecraftServer? = null
    private var nextId = 1

    /** 置かれているステッカー（置いた順） */
    private val stickers = LinkedHashMap<Int, StickerEntry>()

    /** 元のファイルのハッシュ → 変えた絵 */
    private val converted = HashMap<String, Converted>()

    /** 変えられなかった元のファイル → 理由 */
    private val refused = HashMap<String, String>()

    /** 絵の AVIF（ハッシュ → 中身）。使った順 */
    private val blobs = LinkedHashMap<String, ByteArray>(16, 0.75f, true)
    private var blobBytes = 0L

    private val uploads = HashMap<UUID, ChunkAssembler>()
    private val pending = HashMap<UUID, Pending>()
    private val converting = HashSet<String>()
    private val outgoing = HashMap<UUID, ArrayDeque<Outgoing>>()
    private val budgets = HashMap<UUID, ByteBudget>()
    private val lastPlace = HashMap<UUID, Long>()
    private val converter = Executors.newSingleThreadExecutor { r -> Thread(r, "keshin-sticker-converter").apply { isDaemon = true } }

    private fun enabled(): Boolean = KeshinConfig.STICKERS_ENABLED.get() && AvifencTool.supported()

    private fun uploadLimit(): Int = KeshinConfig.STICKER_UPLOAD_KIB.get() * 1024

    fun registerEvents(bus: IEventBus) {
        bus.addListener(ServerStartedEvent::class.java) { e -> server = e.server }
        bus.addListener(ServerStoppedEvent::class.java) { _ ->
            server = null
            stickers.clear(); converted.clear(); refused.clear(); blobs.clear(); blobBytes = 0
            uploads.clear(); pending.clear(); converting.clear(); outgoing.clear(); budgets.clear(); lastPlace.clear()
        }
        bus.addListener(PlayerEvent.PlayerLoggedInEvent::class.java) { e ->
            val player = e.entity as? ServerPlayer ?: return@addListener
            send(player, StickerRulesS2C(enabled(), uploadLimit()))
            sendAll(player)
        }
        bus.addListener(PlayerEvent.PlayerLoggedOutEvent::class.java) { e ->
            val id = e.entity.uuid
            removeWhere { it.owner == id }
            uploads.remove(id); pending.remove(id); outgoing.remove(id); budgets.remove(id); lastPlace.remove(id)
        }
        bus.addListener(PlayerEvent.PlayerChangedDimensionEvent::class.java) { e -> (e.entity as? ServerPlayer)?.let { sendAll(it) } }
        bus.addListener(PlayerEvent.PlayerRespawnEvent::class.java) { e -> (e.entity as? ServerPlayer)?.let { sendAll(it) } }
        bus.addListener(ServerTickEvent.Post::class.java) { _ -> pump() }
    }

    private fun send(player: ServerPlayer, payload: CustomPacketPayload) {
        if (player.connection.hasChannel(payload.type())) PacketDistributor.sendToPlayer(player, payload)
    }

    private fun broadcast(dimension: ResourceKey<Level>, payload: CustomPacketPayload) {
        val level = server?.getLevel(dimension) ?: return
        for (p in level.players()) send(p, payload)
    }

    private fun dimensionName(key: ResourceKey<Level>): String = key.identifier().toString()

    /** そのプレイヤーのいるディメンションのステッカーを、すべて送る */
    private fun sendAll(player: ServerPlayer) {
        val name = dimensionName(player.level().dimension())
        stickers.values.filter { it.dimension == name }.chunked(MAX_STICKERS_PER_PACKET).forEach { send(player, StickerAddS2C(it)) }
    }

    // ------------------------------------------------------------------ 受信

    fun onPlace(player: ServerPlayer, p: StickerPlaceC2S) {
        if (!KeshinHash.isValid(p.source)) return
        if (!enabled()) return refuse(player, p.source, "disabled")
        val now = System.currentTimeMillis()
        val last = lastPlace[player.uuid]
        if (last != null && now - last < PLACE_INTERVAL_MS) return
        lastPlace[player.uuid] = now
        val placement = sanitize(player, p.placement) ?: return refuse(player, p.source, "far")
        refused[p.source]?.let { return refuse(player, p.source, it) }
        val dimension = player.level().dimension()
        val c = converted[p.source]
        if (c != null && blobs.containsKey(c.avif)) {
            if (place(player, c, placement, dimension)) send(player, StickerReadyS2C(p.source, c.avif, ""))
            return
        }
        pending[player.uuid] = Pending(p.source, placement, dimension)
        // 変えている途中なら、終わったときに置く
        if (p.source in converting) return
        uploads.remove(player.uuid)
        send(player, StickerNeedS2C(p.source))
    }

    fun onUpload(player: ServerPlayer, p: StickerUploadC2S) {
        val want = pending[player.uuid]
        if (want == null || want.source != p.source) return
        var asm = uploads[player.uuid]
        if (asm == null || asm.expectedHash != p.source) {
            asm = try {
                ChunkAssembler(p.source, p.totalBytes, maxBytes = uploadLimit())
            } catch (e: IllegalArgumentException) {
                pending.remove(player.uuid)
                return refuse(player, p.source, "too_large")
            }
            uploads[player.uuid] = asm
        }
        when (val r = asm.accept(p.index, p.total, p.data)) {
            is ChunkAssembler.Result.Progress -> Unit
            is ChunkAssembler.Result.Rejected -> {
                uploads.remove(player.uuid)
                pending.remove(player.uuid)
                KeshinMod.LOGGER.warn("{} のステッカーの送信を捨てました: {}", player.name.string, r.reason)
                refuse(player, p.source, "failed")
            }
            is ChunkAssembler.Result.Complete -> {
                uploads.remove(player.uuid)
                convert(p.source, r.bytes)
            }
        }
    }

    fun onClear(player: ServerPlayer, @Suppress("UNUSED_PARAMETER") p: StickerClearC2S) {
        removeWhere { it.owner == player.uuid }
        pending.remove(player.uuid)
    }

    fun onFetch(player: ServerPlayer, p: StickerFetchC2S) {
        if (!KeshinHash.isValid(p.avif)) return
        // 今置かれているステッカーの絵だけ配る
        if (stickers.values.none { it.avif == p.avif }) return
        val bytes = blobs[p.avif] ?: return
        val queue = outgoing.getOrPut(player.uuid) { ArrayDeque() }
        if (queue.none { it.hash == p.avif }) queue.addLast(Outgoing(p.avif, bytes))
    }

    // ------------------------------------------------------------------ 内部

    private fun refuse(player: ServerPlayer, source: String, reason: String) = send(player, StickerReadyS2C(source, "", reason))

    /** 置き方を確かめて整える（向きを単位ベクトルにし、上の向きを表の向きと直交させる）。おかしければ null */
    private fun sanitize(player: ServerPlayer, p: StickerPlacement): StickerPlacement? {
        if (!p.x.isFinite() || !p.y.isFinite() || !p.z.isFinite()) return null
        if (Vec3(p.x, p.y, p.z).distanceToSqr(player.eyePosition) > REACH * REACH) return null
        val nl = sqrt((p.nx * p.nx + p.ny * p.ny + p.nz * p.nz).toDouble()).toFloat()
        if (!nl.isFinite() || nl < 1e-3f) return null
        val nx = p.nx / nl; val ny = p.ny / nl; val nz = p.nz / nl
        val d = p.ux * nx + p.uy * ny + p.uz * nz
        var ux = p.ux - nx * d; var uy = p.uy - ny * d; var uz = p.uz - nz * d
        val ul = sqrt((ux * ux + uy * uy + uz * uz).toDouble()).toFloat()
        if (!ul.isFinite() || ul < 1e-3f) return null
        ux /= ul; uy /= ul; uz /= ul
        return p.copy(nx = nx, ny = ny, nz = nz, ux = ux, uy = uy, uz = uz)
    }

    /** 置く。置けなかったら（ディメンションを移った・上限）false */
    private fun place(player: ServerPlayer, c: Converted, placement: StickerPlacement, dimension: ResourceKey<Level>): Boolean {
        if (player.level().dimension() != dimension) return false
        val name = dimensionName(dimension)
        val mine = stickers.values.filter { it.owner == player.uuid }
        val over = (mine.size - KeshinConfig.STICKERS_PER_PLAYER.get() + 1).coerceAtLeast(0)
        val dropped = mine.take(over)
        if (stickers.values.count { it.dimension == name } - dropped.count { it.dimension == name } >= MAX_PER_DIMENSION) {
            refuse(player, "", "limit")
            return false
        }
        removeWhere { it in dropped }
        val entry = StickerEntry(nextId++, player.uuid, name, c.avif, c.width, c.height, placement)
        stickers[entry.id] = entry
        broadcast(dimension, StickerAddS2C(listOf(entry)))
        return true
    }

    private fun removeWhere(predicate: (StickerEntry) -> Boolean) {
        val removed = stickers.values.filter(predicate)
        if (removed.isEmpty()) return
        for (s in removed) stickers.remove(s.id)
        val server = server ?: return
        for ((name, group) in removed.groupBy { it.dimension }) {
            val key = server.levelKeys().firstOrNull { dimensionName(it) == name } ?: continue
            group.chunked(MAX_STICKERS_PER_PACKET).forEach { part -> broadcast(key, StickerRemoveS2C(part.map { it.id }.toIntArray())) }
        }
    }

    private fun convert(source: String, bytes: ByteArray) {
        val server = server ?: return
        if (!converting.add(source)) return
        val dir = server.serverDirectory
        val limits = StickerLimits(maxInputBytes = uploadLimit(), maxAvifBytes = KeshinConfig.STICKER_AVIF_KIB.get() * 1024)
        converter.execute {
            val result = runCatching {
                val exe = AvifencTool.locate(dir)
                val frames = StickerSource.read(bytes, limits)
                val work = dir.resolve("keshin").resolve("tmp").resolve("stickers").resolve(UUID.randomUUID().toString())
                Encoded(AvifEnc.encode(frames, exe, work, limits.maxAvifBytes), frames.width, frames.height)
            }
            server.execute { finish(source, result) }
        }
    }

    private fun finish(source: String, result: Result<Encoded>) {
        converting.remove(source)
        val server = server ?: return
        val waiting = pending.entries.filter { it.value.source == source }.map { it.key to it.value }
        waiting.forEach { pending.remove(it.first) }
        result.onSuccess { e ->
            val hash = KeshinHash.of(e.avif)
            putBlob(hash, e.avif)
            val c = Converted(hash, e.width, e.height)
            converted[source] = c
            for ((id, pend) in waiting) {
                val player = server.playerList.getPlayer(id) ?: continue
                if (place(player, c, pend.placement, pend.dimension)) send(player, StickerReadyS2C(source, hash, ""))
            }
        }.onFailure { e ->
            val reason = when (e) {
                is AvifencUnavailableException -> "unavailable"
                is StickerException -> if (e.reason.contains("too large") || e.reason.contains("too many")) "too_large" else "bad_image"
                else -> "failed"
            }
            if (reason != "unavailable" && reason != "failed") refused[source] = reason
            KeshinMod.LOGGER.warn("ステッカーを AVIF に変えられませんでした（{}）: {}", reason, e.message)
            for ((id, _) in waiting) server.playerList.getPlayer(id)?.let { refuse(it, source, reason) }
        }
    }

    private fun putBlob(hash: String, bytes: ByteArray) {
        if (blobs.put(hash, bytes) == null) blobBytes += bytes.size
        // 使っていない古い絵から捨てる
        val used = stickers.values.mapTo(HashSet()) { it.avif } + hash
        val it = blobs.entries.iterator()
        while (blobBytes > BLOB_CACHE_BYTES && it.hasNext()) {
            val (key, value) = it.next()
            if (key in used) continue
            it.remove()
            blobBytes -= value.size
            converted.entries.removeIf { c -> c.value.avif == key }
        }
    }

    private fun pump() {
        val server = server ?: return
        if (outgoing.isEmpty()) return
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
                send(player, StickerDataS2C(o.hash, o.bytes.size, o.next, o.total, chunk))
                o.next++
                if (o.next >= o.total) queue.removeFirst()
            }
        }
    }
}
