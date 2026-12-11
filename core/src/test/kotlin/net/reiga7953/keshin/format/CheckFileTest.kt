package net.reiga7953.keshin.format

import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Vec3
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
 * `-Dkeshin.simulate=<フレーム数>` を足すと、歩いて回る動きで揺れものを動かし、1 フレームの時間と骨の長さの狂いを出す。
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

        val frames = int("simulate", 0)
        if (frames <= 0) return
        val skinner = Skinner(a)
        val sim = SpringSimulator(a, skinner)
        skinner.update()
        val rest = Array(a.nodes.size) { skinner.globals[it].translation() }
        var nanos = 0L
        for (f in 0 until frames) {
            // 3 m/s で円を描いて歩く
            val angle = f * 0.02
            val where = Placement(Math.sin(angle) * 9.0, 0.0, Math.cos(angle) * 9.0, Quat.axisAngle(Vec3.UP, angle.toFloat() + 1.5708f), 1f)
            skinner.resetToRest()
            skinner.update()
            val start = System.nanoTime()
            sim.update(where, 1f / 60f)
            if (f >= frames / 2) nanos += System.nanoTime() - start
            skinner.update()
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
        println("揺れもの: 1 フレーム平均 ${"%.3f".format(nanos / 1e6 / (frames - frames / 2))} ms、骨の長さのずれの最大 ${"%.6f".format(worst)} m")
        if (worstNode >= 0) {
            val p = a.nodes[worstNode].parent
            println("  いちばんずれた骨: ${a.nodes[worstNode].name}（親 ${a.nodes[p].name}、親の拡大 ${skinner.globals[p].scale()}、初期の長さ ${(rest[worstNode] - rest[p]).length()} m）")
        }
    }
}
