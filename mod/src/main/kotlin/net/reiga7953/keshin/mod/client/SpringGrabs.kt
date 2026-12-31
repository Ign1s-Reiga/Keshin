package net.reiga7953.keshin.mod.client

import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.mod.client.camera.PhotoCamera
import net.reiga7953.keshin.mod.client.render.AvatarRenderHook
import net.reiga7953.keshin.mod.network.GrabAction
import net.reiga7953.keshin.mod.network.SpringGrabC2S
import net.reiga7953.keshin.mod.network.SpringGrabS2C
import net.reiga7953.keshin.model.allows
import net.reiga7953.keshin.spring.Placement
import net.reiga7953.keshin.spring.SpringPick
import net.reiga7953.keshin.spring.SpringPose
import net.minecraft.client.CameraType
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.gizmos.GizmoStyle
import net.minecraft.gizmos.Gizmos
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.world.entity.HumanoidArm
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.AABB
import net.neoforged.bus.api.IEventBus
import net.neoforged.neoforge.client.event.InputEvent
import java.util.Locale
import java.util.UUID
import kotlin.math.tan
import net.minecraft.world.phys.Vec3 as WorldVec3

/**
 * 揺れものを掴む（設計書「揺れものの掴む・伸び縮み・ポーズ」）。
 *
 * - G を押している間、押したときに画面の真ん中（カメラの向き）にあった揺れものの骨を掴む。届くのは 10 m までで、ブロックの向こうは掴めない。
 *   掴めるのは、今見えているメッシュを動かす骨だけ（隠れた服などの揺れものは、部品を持つ物体が見えていても掴まない）
 * - 掴んだ点は、カメラから見た奥行きを保ったまま画面の真ん中に付いてくる（VRChat SDK の PhysBoneGrabHelper と同じ。掴んだときの骨の先とのずれは世界の向きのまま足す）
 * - 掴んでいる間に右クリックすると、ポーズして離す（ポーズできない揺れものは、ただ離す）。ホイールは使わない
 * - 一人称のときは自分のアバターは掴まない
 * - バニラは一人称でしか照準を描かないので、前から自分を見る視点（二人称）では G を押している間だけ照準を出す（[renderCrosshair]）。
 *   後ろから見る三人称はバニラと同じく出さない
 * - 自分が掴んでいる間の見せ方は、参考動画（VRCtoMC）でミラーを掴んで動かすときと同じにする:
 *   その揺れもの全体（根元から先までのすべての点と骨の太さ）を水色の線の箱で囲み、手から掴んだ点（画面の真ん中）へ水色の光線を出す（[submitHeld]）。
 *   画面の真ん中の少し上に「〇〇 移動中（離して戻す・右クリックでポーズ）」の札を出す（[renderLabel]）。色と札の置き場所は動画から測った
 * - ポーズした・離した・掴めなかった（いちばん近い骨までの距離）ことはアクションバーに出す
 * - 掴む・動かす・離すはサーバーを通して、持ち主を見ている人へ伝わる。届いた操作は、その揺れものの許可（allowGrabbing・allowPosing）を確かめてから当てる
 * - 落ちているアイテムも同じキーで掴む。押したとき、画面の真ん中の線に沿って近い方（揺れものの骨か、アイテム）を掴む（アイテムは [ItemGrabs]）
 */
object SpringGrabs {
    /** 掴める距離（m） */
    const val REACH = 10.0

    /** 送るのは、前に送った目標からこれより動いたときだけ（持ち主のモデル空間） */
    private const val SEND_EPS = 1e-3f

    /** ほかの人の目標は、届いた位置へこの時間をかけて寄せる（1 tick） */
    private const val REMOTE_BLEND_NANOS = 50_000_000L

    /** 掴んでいる揺れものを囲む箱を、骨の太さの外へさらに広げる幅（m） */
    private const val BOX_MARGIN = 0.02

    /** 掴んでいる間の水色（参考動画でミラーを掴んだときの縁の色。動画の画素で測った） */
    const val HOLD_COLOR = 0xFF55D7E2.toInt()

    /** 光線の芯の色と、まわりの光（動画の光線の画素で測った芯の色と、縁の水色を半透明にしたもの） */
    private const val BEAM_CORE = 0xFFBEF3FF.toInt()
    private const val BEAM_GLOW = 0x8055D7E2.toInt()

    /** 光線の芯と、まわりの光の太さ（Gizmo の線の太さ） */
    private const val BEAM_CORE_WIDTH = 2.5f
    private const val BEAM_GLOW_WIDTH = 7f

    /** 札の地と字の色（動画の札の画素で測った） */
    private const val LABEL_BACK = 0xE01C242C.toInt()
    private const val LABEL_TEXT = 0xFFC8F8F8.toInt()

    /** 札の文字のまわりの余白（GUI の画素） */
    private const val LABEL_PAD_X = 4
    private const val LABEL_PAD_Y = 3

    /** 札の真ん中を、画面の真ん中からどれだけ上に置くか（画面の高さに対する割合。動画では 6.8 %） */
    private const val LABEL_RISE = 0.068f

    /** 一人称で光線が出るところ。画面の上の位置（−1〜1。動画では右下の手のところ、x 0.39・y −0.52）と、カメラからの奥行き（m） */
    private const val HAND_SCREEN_X = 0.39
    private const val HAND_SCREEN_Y = -0.52
    private const val HAND_DEPTH = 0.5

    /** 箱の線（アイテムを掴んだときの箱も同じ） */
    val BOX_STYLE: GizmoStyle = GizmoStyle.stroke(HOLD_COLOR)

    private val CROSSHAIR = Identifier.withDefaultNamespace("hud/crosshair")

    /** 手の持ち物の座標（[net.reiga7953.keshin.anim.ItemAnchors.hand]）を受け取る作業用の配列。描画スレッドだけで使う */
    private val grip = FloatArray(12)

    private class Held(val owner: UUID, val hash: String, val spring: Int, val point: Int, val depth: Double, val offset: WorldVec3, val canPose: Boolean) {
        var target = Vec3.ZERO
        var sent = Vec3.ZERO

        /** 揺れものを囲む箱（世界の座標）と、それを作ったフレーム（[AvatarRenderHook.frame]） */
        var box: AABB? = null
        var boxFrame = -1L
    }

    private class Remote(var from: Vec3, var to: Vec3, var since: Long) {
        fun value(now: Long): Vec3 {
            val t = ((now - since).toFloat() / REMOTE_BLEND_NANOS).coerceIn(0f, 1f)
            return from + (to - from) * t
        }
    }

    private class PendingPose(val hash: String, val poser: UUID, val pose: FloatArray)

    private class Candidate(val owner: UUID, val avatar: LoadedAvatar, val pick: SpringPick, val distance: Double)

    /** 自分が掴んでいるもの */
    private var held: Held? = null
    private var keyWasDown = false

    /** 自分が揺れものを掴んでいるか */
    val holding: Boolean get() = held != null

    /** (持ち主, 揺れもの) → ほかの人が掴んでいる目標 */
    private val remotes = HashMap<Pair<UUID, Int>, Remote>()

    /** 持ち主 → 揺れもの → アバターを読み込む前に届いたポーズ */
    private val pendingPoses = HashMap<UUID, HashMap<Int, PendingPose>>()

    fun tick() {
        val mc = Minecraft.getInstance()
        // VRChat 風カメラを開いている間は掴まない（開いたときに掴んでいれば離す）
        val down = mc.player != null && mc.gui.screen() == null && !PhotoCamera.active && KeshinKeys.GRAB.isDown
        if (down && !keyWasDown) start()
        if (!down && keyWasDown) {
            release(pose = false)
            ItemGrabs.release()
        }
        keyWasDown = down
        val h = held ?: return
        // 持ち主がアバターを変えたか、揺れものが止まって離れたら終わる
        val la = ClientAvatarManager.loaded[h.owner]
        if (la == null || la.hash != h.hash || !la.driver.springs.isGrabbed(h.spring)) {
            held = null
            send(h, GrabAction.RELEASE, h.target)
            ClientAvatarManager.toast("message.keshin.grab.released", name(h))
            return
        }
        if ((h.target - h.sent).length() > SEND_EPS) {
            send(h, GrabAction.MOVE, h.target)
            h.sent = h.target
        }
    }

    /** 揺れものの名前（PhysBone の物体の名前） */
    private fun name(h: Held): String = ClientAvatarManager.loaded[h.owner]?.takeIf { it.hash == h.hash }?.avatar?.springs?.springs?.getOrNull(h.spring)?.name ?: "?"

    /** 前から自分を見る視点（二人称）で G を押している間、画面の真ん中に照準を出す（GUI の層） */
    fun renderCrosshair(g: GuiGraphicsExtractor) {
        val mc = Minecraft.getInstance()
        if (mc.player == null || mc.gui.screen() != null || mc.options.cameraType != CameraType.THIRD_PERSON_FRONT || !KeshinKeys.GRAB.isDown) return
        g.blitSprite(RenderPipelines.CROSSHAIR, CROSSHAIR, (g.guiWidth() - 15) / 2, (g.guiHeight() - 15) / 2, 15, 15)
    }

    /**
     * 自分が掴んでいる間、画面の真ん中の少し上に札を出す（GUI の層）。参考動画でミラーを持っているときの「ミラー移動中（離して設置）」と同じ形で、
     * 暗い地に上下の水色の線、字は薄い水色
     */
    fun renderLabel(g: GuiGraphicsExtractor) {
        val h = held ?: return
        val mc = Minecraft.getInstance()
        if (mc.player == null || mc.gui.screen() != null) return
        val text = Component.translatable(if (h.canPose) "message.keshin.grab.label" else "message.keshin.grab.label_no_pose", name(h))
        drawHoldLabel(g, text)
    }

    /** 参考動画の「ミラー移動中（離して設置）」と同じ形の札を、画面の真ん中の少し上に出す（パーソナルミラーでも使う） */
    fun drawHoldLabel(g: GuiGraphicsExtractor, text: Component) {
        val mc = Minecraft.getInstance()
        val font = mc.font
        val w = font.width(text) + LABEL_PAD_X * 2
        val ht = font.lineHeight + LABEL_PAD_Y * 2
        val cx = g.guiWidth() / 2
        val cy = g.guiHeight() / 2 - (g.guiHeight() * LABEL_RISE).toInt()
        val x0 = cx - w / 2
        val y0 = cy - ht / 2
        g.fill(x0, y0, x0 + w, y0 + ht, LABEL_BACK)
        g.fill(x0, y0, x0 + w, y0 + 1, HOLD_COLOR)
        g.fill(x0, y0 + ht - 1, x0 + w, y0 + ht, HOLD_COLOR)
        g.centeredText(font, text, cx, y0 + LABEL_PAD_Y + 1, LABEL_TEXT)
    }

    /** 掴んでいる間の右クリックは、物を使う代わりにポーズして離す */
    fun registerInputEvents(bus: IEventBus) {
        bus.addListener(InputEvent.InteractionKeyMappingTriggered::class.java) { e ->
            if (held == null || !e.isUseItem || ActionMenuController.menu.isOpen) return@addListener
            release(pose = true)
            e.setSwingHand(false)
            e.isCanceled = true
        }
    }

    private fun start() {
        // 右クリックで拾おうとして寄せている間は、新しく掴まない
        if (ItemGrabs.holding) return
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return
        val level = mc.level ?: return
        val camera = mc.gameRenderer.mainCamera()
        val origin = camera.position()
        val f = camera.forwardVector()
        val dir = WorldVec3(f.x().toDouble(), f.y().toDouble(), f.z().toDouble())
        var reach = REACH
        val hit = level.clip(ClipContext(origin, origin.add(dir.scale(REACH)), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player))
        if (hit.type != HitResult.Type.MISS) reach = hit.location.distanceTo(origin)
        val firstPerson = mc.options.cameraType.isFirstPerson
        val item = ItemGrabs.pick(level, player, origin, dir, reach)
        var best: Candidate? = null
        // 掴めなかったときに出す、いちばん近い骨の太さの外側までの距離（m）
        var nearest = Double.POSITIVE_INFINITY
        for ((id, la) in ClientAvatarManager.loaded) {
            if (id == player.uuid && firstPerson) continue
            if (level.getPlayerByUUID(id) == null) continue
            val where = la.placement ?: continue
            val self = id == player.uuid
            val springs = la.avatar.springs.springs
            val o = toModel(where, origin)
            val d = where.rotation.conjugate().rotate(Vec3(dir.x.toFloat(), dir.y.toFloat(), dir.z.toFloat()))
            val length = (reach / where.scale).toFloat()
            val allowed = { i: Int -> springs[i].allowGrabbing.allows(self) }
            val visible = la.driver.skinned.meshVisible
            val shown = { m: Int -> visible[m] }
            val pick = la.driver.springs.pick(o, d, length, allowed, shown)
            if (pick == null) {
                nearest = minOf(nearest, la.driver.springs.gap(o, d, length, allowed, shown).toDouble() * where.scale)
                continue
            }
            val distance = pick.distance.toDouble() * where.scale
            if (best == null || distance < best.distance) best = Candidate(id, la, pick, distance)
        }
        val b = best
        if (item != null && (b == null || item.distance < b.distance)) {
            ItemGrabs.start(item, origin, dir)
            return
        }
        if (b == null) {
            when {
                nearest.isFinite() -> ClientAvatarManager.toast("message.keshin.grab.missed", String.format(Locale.ROOT, "%.1f", nearest * 100.0))
                firstPerson && ClientAvatarManager.loaded[player.uuid] != null -> ClientAvatarManager.toast("message.keshin.grab.first_person")
                else -> ClientAvatarManager.toast("message.keshin.grab.nothing")
            }
            return
        }
        val where = b.avatar.placement ?: return
        val target = b.pick.at + b.pick.offset
        if (!b.avatar.driver.springs.grab(b.pick.spring, b.pick.point, target)) return
        val depth = toWorld(where, b.pick.at).subtract(origin).dot(dir)
        val canPose = b.avatar.avatar.springs.springs[b.pick.spring].allowPosing.allows(b.owner == player.uuid)
        val h = Held(b.owner, b.avatar.hash, b.pick.spring, b.pick.point, depth, toWorldVector(where, b.pick.offset), canPose)
        h.target = target
        h.sent = target
        held = h
        send(h, GrabAction.GRAB, target)
    }

    /** 離す。[pose] でも、その揺れものがポーズを許さなければただ離す */
    private fun release(pose: Boolean) {
        val h = held ?: return
        held = null
        val la = ClientAvatarManager.loaded[h.owner]
        if (la == null || la.hash != h.hash) {
            send(h, GrabAction.RELEASE, h.target)
            return
        }
        val self = h.owner == Minecraft.getInstance().player?.uuid
        val canPose = pose && la.avatar.springs.springs.getOrNull(h.spring)?.allowPosing?.allows(self) == true
        val shape = la.driver.springs.release(h.spring, canPose)
        if (shape != null) {
            send(h, GrabAction.POSE, h.target, flatten(shape))
            ClientAvatarManager.toast("message.keshin.grab.posed", name(h))
        } else {
            send(h, GrabAction.RELEASE, h.target)
            ClientAvatarManager.toast(if (pose) "message.keshin.grab.cannot_pose" else "message.keshin.grab.released", name(h))
        }
    }

    private fun send(h: Held, action: Int, target: Vec3, pose: FloatArray = FloatArray(0)) {
        // 試し用の NPC はサーバーにいないので送らない
        if (TestNpc.isNpc(h.owner)) return
        ClientNetwork.sendToServer(SpringGrabC2S(h.owner, h.hash, h.spring, action, h.point, target.x, target.y, target.z, pose))
    }

    /**
     * アバターを動かす前に呼ぶ（AvatarRenderHook.pose。[where] はこのフレームの置き方）。
     * 自分が掴んでいる目標を今のカメラに合わせ、ほかの人が掴んでいる目標を届いた位置へ寄せる
     */
    fun beforeUpdate(owner: UUID, la: LoadedAvatar, where: Placement) {
        val h = held
        if (h != null && h.owner == owner && h.hash == la.hash) {
            val camera = Minecraft.getInstance().gameRenderer.mainCamera()
            val f = camera.forwardVector()
            val world = camera.position().add(f.x() * h.depth, f.y() * h.depth, f.z() * h.depth).add(h.offset)
            h.target = toModel(where, world)
            la.driver.springs.moveGrab(h.spring, h.target)
        }
        if (remotes.isEmpty()) return
        val now = System.nanoTime()
        for ((key, r) in remotes) if (key.first == owner) la.driver.springs.moveGrab(key.second, r.value(now))
    }

    /** アバターを動かしたあとに呼ぶ（AvatarRenderHook.pose）。自分が掴んでいる揺れものなら、囲む箱を今の点の位置で作る */
    fun afterUpdate(owner: UUID, la: LoadedAvatar, where: Placement) {
        val h = held ?: return
        if (h.owner != owner || h.hash != la.hash) return
        var minX = Double.POSITIVE_INFINITY
        var minY = Double.POSITIVE_INFINITY
        var minZ = Double.POSITIVE_INFINITY
        var maxX = Double.NEGATIVE_INFINITY
        var maxY = Double.NEGATIVE_INFINITY
        var maxZ = Double.NEGATIVE_INFINITY
        la.driver.springs.forEachPoint(h.spring) { p, radius ->
            val w = toWorld(where, p)
            val e = radius * where.scale + BOX_MARGIN
            minX = minOf(minX, w.x - e)
            minY = minOf(minY, w.y - e)
            minZ = minOf(minZ, w.z - e)
            maxX = maxOf(maxX, w.x + e)
            maxY = maxOf(maxY, w.y + e)
            maxZ = maxOf(maxZ, w.z + e)
        }
        if (minX > maxX) return
        h.box = AABB(minX, minY, minZ, maxX, maxY, maxZ)
        h.boxFrame = AvatarRenderHook.frame
    }

    /**
     * 掴んでいる揺れものを囲む水色の箱と、手から掴んだ点への水色の光線を出す（SubmitCustomGeometryEvent。世界を描くとき、バニラが Gizmo をまとめる直前）。
     * 箱は、このフレームに持ち主のアバターを動かしていなければ（画面の外など）出さない。
     * 光線は、手（[handPoint]）から、カメラの向きに掴んだときの奥行きだけ進んだ点（画面の真ん中）まで。芯の線と、太い半透明の線を重ねて光って見せる
     */
    fun submitHeld() {
        val h = held ?: return
        val box = h.box
        if (box != null && h.boxFrame == AvatarRenderHook.frame) Gizmos.cuboid(box, BOX_STYLE)
        val mc = Minecraft.getInstance()
        val camera = mc.gameRenderer.mainCamera()
        val f = camera.forwardVector()
        val end = camera.position().add(f.x() * h.depth, f.y() * h.depth, f.z() * h.depth)
        val start = handPoint(mc) ?: return
        beam(start, end)
    }

    /** 手から伸びる水色の光線（芯の線と、太い半透明の線を重ねる）。SubmitCustomGeometryEvent の中で呼ぶ（パーソナルミラーでも使う） */
    fun beam(start: WorldVec3, end: WorldVec3) {
        Gizmos.line(start, end, BEAM_GLOW, BEAM_GLOW_WIDTH)
        Gizmos.line(start, end, BEAM_CORE, BEAM_CORE_WIDTH)
    }

    /**
     * 光線が出る手の位置（世界）。一人称は、動画で光線が出ていた画面の右下（[HAND_SCREEN_X]・[HAND_SCREEN_Y]）をカメラから [HAND_DEPTH] の奥行きに置いた点。
     * それ以外の視点は、自分のアバターの利き手の持ち物の位置（このフレームに動かしていれば）。アバターを着ていなければ、バニラの体の利き手のあたり（体の向きで横に 0.35、高さ 0.75 倍）
     */
    fun handPoint(mc: Minecraft): WorldVec3? {
        val player = mc.player ?: return null
        val camera = mc.gameRenderer.mainCamera()
        val right = player.mainArm == HumanoidArm.RIGHT
        if (mc.options.cameraType.isFirstPerson) {
            val f = camera.forwardVector()
            val l = camera.leftVector()
            val u = camera.upVector()
            val t = tan(Math.toRadians(mc.options.fov().get() / 2.0))
            val aspect = mc.window.width.toDouble() / mc.window.height.coerceAtLeast(1)
            val side = (if (right) HAND_SCREEN_X else -HAND_SCREEN_X) * HAND_DEPTH * t * aspect
            val up = HAND_SCREEN_Y * HAND_DEPTH * t
            return camera.position().add(
                f.x() * HAND_DEPTH - l.x() * side + u.x() * up,
                f.y() * HAND_DEPTH - l.y() * side + u.y() * up,
                f.z() * HAND_DEPTH - l.z() * side + u.z() * up,
            )
        }
        val me = ClientAvatarManager.loaded[player.uuid]
        val where = me?.placement
        if (me != null && where != null && me.posedFrame == AvatarRenderHook.frame && me.driver.anchors.hand(me.driver.skinned.skinner, right, grip)) {
            return toWorld(where, Vec3(grip[0], grip[1], grip[2]))
        }
        val partial = mc.deltaTracker.getGameTimeDeltaPartialTick(false)
        val p = player.getPosition(partial)
        val yaw = Math.toRadians(player.getPreciseBodyRotation(partial).toDouble())
        // 体の右（南を向いたとき西）。左利きなら反対
        val s = if (right) 0.35 else -0.35
        return WorldVec3(p.x - Math.cos(yaw) * s * player.scale, p.y + player.bbHeight * 0.75, p.z - Math.sin(yaw) * s * player.scale)
    }

    /** サーバーから届いた、ほかの人の操作 */
    fun onGrab(p: SpringGrabS2C) {
        val me = Minecraft.getInstance().player?.uuid
        if (p.action == GrabAction.DENY) {
            val h = held ?: return
            if (h.owner != p.owner || h.spring != p.spring) return
            held = null
            ClientAvatarManager.loaded[p.owner]?.takeIf { it.hash == h.hash }?.driver?.springs?.release(p.spring, false)
            ClientAvatarManager.toast("message.keshin.grab.taken")
            return
        }
        if (p.grabber == me || p.action !in GrabAction.GRAB..GrabAction.POSE) return
        val key = p.owner to p.spring
        val la = ClientAvatarManager.loaded[p.owner]
        if (la == null || la.hash != p.hash) {
            // まだ読み込んでいなければ、ポーズだけ覚えておく
            when (p.action) {
                GrabAction.POSE -> pendingPoses.getOrPut(p.owner) { HashMap() }[p.spring] = PendingPose(p.hash, p.grabber, p.pose)
                GrabAction.RELEASE -> pendingPoses[p.owner]?.remove(p.spring)
            }
            return
        }
        val spring = la.avatar.springs.springs.getOrNull(p.spring) ?: return
        if (!spring.allowGrabbing.allows(p.grabber == p.owner)) return
        val sim = la.driver.springs
        val target = Vec3(p.x, p.y, p.z)
        val now = System.nanoTime()
        when (p.action) {
            GrabAction.GRAB -> if (sim.grab(p.spring, p.point, target)) remotes[key] = Remote(target, target, now)
            GrabAction.MOVE -> remotes[key]?.let { r ->
                r.from = r.value(now)
                r.to = target
                r.since = now
            }
            GrabAction.RELEASE -> {
                remotes.remove(key)
                sim.release(p.spring, false)
                sim.setPose(p.spring, null)
            }
            GrabAction.POSE -> {
                remotes.remove(key)
                applyPose(la, p.owner, p.spring, p.grabber, p.pose)
            }
        }
    }

    /** アバターを読み込んだ（入れ替えた）。それまでに届いたポーズを当てる */
    fun onLoaded(owner: UUID, la: LoadedAvatar) {
        remotes.keys.removeIf { it.first == owner }
        val pending = pendingPoses.remove(owner) ?: return
        for ((spring, pose) in pending) if (pose.hash == la.hash) applyPose(la, owner, spring, pose.poser, pose.pose)
    }

    /** 持ち主がアバターを変えたか外した */
    fun forget(owner: UUID) {
        remotes.keys.removeIf { it.first == owner }
        pendingPoses.remove(owner)
        if (held?.owner == owner) held = null
    }

    fun clear() {
        remotes.clear()
        pendingPoses.clear()
        held = null
    }

    private fun applyPose(la: LoadedAvatar, owner: UUID, spring: Int, poser: UUID, pose: FloatArray) {
        val sim = la.driver.springs
        sim.release(spring, false)
        val allowed = la.avatar.springs.springs.getOrNull(spring)?.allowPosing?.allows(poser == owner) == true
        sim.setPose(spring, if (allowed) unflatten(pose) else null)
    }

    /** 点ごとに向き 3 つと長さの比 1 つ */
    private fun flatten(pose: SpringPose): FloatArray {
        val out = FloatArray(pose.ratios.size * 4)
        for (i in pose.ratios.indices) {
            val d = pose.directions[i]
            out[i * 4] = d.x
            out[i * 4 + 1] = d.y
            out[i * 4 + 2] = d.z
            out[i * 4 + 3] = pose.ratios[i]
        }
        return out
    }

    private fun unflatten(f: FloatArray): SpringPose {
        val n = f.size / 4
        return SpringPose(Array(n) { Vec3(f[it * 4], f[it * 4 + 1], f[it * 4 + 2]) }, FloatArray(n) { f[it * 4 + 3] })
    }

    /** 世界の点を、アバターのモデル空間へ（[Placement] はモデル → 世界が「平行移動・回転・拡大」） */
    fun toModel(w: Placement, p: WorldVec3): Vec3 =
        w.rotation.conjugate().rotate(Vec3((p.x - w.x).toFloat(), (p.y - w.y).toFloat(), (p.z - w.z).toFloat())) * (1f / w.scale)

    fun toWorld(w: Placement, m: Vec3): WorldVec3 {
        val d = w.rotation.rotate(m * w.scale)
        return WorldVec3(w.x + d.x, w.y + d.y, w.z + d.z)
    }

    private fun toWorldVector(w: Placement, m: Vec3): WorldVec3 {
        val d = w.rotation.rotate(m * w.scale)
        return WorldVec3(d.x.toDouble(), d.y.toDouble(), d.z.toDouble())
    }
}
