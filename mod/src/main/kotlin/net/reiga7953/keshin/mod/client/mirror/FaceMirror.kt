package net.reiga7953.keshin.mod.client.mirror

import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.world.phys.Vec3
import net.reiga7953.keshin.mod.client.ClientAvatarManager
import org.joml.Matrix4f
import org.joml.Vector4f
import kotlin.math.cos
import kotlin.math.sin

/**
 * フェイスミラー。顔の前に置いたカメラから自分だけを描き、画面の右上に左右反転して出す。
 * カメラは視線の水平の向きについて回り、上下の向きには付いていかない。ActionMenu の「ミラー」で切り替える。
 */
object FaceMirror {
    /** 画面に出す大きさ（GUI の単位） */
    private const val SIZE = 160
    private const val MARGIN = 8

    /** 画面の画素の何倍の細かさで描くか。縮めて出すと輪郭のギザギザが目立たなくなる */
    private const val SUPERSAMPLE = 2

    /** 目からカメラまでの距離（m）。体の大きさ（scale 属性）を掛ける */
    private const val DISTANCE = 0.7

    /** 縦の視野角。0.7 m 先で 0.45 m ほど（顔と肩）が入る */
    private const val FOV = 36f
    private val BACKGROUND = Vector4f(0.12f, 0.13f, 0.16f, 1f)

    var enabled = false
        private set
    private var view: OffscreenView? = null

    fun toggle() {
        enabled = !enabled
        if (!enabled) {
            view?.close()
            view = null
        }
        ClientAvatarManager.toast(if (enabled) "message.keshin.face_mirror_on" else "message.keshin.face_mirror_off")
    }

    /** フレームの描画の前に呼ぶ */
    fun render(partialTick: Float) {
        if (!enabled) return
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return
        val pixels = SIZE * mc.window.guiScale * SUPERSAMPLE
        val v = view ?: OffscreenView("face mirror").also { view = it }
        val eye = player.getEyePosition(partialTick)
        val yaw = Math.toRadians(player.getViewYRot(partialTick).toDouble())
        // Minecraft の向き 0 は +Z（南）。前は (−sin, 0, cos)
        val forward = Vec3(-sin(yaw), 0.0, cos(yaw))
        val camera = eye.add(forward.scale(DISTANCE * player.scale))
        val rotation = Matrix4f().lookAlong(-forward.x.toFloat(), 0f, -forward.z.toFloat(), 0f, 1f, 0f)
        val projection = OffscreenView.perspective(FOV, 1f, 0.05f, 8f)
        v.render(pixels, pixels, camera, rotation, projection, listOf(player), partialTick, BACKGROUND)
    }

    /** HUD に出す */
    fun renderHud(g: GuiGraphicsExtractor) {
        if (!enabled || Minecraft.getInstance().gui.hud.isHidden) return
        val v = view ?: return
        val texture = v.view ?: return
        val x1 = g.guiWidth() - MARGIN
        val x0 = x1 - SIZE
        val y0 = MARGIN
        val y1 = y0 + SIZE
        g.fill(x0 - 1, y0 - 1, x1 + 1, y1 + 1, 0xFF000000.toInt())
        // 鏡なので左右を入れ替える。描画先のテクスチャは上が v = 1（GUI の人物プレビューと同じ）
        g.blit(texture, v.sampler, x0, y0, x1, y1, 1f, 0f, 1f, 0f)
    }
}
