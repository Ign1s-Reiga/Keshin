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
     * [outTan]（頂点数×4）を渡すと、接線（[Primitive.tangents]）も法線と同じく変形して書く（w はそのまま）。接線の無いプリミティブでは書かない
     */
    fun skin(mesh: Mesh, primitive: Primitive, outPos: FloatArray, outNrm: FloatArray, morphWeights: FloatArray? = null, outTan: FloatArray? = null) {
        val blended = FloatArray(16)
        val p = primitive.positions
        val n = primitive.normals
        val t = if (outTan != null) primitive.tangents else null
        val joints = primitive.joints
        val weights = primitive.weights
        val skinned = mesh.skin >= 0 && joints != null && weights != null
        val matrices = if (mesh.skin >= 0) jointMatrices[mesh.skin] else null
        if (!skinned) globals[mesh.node].m.copyInto(blended)
        // 重みが 0 でないシェイプキーだけを、番号の順に拾っておく。差分を持つ頂点は小さい順に並んでいるので、
        // シェイプキーごとに次に見る位置（[cursor]）を覚え、頂点の順に進める
        val morphs = primitive.morphs
        val activeMorphs = IntArray(morphs.size)
        val activeWeights = FloatArray(morphs.size)
        var activeCount = 0
        if (morphWeights != null) {
            for (k in morphs.indices) {
                val w = morphWeights.getOrElse(mesh.firstMorph + k) { 0f }
                if (w != 0f && morphs[k].vertices.isNotEmpty()) {
                    activeMorphs[activeCount] = k
                    activeWeights[activeCount] = w
                    activeCount++
                }
            }
        }
        val cursor = IntArray(activeCount)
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
            var tx = 0f; var ty = 0f; var tz = 0f
            if (t != null) {
                tx = t[v * 4]; ty = t[v * 4 + 1]; tz = t[v * 4 + 2]
            }
            for (j in 0 until activeCount) {
                val target = morphs[activeMorphs[j]]
                val c = cursor[j]
                if (c >= target.vertices.size || target.vertices[c] != v) continue
                cursor[j] = c + 1
                val w = activeWeights[j]
                val d = c * 3
                val dp = target.positions
                x += dp[d] * w; y += dp[d + 1] * w; z += dp[d + 2] * w
                if (t != null) target.tangents?.let { dt -> tx += dt[d] * w; ty += dt[d + 1] * w; tz += dt[d + 2] * w }
                val dn = target.normals ?: continue
                nx += dn[d] * w; ny += dn[d + 1] * w; nz += dn[d + 2] * w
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
            if (t != null) {
                var sx = blended[0] * tx + blended[4] * ty + blended[8] * tz
                var sy = blended[1] * tx + blended[5] * ty + blended[9] * tz
                var sz = blended[2] * tx + blended[6] * ty + blended[10] * tz
                val tl = kotlin.math.sqrt(sx * sx + sy * sy + sz * sz)
                if (tl > 1e-6f) { sx /= tl; sy /= tl; sz /= tl }
                val q = v * 4
                outTan!![q] = sx; outTan[q + 1] = sy; outTan[q + 2] = sz; outTan[q + 3] = t[q + 3]
            }
        }
    }
}

/** 頂点の書き出し先。Mod 側で Minecraft の VertexConsumer に合わせる。 */
fun interface VertexSink {
    fun vertex(x: Float, y: Float, z: Float, u: Float, v: Float, nx: Float, ny: Float, nz: Float)
}

/**
 * 変換シェーダー（Unity のシェーダー）へ流す頂点。位置・法線・接線はモデルの空間（glTF の向き）のまま、UV は Unity の向き（下が v = 0）。
 * 接線の w は、Unity のシェーダーが従接線 = cross(法線, 接線) × w で使う向きにしてある（[SkinnedAvatar.emitUnity]）。
 * 色は頂点カラー（Unity のメッシュの値のまま。無ければ白）
 */
fun interface UnityVertexSink {
    fun vertex(
        x: Float, y: Float, z: Float,
        nx: Float, ny: Float, nz: Float,
        tx: Float, ty: Float, tz: Float, tw: Float,
        u0: Float, v0: Float, u1: Float, v1: Float,
        r: Float, g: Float, b: Float, a: Float,
    )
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

    /** 接線を変形するか（変換シェーダーで描くときだけ。Mod 独自では使わない） */
    var skinTangents = false

    /** 接線の変形先（接線のあるプリミティブだけ。初めて変形するときに作る） */
    private val tanBuf = arrayOfNulls<FloatArray>(primitives.size)

    /** シェイプキーの通し番号順の重み 0..1（まばたき・口の形・ギミックのシェイプキー）。初期値はモデルの値 */
    val morphWeights = FloatArray(avatar.morphCount).also { out ->
        for (m in avatar.meshes) m.morphWeights.copyInto(out, m.firstMorph)
    }

    /** 描かないメッシュ（ギミックで非表示）は変形も飛ばす。メッシュの番号順 */
    val meshVisible = BooleanArray(avatar.meshes.size) { true }

    /** プリミティブ（通し番号）を持つメッシュを描くか。描かないプリミティブのテクスチャは作らなくてよい */
    fun primitiveVisible(primitive: Int): Boolean = meshVisible[meshOfPrimitive[primitive]]

    /** プリミティブ（通し番号）を持つメッシュの番号 */
    fun meshOf(primitive: Int): Int = meshOfPrimitive[primitive]

    /**
     * [skinAll] の結果のうち、プリミティブ 1 つの頂点を囲む箱を [out] に広げる（最小 xyz、最大 xyz の 6 つ。初めは +∞ と −∞ にしておく）。
     * 変換シェーダーの半透明のものを、Unity と同じくメッシュの中心までの距離で並べるのに使う
     */
    fun extendBounds(primitive: Int, out: FloatArray) {
        val pos = posBuf[primitive]
        var o = 0
        while (o < pos.size) {
            for (c in 0 until 3) {
                val x = pos[o + c]
                if (x < out[c]) out[c] = x
                if (x > out[c + 3]) out[c + 3] = x
            }
            o += 3
        }
    }

    fun setMorph(name: String, weight: Float) {
        for (m in avatar.meshes) m.morphNames.forEachIndexed { k, n -> if (n == name) morphWeights[m.firstMorph + k] = weight }
    }

    fun skinAll() {
        skinner.update()
        for ((mi, mesh) in avatar.meshes.withIndex()) {
            if (!meshVisible[mi]) continue
            for ((k, primitive) in mesh.primitives.withIndex()) {
                val p = mesh.firstPrimitive + k
                val tan = if (skinTangents && primitive.tangents != null) tanBuf[p] ?: FloatArray(primitive.vertexCount * 4).also { tanBuf[p] = it } else null
                skinner.skin(mesh, primitive, posBuf[p], nrmBuf[p], morphWeights, tan)
            }
        }
    }

    /**
     * [skinAll] の結果のうち、[vertices]（プリミティブごとの頂点の番号。[BodyParts.trunk] など）の頂点で、(dx, dy, dz) との内積のいちばん小さい値（モデルの空間）。
     * 隠れているプリミティブは見ない。頂点が 1 つも無ければ NaN
     */
    fun lowest(vertices: Array<IntArray>, dx: Float, dy: Float, dz: Float): Float {
        var low = Float.POSITIVE_INFINITY
        for (p in vertices.indices) {
            if (p >= primitives.size || !primitiveVisible(p)) continue
            val pos = posBuf[p]
            for (v in vertices[p]) {
                val o = v * 3
                val d = pos[o] * dx + pos[o + 1] * dy + pos[o + 2] * dz
                if (d < low) low = d
            }
        }
        return if (low == Float.POSITIVE_INFINITY) Float.NaN else low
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

    /**
     * [skinAll] の結果のうち、プリミティブ 1 つの三角形を変換シェーダー向けに書き出す（設計書「変換シェーダーの本番の作り」）。
     * [flipWinding] なら三角形の向きを逆にする（表を消すパスを、裏を消す描き方で描くため）。
     * [uvBake] は書き出しで UV に焼き込んだ拡大・ずらし（[net.reiga7953.keshin.model.MaterialShader.uv]）で、Unity の向きに戻してから外す。
     * 接線の w は符号を反転する: 書き出しで X を反転したので、glTF の空間で Unity の向きの UV を使うと、従接線の向きが逆になるため。
     * 接線が無ければ (1, 0, 0, 1)（[skinTangents] が偽のときも）
     */
    fun emitUnity(primitive: Int, flipWinding: Boolean, uvBake: FloatArray?, sink: UnityVertexSink) {
        if (!primitiveVisible(primitive)) return
        val prim = primitives[primitive]
        val pos = posBuf[primitive]; val nrm = nrmBuf[primitive]
        val tan = if (skinTangents && prim.tangents != null) tanBuf[primitive] else null
        val uv0 = prim.uv0; val uv1 = prim.uv1; val colors = prim.colors
        val sx = uvBake?.get(0) ?: 1f; val sy = uvBake?.get(1) ?: 1f
        val ox = uvBake?.get(2) ?: 0f; val oy = uvBake?.get(3) ?: 0f
        val idx = prim.indices
        fun put(i: Int) {
            val o = i * 3
            val q = i * 4
            val u = (uv0[i * 2] - ox) / sx
            val v = (1f - uv0[i * 2 + 1] - oy) / sy
            sink.vertex(
                pos[o], pos[o + 1], pos[o + 2],
                nrm[o], nrm[o + 1], nrm[o + 2],
                tan?.get(q) ?: 1f, tan?.get(q + 1) ?: 0f, tan?.get(q + 2) ?: 0f, if (tan != null) -tan[q + 3] else 1f,
                u, v,
                uv1?.get(i * 2) ?: 0f, if (uv1 != null) 1f - uv1[i * 2 + 1] else 0f,
                colors?.get(q) ?: 1f, colors?.get(q + 1) ?: 1f, colors?.get(q + 2) ?: 1f, colors?.get(q + 3) ?: 1f,
            )
        }
        var t = 0
        while (t < idx.size) {
            put(idx[t])
            if (flipWinding) { put(idx[t + 2]); put(idx[t + 1]) } else { put(idx[t + 1]); put(idx[t + 2]) }
            t += 3
        }
    }
}
