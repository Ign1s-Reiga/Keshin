package net.reiga7953.keshin.mod.client.mirror

import com.mojang.blaze3d.GpuFormat
import com.mojang.blaze3d.systems.RenderSystem
import net.minecraft.client.Minecraft
import net.minecraft.core.Direction
import net.minecraft.resources.Identifier
import net.minecraft.client.renderer.culling.Frustum
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.AABB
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
 * 鏡（壁ミラーとパーソナルミラー）の映り込みを描く。同時に描く鏡は 1 枚。パーソナルミラーがカメラから見えていて、その前にいればそれを、
 * でなければ、カメラから見えていて前に立っている壁ミラーの中で一番近いもの。
 *
 * 鏡の面について今のカメラを折り返した位置（鏡の奥）に仮のカメラを置き、鏡の向き（部屋の側）を見る。
 * 視野の窓を鏡の四隅にぴったり合わせる（左右・上下が非対称の視野）ので、描いた絵は鏡の面にそのまま貼れる。
 * 描くのは鏡のうち画面に映る部分だけ（[visiblePart]）で、視野の窓をその部分に合わせる。近づいて鏡が画面からはみ出しても、
 * 画面の画素あたりの細かさが変わらない（鏡全体を描くと、描く大きさの上限で細かさが足りなくなり、輪郭がギザギザになっていた）。
 * 手前の切り口が鏡の面になるので、鏡の裏（壁の中）にあるものは映らない。
 * 仮のカメラは左右を反転させずに描き、貼るときの UV で鏡像にする（三角形の表裏が変わらないように）。
 *
 * 映し方は 2 つあり、どの鏡をどの仮のカメラで描くか（[plan]）はどちらも同じ。
 * HQ（設定の hqMirror。初めはオン）は [MirrorPass] が、仮のカメラからワールド（空・地形・生き物・天気）を画面と同じ大きさに描く。
 * LQ（HQ を切ったときと、HQ が失敗したあと）はここで、鏡の前のプレイヤーだけを [OffscreenView] で単色の背景に描く
 */
object WallMirrors {
    /** これより遠い鏡は描かない（m） */
    private const val RANGE = 24.0

    /**
     * 描く大きさは、鏡の映る部分が画面で占める大きさ（画素）の [SUPERSAMPLE] 倍を、この刻みで切り上げる。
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

    /** LQ の映り込みのテクスチャ */
    private val LQ_TEXTURE: Identifier = KeshinMod.id("mirror/wall")
    private var view: OffscreenView? = null

    /** 今のフレームで映り込みを描いた鏡（[MirrorSurface.key]）。なければ null */
    private var activeKey: Any? = null

    /** 今の映り込みのテクスチャ（LQ のものか、[MirrorPass] のもの） */
    var texture: Identifier = LQ_TEXTURE
        private set

    /** このフレームは HQ で描いた */
    private var world = false

    /** 描いた鏡の四隅（[WallMirrorGeometry.corners] の順）の UV。u, v の順に 8 個 */
    val uv = FloatArray(8)

    fun isActive(entityId: Int): Boolean = isActive(entityId as Any)

    fun isActive(key: Any): Boolean = key == activeKey

    /**
     * 1 枚の鏡を描く仮のカメラ。[eye] は鏡の奥の位置、[rotation] はワールドの向きからカメラの向きへの回転（鏡の表の向きを見る）、
     * [left]〜[top] は [near]（鏡の面までの距離）での視野の窓、[width]・[height] は描く大きさ、[uv] は鏡の四隅の UV
     */
    class Plan(
        val surface: MirrorSurface,
        val eye: Vec3,
        val rotation: Matrix4f,
        val left: Float,
        val right: Float,
        val bottom: Float,
        val top: Float,
        val near: Float,
        val width: Int,
        val height: Int,
        val uv: FloatArray,
    )

    /** フレームの初め（GameRenderer.extract の前。[MirrorPass]）。前のフレームの映り込みを使わないようにする */
    fun beginFrame() {
        activeKey = null
        world = false
    }

    /** このフレームの映り込みを、HQ で描いたもの（[MirrorPass]）にする */
    fun useWorld(plan: Plan, worldTexture: Identifier) {
        plan.uv.copyInto(uv)
        texture = worldTexture
        activeKey = plan.surface.key
        world = true
    }

    /** フレームの描画の前（RenderFrameEvent.Pre）に呼ぶ。HQ で描いていなければ、今のフレームのカメラ（extract 済み）でプレイヤーだけを描く（LQ） */
    fun render(partialTick: Float) {
        if (world) return
        activeKey = null
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        val camera = mc.gameRenderer.gameRenderState().levelRenderState.cameraRenderState
        if (!camera.initialized) return
        val p = plan(camera.pos, Matrix4f(camera.projectionMatrix).mul(camera.viewRotationMatrix), camera.cullFrustum, null) ?: return
        val n = p.surface.normal
        val corner = p.surface.corners[0]
        val players: List<Player> = level.players().filter { pl ->
            val toPlayer = pl.position().subtract(corner)
            toPlayer.lengthSqr() < RANGE * RANGE && toPlayer.dot(n) > -0.3
        }
        val v = view ?: OffscreenView("wall mirror").also {
            view = it
            mc.textureManager.register(LQ_TEXTURE, it.texture)
        }
        v.render(p.width, p.height, p.eye, p.rotation, OffscreenView.frustum(p.left, p.right, p.bottom, p.top, p.near, p.near + DEPTH), players, partialTick, BACKGROUND)
        p.uv.copyInto(uv)
        texture = LQ_TEXTURE
        activeKey = p.surface.key
    }

    /**
     * [eye] にあるカメラ（[viewProjection] は投影 × 向き、[frustum] は視錐台）から見て、映り込みを描く鏡を選び、仮のカメラを作る。描く鏡がなければ null。
     * [size]（横・縦）を渡せばその大きさで描き（HQ は画面と同じ大きさ）、なければ鏡の映る部分が画面で占める大きさから決める（LQ）
     */
    fun plan(eye: Vec3, viewProjection: Matrix4f, frustum: Frustum, size: IntArray?): Plan? {
        val level = Minecraft.getInstance().level ?: return null
        fun usable(s: MirrorSurface): Boolean {
            val toEye = eye.subtract(s.corners[0])
            return toEye.dot(s.normal) > 0.02 && frustum.isVisible(s.box)
        }
        val personal = PersonalMirror.surface()?.takeIf { usable(it) && eye.distanceToSqr(it.center) < RANGE * RANGE }
        var mirror: MirrorSurface? = personal
        var best = RANGE * RANGE
        if (mirror == null) {
            for (e in level.entitiesForRendering()) {
                if (e !is WallMirrorEntity) continue
                val s = surface(e)
                val d2 = eye.distanceToSqr(s.center)
                if (d2 >= best || !usable(s)) continue
                mirror = s
                best = d2
            }
        }
        val m = mirror ?: return null

        val n = m.normal
        val corners = m.corners
        val visible = visiblePart(corners, eye, viewProjection) ?: return null
        val distance = eye.subtract(corners[0]).dot(n)
        val virtualEye = eye.subtract(n.scale(2 * distance))
        val rotation = Matrix4f().lookAlong(n.x.toFloat(), n.y.toFloat(), n.z.toFloat(), 0f, 1f, 0f)
        val near = max(distance.toFloat(), 0.05f)
        // 四隅は鏡の面（カメラから −z の距離）にある。近すぎて手前を詰めたときは、その距離に縮める
        fun window(c: Vec3): Pair<Float, Float> {
            val p = rotation.transformPosition(Vector3f(c.subtract(virtualEye).toVector3f()))
            val k = near / -p.z
            return p.x * k to p.y * k
        }
        val xs = FloatArray(4)
        val ys = FloatArray(4)
        for ((i, c) in corners.withIndex()) window(c).let { (x, y) -> xs[i] = x; ys[i] = y }
        val shown = visible.map { window(it) }
        var left = shown.minOf { it.first }
        var right = shown.maxOf { it.first }
        var bottom = shown.minOf { it.second }
        var top = shown.maxOf { it.second }
        if (right - left < 1e-4f || top - bottom < 1e-4f) return null

        val (w, h) = if (size != null) size[0] to size[1] else pixels(visible, eye, viewProjection)
        // 線形補間で窓の外を読まないよう、2 画素ぶん広げる（鏡の外には広げない）
        val marginX = (right - left) / w * 2f
        val marginY = (top - bottom) / h * 2f
        left = max(xs.min(), left - marginX)
        right = minOf(xs.max(), right + marginX)
        bottom = max(ys.min(), bottom - marginY)
        top = minOf(ys.max(), top + marginY)
        // 描画先のテクスチャは上が v = 1（GUI の人物プレビューと同じ）。画面の外に出た隅は 0〜1 の外になる（その部分は見えない）
        val uv = FloatArray(8)
        for (i in 0 until 4) {
            uv[i * 2] = (xs[i] - left) / (right - left)
            uv[i * 2 + 1] = (ys[i] - bottom) / (top - bottom)
        }
        return Plan(m, virtualEye, rotation, left, right, bottom, top, near, w, h, uv)
    }

    /** 壁ミラーの面（鍵はエンティティの番号） */
    private fun surface(e: WallMirrorEntity): MirrorSurface =
        MirrorSurface(e.id, WallMirrorGeometry.corners(e.direction, e.size).map { e.position().add(it) }, normal(e.direction))

    /**
     * 鏡の面のうち、今のカメラの視野の上下左右の 4 面の内側にある部分（ワールドの位置の多角形）。見えなければ null。
     * 四隅をクリップ空間で 1 面ずつ切り取る（Sutherland–Hodgman）。クリップ空間の座標は位置について線形なので、切り口の点は位置で補間してよい
     */
    private fun visiblePart(corners: List<Vec3>, eye: Vec3, m: Matrix4f): List<Vec3>? {
        // x + w ≥ 0、w − x ≥ 0、y + w ≥ 0、w − y ≥ 0
        val planes = listOf(Vector4f(1f, 0f, 0f, 1f), Vector4f(-1f, 0f, 0f, 1f), Vector4f(0f, 1f, 0f, 1f), Vector4f(0f, -1f, 0f, 1f))
        var polygon = corners.map { it.subtract(eye) }
        for (plane in planes) {
            fun side(p: Vec3): Double = plane.dot(m.transform(Vector4f(p.toVector3f(), 1f))).toDouble()
            val clipped = ArrayList<Vec3>(polygon.size + 1)
            for (i in polygon.indices) {
                val a = polygon[i]
                val b = polygon[(i + 1) % polygon.size]
                val sa = side(a)
                val sb = side(b)
                if (sa >= 0) clipped += a
                if ((sa >= 0) != (sb >= 0)) clipped += a.add(b.subtract(a).scale(sa / (sa - sb)))
            }
            polygon = clipped
            if (polygon.size < 3) return null
        }
        return polygon.map { it.add(eye) }
    }

    /**
     * 鏡の映る部分（[visiblePart]）を今のカメラで画面に写したときの、横と縦の画素数の [SUPERSAMPLE] 倍
     */
    private fun pixels(visible: List<Vec3>, eye: Vec3, m: Matrix4f): Pair<Int, Int> {
        val target = Minecraft.getInstance().gameRenderer.mainRenderTarget()
        var minX = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (c in visible) {
            val p = m.transform(Vector4f(c.subtract(eye).toVector3f(), 1f))
            // 切り取った点は画面の端（−1〜1）にある。カメラのすぐ横で w が 0 に近い点は、画面の端にあるとみなす
            val x = if (p.w > 1e-6f) (p.x / p.w).coerceIn(-1f, 1f) else if (p.x >= 0f) 1f else -1f
            val y = if (p.w > 1e-6f) (p.y / p.w).coerceIn(-1f, 1f) else if (p.y >= 0f) 1f else -1f
            minX = minOf(minX, x)
            maxX = maxOf(maxX, x)
            minY = minOf(minY, y)
            maxY = maxOf(maxY, y)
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

/**
 * 映り込みを描く鏡の面。[corners] はワールドの位置で、鏡の前から見て左下・右下・右上・左上の順（表から見て反時計回り）、[normal] は表の向き（水平の単位ベクトル）。
 * [key] はどの鏡かを見分けるもの（壁ミラーならエンティティの番号、パーソナルミラーなら [PersonalMirror]）
 */
class MirrorSurface(val key: Any, val corners: List<Vec3>, val normal: Vec3) {
    val center: Vec3 = corners[0].add(corners[2]).scale(0.5)

    /** カメラの視野で見えるかを確かめる箱。板は厚さがないので少し広げる */
    val box: AABB = AABB(corners[0], corners[2]).minmax(AABB(corners[1], corners[3])).inflate(0.05)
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
