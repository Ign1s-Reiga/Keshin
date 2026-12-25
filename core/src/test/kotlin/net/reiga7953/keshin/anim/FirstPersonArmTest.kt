package net.reiga7953.keshin.anim

import net.reiga7953.keshin.TestAvatars
import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.Primitive
import net.reiga7953.keshin.skin.Skinner
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class FirstPersonArmTest {
    /**
     * T ポーズの人型（[TestAvatars.humanoid]）の三角形 4 枚。右肩は (-0.18, 1.3, 0)、右肘は (-0.43, 1.3, 0)、右手首は (-0.65, 1.3, 0)、左は X を反転した位置。
     * 0: 右腕（上腕・前腕・手） 1: 胸 2: 右上腕と胸の境目（1 頂点の重みが上腕 0.4・胸 0.6） 3: 左腕
     */
    private fun avatar() = TestAvatars.humanoid(
        Primitive(
            0,
            positions = floatArrayOf(
                -0.30f, 1.3f, 0.05f, -0.50f, 1.3f, 0.05f, -0.70f, 1.3f, -0.02f,
                0f, 1.2f, 0.1f, 0.1f, 1.2f, 0.1f, 0f, 1.1f, 0.1f,
                -0.20f, 1.3f, 0f, -0.30f, 1.35f, 0f, -0.30f, 1.25f, 0f,
                0.30f, 1.3f, 0.05f, 0.50f, 1.3f, 0.05f, 0.70f, 1.3f, -0.02f,
            ),
            normals = FloatArray(36) { if (it % 3 == 2) 1f else 0f },
            uv0 = FloatArray(24) { it * 0.01f },
            uv1 = null,
            colors = null,
            joints = intArrayOf(
                8, 0, 0, 0, 9, 0, 0, 0, 10, 0, 0, 0,
                2, 0, 0, 0, 2, 0, 0, 0, 2, 0, 0, 0,
                8, 2, 0, 0, 8, 0, 0, 0, 8, 0, 0, 0,
                5, 0, 0, 0, 6, 0, 0, 0, 7, 0, 0, 0,
            ),
            weights = floatArrayOf(
                1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f,
                1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f,
                0.4f, 0.6f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f,
                1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f,
            ),
            indices = IntArray(12) { it },
            morphs = emptyList(),
        ),
    )

    /** 目の高さ（モデルの中）。右肩はカメラの空間で (0.18, -0.14, 0) に来る */
    private val eye = 1.44f

    /** 初期の置き方 */
    private val tuning = FirstPersonArm.Tuning()

    /** 待機のモーションを使わない腕 */
    private fun bare(right: Boolean): FirstPersonArm {
        val avatar = avatar()
        val skinner = Skinner(avatar)
        return assertNotNull(FirstPersonArm.build(avatar, skinner, HumanoidRig(avatar, skinner), right, null))
    }

    private fun vertex(arm: FirstPersonArm, v: Int): Vec3 {
        val p = arm.parts.single().positions
        return Vec3(p[v * 3], p[v * 3 + 1], p[v * 3 + 2])
    }

    private fun assertNear(expected: Vec3, actual: Vec3, eps: Float = 1e-4f) {
        assertTrue((expected - actual).length() < eps, "$expected / $actual")
    }

    private fun assertDirection(expected: Vec3, actual: Vec3) = assertNear(expected.normalized(), actual.normalized(), 1e-3f)

    @Test
    fun takesOnlyTheTrianglesOfTheArm() {
        val right = assertNotNull(FirstPersonArm.build(avatar(), right = true))
        val part = right.parts.single()
        assertEquals(1, part.triangleCount)
        assertEquals(3, part.vertexCount)
        assertEquals(0, part.primitive)
        // 3 つ目の頂点の UV は元の頂点 2 のもの
        assertEquals(0.04f, part.uvs[4], 1e-6f)

        val left = assertNotNull(FirstPersonArm.build(avatar(), right = false)).parts.single()
        assertEquals(1, left.triangleCount)
        // 左腕の最初の頂点は元の頂点 9
        assertEquals(0.18f, left.uvs[0], 1e-6f)
    }

    /** ふだんは、手首が画面の右下（restDirection の先）で肩から腕の長さの restReach 倍のところに来る。肘は restElbowHint の側（外）へ出て、骨の長さは変わらない */
    @Test
    fun restsTheWristAtTheLowerRightWithTheElbowOut() {
        val arm = bare(true)
        arm.pose(eye, 0f)
        assertNear(Vec3(0.18f, -0.14f, 0f), arm.shoulder)
        assertDirection(tuning.restDirection, arm.wrist)
        assertEquals(tuning.restReach * 0.47f, (arm.wrist - arm.shoulder).length(), 1e-4f)
        assertEquals(0.25f, (arm.elbow - arm.shoulder).length(), 1e-4f)
        assertEquals(0.22f, (arm.wrist - arm.elbow).length(), 1e-4f)
        // 肘は、肩と手首を結ぶ線から、restElbowHint のその線に直交する向きへ出る
        val line = (arm.wrist - arm.shoulder).normalized()
        val offset = (arm.elbow - arm.shoulder).let { it - line * it.dot(line) }
        val hint = tuning.restElbowHint.let { it - line * it.dot(line) }
        assertDirection(hint, offset)
        assertTrue(offset.x > 0f, "$offset")
    }

    /**
     * 殴る動きの 4 分の 1 で、手首は照準の少し右下（tapDirection の先）で肩から tapReach 倍のところを叩き、終わりには元へ戻る。
     * 途中は持ち上げた弧を通る（進み具合 k = 0.5 になる attackAnim 1/36 では、構えと叩くところの真ん中から lift の半分だけ動いたところ）
     */
    @Test
    fun tapsBelowTheCrosshairThroughALiftedArcAndComesBack() {
        val arm = bare(true)
        arm.pose(eye, 0f)
        val rest = arm.wrist
        arm.pose(eye, 0.25f)
        val tap = arm.wrist
        assertDirection(tuning.tapDirection, tap)
        assertEquals(tuning.tapReach * 0.47f, (tap - arm.shoulder).length(), 1e-4f)
        assertEquals(0.22f, (arm.wrist - arm.elbow).length(), 1e-4f)
        arm.pose(eye, 1f / 36f)
        assertNear((rest + tap) * 0.5f + tuning.lift * (0.47f * 0.5f), arm.wrist)
        arm.pose(eye, 1f)
        assertNear(rest, arm.wrist)
    }

    /** 頂点は骨に付いて動く。前腕の頂点（肘から腕の先へ 0.07・前へ 0.05）は、肘から同じ距離にあり、前腕の向きに 0.07 進んだところにある */
    @Test
    fun verticesFollowTheBones() {
        val arm = bare(true)
        arm.pose(eye, 0f)
        val v = vertex(arm, 1) - arm.elbow
        val forearm = (arm.wrist - arm.elbow).normalized()
        assertEquals(sqrt(0.07f * 0.07f + 0.05f * 0.05f), v.length(), 1e-4f)
        assertEquals(0.07f, v.dot(forearm), 1e-4f)
        val n = arm.parts.single().normals
        assertEquals(1f, Vec3(n[3], n[4], n[5]).length(), 1e-4f)
    }

    /** 左腕は右腕を左右反転した形になる（テストの人型は左右対称） */
    @Test
    fun mirrorsTheLeftArm() {
        val right = bare(true)
        val left = bare(false)
        right.pose(eye, 0.1f)
        left.pose(eye, 0.1f)
        fun mirror(v: Vec3) = Vec3(-v.x, v.y, v.z)
        assertNear(mirror(right.elbow), left.elbow)
        assertNear(mirror(right.wrist), left.wrist)
        for (v in 0 until 3) assertNear(mirror(vertex(right, v)), vertex(left, v))
    }

    /**
     * 待機のモーションの手首と上腕の回転は使わず、手首は前腕の延長にまっすぐ構える（手の頂点は、手首から前腕の向きに 0.05・後ろへ 0.02）。
     * 叩いたところでは手首を手のひらの側へ tapWristBend だけ曲げるので、前腕の向きの成分は 0.05·cos(tapWristBend) になる
     */
    @Test
    fun keepsTheWristStraightAndBendsItTowardThePalmOnTheTap() {
        val avatar = avatar()
        val skinner = Skinner(avatar)
        val rig = HumanoidRig(avatar, skinner)
        val idle = object : MotionTrack {
            override val cycle = false
            override val cadence = 0f
            override val length = 0f
            override val loop = true
            override fun rotation(bone: HumanBone, time: Float): Quat? =
                if (bone == HumanBone.RIGHT_HAND || bone == HumanBone.RIGHT_UPPER_ARM) Quat.axisAngle(Vec3(0f, 1f, 0f), (PI / 2).toFloat()) else null
            override fun hips(time: Float, out: FloatArray) = false
        }
        val bent = assertNotNull(FirstPersonArm.build(avatar, skinner, rig, true, idle))
        bent.pose(eye, 0f)
        val plain = bare(true)
        plain.pose(eye, 0f)
        assertNear(plain.elbow, bent.elbow)
        assertNear(plain.wrist, bent.wrist)
        assertNear(vertex(plain, 2), vertex(bent, 2))
        val rest = vertex(plain, 2) - plain.wrist
        assertEquals(0.05f, rest.dot((plain.wrist - plain.elbow).normalized()), 1e-4f)
        plain.pose(eye, 0.25f)
        val tap = vertex(plain, 2) - plain.wrist
        assertEquals(rest.length(), tap.length(), 1e-4f)
        assertEquals(0.05f * cos(tuning.tapWristBend), tap.dot((plain.wrist - plain.elbow).normalized()), 1e-4f)
    }

    /** A ポーズで骨の軸がばらばらなアバターでも、T ポーズの人型と同じ所へ肘と手首が来て、骨の長さも変わらない */
    @Test
    fun reachesTheSameSpotsFromAnAPose() {
        val avatar = TestAvatars.aPoseHumanoid()
        val skinner = Skinner(avatar)
        val arm = assertNotNull(FirstPersonArm.build(avatar, skinner, HumanoidRig(avatar, skinner), true, null))
        assertTrue(arm.parts.isEmpty())
        arm.pose(eye, 0f)
        val t = bare(true)
        t.pose(eye, 0f)
        assertNear(t.shoulder, arm.shoulder)
        assertNear(t.elbow, arm.elbow)
        assertNear(t.wrist, arm.wrist)
        assertEquals(0.25f, (arm.elbow - arm.shoulder).length(), 1e-4f)
        assertEquals(0.22f, (arm.wrist - arm.elbow).length(), 1e-4f)
    }
}
