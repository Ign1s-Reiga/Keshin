package net.reiga7953.keshin.converter.unity

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.name
import kotlin.io.path.readText

/**
 * Unity プロジェクトのフォルダ。`.meta` の guid からファイルを引き、YAML を読んで覚えておく。
 * Unity は起動しない。
 */
class UnityProject(val root: Path) {

    init {
        require(root.resolve("Assets").isDirectory()) { "Unity プロジェクトのフォルダではありません（Assets がない）: $root" }
    }

    /** guid → ファイルの場所 */
    val guidToPath: Map<String, Path> by lazy {
        val map = HashMap<String, Path>()
        for (dir in listOf("Assets", "Packages", "Library/PackageCache")) {
            val d = root.resolve(dir)
            if (!d.isDirectory()) continue
            Files.walk(d).use { stream ->
                stream.filter { it.name.endsWith(".meta") && it.isRegularFile() }.forEach { meta ->
                    val guid = readGuid(meta) ?: return@forEach
                    val asset = meta.resolveSibling(meta.name.removeSuffix(".meta"))
                    map.putIfAbsent(guid, asset)
                }
            }
        }
        map
    }

    private fun readGuid(meta: Path): String? = runCatching {
        Files.newBufferedReader(meta).useLines { lines -> lines.take(8).firstOrNull { it.startsWith("guid:") }?.substringAfter(':')?.trim() }
    }.getOrNull()

    private val cache = HashMap<Path, List<UnityYaml.Doc>>()

    fun pathOf(guid: String?): Path? = guid?.let { guidToPath[it] }

    /** YAML のアセットを読む。テキスト形式でなければ（バイナリで保存されていれば）空 */
    fun docs(path: Path): List<UnityYaml.Doc> = cache.getOrPut(path) {
        if (!path.isRegularFile()) return@getOrPut emptyList()
        val text = runCatching { path.readText() }.getOrNull() ?: return@getOrPut emptyList()
        if (!text.startsWith("%YAML")) return@getOrPut emptyList()
        UnityYaml.parse(text)
    }

    fun docs(guid: String?): List<UnityYaml.Doc> = pathOf(guid)?.let { docs(it) } ?: emptyList()

    /** 参照の先の文書。guid がなければ同じファイル内（[sameFile]）から探す */
    fun resolve(ref: URef?, sameFile: List<UnityYaml.Doc>): UnityYaml.Doc? {
        if (ref == null || ref.isNull) return null
        val docs = if (ref.guid == null) sameFile else docs(ref.guid)
        return docs.firstOrNull { it.fileId == ref.fileId } ?: if (ref.guid != null) docs.firstOrNull { it.classId != 1001 } else null
    }

    fun relative(p: Path): String = runCatching { root.relativize(p).toString() }.getOrDefault(p.toString())
}
