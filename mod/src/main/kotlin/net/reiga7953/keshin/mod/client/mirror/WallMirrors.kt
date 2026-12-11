package net.reiga7953.keshin.mod.client.mirror

import com.mojang.blaze3d.GpuFormat
import com.mojang.blaze3d.systems.RenderSystem
import net.minecraft.client.Minecraft
import net.minecraft.core.Direction
import net.minecraft.resources.Identifier
import net.minecraft.client.renderer.state.level.CameraRenderState
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.Vec3
import net.reiga7953.keshin.mod.KeshinMod
import net.reiga7953.keshin.mod.entity.MirrorSize
import net.reiga7953.keshin.mod.entity.WallMirrorEntity
import org.joml.Matrix4f
import org.joml.Vector3f
import org.joml.Vector4f
import kotlin.math.ceil
import kotlin.math.max

/**
 * 壁ミラーの映り込みを描く。同時に描く鏡は 1 枚で、カメラから見えていて、前に立っている中で一番近いもの。
 *
 * 鏡の面について今のカメラを折り返した位置（鏡の奥）に仮のカメラを置き、鏡の向き（部屋の側）を見る。
 * 視野の窓を鏡の四隅にぴったり合わせる（左右・上下が非対称の視野）ので、描いた絵は鏡の面にそのまま貼れる。
 * 手前の切り口が鏡の面になるので、鏡の裏（壁の中）にあるものは映らない。
 * 仮のカメラは左右を反転させずに描き、貼るときの UV で鏡像にする（三角形の表裏が変わらないように）。
 */
object WallMirrors {
    /** これより遠い鏡は描かない（m） */
    private const val RANGE = 24.0

    /**
     * 描く大きさは、鏡が画面で占める大きさ（画素）の [SUPERSAMPLE] 倍を、この刻みで切り上げる。
     * 刻むのは、近づくたびにテクスチャを作り直さないため。1 辺は [MIN_SIDE]〜[MAX_SIDE]
     */
    private const val STEP = 256
    private const val MIN_SIDE = 256
    private const val MAX_SIDE = 4096

    /** 画面の画素の何倍の細かさで描くか。縮めて貼ると輪郭のギザギザが目立たなくなる（フェイスミラーと同じ） */
    private const val SUPERSAMPLE = 2

    /** 鏡の奥に描く距離（m） */
    private const val DEPTH = 48f
    private val BACKGROUND = Vector4f(0.55f, 0.62f, 0.70f, 1f)

    val TEXTURE: Identifier = KeshinMod.id("mirror/wall")
    private var view: OffscreenView? = null

    /** 今描いている鏡のエンティティ番号。なければ −1 */
    private var activeId = -1

    /** 描いた鏡の四隅（[WallMirrorGeometry.corners] の順）の UV。u, v の順に 8 個 */
    val uv = FloatArray(8)

    fun isActive(entityId: Int): Boolean = entityId == activeId && view?.texture?.ready == true

    /** フレームの描画の前に呼ぶ。今のフレームのカメラ（extract 済み）で描く */
    fun render(partialTick: Float) {
        activeId = -1
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        val camera = mc.gameRenderer.gameRenderState().levelRenderState.cameraRenderState
        if (!camera.initialized) return
        val eye = camera.pos

        var mirror: WallMirrorEntity? = null
        var best = RANGE * RANGE
        for (e in level.entitiesForRendering()) {
            if (e !is WallMirrorEntity) continue
            val n = normal(e.direction)
            val center = e.position().add(WallMirrorGeometry.front(e.direction))
            val toEye = eye.subtract(center)
            if (toEye.dot(n) <= 0.02) continue
            val d2 = toEye.lengthSqr()
            if (d2 >= best || !camera.cullFrustum.isVisible(e.boundingBox)) continue
            mirror = e
            best = d2
        }
        val m = mirror ?: return

        val n = normal(m.direction)
        val corners = WallMirrorGeometry.corners(m.direction, m.size).map { m.position().add(it) }
        val distance = eye.subtract(corners[0]).dot(n)
        val virtualEye = eye.subtract(n.scale(2 * distance))
        val rotation = Matrix4f().lookAlong(n.x.toFloat(), n.y.toFloat(), n.z.toFloat(), 0f, 1f, 0f)
        val near = max(distance.toFloat(), 0.05f)
        val xs = FloatArray(4)
        val ys = FloatArray(4)
        for ((i, c) in corners.withIndex()) {
            val p = rotation.transformPosition(Vector3f(c.subtract(virtualEye).toVector3f()))
            // 四隅は鏡の面（カメラから −z の距離）にある。近すぎて手前を詰めたときは、その距離に縮める
            val k = near / -p.z
            xs[i] = p.x * k
            ys[i] = p.y * k
        }
        val left = xs.min()
        val right = xs.max()
        val bottom = ys.min()
        val top = ys.max()
        if (right - left < 1e-4f || top - bottom < 1e-4f) return

        val (w, h) = pixels(corners, camera)
        val players: List<Player> = level.players().filter { p ->
            val toPlayer = p.position().subtract(corners[0])
            toPlayer.lengthSqr() < RANGE * RANGE && toPlayer.dot(n) > -0.3
        }
        val v = view ?: OffscreenView("wall mirror").also {
            view = it
            mc.textureManager.register(TEXTURE, it.texture)
        }
        v.render(w, h, virtualEye, rotation, OffscreenView.frustum(left, right, bottom, top, near, near + DEPTH), players, partialTick, BACKGROUND)
        // 描画先のテクスチャは上が v = 1（GUI の人物プレビューと同じ）
        for (i in 0 until 4) {
            uv[i * 2] = (xs[i] - left) / (right - left)
            uv[i * 2 + 1] = (ys[i] - bottom) / (top - bottom)
        }
        activeId = m.id
    }

    /**
     * 鏡の四隅を今のカメラで画面に写したときの、横と縦の画素数。カメラの後ろに回り込む隅があれば上限にする
     */
    private fun pixels(corners: List<Vec3>, camera: CameraRenderState): Pair<Int, Int> {
        val target = Minecraft.getInstance().gameRenderer.mainRenderTarget()
        val m = Matrix4f(camera.projectionMatrix).mul(camera.viewRotationMatrix)
        var minX = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (c in corners) {
            val p = m.transform(Vector4f(c.subtract(camera.pos).toVector3f(), 1f))
            if (p.w <= 0.01f) return MAX_SIDE to MAX_SIDE
            minX = minOf(minX, p.x / p.w)
            maxX = maxOf(maxX, p.x / p.w)
            minY = minOf(minY, p.y / p.w)
            maxY = maxOf(maxY, p.y / p.w)
        }
        return side((maxX - minX) / 2f * target.width * SUPERSAMPLE) to side((maxY - minY) / 2f * target.height * SUPERSAMPLE)
    }

    /** GPU が作れる大きさも超えないようにする */
    private val maxSide: Int by lazy {
        val device = RenderSystem.getDevice().deviceInfo.limits().maxTextureSizeForFormat(GpuFormat.RGBA8_UNORM)
        minOf(MAX_SIDE, device)
    }

    private fun side(pixels: Float): Int = (ceil(pixels / STEP).toInt() * STEP).coerceIn(MIN_SIDE, maxSide)

    private fun normal(direction: Direction) = Vec3(direction.stepX.toDouble(), direction.stepY.toDouble(), direction.stepZ.toDouble())
}

/** 壁ミラーの面の形（WallMirrors と WallMirrorRenderer で同じものを使う） */
object WallMirrorGeometry {
    /** エンティティの中心から見た、鏡の面の中心。板の表面より少しだけ前 */
    fun front(direction: Direction): Vec3 {
        val d = WallMirrorEntity.DEPTH / 2.0 + 0.002
        return Vec3(direction.stepX * d, 0.0, direction.stepZ * d)
    }

    /**
     * エンティティの中心から見た、鏡の面の四隅。鏡の前から見て左下・右下・右上・左上の順（表から見て反時計回り）。
     * 右は direction の反時計回りの向き（南向きの鏡なら東）
     */
    fun corners(direction: Direction, size: MirrorSize): List<Vec3> {
        val f = front(direction)
        val right = direction.counterClockWise
        val rx = right.stepX * size.width / 2.0
        val rz = right.stepZ * size.width / 2.0
        val hh = size.height / 2.0
        return listOf(
            Vec3(f.x - rx, -hh, f.z - rz),
            Vec3(f.x + rx, -hh, f.z + rz),
            Vec3(f.x + rx, hh, f.z + rz),
            Vec3(f.x - rx, hh, f.z - rz),
        )
    }
}
