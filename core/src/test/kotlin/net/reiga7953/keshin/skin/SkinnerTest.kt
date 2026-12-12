package net.reiga7953.keshin.skin

import net.reiga7953.keshin.TestAvatars
import net.reiga7953.keshin.anim.HumanoidRig
import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.math.Mat4
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Transform
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.Primitive
import kotlin.math.PI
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
}
