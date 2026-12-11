package net.reiga7953.keshin.format

import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.model.AvatarMotions
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** motions.json */
class MotionsReaderTest {
    private fun TestKeshin.motion(i: Int) = motions.a("motions").at(i)

    @Test
    fun readsMotions() = checkMotions(KeshinReader.read(TestKeshin().build()).motions)

    /** [TestKeshin] の motions.json を読んだ値。C# が書いた見本にも使う */
    fun checkMotions(m: AvatarMotions) {
        assertEquals(30, m.fps)
        assertEquals(listOf("walk", "idle"), m.motions.map { it.name })
        val walk = m["walk"]!!
        assertEquals(2, walk.frames)
        assertTrue(walk.cycle)
        assertFalse(walk.loop)
        assertContentEquals(floatArrayOf(0f, 0f, 0f, 1f, 0f, 0.6f, 0f, 0.8f), walk.rotations[HumanBone.HIPS.ordinal])
        assertContentEquals(floatArrayOf(0.6f, 0f, 0f, 0.8f), walk.rotations[HumanBone.LEFT_UPPER_LEG.ordinal])
        assertNull(walk.rotations[HumanBone.SPINE.ordinal])
        assertContentEquals(floatArrayOf(0f, 0.9f, 0f, 0f, 0.875f, 0.03125f), walk.hips)
        val idle = m["idle"]!!
        assertEquals(3, idle.frames)
        assertFalse(idle.cycle)
        assertTrue(idle.loop)
        assertTrue(idle.rotations.all { it == null })
        assertNull(idle.hips)
        assertNull(m["run"])
    }

    @Test
    fun noFileMeansNoMotions() {
        assertSame(AvatarMotions.EMPTY, KeshinReader.read(TestKeshin().apply { motions = null }.build()).motions)
    }

    @Test
    fun rejectsBrokenMotions() {
        assertRejects("motions.json.fps が範囲外です") { motions!!["fps"] = 5 }
        assertRejects("motions.json.speed は知らない欄です") { motions!!["speed"] = 1 }
        assertRejects("motions.json.motions が空です") { motions!!["motions"] = arr() }
        assertRejects("motions.json.motions[0].name の \"swim\" は状態の名前ではありません") { motion(0)["name"] = "swim" }
        assertRejects("motions.json.motions[1].name の \"walk\" がほかのモーションと重なっています") { motion(1)["name"] = "walk" }
        assertRejects("motions.json.motions[1].speed は知らない欄です") { motion(1)["speed"] = 1 }
        assertRejects("motions.json.motions[0].loop は書けません") { motion(0)["loop"] = true }
        assertRejects("frames がありません") { motion(0).remove("frames") }
        assertRejects("frames のフレームが多すぎます（601 個。600 個まで）") { motion(1)["frames"] = 601 }
        assertRejects("bones.hips の数（2）がフレームの数（3）でも 1 でもありません") { motion(0)["frames"] = 3 }
        assertRejects("motions.json.motions[0].hips の数（2）がフレームの数（4）でも 1 でもありません") {
            motion(0)["frames"] = 4
            motion(0).o("bones").remove("hips")
        }
        assertRejects("bones.chest は manifest.json の humanoid に無い骨です") { motion(0).o("bones")["chest"] = arr(arr(0, 0, 0, 1)) }
        assertRejects("bones.tail は Humanoid の骨の名前ではありません") { motion(0).o("bones")["tail"] = arr(arr(0, 0, 0, 1)) }
        assertRejects("bones.hips[1] が単位クォータニオンではありません") { motion(0).o("bones").a("hips")[1] = arr(0, 0, 0, 2) }
        assertRejects("hips[0][1] が範囲外です") { motion(0).a("hips")[0] = arr(0, 2000, 0) }
        assertRejects("motions.json が大きすぎます", KeshinLimits.DEFAULT.copy(maxMotionsBytes = 16)) { }
    }
}
