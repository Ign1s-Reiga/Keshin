package net.reiga7953.keshin.anim

import net.reiga7953.keshin.TestAvatars
import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.math.Mat4
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.Primitive
import net.reiga7953.keshin.scale.HeightScale
import net.reiga7953.keshin.skin.Skinner
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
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

    /**
     * バニラの一人称の、振る持ち物の絵の空間からカメラの空間（ブロック）への変換。applyItemArmTransform・swingArm（持ち替えなし）のあとに
     * item/handheld の一人称の置き方を ItemTransform.apply で置いたもの（左手は translation の x と rotation の y・z が反転し、左手の欄が [0, 90, -25] なので回し方は右手と同じ）
     */
    private fun vanillaTool(attack: Float, right: Boolean): Mat4 {
        val i = if (right) 1f else -1f
        val sq = sqrt(attack)
        val pi = PI.toFloat()
        fun t(x: Float, y: Float, z: Float) = Mat4.fromTRS(Vec3(x, y, z), Quat.IDENTITY, Vec3(1f, 1f, 1f))
        fun r(axis: Vec3, deg: Float) = Mat4.fromTRS(Vec3.ZERO, Quat.axisAngle(axis, Math.toRadians(deg.toDouble()).toFloat()), Vec3(1f, 1f, 1f))
        val x = Vec3(1f, 0f, 0f)
        val y = Vec3(0f, 1f, 0f)
        val z = Vec3(0f, 0f, 1f)
        return t(i * 0.56f, -0.52f, -0.72f) * t(i * -0.4f * sin(sq * pi), 0.2f * sin(sq * 2f * pi), -0.2f * sin(attack * pi)) *
            r(y, i * (45f + sin(attack * attack * pi) * -20f)) * r(z, i * sin(sq * pi) * -20f) * r(x, sin(sq * pi) * -80f) * r(y, i * -45f) *
            t(i * 1.13f / 16f, 3.2f / 16f, 1.13f / 16f) * r(y, -90f) * r(z, 25f) * Mat4.fromTRS(Vec3.ZERO, Quat.IDENTITY, Vec3(0.68f, 0.68f, 0.68f)) * t(-0.5f, -0.5f, -0.5f)
    }

    /**
     * 持ち物を振るあいだずっと、拳の穴の真ん中が柄の握る点（絵の (0.2, 0.2) の厚みの真ん中を、アバターを描く倍率で割った所）に来て、骨の長さは変わらない（腕ごと大きさを変えた分だけ伸び縮みする）。
     * ふだんは手首がほぼまっすぐ（20° 未満）で、振るあいだも手首を親指・小指の側へ 45° 以上は曲げず、前腕のひねりは 90° 未満
     */
    @Test
    fun gripsTheHandleThroughTheFistWithoutStrainingTheWrist() {
        val arm = bare(true)
        val s = HeightScale.avatarRenderScaleForEye(eye)
        for (k in 0..20) {
            val sprite = vanillaTool(k / 20f, true)
            arm.holdItem(eye, sprite, s, null)
            assertNear(sprite.transformPoint(Vec3(0.2f, 0.2f, 0.5f)) * (1f / s), arm.heldFist, 1e-3f)
            assertEquals(0.25f * arm.heldScale, (arm.elbow - arm.shoulder).length(), 1e-3f)
            assertEquals(0.22f * arm.heldScale, (arm.wrist - arm.elbow).length(), 1e-3f)
            val deg = 180f / PI.toFloat()
            assertTrue(abs(arm.heldDeviation) * deg < 45f, "attackAnim ${k / 20f}: 親指・小指の側 ${arm.heldDeviation * deg}°")
            assertTrue(abs(arm.heldTwist) * deg < 90f, "attackAnim ${k / 20f}: ひねり ${arm.heldTwist * deg}°")
            if (k == 0) assertTrue(arm.heldWristBend * deg < 20f, "ふだんの手首 ${arm.heldWristBend * deg}°")
        }
    }

    /** 左手の持ち物（バニラでは右手のものを左右反転して表と裏を入れ替えた形）は、右手を左右反転した形で握る */
    @Test
    fun mirrorsTheGripOnTheLeftHand() {
        val right = bare(true)
        val left = bare(false)
        val s = HeightScale.avatarRenderScaleForEye(eye)
        fun mirror(v: Vec3) = Vec3(-v.x, v.y, v.z)
        for (attack in listOf(0f, 0.1f, 0.5f)) {
            right.holdItem(eye, vanillaTool(attack, true), s, null)
            left.holdItem(eye, vanillaTool(attack, false), s, null)
            assertNear(mirror(right.elbow), left.elbow, 1e-3f)
            assertNear(mirror(right.wrist), left.wrist, 1e-3f)
            assertNear(mirror(right.heldFist), left.heldFist, 1e-3f)
            for (v in 0 until 3) assertNear(mirror(vertex(right, v)), vertex(left, v), 1e-3f)
        }
    }
}
