package net.reiga7953.keshin.format

import java.io.File
import kotlin.test.Test

/**
 * 手元の `.keshin` を読み、読めるかどうかと中身の数を出す（CLI で変換したファイルの確かめに使う）。
 * `./gradlew :core:test --tests "*CheckFileTest*" -Dkeshin.check=<ファイル>` で走らせ、指定がなければ何もしない。
 * サーバー設定で上限を上げたときと同じように読むには `-Dkeshin.maxTriangles=<数>` などを足す
 * （maxTriangles・maxVertices・maxFileBytes・maxModelBytes）。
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
        )
        val a = KeshinReader.read(File(path).readBytes(), limits)
        println("読めました: ${a.meta.name}（${a.meta.source}、基準身長 ${a.meta.baseHeight} m）")
        println("ノード ${a.nodes.size}、スキン ${a.skins.size}、メッシュ ${a.meshes.size}、プリミティブ ${a.primitiveCount}")
        println("ポリゴン ${a.triangleCount}、頂点 ${a.vertexCount}、シェイプキー ${a.morphCount}、マテリアル ${a.materials.size}、画像 ${a.images.size}")
        println("ギミックのパラメーター ${a.gimmick.parameters.size}、揺れもの ${a.springs.springs.size}")
    }
}
