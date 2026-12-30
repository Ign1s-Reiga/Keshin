package net.reiga7953.keshin.pen

import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PenBoardTest {
    private val alice = UUID(0, 1)
    private val bob = UUID(0, 2)
    private val world = "minecraft:overworld"

    private fun line(x: Double, n: Int): DoubleArray = DoubleArray(n * 3) { k -> if (k % 3 == 0) x + k / 3 * 0.1 else if (k % 3 == 1) 64.0 else 10.0 }

    @Test
    fun strokesKeepTheirPointsAndCounts() {
        val board = PenBoard { 10_000 }
        board.start(alice, 1, world, 0x112233, 0.015f, 0.0, 64.0, 10.0, 0)
        val a = board.append(PenBoard.Key(alice, 1), line(0.0, 5), 0)
        assertEquals(0, a.from)
        assertEquals(5, a.added)
        val b = board.append(PenBoard.Key(alice, 1), line(0.5, 3), 0)
        assertEquals(5, b.from)
        assertEquals(3, b.added)
        val s = board[PenBoard.Key(alice, 1)]!!.stroke
        assertEquals(8, s.count)
        assertEquals(0.7f, s.dx(7), 1e-6f)
        assertEquals(8, board.pointsOf(alice))
        assertEquals(8, board.pointsIn(world))
        // 点の無い線や知らない線には足さない
        assertEquals(0, board.append(PenBoard.Key(bob, 1), line(0.0, 3), 0).added)
    }

    @Test
    fun aStrokeStopsAtItsLimit() {
        val board = PenBoard { 100_000 }
        board.start(alice, 1, world, 0, 0.015f, 0.0, 64.0, 10.0, 0)
        val key = PenBoard.Key(alice, 1)
        board.append(key, line(0.0, PenRules.MAX_POINTS_PER_STROKE - 2), 0)
        assertEquals(2, board.append(key, line(0.0, 5), 0).added)
        assertEquals(0, board.append(key, line(0.0, 5), 0).added)
    }

    @Test
    fun theOwnersOldestStrokesGoFirst() {
        val board = PenBoard { 10 }
        for (id in 1..3) {
            board.start(alice, id, world, 0, 0.015f, 0.0, 64.0, 10.0, 0)
            board.append(PenBoard.Key(alice, id), line(0.0, 4), 0)
        }
        // 3 本目の 4 点で 12 点になるので、いちばん古い 1 本目が消えている
        assertNull(board[PenBoard.Key(alice, 1)])
        assertEquals(8, board.pointsOf(alice))
        // ほかの人の線は消さない
        board.start(bob, 1, world, 0, 0.015f, 0.0, 64.0, 10.0, 0)
        board.append(PenBoard.Key(bob, 1), line(0.0, 9), 0)
        assertEquals(8, board.pointsOf(alice))
        // いま描いている線だけで上限を超える分は足さない
        val r = board.append(PenBoard.Key(alice, 3), line(0.0, 20), 0)
        assertEquals(listOf(PenBoard.Removed(world, PenBoard.Key(alice, 2))), r.removed)
        assertEquals(6, r.added)
        assertEquals(10, board.pointsOf(alice))
    }

    @Test
    fun theEraserRemovesStrokesItTouches() {
        val board = PenBoard { 10_000 }
        board.start(alice, 1, world, 0, 0.015f, 0.0, 64.0, 10.0, 0)
        board.append(PenBoard.Key(alice, 1), doubleArrayOf(0.0, 64.0, 10.0, 1.0, 64.0, 10.0), 0)
        board.start(bob, 1, world, 0, 0.015f, 0.0, 66.0, 10.0, 0)
        board.append(PenBoard.Key(bob, 1), doubleArrayOf(0.0, 66.0, 10.0, 1.0, 66.0, 10.0), 0)
        board.start(bob, 2, "minecraft:the_nether", 0, 0.015f, 0.0, 64.0, 10.0, 0)
        board.append(PenBoard.Key(bob, 2), doubleArrayOf(0.0, 64.0, 10.0, 1.0, 64.0, 10.0), 0)
        // 線の真ん中の 5 cm 上。ほかのディメンションの線は消さない
        assertEquals(listOf(PenBoard.Removed(world, PenBoard.Key(alice, 1))), board.erase(world, doubleArrayOf(0.5, 64.05, 10.0), 0.1, null))
        // 遠いところでは消えない
        assertTrue(board.erase(world, doubleArrayOf(0.5, 65.0, 10.0), 0.1, null).isEmpty())
        // 自分の線だけを消すときは、ほかの人の線は消さない
        assertTrue(board.erase(world, doubleArrayOf(0.5, 66.0, 10.0), 0.1, alice).isEmpty())
        assertEquals(1, board.erase(world, doubleArrayOf(0.5, 66.0, 10.0), 0.1, bob).size)
        assertEquals(0, board.pointsIn(world))
        assertEquals(2, board.pointsOf(bob))
    }

    @Test
    fun strokesExpireAfterTheirLastPoint() {
        val board = PenBoard { 10_000 }
        board.start(alice, 1, world, 0, 0.015f, 0.0, 64.0, 10.0, 0)
        board.append(PenBoard.Key(alice, 1), line(0.0, 2), 1_000)
        board.start(alice, 2, world, 0, 0.015f, 0.0, 64.0, 10.0, 0)
        board.append(PenBoard.Key(alice, 2), line(0.0, 2), 5_000)
        assertTrue(board.expire(10_000, 0).isEmpty())
        assertEquals(listOf(PenBoard.Removed(world, PenBoard.Key(alice, 1))), board.expire(10_000, 9_000))
        assertEquals(1, board.size)
        assertEquals(listOf(PenBoard.Removed(world, PenBoard.Key(alice, 2))), board.removeOwner(alice))
        assertEquals(0, board.pointsOf(alice))
    }

    @Test
    fun restartingANumberReplacesTheStroke() {
        val board = PenBoard { 10_000 }
        board.start(alice, 1, world, 0, 0.015f, 0.0, 64.0, 10.0, 0)
        board.append(PenBoard.Key(alice, 1), line(0.0, 3), 0)
        val removed = board.start(alice, 1, world, 0, 0.015f, 5.0, 64.0, 10.0, 0)
        assertEquals(1, removed.size)
        assertEquals(0, board.pointsOf(alice))
        assertEquals(0, board[PenBoard.Key(alice, 1)]!!.stroke.count)
    }

    @Test
    fun distanceToTheLine() {
        val s = PenStroke(alice, 1, 0, 0.015f, 100.0, 0.0, 0.0)
        s.add(100.0, 0.0, 0.0)
        assertEquals(1.0, s.distanceTo(100.0, 1.0, 0.0), 1e-9)
        s.add(102.0, 0.0, 0.0)
        assertEquals(0.5, s.distanceTo(101.0, 0.5, 0.0), 1e-6)
        // 端より先は端の点までの距離
        assertEquals(1.0, s.distanceTo(103.0, 0.0, 0.0), 1e-6)
        assertEquals(0.0, s.boxDistance(101.0, 0.0, 0.0), 1e-9)
        assertEquals(2.0, s.boxDistance(101.0, 2.0, 0.0), 1e-9)
    }
}
