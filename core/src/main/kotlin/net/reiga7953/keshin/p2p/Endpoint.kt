package net.reiga7953.keshin.p2p

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.util.UUID

/**
 * 相手の UDP の宛先。IP アドレスは数字で書いたものだけを受け付ける（名前解決はしない）。
 */
data class Endpoint(val address: ByteArray, val port: Int) {
    init {
        require(address.size == 4 || address.size == 16) { "IP アドレスの長さが不正です" }
        require(port in 1..65535) { "ポート番号が不正です" }
    }

    val isV6: Boolean get() = address.size == 16

    fun toInet(): InetSocketAddress = InetSocketAddress(InetAddress.getByAddress(address), port)

    override fun equals(other: Any?): Boolean = other is Endpoint && other.port == port && other.address.contentEquals(address)
    override fun hashCode(): Int = address.contentHashCode() * 31 + port
    override fun toString(): String = if (isV6) "[${InetAddress.getByAddress(address).hostAddress}]:$port" else "${InetAddress.getByAddress(address).hostAddress}:$port"

    /**
     * 他人から受け取った候補として使ってよいか。
     * 自分の機械（ループバック）、全体宛て、マルチキャスト、範囲指定の要るリンクローカルは拒む。
     * 第三者への攻撃の踏み台にされないよう、穴あけの合図は少量・短時間だけ送る（[PeerSession]）。
     */
    fun isAcceptableRemote(): Boolean {
        val a = InetAddress.getByAddress(address)
        return !(a.isLoopbackAddress || a.isAnyLocalAddress || a.isMulticastAddress || a.isLinkLocalAddress) &&
            !(a is Inet4Address && address[0] == 255.toByte())
    }

    fun encode(): ByteArray = ByteBuffer.allocate(1 + address.size + 2).put(address.size.toByte()).put(address).putShort(port.toShort()).array()

    companion object {
        fun of(a: InetSocketAddress): Endpoint = Endpoint(a.address.address, a.port)

        fun of(a: InetAddress, port: Int): Endpoint = Endpoint(a.address, port)

        /** "1.2.3.4:5" / "[::1]:5" の形だけ読む */
        fun parse(s: String): Endpoint? {
            val (host, port) = if (s.startsWith("[")) {
                val end = s.indexOf("]:")
                if (end < 0) return null
                s.substring(1, end) to s.substring(end + 2)
            } else {
                val i = s.lastIndexOf(':')
                if (i < 0 || s.indexOf(':') != i) return null
                s.substring(0, i) to s.substring(i + 1)
            }
            val p = port.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            val ok = if (s.startsWith("[")) host.all { it.isLetterOrDigit() || it == ':' || it == '.' } && ':' in host
            else host.split('.').let { parts -> parts.size == 4 && parts.all { it.toIntOrNull()?.let { n -> n in 0..255 } == true } }
            if (!ok) return null
            return try { Endpoint(InetAddress.getByName(host).address, p) } catch (e: Exception) { null }
        }

        fun decode(buf: ByteBuffer): Endpoint? {
            if (buf.remaining() < 1) return null
            val len = buf.get().toInt()
            if ((len != 4 && len != 16) || buf.remaining() < len + 2) return null
            val a = ByteArray(len).also { buf.get(it) }
            val port = buf.short.toInt() and 0xFFFF
            return if (port == 0) null else Endpoint(a, port)
        }
    }
}

/** 接続の申し込みや返事に入れる、自分の候補と一時的な公開鍵 */
class PeerOffer(val candidates: List<Endpoint>, val publicKey: ByteArray) {
    init {
        require(candidates.size <= MAX_CANDIDATES) { "候補が多すぎます" }
        require(publicKey.size == 32) { "公開鍵の長さが不正です" }
    }

    fun encode(): ByteArray {
        val parts = candidates.map { it.encode() }
        val buf = ByteBuffer.allocate(32 + 1 + parts.sumOf { it.size })
        buf.put(publicKey).put(candidates.size.toByte())
        parts.forEach { buf.put(it) }
        return buf.array()
    }

    /** 相手の候補のうち、使ってよいものだけ。IPv6 を先に並べる */
    fun usableCandidates(): List<Endpoint> = candidates.filter { it.isAcceptableRemote() }.distinct().sortedByDescending { it.isV6 }

    companion object {
        const val MAX_CANDIDATES = 8

        fun decode(b: ByteArray): PeerOffer? {
            if (b.size < 33 || b.size > 33 + MAX_CANDIDATES * 19) return null
            val buf = ByteBuffer.wrap(b)
            val key = ByteArray(32).also { buf.get(it) }
            val n = buf.get().toInt()
            if (n !in 0..MAX_CANDIDATES) return null
            val list = ArrayList<Endpoint>(n)
            repeat(n) { list += Endpoint.decode(buf) ?: return null }
            if (buf.hasRemaining()) return null
            return PeerOffer(list, key)
        }
    }
}

/**
 * つないでよい相手かどうかの設定。P2P は最初から有効で、使いたくない人だけ切る（オプトアウト）。
 * ホワイトリストをオンにすると、一覧にある UUID の人とだけつなぐ。
 */
data class P2pSettings(
    val enabled: Boolean = true,
    val whitelistEnabled: Boolean = false,
    val whitelist: Set<UUID> = emptySet(),
    val maxPeers: Int = 8,
    /** 他の人へ配る量の上限（KB/秒） */
    val uploadKiBps: Int = 1024,
    val stunServers: List<String> = listOf("stun.cloudflare.com:3478"),
) {
    /** [other] と、今 [connected] 本つないでいるときに新しくつないでよいか */
    fun allows(other: UUID, connected: Int): Boolean =
        enabled && connected < maxPeers && (!whitelistEnabled || other in whitelist)
}

/** 1 秒あたりの量を抑える。[ratePerSec] まで、[burst] までためられる */
class TokenBucket(private val ratePerSec: Long, private val burst: Long, private var last: Long) {
    private var tokens = burst.toDouble()

    fun take(amount: Int, now: Long): Boolean {
        refill(now)
        if (tokens < amount) return false
        tokens -= amount
        return true
    }

    fun available(now: Long): Long { refill(now); return tokens.toLong() }

    private fun refill(now: Long) {
        if (now > last) {
            tokens = minOf(burst.toDouble(), tokens + (now - last) * ratePerSec / 1000.0)
            last = now
        }
    }
}

/** 外から届く IPv6 アドレスか（ループバック・リンクローカル・一意ローカルなどを除く） */
fun Inet6Address.isGlobalUnicast(): Boolean =
    !(isLoopbackAddress || isLinkLocalAddress || isSiteLocalAddress || isMulticastAddress || isAnyLocalAddress) &&
        (address[0].toInt() and 0xFE) != 0xFC // 一意ローカル（fc00::/7）を除く
