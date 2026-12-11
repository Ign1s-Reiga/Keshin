package net.reiga7953.keshin.net

import net.reiga7953.keshin.format.KeshinHash

/**
 * アバターを Minecraft のパケットに収まる大きさに分けて送り、受け側で組み立てる。
 *
 * クライアント → サーバーのパケットは 32 KiB 未満という制限があるので、1 片は既定で 30 KiB。
 * 組み立て後に SHA-256 を照合し、宣言したハッシュと違えば捨てる。
 */
object ChunkSplitter {
    const val DEFAULT_CHUNK_BYTES = 30 * 1024

    fun chunkCount(totalBytes: Int, chunkBytes: Int = DEFAULT_CHUNK_BYTES): Int =
        if (totalBytes == 0) 1 else (totalBytes + chunkBytes - 1) / chunkBytes

    fun chunk(bytes: ByteArray, index: Int, chunkBytes: Int = DEFAULT_CHUNK_BYTES): ByteArray {
        val from = index * chunkBytes
        require(index >= 0 && from <= bytes.size) { "chunk index out of range: $index" }
        return bytes.copyOfRange(from, minOf(bytes.size, from + chunkBytes))
    }
}

class ChunkAssembler(
    val expectedHash: String,
    val totalBytes: Int,
    private val chunkBytes: Int = ChunkSplitter.DEFAULT_CHUNK_BYTES,
    maxBytes: Int,
) {
    sealed interface Result {
        data class Progress(val received: Int, val total: Int) : Result
        class Complete(val bytes: ByteArray) : Result
        data class Rejected(val reason: String) : Result
    }

    val totalChunks: Int = ChunkSplitter.chunkCount(totalBytes, chunkBytes)
    private val buffer: ByteArray
    private val received: BooleanArray
    private var receivedCount = 0
    private var done = false

    init {
        require(KeshinHash.isValid(expectedHash)) { "invalid hash" }
        require(totalBytes in 1..maxBytes) { "size $totalBytes is out of range (max $maxBytes)" }
        buffer = ByteArray(totalBytes)
        received = BooleanArray(totalChunks)
    }

    fun accept(index: Int, total: Int, data: ByteArray): Result {
        if (done) return Result.Rejected("already complete")
        if (total != totalChunks) return Result.Rejected("chunk count mismatch ($total != $totalChunks)")
        if (index !in 0 until totalChunks) return Result.Rejected("chunk index out of range ($index)")
        val expectedLen = if (index == totalChunks - 1) totalBytes - index * chunkBytes else chunkBytes
        if (data.size != expectedLen) return Result.Rejected("chunk $index has wrong length (${data.size} != $expectedLen)")
        if (!received[index]) {
            data.copyInto(buffer, index * chunkBytes)
            received[index] = true
            receivedCount++
        }
        if (receivedCount < totalChunks) return Result.Progress(receivedCount, totalChunks)
        done = true
        val actual = KeshinHash.of(buffer)
        return if (actual == expectedHash) Result.Complete(buffer) else Result.Rejected("hash mismatch")
    }

    fun missingChunks(): List<Int> = received.indices.filter { !received[it] }
}

/**
 * 1 tick あたりに送ってよいバイト数の予算。ゲームの通信を詰まらせないため。
 * 毎 tick [refill] し、送るたびに [tryConsume] する。
 */
class ByteBudget(private val bytesPerTick: Int) {
    private var available = bytesPerTick

    fun refill() {
        available = bytesPerTick
    }

    fun tryConsume(bytes: Int): Boolean {
        // 1 片が予算より大きくても、満タンのときは送れるようにする
        if (bytes > available && available < bytesPerTick) return false
        available -= bytes
        return true
    }
}
