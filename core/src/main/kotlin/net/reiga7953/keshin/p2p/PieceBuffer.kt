package net.reiga7953.keshin.p2p

import java.util.BitSet

/** 断片の置き場所。クライアントでは一時ファイル、試験ではメモリ。 */
interface PieceStorage {
    fun write(offset: Long, data: ByteArray, from: Int = 0, len: Int = data.size)
    fun read(offset: Long, len: Int): ByteArray
    fun close() {}
}

class MemoryStorage(size: Long) : PieceStorage {
    val bytes = ByteArray(size.toInt())

    override fun write(offset: Long, data: ByteArray, from: Int, len: Int) {
        System.arraycopy(data, from, bytes, offset.toInt(), len)
    }

    override fun read(offset: Long, len: Int): ByteArray = bytes.copyOfRange(offset.toInt(), offset.toInt() + len)

    companion object {
        fun of(data: ByteArray) = MemoryStorage(data.size.toLong()).also { System.arraycopy(data, 0, it.bytes, 0, data.size) }
    }
}

/**
 * 受け取り途中のアバター。ブロックを書き込み、断片がそろったら目録と照合する。
 * 照合に通った断片だけが「持っている」扱いになり、他の人へ配れる。
 */
class PieceBuffer(val manifest: AvatarManifest, private val storage: PieceStorage, complete: Boolean = false) {
    private val have = BitSet(manifest.pieceCount)
    private val blocks = HashMap<Int, BitSet>()

    init {
        if (complete) have.set(0, manifest.pieceCount)
    }

    val completeCount: Int get() = have.cardinality()
    val isComplete: Boolean get() = completeCount == manifest.pieceCount

    fun has(piece: Int): Boolean = have[piece]

    fun haveBits(): BitSet = have.clone() as BitSet

    fun hasBlock(piece: Int, block: Int): Boolean = have[piece] || blocks[piece]?.get(block) == true

    sealed interface Result {
        data object Stored : Result
        data object Duplicate : Result
        data object PieceVerified : Result
        data object PieceCorrupt : Result
        data object Invalid : Result
    }

    fun receive(piece: Int, block: Int, data: ByteArray): Result {
        if (piece !in 0 until manifest.pieceCount) return Result.Invalid
        if (block !in 0 until manifest.blockCount(piece) || data.size != manifest.blockLength(piece, block)) return Result.Invalid
        if (hasBlock(piece, block)) return Result.Duplicate
        storage.write(piece.toLong() * manifest.pieceSize + block.toLong() * AvatarManifest.BLOCK_SIZE, data)
        val got = blocks.getOrPut(piece) { BitSet(manifest.blockCount(piece)) }
        got.set(block)
        if (got.cardinality() < manifest.blockCount(piece)) return Result.Stored
        blocks.remove(piece)
        val bytes = storage.read(piece.toLong() * manifest.pieceSize, manifest.pieceLength(piece))
        if (!manifest.verifyPiece(piece, bytes)) return Result.PieceCorrupt
        have.set(piece)
        return Result.PieceVerified
    }

    /** 途中まで受け取ったブロックを捨てる（相手を変えるときや壊れていたとき） */
    fun resetPiece(piece: Int) {
        if (!have[piece]) blocks.remove(piece)
    }

    fun readBlock(piece: Int, block: Int): ByteArray? {
        if (piece !in 0 until manifest.pieceCount || !have[piece]) return null
        if (block !in 0 until manifest.blockCount(piece)) return null
        return storage.read(piece.toLong() * manifest.pieceSize + block.toLong() * AvatarManifest.BLOCK_SIZE, manifest.blockLength(piece, block))
    }

    /** 全部そろっていれば全体を読み、全体のハッシュも確かめて返す。合わなければ null */
    fun assemble(): ByteArray? {
        if (!isComplete) return null
        val data = storage.read(0, manifest.fileSize.toInt())
        return data.takeIf { manifest.verifyFile(it) }
    }
}

/** ファイルに置く。受け取り途中は一時ファイル、配るときはキャッシュのファイルをそのまま読む。 */
class FileStorage(path: java.nio.file.Path, size: Long, writable: Boolean) : PieceStorage {
    private val file = java.io.RandomAccessFile(path.toFile(), if (writable) "rw" else "r").also {
        if (writable && it.length() != size) it.setLength(size)
    }

    @Synchronized
    override fun write(offset: Long, data: ByteArray, from: Int, len: Int) {
        file.seek(offset); file.write(data, from, len)
    }

    @Synchronized
    override fun read(offset: Long, len: Int): ByteArray {
        val out = ByteArray(len)
        file.seek(offset); file.readFully(out)
        return out
    }

    override fun close() = file.close()
}
