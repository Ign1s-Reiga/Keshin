package net.reiga7953.keshin.anim

import net.reiga7953.keshin.TestAvatars
import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Transform
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.Avatar
import net.reiga7953.keshin.model.AvatarMotion
import net.reiga7953.keshin.model.AvatarMotions
import net.reiga7953.keshin.model.AvatarParameter
import net.reiga7953.keshin.model.Gimmick
import net.reiga7953.keshin.model.ParamType
import net.reiga7953.keshin.model.PoseItem
import net.reiga7953.keshin.model.Poses
import net.reiga7953.keshin.skin.Skinner
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LyingPosesTest {
    private val x = Vec3(1f, 0f, 0f)

    private fun deg(d: Float) = Quat.axisAngle(x, (d * PI / 180).toFloat())

    private fun close(expected: Quat, actual: Quat) = assertTrue(Quat.approxEquals(expected, actual), "$expected と $actual")

    private fun close(expected: Vec3, actual: Vec3) = assertTrue((expected - actual).length() < 1e-4f, "$expected と $actual")

    private fun close(expected: Float, actual: Float) = assertEquals(expected, actual, 1e-4f)

    /** 0 番は寝姿勢のパラメーター（整数）、1 番は再生位置のパラメーター。pose.1 は腰を前へ 90° 倒して 0.2 m に下げ、pose.2 は背骨を 0°〜40° 曲げる */
    private fun avatar(withPoses: Boolean = true): Avatar {
        val a = TestAvatars.humanoid(eyes = true)
        val bones = HumanBone.entries.size
        val lie = arrayOfNulls<FloatArray>(bones).also { it[HumanBone.HIPS.ordinal] = deg(90f).let { q -> floatArrayOf(q.x, q.y, q.z, q.w) } }
        val bend = arrayOfNulls<FloatArray>(bones).also { r ->
            val a0 = Quat.IDENTITY
            val a1 = deg(40f)
            r[HumanBone.SPINE.ordinal] = floatArrayOf(a0.x, a0.y, a0.z, a0.w, a1.x, a1.y, a1.z, a1.w)
        }
        val motions = AvatarMotions(30, listOf(AvatarMotion("pose.1", 1, false, lie, floatArrayOf(0f, 0.2f, 0f)), AvatarMotion("pose.2", 2, false, bend, null)))
        val gimmick = Gimmick(
            IntArray(0), listOf(AvatarParameter("VRCSupine", ParamType.INT), AvatarParameter("Adjust", ParamType.FLOAT)), emptyList(), emptyList(), emptyList(), emptyList(),
            poses = if (withPoses) Poses(0, listOf(PoseItem(1, "pose.1"), PoseItem(2, "pose.2", 1))) else null,
        )
        return Avatar(a.meta, a.nodes, a.nodeOrder, a.skins, a.meshes, a.materials, a.images, a.icons, a.humanoid, gimmick, a.springs, a.constraints, motions)
    }

    private class Clock(var seconds: Double = 0.0) {
        fun nanos(): Long = (seconds * 1e9).toLong()
    }

    private val hips = 0
    private val spine = 1

    @Test
    fun avatarsWithoutPosesAreLeftAlone() {
        val a = avatar(withPoses = false)
        val poses = LyingPoses(a)
        assertTrue(poses.isEmpty)
        poses.select(true, floatArrayOf(1f, 0f))
        val s = Skinner(a)
        poses.apply(s)
        close(a.nodes[hips].rest.t, s.pose[hips].t)
        close(1.5f, poses.cameraEye(1.5f))
    }

    @Test
    fun crouchingWithAValueFadesIntoThePose() {
        val a = avatar()
        val clock = Clock()
        val poses = LyingPoses(a, clock::nanos)
        val s = Skinner(a)
        val params = floatArrayOf(1f, 0f)
        // しゃがんでいなければ寝ない
        poses.select(false, params)
        poses.apply(s)
        close(Quat.IDENTITY, s.pose[hips].r)
        poses.select(true, params)
        assertEquals(1, poses.value)
        clock.seconds = 0.125
        s.resetToRest()
        poses.apply(s)
        close(deg(45f), s.pose[hips].r)
        close(Vec3(0f, 0.55f, 0f), s.pose[hips].t)
        clock.seconds = 0.25
        s.resetToRest()
        poses.apply(s)
        close(deg(90f), s.pose[hips].r)
        close(Vec3(0f, 0.2f, 0f), s.pose[hips].t)
        // 立つと、そのときの姿勢から体のモーションへ戻す
        poses.select(false, params)
        clock.seconds = 0.375
        s.resetToRest()
        poses.apply(s)
        close(deg(45f), s.pose[hips].r)
        clock.seconds = 1.0
        s.resetToRest()
        poses.apply(s)
        close(Quat.IDENTITY, s.pose[hips].r)
        close(a.nodes[hips].rest.t, s.pose[hips].t)
    }

    @Test
    fun theTimeParameterPicksThePlace() {
        val a = avatar()
        val clock = Clock()
        val poses = LyingPoses(a, clock::nanos)
        val s = Skinner(a)
        poses.select(true, floatArrayOf(2f, 0.5f))
        clock.seconds = 1.0
        poses.apply(s)
        close(deg(20f), s.pose[spine].r)
        poses.select(true, floatArrayOf(2f, 1f))
        s.resetToRest()
        poses.apply(s)
        close(deg(40f), s.pose[spine].r)
        // 値に寝姿勢が無ければ寝ない
        poses.select(true, floatArrayOf(3f, 0f))
        assertEquals(0, poses.value)
    }

    @Test
    fun theCameraGoesToTheEyesOfThePose() {
        val a = avatar()
        val clock = Clock()
        val poses = LyingPoses(a, clock::nanos)
        // 同じ姿勢を Skinner で置いて、両目の高さの真ん中を出す
        val s = Skinner(a)
        s.pose[hips] = Transform(Vec3(0f, 0.2f, 0f), deg(90f), s.pose[hips].s)
        s.update()
        val eyes = (s.globals[a.humanoid[HumanBone.LEFT_EYE]].translation().y + s.globals[a.humanoid[HumanBone.RIGHT_EYE]].translation().y) / 2f
        close(1.5f, poses.cameraEye(1.5f))
        poses.select(true, floatArrayOf(1f, 0f))
        clock.seconds = 0.125
        close((1.5f + eyes) / 2f, poses.cameraEye(1.5f))
        clock.seconds = 0.25
        close(eyes, poses.cameraEye(1.5f))
        assertTrue(eyes < 0.5f, "倒れた目の高さ $eyes")
    }
}
