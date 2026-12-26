package net.reiga7953.keshin.format

import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.anim.FirstPersonArm
import net.reiga7953.keshin.anim.HumanoidRig
import net.reiga7953.keshin.anim.MotionInput
import net.reiga7953.keshin.anim.MotionLibrary
import net.reiga7953.keshin.anim.MotionPlayer
import net.reiga7953.keshin.anim.MotionSlot
import net.reiga7953.keshin.avatar.AvatarDriver
import net.reiga7953.keshin.constraint.ConstraintSolver
import net.reiga7953.keshin.gimmick.GimmickRuntime
import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.model.Avatar
import net.reiga7953.keshin.model.ControlType
import net.reiga7953.keshin.model.Shading
import net.reiga7953.keshin.model.allows
import net.reiga7953.keshin.scale.HeightScale
import net.reiga7953.keshin.shading.ToonLight
import net.reiga7953.keshin.shading.ToonShading
import net.reiga7953.keshin.shading.ToonTable
import net.reiga7953.keshin.skin.Skinner
import net.reiga7953.keshin.spring.Placement
import net.reiga7953.keshin.spring.SpringSimulator
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * 手元の `.keshin` を読み、読めるかどうかと中身の数を出す（CLI で変換したファイルの確かめに使う）。
 * `./gradlew :core:test --tests "*CheckFileTest*" -Dkeshin.check=<ファイル>` で走らせ、指定がなければ何もしない。
 * サーバー設定で上限を上げたときと同じように読むには `-Dkeshin.maxTriangles=<数>` などを足す
 * （maxTriangles・maxVertices・maxFileBytes・maxModelBytes・maxSpringChains・maxColliders・maxTextureMemoryMiB）。
 * ギミックがあれば、再生の 1 フレームの時間（Mod と同じく、パラメーターを進めて表示・シェイプキー・マテリアル・骨の結果を取り出すまで）と、
 * 最初の状態で描くメッシュとポリゴンの数と、表情メニューの項目ごとに押したとき（つまみは初期値が 0.5 未満なら 1、以上なら 0 にしたとき）
 * 2 秒流して最初の状態から変わったもの（出る・消えるメッシュ、動いたシェイプキー、差し替えたマテリアル枠、姿勢が変わったノード、
 * 動き出す・止まる揺れものの数）を出す。
 * `-Dkeshin.simulate=<フレーム数>` を足すと、歩いて回る動きで揺れものとコンストレイントを動かし
 * （Mod と同じ順番。揺れものとコンストレイントは、ギミックの最初の状態で動くものだけ）、
 * 1 フレームの時間と骨の長さの狂い、コンストレイントで動くノードがいちばん大きく動いた距離を出す。
 * 動く揺れものが当たるコライダーのうち、最初の状態で隠れているノードに付いたものの数も出す
 * （コライダーの部品を持つ物体はファイルに無いので、Keshin ではそのまま当たる）。
 * 自分が掴める揺れもの（allowGrabbing が自分を許し、太さのある骨があるもの）の数と、そのうち見えるメッシュを動かす骨が無いため Mod では掴めないもの
 * （骨が動かす隠れたメッシュと一緒に。メッシュを 1 つも動かさない揺れものは、Mod と同じく PhysBone のパラメーターがギミックにあれば掴める）も出す。
 * `-Dkeshin.springInfo=<名前の一部>,<名前の一部>…` を足すと、揺れものの名前か、根元とその下のノードの名前にどれかを含む揺れものごとに、
 * 最初の状態で動くか、許可、半径、点の数、掴めるか（見えるメッシュで絞る前と後）、骨が動かすメッシュと見えるか、
 * 先の点を前（+Z）から通る光線で Mod と同じく選んだ揺れものと点を出す。
 * 名前にどれかを含むノードを動かすコンストレイント（種類と元のノード）と、そのノードに頂点の重みがあるメッシュも出す。
 * `-Dkeshin.grabCheck=<揺れものの名前>` を足すと、マシュマロ PB の胸（Grabbing_L など）を Unity で測ったときと同じに掴み、
 * 胸のまわりの点の位置を Unity の座標で毎フレーム出す（Unity の値と比べるため）。FX が掴んだことを受けてコライダーを有効にするかも出す。
 * コンストレイントがあれば、初期姿勢のまま解いたときに、動かすノードが初期姿勢からどれだけずれるかを出す
 * （Unity に保存された姿勢と式が合っていれば、ずれはほぼ 0）。
 * アバター自身のモーションがあれば、状態ごとに Mod と同じ流し方で 2 秒動かし、足首の高さ（いちばん低いところ）と腰の高さの幅を出す
 * （足首は初期姿勢での高さとの差。体の位置の単位が合っていれば、地面に着く状態で 0 に近い）。
 * 一人称の腕（[FirstPersonArm]）の三角形の数と、ふだんと叩いたときの肩・肘・手首の位置（カメラの空間）と画面の上の位置も出す
 * （動きを絵で見るには [net.reiga7953.keshin.anim.FirstPersonArmSheetTest]）。
 * 手の形（motions.json の hand.left.*・hand.right.*）があれば、ジェスチャーごとに、書いた指の骨の数と、初期姿勢・ジェスチャー 0 からいちばん曲がった骨の角度、
 * [net.reiga7953.keshin.anim.HandShapes] で当てた結果が手の形と合うかを出す。
 * 寝姿勢（gimmick.json の poses）があれば、値ごとに、しゃがんで寝姿勢にしたときの腰と目（カメラ）の高さ、Humanoid の骨のいちばん低いところと高いところを出す
 * （再生位置をパラメーターで決めるものは 0・0.5・1 で）。
 * 目の高さは `-Dkeshin.eyeHeight=<m>` で変えられる（指定がなければ初期値の、身長の 0.9 倍）。
 * 影（設計書「lilToon の影」）は、影を付ける・光らない・バニラの光のままのマテリアルの数と、最初に描くメッシュでポリゴンの多いマテリアルの
 * 影の値（いちばん暗いところ・その上・境目あたりで元の色に掛ける色）と、Mod と同じく頂点ごとに影の色を引く 1 フレームの時間を出す。
 * 結果はテストの結果（build/test-results）の標準出力に残る。
 */
class CheckFileTest {
    @Test
    fun readsTheGivenFile() {
        val path = System.getProperty("keshin.check")?.takeIf { it.isNotEmpty() } ?: return
        val d = KeshinLimits.DEFAULT
        fun int(name: String, default: Int) = System.getProperty("keshin.$name")?.toInt() ?: default
        val limits = d.copy(
            maxTriangles = int("maxTriangles", d.maxTriangles),
            maxVertices = int("maxVertices", d.maxVertices),
            maxFileBytes = int("maxFileBytes", d.maxFileBytes),
            maxModelBytes = int("maxModelBytes", d.maxModelBytes),
            maxSpringChains = int("maxSpringChains", d.maxSpringChains),
            maxColliders = int("maxColliders", d.maxColliders),
            maxTextureMemoryBytes = System.getProperty("keshin.maxTextureMemoryMiB")?.toLong()?.let { it * 1024 * 1024 } ?: d.maxTextureMemoryBytes,
        )
        val a = KeshinReader.read(File(path).readBytes(), limits)
        println("読めました: ${a.meta.name}（${a.meta.source}、基準身長 ${a.meta.baseHeight} m）")
        println("ノード ${a.nodes.size}、スキン ${a.skins.size}、メッシュ ${a.meshes.size}、プリミティブ ${a.primitiveCount}")
        println("ポリゴン ${a.triangleCount}、頂点 ${a.vertexCount}、シェイプキー ${a.morphCount}、マテリアル ${a.materials.size}、画像 ${a.images.size}")
        println("ギミックのパラメーター ${a.gimmick.parameters.size}、揺れもの ${a.springs.springs.size}、コライダー ${a.springs.colliders.size}")
        val shaders = a.shaders
        println("変換シェーダー: プログラム ${shaders.programs.size}、GLSL ${shaders.programs.sumOf { it.passes.size }} 個、マテリアル ${shaders.materials.count { it != null }}、表示 ${shaders.notices.size}")
        checkShading(a)
        if (a.constraints.list.isNotEmpty()) checkConstraintsAtRest(a)
        if (a.motions.motions.isNotEmpty()) checkMotions(a)
        checkHandShapes(a)
        checkPoses(a)
        checkGimmick(a)
        checkFirstPersonArms(a)
        System.getProperty("keshin.grabCheck")?.takeIf { it.isNotEmpty() }?.let { checkGrab(a, it) }

        val frames = int("simulate", 0)
        if (frames <= 0) return
        val skinner = Skinner(a)
        val gimmick = GimmickRuntime(a).also { it.update(0f) }
        // Mod と同じく、メッシュを動かさない揺れものは PhysBone のパラメーターがギミックにあるものだけ掴める
        val drives = { i: Int -> a.springs.springs[i].parameter?.let { p -> AvatarDriver.SPRING_SUFFIXES.any { gimmick.paramIndexOf(p + it) >= 0 } } == true }
        val sim = SpringSimulator(a, skinner, drives)
        val solver = ConstraintSolver(a, skinner).also { it.dependOnSprings(sim::moves) }
        val active = { i: Int -> gimmick.springEnabled(i) && gimmick.nodeShown(a.springs.springs[i].owner) }
        val constraintActive = { i: Int -> gimmick.constraintEnabled(i) && gimmick.nodeShown(a.constraints.list[i].owner) }
        println("揺れもの: ギミックの最初の状態で動くもの ${a.springs.springs.indices.count(active)} / ${a.springs.springs.size}")
        val hiddenColliders = a.springs.springs.indices.filter(active).flatMap { a.springs.springs[it].colliders.asIterable() }.distinct().filter { !gimmick.nodeShown(a.springs.colliders[it].node) }
        if (hiddenColliders.isNotEmpty()) {
            println("  動く揺れものが当たる、隠れたノードのコライダー ${hiddenColliders.size} 個: " + hiddenColliders.take(6).joinToString("、") { "「${a.springs.colliders[it].name}」" })
        }
        if (a.constraints.list.isNotEmpty()) println("コンストレイント: ギミックの最初の状態で解くもの ${a.constraints.list.indices.count(constraintActive)} / ${a.constraints.list.size}")
        skinner.update()
        val rest = Array(a.nodes.size) { skinner.globals[it].translation() }
        val constrained = a.constraints.list.indices.filter(constraintActive).map { a.constraints.list[it].node }.distinct()
        val moved = FloatArray(a.nodes.size)
        var nanos = 0L
        for (f in 0 until frames) {
            // 3 m/s で円を描いて歩く
            val angle = f * 0.02
            val where = Placement(Math.sin(angle) * 9.0, 0.0, Math.cos(angle) * 9.0, Quat.axisAngle(Vec3.UP, angle.toFloat() + 1.5708f), 1f)
            skinner.resetToRest()
            skinner.update()
            val start = System.nanoTime()
            solver.solveBeforeSprings(1f / 60f, where, constraintActive)
            sim.update(where, 1f / 60f, active)
            skinner.update()
            solver.solveAfterSprings(constraintActive)
            if (f >= frames / 2) nanos += System.nanoTime() - start
            skinner.update()
            for (n in constrained) moved[n] = maxOf(moved[n], (skinner.globals[n].translation() - rest[n]).length())
        }
        // 揺れものは回すだけなので、どの骨も親からの長さは初期姿勢と同じ
        var worst = 0f
        var worstNode = -1
        for (n in a.nodes.indices) {
            val p = a.nodes[n].parent
            if (p < 0) continue
            val now = (skinner.globals[n].translation() - skinner.globals[p].translation()).length()
            val was = (rest[n] - rest[p]).length()
            assertTrue(!now.isNaN(), "ノード ${a.nodes[n].name} の位置が NaN")
            if (kotlin.math.abs(now - was) > worst) {
                worst = kotlin.math.abs(now - was)
                worstNode = n
            }
        }
        println("揺れもの・コンストレイント: 1 フレーム平均 ${"%.3f".format(nanos / 1e6 / (frames - frames / 2))} ms、骨の長さのずれの最大 ${"%.6f".format(worst)} m")
        if (worstNode >= 0) {
            val p = a.nodes[worstNode].parent
            println("  いちばんずれた骨: ${a.nodes[worstNode].name}（親 ${a.nodes[p].name}、親の拡大 ${skinner.globals[p].scale()}、初期の長さ ${(rest[worstNode] - rest[p]).length()} m）")
        }
        val grabbable = a.springs.springs.indices.filter { a.springs.springs[it].allowGrabbing.allows(true) && sim.pickable(it) }
        val unseen = grabbable.filter { !sim.pickable(it) { m -> gimmick.meshVisible(m) } }
        println("自分が掴める揺れもの（最初の状態）: 許可と骨の太さで ${grabbable.size} 個、そのうち見えるメッシュを動かす骨が無いもの ${unseen.size} 個")
        for (s in unseen) {
            val meshes = sim.meshesMovedBy(s)
            val what = if (meshes.isEmpty()) "動かすメッシュ無し" else "動かすメッシュ " + meshes.take(4).joinToString("、") { "「${a.nodes[a.meshes[it].node].name}」" } + if (meshes.size > 4) " など ${meshes.size} 個" else ""
            println("  「${a.springs.springs[s].name}」: $what")
        }
        val wanted = System.getProperty("keshin.springInfo")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        if (wanted.isNotEmpty()) {
            println("揺れものの詳しい様子（${wanted.joinToString("・")}）:")
            fun named(n: Int) = wanted.any { a.nodes[n].name.contains(it, ignoreCase = true) }
            val namedNodes = a.nodes.indices.filter(::named)
            fun under(n: Int, root: Int): Boolean {
                var k = n
                while (k >= 0) {
                    if (k == root) return true
                    k = a.nodes[k].parent
                }
                return false
            }
            for ((i, s) in a.springs.springs.withIndex()) {
                val root = a.nodes[s.root].name
                if (wanted.none { s.name.contains(it, ignoreCase = true) } && namedNodes.none { under(it, s.root) }) continue
                var points = 0
                sim.forEachPoint(i) { _, _ -> points++ }
                val meshes = sim.meshesMovedBy(i)
                val moved = if (meshes.isEmpty()) "無し" else meshes.joinToString("、") { "「${a.nodes[a.meshes[it].node].name}」${if (gimmick.meshVisible(it)) "見える" else "隠れている"}" }
                val curve = s.radius.curve?.let { "、曲線あり" } ?: ""
                println(
                    "  $i「${s.name}」根元「$root」持ち主「${a.nodes[s.owner].name}」: 部品 ${if (gimmick.springEnabled(i)) "有効" else "無効"}、持ち主 ${if (gimmick.nodeShown(s.owner)) "表示" else "隠れている"}、" +
                        "動いた点 $points、allowGrabbing ${s.allowGrabbing}、allowPosing ${s.allowPosing}、半径 ${s.radius.value}$curve、" +
                        "掴める（絞る前 ${sim.pickable(i)}・絞った後 ${sim.pickable(i) { m -> gimmick.meshVisible(m) }}）、骨が動かすメッシュ $moved",
                )
                var tip: Vec3? = null
                sim.forEachPoint(i) { p, _ -> tip = p }
                tip?.let { t ->
                    val hit = sim.pick(t + Vec3(0f, 0f, 0.6f), Vec3(0f, 0f, -1f), 10f, { k -> a.springs.springs[k].allowGrabbing.allows(true) }) { m -> gimmick.meshVisible(m) }
                    println("    先の点 ${point(t)} を前から: " + (hit?.let { h -> "「${a.springs.springs[h.spring].name}」の点 ${h.point}" } ?: "何も掴めない"))
                }
            }
            for (c in a.constraints.list) {
                if (!named(c.node)) continue
                println("  コンストレイント「${c.name}」${c.type}: 動かすノード「${a.nodes[c.node].name}」、元 " + c.sources.joinToString("、") { "「${a.nodes[it.node].name}」(${it.weight})" })
            }
            for (n in namedNodes) {
                val weighted = a.meshes.indices.filter { m ->
                    val mesh = a.meshes[m]
                    val skin = a.skins.getOrNull(mesh.skin) ?: return@filter false
                    val j = skin.joints.indexOf(n)
                    j >= 0 && mesh.primitives.any { p -> val jo = p.joints; val w = p.weights; jo != null && w != null && jo.indices.any { jo[it] == j && w[it] > 0f } }
                }
                if (weighted.isEmpty()) continue
                println("  ノード「${a.nodes[n].name}」に重みがあるメッシュ: " + weighted.joinToString("、") { "「${a.nodes[a.meshes[it].node].name}」${if (gimmick.meshVisible(it)) "見える" else "隠れている"}" })
            }
        }
        for (n in constrained.sortedByDescending { moved[it] }.take(8)) {
            println("  コンストレイントで動くノード ${a.nodes[n].name}: 初期姿勢からいちばん離れた距離 ${"%.4f".format(moved[n])} m")
        }
    }

    private fun checkConstraintsAtRest(a: net.reiga7953.keshin.model.Avatar) {
        val skinner = Skinner(a)
        skinner.update()
        val rest = skinner.globals.map { it.translation() to it.rotation() }
        ConstraintSolver(a, skinner).solveBeforeSprings()
        val rows = a.constraints.list.map { it.node }.distinct().map { n ->
            val (p, r) = rest[n]
            val g = skinner.globals[n]
            val dot = kotlin.math.abs(r.x * g.rotation().x + r.y * g.rotation().y + r.z * g.rotation().z + r.w * g.rotation().w).coerceAtMost(1f)
            Triple(n, (g.translation() - p).length(), Math.toDegrees(2.0 * kotlin.math.acos(dot.toDouble())))
        }
        println("コンストレイント ${a.constraints.list.size}（動かすノード ${rows.size}）")
        println("  初期姿勢で解いたずれの最大: 位置 ${"%.5f".format(rows.maxOf { it.second })} m、回転 ${"%.3f".format(rows.maxOf { it.third })}°")
        for ((n, d, deg) in rows.sortedByDescending { it.second * 100 + it.third }.take(24)) {
            if (d < 1e-4f && deg < 0.1) break
            val types = a.constraints.list.filter { it.node == n }.joinToString("・") { it.type.name.lowercase() }
            println("  ${a.nodes[n].name}（$types）: 位置 ${"%.5f".format(d)} m、回転 ${"%.3f".format(deg)}°")
        }
    }

    private fun checkFirstPersonArms(a: net.reiga7953.keshin.model.Avatar) {
        val eye = System.getProperty("keshin.eyeHeight")?.toFloatOrNull() ?: HeightScale.defaultEyeHeight(a.meta.baseHeight)
        println("一人称の腕（目の高さ ${"%.3f".format(eye)} m。位置はカメラの空間の m で +X が右・+Y が上・−Z が前。画面は縦の視野 70°・16:9 のときの −1〜1）")
        for (right in listOf(true, false)) {
            val side = if (right) "右" else "左"
            val arm = FirstPersonArm.build(a, right)
            if (arm == null) {
                println("  ${side}腕: 上腕・前腕・手の骨のどれかが無い")
                continue
            }
            println("  ${side}腕: プリミティブ ${arm.parts.size}、三角形 ${arm.parts.sumOf { it.triangleCount }}")
            for ((label, swing) in listOf("ふだん" to 0f, "叩いたとき" to 0.25f)) {
                arm.pose(eye, swing)
                println("    $label: 肩 ${point(arm.shoulder)}、肘 ${point(arm.elbow)}（画面 ${screen(arm.elbow)}）、手首 ${point(arm.wrist)}（画面 ${screen(arm.wrist)}）")
            }
            for (part in arm.parts) println("    メッシュ「${a.nodes[a.meshes[part.mesh].node].name}」プリミティブ ${part.primitive}: 三角形 ${part.triangleCount}")
        }
    }

    private fun point(v: Vec3) = "(%.3f, %.3f, %.3f)".format(v.x, v.y, v.z)

    /**
     * -Dkeshin.grabCheck=<揺れものの名前（Grabbing_L など）> を渡すと、Unity で測ったとき（9 回目）と同じに動かして、位置を Unity の座標（x を反転）で出す。
     * 30 フレーム置いたあと、その揺れものの c3（marshmallow_PB_<L・R> の下）の 0.6 m 前から後ろへ光線を飛ばして掴み、目標を c3 から前へ 5 cm・下へ 3 cm に 90 フレーム置く。
     * Unity の 10 フレーム目から、揺れものと同じ名前のコライダーを有効にし、PhysBone_<L・R>_a・_b の allowCollision を none にする。離したあと 60 フレーム見る
     * （Unity では掴んだ次のフレームから骨が動くので、Unity の n フレーム目は Keshin の n － 1 フレーム目。出すフレームの番号は Keshin のもの）
     * （離すとコライダーを無効にし、_a は元に戻し、_b は none のまま。測ったときと同じ）。
     * Unity の再生と同じく FX は動かさない（コンストレイントの重みはファイルの値）。そのあとで、FX が掴んだことを受けてコライダーを有効にするかも見る
     */
    private fun checkGrab(a: Avatar, name: String) {
        val spring = a.springs.springs.indexOfFirst { it.name == name }
        if (spring < 0) {
            println("掴む確かめ: 揺れもの「$name」がありません")
            return
        }
        val side = name.substringAfterLast('_')
        val collider = a.springs.colliders.indexOfFirst { it.name == name }
        val la = a.springs.springs.indexOfFirst { it.name == "PhysBone_${side}_a" }
        val lb = a.springs.springs.indexOfFirst { it.name == "PhysBone_${side}_b" }
        fun under(n: Int, ancestor: String): Boolean {
            var p = a.nodes[n].parent
            while (p >= 0) {
                if (a.nodes[p].name == ancestor) return true
                p = a.nodes[p].parent
            }
            return false
        }
        fun node(name: String, ancestor: String? = null) = a.nodes.indices.firstOrNull { a.nodes[it].name == name && (ancestor == null || under(it, ancestor)) } ?: -1
        val pb = "marshmallow_PB_$side"
        val watch = listOf(
            "c3" to node("c3", pb), "c2" to node("c2", pb), "a4" to node("a4", pb), "a5" to node("a5", pb), "b4" to node("b4", pb), "b5" to node("b5", pb),
            "target" to node("Constraint_target", pb), "breast" to node("Breast_$side"),
        )
        println("掴む確かめ「$name」: 揺れもの $spring 番、コライダー $collider 番、_a $la 番、_b $lb 番、見るノード " + watch.joinToString("、") { "${it.first} ${it.second}" })
        if (collider < 0 || la < 0 || lb < 0 || watch.any { it.second < 0 }) return

        val skinner = Skinner(a)
        val gimmick = GimmickRuntime(a)
        val sim = SpringSimulator(a, skinner)
        val solver = ConstraintSolver(a, skinner).also { it.dependOnSprings(sim::moves) }
        var colliderOn = false
        var noA = false
        var noB = false
        sim.colliderEnabled = { i -> if (i == collider) colliderOn else gimmick.colliderEnabled(i) }
        sim.allowCollision = { i -> if ((i == la && noA) || (i == lb && noB)) net.reiga7953.keshin.model.Permission.NONE else gimmick.springCollision(i) }
        val active = { i: Int -> gimmick.springEnabled(i) && gimmick.nodeShown(a.springs.springs[i].owner) }
        val constraintActive = { i: Int -> gimmick.constraintEnabled(i) && gimmick.nodeShown(a.constraints.list[i].owner) }
        println("  動くか: 掴むもの ${active(spring)}、_a ${active(la)}、_b ${active(lb)}")
        val dt = 1f / 60f
        fun frame() {
            skinner.resetToRest()
            gimmick.applyBones(skinner)
            skinner.update()
            gimmick.constraintWeights(solver.weights, solver.sourceWeights)
            solver.solveBeforeSprings(dt, Placement.ORIGIN, constraintActive)
            sim.update(Placement.ORIGIN, dt, active)
            skinner.update()
            solver.solveAfterSprings(constraintActive)
            skinner.update()
        }
        fun unity(v: Vec3) = "(%.6f, %.6f, %.6f)".format(-v.x, v.y, v.z)
        fun line(label: String) {
            val parts = watch.map { (n, i) -> "$n ${unity(skinner.globals[i].translation())}" }
            val e = net.reiga7953.keshin.gimmick.UnitySpace.quatToEuler(skinner.globals[watch.last().second].rotation().normalized())
            fun deg(v: Float) = ((v % 360f) + 360f) % 360f
            println("  $label: ${parts.joinToString(" ")} rot (%.6f, %.6f, %.6f)".format(deg(e[0]), deg(-e[1]), deg(-e[2])))
        }
        repeat(30) { frame() }
        line("rest")
        fun scale(n: Int) = skinner.globals[n].scale().let { (it.x + it.y + it.z) / 3f }
        val a4 = a.springs.springs[la].root
        val b4 = a.springs.springs[lb].root
        println("  大きさ: c3 %.6f（コライダーの半径 %.6f）、a4 %.6f %s、b4 %.6f %s".format(scale(watch[0].second), a.springs.colliders[collider].radius * scale(watch[0].second), scale(a4), unity(skinner.globals[a4].translation()), scale(b4), unity(skinner.globals[b4].translation())))
        val c3 = skinner.globals[watch[0].second].translation()
        val forward = Vec3(0f, 0f, 1f)
        val pick = sim.pick(c3 + forward * 0.6f, -forward, 1f, { it == spring })
        println("  grab: ${pick?.let { "${a.springs.springs[it.spring].name} 点 ${it.point}（VRChat の bone ${it.point - 1}） 光線の上の点 ${unity(it.at)}" } ?: "null"}")
        if (pick == null) return
        val goal = c3 + forward * 0.05f + Vec3(0f, -0.03f, 0f)
        sim.grab(spring, pick.point, goal)
        for (f in 1..90) {
            if (f == 9) {
                colliderOn = true
                noA = true
                noB = true
            }
            sim.moveGrab(spring, goal)
            frame()
            line("frame $f")
        }
        sim.release(spring, false)
        colliderOn = false
        noA = false
        for (f in 1..60) {
            frame()
            if (f == 1 || f == 5 || f % 15 == 0) line("released $f")
        }

        // FX: 掴んだこと（<parameter>_IsGrabbed）を受けて、コライダーと allowCollision を切り替えるか
        val parameter = a.springs.springs[spring].parameter
        val grabbed = parameter?.let { gimmick.paramIndexOf(it + "_IsGrabbed") } ?: -1
        println("  FX: パラメーター「${parameter}_IsGrabbed」${if (grabbed >= 0) "あり" else "なし"}")
        if (grabbed < 0) return
        val fx = GimmickRuntime(a)
        fun state() = "コライダー ${fx.colliderEnabled(collider)}、_a ${fx.springCollision(la)}、_b ${fx.springCollision(lb)}"
        repeat(30) { fx.update(dt) }
        println("    掴む前: ${state()}")
        fx.setParam(grabbed, 1f, local = true)
        for (f in 1..20) {
            fx.update(dt)
            if (f == 1 || f == 9 || f == 10 || f == 11 || f == 20) println("    掴んで $f フレーム: ${state()}")
        }
        fx.setParam(grabbed, 0f, local = true)
        repeat(30) { fx.update(dt) }
        println("    離して 30 フレーム: ${state()}")
    }

    /**
     * 影の値と時間。いちばん暗いところは、2 つの光の真ん中の反対を向く面（光の当たり具合 0.096）。
     * 時間は、最初に描くメッシュの影を付けるプリミティブの頂点（三角形の角ごと）を全部、正面向きの光で表から引く。最初の 30 回を捨て、次の 60 回を平均する
     */
    private fun checkShading(a: Avatar) {
        val tables = a.materials.map { m -> m.shadow?.takeIf { m.shading == Shading.TOON }?.let { ToonTable(it, m.baseColor) } }
        val unlit = a.materials.count { it.shading == Shading.UNLIT }
        println("影: 影を付けるマテリアル ${tables.count { it != null }}、光らない $unlit、バニラの光のまま ${a.materials.size - unlit - tables.count { it != null }}")
        val visible = snapshot(a, emptyList()).visible
        val triangles = HashMap<Int, Int>()
        for (m in a.meshes.indices) if (visible[m]) for (p in a.meshes[m].primitives) if (p.material >= 0) triangles.merge(p.material, p.indices.size / 3, Int::plus)
        val light = ToonLight.forBody(0f, false)
        val away = -(ToonLight.WORLD_0 + ToonLight.WORLD_1).normalized()
        val darkest = light.amount(away.x, away.y, away.z)
        val out = FloatArray(3)
        fun mult(s: net.reiga7953.keshin.model.ToonShadow, v: Float): String {
            ToonShading.multiplier(s, v, out)
            return "(%.3f, %.3f, %.3f)".format(out[0], out[1], out[2])
        }
        val top = triangles.keys.filter { tables[it] != null }.sortedByDescending { triangles[it] }
        for (i in top.take(8)) {
            val s = a.materials[i].shadow!!
            println("  「${a.materials[i].name}」ポリゴン ${triangles[i]}: いちばん暗いところ（${"%.3f".format(darkest)}）${mult(s, darkest)}、0.3 で ${mult(s, 0.3f)}、0.5 で ${mult(s, 0.5f)}")
        }
        if (top.size > 8) println("  ほか ${top.size - 8} 個")
        val prims = a.meshes.indices.filter { visible[it] }.flatMap { m -> a.meshes[m].primitives }.filter { it.material >= 0 && tables[it.material] != null }
        var sink = 0
        var nanos = 0L
        for (round in 0 until 90) {
            val t0 = System.nanoTime()
            for (p in prims) {
                val table = tables[p.material]!!
                val n = p.normals
                for (idx in p.indices) sink += table.color(light.amount(n[idx * 3], n[idx * 3 + 1], n[idx * 3 + 2]))
            }
            if (round >= 30) nanos += System.nanoTime() - t0
        }
        if (sink == Int.MIN_VALUE) println(sink)
        println("  頂点ごとの影の色: 1 フレーム平均 ${"%.3f".format(nanos / 1e6 / 60)} ms（頂点 ${prims.sumOf { it.indices.size }}）")
    }

    /** 2 つの回転の間の角度（度） */
    private fun angle(p: Quat, q: Quat): Double {
        val dot = kotlin.math.abs(p.x * q.x + p.y * q.y + p.z * q.z + p.w * q.w).coerceAtMost(1f)
        return Math.toDegrees(2.0 * kotlin.math.acos(dot.toDouble()))
    }

    private fun checkHandShapes(a: Avatar) {
        val shapes = a.motions.motions.mapNotNull { m -> net.reiga7953.keshin.model.AvatarMotions.handOf(m.name)?.let { it to m } }.toMap()
        if (shapes.isEmpty()) return
        println("手の形 ${shapes.size} 個")
        val skinner = Skinner(a)
        var now = 0L
        val hands = net.reiga7953.keshin.anim.HandShapes(a, HumanoidRig(a, skinner), null) { now }
        for (left in listOf(true, false)) {
            for (g in 0 until net.reiga7953.keshin.anim.HandShapes.GESTURES) {
                val m = shapes[left to g] ?: continue
                fun rot(motion: net.reiga7953.keshin.model.AvatarMotion, b: HumanBone) = motion.rotations[b.ordinal]?.let { Quat(it[0], it[1], it[2], it[3]).normalized() }
                val bones = HumanBone.entries.filter { m.rotations[it.ordinal] != null }
                val fromRest = bones.maxByOrNull { angle(rot(m, it)!!, a.nodes[a.humanoid[it]].rest.r) }
                val zero = shapes[left to 0]
                val fromZero = if (zero == null || g == 0) null else bones.maxOfOrNull { b -> rot(zero, b)?.let { angle(rot(m, b)!!, it) } ?: 0.0 }
                // HandShapes で当てて、手の形と同じ回転になるか
                hands.set(if (left) g else 0, if (left) 0 else g)
                now += 1_000_000_000L
                skinner.resetToRest()
                hands.apply(skinner)
                val off = bones.maxOf { angle(skinner.pose[a.humanoid[it]].r, rot(m, it)!!) }
                val label = "${if (left) "左" else "右"} $g"
                val rest = fromRest?.let { "初期姿勢からいちばん曲がった骨 $it ${"%.1f".format(angle(rot(m, it)!!, a.nodes[a.humanoid[it]].rest.r))}°" } ?: ""
                val vsZero = fromZero?.let { "、ジェスチャー 0 からの違いの最大 ${"%.1f".format(it)}°" } ?: ""
                println("  $label: 指の骨 ${bones.size} 本、$rest$vsZero、当てた結果とのずれ ${"%.4f".format(off)}°")
            }
        }
    }

    private class Snapshot(val visible: BooleanArray, val morphs: FloatArray, val materials: IntArray, val poses: List<net.reiga7953.keshin.math.Transform>, val springs: BooleanArray)

    private fun checkPoses(a: Avatar) {
        val p = a.gimmick.poses ?: return
        val g = a.gimmick
        println("寝姿勢: パラメーター ${g.parameters[p.parameter].name}、${p.items.size} 個")
        var now = 0L
        val poses = net.reiga7953.keshin.anim.LyingPoses(a) { now }
        val skinner = Skinner(a)
        skinner.update()
        // ギミックの最初の状態で見えるメッシュ（シェイプキーもその値）を寝姿勢で変形して、いちばん低い頂点を測る
        val base = snapshot(a, emptyList())
        val skinned = net.reiga7953.keshin.skin.SkinnedAvatar(a)
        base.visible.copyInto(skinned.meshVisible)
        base.morphs.copyInto(skinned.morphWeights)
        val standingEye = HeightScale.defaultEyeHeight(a.meta.baseHeight)
        val human = HumanBone.entries.map { a.humanoid[it] }.filter { it >= 0 }
        val eyes = listOf(HumanBone.LEFT_EYE, HumanBone.RIGHT_EYE).map { a.humanoid[it] }.filter { it >= 0 }
        for (item in p.items) {
            val motion = a.motions[item.motion]
            val places = if (item.timeParam >= 0) listOf(0f, 0.5f, 1f) else listOf(0f)
            for (t in places) {
                val params = FloatArray(g.parameters.size) { g.parameters[it].default }
                params[p.parameter] = item.value.toFloat()
                if (item.timeParam >= 0) params[item.timeParam] = t
                poses.select(false, params)
                now += 1_000_000_000L
                poses.select(true, params)
                now += 1_000_000_000L
                skinner.resetToRest()
                poses.apply(skinner)
                skinner.update()
                val ys = human.map { skinner.globals[it].translation().y }
                val eyeBySkinner = if (eyes.size == 2) eyes.map { skinner.globals[it].translation().y }.average().toFloat() else skinner.globals[a.humanoid[HumanBone.HEAD]].translation().y
                val camera = poses.cameraEye(standingEye)
                skinned.skinner.resetToRest()
                poses.apply(skinned.skinner)
                skinned.skinAll()
                var lowest = Float.POSITIVE_INFINITY
                var lowestMesh = ""
                for (m in a.meshes) for (k in m.primitives.indices) skinned.emitPrimitive(m.firstPrimitive + k) { _, y, _, _, _, _, _, _ ->
                    if (y < lowest) {
                        lowest = y
                        lowestMesh = a.nodes[m.node].name
                    }
                }
                val where = if (item.timeParam >= 0) "（${g.parameters[item.timeParam].name} = ${"%.1f".format(t)}）" else ""
                println(
                    "  ${item.value}$where: ${item.motion}（${motion?.frames ?: 0} フレーム）、腰 ${"%.3f".format(skinner.globals[a.humanoid[HumanBone.HIPS]].translation().y)} m、" +
                        "目（カメラ） ${"%.3f".format(camera)} m（骨から出した高さとのずれ ${"%.5f".format(kotlin.math.abs(camera - eyeBySkinner))}）、骨の高さ ${"%.3f".format(ys.min())}〜${"%.3f".format(ys.max())} m、" +
                        "見えるメッシュのいちばん低いところ ${"%+.3f".format(lowest)} m（$lowestMesh）",
                )
            }
        }
        println("  立っているときの目の高さ ${"%.3f".format(standingEye)} m")
    }

    /** 初期値で 1 秒流してから [set] のパラメーターを変え、さらに 2 秒流したときの結果 */
    private fun snapshot(a: Avatar, set: List<Pair<Int, Float>>): Snapshot {
        val rt = GimmickRuntime(a)
        repeat(60) { rt.update(1f / 60f) }
        for ((p, v) in set) rt.setParam(p, v)
        repeat(120) { rt.update(1f / 60f) }
        val morphs = FloatArray(a.morphCount).also { rt.morphWeights(it) }
        val skinner = Skinner(a)
        skinner.resetToRest()
        rt.applyBones(skinner)
        return Snapshot(
            BooleanArray(a.meshes.size) { rt.meshVisible(it) }, morphs, IntArray(a.primitiveCount) { rt.primitiveMaterial(it) }, List(a.nodes.size) { skinner.pose[it] },
            BooleanArray(a.springs.springs.size) { rt.springEnabled(it) && rt.nodeShown(a.springs.springs[it].owner) },
        )
    }

    private fun checkGimmick(a: Avatar) {
        val g = a.gimmick
        if (g.layers.isEmpty() && g.menus.isEmpty()) return
        println("ギミック: 隠すノード ${g.hidden.size}、描かないメッシュ ${g.disabled.size}、パラメーター ${g.parameters.size}、アニメーション ${g.clips.size}、レイヤー ${g.layers.size}、メニュー ${g.menus.size}、アイコン ${a.icons.size}")
        checkGimmickTime(a)
        val base = snapshot(a, emptyList())
        fun triangles(visible: BooleanArray) = a.meshes.indices.filter { visible[it] }.sumOf { m -> a.meshes[m].primitives.sumOf { it.indices.size / 3 } }
        println("  最初に描くメッシュ ${base.visible.count { it }} / ${a.meshes.size}（ポリゴン ${triangles(base.visible)}）")
        println("  最初に動く揺れもの ${base.springs.count { it }} / ${a.springs.springs.size}")
        fun names(list: List<Int>) = list.take(6).joinToString("、") { "「${a.nodes[a.meshes[it].node].name}」" } + if (list.size > 6) " など ${list.size} 個" else ""
        fun effect(set: List<Pair<Int, Float>>): String {
            val s = snapshot(a, set)
            val shown = a.meshes.indices.filter { s.visible[it] && !base.visible[it] }
            val hidden = a.meshes.indices.filter { !s.visible[it] && base.visible[it] }
            val morphs = s.morphs.indices.count { kotlin.math.abs(s.morphs[it] - base.morphs[it]) > 1e-3f }
            val materials = s.materials.indices.count { s.materials[it] != base.materials[it] }
            val poses = a.nodes.indices.count { n ->
                val p = s.poses[n]
                val q = base.poses[n]
                val dot = kotlin.math.abs(p.r.x * q.r.x + p.r.y * q.r.y + p.r.z * q.r.z + p.r.w * q.r.w)
                (p.t - q.t).length() > 1e-4f || dot < 0.99999f || (p.s - q.s).length() > 1e-4f
            }
            val springsOn = s.springs.indices.count { s.springs[it] && !base.springs[it] }
            val springsOff = s.springs.indices.count { !s.springs[it] && base.springs[it] }
            val out = buildList {
                if (shown.isNotEmpty()) add("出る ${names(shown)}")
                if (hidden.isNotEmpty()) add("消える ${names(hidden)}")
                if (morphs > 0) add("シェイプキー $morphs 個")
                if (materials > 0) add("マテリアル枠 $materials 個")
                if (poses > 0) add("姿勢 $poses ノード")
                if (springsOn > 0) add("動き出す揺れもの $springsOn 個")
                if (springsOff > 0) add("止まる揺れもの $springsOff 個")
            }
            return if (out.isEmpty()) "変化なし" else out.joinToString("、") + "（ポリゴン ${triangles(s.visible)}）"
        }
        fun walk(menu: Int, depth: Int, seen: Set<Int>) {
            val indent = "  ".repeat(depth)
            // 寝姿勢はしゃがんでいる間だけなので、項目の変化とは別に書く
            val poses = g.poses
            fun lying(param: Int, value: Float): String = when {
                poses == null -> ""
                param == poses.parameter && poses.at(value.toInt()) != null -> "（しゃがむと寝姿勢 ${value.toInt()}）"
                poses.items.any { it.timeParam == param } -> "（寝姿勢の再生位置）"
                else -> ""
            }
            for (c in g.menus[menu].controls) {
                when (c.type) {
                    ControlType.SUBMENU -> {
                        println("$indent${c.name}（サブメニュー）")
                        if (c.subMenu >= 0 && c.subMenu !in seen) walk(c.subMenu, depth + 1, seen + c.subMenu)
                    }
                    ControlType.BUTTON, ControlType.TOGGLE -> {
                        if (c.param < 0) continue
                        val target = if (g.parameters[c.param].default == c.value) 0f else c.value
                        println("$indent${c.name}（${g.parameters[c.param].name} = ${"%.2f".format(target)}）: ${effect(listOf(c.param to target))}${lying(c.param, target)}")
                    }
                    else -> {
                        val p = c.subParams.firstOrNull() ?: continue
                        val target = if (g.parameters[p].default >= 0.5f) 0f else 1f
                        val set = buildList { if (c.param >= 0) add(c.param to c.value); add(p to target) }
                        println("$indent${c.name}（つまみ ${g.parameters[p].name} = ${"%.0f".format(target)}）: ${effect(set)}${lying(p, target)}")
                    }
                }
            }
        }
        if (g.menus.isNotEmpty()) walk(0, 1, setOf(0))
    }

    /**
     * ギミックの再生の 1 フレームの時間。最初の 300 フレームは JIT の温まりとして捨て、次の 600 フレームを平均する。
     * 途中で表情（GestureLeft）と速さのパラメーターを動かし、遷移も起こす
     */
    private fun checkGimmickTime(a: Avatar) {
        val rt = GimmickRuntime(a)
        val skinner = Skinner(a)
        val morphs = FloatArray(a.morphCount)
        val gesture = rt.paramIndexOf("GestureLeft")
        val velocity = rt.paramIndexOf("VelocityZ")
        var sink = 0
        fun frame(f: Int) {
            if (gesture >= 0) rt.setParam(gesture, ((f / 60) % 8).toFloat())
            if (velocity >= 0) rt.setParam(velocity, kotlin.math.sin(f * 0.05).toFloat())
            rt.update(1f / 60f)
            rt.morphWeights(morphs)
            for (m in a.meshes.indices) if (rt.meshVisible(m)) sink++
            for (p in 0 until a.primitiveCount) sink += rt.primitiveMaterial(p)
            skinner.resetToRest()
            rt.applyBones(skinner)
        }
        repeat(300) { frame(it) }
        val start = System.nanoTime()
        repeat(600) { frame(300 + it) }
        val ms = (System.nanoTime() - start) / 1e6 / 600
        // 結果を使わないと JIT に計算を消されるので、使ったことにする
        if (sink == Int.MIN_VALUE) println(sink)
        println("  再生: 1 フレーム平均 ${"%.3f".format(ms)} ms（レイヤー ${a.gimmick.layers.size}、600 フレーム）")
    }

    /** カメラの空間の点が画面のどこに来るか（縦の視野 70°、16:9） */
    private fun screen(v: Vec3): String {
        val t = kotlin.math.tan(Math.toRadians(35.0)).toFloat()
        return "%.2f, %.2f".format(v.x / -v.z / t / (16f / 9f), v.y / -v.z / t)
    }

    private fun checkMotions(a: net.reiga7953.keshin.model.Avatar) {
        println("モーション ${a.motions.motions.size}（${a.motions.fps} fps）: " + a.motions.motions.joinToString("、") { "${it.name} ${it.frames}${if (it.loop) " ループ" else ""}" })
        val inputs = mapOf(
            MotionSlot.IDLE to MotionInput(),
            MotionSlot.WALK to MotionInput(limbSwingAmount = 0.86f),
            MotionSlot.RUN to MotionInput(limbSwingAmount = 1f, sprinting = true),
            MotionSlot.CROUCH_IDLE to MotionInput(crouching = true),
            MotionSlot.CROUCH_WALK to MotionInput(crouching = true, limbSwingAmount = 0.26f),
            MotionSlot.JUMP to MotionInput(onGround = false, verticalSpeed = 5f),
            MotionSlot.FALL to MotionInput(onGround = false, verticalSpeed = -8f),
            MotionSlot.SIT to MotionInput(sitting = true),
            MotionSlot.FLY to MotionInput(onGround = false, flying = true),
        )
        for ((slot, input) in inputs) {
            val key = slot.key ?: continue
            if (a.motions[key] == null) continue
            val skinner = Skinner(a)
            val rig = HumanoidRig(a, skinner)
            skinner.update()
            val restFoot = listOf(HumanBone.LEFT_FOOT, HumanBone.RIGHT_FOOT).map { skinner.globals[a.humanoid[it]].translation().y }
            val player = MotionPlayer(skinner, rig, MotionLibrary.builtIn.withAvatar(a.motions, rig))
            var swing = 0f
            var foot = Float.MAX_VALUE
            var hipsMin = Float.MAX_VALUE
            var hipsMax = -Float.MAX_VALUE
            for (f in 0 until 120) {
                swing += input.limbSwingAmount * 20f / 60f
                player.update(input.copy(limbSwing = swing), 1f / 60f)
                skinner.update()
                if (f < 30) continue
                val l = skinner.globals[a.humanoid[HumanBone.LEFT_FOOT]].translation().y - restFoot[0]
                val r = skinner.globals[a.humanoid[HumanBone.RIGHT_FOOT]].translation().y - restFoot[1]
                foot = minOf(foot, l, r)
                val h = skinner.globals[a.humanoid[HumanBone.HIPS]].translation().y
                hipsMin = minOf(hipsMin, h)
                hipsMax = maxOf(hipsMax, h)
            }
            println("  ${slot.key}（重み ${"%.2f".format(player.weight(slot))}）: 足首のいちばん低いところ ${"%+.3f".format(foot)} m、腰の高さ ${"%.3f".format(hipsMin)}〜${"%.3f".format(hipsMax)} m")
        }
    }
}
