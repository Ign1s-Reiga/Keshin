package net.reiga7953.keshin.p2p

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.security.MessageDigest

/**
 * アバター1つぶんの目録。ファイルを決まった大きさの断片に分け、断片ごとの SHA-256 と全体の SHA-256 を持つ。
 *
 * 目録はサーバー経由で配るので、サーバーとの通信の 1 パケットに収まる [MAX_ENCODED_BYTES] までにする。
 * 断片は 256 KiB から始め、ファイルが大きくて目録が収まらなければ 2 倍ずつ大きくする（[pieceSizeFor]。
 * 256 KiB で約 239 MiB まで、1 GiB なら 2 MiB）。本体は P2P で断片ごとに受け取り、ここで照合する。
 * [id]（目録そのものの SHA-256）をアバターの識別子にするので、目録の改ざんも見つかる。
 */
class AvatarManifest(
    val fileHash: ByteArray,
    val fileSize: Long,
    val pieceSize: Int,
    val pieceHashes: List<ByteArray>,
) {
    init {
        require(fileHash.size == 32) { "全体のハッシュの長さが不正です" }
        require(pieceSize in MIN_PIECE..MAX_PIECE && Integer.bitCount(pieceSize) == 1) { "断片の大きさが不正です ($pieceSize)" }
        require(fileSize in 1..MAX_FILE) { "ファイルの大きさが不正です ($fileSize)" }
        require(pieceHashes.size.toLong() == (fileSize + pieceSize - 1) / pieceSize) { "断片の数が大きさと合いません" }
        require(pieceHashes.all { it.size == 32 }) { "断片のハッシュの長さが不正です" }
    }

    val pieceCount: Int get() = pieceHashes.size

    /** 断片 [piece] の長さ（最後だけ短い） */
    fun pieceLength(piece: Int): Int {
        require(piece in 0 until pieceCount)
        return if (piece == pieceCount - 1) (fileSize - piece.toLong() * pieceSize).toInt() else pieceSize
    }

    fun blockCount(piece: Int): Int = (pieceLength(piece) + BLOCK_SIZE - 1) / BLOCK_SIZE

    fun blockLength(piece: Int, block: Int): Int {
        val len = pieceLength(piece)
        return minOf(BLOCK_SIZE, len - block * BLOCK_SIZE)
    }

    fun verifyPiece(piece: Int, data: ByteArray): Boolean =
        data.size == pieceLength(piece) && MessageDigest.isEqual(sha256(data), pieceHashes[piece])

    fun verifyFile(data: ByteArray): Boolean = data.size.toLong() == fileSize && MessageDigest.isEqual(sha256(data), fileHash)

    val fileHashHex: String get() = hex(fileHash)

    fun encode(): ByteArray {
        val bo = ByteArrayOutputStream()
        DataOutputStream(bo).apply {
            write(MAGIC)
            writeShort(VERSION)
            writeLong(fileSize)
            writeInt(pieceSize)
            write(fileHash)
            writeInt(pieceCount)
            pieceHashes.forEach { write(it) }
            flush()
        }
        return bo.toByteArray()
    }

    /** 目録の SHA-256（小文字 16 進）。アバターの識別子。 */
    val id: String by lazy { hex(sha256(encode())) }

    /** [id] の生のバイト列（通信文で使う） */
    val idBytes: ByteArray by lazy { sha256(encode()) }

    companion object {
        const val VERSION = 1
        const val DEFAULT_PIECE = 256 * 1024
        const val MIN_PIECE = 16 * 1024
        const val MAX_PIECE = 2 * 1024 * 1024
        /** 1 回の通信で送る単位。UDP で分割されない大きさにする */
        const val BLOCK_SIZE = 1024
        /** 展開した tar 全体の上限（KeshinLimits.maxExtractedBytes）と同じ。画像は圧縮済みなので、ファイルもこれを超えない */
        const val MAX_FILE = 1024L * 1024 * 1024

        /** 符号化した目録の大きさの上限。サーバーとの通信の 1 パケット（32 KiB 未満）に収める */
        const val MAX_ENCODED_BYTES = 30 * 1024

        /** 符号化した目録の、断片のハッシュより前の部分（印・版・大きさ・断片の大きさ・全体のハッシュ・断片の数） */
        private const val HEADER_BYTES = 4 + 2 + 8 + 4 + 32 + 4
        private val MAGIC = byteArrayOf('K'.code.toByte(), 'S'.code.toByte(), 'M'.code.toByte(), 'F'.code.toByte())

        /** 大きさ [fileSize] のファイルを断片 [pieceSize] で分けたときの、符号化した目録の大きさ */
        fun encodedSize(fileSize: Long, pieceSize: Int): Long = HEADER_BYTES + (fileSize + pieceSize - 1) / pieceSize * 32

        /** 目録が [MAX_ENCODED_BYTES] に収まる断片の大きさのうち、[DEFAULT_PIECE] 以上でいちばん小さいもの */
        fun pieceSizeFor(fileSize: Long): Int {
            require(fileSize in 1..MAX_FILE) { "ファイルの大きさが不正です ($fileSize)" }
            var piece = DEFAULT_PIECE
            while (encodedSize(fileSize, piece) > MAX_ENCODED_BYTES) piece *= 2
            check(piece <= MAX_PIECE) { "断片が大きくなりすぎました ($piece)" }
            return piece
        }

        fun build(data: ByteArray, pieceSize: Int = pieceSizeFor(data.size.toLong())): AvatarManifest {
            val count = (data.size + pieceSize - 1) / pieceSize
            val hashes = List(count) { i ->
                val from = i * pieceSize
                val md = MessageDigest.getInstance("SHA-256")
                md.update(data, from, minOf(pieceSize, data.size - from))
                md.digest()
            }
            return AvatarManifest(sha256(data), data.size.toLong(), pieceSize, hashes)
        }

        /** 他人から来た目録を読む。形が不正なら [ManifestException] */
        fun decode(bytes: ByteArray, maxFileBytes: Long = MAX_FILE): AvatarManifest {
            try {
                val d = DataInputStream(ByteArrayInputStream(bytes))
                val magic = ByteArray(4).also { d.readFully(it) }
                if (!magic.contentEquals(MAGIC)) throw ManifestException("目録ではありません")
                if (d.readUnsignedShort() != VERSION) throw ManifestException("目録のバージョンが違います")
                val size = d.readLong()
                if (size !in 1..maxFileBytes) throw ManifestException("アバターが大きすぎます ($size bytes)")
                val piece = d.readInt()
                val fileHash = ByteArray(32).also { d.readFully(it) }
                val count = d.readInt()
                if (piece !in MIN_PIECE..MAX_PIECE || Integer.bitCount(piece) != 1) throw ManifestException("断片の大きさが不正です")
                if (count.toLong() != (size + piece - 1) / piece) throw ManifestException("断片の数が大きさと合いません")
                if (d.available() != count * 32) throw ManifestException("目録の長さが合いません")
                val hashes = List(count) { ByteArray(32).also { d.readFully(it) } }
                return AvatarManifest(fileHash, size, piece, hashes)
            } catch (e: EOFException) {
                throw ManifestException("目録が途中で切れています")
            }
        }

        fun sha256(b: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(b)

        fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it) }
    }
}

class ManifestException(message: String) : Exception(message)
