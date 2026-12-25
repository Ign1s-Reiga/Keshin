package net.reiga7953.keshin.mod.client.mirror

import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.resources.Identifier
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.Vec3
import net.reiga7953.keshin.anim.HeadFrame
import net.reiga7953.keshin.mod.KeshinMod
import net.reiga7953.keshin.mod.client.ClientAvatarManager
import net.reiga7953.keshin.mod.client.LoadedAvatar
import net.reiga7953.keshin.mod.client.camera.PhotoCamera
import net.reiga7953.keshin.mod.client.render.AvatarRenderHook
import net.reiga7953.keshin.scale.HeightScale
import org.joml.Matrix4f
import org.joml.Vector3f
import org.joml.Vector4f
import kotlin.math.cos
import kotlin.math.sin
import net.reiga7953.keshin.math.Vec3 as ModelVec3

/**
 * フェイスミラー。顔の前に置いたカメラから自分だけを描き、画面の右下に左右反転して出す。
 * 参考動画と同じく、枠も地も無く（背景は透明）、頭と肩だけが画面に乗る。大きさは画面の高さの [HEIGHT_RATIO]（横幅の [WIDTH_RATIO] まで）。
 * カメラはアバターの頭の骨に付けて、うつむいても見上げても首をかしげても顔の正面から映す（[HeadFrame]）。
 * アバターを着ていなければ視線（上下も含む）に付ける。ActionMenu の「ミラー」で切り替える。
 */
object FaceMirror {
    /** 画面に出す大きさ（1 辺）の、画面の高さと横幅に対する割合（動画の画素で測った）。小さすぎるときは [MIN_SIZE]（GUI の単位） */
    private const val HEIGHT_RATIO = 0.38
    private const val WIDTH_RATIO = 0.22
    private const val MIN_SIZE = 96

    /** 画面の右端からの距離（GUI の単位）。下端にはつける */
    private const val MARGIN_RIGHT = 8

    /** 画面の画素の何倍の細かさで描くか。縮めて出すと輪郭のギザギザが目立たなくなる */
    private const val SUPERSAMPLE = 2

    /** 目からカメラまでの距離（m）。体の大きさ（scale 属性）を掛ける */
    private const val DISTANCE = 0.7

    /** 縦の視野角。0.7 m 先で 0.45 m ほど（顔と肩）が入る */
    private const val FOV = 36f

    /** 顔より前で描く奥行き（m）。うつむいたときに、カメラと顔のあいだに入る胸を描かない */
    private const val FRONT = 0.2

    /** 顔より奥で描く奥行き（m） */
    private const val BACK = 1.5

    /** 背景は透明にする */
    private val BACKGROUND = Vector4f(0f, 0f, 0f, 0f)

    /** 描いたテクスチャの名前。透明な背景に描くので、GUI の人物プレビューと同じく、乗算済みのアルファで重ねる */
    private val TEXTURE: Identifier = KeshinMod.id("mirror/face")

    var enabled = false
        private set
    private var view: OffscreenView? = null

    fun toggle() {
        enabled = !enabled
        if (!enabled) {
            view?.close()
            view = null
            Minecraft.getInstance().textureManager.release(TEXTURE)
        }
        ClientAvatarManager.toast(if (enabled) "message.keshin.face_mirror_on" else "message.keshin.face_mirror_off")
    }

    /** フレームの描画の前に呼ぶ。VRChat 風カメラを開いている間は描かない（動画でも出ていない） */
    fun render(partialTick: Float) {
        if (!enabled || PhotoCamera.active) return
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return
        val pixels = size(mc.window.guiScaledWidth, mc.window.guiScaledHeight) * mc.window.guiScale * SUPERSAMPLE
        val v = view ?: OffscreenView("face mirror").also {
            view = it
            mc.textureManager.register(TEXTURE, it.texture)
        }
        val head = ClientAvatarManager.loaded[player.uuid]?.let { headFrame(it, player, partialTick) } ?: viewFrame(player, partialTick)
        val scale = player.scale.toDouble()
        val camera = head.face.add(head.forward.scale(DISTANCE * scale))
        val f = head.forward
        val u = head.up
        val rotation = Matrix4f().lookAlong(-f.x.toFloat(), -f.y.toFloat(), -f.z.toFloat(), u.x.toFloat(), u.y.toFloat(), u.z.toFloat())
        val projection = OffscreenView.perspective(FOV, 1f, ((DISTANCE - FRONT) * scale).toFloat(), ((DISTANCE + BACK) * scale).toFloat())
        v.render(pixels, pixels, camera, rotation, projection, listOf(player), partialTick, BACKGROUND)
    }

    /** 画面に出す 1 辺（GUI の単位） */
    private fun size(guiWidth: Int, guiHeight: Int): Int =
        minOf(guiHeight * HEIGHT_RATIO, guiWidth * WIDTH_RATIO).toInt().coerceAtLeast(MIN_SIZE)

    /** 顔の位置と、顔の前・上の向き（ワールド） */
    private class Frame(val face: Vec3, val forward: Vec3, val up: Vec3)

    /**
     * アバターの頭の骨から。姿勢はこのフレームの分を先に計算する（同じフレームでもう一度描くときは計算しない）。
     * モデル空間からワールドへは、描くときと同じ置き方（[AvatarRenderHook.applyModelTransform]。泳ぐ・エリトラの体の回し方も含む）で直す
     * （バニラがしゃがみで下げる分は、描くときに打ち消している）
     */
    private fun headFrame(avatar: LoadedAvatar, player: Player, partialTick: Float): Frame? {
        AvatarRenderHook.pose(avatar, player, partialTick)
        val driver = avatar.driver
        val head = HeadFrame.of(avatar.avatar, driver.skinned.skinner, driver.rig, avatar.eyeHeight) ?: return null
        val body = avatar.vanilla.body(player, partialTick)
        val s = HeightScale.avatarRenderScaleForEye(avatar.eyeHeight)
        val feet = player.getPosition(partialTick)
        val face = body.transformPosition(Vector3f(head.face.x * s, head.face.y * s, head.face.z * s))
        fun world(v: ModelVec3) = body.transformDirection(Vector3f(v.x, v.y, v.z)).normalize().let { Vec3(it.x.toDouble(), it.y.toDouble(), it.z.toDouble()) }
        return Frame(feet.add(face.x.toDouble(), face.y.toDouble(), face.z.toDouble()), world(head.forward), world(head.up))
    }

    /** 視線から（アバターを着ていないとき）。Minecraft の向き 0 は +Z（南）で、上下の向きは正で下 */
    private fun viewFrame(player: Player, partialTick: Float): Frame {
        val yaw = Math.toRadians(player.getViewYRot(partialTick).toDouble())
        val pitch = Math.toRadians(player.getViewXRot(partialTick).toDouble())
        val forward = Vec3(-sin(yaw) * cos(pitch), -sin(pitch), cos(yaw) * cos(pitch))
        val up = Vec3(-sin(yaw) * sin(pitch), cos(pitch), cos(yaw) * sin(pitch))
        return Frame(player.getEyePosition(partialTick), forward, up)
    }

    /** HUD に出す */
    fun renderHud(g: GuiGraphicsExtractor) {
        if (!enabled || PhotoCamera.active || Minecraft.getInstance().gui.hud.isHidden) return
        val v = view ?: return
        if (!v.texture.ready) return
        val side = size(g.guiWidth(), g.guiHeight())
        val x1 = g.guiWidth() - MARGIN_RIGHT
        val x0 = x1 - side
        val y1 = g.guiHeight()
        val y0 = y1 - side
        // 鏡なので左右を入れ替える（u は 1 から 0）。描画先のテクスチャは上が v = 1（GUI の人物プレビューと同じ）
        g.blit(RenderPipelines.GUI_TEXTURED_PREMULTIPLIED_ALPHA, TEXTURE, x0, y0, v.width.toFloat(), v.height.toFloat(), x1 - x0, y1 - y0, -v.width, -v.height, v.width, v.height)
    }
}
