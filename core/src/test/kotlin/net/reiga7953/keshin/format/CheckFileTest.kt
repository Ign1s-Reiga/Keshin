package net.reiga7953.keshin.format

import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.constraint.ConstraintSolver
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
 * （maxTriangles・maxVertices・maxFileBytes・maxModelBytes・maxSpringChains・maxColliders）。
 * `-Dkeshin.simulate=<フレーム数>` を足すと、歩いて回る動きで揺れものとコンストレイントを動かし（Mod と同じ順番）、
 * 1 フレームの時間と骨の長さの狂い、コンストレイントで動くノードがいちばん大きく動いた距離を出す。
 * コンストレイントがあれば、初期姿勢のまま解いたときに、動かすノードが初期姿勢からどれだけずれるかを出す
 * （Unity に保存された姿勢と式が合っていれば、ずれはほぼ 0）。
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
        )
        val a = KeshinReader.read(File(path).readBytes(), limits)
        println("読めました: ${a.meta.name}（${a.meta.source}、基準身長 ${a.meta.baseHeight} m）")
        println("ノード ${a.nodes.size}、スキン ${a.skins.size}、メッシュ ${a.meshes.size}、プリミティブ ${a.primitiveCount}")
        println("ポリゴン ${a.triangleCount}、頂点 ${a.vertexCount}、シェイプキー ${a.morphCount}、マテリアル ${a.materials.size}、画像 ${a.images.size}")
        println("ギミックのパラメーター ${a.gimmick.parameters.size}、揺れもの ${a.springs.springs.size}、コライダー ${a.springs.colliders.size}")
        if (a.constraints.list.isNotEmpty()) checkConstraintsAtRest(a)

        val frames = int("simulate", 0)
        if (frames <= 0) return
        val skinner = Skinner(a)
        val sim = SpringSimulator(a, skinner)
        val solver = ConstraintSolver(a, skinner)
        skinner.update()
        val rest = Array(a.nodes.size) { skinner.globals[it].translation() }
        val constrained = a.constraints.list.map { it.node }.distinct()
        val moved = FloatArray(a.nodes.size)
        var nanos = 0L
        for (f in 0 until frames) {
            // 3 m/s で円を描いて歩く
            val angle = f * 0.02
            val where = Placement(Math.sin(angle) * 9.0, 0.0, Math.cos(angle) * 9.0, Quat.axisAngle(Vec3.UP, angle.toFloat() + 1.5708f), 1f)
            skinner.resetToRest()
            skinner.update()
            val start = System.nanoTime()
            solver.solveBeforeSprings()
            sim.update(where, 1f / 60f)
            skinner.update()
            solver.solveAfterSprings()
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
}
