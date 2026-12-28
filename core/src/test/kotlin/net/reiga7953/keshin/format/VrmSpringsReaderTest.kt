package net.reiga7953.keshin.format

import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.VrmColliderShape
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** springs.json の VRM のスプリングボーン（vrmSprings・vrmColliders） */
class VrmSpringsReaderTest {
    /** [TestKeshin] のノードの親子: 1 Root → 2 Hips → 3 Spine → 4 Head → 0 Hat、3 Spine → 5 LeftUpperArm → 6 LeftLowerArm → 7 LeftHand */
    private fun TestKeshin.withVrm() {
        springs!!["vrmSprings"] = arr(
            obj(
                "name" to "Hat", "center" to "3-Spine",
                "joints" to arr(
                    obj("node" to "4-Head", "hitRadius" to 0.02f, "stiffness" to 4f, "gravityPower" to 0.5f, "gravityDir" to arr(0, 0, -1), "dragForce" to 0.7f),
                    obj("node" to "0-Hat"),
                ),
                "colliders" to arr(1),
            ),
            obj(
                "joints" to arr(
                    obj("node" to "5-LeftUpperArm"),
                    obj("node" to "7-LeftHand", "tail" to arr(0.07f, 0, 0)),
                ),
            ),
        )
        springs!!["vrmColliders"] = arr(
            obj("node" to "4-Head", "shape" to "sphere", "offset" to arr(0, 0.07f, 0), "radius" to 0.09f),
            obj("node" to "3-Spine", "shape" to "capsule", "offset" to arr(0, 0, 0), "tail" to arr(0, 0.2f, 0), "radius" to 0.1f),
        )
    }

    /** 値はそのまま読み、省いた欄は VRM の既定値（hitRadius 0・stiffness 1・gravityPower 0・gravityDir 下・dragForce 0.5）にする */
    @Test
    fun readsTheSpringsAndColliders() {
        val s = KeshinReader.read(TestKeshin().apply { withVrm() }.build()).springs
        val (hat, arm) = s.vrmSprings
        assertEquals("Hat", hat.name)
        assertEquals(3, hat.center)
        assertContentEquals(intArrayOf(1), hat.colliders)
        val head = hat.joints[0]
        assertEquals(4, head.node)
        assertEquals(0.02f, head.hitRadius)
        assertEquals(4f, head.stiffness)
        assertEquals(0.5f, head.gravityPower)
        assertEquals(Vec3(0f, 0f, -1f), head.gravityDir)
        assertEquals(0.7f, head.dragForce)
        assertNull(head.tail)
        assertEquals(0, hat.joints[1].node)
        assertEquals("", arm.name)
        assertEquals(-1, arm.center)
        assertEquals(0, arm.colliders.size)
        val upper = arm.joints[0]
        assertEquals(0f, upper.hitRadius)
        assertEquals(1f, upper.stiffness)
        assertEquals(0f, upper.gravityPower)
        assertEquals(Vec3(0f, -1f, 0f), upper.gravityDir)
        assertEquals(0.5f, upper.dragForce)
        assertEquals(Vec3(0.07f, 0f, 0f), arm.joints[1].tail)
        val (sphere, capsule) = s.vrmColliders
        assertEquals(4, sphere.node)
        assertEquals(VrmColliderShape.SPHERE, sphere.shape)
        assertEquals(Vec3(0f, 0.07f, 0f), sphere.offset)
        assertEquals(0.09f, sphere.radius)
        assertEquals(VrmColliderShape.CAPSULE, capsule.shape)
        assertEquals(Vec3(0f, 0.2f, 0f), capsule.tail)
    }

    @Test
    fun rejectsBrokenChains() {
        val joints = { k: TestKeshin, i: Int -> k.springs.a("vrmSprings").at(i).a("joints") }
        assertRejects("に回る関節がありません") { withVrm(); joints(this, 0).removeAt(1) }
        assertRejects("が、1 つ前の関節の子孫ではありません") { withVrm(); joints(this, 1).at(1)["node"] = "10-RightHand" }
        assertRejects("のノードが、ほかの関節と重なっています") { withVrm(); joints(this, 1).at(0)["node"] = "4-Head"; joints(this, 1).at(1)["node"] = "0-Hat" }
        assertRejects("は最後の関節にだけ付けられます") { withVrm(); joints(this, 0).at(0)["tail"] = arr(0, 1, 0) }
        assertRejects("が、最初の関節かその祖先ではありません") { withVrm(); springs.a("vrmSprings").at(0)["center"] = "7-LeftHand" }
        assertRejects("dragForce が範囲外です") { withVrm(); joints(this, 0).at(0)["dragForce"] = 1.5f }
        assertRejects("colliders[0] の番号 2 が範囲外です") { withVrm(); springs.a("vrmSprings").at(0)["colliders"] = arr(2) }
        assertRejects("shape の値 \"plane\" は使えません") { withVrm(); springs.a("vrmColliders").at(0)["shape"] = "plane" }
    }

    /** 関節が 1 つでも、tail があれば回る（0.x の子の無い根元） */
    @Test
    fun readsASingleJointWithATail() {
        val s = KeshinReader.read(TestKeshin().apply { withVrm(); springs.a("vrmSprings").at(1).a("joints").removeAt(0) }.build()).springs
        val single = s.vrmSprings[1].joints.single()
        assertEquals(7, single.node)
        assertEquals(Vec3(0.07f, 0f, 0f), single.tail)
    }
}
