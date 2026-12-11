package net.reiga7953.keshin.p2p

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.util.BitSet

/**
 * P2P の接続の中（暗号化済み）でやり取りする通信文。
 *
 * 番号（handle）は受け取る側が決める。受け取る側が [Want] で「番号 n はこのアバター」と伝え、
 * 以後の [Have] / [Request] / [Block] はその番号で呼ぶ。識別子 32 バイトを毎回送らずに済む。
 */
sealed interface WireMessage {
    /** 受け取る側 → 配る側: このアバターが欲しい */
    data class Want(val handle: Int, val avatarId: ByteArray) : WireMessage

    /** 受け取る側 → 配る側: もう要らない */
    data class Unwant(val handle: Int) : WireMessage

    /** 配る側 → 受け取る側: 持っている断片の一覧 */
    data class Have(val handle: Int, val pieceCount: Int, val bits: BitSet) : WireMessage

    /** 配る側 → 受け取る側: 断片が1つ増えた */
    data class HavePiece(val handle: Int, val piece: Int) : WireMessage

    /** 受け取る側 → 配る側: 断片 [piece] のブロック [block] から [count] 個 */
    data class Request(val handle: Int, val piece: Int, val block: Int, val count: Int) : WireMessage

    /** 受け取る側 → 配る側: 頼んだ分を取り消す（別の相手から取ることにした） */
    data class Cancel(val handle: Int, val piece: Int) : WireMessage

    data class Block(val handle: Int, val piece: Int, val block: Int, val data: ByteArray) : WireMessage

    /** 配る側 → 受け取る側: その断片は持っていない */
    data class Reject(val handle: Int, val piece: Int) : WireMessage

    data class Ping(val nonce: Long) : WireMessage
    data class Pong(val nonce: Long) : WireMessage

    /** 接続を閉じる。[reason] は短い文字列 */
    data class Close(val reason: String) : WireMessage

    companion object {
        const val MAX_HANDLE = 0xFFFF
        const val MAX_PIECES = 4096
        const val MAX_REQUEST_BLOCKS = 64
        private const val T_WANT = 1; private const val T_UNWANT = 2; private const val T_HAVE = 3; private const val T_HAVE_PIECE = 4
        private const val T_REQUEST = 5; private const val T_CANCEL = 6; private const val T_BLOCK = 7; private const val T_REJECT = 8
        private const val T_PING = 9; private const val T_PONG = 10; private const val T_CLOSE = 11

        fun encode(m: WireMessage): ByteArray {
            val bo = ByteArrayOutputStream()
            DataOutputStream(bo).apply {
                when (m) {
                    is Want -> { writeByte(T_WANT); writeShort(m.handle); write(m.avatarId) }
                    is Unwant -> { writeByte(T_UNWANT); writeShort(m.handle) }
                    is Have -> {
                        writeByte(T_HAVE); writeShort(m.handle); writeShort(m.pieceCount)
                        val raw = m.bits.toByteArray()
                        val len = (m.pieceCount + 7) / 8
                        write(raw.copyOf(len))
                    }
                    is HavePiece -> { writeByte(T_HAVE_PIECE); writeShort(m.handle); writeShort(m.piece) }
                    is Request -> { writeByte(T_REQUEST); writeShort(m.handle); writeShort(m.piece); writeShort(m.block); writeByte(m.count) }
                    is Cancel -> { writeByte(T_CANCEL); writeShort(m.handle); writeShort(m.piece) }
                    is Block -> { writeByte(T_BLOCK); writeShort(m.handle); writeShort(m.piece); writeShort(m.block); writeShort(m.data.size); write(m.data) }
                    is Reject -> { writeByte(T_REJECT); writeShort(m.handle); writeShort(m.piece) }
                    is Ping -> { writeByte(T_PING); writeLong(m.nonce) }
                    is Pong -> { writeByte(T_PONG); writeLong(m.nonce) }
                    is Close -> {
                        writeByte(T_CLOSE)
                        val b = m.reason.toByteArray(Charsets.UTF_8).let { if (it.size > 64) it.copyOf(64) else it }
                        writeByte(b.size); write(b)
                    }
                }
                flush()
            }
            return bo.toByteArray()
        }

        /** 不正な形なら null。相手は信用しない前提で、長さと範囲をすべて確かめる */
        fun decode(b: ByteArray): WireMessage? = try {
            val d = DataInputStream(ByteArrayInputStream(b))
            val m: WireMessage? = when (d.readUnsignedByte()) {
                T_WANT -> Want(d.readUnsignedShort(), ByteArray(32).also { d.readFully(it) })
                T_UNWANT -> Unwant(d.readUnsignedShort())
                T_HAVE -> {
                    val h = d.readUnsignedShort(); val n = d.readUnsignedShort()
                    if (n !in 1..MAX_PIECES) null else {
                        val raw = ByteArray((n + 7) / 8).also { d.readFully(it) }
                        val bits = BitSet.valueOf(raw)
                        if (bits.length() > n) null else Have(h, n, bits)
                    }
                }
                T_HAVE_PIECE -> HavePiece(d.readUnsignedShort(), d.readUnsignedShort())
                T_REQUEST -> {
                    val h = d.readUnsignedShort(); val p = d.readUnsignedShort(); val bl = d.readUnsignedShort(); val c = d.readUnsignedByte()
                    if (c !in 1..MAX_REQUEST_BLOCKS) null else Request(h, p, bl, c)
                }
                T_CANCEL -> Cancel(d.readUnsignedShort(), d.readUnsignedShort())
                T_BLOCK -> {
                    val h = d.readUnsignedShort(); val p = d.readUnsignedShort(); val bl = d.readUnsignedShort(); val len = d.readUnsignedShort()
                    if (len !in 1..AvatarManifest.BLOCK_SIZE) null else Block(h, p, bl, ByteArray(len).also { d.readFully(it) })
                }
                T_REJECT -> Reject(d.readUnsignedShort(), d.readUnsignedShort())
                T_PING -> Ping(d.readLong())
                T_PONG -> Pong(d.readLong())
                T_CLOSE -> {
                    val len = d.readUnsignedByte()
                    if (len > 64) null else Close(String(ByteArray(len).also { d.readFully(it) }, Charsets.UTF_8))
                }
                else -> null
            }
            if (d.available() != 0) null else m
        } catch (e: EOFException) {
            null
        }
    }
}
