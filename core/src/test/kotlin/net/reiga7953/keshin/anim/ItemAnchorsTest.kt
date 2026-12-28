package net.reiga7953.keshin.anim

import net.reiga7953.keshin.TestAvatars
import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Transform
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.Avatar
import net.reiga7953.keshin.model.Primitive
import net.reiga7953.keshin.skin.Skinner
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ItemAnchorsTest {
    private fun assertNear(expected: Vec3, out: FloatArray, at: Int) {
        val actual = Vec3(out[at], out[at + 1], out[at + 2])
        assertTrue((expected - actual).length() < 1e-4f, "$expected / $actual")
    }

    /**
     * T ポーズの腕と、手のひらを下に向けた指の付け根（人差し指は前、小指は後ろ）。
     * 右手首は (−0.65, 1.3, 0)、左手首は (0.65, 1.3, 0)
     */
    private fun withFingers(): Avatar {
        val specs = listOf(
            TestAvatars.NodeSpec("Hips", -1, Transform(Vec3(0f, 0.9f, 0f))),
            TestAvatars.NodeSpec("Chest", 0, Transform(Vec3(0f, 0.25f, 0f))),
            TestAvatars.NodeSpec("UpperArm.R", 1, Transform(Vec3(-0.18f, 0.15f, 0f))),
            TestAvatars.NodeSpec("LowerArm.R", 2, Transform(Vec3(-0.25f, 0f, 0f))),
            TestAvatars.NodeSpec("Hand.R", 3, Transform(Vec3(-0.22f, 0f, 0f))),
            TestAvatars.NodeSpec("Index1.R", 4, Transform(Vec3(-0.08f, 0f, 0.025f))),
            TestAvatars.NodeSpec("Middle1.R", 4, Transform(Vec3(-0.085f, 0f, 0f))),
            TestAvatars.NodeSpec("Little1.R", 4, Transform(Vec3(-0.075f, 0f, -0.035f))),
            TestAvatars.NodeSpec("UpperArm.L", 1, Transform(Vec3(0.18f, 0.15f, 0f))),
            TestAvatars.NodeSpec("LowerArm.L", 8, Transform(Vec3(0.25f, 0f, 0f))),
            TestAvatars.NodeSpec("Hand.L", 9, Transform(Vec3(0.22f, 0f, 0f))),
            TestAvatars.NodeSpec("Index1.L", 10, Transform(Vec3(0.08f, 0f, 0.025f))),
            TestAvatars.NodeSpec("Middle1.L", 10, Transform(Vec3(0.085f, 0f, 0f))),
            TestAvatars.NodeSpec("Little1.L", 10, Transform(Vec3(0.075f, 0f, -0.035f))),
            TestAvatars.NodeSpec("Body", -1, Transform.IDENTITY),
        )
        val humanoid = mapOf(
            HumanBone.HIPS to 0, HumanBone.CHEST to 1,
            HumanBone.RIGHT_UPPER_ARM to 2, HumanBone.RIGHT_LOWER_ARM to 3, HumanBone.RIGHT_HAND to 4,
            HumanBone.RIGHT_INDEX_PROXIMAL to 5, HumanBone.RIGHT_MIDDLE_PROXIMAL to 6, HumanBone.RIGHT_LITTLE_PROXIMAL to 7,
            HumanBone.LEFT_UPPER_ARM to 8, HumanBone.LEFT_LOWER_ARM to 9, HumanBone.LEFT_HAND to 10,
            HumanBone.LEFT_INDEX_PROXIMAL to 11, HumanBone.LEFT_MIDDLE_PROXIMAL to 12, HumanBone.LEFT_LITTLE_PROXIMAL to 13,
        )
        val prim = Primitive(0, FloatArray(9), FloatArray(9), FloatArray(6), null, null, null, null, intArrayOf(0, 1, 2), emptyList())
        return TestAvatars.build("fingers", 1.6f, specs, meshNode = 14, joints = IntArray(0), primitive = prim, humanoid = humanoid)
    }

    /** 骨ごとに T ポーズからモデル空間で回した姿勢にして、持ち物の座標を取る */
    private fun anchor(avatar: Avatar, rightHand: Boolean, turns: Map<HumanBone, Quat> = emptyMap()): FloatArray {
        val skinner = Skinner(avatar)
        val rig = HumanoidRig(avatar, skinner)
        if (turns.isNotEmpty()) {
            val world = Array(HumanBone.entries.size) { Quat.IDENTITY }
            for ((b, q) in turns) world[b.ordinal] = q
            rig.poseNormalized(world)
        }
        skinner.update()
        val out = FloatArray(12)
        assertTrue(ItemAnchors(avatar, rig).hand(skinner, rightHand, out))
        return out
    }

    private val width = sqrt(0.005f * 0.005f + 0.06f * 0.06f)

    /** 右手を横へ伸ばし手のひらを下へ向けると、指の向きは −X、親指は前で、x 軸は上（手の甲）。原点は中指の付け根から前へ手の幅の半分 */
    @Test
    fun theRightHandInTheTPose() {
        val out = anchor(withFingers(), rightHand = true)
        assertNear(Vec3(-0.735f, 1.3f, width / 2), out, 0)
        assertNear(Vec3(0f, 1f, 0f), out, 3)
        assertNear(Vec3(0f, 0f, 1f), out, 6)
        assertNear(Vec3(1f, 0f, 0f), out, 9)
    }

    /** 左手も同じ式で、x 軸は d × f（下を向く手のひら側）。左右で軸の向きを鏡にしない（バニラも左右で同じ向き） */
    @Test
    fun theLeftHandUsesTheSameAxes() {
        val out = anchor(withFingers(), rightHand = false)
        assertNear(Vec3(0.735f, 1.3f, width / 2), out, 0)
        assertNear(Vec3(0f, -1f, 0f), out, 3)
        assertNear(Vec3(0f, 0f, 1f), out, 6)
        assertNear(Vec3(-1f, 0f, 0f), out, 9)
    }

    /** 右腕を下ろす（腕全体を +Z のまわりに 90°）と、軸はバニラの腕を下ろしたときと同じ（x: 右、y: 前、z: 上）になる */
    @Test
    fun aLoweredRightArmMatchesTheVanillaAxes() {
        val down = Quat.axisAngle(Vec3(0f, 0f, 1f), (PI / 2).toFloat())
        val arm = listOf(
            HumanBone.RIGHT_UPPER_ARM, HumanBone.RIGHT_LOWER_ARM, HumanBone.RIGHT_HAND,
            HumanBone.RIGHT_INDEX_PROXIMAL, HumanBone.RIGHT_MIDDLE_PROXIMAL, HumanBone.RIGHT_LITTLE_PROXIMAL,
        )
        val out = anchor(withFingers(), rightHand = true, turns = arm.associateWith { down })
        // 肩 (−0.18, 1.3, 0) から (−0.555, 0, w/2) を回した所
        assertNear(Vec3(-0.18f, 1.3f - 0.555f, width / 2), out, 0)
        assertNear(Vec3(-1f, 0f, 0f), out, 3)
        assertNear(Vec3(0f, 0f, 1f), out, 6)
        assertNear(Vec3(0f, 1f, 0f), out, 9)
    }

    /** 指の骨が無ければ、前腕を伸ばした所を指の付け根とし、親指はモデルの前とする */
    @Test
    fun withoutFingersTheForearmDecides() {
        val out = anchor(TestAvatars.humanoid(), rightHand = true)
        val forearm = 0.22f
        assertNear(Vec3(-0.65f - forearm * ItemAnchors.HAND_LENGTH, 1.3f, forearm * ItemAnchors.HAND_WIDTH / 2), out, 0)
        assertNear(Vec3(0f, 1f, 0f), out, 3)
        assertNear(Vec3(0f, 0f, 1f), out, 6)
        assertNear(Vec3(1f, 0f, 0f), out, 9)
    }

    @Test
    fun noHandBoneNoAnchor() {
        val a = TestAvatars.twoBone()
        val skinner = Skinner(a)
        assertFalse(ItemAnchors(a, HumanoidRig(a, skinner)).hand(skinner, true, FloatArray(12)))
        assertFalse(ItemAnchors(a, HumanoidRig(a, skinner)).back(skinner, booleanArrayOf(true), FloatArray(12)))
    }

    /**
     * 胸の後ろに 4 つの頂点。測るのは胸の骨に付き、腕の付け根の間の幅で、腕の付け根（1.3）から胴の上半分（1.1）までの高さにあるものだけ。
     * 腰の骨に付いたもの・幅の外・低すぎるものは、もっと後ろにあっても使わない
     */
    private fun backAvatar(): Avatar {
        val chest = 2
        val hips = 0
        val positions = floatArrayOf(
            0f, 1.2f, -0.12f,
            0f, 1.2f, -0.3f,
            0.5f, 1.2f, -0.2f,
            0f, 1.0f, -0.2f,
        )
        val joints = intArrayOf(chest, 0, 0, 0, hips, 0, 0, 0, chest, 0, 0, 0, chest, 0, 0, 0)
        val weights = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f)
        val prim = Primitive(0, positions, FloatArray(12), FloatArray(8), null, null, joints, weights, intArrayOf(0, 1, 2, 0, 2, 3), emptyList())
        return TestAvatars.humanoid(prim)
    }

    @Test
    fun theBackIsTheRearmostTorsoVertexAtShoulderHeight() {
        val a = backAvatar()
        val skinner = Skinner(a)
        val rig = HumanoidRig(a, skinner)
        skinner.update()
        val out = FloatArray(12)
        assertTrue(ItemAnchors(a, rig).back(skinner, booleanArrayOf(true), out))
        assertNear(Vec3(0f, 1.3f, -0.12f), out, 0)
        assertNear(Vec3(1f, 0f, 0f), out, 3)
        assertNear(Vec3(0f, -1f, 0f), out, 6)
        assertNear(Vec3(0f, 0f, -1f), out, 9)
    }

    /** 胸を前へ 30° 倒すと、原点と軸も胸の骨（高さ 1.15）のまわりで回る */
    @Test
    fun theBackFollowsTheChest() {
        val a = backAvatar()
        val skinner = Skinner(a)
        val rig = HumanoidRig(a, skinner)
        val world = Array(HumanBone.entries.size) { Quat.IDENTITY }
        val deg30 = (PI / 6).toFloat()
        world[HumanBone.CHEST.ordinal] = Quat.axisAngle(Vec3(1f, 0f, 0f), deg30)
        rig.poseNormalized(world)
        skinner.update()
        val out = FloatArray(12)
        assertTrue(ItemAnchors(a, rig).back(skinner, booleanArrayOf(true), out))
        val c = kotlin.math.cos(deg30)
        val s = kotlin.math.sin(deg30)
        assertNear(Vec3(0f, 1.15f + 0.15f * c + 0.12f * s, 0.15f * s - 0.12f * c), out, 0)
        assertNear(Vec3(0f, -c, -s), out, 6)
        assertNear(Vec3(0f, s, -c), out, 9)
    }

    /** 頂点のあるメッシュが見えていなければ、胸の骨から肩幅の 1/4 だけ後ろ。見え方が変わると測り直す */
    @Test
    fun hiddenMeshesDoNotCount() {
        val a = backAvatar()
        val skinner = Skinner(a)
        val anchors = ItemAnchors(a, HumanoidRig(a, skinner))
        skinner.update()
        val out = FloatArray(12)
        assertTrue(anchors.back(skinner, booleanArrayOf(false), out))
        assertNear(Vec3(0f, 1.3f, -0.09f), out, 0)
        assertTrue(anchors.back(skinner, booleanArrayOf(true), out))
        assertNear(Vec3(0f, 1.3f, -0.12f), out, 0)
    }

    private fun assertNear(expected: Vec3, actual: Vec3?) {
        assertTrue(actual != null && (expected - actual).length() < 1e-4f, "$expected / $actual")
    }

    /**
     * 拳の穴の真ん中は、中指の付け根（中・先の関節が無いので 3 つとも付け根）と、手首と中指の付け根の真ん中の平均（中指の付け根から手首へ 1/8 の所）。
     * 腕を下ろせば一緒に動く。柄のずらしは、持ち物の絵の (0.2, 0.2) の厚みの真ん中をそこへ重ねる
     */
    @Test
    fun theHandleGoesThroughTheFist() {
        val a = withFingers()
        val skinner = Skinner(a)
        val anchors = ItemAnchors(a, HumanoidRig(a, skinner))
        skinner.update()
        assertNear(Vec3(-0.735f + 0.085f / 8f, 1.3f, 0f), anchors.fist(skinner, true))
        assertNear(Vec3(0.735f - 0.085f / 8f, 1.3f, 0f), anchors.fist(skinner, false))
        val sprite = net.reiga7953.keshin.math.Mat4.fromTRS(Vec3(0.1f, 0.2f, 0.3f), Quat.axisAngle(Vec3(0f, 1f, 0f), 0.7f), Vec3(0.5f, 0.5f, 0.5f))
        val shift = anchors.handleShift(skinner, true, sprite, 0.2f)!!
        assertNear(Vec3(-0.735f + 0.085f / 8f, 1.3f, 0f), sprite.transformPoint(Vec3(0.2f, 0.2f, 0.5f)) + shift)

        val down = Quat.axisAngle(Vec3(0f, 0f, 1f), (PI / 2).toFloat())
        val world = Array(HumanBone.entries.size) { Quat.IDENTITY }
        for (b in listOf(HumanBone.RIGHT_UPPER_ARM, HumanBone.RIGHT_LOWER_ARM, HumanBone.RIGHT_HAND, HumanBone.RIGHT_INDEX_PROXIMAL, HumanBone.RIGHT_MIDDLE_PROXIMAL, HumanBone.RIGHT_LITTLE_PROXIMAL)) {
            world[b.ordinal] = down
        }
        val lowered = Skinner(a)
        val rig = HumanoidRig(a, lowered)
        rig.poseNormalized(world)
        lowered.update()
        assertNear(Vec3(-0.18f, 1.3f - 0.555f + 0.085f / 8f, 0f), ItemAnchors(a, rig).fist(lowered, true))
    }

    /** 指の骨が無ければ、手首から前腕の向きに前腕の長さの HAND_LENGTH 倍の所 */
    @Test
    fun withoutFingersTheFistIsAlongTheForearm() {
        val a = TestAvatars.humanoid()
        val skinner = Skinner(a)
        val anchors = ItemAnchors(a, HumanoidRig(a, skinner))
        skinner.update()
        assertNear(Vec3(-0.65f - 0.22f * ItemAnchors.HAND_LENGTH, 1.3f, 0f), anchors.fist(skinner, true))
    }

    /**
     * 突き出す持ち直しでは、持ち物の握る点が拳の穴の真ん中へ来て、握る点から先への向きが渡した向き（体の芯の向きと、T ポーズの指の向き）になる。
     * 持ち物の点は、手の座標を倍率で大きくした空間で持ち直しを掛け、手の座標からモデル空間へ戻して確かめる
     */
    @Test
    fun aThrustItemPointsTheGivenWayFromTheFist() {
        val a = withFingers()
        val skinner = Skinner(a)
        val anchors = ItemAnchors(a, HumanoidRig(a, skinner))
        skinner.update()
        val grip = Vec3(0.1f, -1.6f, 0.2f)
        val tip = Vec3(0.3f, 0.4f, -0.1f)
        val scale = 0.8f
        val up = anchors.bodyAxis(skinner)!!
        for ((right, along) in listOf(true to up, false to up, true to Vec3(-1f, 0f, 0f), false to Vec3(1f, 0f, 0f))) {
            val out = FloatArray(12)
            assertTrue(anchors.hand(skinner, right, out))
            val thrust = anchors.thrust(skinner, right, scale, grip, tip, along)!!
            fun model(p: Vec3): Vec3 {
                val q = thrust.transformPoint(p) * scale
                return Vec3(out[0] + out[3] * q.x + out[6] * q.y + out[9] * q.z, out[1] + out[4] * q.x + out[7] * q.y + out[10] * q.z, out[2] + out[5] * q.x + out[8] * q.y + out[11] * q.z)
            }
            assertNear(anchors.fist(skinner, right)!!, model(grip))
            assertNear(along, (model(tip) - model(grip)).normalized())
        }
    }

    /** 体の芯の向きは腰の骨から頭の骨へ（この骨組みには頭と首が無いので胸へ。T ポーズなら真上） */
    @Test
    fun theBodyAxisRunsFromTheHipsToTheHead() {
        val a = withFingers()
        val skinner = Skinner(a)
        val anchors = ItemAnchors(a, HumanoidRig(a, skinner))
        skinner.update()
        assertNear(Vec3(0f, 1f, 0f), anchors.bodyAxis(skinner))
    }
}
