package net.reiga7953.keshin.p2p

import java.nio.ByteBuffer
import java.security.SecureRandom

/**
 * 外から見た自分のアドレスを調べるための STUN（RFC 5389）の最小限。
 * 「Binding 要求」を送り、返ってきた XOR-MAPPED-ADDRESS を読むだけ。
 * サーバー側の小さな受付（[response]）も同じ形で返すので、公開 STUN サーバーとサーバーの受付を同じ手順で使える。
 */
object Stun {
    private const val MAGIC = 0x2112A442
    private const val BINDING_REQUEST = 0x0001
    private const val BINDING_SUCCESS = 0x0101
    private const val ATTR_MAPPED = 0x0001
    private const val ATTR_XOR_MAPPED = 0x0020
    private val random = SecureRandom()

    class Request(val transactionId: ByteArray, val bytes: ByteArray)

    fun request(): Request {
        val tx = ByteArray(12).also { random.nextBytes(it) }
        val b = ByteBuffer.allocate(20).putShort(BINDING_REQUEST.toShort()).putShort(0).putInt(MAGIC).put(tx).array()
        return Request(tx, b)
    }

    /** 返事から外向きのアドレスを読む。違う取引や壊れた返事なら null */
    fun parseResponse(b: ByteArray, transactionId: ByteArray): Endpoint? {
        if (b.size < 20) return null
        val buf = ByteBuffer.wrap(b)
        if (buf.short.toInt() and 0xFFFF != BINDING_SUCCESS) return null
        val len = buf.short.toInt() and 0xFFFF
        if (buf.int != MAGIC || 20 + len > b.size) return null
        val tx = ByteArray(12).also { buf.get(it) }
        if (!tx.contentEquals(transactionId)) return null
        var mapped: Endpoint? = null
        val end = 20 + len
        while (buf.position() + 4 <= end) {
            val type = buf.short.toInt() and 0xFFFF
            val alen = buf.short.toInt() and 0xFFFF
            val start = buf.position()
            if (start + alen > end) return null
            if ((type == ATTR_XOR_MAPPED || type == ATTR_MAPPED) && alen >= 8) {
                buf.get()
                val family = buf.get().toInt()
                var port = buf.short.toInt() and 0xFFFF
                val addr = ByteArray(if (family == 1) 4 else if (family == 2) 16 else 0)
                if (addr.isNotEmpty() && alen >= 4 + addr.size) {
                    buf.get(addr)
                    if (type == ATTR_XOR_MAPPED) {
                        port = port xor (MAGIC ushr 16)
                        val key = ByteBuffer.allocate(16).putInt(MAGIC).put(transactionId).array()
                        for (i in addr.indices) addr[i] = (addr[i].toInt() xor key[i].toInt()).toByte()
                    }
                    if (port != 0) {
                        val e = Endpoint(addr, port)
                        if (type == ATTR_XOR_MAPPED || mapped == null) mapped = e
                    }
                }
            }
            buf.position(start + ((alen + 3) and 3.inv()))
        }
        return mapped
    }

    /** サーバーの受付用。Binding 要求なら、見えた送り元を入れた返事を作る。それ以外は null（無視する） */
    fun response(request: ByteArray, observed: Endpoint): ByteArray? {
        if (request.size < 20) return null
        val buf = ByteBuffer.wrap(request)
        if (buf.short.toInt() and 0xFFFF != BINDING_REQUEST) return null
        buf.short
        if (buf.int != MAGIC) return null
        val tx = ByteArray(12).also { buf.get(it) }
        val key = ByteBuffer.allocate(16).putInt(MAGIC).put(tx).array()
        val addr = observed.address.copyOf()
        for (i in addr.indices) addr[i] = (addr[i].toInt() xor key[i].toInt()).toByte()
        val attrLen = 4 + addr.size
        val out = ByteBuffer.allocate(20 + 4 + attrLen)
        out.putShort(BINDING_SUCCESS.toShort()).putShort((4 + attrLen).toShort()).putInt(MAGIC).put(tx)
        out.putShort(ATTR_XOR_MAPPED.toShort()).putShort(attrLen.toShort())
        out.put(0).put(if (observed.isV6) 2 else 1).putShort((observed.port xor (MAGIC ushr 16)).toShort()).put(addr)
        return out.array()
    }
}
