package net.reiga7953.keshin.mod.server

import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import net.neoforged.bus.api.IEventBus
import net.neoforged.neoforge.event.entity.player.ItemEntityPickupEvent
import net.neoforged.neoforge.event.entity.player.PlayerEvent
import net.neoforged.neoforge.event.server.ServerStartedEvent
import net.neoforged.neoforge.event.server.ServerStoppedEvent
import net.neoforged.neoforge.event.tick.ServerTickEvent
import net.neoforged.neoforge.network.PacketDistributor
import net.reiga7953.keshin.grab.ItemGrab
import net.reiga7953.keshin.mod.KeshinConfig
import net.reiga7953.keshin.mod.mixin.ItemEntityAccessor
import net.reiga7953.keshin.mod.network.ItemGrabAction
import net.reiga7953.keshin.mod.network.ItemGrabC2S
import net.reiga7953.keshin.mod.network.ItemGrabResult
import net.reiga7953.keshin.mod.network.ItemGrabRulesS2C
import net.reiga7953.keshin.mod.network.ItemGrabS2C
import java.util.UUID
import kotlin.math.max

/**
 * 落ちているアイテムを掴んで動かす・投げる・拾う（設計書「物理アイテム掴み」）。アイテムを動かすのはサーバーで、掴む人のクライアントは目標を送るだけ。
 *
 * - 掴めるのは、目から [ItemGrab.MAX_HOLD_DISTANCE] 以内で、目との間にブロックがないアイテム。誰も拾えないアイテム（飾りなど）と、
 *   ほかの人しか拾えないアイテムは掴めない。スペクテイターは掴めない。1 つのアイテムを掴めるのは 1 人だけで、先に掴んだ人が勝つ
 * - 掴んでいる間は、毎 tick アイテムが動く前に、目標へ寄せる速さを入れて重力を止める。壁は抜けない（バニラのアイテムの動きのまま）。
 *   位置と速さは毎 tick ほかの人へ送る（ふだんのアイテムは 20 tick ごと）
 * - 右クリックで拾うときは、目標を掴んだ人の体の真ん中にする。拾うのはバニラの「触れたら拾う」で、寄せ始めたら拾えるまでの待ちを 0 にする
 * - 離すときはクライアントが送る速さで投げる（上限 [ItemGrab.MAX_SPEED]、遅ければその場で落とす）。投げたアイテムは、
 *   バニラで捨てたときと同じく [ItemGrab.THROW_PICKUP_DELAY] tick 拾えず、投げた人のものになる
 * - アイテムがなくなる・拾われる・離れすぎる・ディメンションを移る・スペクテイターになる・抜けると終わり、掴んでいた人へ知らせる
 */
object ItemGrabService {
    /** バニラの「誰も拾えない」の印 */
    private const val NEVER_PICK_UP = 32767

    /** 目からアイテムへの線がブロックに当たっても、その点がアイテムの真ん中からこれより近ければ見えていることにする（m） */
    private const val VISIBLE_SLACK = 0.3

    private class Grab(val player: UUID, val item: ItemEntity, val hadNoGravity: Boolean) {
        val target = DoubleArray(3)
        var pulling = false
        var pullTicks = 0
    }

    private var server: MinecraftServer? = null

    /** 掴んでいる人 → 掴んでいるもの */
    private val grabs = HashMap<UUID, Grab>()

    /** アイテムのエンティティの番号 → 掴んでいるもの */
    private val byItem = HashMap<Int, Grab>()

    private val velocity = DoubleArray(3)

    private fun enabled(): Boolean = KeshinConfig.ITEM_GRAB_ENABLED.get()

    fun registerEvents(bus: IEventBus) {
        bus.addListener(ServerStartedEvent::class.java) { e -> server = e.server }
        bus.addListener(ServerStoppedEvent::class.java) { _ ->
            server = null
            grabs.clear()
            byItem.clear()
        }
        bus.addListener(PlayerEvent.PlayerLoggedInEvent::class.java) { e -> (e.entity as? ServerPlayer)?.let { send(it, ItemGrabRulesS2C(enabled())) } }
        bus.addListener(PlayerEvent.PlayerLoggedOutEvent::class.java) { e -> grabs[e.entity.uuid]?.let { end(it, null) } }
        bus.addListener(ItemEntityPickupEvent.Post::class.java) { e ->
            val g = byItem[e.itemEntity.id] ?: return@addListener
            if (g.item !== e.itemEntity || !e.currentStack.isEmpty) return@addListener
            end(g, if (e.player.uuid == g.player) ItemGrabResult.PICKED_UP else ItemGrabResult.GONE)
        }
        // アイテムが動く前（その tick のエンティティより先）に速さを入れる
        bus.addListener(ServerTickEvent.Pre::class.java) { _ -> tick() }
    }

    private fun send(player: ServerPlayer, payload: CustomPacketPayload) {
        if (player.connection.hasChannel(payload.type())) PacketDistributor.sendToPlayer(player, payload)
    }

    fun onGrab(player: ServerPlayer, p: ItemGrabC2S) {
        if (p.action !in ItemGrabAction.RANGE) return
        if (p.action == ItemGrabAction.START) {
            start(player, p)
            return
        }
        val g = grabs[player.uuid]?.takeIf { it.item.id == p.entity } ?: return
        when (p.action) {
            ItemGrabAction.MOVE -> setTarget(g, player, p.x, p.y, p.z)
            ItemGrabAction.PULL -> {
                if (g.pulling) return
                g.pulling = true
                g.pullTicks = 0
                if (g.item.hasPickUpDelay()) g.item.setNoPickUpDelay()
            }
            ItemGrabAction.RELEASE -> {
                if (!g.item.isRemoved) {
                    if (ItemGrab.throwVelocity(p.x, p.y, p.z, velocity)) {
                        g.item.setDeltaMovement(velocity[0], velocity[1], velocity[2])
                        g.item.setPickUpDelay(max(pickupDelay(g.item), ItemGrab.THROW_PICKUP_DELAY))
                        g.item.setThrower(player)
                    } else {
                        g.item.setDeltaMovement(0.0, 0.0, 0.0)
                    }
                }
                end(g, null)
            }
        }
    }

    private fun start(player: ServerPlayer, p: ItemGrabC2S) {
        grabs[player.uuid]?.let {
            if (it.item.id == p.entity) {
                setTarget(it, player, p.x, p.y, p.z)
                return
            }
            end(it, null)
        }
        val item = player.level().getEntity(p.entity) as? ItemEntity
        if (item == null || !canGrab(player, item) || !p.x.isFinite() || !p.y.isFinite() || !p.z.isFinite()) {
            send(player, ItemGrabS2C(p.entity, ItemGrabResult.DENIED))
            return
        }
        if (byItem.containsKey(item.id)) {
            send(player, ItemGrabS2C(p.entity, ItemGrabResult.TAKEN))
            return
        }
        val g = Grab(player.uuid, item, item.isNoGravity)
        setTarget(g, player, p.x, p.y, p.z)
        grabs[player.uuid] = g
        byItem[item.id] = g
    }

    private fun canGrab(player: ServerPlayer, item: ItemEntity): Boolean {
        if (!enabled() || player.isSpectator || !player.isAlive || item.isRemoved) return false
        // 誰も拾えないアイテム（飾りに使うものなど）と、ほかの人しか拾えないアイテムは掴まない
        if (pickupDelay(item) == NEVER_PICK_UP) return false
        val target = item.target
        if (target != null && target != player.uuid) return false
        val eye = player.eyePosition
        val center = item.boundingBox.center
        if (eye.distanceTo(center) > ItemGrab.MAX_HOLD_DISTANCE) return false
        // 目との間にブロックがあれば掴まない（床に半分埋まったアイテムのために、当たった点がアイテムのすぐそばなら見えていることにする）
        val hit = player.level().clip(ClipContext(eye, center, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player))
        return hit.type == HitResult.Type.MISS || hit.location.distanceTo(center) < VISIBLE_SLACK
    }

    private fun setTarget(g: Grab, player: ServerPlayer, x: Double, y: Double, z: Double) {
        if (!x.isFinite() || !y.isFinite() || !z.isFinite()) return
        val eye = player.eyePosition
        ItemGrab.clampTarget(eye.x, eye.y, eye.z, x, y, z, g.target)
    }

    private fun pickupDelay(item: ItemEntity): Int = (item as ItemEntityAccessor).`keshin$pickupDelay`()

    private fun tick() {
        if (grabs.isEmpty()) return
        val server = server ?: return
        for (g in grabs.values.toList()) {
            val player = server.playerList.getPlayer(g.player)
            val item = g.item
            if (player == null) {
                end(g, null)
                continue
            }
            val center = item.boundingBox.center
            when {
                item.isRemoved -> end(g, ItemGrabResult.GONE)
                !enabled() || player.isSpectator || !player.isAlive || player.level() !== item.level() -> end(g, ItemGrabResult.ENDED)
                player.eyePosition.distanceTo(center) > ItemGrab.MAX_HOLD_DISTANCE -> end(g, ItemGrabResult.TOO_FAR)
                g.pulling && ++g.pullTicks > ItemGrab.PULL_GIVE_UP_TICKS -> end(g, ItemGrabResult.NOT_PICKED_UP)
                else -> {
                    val t = if (g.pulling) bodyCenter(player) else Vec3(g.target[0], g.target[1], g.target[2])
                    ItemGrab.pull(center.x, center.y, center.z, t.x, t.y, t.z, velocity)
                    item.setDeltaMovement(velocity[0], velocity[1], velocity[2])
                    item.isNoGravity = true
                    // 地面に置いたままだと、バニラは横に動かないアイテムを 4 tick に 1 度しか動かさないので、持ち上げるときは浮かせる
                    if (velocity[1] > 0.0 && item.onGround()) item.setOnGround(false)
                    item.needsSync = true
                }
            }
        }
    }

    private fun bodyCenter(player: ServerPlayer): Vec3 = Vec3(player.x, player.y + player.bbHeight * 0.5, player.z)

    /** 掴み終える。[result] があれば掴んでいた人へ知らせる */
    private fun end(g: Grab, result: Int?) {
        grabs.remove(g.player)
        byItem.remove(g.item.id)
        if (!g.item.isRemoved) {
            g.item.isNoGravity = g.hadNoGravity
            g.item.needsSync = true
        }
        if (result != null) server?.playerList?.getPlayer(g.player)?.let { send(it, ItemGrabS2C(g.item.id, result)) }
    }
}
