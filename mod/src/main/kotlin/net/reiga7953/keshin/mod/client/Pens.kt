package net.reiga7953.keshin.mod.client

import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.resources.Identifier
import net.minecraft.util.ARGB
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.component.DyedItemColor
import net.minecraft.world.phys.Vec3
import net.neoforged.neoforge.client.event.SubmitCustomGeometryEvent
import net.reiga7953.keshin.mod.KeshinMod
import net.reiga7953.keshin.mod.network.PenDrawC2S
import net.reiga7953.keshin.mod.network.PenEraseC2S
import net.reiga7953.keshin.mod.network.PenPointsS2C
import net.reiga7953.keshin.mod.network.PenRemoveS2C
import net.reiga7953.keshin.mod.network.PenRulesS2C
import net.reiga7953.keshin.mod.registry.ModItems
import net.reiga7953.keshin.pen.PenBoard
import net.reiga7953.keshin.pen.PenRibbon
import net.reiga7953.keshin.pen.PenRules
import net.reiga7953.keshin.pen.PenStroke

/**
 * ペンと消しゴム（設計書「追加アイテムとレシピ」）のクライアント側。
 *
 * - ペンを使っている間、描画のフレームごとに目の前（[PenRules.DISTANCE]）に点を打つ。前の点から [PenRules.MIN_STEP] 以上動いたときだけ打ち、
 *   1 tick に [PenRules.CLIENT_POINTS_PER_TICK] 点まで。自分の線はすぐに手元へ足し、点は tick ごとにまとめてサーバーへ送る
 * - 消しゴムを使っている間は、目の前の点を tick ごとにまとめてサーバーへ送る。消すのはサーバー
 * - ほかの人の線はサーバーから届く。描くのは今のディメンションのものだけで、明るさそのまま。カメラのほうを向いた帯（core の [PenRibbon]）にする
 * - ペンか消しゴムを持っている間は、描く点（消しゴムなら消す範囲）を目の前に出す。自分にだけ見える
 */
object Pens {
    /** 描く距離（m） */
    private const val VIEW_DISTANCE = 128.0

    private const val FULL_BRIGHT = 0xF000F0

    /** 消しゴムの範囲の印の色 */
    private const val RING_COLOR = 0xC0FFFFFF.toInt()

    private val LINE: Identifier = KeshinMod.id("textures/misc/pen_line.png")
    private val DOT: Identifier = KeshinMod.id("textures/misc/pen_dot.png")
    private val RING: Identifier = KeshinMod.id("textures/misc/eraser_ring.png")

    private class Shown(val dimension: String, val stroke: PenStroke)

    /** サーバーがペンを受け付けるか */
    var enabled = false
        private set

    private val strokes = LinkedHashMap<PenBoard.Key, Shown>()
    private var nextId = 1

    /** 描いている自分の線と、まだ送っていない点 */
    private var drawing: PenStroke? = null
    private val pending = ArrayList<Double>()
    private var pendingStart = false
    private var budget = PenRules.CLIENT_POINTS_PER_TICK

    /** まだ送っていない消しゴムの点 */
    private val erasing = ArrayList<Double>()
    private var lastErase: Vec3? = null

    /** 使えないことを知らせたか（ペンを使い始めるたびに 1 回） */
    private var warned = false

    private val ribbon = PenRibbon.Buffer()
    private var colors = IntArray(256)

    private fun dimension(): String? = Minecraft.getInstance().level?.dimension()?.identifier()?.toString()

    /** 線を描く点（目の前）。目の高さは一人称のカメラと同じく、アバターの目に合わせる（[KeshinCamera.eyeOffset]） */
    private fun tip(player: Player, partial: Float): Vec3 {
        val eye = player.getEyePosition(partial).add(0.0, KeshinCamera.eyeOffset(player), 0.0)
        return eye.add(player.getViewVector(partial).scale(PenRules.DISTANCE * player.scale))
    }

    private fun penColor(stack: ItemStack): Int = DyedItemColor.getOrDefault(stack, ARGB.opaque(PenRules.DEFAULT_COLOR)) and 0xFFFFFF

    // ------------------------------------------------------------------ 描く・消す

    /** 描画のフレームの初め（RenderFrameEvent.Pre） */
    fun frame(partial: Float) {
        val player = Minecraft.getInstance().player ?: return
        val here = dimension() ?: return
        val use = if (player.isUsingItem) player.useItem else ItemStack.EMPTY
        if (use.`is`(ModItems.PEN.get())) draw(player, use, here, partial) else endStroke()
        if (use.`is`(ModItems.ERASER.get())) erase(player, partial) else lastErase = null
        if (use.isEmpty) warned = false
    }

    private fun usable(): Boolean {
        if (enabled) return true
        if (!warned) ClientAvatarManager.toast("message.keshin.pen.unavailable")
        warned = true
        return false
    }

    private fun draw(player: Player, pen: ItemStack, here: String, partial: Float) {
        if (!usable()) return
        val p = tip(player, partial)
        var s = drawing
        if (s != null && s.count >= PenRules.MAX_POINTS_PER_STROKE) {
            // 点が多くなったら、最後の点から新しい線にする
            val last = Vec3(s.x + s.dx(s.count - 1), s.y + s.dy(s.count - 1), s.z + s.dz(s.count - 1))
            flush()
            s = begin(player, pen, here, last)
            add(s, last)
        }
        if (s == null) {
            add(begin(player, pen, here, p), p)
            return
        }
        val i = s.count - 1
        val dx = p.x - (s.x + s.dx(i)); val dy = p.y - (s.y + s.dy(i)); val dz = p.z - (s.z + s.dz(i))
        val step = PenRules.MIN_STEP * player.scale
        if (dx * dx + dy * dy + dz * dz < step * step || budget <= 0) return
        add(s, p)
    }

    private fun begin(player: Player, pen: ItemStack, here: String, at: Vec3): PenStroke {
        val s = PenStroke(player.uuid, nextId++, penColor(pen), PenRules.WIDTH * player.scale, at.x, at.y, at.z)
        strokes[PenBoard.Key(s.owner, s.id)] = Shown(here, s)
        drawing = s
        pendingStart = true
        return s
    }

    private fun add(s: PenStroke, p: Vec3) {
        s.add(p.x, p.y, p.z)
        pending += p.x; pending += p.y; pending += p.z
        budget--
        if (pending.size / 3 >= PenRules.MAX_POINTS_PER_PACKET) flush()
    }

    private fun endStroke() {
        if (drawing == null) return
        flush()
        drawing = null
    }

    /** まだ送っていない点を送る */
    private fun flush() {
        val s = drawing ?: return
        if (pending.isEmpty()) return
        ClientNetwork.sendToServer(PenDrawC2S(s.id, pendingStart, pending.toDoubleArray()))
        pending.clear()
        pendingStart = false
    }

    private fun erase(player: Player, partial: Float) {
        if (!usable()) return
        val p = tip(player, partial)
        val step = PenRules.ERASER_STEP * player.scale
        lastErase?.let { if (it.distanceToSqr(p) < step * step) return }
        if (erasing.size / 3 >= PenRules.MAX_ERASER_POINTS_PER_PACKET) return
        erasing += p.x; erasing += p.y; erasing += p.z
        lastErase = p
    }

    fun tick() {
        budget = PenRules.CLIENT_POINTS_PER_TICK
        flush()
        if (erasing.isNotEmpty()) {
            ClientNetwork.sendToServer(PenEraseC2S(erasing.toDoubleArray()))
            erasing.clear()
        }
        // ほかのディメンションの線は捨てる（移ったら、サーバーがそこの線をまとめて送ってくる）
        val here = dimension()
        if (strokes.isNotEmpty() && strokes.values.any { it.dimension != here }) strokes.values.removeIf { it.dimension != here }
    }

    // ------------------------------------------------------------------ 通信

    fun onRules(p: PenRulesS2C) {
        enabled = p.enabled
        warned = false
    }

    fun onPoints(p: PenPointsS2C) {
        val here = dimension() ?: return
        if (p.dimension != here) return
        val key = PenBoard.Key(p.owner, p.stroke)
        val n = p.offsets.size / 3
        if (p.from == 0) {
            val s = PenStroke(p.owner, p.stroke, p.color, p.width, p.x, p.y, p.z)
            for (i in 0 until n) s.addOffset(p.offsets[i * 3], p.offsets[i * 3 + 1], p.offsets[i * 3 + 2])
            strokes[key] = Shown(here, s)
            // 描いている線をサーバーがそろえたときは、続きをそちらに足す
            drawing?.let { if (it.owner == p.owner && it.id == p.stroke) drawing = s }
            return
        }
        val s = strokes[key]?.stroke ?: return
        if (s.count != p.from) return
        for (i in 0 until minOf(n, PenRules.MAX_POINTS_PER_STROKE - s.count)) s.addOffset(p.offsets[i * 3], p.offsets[i * 3 + 1], p.offsets[i * 3 + 2])
    }

    fun onRemove(p: PenRemoveS2C) {
        for (key in p.strokes) {
            strokes.remove(key)
            // 描いている線が消されたら、そこで切る（使い続けていれば次のフレームから新しい線になる）
            val s = drawing
            if (s != null && s.owner == key.owner && s.id == key.id) {
                drawing = null
                pending.clear()
                pendingStart = false
            }
        }
    }

    fun clear() {
        strokes.clear()
        drawing = null
        pending.clear()
        pendingStart = false
        erasing.clear()
        lastErase = null
        enabled = false
        warned = false
    }

    // ------------------------------------------------------------------ 描画

    /** 世界の描画で、線と目の前の印を出す（SubmitCustomGeometryEvent）。カメラはこの描画のもの（鏡の中ならそのカメラ） */
    fun submit(e: SubmitCustomGeometryEvent) {
        val here = dimension() ?: return
        val camera = e.levelRenderState.cameraRenderState
        val c = camera.pos
        if (strokes.isNotEmpty()) {
            ribbon.clear()
            for (shown in strokes.values) {
                val s = shown.stroke
                if (shown.dimension != here || s.count == 0 || s.boxDistance(c.x, c.y, c.z) > VIEW_DISTANCE) continue
                val first = ribbon.vertices
                PenRibbon.build(s, c.x, c.y, c.z, ribbon)
                if (ribbon.vertices > colors.size) colors = colors.copyOf(maxOf(colors.size * 2, ribbon.vertices))
                colors.fill(ARGB.opaque(s.color), first, ribbon.vertices)
            }
            if (ribbon.vertices > 0) {
                val data = ribbon.data.copyOf(ribbon.size)
                val color = colors.copyOf(ribbon.vertices)
                e.submitNodeCollector.submitCustomGeometry(e.poseStack, RenderTypes.text(LINE)) { pose, buffer ->
                    for (v in color.indices) {
                        val o = v * PenRibbon.FLOATS_PER_VERTEX
                        buffer.addVertex(pose, data[o], data[o + 1], data[o + 2]).setUv(0.5f, data[o + 3]).setLight(FULL_BRIGHT).setColor(color[v])
                    }
                }
            }
        }
        submitTip(e)
    }

    /** ペンか消しゴムを持っている間、描く点（消しゴムなら消す範囲）を目の前に出す */
    private fun submitTip(e: SubmitCustomGeometryEvent) {
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return
        if (!enabled) return
        val stack = InteractionHand.entries.map { player.getItemInHand(it) }.firstOrNull { it.`is`(ModItems.PEN.get()) || it.`is`(ModItems.ERASER.get()) } ?: return
        val pen = stack.`is`(ModItems.PEN.get())
        val camera = e.levelRenderState.cameraRenderState
        val p = tip(player, mc.deltaTracker.getGameTimeDeltaPartialTick(false))
        val h = (if (pen) PenRules.WIDTH * 1.5 else PenRules.ERASER_RADIUS).toFloat() * player.scale
        val color = if (pen) ARGB.opaque(penColor(stack)) else RING_COLOR
        val pose = e.poseStack
        pose.pushPose()
        pose.translate(p.x - camera.pos.x, p.y - camera.pos.y, p.z - camera.pos.z)
        // カメラの向きに回すと、板の +x が画面の右、+y が上、表（反時計回り）がカメラを向く
        pose.mulPose(camera.orientation)
        e.submitNodeCollector.submitCustomGeometry(pose, RenderTypes.text(if (pen) DOT else RING)) { q, buffer ->
            buffer.addVertex(q, -h, -h, 0f).setUv(0f, 1f).setLight(FULL_BRIGHT).setColor(color)
            buffer.addVertex(q, h, -h, 0f).setUv(1f, 1f).setLight(FULL_BRIGHT).setColor(color)
            buffer.addVertex(q, h, h, 0f).setUv(1f, 0f).setLight(FULL_BRIGHT).setColor(color)
            buffer.addVertex(q, -h, h, 0f).setUv(0f, 0f).setLight(FULL_BRIGHT).setColor(color)
        }
        pose.popPose()
    }
}
