package net.reiga7953.keshin.format

import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.model.BodyMotion
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MotionReaderTest {

    private fun read(json: String): BodyMotion = MotionReader.read(json.toByteArray(), "test.json")

    private fun rejects(json: String, part: String) {
        val e = assertFailsWith<KeshinFormatException> { read(json) }
        assertTrue(part in e.message!!, e.message)
    }

    private fun x(m: BodyMotion, bone: HumanBone, t: Float): Float {
        val out = FloatArray(3)
        assertTrue(m.sampleBone(bone, t, out))
        return out[0]
    }

    private val cycle = """
        {"format": "keshin-motion", "version": 1, "name": "walk", "cycle": true, "cadence": 0.7,
         "keys": [0, 0.25, 0.5, 0.75],
         "bones": {"leftUpperLeg": [[0, 0, 0], [10, 1, 2], [0, 0, 0], [-10, -1, -2]]},
         "hips": [[0, 0, 0], [0, -0.02, 0], [0, 0, 0], [0, -0.02, 0]]}
    """

    @Test
    fun readsACycle() {
        val m = read(cycle)
        assertEquals("walk", m.name)
        assertTrue(m.cycle)
        assertEquals(0.7f, m.cadence)
        assertEquals(1f, m.period)
        // キーの時刻ではキーの値になる
        assertEquals(10f, x(m, HumanBone.LEFT_UPPER_LEG, 0.25f), 1e-5f)
        assertEquals(-10f, x(m, HumanBone.LEFT_UPPER_LEG, 0.75f), 1e-5f)
        // 周期で繰り返し、最後のキーから最初のキーへもなめらかにつながる
        assertEquals(x(m, HumanBone.LEFT_UPPER_LEG, 0.3f), x(m, HumanBone.LEFT_UPPER_LEG, 2.3f), 1e-4f)
        assertEquals(x(m, HumanBone.LEFT_UPPER_LEG, 0.1f), x(m, HumanBone.LEFT_UPPER_LEG, -0.9f), 1e-4f)
        assertEquals(0f, x(m, HumanBone.LEFT_UPPER_LEG, 0.9999f), 0.01f)
        // 正弦に近い形: 0.125 では 0 と 10 のあいだで、直線より上
        val mid = x(m, HumanBone.LEFT_UPPER_LEG, 0.125f)
        assertTrue(mid > 5f && mid < 10f, "$mid")
        // 書かれていない骨
        assertFalse(m.sampleBone(HumanBone.HEAD, 0f, FloatArray(3)))
        val hips = FloatArray(3)
        assertTrue(m.sampleHips(0.25f, hips))
        assertEquals(-0.02f, hips[1], 1e-6f)
    }

    @Test
    fun aMotionThatDoesNotLoopStopsAtItsEnds() {
        val m = read(
            """{"format": "keshin-motion", "version": 1, "name": "ramp", "length": 2,
               "keys": [0, 1, 2], "bones": {"head": [[0, 0, 0], [10, 0, 0], [20, 0, 0]]}}""",
        )
        assertFalse(m.cycle)
        assertFalse(m.loop)
        assertEquals(0f, x(m, HumanBone.HEAD, -1f))
        assertEquals(20f, x(m, HumanBone.HEAD, 5f))
        // 間隔がそろった直線は、Catmull-Rom でも直線のまま
        assertEquals(5f, x(m, HumanBone.HEAD, 0.5f), 1e-4f)
        assertEquals(15f, x(m, HumanBone.HEAD, 1.5f), 1e-4f)
    }

    @Test
    fun aLoopRepeatsByItsLengthAndOneKeyIsAStillPose() {
        val loop = read(
            """{"format": "keshin-motion", "version": 1, "name": "idle", "length": 4, "loop": true,
               "keys": [0, 2], "bones": {"chest": [[0, 0, 0], [-2, 0, 0]]}}""",
        )
        assertEquals(-2f, x(loop, HumanBone.CHEST, 6f), 1e-5f)
        assertEquals(x(loop, HumanBone.CHEST, 1f), x(loop, HumanBone.CHEST, 3f), 1e-5f)
        val still = read("""{"format": "keshin-motion", "version": 1, "name": "sit", "length": 1, "keys": [0], "bones": {"leftLowerLeg": [[90, 0, 0]]}}""")
        assertEquals(90f, x(still, HumanBone.LEFT_LOWER_LEG, 0.7f))
    }

    @Test
    fun rejectsMistakes() {
        val ok = """{"format": "keshin-motion", "version": 1, "name": "a", "length": 1, "keys": [0], "bones": {}}"""
        read(ok)
        rejects(ok.replace("\"bones\"", "\"extra\": 1, \"bones\""), "test.json.extra は知らない欄です")
        rejects(ok.replace("keshin-motion", "keshin"), "test.json.format")
        rejects(ok.replace("\"bones\": {}", "\"bones\": {\"tail\": [[0, 0, 0]]}"), "test.json.bones.tail は Humanoid の骨の名前ではありません")
        rejects(ok.replace("\"bones\": {}", "\"bones\": {\"head\": [[0, 0, 0], [0, 0, 0]]}"), "キーの数")
        rejects(ok.replace("\"bones\": {}", "\"bones\": {\"head\": [[0, 0]]}"), "要素は 3 個です")
        rejects(ok.replace("\"bones\": {}", "\"bones\": {\"head\": [[0, 0, 400]]}"), "範囲外")
        rejects(ok.replace("\"keys\": [0]", "\"keys\": [0, 0]").replace("\"bones\": {}", "\"bones\": {}"), "前のキーより後ではありません")
        rejects(ok.replace("\"keys\": [0]", "\"keys\": []"), "が空です")
        rejects(ok.replace("\"length\": 1", "\"length\": 1, \"cadence\": 1"), "cadence")
        rejects(ok.replace("\"length\": 1", "\"length\": 1, \"loop\": true").replace("\"keys\": [0]", "\"keys\": [0, 1]"), "1 周期")
        rejects(cycle.replace("\"cadence\": 0.7", "\"cadence\": 0.7, \"length\": 1"), "length")
        rejects(cycle.replace("[0, 0.25, 0.5, 0.75]", "[0, 0.25, 0.5, 1]"), "1 周期")
    }
}
