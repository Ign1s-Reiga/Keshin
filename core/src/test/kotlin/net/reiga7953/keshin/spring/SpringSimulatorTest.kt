package net.reiga7953.keshin.spring

import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.math.Mat4
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Transform
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.Avatar
import net.reiga7953.keshin.model.AvatarMeta
import net.reiga7953.keshin.model.ColliderShape
import net.reiga7953.keshin.model.Gimmick
import net.reiga7953.keshin.model.HandCollider
import net.reiga7953.keshin.model.Humanoid
import net.reiga7953.keshin.model.ImmobileType
import net.reiga7953.keshin.model.Integration
import net.reiga7953.keshin.model.LimitType
import net.reiga7953.keshin.model.MultiChild
import net.reiga7953.keshin.model.Node
import net.reiga7953.keshin.model.Permission
import net.reiga7953.keshin.model.PhysBoneVersion
import net.reiga7953.keshin.model.Spring
import net.reiga7953.keshin.model.SpringCollider
import net.reiga7953.keshin.model.SpringLimit
import net.reiga7953.keshin.model.SpringValue
import net.reiga7953.keshin.model.Springs
import net.reiga7953.keshin.skin.Skinner
import kotlin.math.acos
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpringSimulatorTest {

    private fun value(v: Float) = SpringValue(v, null)

    private fun spring(
        root: Int,
        version: PhysBoneVersion = PhysBoneVersion.V1_0,
        integration: Integration = Integration.SIMPLIFIED,
        pull: Float = 0f,
        keep: Float = 0f,
        stiffness: Float = 0f,
        gravity: Float = 0f,
        falloff: Float = 0f,
        immobile: Float = 0f,
        immobileType: ImmobileType = ImmobileType.ALL_MOTION,
        limit: SpringLimit? = null,
        radius: Float = 0f,
        colliders: IntArray = IntArray(0),
        endpoint: Vec3? = null,
        multiChild: MultiChild = MultiChild.IGNORE,
        stretch: Float = 0f,
        squish: Float = 0f,
        motion: Float = 0f,
        allowCollision: Permission = Permission.ALL,
    ) = Spring(
        name = "s$root", version = version, root = root, ignore = IntArray(0), endpoint = endpoint, multiChild = multiChild,
        integration = integration, pull = value(pull), spring = value(keep), momentum = value(keep),
        stiffness = value(stiffness), gravity = value(gravity), gravityFalloff = value(falloff), immobile = value(immobile),
        immobileType = immobileType, limit = limit, radius = value(radius), allowCollision = allowCollision, colliders = colliders,
        stretchMotion = value(motion), maxStretch = value(stretch), maxSquish = value(squish), allowGrabbing = Permission.ALL,
        allowPosing = Permission.ALL, grabMovement = value(0f), snapToHand = false, parameter = null, isAnimated = false,
        resetWhenDisabled = false,
    )

    /**
     * 0 番 Hips (0, 1, 0)、1 番 HairRoot (0, 1.5, 0)、その下に 0.1 m ずつ [step] の向きに 2 本（2 番 Hair1、3 番 Hair2）。
     * [extra] があれば 3 番の下にもう 1 本（4 番 Hair3）
     */
    private fun avatar(step: Vec3, springs: List<Spring>, colliders: List<SpringCollider> = emptyList(), extra: Boolean = false): Avatar {
        val parents = mutableListOf(-1, 0, 1, 2)
        val rests = mutableListOf(Transform(Vec3(0f, 1f, 0f)), Transform(Vec3(0f, 0.5f, 0f)), Transform(step), Transform(step))
        if (extra) { parents += 3; rests += Transform(step) }
        val nodes = parents.indices.map { i ->
            Node(listOf("Hips", "HairRoot", "Hair1", "Hair2", "Hair3")[i], parents[i], parents.indices.filter { parents[it] == i }.toIntArray(), rests[i], -1)
        }
        return Avatar(
            AvatarMeta("test", "test", "test", true, 1.6f), nodes, IntArray(nodes.size) { it },
            emptyList(), emptyList(), emptyList(), emptyList(), emptyList(),
            Humanoid(IntArray(HumanBone.entries.size) { -1 }), Gimmick.EMPTY, Springs(springs, colliders),
        )
    }

    /**
     * アニメーションの代わりに毎フレーム初期姿勢へ戻してから進める。[headwind] は抵抗を掛ける速さに進む速さを残す割合（計算そのものを確かめるので、既定は 1）。
     * [after] はフレームごとに、進めたあとの姿勢で呼ぶ
     */
    private fun run(
        a: Avatar, frames: Int, active: (Int) -> Boolean = SpringSimulator.ALL, headwind: Float = 1f, after: (Int, Skinner) -> Unit = { _, _ -> },
        where: (Int) -> Placement = { Placement.ORIGIN },
    ): Skinner {
        val skinner = Skinner(a)
        val sim = SpringSimulator(a, skinner).also { it.headwind = headwind }
        for (f in 0 until frames) {
            skinner.resetToRest()
            skinner.update()
            sim.update(where(f), 0.02f, active)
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
    fun matrixGivesBackRotationAndScale() {
        val q = Quat.axisAngle(Vec3(1f, 2f, 3f), 2.5f)
        val m = Mat4.fromTRS(Vec3(1f, 2f, 3f), q, Vec3(2f, 3f, 0.5f))
        assertTrue(Quat.approxEquals(q, m.rotation()))
        close(Vec3(2f, 3f, 0.5f), m.scale(), 1e-5f)
    }

    @Test
    fun staysAtRestWithoutForces() {
        val s = run(avatar(forward, listOf(spring(1, pull = 0.2f, keep = 0.5f))), 120)
        close(Vec3(0f, 1.5f, 0.2f), s.at(3), 1e-4f)
    }

    @Test
    fun gravityBendsAStrandAndKeepsItsLength() {
        val s = run(avatar(forward, listOf(spring(1, pull = 0.05f, keep = 0.3f, gravity = 0.5f))), 300)
        assertTrue(s.at(3).y < 1.5f - 0.1f, "${s.at(3)}")
        assertEquals(0.1f, (s.at(3) - s.at(2)).length(), 1e-4f)
        assertEquals(0.1f, (s.at(2) - s.at(1)).length(), 1e-4f)
    }

    @Test
    fun version11GravityOfOneHangsStraightDown() {
        val s = run(avatar(forward, listOf(spring(1, version = PhysBoneVersion.V1_1, pull = 0.5f, gravity = 1f))), 300)
        close(Vec3(0f, 1.4f, 0f), s.at(2), 0.01f)
        close(Vec3(0f, 1.3f, 0f), s.at(3), 0.01f)
    }

    @Test
    fun gravityFalloffKeepsTheModelledShapeUntilTilted() {
        val s = run(avatar(forward, listOf(spring(1, version = PhysBoneVersion.V1_1, pull = 0.5f, gravity = 1f, falloff = 1f))), 300)
        close(Vec3(0f, 1.5f, 0.2f), s.at(3), 1e-3f)
    }

    @Test
    fun movingAvatarLeavesTheStrandBehindUnlessImmobile() {
        val moving = { f: Int -> Placement(f * 0.05, 0.0, 0.0, Quat.IDENTITY, 1f) }
        val lagging = run(avatar(down, listOf(spring(1, pull = 0.1f, keep = 0.8f))), 30, where = moving)
        assertTrue(lagging.at(3).x < -0.01f, "${lagging.at(3)}")
        val fixed = run(avatar(down, listOf(spring(1, pull = 0.1f, keep = 0.8f, immobile = 1f))), 30, where = moving)
        close(Vec3(0f, 1.3f, 0f), fixed.at(3), 1e-3f)
        // world は移動だけを打ち消す
        val world = run(avatar(down, listOf(spring(1, pull = 0.1f, keep = 0.8f, immobile = 1f, immobileType = ImmobileType.WORLD))), 30, where = moving)
        close(Vec3(0f, 1.3f, 0f), world.at(3), 1e-3f)
    }

    @Test
    fun steadyWalkingDoesNotBlowTheStrandBack() {
        // headwind 0 は、進む動きを点ごとアバターと一緒に動かすので、同じ速さで進み続けると元の姿勢に戻る（pull の強さによらない）。
        // headwind 1（元の計算）は前から風を受けたように遅れたまま
        val moving = { f: Int -> Placement(f * 0.05, 0.0, 0.0, Quat.IDENTITY, 1f) }
        val a = avatar(down, listOf(spring(1, pull = 0.1f, keep = 0.8f)))
        close(Vec3(0f, 1.3f, 0f), run(a, 120, headwind = 0f, where = moving).at(3), 1e-3f)
        close(Vec3(0f, 1.3f, 0f), run(avatar(down, listOf(spring(1, pull = 0.5f, keep = 0.2f))), 120, headwind = 0f, where = moving).at(3), 1e-3f)
        assertTrue(run(a, 120, where = moving).at(3).x < -0.03f)
        assertEquals(SpringSimulator.HEADWIND, SpringSimulator(a, Skinner(a)).headwind)
    }

    @Test
    fun stoppingStillSwingsTheStrandForward() {
        // 速さの変わり目の慣性は残る。歩いて止まると、歩いた向き（+X）へ振れる
        val walkThenStop = { f: Int -> Placement(minOf(f, 60) * 0.05, 0.0, 0.0, Quat.IDENTITY, 1f) }
        var swing = 0f
        run(avatar(down, listOf(spring(1, pull = 0.1f, keep = 0.8f))), 100, headwind = 0f, after = { f, s -> if (f > 60) swing = maxOf(swing, s.at(3).x) }, where = walkThenStop)
        assertTrue(swing > 0.02f, "$swing")
    }

    @Test
    fun teleportPutsThePointsBack() {
        // 動いて遅れていた点も、瞬間移動したら元の姿勢に戻る
        val jump = { f: Int -> Placement(if (f < 29) f * 0.05 else 100.0, 0.0, 0.0, Quat.IDENTITY, 1f) }
        val s = run(avatar(down, listOf(spring(1, pull = 0.1f, keep = 0.8f))), 30, where = jump)
        close(Vec3(0f, 1.3f, 0f), s.at(3), 1e-4f)
    }

    @Test
    fun angleLimitStopsTheBend() {
        val limit = SpringLimit(LimitType.ANGLE, value(30f), value(0f), value(0f), Vec3.ZERO)
        val s = run(avatar(forward, listOf(spring(1, gravity = 1f, keep = 0.3f, limit = limit))), 300)
        val first = s.at(2) - s.at(1)
        assertTrue(degrees(first, Vec3(0f, 0f, 1f)) <= 30.5, "${degrees(first, Vec3(0f, 0f, 1f))}")
        assertTrue(degrees(first, Vec3(0f, 0f, 1f)) >= 25.0, "${degrees(first, Vec3(0f, 0f, 1f))}")
    }

    @Test
    fun hingeKeepsTheStrandInItsPlane() {
        // 横へ押す重力（アバターを横に倒した置き方）でも、YZ 面（骨の X に垂直な面）から出ない
        val limit = SpringLimit(LimitType.HINGE, value(90f), value(0f), value(0f), Vec3.ZERO)
        val sideways = Placement(0.0, 0.0, 0.0, Quat.axisAngle(Vec3(0f, 0f, 1f), (Math.PI / 2).toFloat()), 1f)
        val s = run(avatar(forward, listOf(spring(1, gravity = 1f, keep = 0.3f, limit = limit))), 200) { sideways }
        assertEquals(0f, (s.at(2) - s.at(1)).x, 1e-3f)
    }

    @Test
    fun collidersPushTheStrandOut() {
        val ball = SpringCollider("ball", 0, ColliderShape.SPHERE, 0.05f, 0f, Vec3(0f, 0.32f, 0.03f), Quat.IDENTITY, false, true, false)
        val s = run(avatar(down, listOf(spring(1, pull = 0.1f, keep = 0.5f, colliders = intArrayOf(0))), listOf(ball)), 200)
        assertTrue((s.at(3) - Vec3(0f, 1.32f, 0.03f)).length() >= 0.05f - 1e-3f, "${s.at(3)}")

        val floor = SpringCollider("floor", 0, ColliderShape.PLANE, 0f, 0f, Vec3(0f, 0.35f, 0f), Quat.IDENTITY, false, false, false)
        val t = run(avatar(down, listOf(spring(1, pull = 0.1f, keep = 0.5f, colliders = intArrayOf(0))), listOf(floor)), 200)
        assertTrue(t.at(3).y >= 1.35f - 1e-3f, "${t.at(3)}")
    }

    @Test
    fun collidersTheGimmickTurnsOffDoNotPush() {
        // collidersPushTheStrandOut と同じ球。無効の間は髪がまっすぐ垂れ、次の update から押し出す。global のものはほかの人にも渡さない
        val ball = SpringCollider("ball", 0, ColliderShape.SPHERE, 0.05f, 0f, Vec3(0f, 0.32f, 0.03f), Quat.IDENTITY, false, true, true)
        val a = avatar(down, listOf(spring(1, pull = 0.1f, keep = 0.5f, colliders = intArrayOf(0))), listOf(ball))
        val skinner = Skinner(a)
        val sim = SpringSimulator(a, skinner)
        var on = false
        sim.colliderEnabled = { on }
        fun frames(n: Int) = repeat(n) {
            skinner.resetToRest()
            skinner.update()
            sim.update(Placement.ORIGIN, 0.02f)
            skinner.update()
        }
        frames(200)
        close(Vec3(0f, 1.3f, 0f), skinner.at(3))
        assertTrue(sim.globalCapsules().isEmpty())
        on = true
        frames(200)
        assertTrue((skinner.at(3) - Vec3(0f, 1.32f, 0.03f)).length() >= 0.05f - 1e-3f, "${skinner.at(3)}")
        assertEquals(1, sim.globalCapsules().size)
    }

    /**
     * 0 番（(0, 0, 0)、[turn] フレーム目から x の周りに 30° 回る）の下の 1 番を根元に、下へ 0.1 m の骨を [bones] 本つなぐ（点 k はノード k + 1）。
     * [ball] があれば 0 番の下の最後のノードに付けたコライダー（位置は [ballAt]）。Unity と同じく 1 フレーム目は置き直すだけ
     */
    private fun unityRun(s: Spring, bones: Int, frames: Int, turn: Int = Int.MAX_VALUE, ball: SpringCollider? = null, ballAt: Vec3 = Vec3.ZERO): List<List<Vec3>> {
        val parents = mutableListOf(-1, 0)
        val rests = mutableListOf(Transform(Vec3.ZERO), Transform(Vec3.ZERO))
        repeat(bones) { parents += parents.size - 1; rests += Transform(Vec3(0f, -0.1f, 0f)) }
        if (ball != null) { parents += 0; rests += Transform(ballAt) }
        val nodes = parents.indices.map { i -> Node("n$i", parents[i], parents.indices.filter { parents[it] == i }.toIntArray(), rests[i], -1) }
        val a = Avatar(
            AvatarMeta("t", "t", "t", true, 1.6f), nodes, IntArray(nodes.size) { it },
            emptyList(), emptyList(), emptyList(), emptyList(), emptyList(),
            Humanoid(IntArray(HumanBone.entries.size) { -1 }), Gimmick.EMPTY, Springs(listOf(s), listOfNotNull(ball)),
        )
        val skinner = Skinner(a)
        val sim = SpringSimulator(a, skinner)
        val turned = Transform(Vec3.ZERO, Quat.axisAngle(Vec3(1f, 0f, 0f), Math.toRadians(30.0).toFloat()))
        return List(frames) { f ->
            skinner.resetToRest()
            if (f >= turn) skinner.pose[0] = turned
            skinner.update()
            sim.update(Placement.ORIGIN, SpringSimulator.STEP)
            skinner.update()
            (1..bones).map { skinner.at(it + 1) }
        }
    }

    @Test
    fun collidersPushTheWayVrchatDoes() {
        // Unity で測った値（11・12 回目）。根元 (0, 0, 0) から下へ 0.1 m の骨 1 本（1.0・pull 0.08）と、ノードに付けた球のコライダー。
        // 1 刻みに 1 回だけ押し、長さに戻す。外へ押すときは、骨の途中が当たっても当たったところを押す分だけ先を動かす。
        // 内側に閉じ込めるときは先の点だけを見て、芯からの距離を「コライダーの半径 － 骨の半径」（負なら芯の反対側）までにする（根元が中にあっても）
        class Case(val name: String, val big: Float, val r: Float, val center: Vec3, val inside: Boolean, val sphere: Boolean, val checks: Map<Int, Vec3>)
        fun p(y: Float, z: Float) = Vec3(0f, y, z)
        for (c in listOf(
            Case("reach", 0.05f, 0.01f, p(-0.1f, 0.06f), true, false, mapOf(2 to p(-0.098058f, 0.019612f), 10 to p(-0.097988f, 0.019957f))),
            Case("bigger", 0.03f, 0.04f, p(-0.1f, 0.06f), true, false, mapOf(2 to p(-0.081923f, 0.057346f), 30 to p(-0.085044f, 0.052608f))),
            Case("rootInside", 0.05f, 0.01f, p(-0.03f, 0.03f), true, false, mapOf(2 to p(-0.097799f, 0.020864f), 30 to p(-0.083914f, 0.054392f))),
            Case("rootDeepInside", 0.08f, 0.01f, p(0f, 0.03f), true, false, mapOf(2 to p(-0.098930f, 0.014586f), 20 to p(-0.077891f, 0.062713f))),
            Case("outsideTip", 0.05f, 0.01f, p(-0.1f, 0.03f), false, true, mapOf(2 to p(-0.095783f, -0.028735f), 20 to p(-0.095486f, -0.029706f))),
            Case("outsideCapsule", 0.05f, 0.01f, p(-0.07f, 0.04f), false, false, mapOf(2 to p(-0.098058f, -0.019612f), 20 to p(-0.095509f, -0.029632f))),
        )) {
            val ball = SpringCollider("ball", 3, ColliderShape.SPHERE, c.big, 0f, Vec3.ZERO, Quat.IDENTITY, c.inside, c.sphere, false)
            val s = spring(1, integration = Integration.ADVANCED, pull = 0.08f, radius = c.r, colliders = intArrayOf(0))
            val frames = unityRun(s, 1, c.checks.keys.max(), ball = ball, ballAt = c.center)
            for ((f, e) in c.checks) close(e, frames[f - 1][0], 2e-5f)
        }
    }

    @Test
    fun stiffnessKeepsTheDirectionInTheWorldAndMomentumLeavesOutThePull() {
        // Unity で測った値（15・16 回目）。根元の親を x の周りに 30° 回したあとの、1.0・Advanced・pull 0.08 の骨（下へ 0.1 m）。
        // stiffness は、動かした位置と前の刻みの向き（親が回っても回さない）の位置を 1 : stiffness で混ぜる。前の刻みからの動きは momentum × (1 － pull) だけ残す
        class Case(val name: String, val bones: Int, val stiffness: Float, val keep: Float, val checks: Map<Int, List<Vec3>>)
        fun p(y: Float, z: Float) = Vec3(0f, y, z)
        for (c in listOf(
            Case("stiffness", 1, 0.3f, 0f, mapOf(1 to listOf(p(-0.099952f, -0.003101f)), 24 to listOf(p(-0.091820f, -0.039611f)))),
            Case("momentum", 1, 0f, 0.5f, mapOf(2 to listOf(p(-0.099534f, -0.009645f)), 24 to listOf(p(-0.086899f, -0.049483f)))),
            Case("both", 1, 0.3f, 0.5f, mapOf(2 to listOf(p(-0.099746f, -0.007130f)), 24 to listOf(p(-0.088735f, -0.046110f)))),
            Case("bothTwo", 2, 0.3f, 0.5f, mapOf(6 to listOf(p(-0.097552f, -0.021992f), p(-0.197442f, -0.017299f)), 24 to listOf(p(-0.088735f, -0.046110f), p(-0.184186f, -0.075928f)))),
        )) {
            val s = spring(1, integration = Integration.ADVANCED, pull = 0.08f, keep = c.keep, stiffness = c.stiffness)
            val frames = unityRun(s, c.bones, 30 + c.checks.keys.max(), turn = 30)
            for ((f, expected) in c.checks) for ((i, e) in expected.withIndex()) close(e, frames[29 + f][i], 2e-5f)
        }
    }

    @Test
    fun endpointLetsTheLastBoneTurn() {
        // 子のない骨（Hair2）だけの揺れものは、仮の骨を足したときだけ向きが変わる
        val without = run(avatar(forward, listOf(spring(3, gravity = 1f, keep = 0.3f))), 200)
        assertTrue(Quat.approxEquals(Quat.IDENTITY, without.pose[3].r))
        val with = run(avatar(forward, listOf(spring(3, gravity = 1f, keep = 0.3f, endpoint = Vec3(0f, 0f, 0.1f)))), 200)
        close(Vec3(0f, -1f, 0f), with.pose[3].r.rotate(Vec3(0f, 0f, 1f)), 0.05f)
    }

    @Test
    fun innerSpringRidesOnTheOuterOne() {
        // 外側は HairRoot から（Hair2 の手前まで）、内側は Hair2 から。内側は pull 1 で親に対して元の向きを保つ
        val a = avatar(forward, listOf(spring(1, gravity = 1f, keep = 0.3f), spring(3, pull = 1f)), extra = true)
        val s = run(a, 200)
        assertTrue(s.at(3).y < 1.45f, "${s.at(3)}")
        assertTrue(Quat.approxEquals(Quat.IDENTITY, s.pose[3].r, 1e-3f), "${s.pose[3].r}")
    }

    @Test
    fun ignoredRootChildrenStayPut() {
        // 根元に子が 2 つ（前と左）あるとき、multiChild が ignore なら根元は回らない
        val parents = listOf(-1, 0, 1, 1)
        val rests = listOf(Transform(Vec3(0f, 1f, 0f)), Transform(Vec3(0f, 0.5f, 0f)), Transform(forward), Transform(Vec3(0.1f, 0f, 0f)))
        val nodes = parents.indices.map { i -> Node("n$i", parents[i], parents.indices.filter { parents[it] == i }.toIntArray(), rests[i], -1) }
        fun build(multi: MultiChild) = Avatar(
            AvatarMeta("t", "t", "t", true, 1.6f), nodes, IntArray(nodes.size) { it },
            emptyList(), emptyList(), emptyList(), emptyList(), emptyList(),
            Humanoid(IntArray(HumanBone.entries.size) { -1 }), Gimmick.EMPTY,
            Springs(listOf(spring(1, gravity = 1f, keep = 0.3f, endpoint = Vec3(0f, 0f, 0.1f), multiChild = multi)), emptyList()),
        )
        val ignore = run(build(MultiChild.IGNORE), 100)
        assertTrue(Quat.approxEquals(Quat.IDENTITY, ignore.pose[1].r))
        close(Vec3(0f, 1.5f, 0.1f), ignore.at(2), 1e-4f)
        val average = run(build(MultiChild.AVERAGE), 100)
        assertTrue(!Quat.approxEquals(Quat.IDENTITY, average.pose[1].r))
        assertEquals(0.1f, sqrt((average.at(2) - average.at(1)).dot(average.at(2) - average.at(1))), 1e-4f)
    }

    @Test
    fun stoppedSpringLeavesTheBonesAndRestartsFromThePose() {
        val rest = Vec3(0f, 1.5f, 0.2f)
        val a = avatar(forward, listOf(spring(1, pull = 0.05f, keep = 0.3f, gravity = 0.5f)))
        // 1 フレームをちょうど 1 刻みにして、毎フレーム同じだけ進める
        fun simulator(): Pair<Skinner, (Boolean) -> Unit> {
            val skinner = Skinner(a)
            val sim = SpringSimulator(a, skinner)
            return skinner to { on ->
                skinner.resetToRest()
                skinner.update()
                sim.update(Placement.ORIGIN, SpringSimulator.STEP) { on }
                skinner.update()
            }
        }
        val (skinner, frame) = simulator()
        repeat(200) { frame(false) }
        close(rest, skinner.at(3), 1e-5f) // 止まっている間はアニメーション（ここでは初期姿勢）のまま
        repeat(300) { frame(true) }
        assertTrue(skinner.at(3).y < 1.4f, "${skinner.at(3)}")
        frame(false)
        close(rest, skinner.at(3), 1e-5f)
        // 動き出すときは点を置き直すので、垂れていた続きからではなく、新しく動かし始めたものと同じになる
        frame(true)
        val (fresh, freshFrame) = simulator()
        freshFrame(true) // 最初のフレームは置き場所を覚えるだけで進めない
        freshFrame(true)
        close(fresh.at(3), skinner.at(3), 1e-5f)
        assertTrue((skinner.at(3) - rest).length() > 1e-3f, "1 刻みは進んでいる")
    }

    @Test
    fun onlyTheFirstActiveSpringOnARootMoves() {
        val a = avatar(forward, listOf(spring(1, pull = 0.05f, keep = 0.3f, gravity = 0.5f), spring(1, pull = 0.2f, keep = 0.5f)))
        // 両方動かせるときは最初の 1 つ（重力のあるもの）だけ
        assertTrue(run(a, 300).at(3).y < 1.4f)
        // 最初のものを止めると 2 つ目が動く（重力が無いので元の姿勢のまま）
        close(Vec3(0f, 1.5f, 0.2f), run(a, 300, active = { it == 1 }).at(3), 1e-4f)
    }

    @Test
    fun stiffnessCalmsTheSwing() {
        // 歩いて止まったあと、stiffness があるほうが早く落ち着く
        val walkThenStop = { f: Int -> Placement(0.0, 0.0, minOf(f, 30) * 0.07, Quat.IDENTITY, 1f) }
        fun swing(stiffness: Float): Float {
            val a = avatar(down, listOf(spring(1, integration = Integration.ADVANCED, pull = 0.05f, keep = 0.9f, stiffness = stiffness)))
            return (run(a, 90, where = walkThenStop).at(3) - Vec3(0f, 1.3f, 0f)).length()
        }
        val loose = swing(0f)
        val stiff = swing(0.3f)
        assertTrue(stiff < loose * 0.5f, "stiffness 0.3: $stiff、なし: $loose")
    }

    @Test
    fun bonesWithoutLengthDoNotSpin() {
        // 長さの無い骨（Hair2 が Hair1 と同じ位置）は回さない
        val parents = listOf(-1, 0, 1, 2)
        val rests = listOf(Transform(Vec3(0f, 1f, 0f)), Transform(Vec3(0f, 0.5f, 0f)), Transform(down), Transform(Vec3.ZERO))
        val nodes = parents.indices.map { i -> Node("n$i", parents[i], parents.indices.filter { parents[it] == i }.toIntArray(), rests[i], -1) }
        val a = Avatar(
            AvatarMeta("t", "t", "t", true, 1.6f), nodes, IntArray(nodes.size) { it },
            emptyList(), emptyList(), emptyList(), emptyList(), emptyList(),
            Humanoid(IntArray(HumanBone.entries.size) { -1 }), Gimmick.EMPTY,
            Springs(listOf(spring(1, pull = 0.1f, keep = 0.8f)), emptyList()),
        )
        val s = run(a, 120) { f -> Placement(f * 0.05, 0.0, 0.0, Quat.IDENTITY, 1f) }
        assertTrue(Quat.approxEquals(Quat.IDENTITY, s.pose[2].r), "${s.pose[2].r}")
    }

    @Test
    fun rootInsideAColliderDoesNotThrowTheStrand() {
        // 根元が球の中にあっても、骨の先は球の外へ出るだけで、暴れない
        val ball = SpringCollider("ball", 1, ColliderShape.SPHERE, 0.06f, 0f, Vec3.ZERO, Quat.IDENTITY, false, false, false)
        val s = run(avatar(down, listOf(spring(1, pull = 0.2f, keep = 0.5f, radius = 0.01f, colliders = intArrayOf(0))), listOf(ball)), 200)
        close(Vec3(0f, 1.3f, 0f), s.at(3), 1e-3f)
    }

    @Test
    fun insideBoundsDoesNothingOnAPlane() {
        // 平面の insideBounds は効かない。下向きの平面（y = 1.45）の下にぶら下がる骨は、裏返して上へ追い出されずにそのまま
        val ceiling = SpringCollider("ceiling", 0, ColliderShape.PLANE, 0f, 0f, Vec3(0f, 0.45f, 0f), Quat(1f, 0f, 0f, 0f), true, false, false)
        val s = run(avatar(down, listOf(spring(1, pull = 0.2f, keep = 0.5f, colliders = intArrayOf(0))), listOf(ceiling)), 120)
        close(Vec3(0f, 1.3f, 0f), s.at(3), 1e-3f)
    }

    /**
     * 下へ 2 本垂れる髪（1 番 HairRoot (0, 1.5, 0)、2 番 Hair1、3 番 Hair2）と、毎フレーム [ballY] の高さに置く半径 0.05 の球（4 番 Ball）。
     * 1 フレームをちょうど 1 刻みにして、Hair2 の骨（Hair1 から Hair2 まで）の長さを並べて返す
     */
    private fun squishRun(s: Spring, ballY: (Int) -> Float, frames: Int): List<Float> {
        val parents = listOf(-1, 0, 1, 2, -1)
        val rests = listOf(Transform(Vec3(0f, 1f, 0f)), Transform(Vec3(0f, 0.5f, 0f)), Transform(down), Transform(down), Transform(Vec3(0f, -5f, 0f)))
        val nodes = parents.indices.map { i -> Node(listOf("Hips", "HairRoot", "Hair1", "Hair2", "Ball")[i], parents[i], parents.indices.filter { parents[it] == i }.toIntArray(), rests[i], -1) }
        val ball = SpringCollider("ball", 4, ColliderShape.SPHERE, 0.05f, 0f, Vec3.ZERO, Quat.IDENTITY, false, false, false)
        val a = Avatar(
            AvatarMeta("t", "t", "t", true, 1.6f), nodes, IntArray(nodes.size) { it },
            emptyList(), emptyList(), emptyList(), emptyList(), emptyList(),
            Humanoid(IntArray(HumanBone.entries.size) { -1 }), Gimmick.EMPTY, Springs(listOf(s), listOf(ball)),
        )
        val skinner = Skinner(a)
        val sim = SpringSimulator(a, skinner)
        val lengths = ArrayList<Float>()
        for (f in 0 until frames) {
            skinner.resetToRest()
            skinner.pose[4] = Transform(Vec3(0f, ballY(f), 0f))
            skinner.update()
            sim.update(Placement.ORIGIN, SpringSimulator.STEP)
            skinner.update()
            lengths += (skinner.at(3) - skinner.at(2)).length()
        }
        return lengths
    }

    @Test
    fun aColliderPushingAlongTheBoneSquishesIt() {
        // Unity で測った値: 球の中心が Hair1 の 0.15 m 下なら長さ 0.08（球の半径 0.05 + 骨の半径 0.02 だけ上へ押す）、0.12 m 下なら最小の 0.05
        val s = spring(1, version = PhysBoneVersion.V1_1, pull = 0.2f, keep = 0.2f, radius = 0.02f, colliders = intArrayOf(0), stretch = 1f, squish = 0.5f)
        val ball = { f: Int -> if (f < 60) 1.25f else if (f < 120) 1.28f else -5f }
        val lengths = squishRun(s, ball, 300)
        assertEquals(0.08f, lengths[59], 1e-4f)
        assertEquals(0.05f, lengths[119], 1e-4f)
        // 球が離れると元の長さへ戻り、stretchMotion 0 なので行き過ぎない
        assertTrue(lengths.drop(120).all { it <= 0.1f + 1e-5f }, "${lengths.drop(120).max()}")
        assertEquals(0.1f, lengths.last(), 1e-4f)
        // 縮まない揺れものは押されても長さを変えない
        val stiff = squishRun(spring(1, version = PhysBoneVersion.V1_1, pull = 0.2f, keep = 0.2f, radius = 0.02f, colliders = intArrayOf(0)), ball, 120)
        assertTrue(stiff.all { kotlin.math.abs(it - 0.1f) < 1e-4f }, "$stiff")
    }

    @Test
    fun version10LengthsGoBackByHalfThePullEachStep() {
        // Unity で測った値: 1.0 は刻みごとに元の長さとの差が (1 − pull ÷ 2) 倍になる（spring にはよらない）
        val s = spring(1, pull = 0.5f, keep = 0.8f, radius = 0.02f, colliders = intArrayOf(0), stretch = 1f, squish = 0.5f)
        val lengths = squishRun(s, { f -> if (f < 60) 1.28f else -5f }, 64)
        assertEquals(0.05f, lengths[59], 1e-4f)
        assertEquals(0.1f - 0.05f * 0.75f, lengths[60], 1e-4f)
        assertEquals(0.1f - 0.05f * 0.75f * 0.75f, lengths[61], 1e-4f)
        assertEquals(0.1f - 0.05f * 0.75f * 0.75f * 0.75f, lengths[62], 1e-4f)
    }

    /**
     * [squishRun] と同じ髪と 4 番 Ball に、手のコライダー（Ball に付けた半径 0.05 の球）を付ける。
     * [others] はほかのプレイヤーのコライダーとして、フレームごとに渡す
     */
    private fun handRun(
        s: Spring, hands: List<HandCollider>, ballY: (Int) -> Float, others: (Int) -> List<SpringCapsule>, frames: Int, setup: (SpringSimulator) -> Unit = {},
    ): Pair<List<Float>, SpringSimulator> {
        val parents = listOf(-1, 0, 1, 2, -1)
        val rests = listOf(Transform(Vec3(0f, 1f, 0f)), Transform(Vec3(0f, 0.5f, 0f)), Transform(down), Transform(down), Transform(Vec3(0f, -5f, 0f)))
        val nodes = parents.indices.map { i -> Node(listOf("Hips", "HairRoot", "Hair1", "Hair2", "Ball")[i], parents[i], parents.indices.filter { parents[it] == i }.toIntArray(), rests[i], -1) }
        val a = Avatar(
            AvatarMeta("t", "t", "t", true, 1.6f), nodes, IntArray(nodes.size) { it },
            emptyList(), emptyList(), emptyList(), emptyList(), emptyList(),
            Humanoid(IntArray(HumanBone.entries.size) { -1 }), Gimmick.EMPTY, Springs(listOf(s), emptyList(), hands),
        )
        val skinner = Skinner(a)
        val sim = SpringSimulator(a, skinner)
        setup(sim)
        val lengths = ArrayList<Float>()
        for (f in 0 until frames) {
            skinner.resetToRest()
            skinner.pose[4] = Transform(Vec3(0f, ballY(f), 0f))
            skinner.update()
            sim.others = others(f)
            sim.update(Placement.ORIGIN, SpringSimulator.STEP)
            skinner.update()
            lengths += (skinner.at(3) - skinner.at(2)).length()
        }
        return lengths to sim
    }

    @Test
    fun handsPushSpringsThatAllowThem() {
        // 手のコライダーも、揺れもののコライダーと同じ押し出し方（球の中心が Hair1 の 0.15 m 下なら長さ 0.08）
        val hand = listOf(HandCollider("handL", 4, 0.05f, 0.1f, Vec3.ZERO, Quat.IDENTITY))
        val ball = { _: Int -> 1.25f }
        fun own(p: Permission) = handRun(spring(1, version = PhysBoneVersion.V1_1, pull = 0.2f, keep = 0.2f, radius = 0.02f, stretch = 1f, squish = 0.5f, allowCollision = p), hand, ball, { emptyList() }, 60).first.last()
        assertEquals(0.08f, own(Permission.ALL), 1e-4f)
        assertEquals(0.08f, own(Permission.SELF), 1e-4f)
        assertEquals(0.1f, own(Permission.OTHERS), 1e-4f)
        assertEquals(0.1f, own(Permission.NONE), 1e-4f)
        // ほかのプレイヤーの手（モデル空間のカプセル）
        val other = { _: Int -> listOf(SpringCapsule(Vec3(0f, 1.25f, 0f), Vec3(0f, 1.25f, 0f), 0.05f)) }
        fun theirs(p: Permission) = handRun(spring(1, version = PhysBoneVersion.V1_1, pull = 0.2f, keep = 0.2f, radius = 0.02f, stretch = 1f, squish = 0.5f, allowCollision = p), emptyList(), { -5f }, other, 60).first.last()
        assertEquals(0.08f, theirs(Permission.ALL), 1e-4f)
        assertEquals(0.08f, theirs(Permission.OTHERS), 1e-4f)
        assertEquals(0.1f, theirs(Permission.SELF), 1e-4f)
        assertEquals(0.1f, theirs(Permission.NONE), 1e-4f)
    }

    @Test
    fun allowCollisionFromTheGimmickWinsOverTheFile() {
        // handsPushSpringsThatAllowThem と同じ手。springs.json では ALL でも、ギミックが NONE にした間は当たらず、ALL に戻すと次の update から当たる
        val hand = listOf(HandCollider("handL", 4, 0.05f, 0.1f, Vec3.ZERO, Quat.IDENTITY))
        var p = Permission.NONE
        val s = spring(1, version = PhysBoneVersion.V1_1, pull = 0.2f, keep = 0.2f, radius = 0.02f, stretch = 1f, squish = 0.5f, allowCollision = Permission.ALL)
        val lengths = handRun(s, hand, { f -> if (f == 60) { p = Permission.ALL }; 1.25f }, { emptyList() }, 120) { sim -> sim.allowCollision = { p } }.first
        assertEquals(0.1f, lengths[59], 1e-4f)
        assertEquals(0.08f, lengths.last(), 1e-4f)
    }

    @Test
    fun handAndFingerCapsulesAreBuiltLikeVrchat() {
        // 手: Ball（y 1.25）から (0, 0.02, 0) の位置に、Z の周りに 90° 回したカプセル（長さ 0.3、半径 0.05 なので芯は ±0.1）。
        // 指: Hair2 の親（Hair1、y 1.4）から、Hair2 の局所の位置の向き（下）に 0.15 − 0.1 = 0.05 進んだ位置（y 1.25）まで
        val hands = listOf(
            HandCollider("handL", 4, 0.05f, 0.3f, Vec3(0f, 0.02f, 0f), Quat(0f, 0f, 0.70710677f, 0.70710677f)),
            HandCollider("fingerIndexL", 3, 0.01f, 0.15f, Vec3.ZERO, Quat.IDENTITY),
        )
        val (_, sim) = handRun(spring(1, allowCollision = Permission.NONE), hands, { 1.25f }, { emptyList() }, 2)
        val (hand, finger) = sim.globalCapsules()
        close(Vec3(0.1f, 1.27f, 0f), hand.a, 1e-5f)
        close(Vec3(-0.1f, 1.27f, 0f), hand.b, 1e-5f)
        assertEquals(0.05f, hand.radius, 1e-6f)
        close(Vec3(0f, 1.4f, 0f), finger.a, 1e-5f)
        close(Vec3(0f, 1.25f, 0f), finger.b, 1e-5f)
        assertEquals(0.01f, finger.radius, 1e-6f)
        // 指の長さが骨より短ければ、先は骨の位置（Hair2、y 1.3）
        val short = handRun(spring(1, allowCollision = Permission.NONE), listOf(HandCollider("fingerIndexL", 3, 0.01f, 0.05f, Vec3.ZERO, Quat.IDENTITY)), { 1.25f }, { emptyList() }, 2).second
        close(Vec3(0f, 1.3f, 0f), short.globalCapsules().single().b, 1e-5f)
    }
}
