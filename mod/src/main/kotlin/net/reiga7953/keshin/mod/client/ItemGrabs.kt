package net.reiga7953.keshin.mod.client

import net.reiga7953.keshin.grab.ItemGrab
import net.reiga7953.keshin.mod.network.ItemGrabAction
import net.reiga7953.keshin.mod.network.ItemGrabC2S
import net.reiga7953.keshin.mod.network.ItemGrabResult
import net.reiga7953.keshin.mod.network.ItemGrabRulesS2C
import net.reiga7953.keshin.mod.network.ItemGrabS2C
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.gizmos.Gizmos
import net.minecraft.network.chat.Component
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.Level
import net.minecraft.world.phys.AABB
import net.neoforged.bus.api.IEventBus
import net.neoforged.neoforge.client.event.InputEvent
import net.minecraft.world.phys.Vec3 as WorldVec3

/**
 * 落ちているアイテムを掴む（設計書「物理アイテム掴み」）。揺れものと同じ G で、押したときに画面の真ん中で近い方を掴む（選ぶのは [SpringGrabs]）。
 *
 * - 届くのはカメラから [ItemGrab.REACH] まで、ブロックの向こうは掴めない。アイテムは小さいので、箱を [ItemGrab.PICK_MARGIN] 広げて当てる
 * - 掴んだアイテムは、カメラから見た奥行きを保ったまま画面の真ん中に付いてくる。ホイールで奥行きを変える（上へ回すと遠ざけ、下へ回すと近づける）
 * - 離すと、離す前の数 tick の目標の動きで投げる（VRChat で物を投げるのと同じ）。止めて離せば、その場で落とす
 * - 掴んでいる間に右クリックすると、自分の体へ寄せて拾う。寄せている間は G を離しても続き、拾えたか、あきらめたらサーバーから知らせが来る
 * - アイテムを動かすのはサーバー（[net.reiga7953.keshin.mod.server.ItemGrabService]）。ここは目標を送るだけで、ほかの人にはバニラのアイテムの同期でそのまま見える
 * - 掴んでいる間の見せ方は揺れものと同じ。アイテムを水色の線の箱で囲み、手からアイテムへ水色の光線を出し、画面の真ん中の少し上に札を出す
 */
object ItemGrabs {
    /** 送るのは、前に送った目標からこれより動いたときだけ（m） */
    private const val SEND_EPS = 1e-3

    /** 掴んでいるアイテムを囲む箱を、アイテムの箱の外へ広げる幅（m） */
    private const val BOX_MARGIN = 0.05

    private class Held(val entity: Int, var depth: Double, var name: Component) {
        var target: WorldVec3 = WorldVec3.ZERO
        var sent: WorldVec3 = WorldVec3.ZERO
        var pulling = false
        val tracker = ItemGrab.ThrowTracker()
    }

    /** 画面の真ん中の線がいちばん手前で当たったアイテムと、カメラからの距離（線に沿って） */
    class Pick(val item: ItemEntity, val distance: Double)

    /** このサーバーでアイテムを掴めるか（入ったときに届く。Keshin の入っていないサーバーでは届かないので掴まない） */
    private var enabled = false

    /** 自分が掴んでいるアイテム */
    private var held: Held? = null

    /** 自分で掴み終えたアイテムと、その名前。あとから届いたサーバーの知らせ（掴めなかった・拾えた）を出すのに使う */
    private var recent: Pair<Int, Component>? = null

    private val throwVelocity = DoubleArray(3)

    /** 自分がアイテムを掴んでいるか（右クリックで寄せている間も含む） */
    val holding: Boolean get() = held != null

    fun onRules(p: ItemGrabRulesS2C) {
        enabled = p.enabled
    }

    /** [origin] から [dir]（長さ 1）へ [reach] まで伸ばした線が、いちばん手前で当たるアイテム */
    fun pick(level: Level, player: Player, origin: WorldVec3, dir: WorldVec3, reach: Double): Pick? {
        if (!enabled || player.isSpectator) return null
        val end = origin.add(dir.scale(reach))
        val area = AABB(origin.x, origin.y, origin.z, end.x, end.y, end.z).inflate(ItemGrab.PICK_MARGIN)
        var best: Pick? = null
        for (item in level.getEntitiesOfClass(ItemEntity::class.java, area) { it.isAlive }) {
            val b = item.boundingBox.inflate(ItemGrab.PICK_MARGIN)
            val t = ItemGrab.rayBox(origin.x, origin.y, origin.z, dir.x, dir.y, dir.z, b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ, reach) ?: continue
            if (best == null || t < best.distance) best = Pick(item, t)
        }
        return best
    }

    /** [pick] で選んだアイテムを掴む。奥行きは、カメラからアイテムの真ん中までを線の向きに測ったもの */
    fun start(pick: Pick, origin: WorldVec3, dir: WorldVec3) {
        val depth = pick.item.boundingBox.center.subtract(origin).dot(dir).coerceIn(ItemGrab.MIN_DEPTH, ItemGrab.MAX_DEPTH)
        val h = Held(pick.item.id, depth, pick.item.name)
        h.target = origin.add(dir.scale(depth))
        h.sent = h.target
        h.tracker.add(h.target.x, h.target.y, h.target.z)
        if (!send(h, ItemGrabAction.START, h.target)) return
        held = h
        recent = null
    }

    /** 毎 tick。目標を今のカメラに合わせて送り、投げる速さのために覚えておく */
    fun tick() {
        val h = held ?: return
        val mc = Minecraft.getInstance()
        val item = mc.level?.getEntity(h.entity) as? ItemEntity
        if (item == null || item.isRemoved) {
            // 拾った・なくなった。理由はサーバーから届くので、ここでは黙って離す
            finish(h)
            send(h, ItemGrabAction.RELEASE, WorldVec3.ZERO)
            return
        }
        h.name = item.name
        if (h.pulling) return
        val camera = mc.gameRenderer.mainCamera()
        val f = camera.forwardVector()
        h.target = camera.position().add(f.x() * h.depth, f.y() * h.depth, f.z() * h.depth)
        h.tracker.add(h.target.x, h.target.y, h.target.z)
        if (h.target.distanceTo(h.sent) > SEND_EPS) {
            send(h, ItemGrabAction.MOVE, h.target)
            h.sent = h.target
        }
    }

    /** G を離した。離す前の動きで投げる（遅ければその場で落とす）。右クリックで寄せている間は、拾えるまで続ける */
    fun release() {
        val h = held ?: return
        if (h.pulling) return
        finish(h)
        val throws = h.tracker.velocity(throwVelocity)
        send(h, ItemGrabAction.RELEASE, WorldVec3(throwVelocity[0], throwVelocity[1], throwVelocity[2]))
        ClientAvatarManager.toast(if (throws) "message.keshin.grab.item_thrown" else "message.keshin.grab.released", h.name)
    }

    private fun finish(h: Held) {
        held = null
        recent = h.entity to h.name
    }

    /** サーバーからの知らせ。掴んでいるアイテムか、さっき自分で離したアイテムのものだけを出す */
    fun onResult(p: ItemGrabS2C) {
        val h = held
        val name = when {
            h != null && h.entity == p.entity -> h.name.also { held = null }
            recent?.first == p.entity -> recent!!.second
            else -> return
        }
        recent = null
        val key = when (p.result) {
            ItemGrabResult.TAKEN -> "message.keshin.grab.taken"
            ItemGrabResult.DENIED -> "message.keshin.grab.item_denied"
            ItemGrabResult.GONE -> "message.keshin.grab.item_gone"
            ItemGrabResult.PICKED_UP -> "message.keshin.grab.item_picked_up"
            ItemGrabResult.TOO_FAR -> "message.keshin.grab.item_too_far"
            ItemGrabResult.NOT_PICKED_UP -> "message.keshin.grab.item_not_picked_up"
            else -> "message.keshin.grab.released"
        }
        ClientAvatarManager.toast(key, name)
    }

    fun clear() {
        enabled = false
        held = null
        recent = null
    }

    /** 掴んでいる間のホイールは奥行きを変え、右クリックは物を使う代わりに自分の体へ寄せて拾う（どちらもバニラには渡さない） */
    fun registerInputEvents(bus: IEventBus) {
        bus.addListener(InputEvent.MouseScrollingEvent::class.java) { e ->
            val h = held ?: return@addListener
            if (h.pulling || e.scrollDeltaY == 0.0 || ActionMenuController.menu.isOpen) return@addListener
            h.depth = ItemGrab.depthAfterWheel(h.depth, e.scrollDeltaY)
            e.isCanceled = true
        }
        bus.addListener(InputEvent.InteractionKeyMappingTriggered::class.java) { e ->
            val h = held ?: return@addListener
            if (!e.isUseItem || ActionMenuController.menu.isOpen) return@addListener
            if (!h.pulling) {
                h.pulling = true
                send(h, ItemGrabAction.PULL, WorldVec3.ZERO)
            }
            e.setSwingHand(false)
            e.isCanceled = true
        }
    }

    /** 掴んでいる間、画面の真ん中の少し上に札を出す（GUI の層。形は揺れものと同じ） */
    fun renderLabel(g: GuiGraphicsExtractor) {
        val h = held ?: return
        val mc = Minecraft.getInstance()
        if (mc.player == null || mc.gui.screen() != null) return
        SpringGrabs.drawHoldLabel(g, Component.translatable(if (h.pulling) "message.keshin.grab.item_pulling" else "message.keshin.grab.item_label", h.name))
    }

    /** 掴んでいるアイテムを囲む水色の箱と、手からアイテムへの水色の光線を出す（SubmitCustomGeometryEvent） */
    fun submitHeld() {
        val h = held ?: return
        val mc = Minecraft.getInstance()
        val item = mc.level?.getEntity(h.entity) as? ItemEntity ?: return
        val partial = mc.deltaTracker.getGameTimeDeltaPartialTick(false)
        val box = item.boundingBox.move(item.getPosition(partial).subtract(item.position())).inflate(BOX_MARGIN)
        Gizmos.cuboid(box, SpringGrabs.BOX_STYLE)
        val start = SpringGrabs.handPoint(mc) ?: return
        SpringGrabs.beam(start, box.center)
    }

    private fun send(h: Held, action: Int, v: WorldVec3): Boolean = ClientNetwork.sendToServer(ItemGrabC2S(h.entity, action, v.x, v.y, v.z))
}
