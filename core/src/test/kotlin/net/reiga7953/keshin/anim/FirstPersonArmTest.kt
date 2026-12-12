package net.reiga7953.keshin.anim

import net.reiga7953.keshin.TestAvatars
import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.Primitive
import net.reiga7953.keshin.skin.Skinner
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class FirstPersonArmTest {
    /**
     * T ポーズの人型（[TestAvatars.humanoid]）の三角形 4 枚。右肩は (-0.18, 1.3, 0)、右手首は (-0.65, 1.3, 0)、左は X を反転した位置。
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

    private fun vertex(arm: FirstPersonArm, v: Int): Vec3 {
        val p = arm.parts.single().positions
        return Vec3(p[v * 3], p[v * 3 + 1], p[v * 3 + 2])
    }

    private fun assertNear(expected: Vec3, actual: Vec3) {
        assertTrue((expected - actual).length() < 1e-4f, "$expected / $actual")
    }

    @Test
    fun takesOnlyTheTrianglesOfTheArmAndHangsItDownFromTheShoulder() {
        val right = assertNotNull(FirstPersonArm.build(avatar(), right = true))
        val part = right.parts.single()
        assertEquals(3, part.vertexCount)
        assertEquals(0, part.primitive)
        // 肩が原点、腕は真下（Y が下なので +Y）、アバターの前（+Z）は −Z
        assertNear(Vec3(0f, 0.12f, -0.05f), vertex(right, 0))
        assertNear(Vec3(0f, 0.32f, -0.05f), vertex(right, 1))
        assertNear(Vec3(0f, 0.52f, 0.02f), vertex(right, 2))
        assertNear(Vec3(0f, 0f, -1f), Vec3(part.normals[0], part.normals[1], part.normals[2]))
        // 3 つ目の頂点の UV は元の頂点 2 のもの
        assertEquals(0.04f, part.uvs[4], 1e-6f)

        val left = assertNotNull(FirstPersonArm.build(avatar(), right = false))
        assertEquals(3, left.parts.single().vertexCount)
        assertNear(Vec3(0f, 0.12f, -0.05f), vertex(left, 0))
        assertNear(Vec3(0f, 0.52f, 0.02f), vertex(left, 2))
    }

    /** 手首と指は待機のモーションの最初の姿勢にする（手首を Y のまわりに 90° 回すと、手の頂点が手首のまわりで回る） */
    @Test
    fun bendsTheWristAsTheIdleMotionDoes() {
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
        val arm = assertNotNull(FirstPersonArm.build(avatar, skinner, rig, true, idle))
        // 手首より 0.05 先・0.02 後ろの頂点は、手首のまわりで (-0.02, 0, 0.05) に回る。上腕の回転は使わないので、腕はまっすぐのまま
        assertNear(Vec3(0f, 0.12f, -0.05f), vertex(arm, 0))
        assertNear(Vec3(0f, 0.49f, -0.05f), vertex(arm, 2))
    }

    /** A ポーズで骨の軸がばらばらなアバターでも、T ポーズでまっすぐにしてから真下へ向けるので、手首は肩の真下に来る */
    @Test
    fun hangsTheArmStraightDownFromAnAPose() {
        val avatar = TestAvatars.aPoseHumanoid()
        val skinner = Skinner(avatar)
        val rig = HumanoidRig(avatar, skinner)
        assertNotNull(FirstPersonArm.build(avatar, skinner, rig, true, null))
        val shoulder = skinner.globals[avatar.humanoid[HumanBone.RIGHT_UPPER_ARM]].translation()
        val wrist = skinner.globals[avatar.humanoid[HumanBone.RIGHT_HAND]].translation()
        // T ポーズにした腕は −X（アバターの右）へ伸びる
        val dir = (wrist - shoulder).normalized()
        assertNear(Vec3(-1f, 0f, 0f), dir)
        assertEquals(0.47f, (wrist - shoulder).length(), 1e-4f)
    }
}
