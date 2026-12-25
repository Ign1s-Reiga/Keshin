package net.reiga7953.keshin.anim

import net.reiga7953.keshin.format.KeshinLimits
import net.reiga7953.keshin.format.KeshinReader
import net.reiga7953.keshin.gimmick.GimmickRuntime
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.AlphaMode
import net.reiga7953.keshin.model.Avatar
import net.reiga7953.keshin.model.ImageFormat
import net.reiga7953.keshin.scale.HeightScale
import net.reiga7953.keshin.skin.Skinner
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test

/**
 * 一人称の腕（[FirstPersonArm]）の殴る動きを、ゲームを起動せずに絵で確かめる。
 * `./gradlew :core:test --tests "*FirstPersonArmSheetTest*" -Dkeshin.check=<ファイル> -Dkeshin.armOut=<フォルダー>` で走らせ、指定がなければ何もしない。
 * ゲームの一人称と同じ画面（縦の視野 70°・16:9）に右腕を描き、次のものを出す。
 * - `sheet.png`: 殴る進み具合（attackAnim）0〜11/12 の 12 コマを 1 枚に並べたもの
 * - `slow-000.png`〜`slow-029.png`: 殴る 1 回を 30 コマ
 * - `mine-000.png`〜`mine-039.png`: 押しっぱなしで殴りつづけるときの 0.8 秒を 50 fps で 40 コマ。バニラは押しているあいだ毎 tick swing を呼び、
 *   半分（3 tick）過ぎるとやり直すので、attackAnim は 4 tick ごとに 0 → 1/6 → 2/6 → 3/6 と進み、最後の 1 tick で 3/6 から 1 まで進む（getAttackAnim が負の差に 1 を足す）
 * 描くのは、Mod と同じくギミックの最初の状態（初期値で 1 秒流したもの）で見えるメッシュだけで、マテリアルもその状態のもの。指は Mod と同じく手の形（[HandShapes]。ジェスチャー 0 はグー）。
 * アバターの腕はテクスチャの色に正面上からの光で明るさだけを付けて描き、同じ進み具合のバニラの腕（ItemInHandRenderer.renderPlayerArm の箱）を白い線で重ねる。
 * 手首の通り道は点（アバターは黄、バニラの腕の先は白）で出す。肩・肘・手首の位置（カメラの空間）は標準出力に出す。
 * 目の高さは `-Dkeshin.eyeHeight=<m>`（指定がなければ身長の 0.9 倍）、ジェスチャーは `-Dkeshin.armGesture=<0〜7>` で変えられる
 */
class FirstPersonArmSheetTest {
    @Test
    fun drawsThePunch() {
        val path = System.getProperty("keshin.check")?.takeIf { it.isNotEmpty() } ?: return
        val out = System.getProperty("keshin.armOut")?.takeIf { it.isNotEmpty() }?.let { File(it) } ?: return
        out.mkdirs()
        val limits = KeshinLimits.DEFAULT.copy(
            maxFileBytes = Int.MAX_VALUE, maxTriangles = Int.MAX_VALUE, maxVertices = Int.MAX_VALUE, maxModelBytes = Int.MAX_VALUE,
            maxSpringChains = Int.MAX_VALUE, maxColliders = Int.MAX_VALUE, maxTextureMemoryBytes = Long.MAX_VALUE,
        )
        val a = KeshinReader.read(File(path).readBytes(), limits)
        val eye = System.getProperty("keshin.eyeHeight")?.toFloatOrNull() ?: HeightScale.defaultEyeHeight(a.meta.baseHeight)
        val arm = FirstPersonArm.build(a, right = true) ?: error("右腕の骨が無い")
        val skinner = Skinner(a)
        val rig = HumanoidRig(a, skinner)
        var now = 0L
        val hands = HandShapes(a, rig, MotionLibrary.builtIn.withAvatar(a.motions, rig)[MotionSlot.IDLE]) { now }
        hands.set(0, System.getProperty("keshin.armGesture")?.toIntOrNull() ?: 0)
        // 手の形を寄せきってから描く
        now += 1_000_000_000L
        val textures = Textures(a)
        val gimmick = GimmickRuntime(a).also { rt -> repeat(60) { rt.update(1f / 60f) } }
        val pose = { swing: Float -> arm.pose(eye, swing, hands.firstPersonFingers(true), hands.firstPersonFist(true)) }
        println("一人称の腕の絵（${a.meta.name}、目の高さ ${"%.3f".format(eye)} m、三角形 ${arm.parts.sumOf { it.triangleCount }}、腕の長さ ${"%.3f".format(arm.reach)} m）")

        val steps = (0..36).map { it / 36f }
        val wristPath = steps.map { pose(it); arm.wrist }
        val vanillaPath = steps.map { vanillaArm(it).apply(-1f / 16f, 10f / 16f, 0f) }

        fun draw(swing: Float): BufferedImage {
            pose(swing)
            val frame = Frame(W, H)
            for (part in arm.parts) if (gimmick.meshVisible(part.mesh)) frame.part(a, part, gimmick.primitiveMaterial(part.primitive), textures)
            val image = frame.image()
            val g = image.createGraphics()
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.stroke = BasicStroke(1.5f)
            g.color = Color(255, 255, 255, 140)
            val box = vanillaArm(swing)
            val corners = Array(8) { i -> box.apply((if (i and 1 == 0) -3f else 1f) / 16f, (if (i and 2 == 0) -2f else 10f) / 16f, (if (i and 4 == 0) -2f else 2f) / 16f) }
            for (i in 0 until 8) for (bit in intArrayOf(1, 2, 4)) {
                val j = i or bit
                if (j == i) continue
                val p = frame.project(corners[i]) ?: continue
                val q = frame.project(corners[j]) ?: continue
                g.drawLine(p[0].toInt(), p[1].toInt(), q[0].toInt(), q[1].toInt())
            }
            for ((list, color) in listOf(vanillaPath to Color(255, 255, 255), wristPath to Color(255, 220, 40))) {
                g.color = color
                for (v in list) frame.project(v)?.let { g.fillOval(it[0].toInt() - 2, it[1].toInt() - 2, 4, 4) }
            }
            g.color = Color.WHITE
            g.drawLine(W / 2 - 6, H / 2, W / 2 + 6, H / 2)
            g.drawLine(W / 2, H / 2 - 6, W / 2, H / 2 + 6)
            g.font = Font(Font.SANS_SERIF, Font.BOLD, 16)
            g.drawString("attackAnim %.3f".format(swing), 8, 20)
            g.dispose()
            return image
        }

        val sheet = BufferedImage(4 * W, 3 * H, BufferedImage.TYPE_INT_RGB)
        val sg = sheet.createGraphics()
        for (k in 0 until 12) {
            val swing = k / 12f
            sg.drawImage(draw(swing), (k % 4) * W, (k / 4) * H, null)
            println("  ${"%.3f".format(swing)}: 肩 ${point(arm.shoulder)}、肘 ${point(arm.elbow)}、手首 ${point(arm.wrist)}（画面 ${screen(arm.wrist)}）")
        }
        sg.dispose()
        ImageIO.write(sheet, "png", File(out, "sheet.png"))
        for (k in 0 until 30) ImageIO.write(draw(k / 30f), "png", File(out, "slow-%03d.png".format(k)))
        for (k in 0 until 40) {
            val c = (k * 20f / 50f) % 4f
            ImageIO.write(draw(if (c < 3f) c / 6f else 0.5f + (c - 3f) * 0.5f), "png", File(out, "mine-%03d.png".format(k)))
        }
        println("  出した: ${out.absolutePath}")
    }

    /** バニラの素手の右腕（ItemInHandRenderer.renderPlayerArm と AvatarRenderer.renderHand）の、腕のモデルのピクセルからカメラの空間（ブロック）への変換 */
    private fun vanillaArm(swing: Float): M4 {
        val sq = sqrt(swing)
        val pi = PI.toFloat()
        val xs = -0.3f * sin(sq * pi)
        val ys = 0.4f * sin(sq * 2f * pi)
        val zs = -0.4f * sin(swing * pi)
        val zr = sin(swing * swing * pi)
        val yr = sin(sq * pi)
        return M4().translate(xs + 0.64f, ys - 0.6f, zs - 0.72f).rotY(45f).rotY(yr * 70f).rotZ(zr * -20f)
            .translate(-1f, 3.6f, 3.5f).rotZ(120f).rotX(200f).rotY(-135f).translate(5.6f, 0f, 0f)
            .translate(-5f / 16f, 2f / 16f, 0f).rotZ(Math.toDegrees(0.1).toFloat())
    }

    private fun point(v: Vec3) = "(%.3f, %.3f, %.3f)".format(v.x, v.y, v.z)

    private fun screen(v: Vec3): String {
        val t = tan(Math.toRadians(35.0)).toFloat()
        return "%.2f, %.2f".format(v.x / -v.z / t / (16f / 9f), v.y / -v.z / t)
    }

    /** 行優先の 4×4 行列。掛けるたびに右から掛ける（PoseStack と同じ） */
    private class M4(val m: FloatArray = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)) {
        fun mul(o: FloatArray): M4 {
            val r = FloatArray(16)
            for (i in 0 until 4) for (j in 0 until 4) {
                var s = 0f
                for (k in 0 until 4) s += m[i * 4 + k] * o[k * 4 + j]
                r[i * 4 + j] = s
            }
            return M4(r)
        }

        fun translate(x: Float, y: Float, z: Float) = mul(floatArrayOf(1f, 0f, 0f, x, 0f, 1f, 0f, y, 0f, 0f, 1f, z, 0f, 0f, 0f, 1f))

        fun rotX(deg: Float): M4 {
            val c = cos(Math.toRadians(deg.toDouble())).toFloat()
            val s = sin(Math.toRadians(deg.toDouble())).toFloat()
            return mul(floatArrayOf(1f, 0f, 0f, 0f, 0f, c, -s, 0f, 0f, s, c, 0f, 0f, 0f, 0f, 1f))
        }

        fun rotY(deg: Float): M4 {
            val c = cos(Math.toRadians(deg.toDouble())).toFloat()
            val s = sin(Math.toRadians(deg.toDouble())).toFloat()
            return mul(floatArrayOf(c, 0f, s, 0f, 0f, 1f, 0f, 0f, -s, 0f, c, 0f, 0f, 0f, 0f, 1f))
        }

        fun rotZ(deg: Float): M4 {
            val c = cos(Math.toRadians(deg.toDouble())).toFloat()
            val s = sin(Math.toRadians(deg.toDouble())).toFloat()
            return mul(floatArrayOf(c, -s, 0f, 0f, s, c, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f))
        }

        fun apply(x: Float, y: Float, z: Float) = Vec3(
            m[0] * x + m[1] * y + m[2] * z + m[3],
            m[4] * x + m[5] * y + m[6] * z + m[7],
            m[8] * x + m[9] * y + m[10] * z + m[11],
        )
    }

    /** マテリアルの画像を ARGB に展開したもの（JPEG の透明度は別の PNG から入れる） */
    private class Textures(private val avatar: Avatar) {
        class Texture(val w: Int, val h: Int, val argb: IntArray) {
            fun sample(u: Float, v: Float): Int {
                val x = ((u - floor(u)) * w).toInt().coerceIn(0, w - 1)
                val y = ((v - floor(v)) * h).toInt().coerceIn(0, h - 1)
                return argb[y * w + x]
            }
        }

        private val cache = HashMap<Int, Texture?>()

        operator fun get(index: Int): Texture? = cache.getOrPut(index) {
            val image = avatar.images.getOrNull(index) ?: return@getOrPut null
            val bi = ImageIO.read(ByteArrayInputStream(image.bytes)) ?: return@getOrPut null
            val argb = bi.getRGB(0, 0, bi.width, bi.height, null, 0, bi.width)
            val alpha = image.alpha?.let { ImageIO.read(ByteArrayInputStream(it)) }
            if (image.format == ImageFormat.JPEG && alpha != null && alpha.width == bi.width && alpha.height == bi.height) {
                for (y in 0 until bi.height) for (x in 0 until bi.width) {
                    val i = y * bi.width + x
                    argb[i] = (argb[i] and 0xFFFFFF) or ((alpha.getRGB(x, y) and 0xFF) shl 24)
                }
            }
            Texture(bi.width, bi.height, argb)
        }
    }

    /** 奥行きを比べて三角形を塗る画面。カメラの空間（+X が右、+Y が上、−Z が前）を、縦の視野 70° で映す */
    private class Frame(val w: Int, val h: Int) {
        private val color = IntArray(w * h) { i -> if (i / w < h / 2) 0x86A7CF else 0x6B8F5A }
        private val depth = FloatArray(w * h)
        private val f = 1f / tan(Math.toRadians(35.0)).toFloat()
        private val aspect = w.toFloat() / h

        /** 画面の位置と 1/奥行き。目より手前（0.01 未満）なら null */
        fun project(p: Vec3): FloatArray? {
            if (p.z > -NEAR) return null
            val iw = 1f / -p.z
            return floatArrayOf((p.x * iw * f / aspect + 1f) * 0.5f * w, (1f - p.y * iw * f) * 0.5f * h, iw)
        }

        fun part(a: Avatar, part: FirstPersonArm.Part, materialIndex: Int, textures: Textures) {
            val material = a.materials.getOrNull(materialIndex)
            val texture = material?.image?.takeIf { it >= 0 }?.let { textures[it] }
            val base = material?.baseColor ?: floatArrayOf(1f, 1f, 1f, 1f)
            val cutout = material != null && material.alphaMode != AlphaMode.OPAQUE
            val doubleSided = material?.doubleSided == true
            val p = part.positions
            val n = part.normals
            val t = part.uvs
            val idx = part.indices
            for (tri in 0 until idx.size / 3) {
                val v = IntArray(3) { idx[tri * 3 + it] }
                val s0 = project(Vec3(p[v[0] * 3], p[v[0] * 3 + 1], p[v[0] * 3 + 2])) ?: continue
                val s1 = project(Vec3(p[v[1] * 3], p[v[1] * 3 + 1], p[v[1] * 3 + 2])) ?: continue
                val s2 = project(Vec3(p[v[2] * 3], p[v[2] * 3 + 1], p[v[2] * 3 + 2])) ?: continue
                val area = (s1[0] - s0[0]) * (s2[1] - s0[1]) - (s2[0] - s0[0]) * (s1[1] - s0[1])
                if (abs(area) < 1e-6f) continue
                // 画面は y が下向きなので、表（カメラの空間で反時計回り）は面積が負
                val front = area < 0f
                if (!front && !doubleSided) continue
                val x0 = max(0, floor(min(s0[0], min(s1[0], s2[0]))).toInt())
                val x1 = min(w - 1, max(s0[0], max(s1[0], s2[0])).toInt())
                val y0 = max(0, floor(min(s0[1], min(s1[1], s2[1]))).toInt())
                val y1 = min(h - 1, max(s0[1], max(s1[1], s2[1])).toInt())
                for (py in y0..y1) for (px in x0..x1) {
                    val cx = px + 0.5f
                    val cy = py + 0.5f
                    val w0 = ((s1[0] - cx) * (s2[1] - cy) - (s2[0] - cx) * (s1[1] - cy)) / area
                    val w1 = ((s2[0] - cx) * (s0[1] - cy) - (s0[0] - cx) * (s2[1] - cy)) / area
                    val w2 = 1f - w0 - w1
                    if (w0 < 0f || w1 < 0f || w2 < 0f) continue
                    val iw = w0 * s0[2] + w1 * s1[2] + w2 * s2[2]
                    val i = py * w + px
                    if (iw <= depth[i]) continue
                    var texel = -1
                    if (texture != null) {
                        val u = (w0 * t[v[0] * 2] * s0[2] + w1 * t[v[1] * 2] * s1[2] + w2 * t[v[2] * 2] * s2[2]) / iw
                        val vv = (w0 * t[v[0] * 2 + 1] * s0[2] + w1 * t[v[1] * 2 + 1] * s1[2] + w2 * t[v[2] * 2 + 1] * s2[2]) / iw
                        texel = texture.sample(u, vv)
                    }
                    if (cutout && (texel ushr 24) * base[3] < 128f) continue
                    var nx = w0 * n[v[0] * 3] + w1 * n[v[1] * 3] + w2 * n[v[2] * 3]
                    var ny = w0 * n[v[0] * 3 + 1] + w1 * n[v[1] * 3 + 1] + w2 * n[v[2] * 3 + 1]
                    var nz = w0 * n[v[0] * 3 + 2] + w1 * n[v[1] * 3 + 2] + w2 * n[v[2] * 3 + 2]
                    val len = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-6f)
                    nx /= len; ny /= len; nz /= len
                    if (!front) { nx = -nx; ny = -ny; nz = -nz }
                    val light = 0.5f + 0.5f * max(0f, nx * LX + ny * LY + nz * LZ)
                    fun channel(c: Int, k: Int) = (c * base[k].coerceAtLeast(0f).pow(1f / 2.2f) * light).toInt().coerceIn(0, 255)
                    val r = channel((texel shr 16) and 0xFF, 0)
                    val g = channel((texel shr 8) and 0xFF, 1)
                    val b = channel(texel and 0xFF, 2)
                    depth[i] = iw
                    color[i] = (r shl 16) or (g shl 8) or b
                }
            }
        }

        fun image(): BufferedImage = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB).also { it.setRGB(0, 0, w, h, color, 0, w) }

        companion object {
            const val NEAR = 0.01f

            /** 光の向き（カメラの空間。上と手前から） */
            private val L = Vec3(-0.25f, 0.85f, 0.45f).normalized()
            val LX = L.x
            val LY = L.y
            val LZ = L.z
        }
    }

    companion object {
        private const val W = 480
        private const val H = 270
    }
}
