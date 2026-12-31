package net.reiga7953.keshin.mod.client.mirror

import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.gizmos.Gizmos
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceKey
import net.minecraft.world.level.Level
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import net.neoforged.bus.api.IEventBus
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent
import net.neoforged.neoforge.client.event.ExtractBlockOutlineRenderStateEvent
import net.neoforged.neoforge.client.event.InputEvent
import net.neoforged.neoforge.client.event.SubmitCustomGeometryEvent
import net.reiga7953.keshin.mirror.MirrorPanel
import net.reiga7953.keshin.mod.client.ActionMenuController
import net.reiga7953.keshin.mod.client.AvatarTextures
import net.reiga7953.keshin.mod.client.ClientAvatarManager
import net.reiga7953.keshin.mod.client.ItemGrabs
import net.reiga7953.keshin.mod.client.SpringGrabs
import net.reiga7953.keshin.mod.client.camera.PhotoCamera
import net.reiga7953.keshin.mod.client.render.MirrorRenderTypes
import org.lwjgl.glfw.GLFW
import kotlin.math.pow

/**
 * パーソナルミラー（設計書「パーソナルミラー」）。参考動画の「ツール → パーソナルミラー」と同じく、自分だけに見える縦長の鏡を目の前に出す。
 *
 * - ActionMenu の「ミラー」から出し入れする。出すと（前に置いた場所が遠いか、別のディメンションなら）目の前に呼ぶ。「鏡を目の前に呼ぶ」でいつでも呼べる
 * - 照準を鏡に合わせると縁が水色になり「【左クリック長押し】ミラーを持つ」と出る。左クリックを長押しすると持ち上がり、
 *   持っている間は画面の真ん中（持ったときの奥行き）に付いてきて、いつも自分のほうを向く。手から水色の光線が伸び「ミラー移動中（離して設置）」と出る。
 *   離すとそこに置く。持っている間はホイールで近づける・遠ざける
 * - 鏡を狙っている間の左クリックは、ブロックを壊したり叩いたりしない（鏡の向こうのブロックの枠も出さない）
 * - 映り込みは壁ミラーと同じ仕組み（[WallMirrors]）で描き、見えていればこちらを先に描く。裏は暗い板
 * - 自分の画面だけのもので、サーバーにもほかの人にも送らない。ワールドを出ると片付ける
 */
object PersonalMirror {
    /** 鏡の幅と高さ（m。出したときの体の大きさを掛ける） */
    private const val WIDTH = 1.0
    private const val HEIGHT = 1.6

    /** 目の前に呼ぶとき、目からの距離と、中心を目からどれだけ下げるか（m。体の大きさを掛ける） */
    private const val SUMMON_DISTANCE = 1.2
    private const val SUMMON_DROP = 0.6

    /** 照準を合わせられる距離（m）。揺れものを掴むのと同じ */
    private const val REACH = SpringGrabs.REACH

    /** 出したとき、前に置いた場所がこれより遠ければ目の前に呼ぶ（m） */
    private const val RECALL_RANGE = 24.0

    /** 長押しとみなす時間 */
    private const val LONG_PRESS_NANOS = 300_000_000L

    /** 持っている間の奥行きの範囲（m）と、ホイール 1 目盛りで変える割合 */
    private const val MIN_HOLD = 0.5
    private const val SCROLL_STEP = 1.1

    /** 板の表と裏の間（m）。重なって ちらつかないように裏を少し下げる */
    private const val BACK_OFFSET = 0.01

    /** 縁の線の太さ（Gizmo の線） */
    private const val EDGE_WIDTH = 3f

    private const val FULL_BRIGHT = 0xF000F0

    /** 映り込みがないときの表と、裏の色 */
    private val IDLE_COLOR = 0xFF2A3038.toInt()
    private val BACK_COLOR = 0xFF1C2127.toInt()
    private val IDLE_UV = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)

    private enum class State { IDLE, PRESSING, HOLDING }

    var enabled = false
        private set
    private var panel: MirrorPanel? = null
    private var dimension: ResourceKey<Level>? = null

    private var state = State.IDLE
    private var pressedAt = 0L
    private var holdDistance = 0.0

    /** 今のフレームで照準が鏡に合っているか（[frame] で決める） */
    private var hovered = false
    private var hoverDistance = 0.0

    fun toggle() {
        if (enabled) {
            enabled = false
            state = State.IDLE
        } else {
            enabled = true
            val mc = Minecraft.getInstance()
            val p = panel
            val player = mc.player
            if (p == null || player == null || dimension != mc.level?.dimension() || player.eyePosition.distanceToSqr(p.x, p.y, p.z) > RECALL_RANGE * RECALL_RANGE) summon(quiet = true)
        }
        ClientAvatarManager.toast(if (enabled) "message.keshin.personal_mirror_on" else "message.keshin.personal_mirror_off")
    }

    /** 目の前（今向いている水平の向き）に呼ぶ。消していれば出す */
    fun summon(quiet: Boolean = false) {
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return
        val level = mc.level ?: return
        val partial = mc.deltaTracker.getGameTimeDeltaPartialTick(false)
        val eye = player.getEyePosition(partial)
        val s = player.scale.toDouble()
        panel = MirrorPanel.inFront(eye.x, eye.y, eye.z, player.getViewYRot(partial).toDouble(), SUMMON_DISTANCE * s, SUMMON_DROP * s, WIDTH * s, HEIGHT * s)
        dimension = level.dimension()
        state = State.IDLE
        if (!enabled) {
            enabled = true
            if (!quiet) ClientAvatarManager.toast("message.keshin.personal_mirror_on")
        }
    }

    /** 映り込みを描くための面。出していないか、別のディメンションにあれば null */
    fun surface(): MirrorSurface? {
        val p = shown() ?: return null
        val c = p.corners()
        return MirrorSurface(this, List(4) { Vec3(c[it * 3], c[it * 3 + 1], c[it * 3 + 2]) }, Vec3(p.nx, 0.0, p.nz))
    }

    private fun shown(): MirrorPanel? {
        if (!enabled) return null
        val p = panel ?: return null
        return if (dimension == Minecraft.getInstance().level?.dimension()) p else null
    }

    /** 鏡を狙ったり持ったりできるときか。画面や ActionMenu を開いている間・VRChat 風カメラの間はできない */
    private fun canInteract(): Boolean {
        val mc = Minecraft.getInstance()
        return mc.player != null && mc.gui.screen() == null && mc.mouseHandler.isMouseGrabbed && !ActionMenuController.menu.isOpen && !PhotoCamera.active
    }

    /**
     * フレームの描画の前（RenderFrameEvent.Pre）、映り込みを描く前に呼ぶ。持っていれば鏡を今のカメラに合わせて動かし、照準が合っているかを決める
     */
    fun frame() {
        hovered = false
        val p = shown()
        if (p == null || !canInteract()) {
            // 持っている途中で画面を開くなどしたら、そこに置く
            if (state != State.IDLE) state = State.IDLE
            return
        }
        val mc = Minecraft.getInstance()
        val camera = mc.gameRenderer.mainCamera()
        val origin = camera.position()
        val f = camera.forwardVector()
        if (state == State.PRESSING && System.nanoTime() - pressedAt >= LONG_PRESS_NANOS) {
            val t = p.hit(origin.x, origin.y, origin.z, f.x().toDouble(), f.y().toDouble(), f.z().toDouble(), REACH)
            if (!t.isNaN()) {
                state = State.HOLDING
                holdDistance = t
            }
        }
        if (state == State.HOLDING) {
            val c = origin.add(f.x() * holdDistance, f.y() * holdDistance, f.z() * holdDistance)
            panel = p.movedTo(c.x, c.y, c.z).facing(origin.x, origin.z)
            return
        }
        val t = p.hit(origin.x, origin.y, origin.z, f.x().toDouble(), f.y().toDouble(), f.z().toDouble(), REACH)
        if (t.isNaN()) return
        // ブロックや生き物のほうが手前なら、そちらを狙っている
        val hit = mc.hitResult
        if (hit != null && hit.type != HitResult.Type.MISS && hit.location.distanceTo(origin) < t) return
        hovered = true
        hoverDistance = t
    }

    /** 縁を光らせるか（狙っているか持っている） */
    private fun highlighted(): Boolean = hovered || state == State.HOLDING

    /**
     * 世界の描画で、鏡の板を出す（SubmitCustomGeometryEvent）。表は映り込みのテクスチャ（なければ暗い面）、裏は暗い板。
     * 狙っているか持っていれば縁を水色の線で囲み、持っていれば手から鏡の真ん中へ光線を出す
     */
    fun submit(e: SubmitCustomGeometryEvent) {
        val p = shown() ?: return
        // 鏡の中のワールドを描いている間は、描いている鏡そのものは描かない（鏡の面は仮のカメラの手前の切り口にある）
        if (MirrorPass.isRendering(this)) return
        val camera = e.levelRenderState.cameraRenderState.pos
        val c = p.corners()
        val active = WallMirrors.isActive(this)
        val texture = if (active) WallMirrors.texture else AvatarTextures.white()
        val uv = if (active) WallMirrors.uv.copyOf() else IDLE_UV
        val color = if (active) -0x1 else IDLE_COLOR
        val bx = -p.nx * BACK_OFFSET
        val bz = -p.nz * BACK_OFFSET
        e.submitNodeCollector.submitCustomGeometry(e.poseStack, MirrorRenderTypes.surface(texture)) { pose, buffer ->
            for (i in 0 until 4) {
                buffer.addVertex(pose, (c[i * 3] - camera.x).toFloat(), (c[i * 3 + 1] - camera.y).toFloat(), (c[i * 3 + 2] - camera.z).toFloat())
                    .setUv(uv[i * 2], uv[i * 2 + 1]).setLight(FULL_BRIGHT).setColor(color)
            }
        }
        // 裏は、表と逆の回り（裏から見て反時計回り）で
        e.submitNodeCollector.submitCustomGeometry(e.poseStack, MirrorRenderTypes.surface(AvatarTextures.white())) { pose, buffer ->
            for (i in 3 downTo 0) {
                buffer.addVertex(pose, (c[i * 3] + bx - camera.x).toFloat(), (c[i * 3 + 1] - camera.y).toFloat(), (c[i * 3 + 2] + bz - camera.z).toFloat())
                    .setUv(IDLE_UV[i * 2], IDLE_UV[i * 2 + 1]).setLight(FULL_BRIGHT).setColor(BACK_COLOR)
            }
        }
        if (!highlighted()) return
        val corners = List(4) { Vec3(c[it * 3], c[it * 3 + 1], c[it * 3 + 2]) }
        for (i in 0 until 4) Gizmos.line(corners[i], corners[(i + 1) % 4], SpringGrabs.HOLD_COLOR, EDGE_WIDTH)
        if (state == State.HOLDING) {
            val start = SpringGrabs.handPoint(Minecraft.getInstance()) ?: return
            SpringGrabs.beam(start, Vec3(p.x, p.y, p.z))
        }
    }

    /** 狙っている間と持っている間の札（GUI の層）。揺れもの・アイテムを掴んでいる間はそちらの札を出すので出さない */
    fun renderLabel(g: GuiGraphicsExtractor) {
        if (SpringGrabs.holding || ItemGrabs.holding) return
        val key = when {
            state == State.HOLDING -> "hud.keshin.mirror_moving"
            hovered -> "hud.keshin.mirror_hold"
            else -> return
        }
        val mc = Minecraft.getInstance()
        if (mc.player == null || mc.gui.screen() != null) return
        SpringGrabs.drawHoldLabel(g, Component.translatable(key))
    }

    fun clear() {
        enabled = false
        panel = null
        dimension = null
        state = State.IDLE
        hovered = false
    }

    fun registerEvents(bus: IEventBus) {
        bus.addListener(InputEvent.MouseButton.Pre::class.java) { e ->
            if (e.button != GLFW.GLFW_MOUSE_BUTTON_LEFT) return@addListener
            when (e.action) {
                GLFW.GLFW_PRESS -> if (state == State.IDLE && hovered && canInteract()) {
                    state = State.PRESSING
                    pressedAt = System.nanoTime()
                    e.isCanceled = true
                }
                // 離したら置く。押したのが短ければ何もしない（どちらもバニラには渡さない）
                GLFW.GLFW_RELEASE -> if (state != State.IDLE) {
                    state = State.IDLE
                    e.isCanceled = true
                }
            }
        }
        bus.addListener(InputEvent.MouseScrollingEvent::class.java) { e ->
            if (state != State.HOLDING || e.scrollDeltaY == 0.0) return@addListener
            e.isCanceled = true
            holdDistance = (holdDistance * SCROLL_STEP.pow(e.scrollDeltaY)).coerceIn(MIN_HOLD, REACH)
        }
        bus.addListener(ExtractBlockOutlineRenderStateEvent::class.java) { e ->
            if (highlighted() || state == State.PRESSING) e.isCanceled = true
        }
        bus.addListener(ClientPlayerNetworkEvent.LoggingOut::class.java) { _ -> clear() }
    }
}
