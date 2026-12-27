package net.reiga7953.keshin.anim

import net.reiga7953.keshin.humanoid.HumanBone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MotionLibraryTest {
    private val lib = MotionLibrary.load()

    private fun motion(slot: MotionSlot) = (lib[slot] as BodyMotionTrack).motion

    /** どのモーションも、体を動かす主な骨と腰のずれを書いている（書かないと T ポーズのまま混ざる） */
    private val main = listOf(
        HumanBone.HIPS, HumanBone.SPINE, HumanBone.CHEST, HumanBone.NECK, HumanBone.HEAD,
        HumanBone.LEFT_UPPER_ARM, HumanBone.LEFT_LOWER_ARM, HumanBone.RIGHT_UPPER_ARM, HumanBone.RIGHT_LOWER_ARM,
        HumanBone.LEFT_UPPER_LEG, HumanBone.LEFT_LOWER_LEG, HumanBone.LEFT_FOOT,
        HumanBone.RIGHT_UPPER_LEG, HumanBone.RIGHT_LOWER_LEG, HumanBone.RIGHT_FOOT,
    )

    @Test
    fun everyBundledMotionReadsAndCoversTheMainBones() {
        for (slot in MotionSlot.entries) {
            if (slot.file == null) {
                assertEquals(null, lib[slot], "$slot は同梱しない")
                continue
            }
            val m = motion(slot)
            assertEquals(slot.file, m.name)
            for (b in main) assertTrue(m.bones[b.ordinal] != null, "$slot: $b")
            assertTrue(m.hips != null, "$slot: hips")
        }
        for (slot in listOf(MotionSlot.WALK, MotionSlot.RUN, MotionSlot.CROUCH_WALK, MotionSlot.SWIM, MotionSlot.CLIMB, MotionSlot.CRAWL)) assertTrue(motion(slot).cycle, "$slot")
        for (slot in listOf(MotionSlot.IDLE, MotionSlot.CROUCH_IDLE, MotionSlot.SIT, MotionSlot.SLEEP, MotionSlot.RIDE, MotionSlot.RIDE_WIDE, MotionSlot.TREAD, MotionSlot.GLIDE, MotionSlot.GLIDE_WIDE, MotionSlot.GLIDE_LEFT, MotionSlot.GLIDE_RIGHT)) {
            assertTrue(!motion(slot).cycle && motion(slot).loop, "$slot")
        }
        assertFalse(motion(MotionSlot.JUMP).loop)
        for (slot in listOf(MotionSlot.RIPTIDE_RIGHT, MotionSlot.RIPTIDE_LEFT)) assertTrue(!motion(slot).cycle && !motion(slot).loop, "$slot")
    }

    /** 歩きと走りの右脚は、左脚を半周期ずらして左右を反転したもの */
    @Test
    fun rightLegIsTheLeftLegHalfACycleLater() {
        for (slot in listOf(MotionSlot.WALK, MotionSlot.RUN)) {
            val m = motion(slot)
            val l = FloatArray(3)
            val r = FloatArray(3)
            for (k in 0 until 20) {
                val p = k / 20f
                m.sampleBone(HumanBone.LEFT_LOWER_LEG, p, l)
                m.sampleBone(HumanBone.RIGHT_LOWER_LEG, p + 0.5f, r)
                assertEquals(l[0], r[0], 0.05f, "$slot knee at $p")
                m.sampleBone(HumanBone.LEFT_UPPER_ARM, p, l)
                m.sampleBone(HumanBone.RIGHT_UPPER_ARM, p + 0.5f, r)
                assertEquals(l[0], r[0], 0.05f, "$slot arm x at $p")
                assertEquals(l[2], -r[2], 0.05f, "$slot arm z at $p")
            }
        }
    }
}
