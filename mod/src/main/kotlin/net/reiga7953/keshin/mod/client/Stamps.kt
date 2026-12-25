package net.reiga7953.keshin.mod.client

import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.neoforged.neoforge.client.event.SubmitCustomGeometryEvent
import net.reiga7953.keshin.mod.KeshinMod
import net.reiga7953.keshin.mod.network.ActionKind
import net.reiga7953.keshin.mod.network.AvatarActionC2S
import net.reiga7953.keshin.stamp.StampMotion
import java.util.UUID
import kotlin.math.roundToInt

/**
 * スタンプ（設計書「スタンプ」）。参考動画の「絵文字・ステッカー → スタンプ」と同じ 8 種類を ActionMenu から送ると、
 * 自分の頭の上に 3 秒出て、近くの人（自分を見ているプレイヤー）にも同じものが出る。アバターを着ていなくても出せる。
 * 絵はカメラのほうを向いた板（文字と同じく明るさそのまま）で、出方は core の [StampMotion]。
 * 一人称では自分のスタンプは描かない（頭の上の近くに大きく出てしまうため）。前から見る視点・鏡・VRChat 風カメラには映る
 */
object Stamps {
    /** 番号の順（ActionMenu でも時計回りにこの順に並べる） */
    val KINDS = listOf("smile", "heart", "like", "sparkle", "celebrate", "question", "sleep", "tears")

    /** 板の 1 辺（m。体の大きさを掛ける） */
    private const val SIZE = 0.5f

    /** 目から板の真ん中までの高さ（m。体の大きさを掛ける） */
    private const val ABOVE_EYE = 0.6

    private const val FULL_BRIGHT = 0xF000F0

    private val textures: List<Identifier> = KINDS.map { KeshinMod.id("textures/stamp/$it.png") }

    private class Shown(val kind: Int, val start: Long)

    /** プレイヤー → 出しているスタンプ。新しいものが来たら入れ替える */
    private val shown = HashMap<UUID, Shown>()

    private var lastSent = 0L

    fun label(kind: Int): Component = Component.translatable("stamp.keshin.${KINDS[kind]}")

    /** ActionMenu から。自分の頭の上に出し、サーバーへ送る（サーバーが近くの人へ配る） */
    fun send(kind: Int) {
        val player = Minecraft.getInstance().player ?: return
        if (kind !in KINDS.indices) return
        val now = System.currentTimeMillis()
        if (now - lastSent < ActionKind.STAMP_INTERVAL_MS) return
        lastSent = now
        show(player.uuid, kind)
        ClientNetwork.sendToServer(AvatarActionC2S(ActionKind.STAMP, kind))
        ClientAvatarManager.toast("message.keshin.stamp_sent", label(kind))
    }

    /** そのプレイヤーの頭の上に出す（自分が送ったときと、ほかの人から届いたとき） */
    fun show(player: UUID, kind: Int) {
        if (kind !in KINDS.indices) return
        shown[player] = Shown(kind, System.nanoTime())
    }

    fun clear() {
        shown.clear()
    }

    /** 世界の描画で、プレイヤーを出したあと（SubmitCustomGeometryEvent）。カメラはこの描画のもの（鏡の中ならそのカメラ） */
    fun submit(e: SubmitCustomGeometryEvent) {
        if (shown.isEmpty()) return
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        val camera = e.levelRenderState.cameraRenderState
        val partial = mc.deltaTracker.getGameTimeDeltaPartialTick(false)
        val now = System.nanoTime()
        val it = shown.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            val s = entry.value
            val t = (now - s.start) / 1e9f
            if (!StampMotion.visible(t)) {
                it.remove()
                continue
            }
            val player = level.getPlayerByUUID(entry.key) ?: continue
            if (player === mc.player && !mc.gameRenderer.mainCamera().isDetached) continue
            val scale = player.scale
            val eye = player.getEyePosition(partial)
            val y = eye.y + KeshinCamera.eyeOffset(player) + (ABOVE_EYE + StampMotion.lift(t)) * scale
            val h = SIZE * scale * StampMotion.scale(t) / 2f
            val color = ((StampMotion.alpha(t) * 255).roundToInt() shl 24) or 0xFFFFFF
            val pose = e.poseStack
            pose.pushPose()
            pose.translate(eye.x - camera.pos.x, y - camera.pos.y, eye.z - camera.pos.z)
            // カメラの向きに回すと、板の +x が画面の右、+y が上、表（反時計回り）がカメラを向く
            pose.mulPose(camera.orientation)
            e.submitNodeCollector.submitCustomGeometry(pose, RenderTypes.text(textures[s.kind])) { p, buffer ->
                buffer.addVertex(p, -h, -h, 0f).setUv(0f, 1f).setLight(FULL_BRIGHT).setColor(color)
                buffer.addVertex(p, h, -h, 0f).setUv(1f, 1f).setLight(FULL_BRIGHT).setColor(color)
                buffer.addVertex(p, h, h, 0f).setUv(1f, 0f).setLight(FULL_BRIGHT).setColor(color)
                buffer.addVertex(p, -h, h, 0f).setUv(0f, 0f).setLight(FULL_BRIGHT).setColor(color)
            }
            pose.popPose()
        }
    }
}
