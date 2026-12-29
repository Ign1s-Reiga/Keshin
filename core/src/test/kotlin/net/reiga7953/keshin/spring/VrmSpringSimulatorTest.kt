package net.reiga7953.keshin.spring

import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Transform
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.Avatar
import net.reiga7953.keshin.model.AvatarMeta
import net.reiga7953.keshin.model.Gimmick
import net.reiga7953.keshin.model.Humanoid
import net.reiga7953.keshin.model.Node
import net.reiga7953.keshin.model.Springs
import net.reiga7953.keshin.model.VrmCollider
import net.reiga7953.keshin.model.VrmColliderShape
import net.reiga7953.keshin.model.VrmJoint
import net.reiga7953.keshin.model.VrmSpring
import net.reiga7953.keshin.skin.Skinner
import kotlin.math.PI
import kotlin.math.acos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VrmSpringSimulatorTest {

    private fun joint(node: Int, stiffness: Float = 1f, gravityPower: Float = 0f, drag: Float = 0.5f, hit: Float = 0f, tail: Vec3? = null, gravityDir: Vec3 = Vec3(0f, -1f, 0f)) =
        VrmJoint(node, hit, stiffness, gravityPower, gravityDir, drag, tail)

    /** 1 番 HairRoot から 2 番 Hair1、3 番 Hair2 への鎖（3 番は先だけ）。値はどの関節も同じ */
    private fun strand(stiffness: Float = 1f, gravityPower: Float = 0f, drag: Float = 0.5f, hit: Float = 0f, center: Int = -1, colliders: IntArray = IntArray(0)) =
        VrmSpring("hair", center, listOf(1, 2, 3).map { joint(it, stiffness, gravityPower, drag, hit) }, colliders)

    /** 0 番 Hips (0, 1, 0)、1 番 HairRoot (0, 1.5, 0)、その下に 0.1 m ずつ [step] の向きに 2 本（2 番 Hair1、3 番 Hair2） */
    private fun avatar(step: Vec3, springs: List<VrmSpring>, colliders: List<VrmCollider> = emptyList()): Avatar {
        val parents = listOf(-1, 0, 1, 2)
        val rests = listOf(Transform(Vec3(0f, 1f, 0f)), Transform(Vec3(0f, 0.5f, 0f)), Transform(step), Transform(step))
        val nodes = parents.indices.map { i ->
            Node(listOf("Hips", "HairRoot", "Hair1", "Hair2")[i], parents[i], parents.indices.filter { parents[it] == i }.toIntArray(), rests[i], -1)
        }
        return Avatar(
            AvatarMeta("test", "test", "test", true, 1.6f), nodes, IntArray(nodes.size) { it },
            emptyList(), emptyList(), emptyList(), emptyList(), emptyList(),
            Humanoid(IntArray(HumanBone.entries.size) { -1 }), Gimmick.EMPTY, Springs(emptyList(), emptyList(), vrmSprings = springs, vrmColliders = colliders),
        )
    }

    /** アニメーションの代わりに毎フレーム初期姿勢へ戻してから、1/60 秒ずつ進める。[headwind] は dragForce を掛ける速さに進む速さを残す割合（VRM の決まりを確かめるので、既定は 1） */
    private fun run(a: Avatar, frames: Int, where: (Int) -> Placement = { Placement.ORIGIN }, headwind: Float = 1f, after: (Int, Skinner) -> Unit = { _, _ -> }): Skinner {
        val skinner = Skinner(a)
        val sim = VrmSpringSimulator(a, skinner).also { it.headwind = headwind }
        for (f in 0 until frames) {
            skinner.resetToRest()
            skinner.update()
            sim.update(where(f), 1f / 60f)
            skinner.update()
            after(f, skinner)
        }
        return skinner
    }

    private fun Skinner.at(node: Int) = globals[node].translation()

    private fun close(expected: Vec3, actual: Vec3, eps: Float = 1e-3f) =
        assertTrue((expected - actual).length() < eps, "$expected != $actual")

    private fun degrees(a: Vec3, b: Vec3) = Math.toDegrees(acos((a.normalized().dot(b.normalized())).coerceIn(-1f, 1f)).toDouble())

    private val forward = Vec3(0f, 0f, 0.1f)
    private val down = Vec3(0f, -0.1f, 0f)

    @Test
    fun movesOnlyTheJointsWithABone() {
        val a = avatar(forward, listOf(strand()))
        val sim = VrmSpringSimulator(a, Skinner(a))
        assertTrue(sim.moves(1))
        assertTrue(sim.moves(2))
        assertFalse(sim.moves(3), "最後の関節に tail が無ければ、骨の先だけ")
        assertEquals(1, sim.count)
    }

    @Test
    fun staysAtRestWithoutGravity() {
        val s = run(avatar(forward, listOf(strand())), 120)
        close(Vec3(0f, 1.5f, 0.1f), s.at(2), 1e-4f)
        close(Vec3(0f, 1.5f, 0.2f), s.at(3), 1e-4f)
    }

    /** 止まったとき、点に掛かる力（stiffness × 元の向き + gravityPower × 重力の向き）は骨と同じ向き。2 本目の元の向きは、1 本目を回したあとの向き */
    @Test
    fun stiffnessAndGravitySettleWhereTheForcesLineUp() {
        val s = run(avatar(forward, listOf(strand(stiffness = 1f, gravityPower = 0.5f))), 600)
        val d1 = (s.at(2) - s.at(1)).normalized()
        val d2 = (s.at(3) - s.at(2)).normalized()
        val g = Vec3(0f, -0.5f, 0f)
        assertTrue(degrees(Vec3(0f, 0f, 1f) + g, d1) < 0.2, "$d1")
        assertTrue(degrees(d1 + g, d2) < 0.2, "$d2")
        assertEquals(0.1f, (s.at(2) - s.at(1)).length(), 1e-4f)
        assertEquals(0.1f, (s.at(3) - s.at(2)).length(), 1e-4f)
    }

    @Test
    fun gravityWithoutStiffnessHangsStraightDown() {
        val s = run(avatar(forward, listOf(strand(stiffness = 0f, gravityPower = 1f))), 600)
        close(Vec3(0f, 1.4f, 0f), s.at(2), 0.005f)
        close(Vec3(0f, 1.3f, 0f), s.at(3), 0.005f)
    }

    @Test
    fun gravityPointsDownInTheWorld() {
        // 世界で Z の周りに 90° 回したアバター。世界の下はモデル空間の −X
        val turned = Placement(0.0, 0.0, 0.0, Quat.axisAngle(Vec3(0f, 0f, 1f), (PI / 2).toFloat()), 1f)
        val s = run(avatar(forward, listOf(strand(stiffness = 0f, gravityPower = 1f))), 600, where = { turned })
        close(Vec3(-0.2f, 1.5f, 0f), s.at(3), 0.01f)
    }

    @Test
    fun aVirtualTailMakesTheLastJointSwing() {
        val spring = VrmSpring("hair", -1, listOf(joint(1, 0f, 1f), joint(2, 0f, 1f), joint(3, 0f, 1f, tail = Vec3(0f, 0f, 0.07f))), IntArray(0))
        val a = avatar(forward, listOf(spring))
        val s = run(a, 600)
        assertTrue(VrmSpringSimulator(a, Skinner(a)).moves(3))
        close(Vec3(0f, 1.3f, 0f), s.at(3), 0.005f)
        // 3 番の骨も下を向く（仮の先は局所の +Z）
        close(Vec3(0f, -1f, 0f), s.globals[3].rotation().rotate(Vec3(0f, 0f, 1f)), 0.01f)
    }

    @Test
    fun movingAvatarLeavesTheStrandBehindUnlessItHasACenter() {
        val moving = { f: Int -> Placement(f * 0.02, 0.0, 0.0, Quat.IDENTITY, 1f) }
        val lagging = run(avatar(down, listOf(strand(stiffness = 0.5f, drag = 0.2f))), 30, where = moving)
        assertTrue(lagging.at(3).x < -0.01f, "${lagging.at(3)}")
        // center が Hips なら、Hips と一緒に動いた分は慣性にならない
        val carried = run(avatar(down, listOf(strand(stiffness = 0.5f, drag = 0.2f, center = 0))), 30, where = moving)
        close(Vec3(0f, 1.3f, 0f), carried.at(3), 1e-4f)
    }

    @Test
    fun steadyWalkingDoesNotBlowTheStrandBack() {
        // headwind 0 は、進む動きを点ごとアバターと一緒に動かすので、同じ速さで進み続けると元の姿勢に戻る。headwind 1（VRM の決まり）は遅れたまま
        val moving = { f: Int -> Placement(f * 0.05, 0.0, 0.0, Quat.IDENTITY, 1f) }
        val a = avatar(down, listOf(strand(stiffness = 0.5f, drag = 0.2f)))
        close(Vec3(0f, 1.3f, 0f), run(a, 120, where = moving, headwind = 0f).at(3), 1e-3f)
        assertTrue(run(a, 120, where = moving).at(3).x < -0.01f)
        assertEquals(SpringSimulator.HEADWIND, VrmSpringSimulator(a, Skinner(a)).headwind)
        // center のある鎖は、もともと進む動きを受けない
        close(Vec3(0f, 1.3f, 0f), run(avatar(down, listOf(strand(stiffness = 0.5f, drag = 0.2f, center = 0))), 120, where = moving, headwind = 0f).at(3), 1e-4f)
    }

    @Test
    fun stoppingStillSwingsTheStrandForward() {
        // 速さの変わり目の慣性は残る。歩いて止まると、歩いた向き（+X）へ振れる
        val walkThenStop = { f: Int -> Placement(minOf(f, 60) * 0.05, 0.0, 0.0, Quat.IDENTITY, 1f) }
        var swing = 0f
        run(avatar(down, listOf(strand(stiffness = 0.5f, drag = 0.2f))), 100, where = walkThenStop, headwind = 0f) { f, s -> if (f > 60) swing = maxOf(swing, s.at(3).x) }
        assertTrue(swing > 0.02f, "$swing")
    }

    @Test
    fun teleportPutsTheStrandBackAtRest() {
        val jump = { f: Int -> if (f < 20) Placement(f * 0.05, 0.0, 0.0, Quat.IDENTITY, 1f) else Placement(100.0, 0.0, 0.0, Quat.IDENTITY, 1f) }
        var swung = 0f
        val s = run(avatar(down, listOf(strand(stiffness = 0.5f, drag = 0.2f))), 21, where = jump) { f, sk -> if (f == 19) swung = sk.at(3).x }
        assertTrue(swung < -0.01f, "$swung")
        close(Vec3(0f, 1.3f, 0f), s.at(3), 1e-4f)
    }

    @Test
    fun sphereColliderPushesTheTipOutAndKeepsTheLength() {
        // Hips に付けた球（中心 (0, 1.33, −0.03)、半径 0.05）。先の厚み 0.01 を足して 0.06 まで押し出す。
        // 押し出したあと骨の長さに戻すので、刻みごとに stiffness で押し込まれた分が少し残る
        val sphere = VrmCollider(0, VrmColliderShape.SPHERE, Vec3(0f, 0.33f, -0.03f), Vec3.ZERO, 0.05f)
        val s = run(avatar(down, listOf(strand(hit = 0.01f, colliders = intArrayOf(0))), listOf(sphere)), 300)
        val center = Vec3(0f, 1.33f, -0.03f)
        assertEquals(0.06f, (s.at(3) - center).length(), 2e-3f, "${s.at(3)}")
        assertTrue(s.at(3).z > 0.01f, "${s.at(3)}")
        assertEquals(0.1f, (s.at(3) - s.at(2)).length(), 1e-4f)
        // 当たっていない 1 本目は下を向いたまま
        close(Vec3(0f, 1.4f, 0f), s.at(2), 1e-3f)
    }

    @Test
    fun capsuleColliderPushesFromTheNearestPointOfItsAxis() {
        // X の向きの線分（(−0.1, 1.33, −0.03) から (0.1, 1.33, −0.03)）に半径 0.05
        val capsule = VrmCollider(0, VrmColliderShape.CAPSULE, Vec3(-0.1f, 0.33f, -0.03f), Vec3(0.1f, 0.33f, -0.03f), 0.05f)
        val s = run(avatar(down, listOf(strand(hit = 0.01f, colliders = intArrayOf(0))), listOf(capsule)), 300)
        val tip = s.at(3)
        val nearest = Vec3(tip.x.coerceIn(-0.1f, 0.1f), 1.33f, -0.03f)
        assertEquals(0.06f, (tip - nearest).length(), 2e-3f, "$tip")
        assertTrue(tip.z > 0.01f, "$tip")
        assertEquals(0f, tip.x, 1e-4f)
        assertEquals(0.1f, (tip - s.at(2)).length(), 1e-4f)
    }

    @Test
    fun aChainUnderAnotherChainFollowsIt() {
        // 1 番と 2 番の鎖の下に、2 番から 3 番への鎖。先に上の鎖を計算するので、下の鎖の根元は上の鎖の結果に付いて動く
        val upper = VrmSpring("upper", -1, listOf(joint(1, 0f, 1f), joint(2)), IntArray(0))
        val lower = VrmSpring("lower", -1, listOf(joint(2, 0f, 1f), joint(3)), IntArray(0))
        val s = run(avatar(forward, listOf(lower, upper)), 600)
        close(Vec3(0f, 1.4f, 0f), s.at(2), 0.005f)
        close(Vec3(0f, 1.3f, 0f), s.at(3), 0.005f)
    }
}
