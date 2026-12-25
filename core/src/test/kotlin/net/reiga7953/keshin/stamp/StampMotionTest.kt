package net.reiga7953.keshin.stamp

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StampMotionTest {
    @Test
    fun aStampPopsRisesAndFades() {
        assertFalse(StampMotion.visible(-0.01f))
        assertTrue(StampMotion.visible(0f))
        assertFalse(StampMotion.visible(3f))
        // 0.15 秒で 1.15 倍、0.25 秒で 1 倍に戻る
        assertEquals(0f, StampMotion.scale(0f), 1e-6f)
        assertEquals(1.15f, StampMotion.scale(0.15f), 1e-5f)
        assertEquals(1f, StampMotion.scale(0.25f), 1e-5f)
        assertEquals(1f, StampMotion.scale(2f), 1e-6f)
        // 浮き上がりは 0 から 0.2 m。半分の時間で 3/4
        assertEquals(0f, StampMotion.lift(0f), 1e-6f)
        assertEquals(0.15f, StampMotion.lift(1.5f), 1e-5f)
        assertEquals(0.2f, StampMotion.lift(3f), 1e-6f)
        // 最後の 0.5 秒で消える
        assertEquals(1f, StampMotion.alpha(2.5f), 1e-6f)
        assertEquals(0.5f, StampMotion.alpha(2.75f), 1e-5f)
        assertEquals(0f, StampMotion.alpha(3f), 1e-6f)
    }
}
