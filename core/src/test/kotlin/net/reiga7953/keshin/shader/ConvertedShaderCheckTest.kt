package net.reiga7953.keshin.shader

import net.reiga7953.keshin.format.KeshinLimits
import net.reiga7953.keshin.format.KeshinReader
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * 手元の `.keshin` の変換シェーダーを、マテリアルとパスごとに Minecraft 用に書き換えて確かめる。
 * `./gradlew :core:test --tests "*ConvertedShaderCheckTest*" -Dkeshin.check=<ファイル> -Dkeshin.shaderOut=<フォルダー>` で走らせ、指定がなければ何もしない。
 * 書き換えた GLSL は、同じものを 1 つにまとめて `<フォルダー>/<名前の先頭 16 文字>.vsh`・`.fsh` に書き、マテリアルとパスとの対応を `index.txt` に書く
 * （`build/check-converted.sh` が `build/ShaderCheck.java` で shaderc の OpenGL 向けと Vulkan 向けに通す）。
 * 書き換えられなかったもの、値の分からなかった uniform、まとめたあとの数、書き換えの時間を出す
 */
class ConvertedShaderCheckTest {
    @Test
    fun rewritesTheGivenFile() {
        val path = System.getProperty("keshin.check")?.takeIf { it.isNotEmpty() } ?: return
        val out = System.getProperty("keshin.shaderOut")?.takeIf { it.isNotEmpty() }?.let { File(it) } ?: return
        val a = KeshinReader.read(File(path).readBytes(), KeshinLimits.DEFAULT.copy(maxFileBytes = Int.MAX_VALUE, maxTriangles = Int.MAX_VALUE, maxVertices = Int.MAX_VALUE, maxTextureMemoryBytes = Long.MAX_VALUE))
        out.mkdirs()
        out.listFiles()?.forEach { it.delete() }
        val passes = ConvertedPasses(a)
        val index = StringBuilder()
        val written = HashSet<String>()
        val failures = ArrayList<String>()
        val warnings = HashMap<String, Int>()
        var count = 0
        val unique = ArrayList<ConvertedPass>()
        var largest = 0
        for (m in a.materials.indices) {
            val list = try {
                passes.of(m) ?: continue
            } catch (e: ShaderRewriteException) {
                failures += "「${a.materials[m].name}」: ${e.message}"
                continue
            }
            for (p in list) {
                count++
                val name = p.digest.take(16)
                index.append("$m\t${a.materials[m].name}\t${p.name}\t${p.queue}\t${p.state.cull.json}\t${p.state.blend?.let { "${it.src.json},${it.dst.json}" } ?: "-"}\t$name\n")
                if (!written.add(name)) continue
                val r = try {
                    p.rewrite()
                } catch (e: ShaderRewriteException) {
                    failures += "「${a.materials[m].name}」${p.name}: ${e.message}"
                    continue
                }
                unique += p
                largest = maxOf(largest, r.vertex.length + r.fragment.length)
                for (w in r.warnings) warnings.merge(w, 1, Int::plus)
                File(out, "$name.vsh").writeText(r.vertex)
                File(out, "$name.fsh").writeText(r.fragment)
            }
        }
        File(out, "index.txt").writeText(index.toString())
        // 時間は 2 周目（JIT が温まったあと）を測る
        val times = unique.map { p ->
            val start = System.nanoTime()
            p.rewrite()
            (System.nanoTime() - start) / 1e6
        }.sorted()
        println("変換シェーダー: マテリアル ${a.shaders.materials.count { it != null }}、パス $count、書き換えた GLSL ${written.size} 組（同じものをまとめた数）")
        if (times.isNotEmpty()) println("  書き換えの時間（2 周目）: 1 組の中央値 ${"%.1f".format(times[times.size / 2])} ms、最大 ${"%.1f".format(times.last())} ms、いちばん大きい組 ${largest / 1024} KB")
        if (warnings.isNotEmpty()) println("  値の分からなかった uniform（0 にした）: " + warnings.entries.sortedByDescending { it.value }.joinToString("、") { "${it.key} ${it.value}" })
        for (f in failures) println("  書き換えられない: $f")
        assertTrue(failures.isEmpty(), "書き換えられないものがあります")
    }
}
