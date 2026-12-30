package net.reiga7953.keshin.mod.server

import net.minecraft.network.chat.Component
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.ResourceKey
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.util.ARGB
import net.minecraft.world.InteractionHand
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.component.DyedItemColor
import net.minecraft.world.level.Level
import net.minecraft.world.phys.Vec3
import net.neoforged.bus.api.IEventBus
import net.neoforged.neoforge.event.entity.player.PlayerEvent
import net.neoforged.neoforge.event.server.ServerStartedEvent
import net.neoforged.neoforge.event.server.ServerStoppedEvent
import net.neoforged.neoforge.event.tick.ServerTickEvent
import net.neoforged.neoforge.network.PacketDistributor
import net.reiga7953.keshin.mod.KeshinConfig
import net.reiga7953.keshin.mod.network.MAX_PEN_REMOVALS_PER_PACKET
import net.reiga7953.keshin.mod.network.PenDrawC2S
import net.reiga7953.keshin.mod.network.PenEraseC2S
import net.reiga7953.keshin.mod.network.PenPointsS2C
import net.reiga7953.keshin.mod.network.PenRemoveS2C
import net.reiga7953.keshin.mod.network.PenRulesS2C
import net.reiga7953.keshin.mod.registry.ModItems
import net.reiga7953.keshin.pen.PenBoard
import net.reiga7953.keshin.pen.PenRules
import net.reiga7953.keshin.pen.PenStroke
import java.util.UUID

/**
 * サーバー側のペンと消しゴム（設計書「追加アイテムとレシピ」）。線は core の [PenBoard] に持ち、同じディメンションの人へ配る。
 *
 * - 線を始めるときは、そのプレイヤーがペンを持っていないと断る。色はそのペン（染めた色）、太さは体の大きさに合わせる
 * - 点は目から [PenRules.reach] 以内で、速さは 1 人 1 tick [PenRules.SERVER_POINTS_PER_TICK] 点（まとめて [PenRules.SERVER_POINTS_BURST] 点）まで
 * - 線は描いた人がいる間だけ残し、最後に点を足してから [KeshinConfig.PEN_LIFETIME_SECONDS] 秒で消す。保存しない
 */
object PenService {
    private const val EXPIRE_EVERY_TICKS = 20

    private var server: MinecraftServer? = null
    private val board = PenBoard { KeshinConfig.PEN_MAX_POINTS.get() }

    /** プレイヤーごとの、受けられる点の残り */
    private val tokens = HashMap<UUID, Int>()
    private var ticks = 0

    private fun enabled(): Boolean = KeshinConfig.PEN_ENABLED.get()

    fun registerEvents(bus: IEventBus) {
        bus.addListener(ServerStartedEvent::class.java) { e -> server = e.server }
        bus.addListener(ServerStoppedEvent::class.java) { _ ->
            server = null
            board.clear()
            tokens.clear()
        }
        bus.addListener(PlayerEvent.PlayerLoggedInEvent::class.java) { e ->
            val player = e.entity as? ServerPlayer ?: return@addListener
            send(player, PenRulesS2C(enabled()))
            sendAll(player)
        }
        bus.addListener(PlayerEvent.PlayerLoggedOutEvent::class.java) { e ->
            broadcastRemoved(board.removeOwner(e.entity.uuid))
            tokens.remove(e.entity.uuid)
        }
        bus.addListener(PlayerEvent.PlayerChangedDimensionEvent::class.java) { e -> (e.entity as? ServerPlayer)?.let { sendAll(it) } }
        bus.addListener(PlayerEvent.PlayerRespawnEvent::class.java) { e -> (e.entity as? ServerPlayer)?.let { sendAll(it) } }
        bus.addListener(ServerTickEvent.Post::class.java) { _ -> tick() }
    }

    private fun send(player: ServerPlayer, payload: CustomPacketPayload) {
        if (player.connection.hasChannel(payload.type())) PacketDistributor.sendToPlayer(player, payload)
    }

    private fun dimensionName(key: ResourceKey<Level>): String = key.identifier().toString()

    private fun playersIn(dimension: String): List<ServerPlayer> {
        val server = server ?: return emptyList()
        val key = server.levelKeys().firstOrNull { dimensionName(it) == dimension } ?: return emptyList()
        return server.getLevel(key)?.players() ?: emptyList()
    }

    private fun points(s: PenStroke, dimension: String, from: Int) = PenPointsS2C(s.owner, s.id, dimension, s.color, s.width, s.x, s.y, s.z, from, s.offsetsFrom(from))

    /** そのプレイヤーのいるディメンションの線を、すべて送る */
    private fun sendAll(player: ServerPlayer) {
        val name = dimensionName(player.level().dimension())
        for (s in board.inDimension(name)) if (s.count > 0) send(player, points(s, name, 0))
    }

    private fun broadcastRemoved(removed: List<PenBoard.Removed>) {
        for ((dimension, group) in removed.groupBy { it.dimension }) {
            val players = playersIn(dimension)
            group.chunked(MAX_PEN_REMOVALS_PER_PACKET).forEach { part -> PenRemoveS2C(part.map { it.key }).let { p -> players.forEach { send(it, p) } } }
        }
    }

    /** そのプレイヤーが持っている [item]（使っているもの、なければ利き手、反対の手の順） */
    private fun held(player: ServerPlayer, item: Item): ItemStack? {
        if (player.isUsingItem && player.useItem.`is`(item)) return player.useItem
        return InteractionHand.entries.map { player.getItemInHand(it) }.firstOrNull { it.`is`(item) }
    }

    /** 点がすべて有限で、目から届く範囲にあるか */
    private fun reachable(player: ServerPlayer, points: DoubleArray): Boolean {
        val eye = player.eyePosition
        val reach = PenRules.reach(player.scale.toDouble())
        for (i in 0 until points.size / 3) {
            val x = points[i * 3]; val y = points[i * 3 + 1]; val z = points[i * 3 + 2]
            if (!x.isFinite() || !y.isFinite() || !z.isFinite()) return false
            if (Vec3(x, y, z).distanceToSqr(eye) > reach * reach) return false
        }
        return true
    }

    /** 受けられる点の残りから [n] 点を使う。足りなければ false */
    private fun consume(player: ServerPlayer, n: Int): Boolean {
        val left = tokens[player.uuid] ?: PenRules.SERVER_POINTS_BURST
        if (left < n) return false
        tokens[player.uuid] = left - n
        return true
    }

    // ------------------------------------------------------------------ 受信

    fun onDraw(player: ServerPlayer, p: PenDrawC2S) {
        val key = PenBoard.Key(player.uuid, p.stroke)
        val n = p.points.size / 3
        if (!enabled() || !reachable(player, p.points) || !consume(player, n)) return reject(player, key)
        val dimension = dimensionName(player.level().dimension())
        val now = System.currentTimeMillis()
        val removed = ArrayList<PenBoard.Removed>()
        if (p.start) {
            val pen = held(player, ModItems.PEN.get())
            if (pen == null || n == 0) return reject(player, key)
            val color = DyedItemColor.getOrDefault(pen, ARGB.opaque(PenRules.DEFAULT_COLOR)) and 0xFFFFFF
            removed += board.start(player.uuid, p.stroke, dimension, color, PenRules.WIDTH * player.scale, p.points[0], p.points[1], p.points[2], now)
        } else {
            // 消された線の続きは捨てる（描いた人には消えたことを送ってある）
            val e = board[key] ?: return
            if (e.dimension != dimension) return reject(player, key)
        }
        val r = board.append(key, p.points, now)
        removed += r.removed
        broadcastRemoved(removed)
        val s = board[key]?.stroke ?: return
        if (r.added > 0) {
            val update = points(s, dimension, r.from)
            for (other in playersIn(dimension)) if (other !== player) send(other, update)
        }
        // 上限で一部しか足せなかったら、描いた人の手元の線をサーバーのものにそろえる
        if (r.added < n) {
            if (s.count == 0) reject(player, key) else send(player, points(s, dimension, 0))
        }
    }

    fun onErase(player: ServerPlayer, p: PenEraseC2S) {
        if (!enabled() || held(player, ModItems.ERASER.get()) == null) return
        if (!reachable(player, p.points) || !consume(player, p.points.size / 3)) return
        val onlyOwner = if (KeshinConfig.PEN_ERASE_OTHERS.get()) null else player.uuid
        val radius = PenRules.ERASER_RADIUS * player.scale
        broadcastRemoved(board.erase(dimensionName(player.level().dimension()), p.points, radius, onlyOwner))
    }

    /** 自分の線をすべて消す（消しゴムをしゃがんで使ったとき） */
    fun clear(player: ServerPlayer) {
        if (!enabled()) return
        broadcastRemoved(board.removeOwner(player.uuid))
        player.sendOverlayMessage(Component.translatable("message.keshin.pen.cleared"))
    }

    // ------------------------------------------------------------------ 内部

    /** 受けられない点が来た線を消し、描いた人にも消えたことを送る */
    private fun reject(player: ServerPlayer, key: PenBoard.Key) {
        val removed = board.remove(key)
        if (removed != null) broadcastRemoved(listOf(removed))
        if (removed == null || removed.dimension != dimensionName(player.level().dimension())) send(player, PenRemoveS2C(listOf(key)))
    }

    private fun tick() {
        if (tokens.isNotEmpty()) tokens.replaceAll { _, left -> minOf(PenRules.SERVER_POINTS_BURST, left + PenRules.SERVER_POINTS_PER_TICK) }
        if (++ticks % EXPIRE_EVERY_TICKS != 0) return
        broadcastRemoved(board.expire(System.currentTimeMillis(), KeshinConfig.PEN_LIFETIME_SECONDS.get() * 1000L))
    }
}
