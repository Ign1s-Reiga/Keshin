package net.reiga7953.keshin.mirror

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MirrorPanelTest {
    /** 南（+z）を向いた、中心 (10, 64, 20)・幅 1・高さ 1.6 の板 */
    private val south = MirrorPanel(10.0, 64.0, 20.0, 0.0, 1.0, 1.0, 1.6)

    @Test
    fun cornersGoCounterClockwiseSeenFromTheFront() {
        // 南を向いた板の前（南）から見ると、右は東（+x）
        assertEquals(1.0, south.rightX)
        assertEquals(0.0, south.rightZ, 0.0)
        val c = south.corners()
        val expected = doubleArrayOf(9.5, 63.2, 20.0, 10.5, 63.2, 20.0, 10.5, 64.8, 20.0, 9.5, 64.8, 20.0)
        for (i in expected.indices) assertEquals(expected[i], c[i], 1e-9)
        // 表から見て反時計回り: 左下 → 右下 → 右上 の外積が表の向き（+z）
        val ax = c[3] - c[0]; val ay = c[4] - c[1]; val az = c[5] - c[2]
        val bx = c[6] - c[0]; val by = c[7] - c[1]; val bz = c[8] - c[2]
        val nz = ax * by - ay * bx
        val nx = ay * bz - az * by
        assertTrue(nz > 0 && abs(nx) < 1e-9)
    }

    @Test
    fun aRayHitsOnlyInsideTheRectangle() {
        // 南 3 m から北（−z）を向いて真ん中に当てる
        assertEquals(3.0, south.hit(10.0, 64.0, 23.0, 0.0, 0.0, -1.0, 10.0), 1e-9)
        // 端の少し内側と外側
        assertEquals(3.0, south.hit(10.49, 64.79, 23.0, 0.0, 0.0, -1.0, 10.0), 1e-9)
        assertTrue(south.hit(10.51, 64.0, 23.0, 0.0, 0.0, -1.0, 10.0).isNaN())
        assertTrue(south.hit(10.0, 64.81, 23.0, 0.0, 0.0, -1.0, 10.0).isNaN())
        // 板と平行・後ろ向き・届かない
        assertTrue(south.hit(10.0, 64.0, 23.0, 1.0, 0.0, 0.0, 10.0).isNaN())
        assertTrue(south.hit(10.0, 64.0, 23.0, 0.0, 0.0, 1.0, 10.0).isNaN())
        assertTrue(south.hit(10.0, 64.0, 23.0, 0.0, 0.0, -1.0, 2.9).isNaN())
        // 裏（北）からでも当たる
        assertEquals(2.0, south.hit(10.0, 64.0, 18.0, 0.0, 0.0, 1.0, 10.0), 1e-9)
        // 斜めに当てる: 東へ 0.3 m ずれた点に、3 m 手前から
        val d = Math.sqrt(0.3 * 0.3 + 9.0)
        assertEquals(d, south.hit(10.0, 64.0, 23.0, 0.3 / d, 0.0, -3.0 / d, 10.0), 1e-9)
    }

    @Test
    fun frontIsPositiveOnTheFaceSide() {
        assertEquals(2.0, south.front(10.0, 22.0), 1e-9)
        assertEquals(-1.0, south.front(3.0, 19.0), 1e-9)
    }

    @Test
    fun summoningPutsItInFrontFacingTheEye() {
        // 南（向き 0）を向いた目の 1.2 m 前。表は目のほう（北）を向き、中心は目から 0.6 m 下
        val a = MirrorPanel.inFront(0.0, 65.62, 0.0, 0.0, 1.2, 0.6, 1.0, 1.6)
        assertEquals(0.0, a.x, 1e-9)
        assertEquals(65.02, a.y, 1e-9)
        assertEquals(1.2, a.z, 1e-9)
        assertEquals(0.0, a.nx, 1e-9)
        assertEquals(-1.0, a.nz, 1e-9)
        assertTrue(a.front(0.0, 0.0) > 1.19)
        // 西（向き 90）なら −x へ進み、表は東を向く
        val b = MirrorPanel.inFront(5.0, 70.0, 5.0, 90.0, 2.0, 0.0, 1.0, 1.6)
        assertEquals(3.0, b.x, 1e-9)
        assertEquals(5.0, b.z, 1e-9)
        assertEquals(1.0, b.nx, 1e-9)
        assertEquals(0.0, b.nz, 1e-9)
    }

    @Test
    fun facingTurnsOnlyAroundTheVertical() {
        val turned = south.facing(13.0, 20.0)
        assertEquals(1.0, turned.nx, 1e-9)
        assertEquals(0.0, turned.nz, 1e-9)
        val diagonal = south.facing(11.0, 21.0)
        assertEquals(Math.sqrt(0.5), diagonal.nx, 1e-9)
        assertEquals(Math.sqrt(0.5), diagonal.nz, 1e-9)
        // 真上の点では決まらないので、そのまま
        assertEquals(south, south.facing(10.0, 20.0))
        val moved = south.movedTo(1.0, 2.0, 3.0)
        assertEquals(MirrorPanel(1.0, 2.0, 3.0, 0.0, 1.0, 1.0, 1.6), moved)
    }

    private fun abs(v: Double) = kotlin.math.abs(v)
}
