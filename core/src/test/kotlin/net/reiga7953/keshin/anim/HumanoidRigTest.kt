package net.reiga7953.keshin.anim

import net.reiga7953.keshin.TestAvatars
import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.skin.Skinner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HumanoidRigTest {

    private fun close(expected: Vec3, actual: Vec3, eps: Float = 1e-3f) {
        assertTrue((expected - actual).length() < eps, "expected $expected, was $actual")
    }

    private fun dir(rig: HumanoidRig, a: HumanBone, b: HumanBone) = (rig.tposePosition(b)!! - rig.tposePosition(a)!!).normalized()

    @Test
    fun tposeStraightensArmsAndLegs() {
        val avatar = TestAvatars.aPoseHumanoid()
        val rig = HumanoidRig(avatar, Skinner(avatar))
        close(Vec3(1f, 0f, 0f), dir(rig, HumanBone.LEFT_UPPER_ARM, HumanBone.LEFT_LOWER_ARM))
        close(Vec3(1f, 0f, 0f), dir(rig, HumanBone.LEFT_LOWER_ARM, HumanBone.LEFT_HAND))
        close(Vec3(-1f, 0f, 0f), dir(rig, HumanBone.RIGHT_UPPER_ARM, HumanBone.RIGHT_LOWER_ARM))
        close(Vec3(-1f, 0f, 0f), dir(rig, HumanBone.RIGHT_LOWER_ARM, HumanBone.RIGHT_HAND))
        close(Vec3(0f, -1f, 0f), dir(rig, HumanBone.LEFT_UPPER_LEG, HumanBone.LEFT_LOWER_LEG))
        close(Vec3(0f, -1f, 0f), dir(rig, HumanBone.LEFT_LOWER_LEG, HumanBone.LEFT_FOOT))
        close(Vec3(0f, -1f, 0f), dir(rig, HumanBone.RIGHT_LOWER_LEG, HumanBone.RIGHT_FOOT))
        // 長さと、腕・脚より上の骨は変わらない
        assertEquals(0.25f, (rig.tposePosition(HumanBone.LEFT_LOWER_ARM)!! - rig.tposePosition(HumanBone.LEFT_UPPER_ARM)!!).length(), 1e-4f)
        close(rig.restPosition(HumanBone.HEAD)!!, rig.tposePosition(HumanBone.HEAD)!!)
        close(rig.restPosition(HumanBone.LEFT_UPPER_ARM)!!, rig.tposePosition(HumanBone.LEFT_UPPER_ARM)!!)
        // 足はすねについて回るので、つま先は足より前のまま
        assertTrue(rig.tposePosition(HumanBone.LEFT_TOES)!!.z > rig.tposePosition(HumanBone.LEFT_FOOT)!!.z + 0.1f)
    }

    @Test
    fun aTPoseAvatarKeepsItsRestPose() {
        val avatar = TestAvatars.humanoid()
        val skinner = Skinner(avatar)
        val rig = HumanoidRig(avatar, skinner)
        rig.poseNormalized(Array(HumanBone.entries.size) { Quat.IDENTITY })
        for (b in HumanBone.entries) {
            val i = avatar.humanoid[b].takeIf { it >= 0 } ?: continue
            assertTrue(Quat.approxEquals(avatar.nodes[i].rest.r, skinner.pose[i].r), "$b")
        }
    }

    @Test
    fun normalizedRotationsAreModelSpaceRotationsFromTheTPose() {
        val avatar = TestAvatars.aPoseHumanoid()
        val skinner = Skinner(avatar)
        val rig = HumanoidRig(avatar, skinner)
        val world = Array(HumanBone.entries.size) { Quat.axisAngle(Vec3(1f, it.toFloat(), 2f - it), 0.15f * it) }
        rig.poseNormalized(world)
        skinner.update()
        for (b in HumanBone.entries) {
            val i = avatar.humanoid[b].takeIf { it >= 0 } ?: continue
            val expected = (world[b.ordinal] * rig.tposeRotation(b)!!).normalized()
            assertTrue(Quat.approxEquals(expected, skinner.globals[i].rotation(), 1e-3f), "$b: $expected / ${skinner.globals[i].rotation()}")
        }
    }

    @Test
    fun rotatingAboutYBendsTheElbowForward() {
        val avatar = TestAvatars.aPoseHumanoid()
        val skinner = Skinner(avatar)
        val rig = HumanoidRig(avatar, skinner)
        val world = Array(HumanBone.entries.size) { Quat.IDENTITY }
        val down = Quat.axisAngle(Vec3(0f, 0f, 1f), Math.toRadians(-90.0).toFloat())
        world[HumanBone.LEFT_UPPER_ARM.ordinal] = down
        world[HumanBone.LEFT_LOWER_ARM.ordinal] = down * Quat.axisAngle(Vec3(0f, 1f, 0f), Math.toRadians(-90.0).toFloat())
        world[HumanBone.LEFT_HAND.ordinal] = world[HumanBone.LEFT_LOWER_ARM.ordinal]
        rig.poseNormalized(world)
        skinner.update()
        fun pos(b: HumanBone) = skinner.globals[avatar.humanoid[b]].translation()
        close(Vec3(0f, -1f, 0f), (pos(HumanBone.LEFT_LOWER_ARM) - pos(HumanBone.LEFT_UPPER_ARM)).normalized())
        close(Vec3(0f, 0f, 1f), (pos(HumanBone.LEFT_HAND) - pos(HumanBone.LEFT_LOWER_ARM)).normalized())
    }
}
