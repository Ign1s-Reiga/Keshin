package net.reiga7953.keshin.net

import net.reiga7953.keshin.format.KeshinHash
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ChunkedTransferTest {

    private val data = Random(42).nextBytes(100_000)
    private val hash = KeshinHash.of(data)

    @Test
    fun reassemblesOutOfOrderWithDuplicates() {
        val n = ChunkSplitter.chunkCount(data.size)
        assertEquals(4, n) // 30 KiB × 3 + 残り
        val asm = ChunkAssembler(hash, data.size, maxBytes = 1_000_000)
        val order = (0 until n).shuffled(Random(1)) + listOf(0)
        var last: ChunkAssembler.Result? = null
        for (i in order) {
            if (last is ChunkAssembler.Result.Complete) break
            last = asm.accept(i, n, ChunkSplitter.chunk(data, i))
        }
        val done = assertIs<ChunkAssembler.Result.Complete>(last)
        assertContentEquals(data, done.bytes)
    }

    @Test
    fun rejectsWrongHash() {
        val asm = ChunkAssembler("0".repeat(64), data.size, maxBytes = 1_000_000)
        val n = asm.totalChunks
        var r: ChunkAssembler.Result? = null
        for (i in 0 until n) r = asm.accept(i, n, ChunkSplitter.chunk(data, i))
        assertIs<ChunkAssembler.Result.Rejected>(r)
    }

    @Test
    fun rejectsBadChunks() {
        val asm = ChunkAssembler(hash, data.size, maxBytes = 1_000_000)
        assertIs<ChunkAssembler.Result.Rejected>(asm.accept(0, 99, ChunkSplitter.chunk(data, 0)))
        assertIs<ChunkAssembler.Result.Rejected>(asm.accept(9, 4, ByteArray(10)))
        assertIs<ChunkAssembler.Result.Rejected>(asm.accept(1, 4, ByteArray(10)))
        assertEquals(listOf(0, 1, 2, 3), asm.missingChunks())
    }

    @Test
    fun refusesOversizedDeclarations() {
        val ok = runCatching { ChunkAssembler(hash, 2_000_000, maxBytes = 1_000_000) }
        assertTrue(ok.isFailure)
    }

    @Test
    fun budgetLimitsBytesPerTick() {
        val b = ByteBudget(60_000)
        assertTrue(b.tryConsume(30_000))
        assertTrue(b.tryConsume(30_000))
        assertFalse(b.tryConsume(30_000))
        b.refill()
        assertTrue(b.tryConsume(90_000)) // 満タンなら予算より大きい 1 片も送れる
        assertFalse(b.tryConsume(1))
    }
}
