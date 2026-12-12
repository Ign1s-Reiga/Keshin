package net.reiga7953.keshin.anim

import net.reiga7953.keshin.TestAvatars
import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.AvatarMotion
import net.reiga7953.keshin.model.AvatarMotions
import net.reiga7953.keshin.skin.Skinner
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class AvatarMotionTrackTest {
    /** 2 つの回転の差の角度（ラジアン） */
    private fun angle(a: Quat, b: Quat): Float = 2f * acos(abs(a.x * b.x + a.y * b.y + a.z * b.z + a.w * b.w).coerceAtMost(1f))

    private fun floats(q: Quat) = floatArrayOf(q.x, q.y, q.z, q.w)

    /**
     * 書き出したときの骨のローカルの姿勢に、そのまま戻る。A ポーズで、骨の軸がばらばらで、
     * 間に Humanoid でないノードがあり、UpperChest などの無いアバターで確かめる
     */
    @Test
    fun playsBackTheLocalPoseItWasTakenFrom() {
        val avatar = TestAvatars.aPoseHumanoid()
        val skinner = Skinner(avatar)
        val rig = HumanoidRig(avatar, skinner)
        val rnd = Random(3)
        val rotations = arrayOfNulls<FloatArray>(HumanBone.entries.size)
        val expected = HashMap<Int, Quat>()
        for (b in HumanBone.entries) {
            val node = avatar.humanoid[b]
            if (node < 0) continue
            val axis = Vec3(rnd.nextFloat() - 0.5f, rnd.nextFloat() - 0.5f, rnd.nextFloat() - 0.5f).normalized()
            val q = (avatar.nodes[node].rest.r * Quat.axisAngle(axis, rnd.nextFloat() * 0.8f)).normalized()
            rotations[b.ordinal] = floats(q)
            expected[node] = q
        }
        val hipsNode = avatar.humanoid[HumanBone.HIPS]
        val hips = avatar.nodes[hipsNode].rest.t + Vec3(0.01f, -0.05f, 0.02f)
        val idle = AvatarMotion("idle", 1, false, rotations, floatArrayOf(hips.x, hips.y, hips.z))
        val player = MotionPlayer(skinner, rig, MotionLibrary.builtIn.withAvatar(AvatarMotions(30, listOf(idle)), rig))
        player.update(MotionInput(), 1f / 60f)
        for ((node, q) in expected) assertTrue(angle(skinner.pose[node].r, q) < 1e-3f, "node $node: ${skinner.pose[node].r} / $q")
        val t = skinner.pose[hipsNode].t
        assertEquals(hips.x, t.x, 1e-5f)
        assertEquals(hips.y, t.y, 1e-5f)
        assertEquals(hips.z, t.z, 1e-5f)
    }

    @Test
    fun cyclesRunAtTheirOwnSpeedAndJoinTheLastFrameToTheFirst() {
        val avatar = TestAvatars.humanoid()
        val rig = HumanoidRig(avatar, Skinner(avatar))
        val rest = avatar.nodes[avatar.humanoid[HumanBone.LEFT_LOWER_LEG]].rest.r
        val bent = (rest * Quat.axisAngle(Vec3(1f, 0f, 0f), (PI / 2).toFloat())).normalized()
        val rotations = arrayOfNulls<FloatArray>(HumanBone.entries.size)
        rotations[HumanBone.LEFT_LOWER_LEG.ordinal] = floats(rest) + floats(bent)

        // 2 フレームを 2 fps で、1 周期 1 秒
        val walk = AvatarMotionTrack.of(AvatarMotion("walk", 2, false, rotations, null), 2, MotionSlot.WALK, rig)
        assertTrue(walk.cycle)
        assertEquals(1f / MotionSlot.WALK.cyclesPerSecond, walk.cadence, 1e-5f)
        assertEquals(1.824f, MotionSlot.WALK.cyclesPerSecond, 1e-3f)
        val start = walk.rotation(HumanBone.LEFT_LOWER_LEG, 0f)!!
        fun knee(t: Float) = angle(walk.rotation(HumanBone.LEFT_LOWER_LEG, t)!!, start)
        assertEquals((PI / 4).toFloat(), knee(0.25f), 1e-3f)
        assertEquals((PI / 2).toFloat(), knee(0.5f), 1e-3f)
        assertEquals((PI / 4).toFloat(), knee(0.75f), 1e-3f)
        assertEquals(0f, knee(1f), 1e-3f)
        // 書いていない骨は親と同じ向き。アバターに無い骨は null
        assertTrue(angle(walk.rotation(HumanBone.LEFT_FOOT, 0.3f)!!, Quat.IDENTITY) < 1e-4f)
        assertNull(walk.rotation(HumanBone.UPPER_CHEST, 0f))
        assertFalse(walk.hips(0f, FloatArray(3)))

        // 繰り返さないものは (frames − 1) ÷ fps 秒で最後のフレームに止まる
        val jump = AvatarMotionTrack.of(AvatarMotion("jump", 2, false, rotations, null), 2, MotionSlot.JUMP, rig)
        assertFalse(jump.cycle)
        assertFalse(jump.loop)
        assertEquals(0.5f, jump.length)
        assertEquals((PI / 2).toFloat(), angle(jump.rotation(HumanBone.LEFT_LOWER_LEG, 3f)!!, start), 1e-3f)
        // 繰り返すものは frames ÷ fps 秒ごと
        val idle = AvatarMotionTrack.of(AvatarMotion("idle", 2, true, rotations, null), 2, MotionSlot.IDLE, rig)
        assertTrue(idle.loop)
        assertEquals(1f, idle.length)
        assertEquals((PI / 4).toFloat(), angle(idle.rotation(HumanBone.LEFT_LOWER_LEG, 0.75f)!!, start), 1e-3f)
    }

    @Test
    fun statesTheAvatarDoesNotHaveUseTheBundledMotions() {
        val avatar = TestAvatars.humanoid()
        val rig = HumanoidRig(avatar, Skinner(avatar))
        val walk = AvatarMotion("walk", 1, false, arrayOfNulls(HumanBone.entries.size), null)
        val lib = MotionLibrary.builtIn.withAvatar(AvatarMotions(30, listOf(walk)), rig)
        assertTrue(lib[MotionSlot.WALK] is AvatarMotionTrack)
        assertSame(MotionLibrary.builtIn[MotionSlot.IDLE], lib[MotionSlot.IDLE])
        assertNull(lib[MotionSlot.FLY])
        assertSame(MotionLibrary.builtIn, MotionLibrary.builtIn.withAvatar(AvatarMotions.EMPTY, rig))
    }

    /** アバターの歩き・走り・しゃがみ歩きは、書き出したときの長さによらず、同梱のモーションと同じ歩調で進む */
    @Test
    fun avatarCyclesStepAtTheBundledPace() {
        val avatar = TestAvatars.humanoid()
        val rig = HumanoidRig(avatar, Skinner(avatar))
        val none = arrayOfNulls<FloatArray>(HumanBone.entries.size)
        // 42 フレーム（30 fps で 1.4 秒）と 20 フレームと 45 フレームの周期
        val motions = AvatarMotions(30, listOf(AvatarMotion("walk", 42, false, none, null), AvatarMotion("run", 20, false, none, null), AvatarMotion("crouchWalk", 45, false, none, null)))
        val lib = MotionLibrary.builtIn.withAvatar(motions, rig)
        for (s in listOf(MotionSlot.WALK, MotionSlot.RUN, MotionSlot.CROUCH_WALK)) {
            assertTrue(lib[s] is AvatarMotionTrack)
            assertEquals(MotionLibrary.builtIn[s]!!.cadence, lib[s]!!.cadence, 1e-6f, "$s")
        }
        assertEquals(0.7f, lib[MotionSlot.WALK]!!.cadence, 1e-6f)
        assertEquals(0.7f, lib[MotionSlot.RUN]!!.cadence, 1e-6f)
        assertEquals(1.8f, lib[MotionSlot.CROUCH_WALK]!!.cadence, 1e-6f)
    }
}
