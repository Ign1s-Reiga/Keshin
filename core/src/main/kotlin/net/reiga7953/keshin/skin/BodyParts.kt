package net.reiga7953.keshin.skin

import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.model.Avatar

/**
 * 頂点ごとの体の部位。頂点を動かすいちばん重い骨か、その親をたどって最初に当たる Humanoid の骨で決める（スキンの無いメッシュは付いているノードで）。
 * 揺れもので動く骨（揺れものの根から下。Humanoid の骨と、揺れものが動かさない骨は除く）がいちばん重い頂点は、髪やスカートなどなので部位を持たない。
 * プリミティブはメッシュをまたいだ通し番号で指す（[SkinnedAvatar] と同じ）。
 */
class BodyParts(avatar: Avatar) {
    /** プリミティブごと、頂点ごとの部位（[HumanBone] の番号）。揺れもので動く頂点と、Humanoid の骨の下に無い頂点は -1 */
    val bones: Array<IntArray>

    /** 横になった体の高さを測る頂点（部位が [TRUNK] のもの）。プリミティブごとの頂点の番号 */
    val trunk: Array<IntArray>

    /** 座ったりまたがったりした体の高さを測る頂点（部位が腰のもの。尻と股）。プリミティブごとの頂点の番号 */
    val seat: Array<IntArray>

    /** 腹ばいで床を這う体の高さを測る頂点（部位を持つすべての頂点。床に着くのは胸・肘と前腕・膝のどれか）。プリミティブごとの頂点の番号 */
    val body: Array<IntArray>

    init {
        val human = HashMap<Int, Int>()
        for (b in HumanBone.entries) avatar.humanoid[b].takeIf { it >= 0 }?.let { human[it] = b.ordinal }
        val moving = BooleanArray(avatar.nodes.size)
        for (spring in avatar.springs.springs) {
            val ignored = spring.ignore.toSet()
            val stack = ArrayDeque<Int>().apply { addLast(spring.root) }
            while (stack.isNotEmpty()) {
                val n = stack.removeLast()
                if (n !in avatar.nodes.indices || n in ignored) continue
                if (n !in human) moving[n] = true
                for (c in avatar.nodes[n].children) stack.addLast(c)
            }
        }
        val boneOfNode = IntArray(avatar.nodes.size) { n ->
            if (moving[n]) return@IntArray -1
            var k = n
            var steps = 0
            while (k >= 0 && k !in human && steps++ < avatar.nodes.size) k = avatar.nodes[k].parent
            if (k < 0) -1 else human[k] ?: -1
        }
        val bones = ArrayList<IntArray>()
        for (mesh in avatar.meshes) for (prim in mesh.primitives) {
            val joints = prim.joints
            val weights = prim.weights
            val skin = avatar.skins.getOrNull(mesh.skin)
            bones += IntArray(prim.vertexCount) { v ->
                val node = if (skin == null || joints == null || weights == null) mesh.node else {
                    var best = 0
                    for (k in 1 until 4) if (weights[v * 4 + k] > weights[v * 4 + best]) best = k
                    skin.joints.getOrElse(joints[v * 4 + best]) { -1 }
                }
                if (node in avatar.nodes.indices) boneOfNode[node] else -1
            }
        }
        this.bones = bones.toTypedArray()
        trunk = select(TRUNK)
        seat = select(setOf(HumanBone.HIPS))
        body = select(HumanBone.entries.toSet())
    }

    /** 部位が [parts] のどれかの頂点。プリミティブごとの頂点の番号 */
    private fun select(parts: Set<HumanBone>): Array<IntArray> {
        val wanted = BooleanArray(HumanBone.entries.size).also { for (b in parts) it[b.ordinal] = true }
        return Array(bones.size) { p -> bones[p].indices.filter { v -> bones[p][v].let { it >= 0 && wanted[it] } }.toIntArray() }
    }

    companion object {
        /**
         * 横になった体がベッドに着くところ: 胴・首・頭と、腕と脚の付け根（肩・上腕・太もも）。
         * 前腕・手・指・すね・足は、置き方によってはベッドより下へ垂れるので、高さを決めるのには使わない
         */
        val TRUNK = setOf(
            HumanBone.HIPS, HumanBone.SPINE, HumanBone.CHEST, HumanBone.UPPER_CHEST, HumanBone.NECK, HumanBone.HEAD,
            HumanBone.LEFT_SHOULDER, HumanBone.RIGHT_SHOULDER, HumanBone.LEFT_UPPER_ARM, HumanBone.RIGHT_UPPER_ARM, HumanBone.LEFT_UPPER_LEG, HumanBone.RIGHT_UPPER_LEG,
        )
    }
}
