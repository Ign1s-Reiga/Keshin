package net.reiga7953.keshin.format

import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.ConstraintType
import net.reiga7953.keshin.model.Constraints
import net.reiga7953.keshin.model.WorldUp
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** constraints.json */
class ConstraintsReaderTest {
    private fun TestKeshin.constraint(i: Int) = constraints.a("constraints").at(i)

    @Test
    fun readsConstraints() = checkConstraints(KeshinReader.read(TestKeshin().build()).constraints)

    /** [TestKeshin] の constraints.json を読んだ値。C# が書いた見本にも使う */
    fun checkConstraints(c: Constraints) {
        val (hat, head) = c.list
        assertEquals("Hat", hat.name)
        assertEquals(ConstraintType.PARENT, hat.type)
        assertEquals(0, hat.node)
        assertEquals(0.5f, hat.weight)
        assertContentEquals(booleanArrayOf(true, true, true), hat.positionAxes)
        assertContentEquals(booleanArrayOf(true, false, true), hat.rotationAxes)
        assertEquals(Vec3(0f, 0.1f, 0f), hat.restPosition)
        assertEquals(Quat.IDENTITY, hat.restRotation)
        val s = hat.sources.single()
        assertEquals(7, s.node)
        assertEquals(1f, s.weight)
        assertEquals(Vec3(0f, 0.05f, 0f), s.position)
        assertTrue(Quat.approxEquals(Quat(0f, 0f, 0.70710677f, 0.70710677f), s.rotation))

        assertEquals(ConstraintType.LOOK_AT, head.type)
        assertEquals(4, head.node)
        assertEquals(listOf(10, 7), head.sources.map { it.node })
        assertEquals(listOf(0.25f, 0.75f), head.sources.map { it.weight })
        assertEquals(Quat.IDENTITY, head.sources[0].rotation)
        assertEquals(15f, head.roll)
        assertEquals(3, head.upNode)
        assertEquals(Quat.IDENTITY, head.rotationOffset)
    }

    @Test
    fun readsAimAndFillsInWhatIsLeftOut() {
        val k = TestKeshin().apply {
            constraints = obj(
                "constraints" to arr(
                    obj(
                        "name" to "Aim", "type" to "aim", "node" to "4-Head", "weight" to 1, "sources" to arr(obj("node" to "7-LeftHand", "weight" to 1)),
                        "axes" to arr(false, false, true), "aim" to arr(0, 1, 0), "worldUp" to "nodeRotation", "worldUpVector" to arr(1, 0, 0), "upNode" to "3-Spine",
                    ),
                    obj("name" to "Scale", "type" to "scale", "node" to "0-Hat", "weight" to 1, "sources" to arr(obj("node" to "4-Head", "weight" to 1))),
                    obj(
                        "name" to "Move", "type" to "position", "node" to "0-Hat", "weight" to 0, "sources" to arr(obj("node" to "4-Head", "weight" to 0)), "offset" to arr(0, 0, 1),
                        "localSpace" to true, "smoothing" to 0.5,
                    ),
                    obj("name" to "Stay", "type" to "parent", "node" to "0-Hat", "owner" to "4-Head", "weight" to 1, "sources" to arr(), "freezeToWorld" to true),
                ),
            )
        }
        val (aim, scale, move, stay) = KeshinReader.read(k.build()).constraints.list
        assertEquals(ConstraintType.AIM, aim.type)
        assertContentEquals(booleanArrayOf(false, false, true), aim.rotationAxes)
        assertEquals(Vec3(0f, 1f, 0f), aim.aimAxis)
        assertEquals(Vec3.UP, aim.upAxis)
        assertEquals(WorldUp.NODE_ROTATION, aim.worldUp)
        assertEquals(Vec3(1f, 0f, 0f), aim.worldUpVector)
        assertEquals(3, aim.upNode)
        assertEquals(Vec3.ONE, scale.restScale)
        assertEquals(Vec3.ONE, scale.scaleOffset)
        assertEquals(-1, scale.upNode)
        assertEquals(false, scale.localSpace)
        assertEquals(0f, scale.smoothing)
        assertEquals(0f, move.weight)
        assertEquals(Vec3(0f, 0f, 1f), move.positionOffset)
        assertEquals(true, move.localSpace)
        assertEquals(0.5f, move.smoothing)
        assertEquals(false, move.freezeToWorld)
        assertEquals(true, stay.freezeToWorld)
        assertEquals(0, stay.sources.size)
        assertEquals(0, move.owner)
        assertEquals(4, stay.owner)
    }

    @Test
    fun noFileMeansNoConstraints() {
        assertSame(Constraints.EMPTY, KeshinReader.read(TestKeshin().apply { constraints = null }.build()).constraints)
    }

    @Test
    fun rejectsBrokenConstraints() {
        assertRejects("type の値 \"follow\" は使えません") { constraint(0)["type"] = "follow" }
        assertRejects("weight がありません") { constraint(0).remove("weight") }
        assertRejects("weight が範囲外です (1.5)") { constraint(0)["weight"] = 1.5f }
        assertRejects("name が空です") { constraint(0)["name"] = "" }
        assertRejects("sources が空です") { constraint(0)["sources"] = arr() }
        assertRejects("sources の source が多すぎます", KeshinLimits.DEFAULT.copy(maxConstraintSources = 1)) { constraint(1) }
        assertRejects("upNode に自分のノードは指せません") { constraint(1)["upNode"] = "4-Head" }
        assertRejects("rotationAxes の要素は 3 個です") { constraint(0)["rotationAxes"] = arr(true, false) }
        assertRejects("rotation が単位クォータニオンではありません") { constraint(0).a("sources").at(0)["rotation"] = arr(0, 0, 0, 2) }
        assertRejects("の名前が、ノード 3 番の名前 \"Spine\" と合いません") { constraint(1)["upNode"] = "3-Chest" }
        assertRejects("コンストレイントが多すぎます", KeshinLimits.DEFAULT.copy(maxConstraints = 1)) { }
        assertRejects("upNode がありません") {
            constraints.a("constraints").add(
                obj("name" to "Aim", "type" to "aim", "node" to "4-Head", "weight" to 1, "sources" to arr(obj("node" to "7-LeftHand", "weight" to 1)), "worldUp" to "node"),
            )
        }
        assertRejects("aim の長さが 0 です") {
            constraints.a("constraints").add(
                obj("name" to "Aim", "type" to "aim", "node" to "4-Head", "weight" to 1, "sources" to arr(obj("node" to "7-LeftHand", "weight" to 1)), "aim" to arr(0, 0, 0)),
            )
        }
        assertRejects("worldUp が none のものは localSpace にできません") {
            constraints.a("constraints").add(
                obj("name" to "Aim", "type" to "aim", "node" to "4-Head", "weight" to 1, "sources" to arr(obj("node" to "7-LeftHand", "weight" to 1)), "worldUp" to "none", "localSpace" to true),
            )
        }
        assertRejects("smoothing が範囲外です (-1.0)") { constraint(0)["smoothing"] = -1f }
        assertRejects("owner の参照 \"3-Chest\" の名前が、ノード 3 番の名前 \"Spine\" と合いません") { constraint(0)["owner"] = "3-Chest" }
        assertRejects("constraints.json が大きすぎます", KeshinLimits.DEFAULT.copy(maxConstraintsBytes = 16)) { }
    }
}
