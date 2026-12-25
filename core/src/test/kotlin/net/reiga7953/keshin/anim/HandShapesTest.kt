package net.reiga7953.keshin.anim

import net.reiga7953.keshin.TestAvatars
import net.reiga7953.keshin.avatar.AvatarDriver
import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Transform
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.Avatar
import net.reiga7953.keshin.model.AvatarMotion
import net.reiga7953.keshin.model.AvatarMotions
import net.reiga7953.keshin.model.Primitive
import net.reiga7953.keshin.skin.Skinner
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HandShapesTest {
    private val z = Vec3(0f, 0f, 1f)

    private fun deg(d: Float) = Quat.axisAngle(z, (d * PI / 180).toFloat())

    private fun close(expected: Quat, actual: Quat?) = assertTrue(actual != null && Quat.approxEquals(expected, actual), "$expected と $actual")

    /** 腕と人差し指（左は 2 節、右は 1 節）だけの人型。指の初期姿勢の回転はどれも 0 */
    private fun avatar(motions: List<AvatarMotion>): Avatar {
        val specs = listOf(
            TestAvatars.NodeSpec("Hips", -1, Transform(Vec3(0f, 0.9f, 0f))),
            TestAvatars.NodeSpec("Chest", 0, Transform(Vec3(0f, 0.4f, 0f))),
            TestAvatars.NodeSpec("UpperArm.L", 1, Transform(Vec3(0.18f, 0.1f, 0f))),
            TestAvatars.NodeSpec("LowerArm.L", 2, Transform(Vec3(0.25f, 0f, 0f))),
            TestAvatars.NodeSpec("Hand.L", 3, Transform(Vec3(0.22f, 0f, 0f))),
            TestAvatars.NodeSpec("Index1.L", 4, Transform(Vec3(0.05f, 0f, 0f))),
            TestAvatars.NodeSpec("Index2.L", 5, Transform(Vec3(0.03f, 0f, 0f))),
            TestAvatars.NodeSpec("UpperArm.R", 1, Transform(Vec3(-0.18f, 0.1f, 0f))),
            TestAvatars.NodeSpec("LowerArm.R", 7, Transform(Vec3(-0.25f, 0f, 0f))),
            TestAvatars.NodeSpec("Hand.R", 8, Transform(Vec3(-0.22f, 0f, 0f))),
            TestAvatars.NodeSpec("Index1.R", 9, Transform(Vec3(-0.05f, 0f, 0f))),
            TestAvatars.NodeSpec("Body", -1, Transform.IDENTITY),
        )
        val humanoid = mapOf(
            HumanBone.HIPS to 0, HumanBone.CHEST to 1,
            HumanBone.LEFT_UPPER_ARM to 2, HumanBone.LEFT_LOWER_ARM to 3, HumanBone.LEFT_HAND to 4,
            HumanBone.LEFT_INDEX_PROXIMAL to 5, HumanBone.LEFT_INDEX_INTERMEDIATE to 6,
            HumanBone.RIGHT_UPPER_ARM to 7, HumanBone.RIGHT_LOWER_ARM to 8, HumanBone.RIGHT_HAND to 9,
            HumanBone.RIGHT_INDEX_PROXIMAL to 10,
        )
        val prim = Primitive(0, FloatArray(9), FloatArray(9), FloatArray(6), null, null, null, null, intArrayOf(0, 1, 2), emptyList())
        val a = TestAvatars.build("hands", 1.6f, specs, meshNode = 11, joints = IntArray(0), primitive = prim, humanoid = humanoid)
        return Avatar(a.meta, a.nodes, a.nodeOrder, a.skins, a.meshes, a.materials, a.images, a.icons, a.humanoid, a.gimmick, a.springs, a.constraints, AvatarMotions(30, motions))
    }

    private fun shape(name: String, vararg bones: Pair<HumanBone, Quat>): AvatarMotion {
        val rotations = arrayOfNulls<FloatArray>(HumanBone.entries.size)
        for ((b, q) in bones) rotations[b.ordinal] = floatArrayOf(q.x, q.y, q.z, q.w)
        return AvatarMotion(name, 1, false, rotations, null)
    }

    private val shapes = listOf(
        shape("hand.left.1", HumanBone.LEFT_INDEX_PROXIMAL to deg(60f), HumanBone.LEFT_INDEX_INTERMEDIATE to deg(30f)),
        shape("hand.left.2", HumanBone.LEFT_INDEX_PROXIMAL to deg(-20f)),
        shape("hand.right.1", HumanBone.RIGHT_INDEX_PROXIMAL to deg(-60f)),
    )

    private class Clock(var seconds: Double = 0.0) {
        fun nanos(): Long = (seconds * 1e9).toLong()
    }

    @Test
    fun avatarsWithoutHandShapesAreLeftAlone() {
        val a = TestAvatars.humanoid()
        val s = Skinner(a)
        val hands = HandShapes(a, HumanoidRig(a, s), null)
        assertTrue(hands.isEmpty)
        hands.set(3, 3)
        s.pose[7] = Transform(s.pose[7].t, deg(10f), s.pose[7].s)
        hands.apply(s)
        close(deg(10f), s.pose[7].r)
        assertNull(hands.firstPersonFingers(true))
    }

    @Test
    fun aGestureFadesIntoItsHandShapeInATenthOfASecond() {
        val a = avatar(shapes)
        val s = Skinner(a)
        val clock = Clock()
        val hands = HandShapes(a, HumanoidRig(a, s), null, clock::nanos)
        hands.apply(s)
        // ジェスチャー 0 の手の形は無いので、指は体のモーションのまま
        close(Quat.IDENTITY, s.pose[5].r)
        hands.set(1, 0)
        clock.seconds = 0.05
        s.resetToRest()
        hands.apply(s)
        close(deg(30f), s.pose[5].r)
        close(deg(15f), s.pose[6].r)
        clock.seconds = 0.1
        s.resetToRest()
        hands.apply(s)
        close(deg(60f), s.pose[5].r)
        close(deg(30f), s.pose[6].r)
        // 右手はジェスチャー 0 のまま
        close(Quat.IDENTITY, s.pose[10].r)
    }

    @Test
    fun bonesTheShapeDoesNotWriteGoBackToTheMotion() {
        val a = avatar(shapes)
        val s = Skinner(a)
        val clock = Clock()
        val hands = HandShapes(a, HumanoidRig(a, s), null, clock::nanos)
        hands.set(1, 1)
        hands.apply(s)
        close(deg(60f), s.pose[5].r)
        close(deg(-60f), s.pose[10].r)
        hands.set(2, 1)
        clock.seconds = 0.2
        s.resetToRest()
        s.pose[6] = Transform(s.pose[6].t, deg(5f), s.pose[6].s)
        hands.apply(s)
        close(deg(-20f), s.pose[5].r)
        close(deg(5f), s.pose[6].r)
        close(deg(-60f), s.pose[10].r)
    }

    /** 一人称の腕には、同じ寄せ方で T ポーズを基準にした回転を渡す。一人称ではジェスチャー 0 もグー（ジェスチャー 1）にする */
    @Test
    fun theFirstPersonArmGetsTheSameFadeInTPoseSpace() {
        val a = avatar(shapes)
        val s = Skinner(a)
        val rig = HumanoidRig(a, s)
        val clock = Clock()
        val hands = HandShapes(a, rig, null, clock::nanos)
        val fist = AvatarMotionTrack.of(shapes[0], 30, MotionSlot.IDLE, rig).rotation(HumanBone.LEFT_INDEX_PROXIMAL, 0f)!!
        val open = AvatarMotionTrack.of(shapes[1], 30, MotionSlot.IDLE, rig).rotation(HumanBone.LEFT_INDEX_PROXIMAL, 0f)!!
        // ジェスチャー 0 はグー
        close(fist, assertNotNull(hands.firstPersonFingers(false))[HumanBone.LEFT_INDEX_PROXIMAL.ordinal])
        hands.set(2, 0)
        clock.seconds = 0.05
        close(Quat.slerp(fist, open, 0.5f), hands.firstPersonFingers(false)!![HumanBone.LEFT_INDEX_PROXIMAL.ordinal])
        clock.seconds = 1.0
        val left = hands.firstPersonFingers(false)!!
        close(open, left[HumanBone.LEFT_INDEX_PROXIMAL.ordinal])
        assertNull(left[HumanBone.RIGHT_INDEX_PROXIMAL.ordinal])
        // ジェスチャー 0 へ戻すと、またグーへ寄せる。途中で変えると、そのときの回転から寄せる
        hands.set(0, 0)
        close(open, hands.firstPersonFingers(false)!![HumanBone.LEFT_INDEX_PROXIMAL.ordinal])
        clock.seconds = 1.05
        val half = Quat.slerp(open, fist, 0.5f)
        close(half, hands.firstPersonFingers(false)!![HumanBone.LEFT_INDEX_PROXIMAL.ordinal])
        hands.set(2, 0)
        clock.seconds = 1.1
        close(Quat.slerp(half, open, 0.5f), hands.firstPersonFingers(false)!![HumanBone.LEFT_INDEX_PROXIMAL.ordinal])
        // 三人称のジェスチャー 0 はグーにしない（手の形が無いので体のモーションのまま）
        hands.set(0, 0)
        clock.seconds = 2.0
        s.resetToRest()
        hands.apply(s)
        close(Quat.IDENTITY, s.pose[5].r)
    }

    /** 叩くときに握る指は、その手のグーの手の形。グーの手の形が無い手は null で、ジェスチャー 0 の指も待機のモーションのまま */
    @Test
    fun theFirstPersonFistIsTheFistShapeOfThatHand() {
        val a = avatar(shapes)
        val s = Skinner(a)
        val rig = HumanoidRig(a, s)
        val hands = HandShapes(a, rig, null)
        val left = assertNotNull(hands.firstPersonFist(false))
        close(AvatarMotionTrack.of(shapes[0], 30, MotionSlot.IDLE, rig).rotation(HumanBone.LEFT_INDEX_INTERMEDIATE, 0f)!!, left[HumanBone.LEFT_INDEX_INTERMEDIATE.ordinal])
        val right = assertNotNull(hands.firstPersonFist(true))
        close(AvatarMotionTrack.of(shapes[2], 30, MotionSlot.IDLE, rig).rotation(HumanBone.RIGHT_INDEX_PROXIMAL, 0f)!!, right[HumanBone.RIGHT_INDEX_PROXIMAL.ordinal])
        assertNull(right[HumanBone.LEFT_INDEX_PROXIMAL.ordinal])

        val noFist = HandShapes(avatar(listOf(shapes[1])), rig, null)
        assertNull(noFist.firstPersonFist(false))
        close(Quat.IDENTITY, assertNotNull(noFist.firstPersonFingers(false))[HumanBone.LEFT_INDEX_PROXIMAL.ordinal])
    }

    @Test
    fun theDriverKeepsTheGestureEvenWithoutTheParameter() {
        val driver = AvatarDriver(avatar(shapes))
        driver.setGesture(3)
        assertEquals(3, driver.gesture)
        assertEquals(3, driver.hands.rightGesture)
        driver.setGesture(9)
        assertEquals(7, driver.gesture)
    }

    /** 持ち物を持つ手は、ジェスチャーなしならグーの手の形へ寄せる。ジェスチャーの値は変えず、選んだジェスチャーがあればそちらを出す */
    @Test
    fun aHoldingHandMakesAFistOnlyWithoutAGesture() {
        val a = avatar(shapes)
        val s = Skinner(a)
        val clock = Clock()
        val hands = HandShapes(a, HumanoidRig(a, s), null, clock::nanos)
        hands.apply(s)
        hands.setHolding(leftHolding = true, rightHolding = false)
        clock.seconds = 0.05
        s.resetToRest()
        hands.apply(s)
        close(deg(30f), s.pose[5].r)
        assertEquals(0, hands.leftGesture)
        clock.seconds = 0.2
        s.resetToRest()
        hands.apply(s)
        close(deg(60f), s.pose[5].r)
        // 選んだジェスチャーは持ち物より先
        hands.set(2, 0)
        clock.seconds = 0.5
        s.resetToRest()
        hands.apply(s)
        close(deg(-20f), s.pose[5].r)
        // ジェスチャーを戻すと、また握る
        hands.set(0, 0)
        clock.seconds = 1.0
        s.resetToRest()
        hands.apply(s)
        close(deg(60f), s.pose[5].r)
        // 離すと、指は体のモーションのまま
        hands.setHolding(leftHolding = false, rightHolding = false)
        clock.seconds = 2.0
        s.resetToRest()
        hands.apply(s)
        close(Quat.IDENTITY, s.pose[5].r)
        // 右手はグーの手の形を持つが、持っていないので変えない
        close(Quat.IDENTITY, s.pose[10].r)
    }
}
