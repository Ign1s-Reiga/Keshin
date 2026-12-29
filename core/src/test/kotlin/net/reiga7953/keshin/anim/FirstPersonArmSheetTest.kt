package net.reiga7953.keshin.anim

import net.reiga7953.keshin.format.KeshinLimits
import net.reiga7953.keshin.format.KeshinReader
import net.reiga7953.keshin.avatar.AvatarDriver
import net.reiga7953.keshin.avatar.BuiltinInput
import net.reiga7953.keshin.gimmick.GimmickRuntime
import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.math.Mat4
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.AlphaMode
import net.reiga7953.keshin.model.Avatar
import net.reiga7953.keshin.model.ImageFormat
import net.reiga7953.keshin.scale.HeightScale
import net.reiga7953.keshin.skin.BodyParts
import net.reiga7953.keshin.skin.Skinner
import net.reiga7953.keshin.skin.VertexSink
import net.reiga7953.keshin.spring.Placement
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipFile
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

    /**
     * 道具を持っているときの一人称を描く（`-Dkeshin.toolOut=<フォルダー> -Dkeshin.mcJar=<Minecraft の jar>`、道具は `-Dkeshin.toolItem=<名前>`。初期値は diamond_pickaxe）。
     * 道具はバニラと同じ置き方（ItemInHandRenderer の applyItemArmTransform と swingArm、item/handheld の firstperson_righthand・firstperson_lefthand を ItemTransform.apply で置いたもの）で、
     * 絵から作った厚みのある形（item/generated と同じ）で描く。手は [FirstPersonArm.holdItem] で柄を握らせる。
     * `tool-right/`・`tool-left/` に、殴る 1 回の 30 コマ（`slow-*.png`）と押しっぱなしの 40 コマ（`mine-*.png`）を出し、手首の曲がりと前腕のひねり、
     * 細かい刻みで振ったときの、1 刻みで肘が画面の上で動く角度のいちばん大きいところを書く
     */
    @Test
    fun drawsTheTool() {
        val path = System.getProperty("keshin.check")?.takeIf { it.isNotEmpty() } ?: return
        val root = System.getProperty("keshin.toolOut")?.takeIf { it.isNotEmpty() }?.let { File(it) } ?: return
        val jar = System.getProperty("keshin.mcJar")?.takeIf { it.isNotEmpty() }?.let { File(it) } ?: return
        val itemName = System.getProperty("keshin.toolItem") ?: "diamond_pickaxe"
        val limits = KeshinLimits.DEFAULT.copy(
            maxFileBytes = Int.MAX_VALUE, maxTriangles = Int.MAX_VALUE, maxVertices = Int.MAX_VALUE, maxModelBytes = Int.MAX_VALUE,
            maxSpringChains = Int.MAX_VALUE, maxColliders = Int.MAX_VALUE, maxTextureMemoryBytes = Long.MAX_VALUE,
        )
        val a = KeshinReader.read(File(path).readBytes(), limits)
        val eye = System.getProperty("keshin.eyeHeight")?.toFloatOrNull() ?: HeightScale.defaultEyeHeight(a.meta.baseHeight)
        val arms = mapOf(true to (FirstPersonArm.build(a, right = true) ?: error("右腕の骨が無い")), false to (FirstPersonArm.build(a, right = false) ?: error("左腕の骨が無い")))
        val rig = HumanoidRig(a, Skinner(a))
        var now = 0L
        val hands = HandShapes(a, rig, MotionLibrary.builtIn.withAvatar(a.motions, rig)[MotionSlot.IDLE]) { now }
        hands.set(0, 0)
        hands.setHolding(leftHolding = true, rightHolding = true)
        now += 1_000_000_000L
        val textures = Textures(a)
        val gimmick = GimmickRuntime(a).also { rt -> repeat(60) { rt.update(1f / 60f) } }
        val sprite = ZipFile(jar).use { z -> ImageIO.read(z.getInputStream(z.getEntry("assets/minecraft/textures/item/$itemName.png"))) }
        val quads = itemQuads(sprite)

        val s = HeightScale.avatarRenderScaleForEye(eye)
        println("道具 $itemName: s ${"%.3f".format(s)}")

        // item/handheld の一人称の置き方。左手は ItemTransform.apply が translation の x と rotation の y・z を反転して使う（左手の欄は [0, 90, -25] なので、回し方は右手と同じになる）
        fun model(right: Boolean) = M4().translate((if (right) 1.13f else -1.13f) / 16f, 3.2f / 16f, 1.13f / 16f).rotY(-90f).rotZ(25f).scale(0.68f).translate(-0.5f, -0.5f, -0.5f)
        fun itemAt(swing: Float, right: Boolean) = vanillaToolFrame(swing, right).mul(model(right).m)
        fun holdWith(item: M4, right: Boolean) = arms.getValue(right).holdItem(eye, item.toMat4(), s, hands.firstPersonFingers(right))

        fun draw(swing: Float, right: Boolean): BufferedImage {
            val item = itemAt(swing, right)
            val arm = arms.getValue(right)
            val frame = Frame(W, H)
            holdWith(item, right)
            for (part in arm.parts) if (gimmick.meshVisible(part.mesh)) frame.part(a, part, gimmick.primitiveMaterial(part.primitive), textures)
            val rot = rot3(item)
            for (q in quads) {
                val c = q.corners.map { item.apply(it.x, it.y, it.z) * (1f / s) }
                val n = apply3(rot, q.normal).normalized()
                frame.flat(c[0], c[1], c[2], n, q.argb)
                frame.flat(c[0], c[2], c[3], n, q.argb)
            }
            val image = frame.image()
            val gr = image.createGraphics()
            gr.color = Color.WHITE
            gr.drawLine(W / 2 - 6, H / 2, W / 2 + 6, H / 2)
            gr.drawLine(W / 2, H / 2 - 6, W / 2, H / 2 + 6)
            gr.font = Font(Font.SANS_SERIF, Font.BOLD, 16)
            gr.drawString("${if (right) "right" else "left"} attackAnim %.3f".format(swing), 8, 20)
            gr.dispose()
            return image
        }

        fun deg(r: Float) = "%4.0f°".format(Math.toDegrees(r.toDouble()))
        fun mineSwing(k2: Int): Float {
            val c = (k2 * 20f / 50f) % 4f
            return if (c < 3f) c / 6f else 0.5f + (c - 3f) * 0.5f
        }

        for (right in listOf(true, false)) {
            val name = if (right) "right" else "left"
            val arm = arms.getValue(right)
            val out = File(root, "tool-$name").also { it.mkdirs() }
            for (k2 in 0 until 30) ImageIO.write(draw(k2 / 30f, right), "png", File(out, "slow-%03d.png".format(k2)))
            for (k2 in 0 until 40) ImageIO.write(draw(mineSwing(k2), right), "png", File(out, "mine-%03d.png".format(k2)))
            println("  $name（手首の曲がり〔手のひらの側・親指の側〕・前腕のひねり）:")
            for (k2 in 0 until 30 step 2) {
                holdWith(itemAt(k2 / 30f, right), right)
                println("    ${"%.3f".format(k2 / 30f)}: ${deg(arm.heldWristBend)}〔${deg(arm.heldFlex)} ${deg(arm.heldDeviation)}〕 ${deg(arm.heldTwist)}  肘 ${point(arm.elbow)}、手首 ${point(arm.wrist)}（画面 ${screen(arm.wrist)}）")
            }
            var maxBend = 0f
            var maxDeviation = 0f
            var maxTwist = 0f
            for (k2 in 0 until 40) {
                holdWith(itemAt(mineSwing(k2), right), right)
                maxBend = max(maxBend, arm.heldWristBend)
                maxDeviation = max(maxDeviation, abs(arm.heldDeviation))
                maxTwist = max(maxTwist, abs(arm.heldTwist))
            }
            println("    掘りつづけるあいだの最大: 曲がり ${deg(maxBend)}（親指・小指の側 ${deg(maxDeviation)}）、ひねり ${deg(maxTwist)}")
            // 細かい刻みで振り、1 刻みで肘と拳が目から見て動く角度を比べる（目を中心に大きさを変えても、目から見た向きは変わらない）
            var lastElbow: Vec3? = null
            var lastFist: Vec3? = null
            var jump = 0f
            var jumpAt = 0f
            var fistThen = 0f
            for (k2 in 0..1000) {
                holdWith(itemAt(k2 / 1000f, right), right)
                val e = arm.elbow.normalized()
                val f = arm.heldFist.normalized()
                val pe = lastElbow
                val pf = lastFist
                if (pe != null && pf != null) {
                    val d = kotlin.math.acos(e.dot(pe).coerceIn(-1f, 1f))
                    if (d > jump) { jump = d; jumpAt = k2 / 1000f; fistThen = kotlin.math.acos(f.dot(pf).coerceIn(-1f, 1f)) }
                }
                lastElbow = e
                lastFist = f
            }
            println("    1/1000 刻みで肘がいちばん動いたところ: attackAnim ${"%.3f".format(jumpAt)} で ${"%.2f".format(Math.toDegrees(jump.toDouble()))}°（そのとき拳は ${"%.2f".format(Math.toDegrees(fistThen.toDouble()))}°）")
        }
        println("  出した: ${root.absolutePath}")
    }

    /** バニラの一人称の、振る持ち物（WHACK）を置く変換（applyItemArmTransform と swingArm。持ち替えなし）。[right] が false なら左手（invert = −1） */
    private fun vanillaToolFrame(attack: Float, right: Boolean = true): M4 {
        val i = if (right) 1f else -1f
        val sq = sqrt(attack)
        val pi = PI.toFloat()
        return M4().translate(i * 0.56f, -0.52f, -0.72f)
            .translate(i * -0.4f * sin(sq * pi), 0.2f * sin(sq * 2f * pi), -0.2f * sin(attack * pi))
            .rotY(i * (45f + sin(attack * attack * pi) * -20f)).rotZ(i * sin(sq * pi) * -20f).rotX(sin(sq * pi) * -80f).rotY(i * -45f)
    }

    /**
     * 三人称で柄のある持ち物を持ったとき、柄の線が拳の穴の真ん中からどれだけ離れているか（`-Dkeshin.check=<.keshin>`）。手は持ち物を持ったときのグーにする。
     * 持ち物はバニラの ItemInHandLayer の置き方（[ItemAnchors.hand] の座標に、モデルの大きさ 0.9375 をアバターを描く倍率で割った大きさで、item/handheld の thirdperson_righthand・lefthand）。
     * ずらす前と、[ItemAnchors.handleShift] でずらしたあとの、柄の線と拳の穴の真ん中の距離、柄の線と拳の穴の向き（人差し指の付け根から小指の付け根へ）の角度を書く
     */
    @Test
    fun measuresTheThirdPersonGrip() {
        val path = System.getProperty("keshin.check")?.takeIf { it.isNotEmpty() } ?: return
        val limits = KeshinLimits.DEFAULT.copy(
            maxFileBytes = Int.MAX_VALUE, maxTriangles = Int.MAX_VALUE, maxVertices = Int.MAX_VALUE, maxModelBytes = Int.MAX_VALUE,
            maxSpringChains = Int.MAX_VALUE, maxColliders = Int.MAX_VALUE, maxTextureMemoryBytes = Long.MAX_VALUE,
        )
        val a = KeshinReader.read(File(path).readBytes(), limits)
        val eye = System.getProperty("keshin.eyeHeight")?.toFloatOrNull() ?: HeightScale.defaultEyeHeight(a.meta.baseHeight)
        val skinner = Skinner(a)
        val rig = HumanoidRig(a, skinner)
        var now = 0L
        val hands = HandShapes(a, rig, MotionLibrary.builtIn.withAvatar(a.motions, rig)[MotionSlot.IDLE]) { now }
        hands.set(0, 0)
        hands.setHolding(leftHolding = true, rightHolding = true)
        now += 1_000_000_000L
        skinner.resetToRest()
        hands.apply(skinner)
        skinner.update()
        val anchors = ItemAnchors(a, rig)
        val k = 0.9375f / HeightScale.avatarRenderScaleForEye(eye)
        val third = M4().translate(0f, 4f / 16f, 0.5f / 16f).rotY(-90f).rotZ(55f).scale(0.85f).translate(-0.5f, -0.5f, -0.5f).toMat4()
        fun deg(r: Float) = "%.1f°".format(Math.toDegrees(r.toDouble()))
        fun cm(v: Float) = "%.2f cm".format(v * 100f)
        for (right in listOf(true, false)) {
            val g = FloatArray(12)
            if (!anchors.hand(skinner, right, g)) continue
            val frame = Mat4(floatArrayOf(g[3], g[4], g[5], 0f, g[6], g[7], g[8], 0f, g[9], g[10], g[11], 0f, g[0], g[1], g[2], 1f))
            val sprite = frame * Mat4.fromTRS(Vec3.ZERO, net.reiga7953.keshin.math.Quat.IDENTITY, Vec3(k, k, k)) * third
            val fist = anchors.fist(skinner, right)!!
            fun at(b: HumanBone) = a.humanoid[b].takeIf { it >= 0 }?.let { skinner.globals[it].translation() }
            val index = at(if (right) HumanBone.RIGHT_INDEX_PROXIMAL else HumanBone.LEFT_INDEX_PROXIMAL)
            val little = at(if (right) HumanBone.RIGHT_LITTLE_PROXIMAL else HumanBone.LEFT_LITTLE_PROXIMAL)
            val p0 = sprite.transformPoint(Vec3(0f, 0f, 0.5f))
            val along = sprite.transformPoint(Vec3(1f, 1f, 0.5f)) - p0
            val dir = along.normalized()
            val rel = fist - p0
            val t = rel.dot(dir) / along.length()
            val off = (rel - dir * rel.dot(dir)).length()
            val shift = anchors.handleShift(skinner, right, sprite, FirstPersonArm.GRIP_UV)!!
            val moved = sprite.transformPoint(Vec3(FirstPersonArm.GRIP_UV, FirstPersonArm.GRIP_UV, 0.5f)) + shift
            val angle = if (index != null && little != null) deg(kotlin.math.acos(kotlin.math.abs((little - index).normalized().dot(dir)).coerceAtMost(1f))) else "（指の骨が無い）"
            println("三人称 ${if (right) "右手" else "左手"}: ずらす前は柄の線と拳の穴の真ん中が ${cm(off)} 離れている（いちばん近いのは絵の対角線の ${"%.2f".format(t)} の所）。" +
                "ずらす量 ${cm(shift.length())}、ずらしたあとの握る点と拳の穴の真ん中の差 ${cm((moved - fist).length())}。柄と拳の穴の向きの角度 $angle")
        }
    }

    /**
     * ベッドで寝ているアバターを描く（`-Dkeshin.check=<.keshin> -Dkeshin.sleepOut=<フォルダー>`）。
     * 姿勢はゲームと同じ [AvatarDriver]（寝るモーション・手の形・ギミック・揺れもの・コンストレイント）で作る。置き方は mod の VanillaBody と同じ式で、
     * ベッドの向きの逆へ（立ったときの目の高さ 1.62 − 0.1）ずらし、Ry(ベッドの向き)·Rz(90°)·Ry(90°) で横にする（ベッドは南向き＝頭が +Z、プレイヤーの位置が原点で、
     * 頭の側のブロックの真ん中・ベッドのブロックの底から 0.6875 上）。揺れものの置き方（重力の向き）もゲームと同じく、その行列から作る。
     * 体の高さも mod と同じく、胴と頭・腕と脚の付け根のいちばん低いところ（[AvatarDriver.lowestTrunk]）をベッドの上の面に合わせる。
     * `sleep-side.png`（顔の側から）・`sleep-close.png`（顔の側から近く）・`sleep-back.png`（背中の側から）・`sleep-top.png`（上から）・
     * `sleep-nobed.png`（ベッドを消して真横から。赤い線がベッドの上の面の高さ）と、比べるための立った姿の `sleep-before.png` を出し、
     * 部位ごとのベッドの上の面からの高さと、体の横の広がりを書き出す
     */
    @Test
    fun drawsSleeping() {
        val out = System.getProperty("keshin.sleepOut")?.takeIf { it.isNotEmpty() }?.let { File(it) } ?: return
        val stage = Stage.load(out) ?: return
        val deg90 = (PI / 2).toFloat()
        val yAxis = Vec3(0f, 1f, 0f)
        val zAxis = Vec3(0f, 0f, 1f)

        // 寝ている（南向きのベッド）と、直す前（立ったまま。体の向きは南）
        val lyingAt = stage.place(Vec3(0f, 0f, -(1.62f - 0.1f)), Quat.axisAngle(yAxis, deg90) * Quat.axisAngle(zAxis, deg90) * Quat.axisAngle(yAxis, deg90))
        val lying = stage.driver()
        stage.run(lying, MotionInput(onGround = true, sleeping = true), lyingAt, 60)
        val sleeping = stage.meshes(lying, lyingAt)
        val standing = stage.driver().let { d -> stage.run(d, MotionInput(onGround = true), stage.place(Vec3.ZERO, Quat.IDENTITY), 60); stage.meshes(d, stage.place(Vec3.ZERO, Quat.IDENTITY)) }

        // ベッド（頭の側のブロックの真ん中が原点。底は −0.6875、上の面は −0.125）と床。バニラのベッドの枕は絵だけで高さが無いので、枕は色だけ変えたごく薄い板にする
        val floorY = -0.6875f
        val topY = floorY + 9f / 16f
        val bed = listOf(
            Stage.Solid.box(Vec3(-0.5f, floorY, -1.5f), Vec3(0.5f, topY, 0.5f), 0xA0262A, 0x7A1F22),
            Stage.Solid.box(Vec3(-0.44f, topY, 0.1f), Vec3(0.44f, topY + 0.001f, 0.44f), 0xEDEDED, 0xC8C8C8),
        )

        // 胴と頭・腕と脚の付け根のいちばん低いところを、ベッドの上の面に合わせる（mod が描くときと同じ）
        val lift = topY - stage.lowest(lyingAt, lying::lowestTrunk)
        for (m in sleeping) m.lift(lift)
        println("  体を ${"%+.1f".format(lift * 100f)} cm 動かしてベッドに着ける")

        stage.draw(sleeping, bed, floorY, Vec3(1.8f, 0.8f, 0.3f), Vec3(0f, -0.2f, -0.55f), yAxis, "sleep-side.png")
        stage.draw(sleeping, bed, floorY, Vec3(1.3f, 0.7f, 0.1f), Vec3(0.05f, -0.15f, -0.55f), yAxis, "sleep-close.png")
        stage.draw(sleeping, bed, floorY, Vec3(-1.8f, 0.8f, 0.3f), Vec3(0f, -0.2f, -0.55f), yAxis, "sleep-back.png")
        stage.draw(sleeping, bed, floorY, Vec3(0f, 2.7f, -0.5f), Vec3(0f, -0.2f, -0.5f), zAxis, "sleep-top.png")
        stage.draw(standing, bed, floorY, Vec3(3.0f, 1.3f, 0.6f), Vec3(0f, 0.6f, -0.5f), yAxis, "sleep-before.png")
        // ベッドを消して真横から。ベッドの上の面の高さの線（体の奥に立てた細い板）より下に出たところがベッドに沈む
        val ruler = Stage.Solid.box(Vec3(-0.6f, topY - 0.012f, -1.5f), Vec3(-0.6f, topY + 0.012f, 0.5f), 0xFF3030, 0xFF3030)
        stage.draw(sleeping, listOf(ruler), floorY, Vec3(3.0f, topY, -0.5f), Vec3(0f, topY, -0.5f), yAxis, "sleep-nobed.png")
        stage.report(sleeping, topY, "ベッドの上の面")
        val minX = sleeping.minOf { m -> (0 until m.p.size / 3).filter { m.bone[it] >= 0 }.minOfOrNull { m.p[it * 3] } ?: Float.MAX_VALUE }
        val maxX = sleeping.maxOf { m -> (0 until m.p.size / 3).filter { m.bone[it] >= 0 }.maxOfOrNull { m.p[it * 3] } ?: -Float.MAX_VALUE }
        println("  体の横の広がり: x ${"%+.2f".format(minX)}〜${"%+.2f".format(maxX)}（ベッドは −0.5〜+0.5）")
        println("寝る姿勢の絵: ${out.absolutePath}")
    }

    /**
     * 馬にまたがっているアバターを描く（`-Dkeshin.check=<.keshin> -Dkeshin.poseOut=<フォルダー>`）。
     * プレイヤーの位置を原点に南（+Z）を向けて置き、mod と同じく、腰のいちばん低いところ（[AvatarDriver.lowestSeat]）を乗る点（足元から 0.6 上。
     * Avatar.DEFAULT_VEHICLE_ATTACHMENT）に合わせる。馬はバニラの AbstractEquineModel の箱（胴・鞍・脚・首・頭）を、HorseRenderer の 1.1 倍で、
     * 乗る点（馬の足元から 1.44375 上。EntityTypes.HORSE の passengerAttachments）がプレイヤーの乗る点に来るよう置く。
     * 脚の開きは mod と同じく、乗る位置での胴の半分の幅（馬は 5.05/16 × 1.1）をアバターのモデル空間の長さにして渡す（[MotionInput.rideWidth]）。
     * `ride-side.png`（右から）・`ride-front.png`（前から）・`ride-quarter.png`（右前の上から）・`ride-back.png`（後ろの上から）と、
     * 比べるための座るモーション（乗り物と同じ形）の `ride-before.png`（右前の上から）、ストライダーの胴の幅（半分で 0.5）の箱にまたがった
     * `ride-wide-quarter.png`・`ride-wide-back.png` を出し、部位ごとの乗る点からの高さと、胴の箱にめり込んだ深さを書き出す
     */
    @Test
    fun drawsRiding() {
        val out = System.getProperty("keshin.poseOut")?.takeIf { it.isNotEmpty() }?.let { File(it) } ?: return
        val stage = Stage.load(out) ?: return
        val yAxis = Vec3(0f, 1f, 0f)
        val at = stage.place(Vec3.ZERO, Quat.IDENTITY)
        val seat = 0.6f
        /** 乗る位置での胴の半分の幅が [halfWidth]（ブロック）の動物にまたがった姿（null ならまたがらずに座る）を作り、腰を乗る点に合わせる */
        fun mounted(halfWidth: Float?): List<Stage.Mesh> {
            val driver = stage.driver()
            val input = MotionInput(onGround = false, sitting = true, riding = halfWidth != null, rideWidth = (halfWidth ?: 0f) / stage.s)
            stage.run(driver, input, at, 60)
            val meshes = stage.meshes(driver, at)
            val lift = seat - stage.lowest(at, driver::lowestSeat)
            for (m in meshes) m.lift(lift)
            println("  胴の半分の幅 ${halfWidth ?: "（座る）"}: 体を ${"%+.1f".format(lift * 100f)} cm 動かして腰を乗る点に合わせる")
            return meshes
        }

        val horse = Stage.Solid.horse(seat)
        val ground = seat - 1.44375f
        val meshes = mounted(5.05f / 16f * 1.1f)
        stage.draw(meshes, horse, ground, Vec3(2.4f, 0.9f, 0.15f), Vec3(0f, 0.35f, 0.1f), yAxis, "ride-side.png")
        stage.draw(meshes, horse, ground, Vec3(0f, 0.9f, 2.6f), Vec3(0f, 0.35f, 0f), yAxis, "ride-front.png")
        stage.draw(meshes, horse, ground, Vec3(1.7f, 1.6f, 1.7f), Vec3(0f, 0.4f, 0.1f), yAxis, "ride-quarter.png")
        stage.draw(meshes, horse, ground, Vec3(-0.9f, 1.7f, -2.3f), Vec3(0f, 0.45f, 0.1f), yAxis, "ride-back.png")
        stage.report(meshes, seat, "乗る点")
        stage.reportInside(meshes, horse.first(), "馬の胴")
        stage.draw(mounted(null), horse, ground, Vec3(1.7f, 1.6f, 1.7f), Vec3(0f, 0.4f, 0.1f), yAxis, "ride-before.png")

        // ストライダーの胴の幅（16/16 の半分）で、上の面が乗る点の箱と脚
        val wide = listOf(
            Stage.Solid.box(Vec3(-0.5f, seat - 0.875f, -0.5f), Vec3(0.5f, seat, 0.5f), 0xB0413E, 0x8A302E),
            Stage.Solid.box(Vec3(-0.375f, seat - 1.875f, -0.125f), Vec3(-0.125f, seat - 0.875f, 0.125f), 0x6A5A5A, 0x5A4A4A),
            Stage.Solid.box(Vec3(0.125f, seat - 1.875f, -0.125f), Vec3(0.375f, seat - 0.875f, 0.125f), 0x6A5A5A, 0x5A4A4A),
        )
        val wideMeshes = mounted(0.5f)
        stage.draw(wideMeshes, wide, seat - 1.875f, Vec3(1.9f, 1.6f, 1.9f), Vec3(0f, 0.3f, 0f), yAxis, "ride-wide-quarter.png")
        stage.draw(wideMeshes, wide, seat - 1.875f, Vec3(-0.9f, 1.6f, -2.4f), Vec3(0f, 0.3f, 0f), yAxis, "ride-wide-back.png")
        stage.report(wideMeshes, seat, "乗る点")
        stage.reportInside(wideMeshes, wide.first(), "ストライダーの幅の箱")
        println("騎乗の絵: ${out.absolutePath}")
    }

    /**
     * 水の中でダッシュ泳ぎ（平泳ぎ）をしているアバターを、1 かき（脚の振り 26）を 13 コマに分けて描く（`-Dkeshin.check=<.keshin> -Dkeshin.poseOut=<フォルダー>`）。
     * 置き方は mod の VanillaBody と同じく、前（南、+Z）を見ているときのバニラの式: Rx(90°) で伏せてから (0, −1, −0.3) ずらす。頭はバニラと同じく 45° 上を向く。
     * `swim-side-00.png`〜（右から）と `swim-top-00.png`〜（右前の上から）を出す
     */
    @Test
    fun drawsSwimming() {
        val out = System.getProperty("keshin.poseOut")?.takeIf { it.isNotEmpty() }?.let { File(it) } ?: return
        val stage = Stage.load(out) ?: return
        val yAxis = Vec3(0f, 1f, 0f)
        val rotation = Quat.axisAngle(Vec3(1f, 0f, 0f), (PI / 2).toFloat())
        val at = stage.place(rotation.rotate(Vec3(0f, -1f, -0.3f)), rotation)
        val driver = stage.driver()
        var swing = 0f
        fun step(dt: Float, ticks: Float) {
            swing += ticks
            driver.update(MotionInput(onGround = false, supported = true, swimming = 1f, sprinting = true, limbSwing = swing, limbSwingAmount = 1f, headPitchDeg = -45f), BuiltinInput(isLocal = true), dt, at)
        }
        repeat(52) { step(1f / 20f, 1f) }
        for (f in 0 until 13) {
            val meshes = stage.meshes(driver, at)
            stage.draw(meshes, emptyList(), -0.7f, Vec3(2.6f, 0.7f, 0f), Vec3(0f, 0.3f, -0.1f), yAxis, "swim-side-%02d.png".format(f))
            stage.draw(meshes, emptyList(), -0.7f, Vec3(1.5f, 2.2f, 1.6f), Vec3(0f, 0.2f, -0.1f), yAxis, "swim-top-%02d.png".format(f))
            repeat(2) { step(1f / 20f, 1f) }
        }
        println("泳ぐ絵: ${out.absolutePath}")
    }

    /**
     * 水の中で立ち泳ぎ（水をかいて進むように動く）をしているアバターを、1 回のかき（1.8 秒）を 36 コマ（0.05 秒ごと。動きのなめらかさが見えるよう）に分けて描く
     * （`-Dkeshin.check=<.keshin> -Dkeshin.poseOut=<フォルダー>`）。
     * 南（+Z）を向けて立てて置き、水の中で地面を離れて立ち泳ぎに変わるまで進めてから描く。`tread-side-00.png`〜（右から）と `tread-front-00.png`〜（右前から）、
     * `tread-top-00.png`〜（手のひらの向きが見えるよう、正面の上から近くで）を出す
     */
    @Test
    fun drawsTreading() {
        val out = System.getProperty("keshin.poseOut")?.takeIf { it.isNotEmpty() }?.let { File(it) } ?: return
        val stage = Stage.load(out) ?: return
        val yAxis = Vec3(0f, 1f, 0f)
        val at = stage.place(Vec3.ZERO, Quat.IDENTITY)
        val driver = stage.driver()
        val input = MotionInput(onGround = false, supported = true, inWater = true)
        stage.run(driver, input, at, 10, 1f / 20f)
        for (f in 0 until 36) {
            val meshes = stage.meshes(driver, at)
            stage.draw(meshes, emptyList(), -1.2f, Vec3(2.8f, 1.1f, 0.3f), Vec3(0f, 0.8f, 0.1f), yAxis, "tread-side-%02d.png".format(f))
            stage.draw(meshes, emptyList(), -1.2f, Vec3(1.4f, 1.3f, 2.4f), Vec3(0f, 0.8f, 0f), yAxis, "tread-front-%02d.png".format(f))
            stage.draw(meshes, emptyList(), -1.2f, Vec3(0f, 1.8f, 1.5f), Vec3(0f, 0.85f, 0f), yAxis, "tread-top-%02d.png".format(f))
            stage.run(driver, input, at, 1, 1f / 20f)
        }
        println("立ち泳ぎの絵: ${out.absolutePath}")
    }

    /**
     * はしごを上る速さ（2.35 ブロック/秒）で上っているアバターを、2 周（2.4 ブロック）を 20 コマに分けて描く（`-Dkeshin.check=<.keshin> -Dkeshin.poseOut=<フォルダー>`）。
     * 南（+Z）を向けて立て、はしごは体の真ん中から 0.425 前（壁に付けたはしごの当たり判定 3/16 に体の半分の幅 0.3 が当たる位置から、絵の面 1/16 を引いた距離）に、
     * 段を 1/4 ブロックごとに置く。カメラはアバターと一緒に上がる。`climb-side-00.png`〜（右から）と `climb-back-00.png`〜（左後ろの上から）を出す
     */
    @Test
    fun drawsClimbing() {
        val out = System.getProperty("keshin.poseOut")?.takeIf { it.isNotEmpty() }?.let { File(it) } ?: return
        val stage = Stage.load(out) ?: return
        val yAxis = Vec3(0f, 1f, 0f)
        val ladderZ = 0.425f
        val wood = 0x9C7A44
        val woodSide = 0x7A5E32
        val ladder = ArrayList<Stage.Solid>()
        ladder += Stage.Solid.box(Vec3(-1.5f, -2f, ladderZ + 0.0625f), Vec3(1.5f, 7f, ladderZ + 0.2f), 0x8A8A8A, 0x777777)
        for (x in listOf(-0.3125f, 0.1875f)) ladder += Stage.Solid.box(Vec3(x, -2f, ladderZ - 0.02f), Vec3(x + 0.125f, 7f, ladderZ + 0.0625f), wood, woodSide)
        for (k in -8 until 28) ladder += Stage.Solid.box(Vec3(-0.25f, k * 0.25f + 0.0625f, ladderZ - 0.02f), Vec3(0.25f, k * 0.25f + 0.1875f, ladderZ + 0.0625f), wood, woodSide)
        val driver = stage.driver()
        val speed = 2.35f
        val dt = 1f / 20f
        var y = -1f
        fun step() {
            driver.update(MotionInput(onGround = false, supported = true, climbing = true, verticalSpeed = speed), BuiltinInput(isLocal = true, grounded = false), dt, stage.place(Vec3(0f, y, 0f), Quat.IDENTITY))
            y += speed * dt
        }
        repeat(20) { step() }
        for (f in 0 until 20) {
            val meshes = stage.meshes(driver, stage.place(Vec3(0f, y, 0f), Quat.IDENTITY))
            stage.draw(meshes, ladder, -2f, Vec3(2.5f, y + 1.1f, -0.2f), Vec3(0f, y + 0.9f, 0.2f), yAxis, "climb-side-%02d.png".format(f))
            stage.draw(meshes, ladder, -2f, Vec3(-1.4f, y + 1.7f, -2.2f), Vec3(0f, y + 0.9f, 0.2f), yAxis, "climb-back-%02d.png".format(f))
            step()
        }
        println("登る絵: ${out.absolutePath}")
    }

    /**
     * 1 ブロックの隙間を這う（ほふく前進）アバターを、1 周（0.9 ブロック、脚の振り 3.6）を 0.05 秒ずつ 14 コマ描く（`-Dkeshin.check=<.keshin> -Dkeshin.poseOut=<フォルダー>`）。
     * 置き方は mod の VanillaBody と同じく、前（南、+Z）を見て水の外で泳ぐ姿勢のバニラの式: Rx(90°) で伏せてから (0, −1, −0.3) ずらし、
     * 体のいちばん低いところ（AvatarDriver.lowestBody）を床（高さ 0）に合わせる。頭はバニラと同じく 45° 上を向く。高さ 1 に天井を置く。
     * `crawl-side-00.png`〜（左から）・`crawl-front-00.png`〜（左前の低いところから）・`crawl-top-00.png`〜（真上から）と、腰に寄った
     * `crawl-hips-top-00.png`〜（真上から）・`crawl-hips-back-00.png`〜（足の側の斜め上から）・`crawl-hips-under-00.png`〜（床を描かずに下から）を出す
     */
    @Test
    fun drawsCrawling() {
        val out = System.getProperty("keshin.poseOut")?.takeIf { it.isNotEmpty() }?.let { File(it) } ?: return
        val stage = Stage.load(out) ?: return
        val yAxis = Vec3(0f, 1f, 0f)
        val rotation = Quat.axisAngle(Vec3(1f, 0f, 0f), (PI / 2).toFloat())
        val at = stage.place(rotation.rotate(Vec3(0f, -1f, -0.3f)), rotation)
        val ceiling = listOf(Stage.Solid.box(Vec3(-1.5f, 1f, -3f), Vec3(1.5f, 1.25f, 2f), 0x8A8A8A, 0x6F6F6F))
        val driver = stage.driver()
        var swing = 0f
        fun step() {
            swing += 0.26f
            driver.update(MotionInput(onGround = true, crawling = 1f, limbSwing = swing, limbSwingAmount = 0.26f, headPitchDeg = -45f), BuiltinInput(isLocal = true, grounded = true), 1f / 20f, at)
        }
        repeat(20) { step() }
        for (f in 0 until 14) {
            val meshes = stage.meshes(driver, at)
            val low = stage.lowest(at, driver::lowestBody)
            for (m in meshes) m.lift(-low)
            if (f == 0) println("這う: 体のいちばん低いところを床に合わせるため ${"%.1f".format(-low * 100f)} cm 上げる")
            stage.draw(meshes, ceiling, 0f, Vec3(1.8f, 0.45f, -0.25f), Vec3(0f, 0.25f, -0.25f), yAxis, "crawl-side-%02d.png".format(f))
            stage.draw(meshes, emptyList(), 0f, Vec3(0.7f, 0.6f, 1.5f), Vec3(0f, 0.15f, -0.2f), yAxis, "crawl-front-%02d.png".format(f))
            stage.draw(meshes, emptyList(), 0f, Vec3(0.01f, 2.1f, -0.25f), Vec3(0f, 0f, -0.25f), Vec3(0f, 0f, 1f), "crawl-top-%02d.png".format(f))
            stage.boneAt(driver, at, HumanBone.HIPS)?.let { h ->
                val hips = h + Vec3(0f, -low, 0f)
                stage.draw(meshes, emptyList(), -10f, hips + Vec3(0.01f, 0.9f, 0f), hips, Vec3(0f, 0f, 1f), "crawl-hips-top-%02d.png".format(f))
                stage.draw(meshes, emptyList(), -10f, hips + Vec3(0.35f, 0.45f, -0.9f), hips, yAxis, "crawl-hips-back-%02d.png".format(f))
                stage.draw(meshes, emptyList(), -10f, hips + Vec3(0.3f, -0.8f, 0.2f), hips, yAxis, "crawl-hips-under-%02d.png".format(f))
            }
            step()
        }
        println("這う絵: ${out.absolutePath}")
    }

    /**
     * エリトラで滑空するアバターを、水平 → 急降下（下を 55° 見る）→ 引き起こし（上を 40° 見る）→ 左へ曲がる → 右へ曲がる の順に 0.05 秒ずつ 60 コマ描く
     * （`-Dkeshin.check=<.keshin> -Dkeshin.poseOut=<フォルダー>`）。置き方は mod の VanillaBody と同じくバニラの式（足元を中心に Rx(90° + 視線の上下) で倒し、
     * 曲がるときは体の長い軸のまわりに Ry(flyingYRot) で傾ける。左へ曲がると負で、体の左が下がる）で、腕の広げ方は mod と同じく視線の上下と体の傾きから決める。
     * 頭はバニラと同じく 45° 上を向く。
     * `glide-side-00.png`〜（左から）・`glide-back-00.png`〜（後ろの上から）・`glide-front-00.png`〜（前の下から）を出す
     */
    @Test
    fun drawsGliding() {
        val out = System.getProperty("keshin.poseOut")?.takeIf { it.isNotEmpty() }?.let { File(it) } ?: return
        val stage = Stage.load(out) ?: return
        val yAxis = Vec3(0f, 1f, 0f)
        val driver = stage.driver()
        // (コマ, 視線の上下, 体の傾き)。間は smoothstep で変える
        val keys = listOf(
            floatArrayOf(0f, 0f, 0f), floatArrayOf(9f, 0f, 0f), floatArrayOf(19f, 55f, 0f), floatArrayOf(27f, 55f, 0f), floatArrayOf(37f, -40f, 0f),
            floatArrayOf(43f, -40f, 0f), floatArrayOf(47f, 0f, -35f), floatArrayOf(51f, 0f, -35f), floatArrayOf(55f, 0f, 35f), floatArrayOf(59f, 0f, 35f),
        )
        fun at(f: Float): FloatArray {
            val i = keys.indexOfLast { it[0] <= f }.coerceAtMost(keys.size - 2)
            val a = keys[i]
            val b = keys[i + 1]
            val s = ((f - a[0]) / (b[0] - a[0])).coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
            return FloatArray(2) { k -> a[k + 1] + (b[k + 1] - a[k + 1]) * s }
        }
        fun spread(pitch: Float) = (-pitch / 40f).coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
        fun place(v: FloatArray): Placement {
            val rotation = Quat.axisAngle(Vec3(1f, 0f, 0f), (90f + v[0]) * PI.toFloat() / 180f) * Quat.axisAngle(Vec3(0f, 1f, 0f), v[1] * PI.toFloat() / 180f)
            return stage.place(Vec3.ZERO, rotation)
        }
        fun step(f: Float) {
            val v = at(f)
            val turn = (-v[1] / 30f).coerceIn(-1f, 1f)
            driver.update(MotionInput(onGround = false, supported = true, gliding = 1f, glideSpread = spread(v[0]), glideTurn = turn, headPitchDeg = -45f), BuiltinInput(isLocal = true), 1f / 20f, place(v))
        }
        repeat(20) { step(0f) }
        for (f in 0 until 60) {
            step(f.toFloat())
            val placement = place(at(f.toFloat()))
            val meshes = stage.meshes(driver, placement)
            val center = placement.rotation.rotate(Vec3(0f, 0.9f, 0f))
            stage.draw(meshes, emptyList(), -8f, center + Vec3(2.1f, 0.2f, 0f), center, yAxis, "glide-side-%02d.png".format(f))
            stage.draw(meshes, emptyList(), -8f, center + Vec3(0.6f, 1.2f, -1.8f), center, yAxis, "glide-back-%02d.png".format(f))
            stage.draw(meshes, emptyList(), -8f, center + Vec3(0.7f, -0.9f, 1.8f), center, yAxis, "glide-front-%02d.png".format(f))
        }
        println("滑空の絵: ${out.absolutePath}")
    }

    /**
     * 激流で回るアバターを、上を 30° 見て飛ぶ向き（足元を中心にバニラと同じく Rx(90° + 視線の上下) で倒す）で、体の長い軸のまわりに 15° ずつ 1 周回して 24 コマ描く
     * （`-Dkeshin.check=<.keshin> -Dkeshin.poseOut=<フォルダー>`。ゲームでは 1 tick に 75° 回る）。右手のトライデントは Mod と同じく、手の座標 · アバターの大きさに直す倍率 ·
     * 持ち直し（ItemAnchors.thrust。柄の端から 2 ピクセルの所を握り、真ん中の穂先を体の芯に平行に）· trident_in_hand の thirdperson_righthand · scale(1, −1, −1) で TridentModel の箱を置く。
     * `riptide-side-00.png`〜（横から）・`riptide-front-00.png`〜（進む先の斜め前から）・`riptide-back-00.png`〜（後ろの斜め上から）と、体に寄った
     * `riptide-near-side-00.png`〜・`riptide-near-back-00.png`〜（トライデントは画面の外へはみ出す）を出す。回す軸を縦に立てた向きで、形を見るための
     * `riptide-pose-front.png`・`riptide-pose-side.png`・`riptide-pose-quarter.png`・`riptide-pose-back.png` も出す
     */
    @Test
    fun drawsRiptide() {
        val out = System.getProperty("keshin.poseOut")?.takeIf { it.isNotEmpty() }?.let { File(it) } ?: return
        val stage = Stage.load(out) ?: return
        val yAxis = Vec3(0f, 1f, 0f)
        val driver = stage.driver()
        val pitch = -30f
        val grip = FloatArray(12)
        val item = itemTransform("trident", left = false)
        val k = VANILLA_MODEL_SCALE / stage.s
        fun place(spin: Float) = stage.place(Vec3.ZERO, Quat.axisAngle(Vec3(1f, 0f, 0f), (90f + pitch) * PI.toFloat() / 180f) * Quat.axisAngle(yAxis, spin * PI.toFloat() / 180f))
        fun rows(t: Mat4) = FloatArray(16) { i -> t[i / 4, i % 4] }
        val input = MotionInput(onGround = false, supported = true, riptide = 1f, riptideRight = true, holdingRight = true)
        fun held(at: Placement): List<Stage.Solid> {
            val solids = ArrayList<Stage.Solid>()
            if (!driver.anchors.hand(driver.skinned.skinner, true, grip)) return solids
            val axis = driver.anchors.bodyAxis(driver.skinned.skinner)!!
            val thrust = driver.anchors.thrust(driver.skinned.skinner, true, k, item.apply(0f, 25f / 16f, 0f), item.apply(0f, -4f / 16f, 0f), axis)!!
            val frame = M4(floatArrayOf(grip[3], grip[6], grip[9], grip[0], grip[4], grip[7], grip[10], grip[1], grip[5], grip[8], grip[11], grip[2], 0f, 0f, 0f, 1f))
            val m = M4(rows(Mat4.fromTRS(Vec3(at.x.toFloat(), at.y.toFloat(), at.z.toFloat()), at.rotation, Vec3(stage.s, stage.s, stage.s)))).mul(frame.m).scale(k).mul(rows(thrust)).mul(item.m)
            heldItem("trident", m, emptyList(), solids, ArrayList())
            return solids
        }
        repeat(20) { driver.update(input, BuiltinInput(isLocal = true), 1f / 20f, place(0f)) }
        for (f in 0 until 24) {
            val at = place(f * -15f)
            driver.update(input, BuiltinInput(isLocal = true), 1f / 20f, at)
            val meshes = stage.meshes(driver, at)
            val held = held(at)
            if (f == 0) {
                fun bone(b: HumanBone) = stage.boneAt(driver, at, b)?.let { fmt(it) } ?: "-"
                println("激流: 頭 ${bone(HumanBone.HEAD)} 右手首 ${bone(HumanBone.RIGHT_HAND)}")
            }
            val center = at.rotation.rotate(Vec3(0f, 1.6f, 0f))
            stage.draw(meshes, held, -8f, center + Vec3(3.6f, 0.2f, 0f), center, yAxis, "riptide-side-%02d.png".format(f))
            stage.draw(meshes, held, -8f, center + Vec3(1.2f, 1.4f, 3.2f), center, yAxis, "riptide-front-%02d.png".format(f))
            stage.draw(meshes, held, -8f, center + Vec3(1.0f, 0.8f, -3.4f), center, yAxis, "riptide-back-%02d.png".format(f))
            // 体に寄る: 腰と頭の真ん中を、足元から頭までの長さの 0.8 倍の所から見る
            val hips = stage.boneAt(driver, at, HumanBone.HIPS)
            val head = stage.boneAt(driver, at, HumanBone.HEAD)
            if (hips != null && head != null) {
                val mid = (hips + head) * 0.5f
                val d = (head - Vec3(at.x.toFloat(), at.y.toFloat(), at.z.toFloat())).length() * 0.8f
                stage.draw(meshes, held, -8f, mid + Vec3(d, 0.1f * d, 0f), mid, yAxis, "riptide-near-side-%02d.png".format(f))
                stage.draw(meshes, held, -8f, mid + Vec3(0.3f * d, 0.5f * d, -0.85f * d), mid, yAxis, "riptide-near-back-%02d.png".format(f))
            }
        }
        // 回す軸を縦に立てた向き（立った体のまま）で、腕と脚の形を見る
        val upright = stage.place(Vec3.ZERO, Quat.IDENTITY)
        repeat(20) { driver.update(input, BuiltinInput(isLocal = true), 1f / 20f, upright) }
        val meshes = stage.meshes(driver, upright)
        val held = held(upright)
        val hips = stage.boneAt(driver, upright, HumanBone.HIPS)!!
        val head = stage.boneAt(driver, upright, HumanBone.HEAD)!!
        val mid = Vec3(0f, (hips.y + head.y) * 0.5f + 0.15f * head.y, 0f)
        val d = head.y * 0.95f
        val floor = -0.02f
        for ((name, eye) in listOf("front" to Vec3(0f, 0f, d), "side" to Vec3(d, 0f, 0f), "quarter" to Vec3(0.7f * d, 0.15f * d, 0.7f * d), "back" to Vec3(-0.35f * d, 0.1f * d, -0.94f * d))) {
            stage.draw(meshes, held, floor, mid + eye, mid, yAxis, "riptide-pose-$name.png")
        }
        println("激流の絵: ${out.absolutePath}")
    }

    /**
     * 三人称で盾を構える・弓を引く・食べるアバターと、同じ姿勢のバニラのプレイヤー（箱）を描く（レビュー用。
     * `-Dkeshin.check=<.keshin> -Dkeshin.poseOut=<フォルダー> -Dkeshin.mcJar=<Minecraft の jar>`）。
     * アバターは 2 通り描く。before は物を使う腕の形を使わず、バニラの HumanoidModel.setupAnim が決める角度（[vanillaUseArms]）を LimbAngles で渡したもの
     * （VanillaBody と同じく、素手・持っているだけの形の腕は渡さずモーションのまま）。after は物を使う腕の形（[ItemUsePose]）を使ったもの（弓を引く手は握る）。
     * 持ち物はバニラと同じ置き方（ItemInHandLayer の腕の先の座標のあとに ItemTransform.apply。アバターは ItemAnchors.hand の座標と、アバターの大きさに直す倍率）で、
     * 盾は ShieldModel の箱（ShieldSpecialRenderer の scale(1, −1, −1)）、弓（使い始めからの tick で引く絵を替える）と食べ物（焼き肉）は絵から作った厚みのある形で描く。
     * バニラのプレイヤーは PlayerModel の箱（腕は太いほう）で、別の絵に描く。どれも原点に南（+Z）を向けて立て、使い始めから 0.1 秒ごとに 12 コマ、
     * `item-<shield|bow|eat>-<stand|crouch>-<front|left|right|quarter>-<vanilla|before|after>-00.png`〜 を出す（quarter は右斜め前から）
     */
    @Test
    fun drawsItemUse() {
        val out = System.getProperty("keshin.poseOut")?.takeIf { it.isNotEmpty() }?.let { File(it) } ?: return
        val jar = System.getProperty("keshin.mcJar")?.takeIf { it.isNotEmpty() }?.let { File(it) } ?: return
        val stage = Stage.load(out) ?: return
        val sprites = ZipFile(jar).use { z ->
            listOf("bow_pulling_0", "bow_pulling_1", "bow_pulling_2", "cooked_beef").associateWith { itemQuads(ImageIO.read(z.getInputStream(z.getEntry("assets/minecraft/textures/item/$it.png")))) }
        }
        val yAxis = Vec3(0f, 1f, 0f)
        val target = Vec3(0f, 0.9f, 0f)
        val views = listOf("front" to Vec3(0f, 1.3f, 2.8f), "left" to Vec3(2.7f, 1.3f, 0.8f), "right" to Vec3(-2.7f, 1.3f, 0.8f), "quarter" to Vec3(-1.9f, 1.4f, 2.1f))
        val itemScale = VANILLA_MODEL_SCALE / stage.s
        val grip = FloatArray(12)
        for (use in listOf("shield", "bow", "eat")) for (crouch in listOf(false, true)) {
            if (use == "eat" && crouch) continue
            val name = "item-$use-${if (crouch) "crouch" else "stand"}"
            val at = stage.place(Vec3.ZERO, Quat.IDENTITY)
            val drivers = listOf("before" to stage.driver(), "after" to stage.driver())
            val kind = when (use) {
                "shield" -> ArmUse.BLOCK
                "bow" -> ArmUse.BOW
                else -> ArmUse.EAT
            }
            var age = 0f
            // 使い始めてからの tick。負なら使う前
            var ticks = -1f
            fun input(after: Boolean): MotionInput {
                val using = ticks >= 0f
                val arms = vanillaUseArms(use, crouch, age)
                fun limb(i: Int) = if (using && !after && arms.posed[i]) LimbAngles(arms.angles[i][0], arms.angles[i][1], arms.angles[i][2]) else null
                return MotionInput(
                    onGround = true, crouching = crouch, holdingRight = use != "shield", holdingLeft = use == "shield" || (after && using && use == "bow"),
                    use = if (using && after) kind else null, useRight = use != "shield", useTicks = ticks.coerceAtLeast(0f), itemScale = itemScale,
                    rightArm = limb(0), leftArm = limb(1),
                )
            }
            fun step() {
                for ((label, d) in drivers) stage.run(d, input(label == "after"), at, 1)
                age += 1f
            }
            repeat(20) { step() }
            for (f in 0 until 12) {
                // 1 コマ目は使い始めの 1 tick、そのあとは 2 tick ずつ進めてから描く
                val shown = 2f * f
                for (t in if (f == 0) listOf(0f) else listOf(shown - 1f, shown)) {
                    ticks = t
                    step()
                }
                val sprite = sprites.getValue(
                    when {
                        use != "bow" -> "cooked_beef"
                        shown < 13f -> "bow_pulling_0"
                        shown < 18f -> "bow_pulling_1"
                        else -> "bow_pulling_2"
                    },
                )
                val vanillaHeld = ArrayList<Stage.Solid>()
                val vanillaQuads = ArrayList<Quad>()
                val arms = vanillaUseArms(use, crouch, age)
                val right = use != "shield"
                val item = itemTransform(use, left = !right)
                for ((label, driver) in drivers) {
                    val meshes = stage.meshes(driver, at)
                    val held = ArrayList<Stage.Solid>()
                    val heldQuads = ArrayList<Quad>()
                    // アバター: 置き方 · 手の持ち物の座標 · バニラのモデルの大きさに直す倍率 · 物を使う腕の形が決めた持ち物の大きさとずらし（弓を引くとき）
                    if (driver.anchors.hand(driver.skinned.skinner, right, grip)) {
                        val frame = M4(floatArrayOf(grip[3], grip[6], grip[9], grip[0], grip[4], grip[7], grip[10], grip[1], grip[5], grip[8], grip[11], grip[2], 0f, 0f, 0f, 1f))
                        val extra = driver.motions.heldItemTransform(right)?.let { e -> FloatArray(16) { i -> e.m[(i % 4) * 4 + i / 4] } } ?: M4().m
                        val m = M4().scale(stage.s).mul(frame.m).scale(VANILLA_MODEL_SCALE / stage.s).mul(extra).mul(item.m)
                        heldItem(use, m, sprite, held, heldQuads)
                        val bow = driver.motions.heldItemTransform(right)?.let { " 持ち物の大きさ ×%.2f".format(it.scale().x) } ?: ""
                        if (f == 11) println("$name $label ${if (right) "右" else "左"}手: 持ち物の原点 ${fmt(M4().scale(stage.s).apply(grip[0], grip[1], grip[2]))} 持ち物の真ん中 ${fmt(m.apply(0.5f, 0.5f, 0.5f))}$bow")
                    }
                    if (f == 11) {
                        val g = driver.skinned.skinner.globals
                        fun at(b: HumanBone) = driver.avatar.humanoid[b].takeIf { it >= 0 }?.let { fmt(g[it].translation() * stage.s) } ?: "-"
                        println(
                            "$name $label: 右肩 ${at(HumanBone.RIGHT_UPPER_ARM)} 右肘 ${at(HumanBone.RIGHT_LOWER_ARM)} 右手首 ${at(HumanBone.RIGHT_HAND)} 左肩 ${at(HumanBone.LEFT_UPPER_ARM)} " +
                                "左肘 ${at(HumanBone.LEFT_LOWER_ARM)} 左手首 ${at(HumanBone.LEFT_HAND)} 頭 ${at(HumanBone.HEAD)} 左目 ${at(HumanBone.LEFT_EYE)} 右目 ${at(HumanBone.RIGHT_EYE)}",
                        )
                    }
                    for ((view, eye) in views) stage.draw(meshes, held, 0f, eye, target, yAxis, "$name-$view-$label-%02d.png".format(f), heldQuads)
                    // 最後のコマ（弓は引ききったところ）の胸から上を近くから描く（`$name-close-<front|quarter|left|right|back|top>-<before|after>.png`。腕の形が持ち物に隠れないよう、持ち物を描かないものも `-noitem` で出す）
                    if (f == 11) {
                        val head = stage.boneAt(driver, at, HumanBone.HEAD)!!
                        val chest = stage.boneAt(driver, at, HumanBone.UPPER_CHEST) ?: stage.boneAt(driver, at, HumanBone.CHEST)!!
                        val mid = (head + chest) * 0.5f + Vec3(0f, 0.05f, 0.25f)
                        val close = listOf(
                            Triple("front", Vec3(0f, 0.05f, 1.4f), yAxis), Triple("quarter", Vec3(-1f, 0.15f, 1f), yAxis), Triple("left", Vec3(1.4f, 0.05f, 0.1f), yAxis),
                            Triple("right", Vec3(-1.4f, 0.05f, 0.1f), yAxis), Triple("back", Vec3(-0.5f, 0.35f, -1.25f), yAxis), Triple("top", Vec3(0.05f, 1.4f, 0.1f), Vec3(0f, 0f, 1f)),
                        )
                        for ((view, eye, up) in close) {
                            stage.draw(meshes, held, 0f, mid + eye, mid, up, "$name-close-$view-$label.png", heldQuads)
                            stage.draw(meshes, emptyList(), 0f, mid + eye, mid, up, "$name-close-$view-$label-noitem.png", emptyList())
                        }
                        // 両手を近くから描く（`$name-hand-<right|left>-<before|after>.png` と `-noitem`）。指の握り方を確かめる
                        for ((side, bone, from) in listOf(Triple("right", HumanBone.RIGHT_HAND, Vec3(-0.22f, 0.08f, 0.22f)), Triple("left", HumanBone.LEFT_HAND, Vec3(0.22f, 0.08f, 0.22f)))) {
                            val hand = stage.boneAt(driver, at, bone) ?: continue
                            stage.draw(meshes, held, 0f, hand + from, hand, yAxis, "$name-hand-$side-$label.png", heldQuads)
                            stage.draw(meshes, emptyList(), 0f, hand + from, hand, yAxis, "$name-hand-$side-$label-noitem.png", emptyList())
                        }
                    }
                }
                // バニラ: 描画の置き方 · 腕の付け根と角度 · ItemInHandLayer の腕の先の座標
                val a = arms.angles[if (right) 0 else 1]
                val hand = vanillaRoot().translate((if (right) -5f else 5f) / 16f, (2f + if (crouch) 3.2f else 0f) / 16f, 0f).rotZ(deg(a[2])).rotY(deg(a[1])).rotX(deg(a[0]))
                    .rotX(-90f).rotY(180f).translate((if (right) 1f else -1f) / 16f, 2f / 16f, -10f / 16f)
                val m = hand.mul(item.m)
                heldItem(use, m, sprite, vanillaHeld, vanillaQuads)
                if (f == 11) println("$name バニラ ${if (right) "右" else "左"}手: 持ち物の原点 ${fmt(hand.apply(0f, 0f, 0f))} 持ち物の真ん中 ${fmt(m.apply(0.5f, 0.5f, 0.5f))}")
                val vanilla = vanillaPlayer(arms.angles, crouch)
                for ((view, eye) in views) stage.draw(emptyList(), vanilla + vanillaHeld, 0f, eye, target, yAxis, "$name-$view-vanilla-%02d.png".format(f), vanillaQuads)
            }
        }
        println("持ち物を使う絵: ${out.absolutePath}")
    }

    /** バニラの腕の角度（ラジアン。右・左の xRot・yRot・zRot）と、アバターの腕にその角度を使うか（VanillaBody と同じく、腕の形が素手・持っているだけでない腕と、両手で使う形の反対の腕） */
    private class UseArms(val angles: Array<FloatArray>, val posed: BooleanArray)

    /**
     * バニラの HumanoidModel.setupAnim が、頭を正面に向けて立って（しゃがんで）歩かずに物を使っているときに決める腕の角度。右手が利き手で、
     * 盾（shield）は左手で構え（BLOCK。右手は素手）、弓（bow）は右手で引き（BOW_AND_ARROW。左手も弦を引く形になる）、食べる（eat）は右手に持つだけ（ITEM。
     * バニラは三人称の食べる腕の形を持たない）。しゃがむと腕を 0.4 前へ出し、最後に腕を少し揺らす（AnimationUtils.bobModelPart）。[age] は ageInTicks
     */
    private fun vanillaUseArms(use: String, crouch: Boolean, age: Float): UseArms {
        val right = FloatArray(3)
        val left = FloatArray(3)
        when (use) {
            "shield" -> {
                left[0] = -0.9424779f
                left[1] = 30f * PI.toFloat() / 180f
            }
            "bow" -> {
                right[1] = -0.1f
                left[1] = 0.5f
                right[0] = -PI.toFloat() / 2f
                left[0] = -PI.toFloat() / 2f
            }
            else -> right[0] = -PI.toFloat() / 10f
        }
        if (crouch) {
            right[0] += 0.4f
            left[0] += 0.4f
        }
        for ((arm, k) in listOf(right to 1f, left to -1f)) {
            arm[2] += k * (cos(age * 0.09f) * 0.05f + 0.05f)
            arm[0] += k * (sin(age * 0.067f) * 0.05f)
        }
        val posed = when (use) {
            "shield" -> booleanArrayOf(false, true)
            "bow" -> booleanArrayOf(true, true)
            else -> booleanArrayOf(false, false)
        }
        return UseArms(arrayOf(right, left), posed)
    }

    /**
     * しゃがんで右手の弓を引く片膝立ちで、つく膝（左のすね）・つく足（左の足とつま先）・立てる足（右の足とつま先）のメッシュのいちばん低い所の高さ（cm）を出す。
     * 立って止まっているときの足のいちばん低い所（靴の底）を 0 とする。`-Dkeshin.poseOut` と `-Dkeshin.check` があるときだけ。絵は描かない
     */
    @Test
    fun printsKneelContacts() {
        val out = System.getProperty("keshin.poseOut")?.takeIf { it.isNotEmpty() }?.let { File(it) } ?: return
        val stage = Stage.load(out) ?: return
        val at = stage.place(Vec3.ZERO, Quat.IDENTITY)
        val itemScale = VANILLA_MODEL_SCALE / stage.s
        fun lowest(driver: AvatarDriver, parts: Set<HumanBone>): Float {
            var low = Float.MAX_VALUE
            for (mesh in stage.meshes(driver, at)) for (i in mesh.bone.indices) if (mesh.bone[i] >= 0 && HumanBone.entries[mesh.bone[i]] in parts) low = min(low, mesh.p[i * 3 + 1])
            return low
        }
        val feet = setOf(HumanBone.LEFT_FOOT, HumanBone.LEFT_TOES, HumanBone.RIGHT_FOOT, HumanBone.RIGHT_TOES)
        val standing = stage.driver()
        stage.run(standing, MotionInput(onGround = true), at, 40)
        val sole = lowest(standing, feet)
        val kneeling = stage.driver()
        repeat(40) { t -> stage.run(kneeling, MotionInput(onGround = true, crouching = true, holdingRight = true, holdingLeft = true, use = ArmUse.BOW, useRight = true, useTicks = t.toFloat(), itemScale = itemScale), at, 1) }
        fun cm(parts: Set<HumanBone>) = "%+.1f".format((lowest(kneeling, parts) - sole) * 100f)
        println(
            "片膝立ち: つく膝 ${cm(setOf(HumanBone.LEFT_LOWER_LEG))} cm つく足 ${cm(setOf(HumanBone.LEFT_FOOT, HumanBone.LEFT_TOES))} cm " +
                "立てる足 ${cm(setOf(HumanBone.RIGHT_FOOT, HumanBone.RIGHT_TOES))} cm（立っているときの靴の底 ${"%.1f".format(sole * 100f)} cm を 0 とする）",
        )
        // 骨の高さ（脚の長さ＝T ポーズの股関節の高さを 1 とする）
        val leg = kneeling.rig.legLength
        fun t(b: HumanBone) = kneeling.rig.tposePosition(b)?.let { "%.3f".format(it.y / leg) } ?: "-"
        val g = kneeling.skinned.skinner.globals
        fun k(b: HumanBone) = kneeling.avatar.humanoid[b].takeIf { it >= 0 }?.let { "%.3f".format(g[it].translation().y / leg) } ?: "-"
        println(
            "T ポーズ: 股関節 ${t(HumanBone.LEFT_UPPER_LEG)} 膝 ${t(HumanBone.LEFT_LOWER_LEG)} 足首 ${t(HumanBone.LEFT_FOOT)} つま先 ${t(HumanBone.LEFT_TOES)}" +
                " / 片膝立ち: 股関節 ${k(HumanBone.LEFT_UPPER_LEG)} つく膝 ${k(HumanBone.LEFT_LOWER_LEG)} つく足首 ${k(HumanBone.LEFT_FOOT)} つくつま先 ${k(HumanBone.LEFT_TOES)}" +
                " 立てる膝 ${k(HumanBone.RIGHT_LOWER_LEG)} 立てる足首 ${k(HumanBone.RIGHT_FOOT)} 立てるつま先 ${k(HumanBone.RIGHT_TOES)}",
        )
    }

    /** バニラのプレイヤーのモデルの空間（ブロック。+Y が下、−Z が前）から、南を向いて原点に立つときの世界への変換（AvatarRenderer の 0.9375 倍と LivingEntityRenderer の置き方） */
    private fun vanillaRoot() = M4().rotY(180f).scale(VANILLA_MODEL_SCALE).mul(floatArrayOf(-1f, 0f, 0f, 0f, 0f, -1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)).translate(0f, -1.501f, 0f)

    private fun deg(rad: Float) = rad * 180f / PI.toFloat()

    private fun fmt(v: Vec3) = "(%+.3f, %+.3f, %+.3f)".format(v.x, v.y, v.z)

    /**
     * 持ち物の、腕の先の座標（ItemInHandLayer の translate のあと。ブロック）から持ち物のモデルの空間への変換。表示の変換は ItemTransform.apply
     * （左手は translation の x と rotation の y・z を反転し、最後に (−0.5, −0.5, −0.5) ずらす）で、盾とトライデントはそのあと items の定義の scale(1, −1, −1)。
     * 値は shield_blocking・bow・item/generated・trident_in_hand の thirdperson_righthand・thirdperson_lefthand（generated は左手の欄が無いので右手の欄）
     */
    private fun itemTransform(use: String, left: Boolean): M4 {
        fun display(tx: Float, ty: Float, tz: Float, rx: Float, ry: Float, rz: Float, s: Float) =
            M4().translate((if (left) -tx else tx) / 16f, ty / 16f, tz / 16f).rotX(rx).rotY(if (left) -ry else ry).rotZ(if (left) -rz else rz).scale(s).translate(-0.5f, -0.5f, -0.5f)
        return when (use) {
            "shield" -> (if (left) display(11.51f, 7f, 2.5f, 45f, 155f, 0f, 1f) else display(-3.49f, 11f, -2f, 45f, 155f, 0f, 1f))
                .mul(floatArrayOf(1f, 0f, 0f, 0f, 0f, -1f, 0f, 0f, 0f, 0f, -1f, 0f, 0f, 0f, 0f, 1f))
            "trident" -> (if (left) display(3f, 17f, 12f, 0f, 60f, 0f, 1f) else display(11f, 17f, -2f, 0f, 60f, 0f, 1f))
                .mul(floatArrayOf(1f, 0f, 0f, 0f, 0f, -1f, 0f, 0f, 0f, 0f, -1f, 0f, 0f, 0f, 0f, 1f))
            "bow" -> if (left) display(-1f, -2f, 2.5f, -80f, -280f, 40f, 0.9f) else display(-1f, -2f, 2.5f, -80f, 260f, -40f, 0.9f)
            else -> display(0f, 3f, 1f, 0f, 0f, 0f, 0.55f)
        }
    }

    /** 持ち物を、持ち物のモデルの空間から世界への変換 [m] で置いて [solids]（盾の板と取っ手・トライデントの柄と穂先）か [quads]（弓・食べ物の絵 [sprite]）に足す */
    private fun heldItem(use: String, m: M4, sprite: List<Quad>, solids: MutableList<Stage.Solid>, quads: MutableList<Quad>) {
        fun box(x: Float, y: Float, z: Float, dx: Float, dy: Float, dz: Float, top: Int, side: Int) =
            Stage.Solid(List(8) { i -> m.apply((if (i and 1 != 0) x + dx else x) / 16f, (if (i and 2 != 0) y + dy else y) / 16f, (if (i and 4 != 0) z + dz else z) / 16f) }, top, side)
        if (use == "shield") {
            // ShieldModel の板 (−6, −11, −2) 大きさ (12, 22, 1) と取っ手 (−1, −3, −1) 大きさ (2, 6, 6)（ピクセル）
            solids += box(-6f, -11f, -2f, 12f, 22f, 1f, 0x9A7B4F, 0x7E6440)
            solids += box(-1f, -3f, -1f, 2f, 6f, 6f, 0x5E4A30, 0x4E3D28)
            return
        }
        if (use == "trident") {
            // TridentModel の柄 (−0.5, 2, −0.5) 大きさ (1, 25, 1)・根元 (−1.5, 0, −0.5) (3, 2, 1)・左の穂先 (−2.5, −3, −0.5)・真ん中 (−0.5, −4, −0.5)・右 (1.5, −3, −0.5)（ピクセル）
            solids += box(-0.5f, 2f, -0.5f, 1f, 25f, 1f, 0x7FC4BA, 0x5A9990)
            solids += box(-1.5f, 0f, -0.5f, 3f, 2f, 1f, 0x7FC4BA, 0x5A9990)
            solids += box(-2.5f, -3f, -0.5f, 1f, 4f, 1f, 0xB8E6DF, 0x8CC4BC)
            solids += box(-0.5f, -4f, -0.5f, 1f, 4f, 1f, 0xB8E6DF, 0x8CC4BC)
            solids += box(1.5f, -3f, -0.5f, 1f, 4f, 1f, 0xB8E6DF, 0x8CC4BC)
            return
        }
        val r = rot3(m)
        for (q in sprite) {
            quads += Quad(q.corners.map { m.apply(it.x, it.y, it.z) }, apply3(r, q.normal), q.argb)
        }
    }

    /**
     * バニラのプレイヤー（PlayerModel の太い腕の箱。頭・胴・腕・脚）を、南を向いて原点に立つ形で置いた箱。腕の角度は [arms]（右・左の xRot・yRot・zRot）、
     * しゃがむと HumanoidModel.setupAnim と同じく胴を 0.5 倒して頭・胴・腕を下げ、脚を後ろへ下げる
     */
    private fun vanillaPlayer(arms: Array<FloatArray>, crouch: Boolean): List<Stage.Solid> {
        val root = vanillaRoot()
        val c = if (crouch) 1f else 0f
        fun part(px: Float, py: Float, pz: Float, xr: Float, yr: Float, zr: Float, x: Float, y: Float, z: Float, dx: Float, dy: Float, dz: Float, top: Int, side: Int): Stage.Solid {
            val m = root.translate(px / 16f, py / 16f, pz / 16f).rotZ(deg(zr)).rotY(deg(yr)).rotX(deg(xr))
            return Stage.Solid(List(8) { i -> m.apply((if (i and 1 != 0) x + dx else x) / 16f, (if (i and 2 != 0) y + dy else y) / 16f, (if (i and 4 != 0) z + dz else z) / 16f) }, top, side)
        }
        val skin = 0xC99A76
        val skinSide = 0xA97E5E
        val shirt = 0x2C9C9C
        val shirtSide = 0x237F7F
        val pants = 0x3A3A9C
        val pantsSide = 0x2E2E80
        return listOf(
            part(0f, 4.2f * c, 0f, 0f, 0f, 0f, -4f, -8f, -4f, 8f, 8f, 8f, 0x4A3222, skin),
            part(0f, 3.2f * c, 0f, 0.5f * c, 0f, 0f, -4f, 0f, -2f, 8f, 12f, 4f, shirt, shirtSide),
            part(-5f, 2f + 3.2f * c, 0f, arms[0][0], arms[0][1], arms[0][2], -3f, -2f, -2f, 4f, 12f, 4f, skin, skinSide),
            part(5f, 2f + 3.2f * c, 0f, arms[1][0], arms[1][1], arms[1][2], -1f, -2f, -2f, 4f, 12f, 4f, skin, skinSide),
            part(-1.9f, 12f, 4f * c, 0f, 0.005f, 0.005f, -2f, 0f, -2f, 4f, 12f, 4f, pants, pantsSide),
            part(1.9f, 12f, 4f * c, 0f, -0.005f, -0.005f, -2f, 0f, -2f, 4f, 12f, 4f, pants, pantsSide),
        )
    }

    /**
     * 揺れものの揺れ方を、歩いて急に止まり、その場で振り向く動きで描く（`-Dkeshin.check=<.keshin> -Dkeshin.poseOut=<フォルダー>`）。
     * 60 fps で進め、4 フレームごと（15 fps）に右から（`sway-side-000.png`～）と後ろから（`sway-back-000.png`～）描く。カメラはアバターに付いて動く。
     * 0～1 秒は立ったまま、1～2.5 秒は南（+Z）へ 4.3 m/s で歩き（バニラの歩き）、2.5 秒で急に止まり、3～3.4 秒でその場で 180° 振り向いて、4.5 秒まで立ったまま。
     * VRM の揺れもの（vrmSprings）の鎖ごとに、最初の関節から鎖の先（最後の関節。tail があればその仮の先）への向き（最初の関節の親の向きから見たもの）が、
     * 歩き出す前からどれだけずれたか（度）の平均と最大を、描くたびに書き出す。最後に鎖ごとのずれも書き出す
     * 揺れものが前から受ける風の割合は `-Dkeshin.springHeadwind=<0～1>`（指定がなければ [net.reiga7953.keshin.spring.SpringSimulator.HEADWIND]）、
     * 描く向きは `-Dkeshin.swayViews=side,back` で変えられる（`none` なら描かずに測るだけ）。
     * 揺れもの（PhysBone と VRM）が回す骨ごとの、子への向き（骨の親の向きから見たもの）の歩き出す前からのずれの、骨の平均を、場面ごとにまとめて書き出す。
     * PhysBone の揺れものごとの、根元の点から最後の点への向き（根元の親の向きから見たもの）のずれも、場面ごとに `spring` で始まる行（タブ区切り）に書き出す
     */
    @Test
    fun drawsSpringSway() {
        val out = System.getProperty("keshin.poseOut")?.takeIf { it.isNotEmpty() }?.let { File(it) } ?: return
        val stage = Stage.load(out) ?: return
        val yAxis = Vec3(0f, 1f, 0f)
        val driver = stage.driver()
        System.getProperty("keshin.springHeadwind")?.toFloatOrNull()?.let {
            driver.springs.headwind = it
            driver.vrmSprings.headwind = it
        }
        val views = System.getProperty("keshin.swayViews")?.split(',')?.map { it.trim() } ?: listOf("side", "back")
        val globals = driver.skinned.skinner.globals
        val dt = 1f / 60f
        val chains = stage.a.springs.vrmSprings
        fun directions() = chains.map { s ->
            val last = s.joints.last()
            val end = last.tail?.let { globals[last.node].transformPoint(it) } ?: globals[last.node].translation()
            val first = s.joints.first().node
            val parent = stage.a.nodes[first].parent
            val back = if (parent >= 0) globals[parent].rotation().conjugate() else Quat.IDENTITY
            back.rotate(end - globals[first].translation()).normalized()
        }
        fun angles(base: List<Vec3>) = directions().zip(base) { now, then -> Math.toDegrees(kotlin.math.acos(now.dot(then).coerceIn(-1f, 1f)).toDouble()) }
        var settled: List<Vec3>? = null
        val bones = stage.a.nodes.indices.filter { (driver.springs.moves(it) || driver.vrmSprings.moves(it)) && stage.a.nodes[it].children.isNotEmpty() }
        fun boneDirs() = bones.map { n ->
            val p = stage.a.nodes[n].parent
            val back = if (p >= 0) globals[p].rotation().conjugate() else Quat.IDENTITY
            back.rotate(globals[stage.a.nodes[n].children[0]].translation() - globals[n].translation()).normalized()
        }
        var boneBase: List<Vec3>? = null
        val springs = stage.a.springs.springs
        fun springDirs() = springs.indices.map { i ->
            val points = ArrayList<Vec3>()
            driver.springs.forEachPoint(i) { p, _ -> points += p }
            if (points.size < 2) null else {
                val p = stage.a.nodes[springs[i].root].parent
                val back = if (p >= 0) globals[p].rotation().conjugate() else Quat.IDENTITY
                back.rotate(points.last() - points.first()).normalized()
            }
        }
        var springBase: List<Vec3?>? = null
        // 場面（名前・始まり・終わり・最大を取るか）と、フレームごとの骨の平均のずれ
        class Phase(val label: String, val from: Float, val to: Float, val peak: Boolean, val values: ArrayList<Double> = ArrayList(), val perSpring: Array<ArrayList<Double>> = Array(springs.size) { ArrayList() })
        val phases = listOf(
            Phase("歩いているあいだ（1.5～2.5 秒）の平均", 1.5f, 2.5f, false), Phase("止まったあと（2.5～3 秒）の最大", 2.5f, 3f, true),
            Phase("振り向くとき（3～3.6 秒）の最大", 3f, 3.6f, true), Phase("最後（4～4.5 秒）の平均", 4f, 4.5f, false),
        )
        var z = 0f
        var yaw = 0f
        var swing = 0f
        var shot = 0
        for (f in 0 until (4.5f / dt).toInt()) {
            val t = f * dt
            val walking = t >= 1f && t < 2.5f
            if (walking) {
                z += 4.3f * dt
                // バニラの WalkAnimationState は 1 tick に歩きの強さ（4.3 m/s なら 0.86）だけ進む
                swing += 0.86f * 20f * dt
            }
            if (t >= 3f && t < 3.4f) yaw += 180f / 0.4f * dt
            val at = stage.place(Vec3(0f, 0f, z), Quat.axisAngle(yAxis, yaw * PI.toFloat() / 180f))
            val input = if (walking) MotionInput(onGround = true, limbSwing = swing, limbSwingAmount = 0.86f, forwardSpeed = 4.3f) else MotionInput(onGround = true)
            if (settled == null && walking) settled = directions()
            if (boneBase == null && walking) boneBase = boneDirs()
            if (springBase == null && walking) springBase = springDirs()
            driver.update(input, BuiltinInput(isLocal = true, grounded = true), dt, at)
            boneBase?.let { base ->
                val mean = boneDirs().zip(base) { now, then -> Math.toDegrees(kotlin.math.acos(now.dot(then).coerceIn(-1f, 1f)).toDouble()) }.average()
                for (ph in phases) if (t >= ph.from && t < ph.to) ph.values += mean
            }
            springBase?.let { base ->
                val now = springDirs()
                for (ph in phases) if (t >= ph.from && t < ph.to) for (i in springs.indices) {
                    val a = base[i] ?: continue
                    val b = now[i] ?: continue
                    ph.perSpring[i] += Math.toDegrees(kotlin.math.acos(a.dot(b).coerceIn(-1f, 1f)).toDouble())
                }
            }
            if (f % 4 != 0) continue
            val meshes = stage.meshes(driver, at)
            val pos = Vec3(0f, 0f, z)
            val target = pos + Vec3(0f, 0.9f, 0f)
            if ("side" in views) stage.draw(meshes, emptyList(), 0f, pos + Vec3(2.8f, 1.1f, 0f), target, yAxis, "sway-side-%03d.png".format(shot))
            if ("back" in views) stage.draw(meshes, emptyList(), 0f, pos + Vec3(0f, 1.2f, -2.8f), target, yAxis, "sway-back-%03d.png".format(shot))
            val base = settled
            if (base != null && chains.isNotEmpty()) {
                val a = angles(base)
                println("  %03d  %.2f 秒  ずれ 平均 %5.1f°  最大 %5.1f°".format(shot, t, a.average(), a.max()))
            }
            shot++
        }
        settled?.let { base -> for ((s, a) in chains.zip(angles(base))) println("  %-40s 関節 %2d  ずれ %5.1f°".format(s.name, s.joints.size, a)) }
        println("揺れものが回す骨 ${bones.size} 本の、歩き出す前からのずれ（骨の平均）")
        for (ph in phases) println("  %-28s %5.1f°".format(ph.label, if (ph.peak) ph.values.max() else ph.values.average()))
        for (i in springs.indices) {
            if (phases.any { it.perSpring[i].isEmpty() }) continue
            var points = 0
            driver.springs.forEachPoint(i) { _, _ -> points++ }
            println("spring\t$i\t${springs[i].name}\t${stage.a.nodes[springs[i].root].name}\t$points\t" + phases.joinToString("\t") { ph -> "%.1f".format(if (ph.peak) ph.perSpring[i].max() else ph.perSpring[i].average()) })
        }
        println("VRM の揺れもの ${chains.size} 本。揺れ方の絵: ${out.absolutePath}")
    }

    /**
     * アバターの全身を描く舞台（[drawsSleeping]・[drawsRiding] など）。姿勢はゲームと同じ [AvatarDriver]（モーション・手の形・ギミック・揺れもの・コンストレイント）で作り、
     * 置き方（[Placement]。モデル空間からプレイヤーの位置が原点のブロック単位へ。揺れものの重力の向きもこれで決まる）で世界へ置く。絵は 960×540
     */
    private class Stage(val a: Avatar, val s: Float, val out: File) {
        private val textures = Textures(a)
        private val prims = a.meshes.flatMap { it.primitives }

        /** 世界の位置・法線・UV の三角形（3 頂点ずつ）。[bone] は頂点の体の部位（[BodyParts.bones]。揺れもので動く頂点は -1） */
        class Mesh(val material: Int, val p: FloatArray, val n: FloatArray, val t: FloatArray, val bone: IntArray) {
            /** 上へ [dy] 動かす */
            fun lift(dy: Float) {
                for (i in 0 until p.size / 3) p[i * 3 + 1] += dy
            }
        }

        /** 1 色の箱。[corners] は 8 つの角で、番号のビット 0・1・2 が x・y・z の大きい側（向きを変えた箱でも、この並びを保つ）。上を向いた面は [top]、ほかは [side] で塗る */
        class Solid(val corners: List<Vec3>, val top: Int, val side: Int) {
            companion object {
                /** 箱の 6 つの面（角の番号） */
                val FACES = listOf(intArrayOf(0, 2, 6, 4), intArrayOf(1, 3, 7, 5), intArrayOf(0, 1, 5, 4), intArrayOf(2, 3, 7, 6), intArrayOf(0, 1, 3, 2), intArrayOf(4, 5, 7, 6))

                fun box(min: Vec3, max: Vec3, top: Int, side: Int) =
                    Solid(List(8) { i -> Vec3(if (i and 1 != 0) max.x else min.x, if (i and 2 != 0) max.y else min.y, if (i and 4 != 0) max.z else min.z) }, top, side)

                /**
                 * バニラの馬（AbstractEquineModel の胴・脚・首・頭と EquineSaddleModel の鞍。HorseRenderer の 1.1 倍）を、南（+Z）を向けて、
                 * 乗る点（馬の足元から 1.44375 上）が高さ [seat] に来るよう置いた箱。最初が胴、次が鞍。尾とたてがみは描かない。
                 * モデルの空間（1/16 ブロック。y は下向きで 24 が足元、頭は −Z）から世界へは、LivingEntityRenderer と同じく Ry(180°)·scale(−1, −1, 1) と 1.501 の下げを通すので、
                 * x はそのまま、高さは 24.016 − y、z は −z
                 */
                fun horse(seat: Float): List<Solid> {
                    val k = 1.1f / 16f
                    val ground = seat - 1.44375f
                    fun w(x: Float, y: Float, z: Float) = Vec3(x * k, ground + (24.016f - y) * k, -z * k)
                    // 回らない部品: モデルの空間の角（支点 + 箱の始まり）と大きさ、ふくらませる量
                    fun part(x: Float, y: Float, z: Float, dx: Float, dy: Float, dz: Float, g: Float, top: Int, side: Int) = Solid(List(8) { i ->
                        w(if (i and 1 != 0) x + dx + g else x - g, if (i and 2 != 0) y + dy + g else y - g, if (i and 4 != 0) z + dz + g else z - g)
                    }, top, side)
                    // 首から上（headParts。支点 (0, 4, −12) で X のまわりに 30° 回る）の部品
                    val c = cos(PI / 6).toFloat()
                    val sn = sin(PI / 6).toFloat()
                    fun head(x: Float, y: Float, z: Float, dx: Float, dy: Float, dz: Float, top: Int, side: Int) = Solid(List(8) { i ->
                        val px = if (i and 1 != 0) x + dx else x
                        val py = if (i and 2 != 0) y + dy else y
                        val pz = if (i and 4 != 0) z + dz else z
                        w(px, 4f + py * c - pz * sn, -12f + py * sn + pz * c)
                    }, top, side)
                    val coat = 0x8B5A2B
                    val coatSide = 0x6E4520
                    val leather = 0x4A2E16
                    return listOf(
                        part(-5f, 3f, -12f, 10f, 10f, 22f, 0.05f, coat, coatSide),
                        part(-5f, 3f, -4f, 10f, 9f, 9f, 0.5f, leather, leather),
                        part(1f, 12.99f, 6f, 4f, 11f, 4f, 0f, coat, coatSide),
                        part(-5f, 12.99f, 6f, 4f, 11f, 4f, 0f, coat, coatSide),
                        part(1f, 12.99f, -11.9f, 4f, 11f, 4f, 0f, coat, coatSide),
                        part(-5f, 12.99f, -11.9f, 4f, 11f, 4f, 0f, coat, coatSide),
                        head(-2.05f, -6f, -2f, 4.1f, 12f, 7f, coat, coatSide),
                        head(-3f, -11f, -2f, 6f, 5f, 7f, coat, coatSide),
                        head(-2f, -11f, -7f, 4f, 5f, 5f, coat, coatSide),
                    )
                }
            }
        }

        fun driver() = AvatarDriver(a)

        fun place(at: Vec3, rotation: Quat) = Placement(at.x.toDouble(), at.y.toDouble(), at.z.toDouble(), rotation, s)

        /** 骨 [bone] の付け根の、置き方 [at] での世界の位置。骨が無ければ null */
        fun boneAt(driver: AvatarDriver, at: Placement, bone: HumanBone): Vec3? = a.humanoid[bone].takeIf { it >= 0 }?.let {
            Vec3(at.x.toFloat(), at.y.toFloat(), at.z.toFloat()) + at.rotation.rotate(driver.skinned.skinner.globals[it].translation() * at.scale)
        }

        /** [frames] フレーム（[dt] 秒ずつ）進める */
        fun run(driver: AvatarDriver, input: MotionInput, at: Placement, frames: Int, dt: Float = 1f / 20f) {
            repeat(frames) { driver.update(input, BuiltinInput(isLocal = true, grounded = true), dt, at) }
        }

        /** いまの姿勢の、見えているプリミティブの三角形を、置き方 [at] で世界へ置いて返す */
        fun meshes(driver: AvatarDriver, at: Placement): List<Mesh> {
            val model = Mat4.fromTRS(Vec3(at.x.toFloat(), at.y.toFloat(), at.z.toFloat()), at.rotation, Vec3(s, s, s))
            val meshes = ArrayList<Mesh>()
            for (primitive in 0 until a.primitiveCount) {
                if (!driver.skinned.primitiveVisible(primitive)) continue
                val p = ArrayList<Float>()
                val n = ArrayList<Float>()
                val t = ArrayList<Float>()
                driver.skinned.emitPrimitive(primitive, object : VertexSink {
                    override fun vertex(x: Float, y: Float, z: Float, u: Float, v: Float, nx: Float, ny: Float, nz: Float) {
                        val w = model.transformPoint(Vec3(x, y, z))
                        val wn = at.rotation.rotate(Vec3(nx, ny, nz))
                        p += w.x; p += w.y; p += w.z
                        n += wn.x; n += wn.y; n += wn.z
                        t += u; t += v
                    }
                })
                val bones = driver.bodyParts.bones[primitive]
                val indices = prims[primitive].indices
                if (p.isNotEmpty()) meshes += Mesh(driver.materialOf(primitive), p.toFloatArray(), n.toFloatArray(), t.toFloatArray(), IntArray(p.size / 3) { bones[indices[it]] })
            }
            return meshes
        }

        /**
         * [measure]（[AvatarDriver.lowestTrunk] など。モデルの空間の向きとの内積がいちばん小さい頂点の値）で測った、いちばん低いところの世界の高さ。
         * 世界の高さ = at.y + s·(R·p).y なので、モデルの空間では s·Rᵀ·(0, 1, 0) の向きに測る（mod が体をベッドや乗る点に合わせるのと同じ測り方）
         */
        fun lowest(at: Placement, measure: (Float, Float, Float) -> Float): Float {
            val up = at.rotation.conjugate().rotate(Vec3(0f, 1f, 0f)) * at.scale
            return measure(up.x, up.y, up.z) + at.y.toFloat()
        }

        /** 高さ [floorY] の市松の床と [solids]・[quads]（世界の位置の、持ち物の絵の面）とアバターを、[eye] から [target] を向いて（上は [up]）描いて [file] に書く */
        fun draw(meshes: List<Mesh>, solids: List<Solid>, floorY: Float, eye: Vec3, target: Vec3, up: Vec3, file: String, quads: List<Quad> = emptyList()) {
            val f = (target - eye).normalized()
            val r = f.cross(up).normalized()
            val u = r.cross(f)
            fun cam(w: Vec3): Vec3 { val d = w - eye; return Vec3(d.dot(r), d.dot(u), -d.dot(f)) }
            fun camDir(w: Vec3) = Vec3(w.dot(r), w.dot(u), -w.dot(f))
            val frame = Frame(960, 540)
            fun quad(c: List<Vec3>, normal: Vec3, rgb: Int) {
                val k = c.map { cam(it) }
                val nn = camDir(normal)
                frame.flat(k[0], k[1], k[2], nn, rgb)
                frame.flat(k[0], k[2], k[3], nn, rgb)
            }
            // 床は 1 ブロックごとの市松（目より後ろに頂点がある三角形は描かれないので、小さく分ける）
            for (gx in -4 until 4) for (gz in -5 until 4) {
                val x0 = gx - 0.5f
                val z0 = gz - 0.5f
                quad(listOf(Vec3(x0, floorY, z0), Vec3(x0 + 1f, floorY, z0), Vec3(x0 + 1f, floorY, z0 + 1f), Vec3(x0, floorY, z0 + 1f)), Vec3(0f, 1f, 0f), if ((gx + gz) % 2 == 0) 0x9C7B52 else 0x8A6C47)
            }
            for (b in solids) for (face in Solid.FACES) {
                val c = face.map { b.corners[it] }
                val normal = (c[1] - c[0]).cross(c[3] - c[0]).normalized()
                quad(c, normal, if (abs(normal.y) > 0.7f && c.sumOf { it.y.toDouble() } >= b.corners.sumOf { it.y.toDouble() } / 2) b.top else b.side)
            }
            for (q in quads) quad(q.corners, q.normal, q.argb)
            for (m in meshes) {
                val p = FloatArray(m.p.size)
                val n = FloatArray(m.n.size)
                for (i in 0 until m.p.size / 3) {
                    val c = cam(Vec3(m.p[i * 3], m.p[i * 3 + 1], m.p[i * 3 + 2]))
                    val d = camDir(Vec3(m.n[i * 3], m.n[i * 3 + 1], m.n[i * 3 + 2]))
                    p[i * 3] = c.x; p[i * 3 + 1] = c.y; p[i * 3 + 2] = c.z
                    n[i * 3] = d.x; n[i * 3 + 1] = d.y; n[i * 3 + 2] = d.z
                }
                frame.triangles(a, p, n, m.t, IntArray(m.p.size / 3) { it }, m.material, textures)
            }
            ImageIO.write(frame.image(), "png", File(out, file))
        }

        /** 部位ごとに、体（揺れもので動くところを除く）のいちばん低い頂点の、高さ [surfaceY] の面（[label]）からの高さ（cm。負なら下に出ている）を書き出す */
        fun report(meshes: List<Mesh>, surfaceY: Float, label: String) {
            val low = FloatArray(HumanBone.entries.size) { Float.MAX_VALUE }
            for (m in meshes) for (i in 0 until m.p.size / 3) {
                if (m.bone[i] < 0) continue
                low[m.bone[i]] = min(low[m.bone[i]], m.p[i * 3 + 1] - surfaceY)
            }
            val fingers = listOf("_THUMB_", "_INDEX_", "_MIDDLE_", "_RING_", "_LITTLE_")
            fun isFinger(b: HumanBone) = fingers.any { it in b.name }
            fun fingersLow(side: String) = HumanBone.entries.filter { isFinger(it) && it.name.startsWith(side) }.minOf { low[it.ordinal] }
            println(
                "  ${label}からの高さ（cm）: " + HumanBone.entries.filter { low[it.ordinal] < Float.MAX_VALUE && !isFinger(it) }.joinToString("、") { "$it ${"%+.1f".format(low[it.ordinal] * 100f)}" } +
                    "、左手の指 ${"%+.1f".format(fingersLow("LEFT") * 100f)}、右手の指 ${"%+.1f".format(fingersLow("RIGHT") * 100f)}",
            )
        }

        /** 部位ごとに、体（揺れもので動くところを除く）の頂点が、向きを変えていない箱 [box]（[label]）の中へ入ったいちばん深いところ（いちばん近い面までの cm）を書き出す */
        fun reportInside(meshes: List<Mesh>, box: Solid, label: String) {
            val lo = Vec3(box.corners.minOf { it.x }, box.corners.minOf { it.y }, box.corners.minOf { it.z })
            val hi = Vec3(box.corners.maxOf { it.x }, box.corners.maxOf { it.y }, box.corners.maxOf { it.z })
            val deep = FloatArray(HumanBone.entries.size)
            for (m in meshes) for (i in 0 until m.p.size / 3) {
                if (m.bone[i] < 0) continue
                val x = m.p[i * 3]; val y = m.p[i * 3 + 1]; val z = m.p[i * 3 + 2]
                val d = minOf(minOf(x - lo.x, hi.x - x), minOf(y - lo.y, hi.y - y), minOf(z - lo.z, hi.z - z))
                if (d > deep[m.bone[i]]) deep[m.bone[i]] = d
            }
            val inside = HumanBone.entries.filter { deep[it.ordinal] > 0f }
            println("  ${label}にめり込んだ深さ（cm）: " + if (inside.isEmpty()) "なし" else inside.joinToString("、") { "$it ${"%.1f".format(deep[it.ordinal] * 100f)}" })
        }

        companion object {
            /** `-Dkeshin.check=<.keshin>`（と `-Dkeshin.eyeHeight`）のアバターで、絵を [out] に書く舞台を作る。指定が無ければ null */
            fun load(out: File): Stage? {
                val path = System.getProperty("keshin.check")?.takeIf { it.isNotEmpty() } ?: return null
                out.mkdirs()
                val limits = KeshinLimits.DEFAULT.copy(
                    maxFileBytes = Int.MAX_VALUE, maxTriangles = Int.MAX_VALUE, maxVertices = Int.MAX_VALUE, maxModelBytes = Int.MAX_VALUE,
                    maxSpringChains = Int.MAX_VALUE, maxColliders = Int.MAX_VALUE, maxTextureMemoryBytes = Long.MAX_VALUE,
                )
                val a = KeshinReader.read(File(path).readBytes(), limits)
                val eye = System.getProperty("keshin.eyeHeight")?.toFloatOrNull() ?: HeightScale.defaultEyeHeight(a.meta.baseHeight)
                return Stage(a, HeightScale.avatarRenderScaleForEye(eye), out)
            }
        }
    }

    /** 持ち物の絵の 1 ピクセル分の面（item/generated と同じく、表は z = 8.5/16、裏は 7.5/16、横は隣が透明な辺だけ） */
    private class Quad(val corners: List<Vec3>, val normal: Vec3, val argb: Int)

    private fun itemQuads(img: BufferedImage): List<Quad> {
        val w = img.width
        val h = img.height
        fun opaque(x: Int, y: Int) = x in 0 until w && y in 0 until h && (img.getRGB(x, y) ushr 24) > 0
        val z0 = 7.5f / 16f
        val z1 = 8.5f / 16f
        val out = ArrayList<Quad>()
        for (y in 0 until h) for (x in 0 until w) {
            if (!opaque(x, y)) continue
            val c = img.getRGB(x, y)
            val x0 = x.toFloat() / w
            val x1 = (x + 1f) / w
            val top = 1f - y.toFloat() / h
            val bottom = 1f - (y + 1f) / h
            out += Quad(listOf(Vec3(x0, bottom, z1), Vec3(x1, bottom, z1), Vec3(x1, top, z1), Vec3(x0, top, z1)), Vec3(0f, 0f, 1f), c)
            out += Quad(listOf(Vec3(x1, bottom, z0), Vec3(x0, bottom, z0), Vec3(x0, top, z0), Vec3(x1, top, z0)), Vec3(0f, 0f, -1f), c)
            if (!opaque(x - 1, y)) out += Quad(listOf(Vec3(x0, bottom, z0), Vec3(x0, bottom, z1), Vec3(x0, top, z1), Vec3(x0, top, z0)), Vec3(-1f, 0f, 0f), c)
            if (!opaque(x + 1, y)) out += Quad(listOf(Vec3(x1, bottom, z1), Vec3(x1, bottom, z0), Vec3(x1, top, z0), Vec3(x1, top, z1)), Vec3(1f, 0f, 0f), c)
            if (!opaque(x, y - 1)) out += Quad(listOf(Vec3(x0, top, z1), Vec3(x1, top, z1), Vec3(x1, top, z0), Vec3(x0, top, z0)), Vec3(0f, 1f, 0f), c)
            if (!opaque(x, y + 1)) out += Quad(listOf(Vec3(x0, bottom, z0), Vec3(x1, bottom, z0), Vec3(x1, bottom, z1), Vec3(x0, bottom, z1)), Vec3(0f, -1f, 0f), c)
        }
        return out
    }

    /** 行列の回転の部分（行優先の 3×3。大きさは同じ倍率として列ごとに長さ 1 にする） */
    private fun rot3(m: M4): FloatArray {
        val r = FloatArray(9)
        for (c in 0 until 3) {
            val len = sqrt(m.m[c] * m.m[c] + m.m[4 + c] * m.m[4 + c] + m.m[8 + c] * m.m[8 + c])
            for (row in 0 until 3) r[row * 3 + c] = m.m[row * 4 + c] / len
        }
        return r
    }

    private fun apply3(r: FloatArray, v: Vec3) = Vec3(r[0] * v.x + r[1] * v.y + r[2] * v.z, r[3] * v.x + r[4] * v.y + r[5] * v.z, r[6] * v.x + r[7] * v.y + r[8] * v.z)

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

        /** core の [Mat4]（列優先）にする */
        fun toMat4() = Mat4(FloatArray(16) { k -> m[(k % 4) * 4 + k / 4] })

        fun scale(s: Float) = mul(floatArrayOf(s, 0f, 0f, 0f, 0f, s, 0f, 0f, 0f, 0f, s, 0f, 0f, 0f, 0f, 1f))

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

        fun part(a: Avatar, part: FirstPersonArm.Part, materialIndex: Int, textures: Textures) =
            triangles(a, part.positions, part.normals, part.uvs, part.indices, materialIndex, textures)

        /** 三角形（[p]・[n] はカメラの空間の位置と法線、[t] は UV、[idx] は 3 つで 1 枚の頂点の番号）を、アバター [a] のマテリアル [materialIndex] の色と画像で塗る */
        fun triangles(a: Avatar, p: FloatArray, n: FloatArray, t: FloatArray, idx: IntArray, materialIndex: Int, textures: Textures) {
            val material = a.materials.getOrNull(materialIndex)
            val texture = material?.image?.takeIf { it >= 0 }?.let { textures[it] }
            val base = material?.baseColor ?: floatArrayOf(1f, 1f, 1f, 1f)
            val cutout = material != null && material.alphaMode != AlphaMode.OPAQUE
            val doubleSided = material?.doubleSided == true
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

        /** 1 色の三角形を、両面とも奥行きを比べて塗る（持ち物の絵の 1 ピクセル分の面） */
        fun flat(p0: Vec3, p1: Vec3, p2: Vec3, n: Vec3, argb: Int) {
            val s0 = project(p0) ?: return
            val s1 = project(p1) ?: return
            val s2 = project(p2) ?: return
            val area = (s1[0] - s0[0]) * (s2[1] - s0[1]) - (s2[0] - s0[0]) * (s1[1] - s0[1])
            if (abs(area) < 1e-6f) return
            val light = 0.5f + 0.5f * abs(n.x * LX + n.y * LY + n.z * LZ)
            val rgb = (((argb shr 16 and 0xFF) * light).toInt() shl 16) or (((argb shr 8 and 0xFF) * light).toInt() shl 8) or ((argb and 0xFF) * light).toInt()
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
                depth[i] = iw
                color[i] = rgb
            }
        }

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

        /** バニラのプレイヤーのモデルを描く倍率（AvatarRenderer.scale） */
        private const val VANILLA_MODEL_SCALE = 0.9375f
    }
}
