package net.reiga7953.keshin.converter

import net.reiga7953.keshin.converter.unity.SceneIndex
import net.reiga7953.keshin.converter.unity.UnityProject
import net.reiga7953.keshin.converter.unity.VrcAvatarImporter
import net.reiga7953.keshin.format.AnimClip
import net.reiga7953.keshin.format.AvatarObject
import net.reiga7953.keshin.format.Expression
import net.reiga7953.keshin.format.Material
import net.reiga7953.keshin.format.KeshinLimits
import net.reiga7953.keshin.format.Mesh
import net.reiga7953.keshin.format.Morph
import net.reiga7953.keshin.format.PngInfo
import net.reiga7953.keshin.format.Texture
import net.reiga7953.keshin.format.Track
import net.reiga7953.keshin.format.TrackKind
import java.nio.file.Paths

/**
 * 変換中のアバターの物体・メッシュ・シェイプキーを、Unity のパスや名前から引けるようにする。
 * Unity のギミックの取り込みと、設定ファイルの表情づくりもここで行う。
 */
internal class GimmickBuilder(
    private val names: List<String>,
    private val parents: List<Int>,
    private val bones: List<Int>,
    private val meshes: List<Mesh>,
    private val morphs: List<Morph>,
    private val materials: MutableList<Material>,
    private val textures: MutableList<Texture>,
    private val limits: KeshinLimits,
    private val warnings: MutableList<String>,
) : SceneIndex {

    private val active = BooleanArray(names.size) { true }

    /** Blender が重複した名前に付ける ".001" を外す */
    private fun normalize(n: String) = n.replace(Regex("""\.\d{3}$"""), "")

    /** 物体ごとの、ルートからの名前の並び */
    private val paths: List<List<String>> = names.indices.map { i ->
        val out = ArrayList<String>()
        var cur = i
        while (cur >= 0) { out += normalize(names[cur]); cur = parents[cur] }
        out.reversed()
    }

    fun objects(): List<AvatarObject> = names.indices.map { AvatarObject(names[it], parents[it], bones[it], active[it]) }

    /**
     * Unity のパス（アバターのルートからの相対）は、glTF ではその上に Armature などが付くことがある。
     * パスの末尾が一致する物体のうち、いちばん浅いものを選ぶ。
     */
    override fun findObject(unityPath: String): Int {
        val segs = unityPath.split('/').filter { it.isNotEmpty() }.map { normalize(it) }
        if (segs.isEmpty()) return -1
        var best = -1
        for (i in paths.indices) {
            val p = paths[i]
            if (p.size >= segs.size && p.subList(p.size - segs.size, p.size) == segs) {
                if (best < 0 || p.size < paths[best].size) best = i
            }
        }
        return best
    }

    override fun meshesOf(obj: Int): List<Int> = meshes.indices.filter { meshes[it].obj == obj }
    override fun meshSlot(mesh: Int): Int = meshes[mesh].slot
    override fun morphsOf(obj: Int, name: String): List<Int> {
        val ms = meshesOf(obj).toSet()
        return morphs.indices.filter { morphs[it].mesh in ms && morphs[it].name == name }
    }

    override fun boneOf(obj: Int): Int = bones.getOrElse(obj) { -1 }
    override fun setDefaultActive(obj: Int, active: Boolean) { this.active[obj] = active }

    override fun addMaterial(material: Material): Int {
        if (materials.size >= limits.maxMaterials) return -1
        materials += material
        return materials.size - 1
    }

    override fun addTexture(name: String, png: ByteArray): Int {
        if (textures.size >= limits.maxTextures) {
            warnings += "テクスチャが ${limits.maxTextures} 枚を超えたので $name は使いません"
            return -1
        }
        val (w, h) = PngInfo.size(png) ?: return -1
        textures += Texture(name, png, w, h)
        return textures.size - 1
    }

    fun importUnity(u: AvatarConfig.UnityConfig): VrcAvatarImporter.Result {
        val project = UnityProject(Paths.get(u.project))
        val avatarFile = project.root.resolve(u.avatar).normalize()
        return VrcAvatarImporter(project, this, warnings, limits).import(
            avatarFile, u.avatarName,
            u.extraControllers.map { project.root.resolve(it) },
            u.extraMenus.map { project.root.resolve(it) },
        )
    }

    /**
     * 設定ファイルの表情（表情名 → シェイプキー名 → 重み）を、動かないアニメーションにする。
     * @return (足すアニメーション, 表情)。アニメーションの番号は [clipOffset] から始まる
     */
    fun configExpressions(defs: Map<String, Map<String, Float>>, clipOffset: Int): Pair<List<AnimClip>, List<Expression>> {
        val clips = ArrayList<AnimClip>()
        val expressions = ArrayList<Expression>()
        for ((name, weights) in defs) {
            val tracks = weights.flatMap { (morphName, w) ->
                val targets = morphs.indices.filter { morphs[it].name == morphName }
                if (targets.isEmpty()) warnings += "表情 '$name' のシェイプキー '$morphName' が見つかりません"
                targets.map { Track(TrackKind.MORPH, it, 0, floatArrayOf(0f, w, 0f, 0f)) }
            }
            if (tracks.isEmpty()) continue
            clips += AnimClip("expression:$name", 0f, false, tracks)
            expressions += Expression(name, clip = clipOffset + clips.size - 1)
        }
        return clips to expressions
    }
}
