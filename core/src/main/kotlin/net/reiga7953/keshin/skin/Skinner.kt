package net.reiga7953.keshin.skin

import net.reiga7953.keshin.math.Mat4
import net.reiga7953.keshin.math.Transform
import net.reiga7953.keshin.model.Avatar
import net.reiga7953.keshin.model.Mesh
import net.reiga7953.keshin.model.Primitive

/**
 * ノードのローカル姿勢からモデル空間の姿勢を出し、CPU で頂点を変形する。
 *
 * 毎フレーム CPU で変形した頂点を Minecraft の頂点バッファへ書く。
 * GPU で変形するようにしても、[jointMatrices] はそのまま渡せる。
 *
 * - スキンのあるメッシュは、骨ごとに「骨のモデル空間の姿勢 × 逆バインド行列」を重みで混ぜて変形する（メッシュのノードの姿勢は使わない）
 * - スキンのないメッシュは、持っているノードのモデル空間の姿勢で動かす
 */
class Skinner(private val avatar: Avatar) {
    private val nodes = avatar.nodes

    /** 現在のローカル姿勢（ノードの番号順）。初期値は初期姿勢 */
    val pose: Array<Transform> = Array(nodes.size) { nodes[it].rest }

    /** モデル空間でのノードの姿勢。[update] で更新 */
    val globals: Array<Mat4> = Array(nodes.size) { Mat4.identity() }

    /** スキンごと・骨ごとの global × inverseBind。頂点に掛ける行列 */
    val jointMatrices: Array<Array<Mat4>> = Array(avatar.skins.size) { s -> Array(avatar.skins[s].joints.size) { Mat4.identity() } }

    fun resetToRest() {
        for (i in nodes.indices) pose[i] = nodes[i].rest
    }

    fun update() {
        for (i in avatar.nodeOrder) {
            val local = pose[i].toMatrix()
            val p = nodes[i].parent
            globals[i] = if (p < 0) local else globals[p] * local
        }
        for ((s, skin) in avatar.skins.withIndex()) {
            for (j in skin.joints.indices) jointMatrices[s][j] = globals[skin.joints[j]] * skin.inverseBind[j]
        }
    }

    /**
     * プリミティブ 1 つを変形して書き出す。outPos・outNrm は頂点数×3。
     * [morphWeights] はシェイプキーの通し番号順の重み（[Mesh.firstMorph] から読む）。null ならシェイプキーを掛けない。
     */
    fun skin(mesh: Mesh, primitive: Primitive, outPos: FloatArray, outNrm: FloatArray, morphWeights: FloatArray? = null) {
        val blended = FloatArray(16)
        val p = primitive.positions
        val n = primitive.normals
        val joints = primitive.joints
        val weights = primitive.weights
        val skinned = mesh.skin >= 0 && joints != null && weights != null
        val matrices = if (mesh.skin >= 0) jointMatrices[mesh.skin] else null
        if (!skinned) globals[mesh.node].m.copyInto(blended)
        // 重みが 0 でないシェイプキーだけを拾っておく
        val activeMorphs = ArrayList<Pair<Int, Float>>()
        if (morphWeights != null) {
            for (k in primitive.morphs.indices) {
                val w = morphWeights.getOrElse(mesh.firstMorph + k) { 0f }
                if (w != 0f) activeMorphs += k to w
            }
        }
        for (v in 0 until primitive.vertexCount) {
            val o = v * 3
            if (skinned) {
                java.util.Arrays.fill(blended, 0f)
                for (k in 0 until 4) {
                    val w = weights!![v * 4 + k]
                    if (w == 0f) continue
                    val jm = matrices!![joints!![v * 4 + k]].m
                    for (e in 0 until 16) blended[e] += jm[e] * w
                }
            }
            var x = p[o]; var y = p[o + 1]; var z = p[o + 2]
            var nx = n[o]; var ny = n[o + 1]; var nz = n[o + 2]
            for ((k, w) in activeMorphs) {
                val target = primitive.morphs[k]
                val dp = target.positions
                x += dp[o] * w; y += dp[o + 1] * w; z += dp[o + 2] * w
                val dn = target.normals ?: continue
                nx += dn[o] * w; ny += dn[o + 1] * w; nz += dn[o + 2] * w
            }
            outPos[o] = blended[0] * x + blended[4] * y + blended[8] * z + blended[12]
            outPos[o + 1] = blended[1] * x + blended[5] * y + blended[9] * z + blended[13]
            outPos[o + 2] = blended[2] * x + blended[6] * y + blended[10] * z + blended[14]
            var rx = blended[0] * nx + blended[4] * ny + blended[8] * nz
            var ry = blended[1] * nx + blended[5] * ny + blended[9] * nz
            var rz = blended[2] * nx + blended[6] * ny + blended[10] * nz
            val len = kotlin.math.sqrt(rx * rx + ry * ry + rz * rz)
            if (len > 1e-6f) { rx /= len; ry /= len; rz /= len }
            outNrm[o] = rx; outNrm[o + 1] = ry; outNrm[o + 2] = rz
        }
    }
}

/** 頂点の書き出し先。Mod 側で Minecraft の VertexConsumer に合わせる。 */
fun interface VertexSink {
    fun vertex(x: Float, y: Float, z: Float, u: Float, v: Float, nx: Float, ny: Float, nz: Float)
}

/**
 * アバター全体を変形して、プリミティブごとに三角形を [VertexSink] へ流す。
 * 作業用の配列を使い回すので、1 アバターにつき 1 つ持つ。
 * プリミティブはメッシュをまたいだ通し番号（[Mesh.firstPrimitive] から並ぶ）で指す。
 */
class SkinnedAvatar(val avatar: Avatar) {
    val skinner = Skinner(avatar)
    private val primitives: List<Primitive> = avatar.meshes.flatMap { it.primitives }
    private val meshOfPrimitive = IntArray(primitives.size).also { out ->
        avatar.meshes.forEachIndexed { mi, m -> for (k in m.primitives.indices) out[m.firstPrimitive + k] = mi }
    }
    private val posBuf = primitives.map { FloatArray(it.vertexCount * 3) }
    private val nrmBuf = primitives.map { FloatArray(it.vertexCount * 3) }

    /** シェイプキーの通し番号順の重み 0..1（まばたき・口の形・ギミックのシェイプキー）。初期値はモデルの値 */
    val morphWeights = FloatArray(avatar.morphCount).also { out ->
        for (m in avatar.meshes) m.morphWeights.copyInto(out, m.firstMorph)
    }

    /** 描かないメッシュ（ギミックで非表示）は変形も飛ばす。メッシュの番号順 */
    val meshVisible = BooleanArray(avatar.meshes.size) { true }

    /** プリミティブ（通し番号）を持つメッシュを描くか。描かないプリミティブのテクスチャは作らなくてよい */
    fun primitiveVisible(primitive: Int): Boolean = meshVisible[meshOfPrimitive[primitive]]

    fun setMorph(name: String, weight: Float) {
        for (m in avatar.meshes) m.morphNames.forEachIndexed { k, n -> if (n == name) morphWeights[m.firstMorph + k] = weight }
    }

    fun skinAll() {
        skinner.update()
        for ((mi, mesh) in avatar.meshes.withIndex()) {
            if (!meshVisible[mi]) continue
            for ((k, primitive) in mesh.primitives.withIndex()) {
                val p = mesh.firstPrimitive + k
                skinner.skin(mesh, primitive, posBuf[p], nrmBuf[p], morphWeights)
            }
        }
    }

    /** [skinAll] の結果のうち、プリミティブ 1 つの三角形を書き出す。マテリアルの差し替えは呼ぶ側で選ぶ */
    fun emitPrimitive(primitive: Int, sink: VertexSink) {
        if (!primitiveVisible(primitive)) return
        val prim = primitives[primitive]
        val pos = posBuf[primitive]; val nrm = nrmBuf[primitive]; val uv = prim.uv0
        for (idx in prim.indices) {
            val o = idx * 3
            sink.vertex(pos[o], pos[o + 1], pos[o + 2], uv[idx * 2], uv[idx * 2 + 1], nrm[o], nrm[o + 1], nrm[o + 2])
        }
    }

    /** 指定マテリアルの（差し替えのない）プリミティブをまとめて書き出す */
    fun emit(material: Int, sink: VertexSink) {
        for (p in primitives.indices) if (primitives[p].material == material) emitPrimitive(p, sink)
    }
}
