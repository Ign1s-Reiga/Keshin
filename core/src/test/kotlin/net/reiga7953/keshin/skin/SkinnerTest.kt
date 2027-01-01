package net.reiga7953.keshin.skin

import net.reiga7953.keshin.TestAvatars
import net.reiga7953.keshin.anim.HumanoidRig
import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.math.Mat4
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Transform
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.Mesh
import net.reiga7953.keshin.model.MorphTarget
import net.reiga7953.keshin.model.Primitive
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SkinnerTest {

    @Test
    fun restPoseLeavesVerticesInPlace() {
        val a = TestAvatars.twoBone()
        val s = Skinner(a)
        s.update()
        s.jointMatrices[0].forEach { assertTrue(it.approxEquals(Mat4.identity()), "rest joint matrix should be identity:\n$it") }
        val pos = FloatArray(9); val nrm = FloatArray(9)
        val prim = a.meshes[0].primitives[0]
        s.skin(a.meshes[0], prim, pos, nrm)
        for (i in pos.indices) assertEquals(prim.positions[i], pos[i], 1e-5f)
    }

    @Test
    fun rotatingTipBoneMovesOnlyItsVertices() {
        val a = TestAvatars.twoBone()
        val s = Skinner(a)
        // 先のボーンを Z 軸まわりに 90 度。(0,2,0) は根元から 1 上の関節を中心に回って (-1,1,0) へ
        s.pose[1] = Transform(a.nodes[1].rest.t, Quat.axisAngle(Vec3(0f, 0f, 1f), (PI / 2).toFloat()))
        s.update()
        val pos = FloatArray(9); val nrm = FloatArray(9)
        s.skin(a.meshes[0], a.meshes[0].primitives[0], pos, nrm)
        assertEquals(-1f, pos[3], 1e-5f); assertEquals(1f, pos[4], 1e-5f)
        // 根元に付いた頂点は動かない
        assertEquals(1f, pos[6], 1e-5f); assertEquals(0f, pos[7], 1e-5f)
    }

    @Test
    fun meshWithoutSkinFollowsItsNodeAndParentScale() {
        val a = TestAvatars.rigid()
        val s = Skinner(a)
        s.update()
        val pos = FloatArray(9); val nrm = FloatArray(9)
        s.skin(a.meshes[0], a.meshes[0].primitives[0], pos, nrm)
        // root の 2 倍の拡大で、holder の (0,1,0) は (0,2,0)、頂点 (1,0,0) は (2,2,0) に来る
        assertEquals(0f, pos[0], 1e-5f); assertEquals(2f, pos[1], 1e-5f)
        assertEquals(2f, pos[3], 1e-5f); assertEquals(2f, pos[4], 1e-5f)
        // 法線は向きだけを保つ
        assertEquals(1f, nrm[2], 1e-5f)
    }

    @Test
    fun morphWeightsOffsetBeforeSkinning() {
        val a = TestAvatars.twoBone()
        val sk = SkinnedAvatar(a)
        sk.setMorph("stretch", 1f)
        sk.skinAll()
        val out = ArrayList<Float>()
        sk.emit(0) { _, y, _, _, _, _, _, _ -> out += y }
        assertEquals(listOf(0f, 2.5f, 0f), out)
    }

    @Test
    fun hiddenMeshesAreNotEmitted() {
        val sk = SkinnedAvatar(TestAvatars.twoBone())
        sk.meshVisible[0] = false
        sk.skinAll()
        var count = 0
        sk.emitPrimitive(0) { _, _, _, _, _, _, _, _ -> count++ }
        assertEquals(0, count)
        assertEquals(false, sk.primitiveVisible(0))
        sk.meshVisible[0] = true
        assertEquals(true, sk.primitiveVisible(0))
    }

    /** Armature に拡縮があっても、Humanoid の骨の初期位置と腰のずらしはモデル空間で合う */
    @Test
    fun humanoidRigUsesParentScale() {
        val prim = Primitive(0, FloatArray(3), floatArrayOf(0f, 0f, 1f), FloatArray(2), null, null, null, null, intArrayOf(0, 0, 0), emptyList())
        val a = TestAvatars.build(
            "scaled", 1f,
            listOf(
                TestAvatars.NodeSpec("Armature", -1, Transform(s = Vec3(0.5f, 0.5f, 0.5f))),
                TestAvatars.NodeSpec("Hips", 0, Transform(Vec3(0f, 1.8f, 0f))),
                TestAvatars.NodeSpec("Head", 1, Transform(Vec3(0f, 1.2f, 0f))),
                TestAvatars.NodeSpec("Body", -1, Transform.IDENTITY),
            ),
            meshNode = 3, joints = IntArray(0), primitive = prim,
            humanoid = mapOf(HumanBone.HIPS to 1, HumanBone.HEAD to 2),
        )
        val s = Skinner(a)
        val rig = HumanoidRig(a, s)
        assertEquals(Vec3(0f, 0.9f, 0f), rig.restPosition(HumanBone.HIPS))
        assertEquals(1.5f, rig.restPosition(HumanBone.HEAD)!!.y, 1e-5f)
        rig.offsetHips(Vec3(0f, -0.1f, 0f))
        s.update()
        assertEquals(0.8f, s.globals[1].translation().y, 1e-5f)
    }

    @Test
    fun matrixInverseRoundTrips() {
        val m = Mat4.fromTRS(Vec3(1f, 2f, 3f), Quat.axisAngle(Vec3(1f, 1f, 0f), 0.7f), Vec3(2f, 2f, 2f))
        assertTrue((m * m.inverse()).approxEquals(Mat4.identity()))
    }

    /** 変換シェーダー向けの頂点: 接線はシェイプキーの差分を足して骨で回し、w の符号を反転して、UV は Unity の向きに戻す */
    @Test
    fun emitsUnityVerticesWithSkinnedTangents() {
        val primitive = Primitive(
            material = 0,
            positions = floatArrayOf(0f, 0f, 0f, 0f, 2f, 0f, 1f, 0f, 0f),
            normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
            uv0 = floatArrayOf(0f, 0f, 0f, 1f, 1f, 0f),
            uv1 = floatArrayOf(0.25f, 0.75f, 0.25f, 0.75f, 0.25f, 0.75f),
            colors = floatArrayOf(1f, 0.5f, 0.25f, 1f, 1f, 0.5f, 0.25f, 1f, 1f, 0.5f, 0.25f, 1f),
            joints = intArrayOf(0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0),
            weights = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f),
            indices = intArrayOf(0, 1, 2),
            morphs = listOf(MorphTarget.dense(floatArrayOf(0f, 0f, 0f, 0f, 0.5f, 0f, 0f, 0f, 0f), null, floatArrayOf(0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f))),
            tangents = floatArrayOf(1f, 0f, 0f, 1f, 1f, 0f, 0f, -1f, 0f, 1f, 0f, 1f),
        )
        val a = TestAvatars.build(
            "tangents", 2f,
            listOf(TestAvatars.NodeSpec("root", -1, Transform.IDENTITY), TestAvatars.NodeSpec("tip", 0, Transform(Vec3(0f, 1f, 0f))), TestAvatars.NodeSpec("plate", 1, Transform.IDENTITY)),
            meshNode = 2, joints = intArrayOf(0, 1), primitive = primitive, morphNames = listOf("stretch"),
        )
        val sk = SkinnedAvatar(a)
        sk.skinTangents = true
        sk.setMorph("stretch", 1f)
        sk.skinner.pose[1] = Transform(a.nodes[1].rest.t, Quat.axisAngle(Vec3(0f, 0f, 1f), (PI / 2).toFloat()))
        sk.skinAll()
        val out = ArrayList<FloatArray>()
        sk.emitUnity(0, flipWinding = true, uvBake = floatArrayOf(2f, 1f, 0.5f, 0f)) { x, y, z, nx, ny, nz, tx, ty, tz, tw, u0, v0, u1, v1, r, g, b, alpha ->
            out += floatArrayOf(x, y, z, nx, ny, nz, tx, ty, tz, tw, u0, v0, u1, v1, r, g, b, alpha)
        }
        // 向きを逆にしたので 0・2・1 の順
        for ((v, x) in out.zip(listOf(0f, 1f, -1.5f))) assertEquals(x, v[0], 1e-5f)
        val h = 1f / sqrt(2f)
        val expected = listOf(
            // 根元: 接線はそのまま、w は反転。UV は (0, 1) を拡大 2・ずらし 0.5 から戻す
            floatArrayOf(1f, 0f, 0f, -1f, -0.25f, 1f),
            floatArrayOf(0f, 1f, 0f, -1f, 0.25f, 1f),
            // 先: シェイプキーで (1, 1, 0) になった接線を Z のまわりに 90° 回す
            floatArrayOf(-h, h, 0f, 1f, -0.25f, 0f),
        )
        for ((v, e) in out.zip(expected)) {
            for (i in 0 until 4) assertEquals(e[i], v[6 + i], 1e-5f)
            assertEquals(e[4], v[10], 1e-5f)
            assertEquals(e[5], v[11], 1e-5f)
            assertEquals(0.25f, v[12], 1e-6f)
            assertEquals(0.25f, v[13], 1e-6f)
            assertEquals(listOf(1f, 0.5f, 0.25f, 1f), v.slice(14..17))
        }
        // 接線を変形しないときは (1, 0, 0, 1)
        sk.skinTangents = false
        sk.emitUnity(0, flipWinding = false, uvBake = null) { _, _, _, _, _, _, tx, ty, tz, tw, _, _, _, _, _, _, _, _ ->
            assertEquals(listOf(1f, 0f, 0f, 1f), listOf(tx, ty, tz, tw))
        }
    }

    /**
     * シェイプキーの差分を動く頂点だけで持っても、全部の頂点で持っていた前の作り（[denseSkin]）と形が 1 つも変わらない。
     * 「あ」から「お」へ 60 コマかけて移り、骨も回しながら、毎コマの位置・法線・接線を比べる
     */
    @Test
    fun shapeKeysKeepingOnlyMovedVerticesGiveTheSameShapeWhileBlending() {
        val n = 60
        val rnd = java.util.Random(7953)
        fun r(scale: Float) = (rnd.nextFloat() - 0.5f) * scale
        // 差分。頂点ごとに、動かない・位置だけ・法線だけ・接線だけ・全部が入れ替わる（「あ」と「お」でずらす）
        fun delta(shift: Int): Array<FloatArray> {
            val d = Array(3) { FloatArray(n * 3) }
            for (v in 0 until n) {
                val kind = (v + shift) % 5
                for (c in 0 until 3) {
                    if (kind == 1 || kind == 4) d[0][v * 3 + c] = r(0.1f)
                    if (kind == 2 || kind == 4) d[1][v * 3 + c] = r(1f)
                    if (kind == 3 || kind == 4) d[2][v * 3 + c] = r(1f)
                }
            }
            return d
        }
        val dense = listOf(delta(0), delta(2))
        val primitive = Primitive(
            material = 0,
            positions = FloatArray(n * 3) { r(2f) },
            normals = FloatArray(n * 3) { r(2f) },
            uv0 = FloatArray(n * 2),
            uv1 = null,
            colors = null,
            joints = IntArray(n * 4) { if (it % 4 == 1) 1 else 0 },
            weights = FloatArray(n * 4).also { w -> for (v in 0 until n) { val a = rnd.nextFloat(); w[v * 4] = a; w[v * 4 + 1] = 1f - a } },
            indices = IntArray(n) { it },
            morphs = dense.map { MorphTarget.dense(it[0], it[1], it[2]) },
            tangents = FloatArray(n * 4) { if (it % 4 == 3) (if (rnd.nextBoolean()) 1f else -1f) else r(2f) },
        )
        // 動かない頂点は持たない
        for (m in primitive.morphs) assertEquals(n * 4 / 5, m.vertices.size)
        val a = TestAvatars.build(
            "blend", 2f,
            listOf(TestAvatars.NodeSpec("root", -1, Transform.IDENTITY), TestAvatars.NodeSpec("tip", 0, Transform(Vec3(0f, 1f, 0f))), TestAvatars.NodeSpec("face", 1, Transform.IDENTITY)),
            meshNode = 2, joints = intArrayOf(0, 1), primitive = primitive, morphNames = listOf("あ", "お"),
        )
        val s = Skinner(a)
        val mesh = a.meshes[0]
        val prim = mesh.primitives[0]
        for (f in 0..60) {
            val o = f / 60f
            val weights = floatArrayOf(1f - o, o)
            s.pose[1] = Transform(a.nodes[1].rest.t, Quat.axisAngle(Vec3(0.3f, 0.2f, 1f).normalized(), f * 0.03f))
            s.update()
            val pos = FloatArray(n * 3); val nrm = FloatArray(n * 3); val tan = FloatArray(n * 4)
            s.skin(mesh, prim, pos, nrm, weights, tan)
            val ePos = FloatArray(n * 3); val eNrm = FloatArray(n * 3); val eTan = FloatArray(n * 4)
            denseSkin(s, mesh, prim, dense, weights, ePos, eNrm, eTan)
            for (i in pos.indices) assertTrue(pos[i] == ePos[i] && nrm[i] == eNrm[i], "コマ $f の ${i / 3} 番の頂点")
            for (i in tan.indices) assertTrue(tan[i] == eTan[i], "コマ $f の ${i / 4} 番の頂点の接線")
        }
    }

    /** 前の作りの変形（シェイプキーの差分を全部の頂点ぶん持ち、全部の頂点に足す）。[Skinner.skin] から写したもの */
    private fun denseSkin(s: Skinner, mesh: Mesh, primitive: Primitive, dense: List<Array<FloatArray>>, morphWeights: FloatArray, outPos: FloatArray, outNrm: FloatArray, outTan: FloatArray) {
        val blended = FloatArray(16)
        val p = primitive.positions
        val n = primitive.normals
        val t = primitive.tangents!!
        val joints = primitive.joints!!
        val weights = primitive.weights!!
        val matrices = s.jointMatrices[mesh.skin]
        val activeMorphs = ArrayList<Pair<Int, Float>>()
        for (k in dense.indices) {
            val w = morphWeights.getOrElse(mesh.firstMorph + k) { 0f }
            if (w != 0f) activeMorphs += k to w
        }
        for (v in 0 until primitive.vertexCount) {
            val o = v * 3
            java.util.Arrays.fill(blended, 0f)
            for (k in 0 until 4) {
                val w = weights[v * 4 + k]
                if (w == 0f) continue
                val jm = matrices[joints[v * 4 + k]].m
                for (e in 0 until 16) blended[e] += jm[e] * w
            }
            var x = p[o]; var y = p[o + 1]; var z = p[o + 2]
            var nx = n[o]; var ny = n[o + 1]; var nz = n[o + 2]
            var tx = t[v * 4]; var ty = t[v * 4 + 1]; var tz = t[v * 4 + 2]
            for ((k, w) in activeMorphs) {
                val (dp, dn, dt) = dense[k]
                x += dp[o] * w; y += dp[o + 1] * w; z += dp[o + 2] * w
                tx += dt[o] * w; ty += dt[o + 1] * w; tz += dt[o + 2] * w
                nx += dn[o] * w; ny += dn[o + 1] * w; nz += dn[o + 2] * w
            }
            outPos[o] = blended[0] * x + blended[4] * y + blended[8] * z + blended[12]
            outPos[o + 1] = blended[1] * x + blended[5] * y + blended[9] * z + blended[13]
            outPos[o + 2] = blended[2] * x + blended[6] * y + blended[10] * z + blended[14]
            var rx = blended[0] * nx + blended[4] * ny + blended[8] * nz
            var ry = blended[1] * nx + blended[5] * ny + blended[9] * nz
            var rz = blended[2] * nx + blended[6] * ny + blended[10] * nz
            val len = sqrt(rx * rx + ry * ry + rz * rz)
            if (len > 1e-6f) { rx /= len; ry /= len; rz /= len }
            outNrm[o] = rx; outNrm[o + 1] = ry; outNrm[o + 2] = rz
            var sx = blended[0] * tx + blended[4] * ty + blended[8] * tz
            var sy = blended[1] * tx + blended[5] * ty + blended[9] * tz
            var sz = blended[2] * tx + blended[6] * ty + blended[10] * tz
            val tl = sqrt(sx * sx + sy * sy + sz * sz)
            if (tl > 1e-6f) { sx /= tl; sy /= tl; sz /= tl }
            val q = v * 4
            outTan[q] = sx; outTan[q + 1] = sy; outTan[q + 2] = sz; outTan[q + 3] = t[q + 3]
        }
    }
}
