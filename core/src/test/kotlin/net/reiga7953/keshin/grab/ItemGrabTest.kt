package net.reiga7953.keshin.grab

import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ItemGrabTest {
    private fun length(v: DoubleArray) = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])

    @Test
    fun theRayHitsTheNearFaceOfTheBox() {
        // 原点から +x へ。x 2〜3 の箱
        val t = ItemGrab.rayBox(0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 2.0, -0.5, -0.5, 3.0, 0.5, 0.5, 10.0)
        assertNotNull(t)
        assertEquals(2.0, t, 1e-9)
    }

    @Test
    fun aSlantedRayHitsWhereItEntersTheBox() {
        val d = 1.0 / sqrt(2.0)
        // 斜め 45 度。y 0.9〜1.1 の板に x 1 で入る
        val t = ItemGrab.rayBox(0.0, 0.0, 0.0, d, d, 0.0, 0.0, 0.9, -1.0, 5.0, 1.1, 1.0, 10.0)
        assertNotNull(t)
        assertEquals(0.9 * sqrt(2.0), t, 1e-9)
    }

    @Test
    fun theRayMissesBoxesBesideBehindOrBeyondReach() {
        // 横にずれている
        assertNull(ItemGrab.rayBox(0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 2.0, 1.0, -0.5, 3.0, 2.0, 0.5, 10.0))
        // 後ろにある
        assertNull(ItemGrab.rayBox(0.0, 0.0, 0.0, 1.0, 0.0, 0.0, -3.0, -0.5, -0.5, -2.0, 0.5, 0.5, 10.0))
        // 届く長さより遠い
        assertNull(ItemGrab.rayBox(0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 12.0, -0.5, -0.5, 13.0, 0.5, 0.5, 10.0))
        // 軸に平行で、その軸の幅の外
        assertNull(ItemGrab.rayBox(0.0, 2.0, 0.0, 1.0, 0.0, 0.0, 2.0, -0.5, -0.5, 3.0, 0.5, 0.5, 10.0))
    }

    @Test
    fun aRayStartingInsideTheBoxHitsAtZero() {
        assertEquals(0.0, ItemGrab.rayBox(0.0, 0.0, 0.0, 0.0, 0.0, 1.0, -1.0, -1.0, -1.0, 1.0, 1.0, 1.0, 10.0))
    }

    @Test
    fun pullingMovesPartOfTheWayAndIsCapped() {
        val v = DoubleArray(3)
        ItemGrab.pull(0.0, 0.0, 0.0, 1.0, 0.0, 0.0, v)
        assertEquals(ItemGrab.PULL_GAIN, v[0], 1e-9)
        assertEquals(0.0, v[1], 1e-9)
        // 遠ければ上限の速さで、向きは目標へ
        ItemGrab.pull(0.0, 0.0, 0.0, 0.0, 30.0, 40.0, v)
        assertEquals(ItemGrab.MAX_SPEED, length(v), 1e-9)
        assertEquals(0.6, v[1] / length(v), 1e-9)
        assertEquals(0.8, v[2] / length(v), 1e-9)
    }

    @Test
    fun slowThrowsJustDropAndFastOnesAreCapped() {
        val v = DoubleArray(3)
        assertFalse(ItemGrab.throwVelocity(0.01, 0.02, 0.0, v))
        assertEquals(0.0, length(v))
        assertTrue(ItemGrab.throwVelocity(0.3, 0.0, 0.4, v))
        assertEquals(0.5, length(v), 1e-9)
        assertTrue(ItemGrab.throwVelocity(10.0, 0.0, 0.0, v))
        assertEquals(ItemGrab.MAX_SPEED, v[0], 1e-9)
        // 数でない値は 0 として扱う
        assertFalse(ItemGrab.throwVelocity(Double.NaN, Double.POSITIVE_INFINITY, 0.0, v))
        assertEquals(0.0, length(v))
    }

    @Test
    fun theWheelMovesTheItemWithinTheDepthRange() {
        assertEquals(3.5, ItemGrab.depthAfterWheel(3.0, 1.0), 1e-9)
        assertEquals(2.0, ItemGrab.depthAfterWheel(3.0, -2.0), 1e-9)
        assertEquals(3.25, ItemGrab.depthAfterWheel(3.0, 0.5), 1e-9)
        assertEquals(ItemGrab.MIN_DEPTH, ItemGrab.depthAfterWheel(1.0, -5.0), 1e-9)
        assertEquals(ItemGrab.MAX_DEPTH, ItemGrab.depthAfterWheel(9.8, 3.0), 1e-9)
    }

    @Test
    fun farTargetsAreBroughtWithinReachOfTheEye() {
        val out = DoubleArray(3)
        ItemGrab.clampTarget(10.0, 64.0, 10.0, 13.0, 64.0, 14.0, out)
        assertEquals(13.0, out[0], 1e-9)
        assertEquals(14.0, out[2], 1e-9)
        ItemGrab.clampTarget(10.0, 64.0, 10.0, 10.0, 64.0, 110.0, out)
        assertEquals(10.0, out[0], 1e-9)
        assertEquals(10.0 + ItemGrab.MAX_TARGET_DISTANCE, out[2], 1e-9)
    }

    @Test
    fun theThrowFollowsTheLastFewTicksOfTheTarget() {
        val tracker = ItemGrab.ThrowTracker()
        val v = DoubleArray(3)
        // 1 つだけでは速さが分からない
        tracker.add(0.0, 64.0, 0.0)
        assertFalse(tracker.velocity(v))
        // 止めていたあと、最後の 2 tick で右へ 0.2 m ずつ振った
        tracker.add(0.0, 64.0, 0.0)
        tracker.add(0.0, 64.0, 0.0)
        tracker.add(0.2, 64.0, 0.0)
        tracker.add(0.4, 64.0, 0.0)
        assertTrue(tracker.velocity(v))
        assertEquals(0.2, v[0], 1e-9)
        assertEquals(0.0, v[1], 1e-9)
        // 止めて離せば落とすだけ
        tracker.add(0.4, 64.0, 0.0)
        tracker.add(0.4, 64.0, 0.0)
        assertFalse(tracker.velocity(v))
        tracker.clear()
        assertFalse(tracker.velocity(v))
    }
}
