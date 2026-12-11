package net.reiga7953.keshin.p2p

import java.nio.ByteBuffer
import java.util.UUID

/**
 * 1人の相手との UDP の接続。穴あけ、暗号化、生存確認だけを受け持ち、中身の扱いは [SwarmNode] に渡す。
 *
 * UDP の送受信そのものは外から渡す（[sendDatagram] と [handleDatagram]）ので、試験では作り物の回線でつなげる。
 *
 * パケットの形（すべて改ざん検出付き）:
 * ```
 * u8 種類 (1 = 穴あけ, 2 = 穴あけの返事, 3 = 通信文) / i32 送り手の印 / u64 番号 / 暗号文 + 16 バイトの検査値
 * ```
 * 送り元のアドレスではなく「印」で接続を見分けるので、相手のルーターが途中でポートを変えても続けられる。
 */
class PeerSession(
    val remoteId: UUID,
    private val channel: SecureChannel,
    candidates: List<Endpoint>,
    private val sendDatagram: (Endpoint, ByteArray) -> Unit,
    now: Long,
) {
    enum class State { PUNCHING, CONNECTED, CLOSED }

    var state: State = State.PUNCHING
        private set
    var remote: Endpoint? = null
        private set
    var closeReason: String? = null
        private set

    /** 通信文を受け取ったとき（[WireMessage.Ping] などの接続用のものは除く） */
    var onMessage: (WireMessage) -> Unit = {}

    /** 自分が受け取るパケットの印。複数の接続を1つの UDP の口で受けるときの振り分けに使う */
    val recvTag: Int get() = channel.recvTag

    private val candidates = candidates.take(PeerOffer.MAX_CANDIDATES)
    private val started = now
    private var lastPunch = now - PUNCH_INTERVAL_MS
    private var lastRecv = now
    private var lastSend = now
    private var pingNonce = 0L

    fun tick(now: Long) {
        when (state) {
            State.PUNCHING -> {
                if (now - started > PUNCH_TIMEOUT_MS) { close("穴あけに失敗", notify = false); return }
                if (now - lastPunch >= PUNCH_INTERVAL_MS) {
                    lastPunch = now
                    for (c in candidates) send(c, TYPE_PUNCH, ByteArray(0))
                }
            }
            State.CONNECTED -> {
                if (now - lastRecv > IDLE_TIMEOUT_MS) { close("応答なし", notify = false); return }
                if (now - lastSend >= KEEPALIVE_MS) sendMessage(WireMessage.Ping(++pingNonce), now)
            }
            State.CLOSED -> {}
        }
    }

    /**
     * 受け取った UDP パケットを渡す。この接続のものなら true。
     * 検査に通らないものは黙って捨てる（返事をしないので、他人の探りに反応しない）。
     */
    fun handleDatagram(from: Endpoint, bytes: ByteArray, now: Long): Boolean {
        if (state == State.CLOSED || bytes.size < 5) return false
        val tag = ByteBuffer.wrap(bytes, 1, 4).int
        if (tag != channel.recvTag) return false
        val type = bytes[0].toInt()
        val header = bytes.copyOfRange(0, 5)
        val plain = channel.open(header, bytes.copyOfRange(5, bytes.size)) ?: return true
        lastRecv = now
        when (type) {
            TYPE_PUNCH -> {
                connect(from)
                send(from, TYPE_PUNCH_ACK, ByteArray(0))
                lastSend = now
            }
            TYPE_PUNCH_ACK -> connect(from)
            TYPE_DATA -> {
                if (state != State.CONNECTED) connect(from)
                // 相手のルーターがポートを変えたら、新しい宛先に切り替える（認証済みのパケットだけで判断する）
                if (remote != from) remote = from
                when (val m = WireMessage.decode(plain)) {
                    null -> {}
                    is WireMessage.Ping -> sendMessage(WireMessage.Pong(m.nonce), now)
                    is WireMessage.Pong -> {}
                    is WireMessage.Close -> close(m.reason, notify = false)
                    else -> onMessage(m)
                }
            }
        }
        return true
    }

    private fun connect(from: Endpoint) {
        if (state == State.PUNCHING) {
            state = State.CONNECTED
            remote = from
        }
    }

    fun sendMessage(m: WireMessage, now: Long): Boolean {
        val to = remote
        if (state != State.CONNECTED || to == null) return false
        send(to, TYPE_DATA, WireMessage.encode(m))
        lastSend = now
        return true
    }

    fun close(reason: String, notify: Boolean = true) {
        if (state == State.CLOSED) return
        if (notify && state == State.CONNECTED) remote?.let { send(it, TYPE_DATA, WireMessage.encode(WireMessage.Close(reason))) }
        state = State.CLOSED
        closeReason = reason
    }

    private fun send(to: Endpoint, type: Int, plain: ByteArray) {
        val header = ByteBuffer.allocate(5).put(type.toByte()).putInt(channel.sendTag).array()
        sendDatagram(to, header + channel.seal(header, plain))
    }

    companion object {
        const val TYPE_PUNCH = 1
        const val TYPE_PUNCH_ACK = 2
        const val TYPE_DATA = 3
        const val PUNCH_INTERVAL_MS = 250L
        const val PUNCH_TIMEOUT_MS = 10_000L
        const val KEEPALIVE_MS = 5_000L
        const val IDLE_TIMEOUT_MS = 20_000L

        /** 受け取ったパケットの印（振り分け用）。短すぎれば null */
        fun tagOf(bytes: ByteArray): Int? = if (bytes.size >= 5) ByteBuffer.wrap(bytes, 1, 4).int else null
    }
}
