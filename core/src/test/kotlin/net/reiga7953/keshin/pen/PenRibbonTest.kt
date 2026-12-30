package net.reiga7953.keshin.pen

import java.util.UUID
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PenRibbonTest {
    private fun stroke(vararg p: Double): PenStroke {
        val s = PenStroke(UUID(0, 1), 1, 0, 0.02f, p[0], p[1], p[2])
        for (i in 0 until p.size / 3) s.add(p[i * 3], p[i * 3 + 1], p[i * 3 + 2])
        return s
    }

    /** 四角形 [q] 番の頂点 [k] の位置 */
    private fun vertex(b: PenRibbon.Buffer, q: Int, k: Int): DoubleArray {
        val o = (q * 4 + k) * PenRibbon.FLOATS_PER_VERTEX
        return doubleArrayOf(b.data[o].toDouble(), b.data[o + 1].toDouble(), b.data[o + 2].toDouble())
    }

    /** 四角形の表の向き（反時計回りで見える側）とカメラへの向きの内積。正ならカメラから表が見える */
    private fun facing(b: PenRibbon.Buffer, q: Int): Double {
        val a = vertex(b, q, 0); val c = vertex(b, q, 1); val d = vertex(b, q, 2)
        val e1 = DoubleArray(3) { c[it] - a[it] }
        val e2 = DoubleArray(3) { d[it] - a[it] }
        val n = doubleArrayOf(e1[1] * e2[2] - e1[2] * e2[1], e1[2] * e2[0] - e1[0] * e2[2], e1[0] * e2[1] - e1[1] * e2[0])
        return -(n[0] * a[0] + n[1] * a[1] + n[2] * a[2])
    }

    @Test
    fun aLineBecomesQuadsFacingTheCamera() {
        // 目の前 2 m を右へ、上へと折れる線
        val s = stroke(10.0, 65.0, 8.0, 11.0, 65.0, 8.0, 11.0, 66.0, 8.0)
        val b = PenRibbon.Buffer()
        PenRibbon.build(s, 10.5, 65.5, 10.0, b)
        assertEquals(2 * 4, b.vertices)
        for (q in 0 until 2) assertTrue(facing(b, q) > 0, "四角形 $q の表がカメラを向いていない")
        // 帯の幅は線の太さ
        val l = vertex(b, 0, 0); val r = vertex(b, 0, 1)
        assertEquals(0.02, sqrt((0..2).sumOf { (l[it] - r[it]) * (l[it] - r[it]) }), 1e-4)
        // 裏から見ても表がカメラを向く
        b.clear()
        PenRibbon.build(s, 10.5, 65.5, 6.0, b)
        for (q in 0 until 2) assertTrue(facing(b, q) > 0)
    }

    @Test
    fun aSinglePointBecomesASquare() {
        val s = stroke(0.0, 64.0, 0.0)
        val b = PenRibbon.Buffer()
        PenRibbon.build(s, 0.0, 64.0, 3.0, b)
        assertEquals(4, b.vertices)
        assertTrue(facing(b, 0) > 0)
        // 真上から見ても正方形になる
        b.clear()
        PenRibbon.build(s, 0.0, 70.0, 0.0, b)
        assertEquals(4, b.vertices)
        assertTrue(facing(b, 0) > 0)
        val a = vertex(b, 0, 0); val c = vertex(b, 0, 2)
        assertTrue(abs(sqrt((0..2).sumOf { (a[it] - c[it]) * (a[it] - c[it]) }) - 0.02 * sqrt(2.0)) < 1e-4)
    }

    @Test
    fun aLineSeenEndOnStillDraws() {
        // カメラから真っすぐ奥へ伸びる線。最初の区間は横の向きが決まらないので、次の点の向きを使う
        val s = stroke(0.0, 64.0, -1.0, 0.0, 64.0, -2.0, 0.5, 64.0, -2.0)
        val b = PenRibbon.Buffer()
        PenRibbon.build(s, 0.0, 64.0, 0.0, b)
        assertEquals(8, b.vertices)
        for (i in 0 until b.size) assertTrue(b.data[i].isFinite())
    }
}
