package net.reiga7953.keshin.skin

import net.reiga7953.keshin.TestAvatars
import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.math.Transform
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.Avatar
import net.reiga7953.keshin.model.ImmobileType
import net.reiga7953.keshin.model.Integration
import net.reiga7953.keshin.model.MultiChild
import net.reiga7953.keshin.model.Permission
import net.reiga7953.keshin.model.PhysBoneVersion
import net.reiga7953.keshin.model.Primitive
import net.reiga7953.keshin.model.Spring
import net.reiga7953.keshin.model.SpringValue
import net.reiga7953.keshin.model.Springs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BodyPartsTest {

    /**
     * 0 Hips・1 Spine・2 Head・6 UpperArm.R・7 Hand.R が Humanoid。3 Hair（Head の子）とその子の 4 HairTip は揺れもの（根は Head、5 Ribbon は除く）。
     * 5 Ribbon は Head の子で揺れものでない。8 Body はメッシュを持つ根、9 Prop は Humanoid の下に無い根。
     * 頂点 0〜8 はそれぞれノード 0〜7・9 にだけ付く。頂点 9 は Head 0.3・Hair 0.7、頂点 10 は Hand.R 0.6・Spine 0.4
     */
    private fun avatar(withSprings: Boolean = true): Avatar {
        val specs = listOf(
            TestAvatars.NodeSpec("Hips", -1, Transform(Vec3(0f, 0.9f, 0f))),
            TestAvatars.NodeSpec("Spine", 0, Transform(Vec3(0f, 0.2f, 0f))),
            TestAvatars.NodeSpec("Head", 1, Transform(Vec3(0f, 0.4f, 0f))),
            TestAvatars.NodeSpec("Hair", 2, Transform(Vec3(0f, 0f, -0.1f))),
            TestAvatars.NodeSpec("HairTip", 3, Transform(Vec3(0f, -0.4f, 0f))),
            TestAvatars.NodeSpec("Ribbon", 2, Transform(Vec3(0.05f, 0.1f, 0f))),
            TestAvatars.NodeSpec("UpperArm.R", 1, Transform(Vec3(-0.2f, 0.2f, 0f))),
            TestAvatars.NodeSpec("Hand.R", 6, Transform(Vec3(0f, -0.7f, 0f))),
            TestAvatars.NodeSpec("Body", -1, Transform.IDENTITY),
            TestAvatars.NodeSpec("Prop", -1, Transform.IDENTITY),
        )
        val positions = floatArrayOf(
            0f, 0.9f, 0f, 0f, 1.1f, 0f, 0f, 1.5f, 0f, 0f, 1.4f, -0.1f, 0f, 1.0f, -0.1f, 0.05f, 1.6f, 0f,
            -0.2f, 1.3f, 0f, -0.2f, 0.6f, 0f, 0f, 0f, 0f, 0f, 0.5f, 0f, -0.2f, 0.3f, 0f,
        )
        val count = positions.size / 3
        val joints = IntArray(count * 4)
        val weights = FloatArray(count * 4)
        for (v in 0 until 9) { joints[v * 4] = v; weights[v * 4] = 1f }
        joints[9 * 4] = 2; joints[9 * 4 + 1] = 3; weights[9 * 4] = 0.3f; weights[9 * 4 + 1] = 0.7f
        joints[10 * 4] = 7; joints[10 * 4 + 1] = 1; weights[10 * 4] = 0.6f; weights[10 * 4 + 1] = 0.4f
        // 三角形の頂点の番号は 3 つずつなので、11 個の頂点の最後に 0 番を足して 12 個にする
        val prim = Primitive(0, positions, FloatArray(count * 3) { if (it % 3 == 2) 1f else 0f }, FloatArray(count * 2), null, null, joints, weights, IntArray(count) { it } + intArrayOf(0), emptyList())
        val built = TestAvatars.build(
            "parts", 1.6f, specs, meshNode = 8, joints = intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 9), primitive = prim,
            humanoid = mapOf(HumanBone.HIPS to 0, HumanBone.SPINE to 1, HumanBone.HEAD to 2, HumanBone.RIGHT_UPPER_ARM to 6, HumanBone.RIGHT_HAND to 7),
        )
        val v = SpringValue(0f, null)
        val hair = Spring(
            name = "hair", version = PhysBoneVersion.V1_0, root = 2, ignore = intArrayOf(5), endpoint = null, multiChild = MultiChild.IGNORE,
            integration = Integration.SIMPLIFIED, pull = v, spring = v, momentum = v, stiffness = v, gravity = v, gravityFalloff = v, immobile = v,
            immobileType = ImmobileType.ALL_MOTION, limit = null, radius = v, allowCollision = Permission.ALL, colliders = IntArray(0),
            stretchMotion = v, maxStretch = v, maxSquish = v, allowGrabbing = Permission.ALL, allowPosing = Permission.ALL, grabMovement = v,
            snapToHand = false, parameter = null, isAnimated = false, resetWhenDisabled = false,
        )
        return Avatar(
            built.meta, built.nodes, built.nodeOrder, built.skins, built.meshes, built.materials, built.images, built.icons,
            built.humanoid, built.gimmick, Springs(if (withSprings) listOf(hair) else emptyList(), emptyList()),
        )
    }

    @Test
    fun partsFollowTheHeaviestBoneUpToTheHumanoidAndSkipSprings() {
        val parts = BodyParts(avatar())
        val h = { b: HumanBone -> b.ordinal }
        assertContentEquals(
            intArrayOf(h(HumanBone.HIPS), h(HumanBone.SPINE), h(HumanBone.HEAD), -1, -1, h(HumanBone.HEAD), h(HumanBone.RIGHT_UPPER_ARM), h(HumanBone.RIGHT_HAND), -1, -1, h(HumanBone.RIGHT_HAND)),
            parts.bones.single(),
        )
        // 胴と頭・腕の付け根だけ（手・揺れもの・Humanoid の下に無いものは除く）
        assertContentEquals(intArrayOf(0, 1, 2, 5, 6), parts.trunk.single())
        // 座った体を測るのは腰だけ
        assertContentEquals(intArrayOf(0), parts.seat.single())
        // 這う体を測るのは部位を持つすべての頂点（手も入る。揺れもの・Humanoid の下に無いものは除く）
        assertContentEquals(intArrayOf(0, 1, 2, 5, 6, 7, 10), parts.body.single())
    }

    /**
     * 揺れものでなくても（VRM のスプリングボーンを読まなかった髪など）、Head から下がった Hair・HairTip は 2 本つながった枝なので部位を持たない。
     * Head の下に 1 本だけ付いた Ribbon は Head のまま
     */
    @Test
    fun hangingChainsWithoutSpringsAreNotBody() {
        val parts = BodyParts(avatar(withSprings = false))
        val h = { b: HumanBone -> b.ordinal }
        assertContentEquals(
            intArrayOf(h(HumanBone.HIPS), h(HumanBone.SPINE), h(HumanBone.HEAD), -1, -1, h(HumanBone.HEAD), h(HumanBone.RIGHT_UPPER_ARM), h(HumanBone.RIGHT_HAND), -1, -1, h(HumanBone.RIGHT_HAND)),
            parts.bones.single(),
        )
    }

    @Test
    fun withoutAHumanoidNothingIsBody() {
        val parts = BodyParts(TestAvatars.rigid())
        assertTrue(parts.bones.single().all { it == -1 })
        assertEquals(0, parts.trunk.single().size)
        assertEquals(0, parts.body.single().size)
    }

    @Test
    fun lowestMeasuresOnlyTheGivenVisibleVertices() {
        val a = avatar()
        val skinned = SkinnedAvatar(a)
        skinned.skinner.update()
        skinned.skinAll()
        val parts = BodyParts(a)
        // 上の向きでは、胴でいちばん低いのは腰の頂点（髪の先・手・地面の物はもっと低いが測らない）
        assertEquals(0.9f, skinned.lowest(parts.trunk, 0f, 1f, 0f), 1e-5f)
        assertEquals(0f, skinned.lowest(arrayOf(IntArray(11) { it }), 0f, 1f, 0f), 1e-5f)
        // 向きの長さはそのまま掛かる（X の向きに 2 倍。いちばん小さいのは右の上腕の頂点）
        assertEquals(-0.4f, skinned.lowest(parts.trunk, 2f, 0f, 0f), 1e-5f)
        skinned.meshVisible[0] = false
        assertTrue(skinned.lowest(parts.trunk, 0f, 1f, 0f).isNaN())
    }
}
