package net.reiga7953.keshin.format

import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.model.AvatarMeta
import net.reiga7953.keshin.model.Humanoid

/** manifest.json を読んだ結果。Humanoid の骨の参照は、model.glb を読んでから [ManifestReader.humanoid] で解決する */
internal class ManifestData(val meta: AvatarMeta, val humanoid: JsonObject)

/** `manifest.json` を読む（設計書「manifest.json」） */
internal object ManifestReader {
    const val SOURCE = "manifest.json"
    const val FORMAT = "keshin"
    const val VERSION = 1

    /** VRM 1.0 と同じ骨の名前 */
    val BONE_NAMES: Map<String, HumanBone> = HumanBone.entries.associateBy { camelName(it.name) }

    fun read(bytes: ByteArray, limits: KeshinLimits): ManifestData {
        val o = StrictJson.parse(bytes, SOURCE)
        // 読めない版なら、ほかの項目を見る前に止める
        if (o.string("format") != FORMAT) reject("${o.at("format")} が \"$FORMAT\" ではありません")
        val version = o.int("version", Int.MIN_VALUE..Int.MAX_VALUE)
        if (version != VERSION) reject("$SOURCE の版 $version は読めません（読めるのは $VERSION）")
        val meta = AvatarMeta(
            name = o.text("name", limits.maxStringBytes),
            author = o.textOrNull("author", limits.maxStringBytes) ?: "",
            source = o.textOrNull("source", limits.maxStringBytes) ?: "",
            licenseConfirmed = o.bool("licenseConfirmed", false),
            baseHeight = o.float("baseHeight", 0.05f..20f),
        )
        val humanoid = o.obj("humanoid")
        for (bone in HumanBone.REQUIRED) {
            val key = camelName(bone.name)
            if (humanoid[key] == null) reject("${humanoid.at(key)} がありません（必須の骨）")
        }
        return ManifestData(meta, humanoid)
    }

    /** 骨の名前からノードへの対応。知らない骨の名前は読み飛ばし、同じノードを 2 つの骨に使っていれば拒む */
    fun humanoid(h: JsonObject, nodeNames: List<String>): Humanoid {
        val nodes = IntArray(HumanBone.entries.size) { -1 }
        val owner = HashMap<Int, String>()
        for (key in h.keys) {
            val bone = BONE_NAMES[key] ?: continue
            val node = h.namedRef(key, nodeNames, "ノード")
            owner[node]?.let { reject("${h.at(key)} のノード $node 番は $it にも使われています") }
            owner[node] = key
            nodes[bone.ordinal] = node
        }
        return Humanoid(nodes)
    }
}
