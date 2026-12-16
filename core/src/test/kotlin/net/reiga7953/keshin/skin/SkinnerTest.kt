package net.reiga7953.keshin.skin

import net.reiga7953.keshin.TestAvatars
import net.reiga7953.keshin.anim.HumanoidRig
import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.math.Mat4
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Transform
import net.reiga7953.keshin.math.Vec3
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
            morphs = listOf(MorphTarget(floatArrayOf(0f, 0f, 0f, 0f, 0.5f, 0f, 0f, 0f, 0f), null, floatArrayOf(0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f))),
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
}
