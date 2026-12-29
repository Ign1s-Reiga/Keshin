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
import net.reiga7953.keshin.model.Humanoid
import net.reiga7953.keshin.model.ImmobileType
import net.reiga7953.keshin.model.Integration
import net.reiga7953.keshin.model.Mesh
import net.reiga7953.keshin.model.MultiChild
import net.reiga7953.keshin.model.Node
import net.reiga7953.keshin.model.Permission
import net.reiga7953.keshin.model.PhysBoneVersion
import net.reiga7953.keshin.model.Primitive
import net.reiga7953.keshin.model.Skin
import net.reiga7953.keshin.model.Spring
import net.reiga7953.keshin.model.SpringCollider
import net.reiga7953.keshin.model.SpringValue
import net.reiga7953.keshin.model.Springs
import net.reiga7953.keshin.skin.Skinner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 掴む・ポーズ・パラメーター。期待値は VRChat を Unity で動かして測ったもの（設計書「揺れものの掴む・伸び縮み・ポーズ」） */
class SpringGrabTest {

    private fun value(v: Float, curve: FloatArray? = null) = SpringValue(v, curve)

    private fun spring(
        root: Int,
        version: PhysBoneVersion = PhysBoneVersion.V1_1,
        pull: Float = 0f,
        keep: Float = 0f,
        gravity: Float = 0f,
        radius: Float = 0.02f,
        radiusCurve: FloatArray? = null,
        stretch: Float = 0f,
        squish: Float = 0f,
        motion: Float = 0f,
        grabMovement: Float = 1f,
        snap: Boolean = false,
        colliders: IntArray = IntArray(0),
        integration: Integration = Integration.SIMPLIFIED,
        stiffness: Float = 0f,
        falloff: Float = 0f,
    ) = Spring(
        name = "s$root", version = version, root = root, ignore = IntArray(0), endpoint = null, multiChild = MultiChild.IGNORE,
        integration = integration, pull = value(pull), spring = value(keep), momentum = value(keep),
        stiffness = value(stiffness), gravity = value(gravity), gravityFalloff = value(falloff), immobile = value(0f),
        immobileType = ImmobileType.ALL_MOTION, limit = null, radius = value(radius, radiusCurve), allowCollision = Permission.ALL, colliders = colliders,
        stretchMotion = value(motion), maxStretch = value(stretch), maxSquish = value(squish), allowGrabbing = Permission.ALL,
        allowPosing = Permission.ALL, grabMovement = value(grabMovement), snapToHand = snap, parameter = null, isAnimated = false,
        resetWhenDisabled = false,
    )

    /**
     * 0 番 Hips (0, 1, 0)。鎖ごとに、根元（[roots] の位置）から下へ [lengths] の骨をつなぐ。
     * 鎖 c の根元のノードは [rootNode]（c）で、点 k はその k 番下のノード。
     * メッシュは、[skinned] のノードごとに頂点の重みをそのノードだけに置いた 1 つ（メッシュを持つノードは最後に足す）と、
     * [attached] のノードごとにそのノードに付けたスキンの無い 1 つ（番号はこの順）
     */
    private class Chains(val roots: List<Vec3>, val lengths: FloatArray) {
        fun rootNode(c: Int) = 1 + c * (lengths.size + 1)

        fun avatar(springs: List<Spring>, skinned: List<Int> = emptyList(), attached: List<Int> = emptyList()): Avatar {
            val parents = mutableListOf(-1)
            val rests = mutableListOf(Transform(Vec3(0f, 1f, 0f)))
            for (r in roots) {
                parents += 0
                rests += Transform(r - Vec3(0f, 1f, 0f))
                for (l in lengths) {
                    parents += parents.size - 1
                    rests += Transform(Vec3(0f, -l, 0f))
                }
            }
            val bones = parents.size
            repeat(skinned.size) {
                parents += 0
                rests += Transform(Vec3.ZERO)
            }
            val holders = HashMap<Int, Int>()
            skinned.indices.forEach { holders[bones + it] = it }
            attached.forEachIndexed { i, n -> holders[n] = skinned.size + i }
            val nodes = parents.indices.map { i -> Node("n$i", parents[i], parents.indices.filter { parents[it] == i }.toIntArray(), rests[i], holders[i] ?: -1) }
            val skins = if (skinned.isEmpty()) emptyList() else listOf(Skin(IntArray(bones) { it }, List(bones) { Mat4.identity() }))
            fun triangle(joint: Int?) = Primitive(
                -1, FloatArray(9), FloatArray(9), FloatArray(6), null, null,
                joint?.let { j -> IntArray(12) { j } }, joint?.let { FloatArray(12) { if (it % 4 == 0) 1f else 0f } }, intArrayOf(0, 1, 2), emptyList(),
            )
            val meshes = skinned.mapIndexed { i, n -> Mesh(bones + i, 0, listOf(triangle(n)), emptyList(), FloatArray(0), i, 0) } +
                attached.mapIndexed { i, n -> Mesh(n, -1, listOf(triangle(null)), emptyList(), FloatArray(0), skinned.size + i, 0) }
            return Avatar(
                AvatarMeta("t", "t", "t", true, 1.6f), nodes, IntArray(nodes.size) { it },
                skins, meshes, emptyList(), emptyList(), emptyList(),
                Humanoid(IntArray(HumanBone.entries.size) { -1 }), Gimmick.EMPTY, Springs(springs, emptyList()),
            )
        }
    }

    private class Run(a: Avatar, drivesGimmick: (Int) -> Boolean = { false }) {
        val skinner = Skinner(a)

        /** VRChat で測った決まりを確かめるので、抵抗は世界に対する速さに掛ける（元の計算） */
        val sim = SpringSimulator(a, skinner, drivesGimmick).also { it.headwind = 1f }

        /** 1 フレーム = 1 刻み */
        fun frame(where: Placement = Placement.ORIGIN) {
            skinner.resetToRest()
            skinner.update()
            sim.update(where, SpringSimulator.STEP)
            skinner.update()
        }

        fun at(node: Int): Vec3 = skinner.globals[node].translation()
    }

    private fun close(expected: Vec3, actual: Vec3, eps: Float = 2e-5f) =
        assertTrue((expected - actual).length() < eps, "期待 $expected、実際 $actual")

    private val root = Vec3(0f, 1.5f, 0f)

    /** 根元のノード（0 番、(0, 0, 0)）から、[bones] の局所の位置で 1 本ずつつないだ鎖（点 k はノード k） */
    private fun line(bones: List<Vec3>, s: Spring): Avatar {
        val parents = (0..bones.size).map { it - 1 }
        val rests = listOf(Transform(Vec3.ZERO)) + bones.map { Transform(it) }
        val nodes = parents.indices.map { i -> Node("n$i", parents[i], parents.indices.filter { parents[it] == i }.toIntArray(), rests[i], -1) }
        return Avatar(
            AvatarMeta("t", "t", "t", true, 1.6f), nodes, IntArray(nodes.size) { it },
            emptyList(), emptyList(), emptyList(), emptyList(), emptyList(),
            Humanoid(IntArray(HumanBone.entries.size) { -1 }), Gimmick.EMPTY, Springs(listOf(s), emptyList()),
        )
    }

    @Test
    fun grabMovementBelowOneMovesTheChainTheWayVrchatDoes() {
        // Unity で測った値（11・12・13 回目）。1.0・Advanced・pull 0.08 の鎖の先を掴み、目標を [move] だけ動かして置いたままにする。
        // Unity では掴んだ次のフレームから骨が動くので、Unity の n フレーム目を Keshin の n − 1 フレーム目と比べる。点は根元から（Unity の x を反転）
        val straight = { n: Int -> List(n) { Vec3(0f, -0.1f, 0f) } }
        val bent = listOf(Vec3(0.003313f, 0.034221f, 0.037862f), Vec3(0.002982f, -0.038007f, 0.034091f))
        class Case(
            val name: String, val bones: List<Vec3>, val move: Vec3, val checks: Map<Int, List<Vec3>>, val movement: Float = 0.01f, val stretch: Float = 0f,
            val gravity: Float = 0f, val falloff: Float = 0f, val stiffness: Float = 0f, val eps: Float = 2e-5f,
        )
        fun p(y: Float, z: Float) = Vec3(0f, y, z)
        val far = mapOf(2 to listOf(p(-0.099852f, 0.005433f), p(-0.199753f, 0.000979f)), 40 to listOf(p(-0.081030f, 0.058602f), p(-0.168452f, 0.107155f)))
        for (c in listOf(
            Case("near", straight(2), Vec3(0f, 0f, 0.05f), mapOf(2 to listOf(p(-0.099999f, 0.000425f), p(-0.199956f, 0.003370f)), 40 to listOf(p(-0.099432f, 0.010640f), p(-0.194419f, 0.041906f)))),
            Case("far", straight(2), Vec3(0f, 0f, 0.15f), far),
            // 掴んでいる鎖には重力が効かない
            Case("farGravity", straight(2), Vec3(0f, 0f, 0.15f), far, gravity = 0.3f),
            Case("nearHalf", straight(2), Vec3(0f, 0f, 0.05f), mapOf(2 to listOf(p(-0.099967f, 0.002576f), p(-0.197872f, 0.022936f))), movement = 0.5f),
            Case("farStretchHalf", straight(2), Vec3(0f, 0f, 0.15f), mapOf(2 to listOf(p(-0.094129f, 0.035663f), p(-0.193955f, 0.041560f)), 20 to listOf(p(-0.088f, 0.066f), p(-0.176f, 0.132f))), movement = 0.5f, stretch = 0.1f, eps = 5e-5f),
            Case("one", straight(1), Vec3(0f, 0f, 0.15f), mapOf(2 to listOf(p(-0.099705f, 0.007679f)), 40 to listOf(p(-0.057755f, 0.081635f)))),
            Case("three", straight(3), Vec3(0f, 0f, 0.2f), mapOf(8 to listOf(p(-0.096204f, 0.027292f), p(-0.195758f, 0.017864f), p(-0.294292f, 0.000799f)))),
            Case("stiffness", straight(2), Vec3(0f, 0f, 0.15f), mapOf(6 to listOf(p(-0.098189f, 0.018946f), p(-0.197907f, 0.011436f))), stiffness = 0.3f),
            // SELESTIA の Grabbing_L と同じ形と値（くの字に曲がった 2 本、伸びる、重力と stiffness）
            Case(
                "bentAll", bent, Vec3(0f, -0.03f, 0.05f),
                mapOf(6 to listOf(Vec3(0.003449f, 0.019318f, 0.047663f), Vec3(0.008177f, 0.004681f, 0.096640f))), stretch = 0.1f, gravity = 0.03f, falloff = 1f, stiffness = 0.08f, eps = 1.5e-4f,
            ),
        )) {
            val s = spring(
                0, version = PhysBoneVersion.V1_0, integration = Integration.ADVANCED, pull = 0.08f, gravity = c.gravity, falloff = c.falloff, stiffness = c.stiffness,
                stretch = c.stretch, grabMovement = c.movement,
            )
            val r = Run(line(c.bones, s))
            repeat(60) { r.frame() }
            val n = c.bones.size
            assertTrue(r.sim.grab(0, n, r.at(n) + c.move), c.name)
            for (f in 1..c.checks.keys.max() - 1) {
                r.frame()
                val expected = c.checks[f + 1] ?: continue
                for ((i, e) in expected.withIndex()) {
                    val a = r.at(i + 1)
                    assertTrue((e - a).length() < c.eps, "${c.name} の Unity の ${f + 1} フレーム目の点 ${i + 1}: 期待 $e、実際 $a")
                }
            }
        }
    }

    @Test
    fun aColliderOnTheBoneOfAnotherSpringIsOneFrameBehind() {
        // Unity で測った値（10 回目）: 動かす鎖 D（根元 (0, 0, 0) から下へ 0.1 m の骨 2 本）の先 d2 に、内側に閉じ込める半径 0.05 の球。
        // 受ける鎖 F（根元 (0, -0.1, 0) から下へ 0.1 m、半径 0.01、pull 0.2）の点 f1 は、最初は d2 と同じところ。
        // d2 を掴んで前へ 8 cm に置くと、f1 は d2 が動いた次のフレームから押される（Unity では掴んだ次のフレームに d2 が動くので、Unity の n フレーム目が Keshin の n － 1 フレーム目）。
        // 階層で D と F のどちらが先でも同じ
        for (driverFirst in listOf(true, false)) {
            val d = if (driverFirst) 0 else 2
            val f = if (driverFirst) 3 else 0
            val parents = IntArray(5)
            val rests = arrayOfNulls<Transform>(5)
            parents[d] = -1; rests[d] = Transform(Vec3.ZERO)
            parents[d + 1] = d; rests[d + 1] = Transform(Vec3(0f, -0.1f, 0f))
            parents[d + 2] = d + 1; rests[d + 2] = Transform(Vec3(0f, -0.1f, 0f))
            parents[f] = -1; rests[f] = Transform(Vec3(0f, -0.1f, 0f))
            parents[f + 1] = f; rests[f + 1] = Transform(Vec3(0f, -0.1f, 0f))
            val nodes = parents.indices.map { i -> Node("n$i", parents[i], parents.indices.filter { parents[it] == i }.toIntArray(), rests[i]!!, -1) }
            val ball = SpringCollider("ball", d + 2, ColliderShape.SPHERE, 0.05f, 0f, Vec3.ZERO, Quat.IDENTITY, true, false, false)
            val springs = listOf(spring(d, version = PhysBoneVersion.V1_0), spring(f, version = PhysBoneVersion.V1_0, pull = 0.2f, radius = 0.01f, colliders = intArrayOf(0)))
            val a = Avatar(
                AvatarMeta("t", "t", "t", true, 1.6f), nodes, IntArray(nodes.size) { it },
                emptyList(), emptyList(), emptyList(), emptyList(), emptyList(),
                Humanoid(IntArray(HumanBone.entries.size) { -1 }), Gimmick.EMPTY, Springs(springs, listOf(ball)),
            )
            val r = Run(a)
            repeat(10) { r.frame() }
            assertTrue(r.sim.grab(0, 2, Vec3(0f, -0.2f, 0.08f)))
            r.frame()
            close(Vec3(0f, -0.185708f, 0.074244f), r.at(d + 2), 1e-4f)
            close(Vec3(0f, -0.2f, 0f), r.at(f + 1))
            r.frame()
            close(Vec3(0f, -0.193637f, 0.035103f), r.at(f + 1), 2e-4f)
            repeat(8) { r.frame() }
            close(Vec3(0f, -0.185695f, 0.074278f), r.at(d + 2), 1e-4f)
            close(Vec3(0f, -0.193685f, 0.034974f), r.at(f + 1), 2e-4f)
        }
    }

    @Test
    fun fabrikPutsTheChainWhereVrchatDoes() {
        // 長さ 0.1 の骨 3 本の先を掴んで動かし、20 フレーム後の点の位置（根元から）
        val cases = listOf(
            Vec3(0.15f, -0.15f, 0f) to listOf(Vec3(-0.000895f, -0.099996f, 0f), Vec3(0.055464f, -0.182602f, 0f)),
            Vec3(0.1f, 0f, 0.05f) to listOf(Vec3(-0.029041f, -0.094582f, -0.014521f), Vec3(0.060290f, -0.089604f, 0.030145f)),
            Vec3(0f, -0.05f, 0.01f) to listOf(Vec3(0f, -0.085425f, -0.051986f), Vec3(0f, -0.148814f, 0.025357f)),
        )
        for ((target, expected) in cases) {
            val c = Chains(listOf(root), floatArrayOf(0.1f, 0.1f, 0.1f))
            val r = Run(c.avatar(listOf(spring(c.rootNode(0)))))
            r.frame()
            assertTrue(r.sim.grab(0, 3, root + target))
            repeat(20) { r.frame() }
            close(expected[0], r.at(2) - root)
            close(expected[1], r.at(3) - root)
            close(target, r.at(4) - root)
        }
    }

    @Test
    fun grabStretchesAndSquishesWithinTheLimits() {
        // 長さ 0.1 の骨 2 本、maxStretch 1・maxSquish 0.5。根元から目標までの距離を 0.1〜0.4 に収め、骨ごとに同じ割合で伸び縮みする。
        // 目標ごとに 30 フレーム。伸び縮みしながら曲がるところは VRChat と 0.2 mm まで、ほかは同じ
        val c = Chains(listOf(root), floatArrayOf(0.1f, 0.1f))
        val r = Run(c.avatar(listOf(spring(c.rootNode(0), stretch = 1f, squish = 0.5f))))
        r.frame()
        assertTrue(r.sim.grab(0, 2, root + Vec3(0f, -0.2f, 0f)))
        for ((target, b1, b2) in listOf(
            Triple(Vec3(0f, -0.2f, 0f), Vec3(0f, -0.1f, 0f), Vec3(0f, -0.2f, 0f)),
            Triple(Vec3(0f, -0.3f, 0f), Vec3(0f, -0.15f, 0f), Vec3(0f, -0.3f, 0f)),
            Triple(Vec3(0f, -0.4f, 0f), Vec3(0f, -0.2f, 0f), Vec3(0f, -0.4f, 0f)),
            Triple(Vec3(0f, -0.5f, 0f), Vec3(0f, -0.2f, 0f), Vec3(0f, -0.4f, 0f)),
            Triple(Vec3(0f, -0.6f, 0f), Vec3(0f, -0.2f, 0f), Vec3(0f, -0.4f, 0f)),
            Triple(Vec3(0.2f, -0.2f, 0f), Vec3(0.090586f, -0.108601f, 0f), Vec3(0.199121f, -0.199266f, 0f)),
            Triple(Vec3(0.3f, -0.3f, 0f), Vec3(0.141421f, -0.141421f, 0f), Vec3(0.282843f, -0.282843f, 0f)),
            Triple(Vec3(0f, -0.15f, 0f), Vec3(0.006876f, -0.074684f, 0f), Vec3(0.000057f, -0.149373f, 0f)),
            Triple(Vec3(0f, -0.1f, 0f), Vec3(0.004660f, -0.049782f, 0f), Vec3(0.000040f, -0.099568f, 0f)),
            Triple(Vec3(0f, -0.05f, 0f), Vec3(0.043301f, -0.025f, 0f), Vec3(0f, -0.05f, 0f)),
            Triple(Vec3(0f, 0f, 0f), Vec3(0.043301f, -0.025f, 0f), Vec3(0f, 0f, 0f)),
            Triple(Vec3(0f, 0.1f, 0f), Vec3(0.004490f, 0.049798f, 0f), Vec3(0.000036f, 0.099599f, 0f)),
        )) {
            r.sim.moveGrab(0, root + target)
            repeat(30) { r.frame() }
            close(b1, r.at(2) - root, 2e-4f)
            close(b2, r.at(3) - root, 2e-4f)
        }
        // 長さ 0.15 と 0.05 の骨: 0.15 → 0.225 に伸ばすと 0.15・0.075（元の長さに比例）
        val u = Chains(listOf(root), floatArrayOf(0.1f, 0.05f))
        val s = Run(u.avatar(listOf(spring(u.rootNode(0), stretch = 1f, squish = 0.5f))))
        s.frame()
        assertTrue(s.sim.grab(0, 2, root + Vec3(0f, -0.225f, 0f)))
        repeat(20) { s.frame() }
        close(Vec3(0f, -0.15f, 0f), s.at(2) - root)
        close(Vec3(0f, -0.225f, 0f), s.at(3) - root)
    }

    @Test
    fun releasedLengthFollowsTheStretchMotionRule() {
        // 1.1、pull 0・spring 0。長さ 0.15 で離してから根元（アバター）を上下に動かすと、
        // stretchMotion 0.5 では元の長さから離れる分は半分だけ、戻る分はそのまま変わる（Unity で測った値）
        val expected = mapOf(
            0f to listOf(0.15f, 0.15f, 0.15f, 0.1f, 0.1f, 0.1f, 0.1f, 0.1f),
            0.5f to listOf(0.16f, 0.175f, 0.175f, 0.125f, 0.0975f, 0.0875f, 0.0725f, 0.0625f),
        )
        for ((motion, lengths) in expected) {
            val c = Chains(listOf(root), floatArrayOf(0.1f))
            val r = Run(c.avatar(listOf(spring(c.rootNode(0), stretch = 1f, squish = 0.5f, motion = motion))))
            r.frame()
            assertTrue(r.sim.grab(0, 1, root + Vec3(0f, -0.15f, 0f)))
            repeat(20) { r.frame() }
            r.sim.release(0, false)
            repeat(5) { r.frame() }
            assertEquals(0.15f, (r.at(2) - r.at(1)).length(), 1e-5f)
            val heights = listOf(0.02, 0.05, 0.05, 0.0, -0.03, -0.05, -0.08, -0.1)
            for ((i, y) in heights.withIndex()) {
                r.frame(Placement(0.0, y, 0.0, Quat.IDENTITY, 1f))
                assertEquals(lengths[i], (r.at(2) - r.at(1)).length(), 1e-5f, "stretchMotion $motion、根元 y $y")
            }
        }
    }

    @Test
    fun poseKeepsTheShapeWithoutGravityAndFollowsTheParent() {
        // Unity で測った値（重力 1・pull 0.2・spring 0.2）: 横 0.3 へ掴んで伸ばし、ポーズして離すと、30 フレーム後も同じ形（angle 0.5・stretch 0.5）。
        // 根元を Y の周りに 90° 回すと、形も一緒に回る
        val c = Chains(listOf(root), floatArrayOf(0.1f, 0.1f))
        val r = Run(c.avatar(listOf(spring(c.rootNode(0), pull = 0.2f, keep = 0.2f, gravity = 1f, stretch = 1f, squish = 0.5f))))
        repeat(30) { r.frame() }
        assertTrue(r.sim.grab(0, 2, root + Vec3(0.3f, 0f, 0f)))
        repeat(20) { r.frame() }
        close(root + Vec3(0.15f, 0f, 0f), r.at(2))
        close(root + Vec3(0.3f, 0f, 0f), r.at(3))
        assertNotNull(r.sim.release(0, true))
        assertTrue(r.sim.isPosed(0))
        repeat(30) { r.frame() }
        close(root + Vec3(0.15f, 0f, 0f), r.at(2))
        close(root + Vec3(0.3f, 0f, 0f), r.at(3))
        var seen = false
        r.sim.forEachParameter { _, grabbed, posed, angle, stretch, squish ->
            assertFalse(grabbed)
            assertTrue(posed)
            assertEquals(0.5f, angle, 1e-4f)
            assertEquals(0.5f, stretch, 1e-4f)
            assertEquals(0f, squish, 1e-4f)
            seen = true
        }
        assertTrue(seen)
        // モデル空間で同じ形に戻る（世界では一緒に回っている）
        val turned = Placement(0.0, 0.0, 0.0, Quat.axisAngle(Vec3.UP, (Math.PI / 2).toFloat()), 1f)
        repeat(60) { r.frame(turned) }
        close(root + Vec3(0.15f, 0f, 0f), r.at(2), 1e-4f)
        close(root + Vec3(0.3f, 0f, 0f), r.at(3), 1e-4f)
        // もう一度掴んで、ポーズせずに離すとポーズが解ける（掴んでいる間はポーズのまま）
        assertTrue(r.sim.grab(0, 2, r.at(3)))
        assertTrue(r.sim.isPosed(0))
        assertNull(r.sim.release(0, false))
        assertFalse(r.sim.isPosed(0))
        // 解けると重力で下がる
        repeat(120) { r.frame(turned) }
        assertTrue(r.at(3).y < root.y - 0.15f, "${r.at(3)}")
    }

    @Test
    fun parametersTellTheAngleAndHowFarTheChainStretched() {
        val c = Chains(listOf(root), floatArrayOf(0.2f))
        val r = Run(c.avatar(listOf(spring(c.rootNode(0), stretch = 1f, squish = 0.5f))))
        r.frame()
        assertTrue(r.sim.grab(0, 1, root + Vec3(0f, -0.2f, 0f)))
        fun read(): FloatArray {
            val out = FloatArray(3)
            r.sim.forEachParameter { _, grabbed, _, angle, stretch, squish ->
                assertTrue(grabbed)
                out[0] = angle
                out[1] = stretch
                out[2] = squish
            }
            return out
        }
        for ((deg, expected) in listOf(30f to 0.166667f, 90f to 0.5f, 135f to 0.75f)) {
            val rad = Math.toRadians(deg.toDouble())
            r.sim.moveGrab(0, root + Vec3(Math.sin(rad).toFloat(), -Math.cos(rad).toFloat(), 0f) * 0.2f)
            repeat(20) { r.frame() }
            assertEquals(expected, read()[0], 1e-4f, "$deg°")
        }
        for ((len, stretch, squish) in listOf(Triple(0.25f, 0.25f, 0f), Triple(0.35f, 0.75f, 0f), Triple(0.5f, 1f, 0f), Triple(0.15f, 0f, 0.5f), Triple(0.12f, 0f, 0.8f))) {
            r.sim.moveGrab(0, root + Vec3(0f, -len, 0f))
            repeat(20) { r.frame() }
            val v = read()
            assertEquals(stretch, v[1], 1e-4f, "長さ $len の stretch")
            assertEquals(squish, v[2], 1e-4f, "長さ $len の squish")
        }
    }

    @Test
    fun pickTakesTheBoneClosestToTheRay() {
        val c = Chains(listOf(root), floatArrayOf(0.1f, 0.1f))
        val r = Run(c.avatar(listOf(spring(c.rootNode(0)))))
        r.frame()
        r.frame()
        // 骨の途中を横から: 骨の先の点 2 を掴み、差は先の点まで
        val hit = assertNotNull(r.sim.pick(root + Vec3(1f, -0.15f, 0.019f), Vec3(-1f, 0f, 0f), 10f))
        assertEquals(2, hit.point)
        close(root + Vec3(0f, -0.15f, 0.019f), hit.at)
        close(Vec3(0f, -0.05f, -0.019f), hit.offset)
        // 半径より離れていれば掴めない。骨の継ぎ目はちょうど根元側の骨
        assertNull(r.sim.pick(root + Vec3(1f, -0.15f, 0.03f), Vec3(-1f, 0f, 0f), 10f))
        // 掴めなかったときは、骨の太さの外側までの距離が分かる
        assertEquals(0.01f, r.sim.gap(root + Vec3(1f, -0.15f, 0.03f), Vec3(-1f, 0f, 0f), 10f), 1e-5f)
        assertTrue(r.sim.gap(root + Vec3(1f, -0.15f, 0.019f), Vec3(-1f, 0f, 0f), 10f) < 0f)
        assertEquals(1, r.sim.pick(root + Vec3(1f, -0.1f, 0f), Vec3(-1f, 0f, 0f), 10f)?.point)
        // 届かない長さ
        assertNull(r.sim.pick(root + Vec3(1f, -0.15f, 0f), Vec3(-1f, 0f, 0f), 0.5f))
        // 掴んでいる鎖は選ばない
        assertTrue(r.sim.grab(0, 2, root + Vec3(0f, -0.2f, 0f)))
        assertNull(r.sim.pick(root + Vec3(1f, -0.15f, 0f), Vec3(-1f, 0f, 0f), 10f))
    }

    @Test
    fun pickPrefersTheNearestToTheRayNotTheNearestAlongIt() {
        // 手前（x 0）は半径 0.04、奥（x −0.3、z 0.002）は半径 0.01。光線を z 0.004 に通すと、光線に近い奥を選ぶ
        val c = Chains(listOf(root, root + Vec3(-0.3f, 0f, 0.002f)), floatArrayOf(0.1f, 0.1f))
        val r = Run(c.avatar(listOf(spring(c.rootNode(0), radius = 0.04f), spring(c.rootNode(1), radius = 0.01f))))
        r.frame()
        r.frame()
        assertEquals(1, r.sim.pick(root + Vec3(1f, -0.15f, 0.004f), Vec3(-1f, 0f, 0f), 10f)?.spring)
        assertEquals(0, r.sim.pick(root + Vec3(1f, -0.15f, 0f), Vec3(-1f, 0f, 0f), 10f)?.spring)
        // 先細り: 半径 0.04 から 0 へ。先の骨（半径 0.02 → 0）は端の半径が 0 なので掴めない
        val t = Chains(listOf(root), floatArrayOf(0.1f, 0.1f))
        val taper = Run(t.avatar(listOf(spring(t.rootNode(0), radius = 0.04f, radiusCurve = floatArrayOf(0f, 1f, -1f, -1f, 1f, 0f, -1f, -1f)))))
        taper.frame()
        taper.frame()
        assertEquals(1, taper.sim.pick(root + Vec3(1f, -0.05f, 0.029f), Vec3(-1f, 0f, 0f), 10f)?.point)
        assertNull(taper.sim.pick(root + Vec3(1f, -0.05f, 0.031f), Vec3(-1f, 0f, 0f), 10f))
        assertNull(taper.sim.pick(root + Vec3(1f, -0.15f, 0f), Vec3(-1f, 0f, 0f), 10f))
        // snapToHand なら差は 0（光線に近いのは鎖 0）
        val snap = Run(c.avatar(listOf(spring(c.rootNode(0), snap = true), spring(c.rootNode(1)))))
        snap.frame()
        snap.frame()
        val snapped = assertNotNull(snap.sim.pick(root + Vec3(1f, -0.15f, -0.005f), Vec3(-1f, 0f, 0f), 10f))
        assertEquals(0, snapped.spring)
        close(Vec3.ZERO, snapped.offset)
    }

    @Test
    fun pickOnlyTakesBonesThatMoveAShownMesh() {
        // 鎖 0（x 0）: メッシュ 0 は点 1 のノードに重み、メッシュ 2 は点 2 のノードに付いたスキンの無いもの。
        // 鎖 1（x −0.3）: メッシュ 1 は根元のノードに重み。根元から点 1 までの骨だけがメッシュ 1 を動かし、点 1 から点 2 までの骨は何も動かさない
        val c = Chains(listOf(root, root + Vec3(-0.3f, 0f, 0f)), floatArrayOf(0.1f, 0.1f))
        val a = c.avatar(listOf(spring(c.rootNode(0)), spring(c.rootNode(1))), skinned = listOf(c.rootNode(0) + 1, c.rootNode(1)), attached = listOf(c.rootNode(0) + 2))
        val r = Run(a)
        r.frame()
        r.frame()
        val visible = booleanArrayOf(true, true, true)
        val shown = { m: Int -> visible[m] }
        val back = Vec3(0f, 0f, -1f)
        fun ray(x: Float, y: Float) = root + Vec3(x, y, 1f)
        // 鎖 1 の根元側の骨は、メッシュ 1 が見えていれば選び、隠れていれば選ばない（鎖 0 までの距離は 0.3 − 半径 0.02）
        assertEquals(1, r.sim.pick(ray(-0.3f, -0.05f), back, 10f, shown = shown)?.point)
        assertTrue(r.sim.pickable(1, shown))
        visible[1] = false
        assertNull(r.sim.pick(ray(-0.3f, -0.05f), back, 10f, shown = shown))
        assertEquals(0.28f, r.sim.gap(ray(-0.3f, -0.05f), back, 10f, shown = shown), 1e-5f)
        assertFalse(r.sim.pickable(1, shown))
        // 何も動かさない骨は、メッシュが見えていても選ばない。shown を渡さなければ今までどおり選ぶ
        visible[1] = true
        assertNull(r.sim.pick(ray(-0.3f, -0.15f), back, 10f, shown = shown))
        assertEquals(2, r.sim.pick(ray(-0.3f, -0.15f), back, 10f)?.point)
        // 鎖 0 は、点 2 に付いたメッシュ 2 が見えていればどちらの骨も選べる。メッシュ 0 は点 1 の下の骨にも数える
        visible[0] = false
        assertEquals(1, r.sim.pick(ray(0f, -0.05f), back, 10f, shown = shown)?.point)
        assertEquals(2, r.sim.pick(ray(0f, -0.15f), back, 10f, shown = shown)?.point)
        visible[0] = true
        visible[2] = false
        assertEquals(2, r.sim.pick(ray(0f, -0.15f), back, 10f, shown = shown)?.point)
        visible[0] = false
        assertNull(r.sim.pick(ray(0f, -0.15f), back, 10f, shown = shown))
        assertFalse(r.sim.pickable(0, shown))
    }

    @Test
    fun aChainThatMovesNoMeshIsGrabbableOnlyWhenItDrivesTheGimmick() {
        // 鎖 0 はメッシュ 0 を動かし、鎖 1 は何も動かさない（マシュマロ PB の Grabbing_L のような、パラメーターでギミックを動かす揺れもの）
        val c = Chains(listOf(root, root + Vec3(-0.3f, 0f, 0f)), floatArrayOf(0.1f, 0.1f))
        val a = c.avatar(listOf(spring(c.rootNode(0)), spring(c.rootNode(1))), skinned = listOf(c.rootNode(0) + 1))
        val shown = { _: Int -> true }
        val back = Vec3(0f, 0f, -1f)
        for (drives in listOf(false, true)) {
            val r = Run(a) { it == 1 && drives }
            r.frame()
            r.frame()
            assertEquals(if (drives) 1 else null, r.sim.pick(root + Vec3(-0.3f, -0.15f, 1f), back, 10f, shown = shown)?.spring, "ギミックを動かす: $drives")
            assertEquals(drives, r.sim.pickable(1, shown))
            // shown を渡さなければ、今までどおりどちらも選ぶ
            assertEquals(1, r.sim.pick(root + Vec3(-0.3f, -0.15f, 1f), back, 10f)?.spring)
        }
    }

    @Test
    fun forEachPointGivesTheChainAsItIsNow() {
        val c = Chains(listOf(root), floatArrayOf(0.1f, 0.1f))
        val r = Run(c.avatar(listOf(spring(c.rootNode(0), radius = 0.03f))))
        r.frame()
        fun points(): List<Pair<Vec3, Float>> = ArrayList<Pair<Vec3, Float>>().also { out -> r.sim.forEachPoint(0) { p, radius -> out += p to radius } }
        // 根元から先まで、点の位置と骨の半径
        val rest = points()
        assertEquals(3, rest.size)
        for ((i, y) in listOf(0f, -0.1f, -0.2f).withIndex()) {
            close(root + Vec3(0f, y, 0f), rest[i].first)
            assertEquals(0.03f, rest[i].second, 1e-7f)
        }
        // 掴んで動かすと、今の位置（骨を書いたあとのノードの位置）を渡す
        assertTrue(r.sim.grab(0, 2, root + Vec3(0.2f, 0f, 0f)))
        repeat(20) { r.frame() }
        val held = points()
        for (k in 0..2) close(r.at(c.rootNode(0) + k), held[k].first)
        assertTrue(held[2].first.x > root.x + 0.15f, "${held[2].first}")
        // 止まった鎖は何も渡さない
        r.skinner.resetToRest()
        r.skinner.update()
        r.sim.update(Placement.ORIGIN, SpringSimulator.STEP) { false }
        assertTrue(points().isEmpty())
    }

    @Test
    fun aBoneWhoseRootEndHasNoRadiusIsGrabbedAsASphereAroundItsTip() {
        // Unity で測った値（p8b・p8c・p8d）。長さ 0.1 の骨 2 本（点 1 は根元の 0.1 下、点 2 は 0.2 下）、半径 0.04、+x から −x への光線。
        // 根元側の端の半径が 0 の骨は、先の点のまわりの半径 0.04 の球になり（骨の途中は掴めない。先より先も掴める）、先の端の半径が 0 の骨は何も無い
        val half = floatArrayOf(0.5f, 0f, 2f, 2f, 1f, 1f, 2f, 2f)
        val end = floatArrayOf(0f, 1f, -2f, -2f, 0.5f, 0f, -2f, -2f)
        val mid = floatArrayOf(0f, 1f, -2f, -2f, 0.5f, 0f, 0f, 0f, 1f, 1f, 2f, 2f)
        val c = Chains(listOf(root), floatArrayOf(0.1f, 0.1f))
        for ((name, curve) in listOf("half" to half, "end" to end, "mid" to mid)) {
            val r = Run(c.avatar(listOf(spring(c.rootNode(0), radius = 0.04f, radiusCurve = curve))))
            r.frame()
            r.frame()
            fun pick(y: Float, z: Float) = r.sim.pick(root + Vec3(1f, y, z), Vec3(-1f, 0f, 0f), 10f)
            // 測った「掴める z のいちばん大きな値」。−1 は掴めない
            val largest = when (name) {
                "end" -> listOf(0.03f, 0.001f, -0.001f, -0.05f, -0.099f, -0.101f, -0.15f, -0.199f, -0.225f).map { it to -1f }
                else -> listOf(0.03f to -1f, -0.001f to -1f, -0.05f to -1f, -0.099f to -1f, -0.101f to -1f, -0.15f to -1f, -0.175f to 0.0305f, -0.199f to 0.0395f, -0.201f to 0.0395f, -0.225f to 0.0305f, -0.24f to -1f)
            }
            for ((y, z) in largest) {
                if (z < 0f) {
                    assertNull(pick(y, 0.0005f), "$name y $y")
                    continue
                }
                assertEquals(2, pick(y, z)?.point, "$name y $y z $z")
                assertNull(pick(y, z + 0.001f), "$name y $y z ${z + 0.001f}")
            }
            if (name != "end") close(Vec3(0f, -0.025f, -0.0005f), assertNotNull(pick(-0.175f, 0.0005f)).offset)
        }
    }
}
