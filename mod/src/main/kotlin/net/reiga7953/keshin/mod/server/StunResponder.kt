package net.reiga7953.keshin.mod.server

import net.reiga7953.keshin.mod.KeshinMod
import net.reiga7953.keshin.p2p.Endpoint
import net.reiga7953.keshin.p2p.Stun
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.DatagramChannel

/**
 * 外向きのアドレスを調べる UDP の受付。STUN の Binding 要求にだけ、見えた送り元を返す。
 *
 * 返事は要求とほぼ同じ大きさ（約 1.6 倍）で、送り元 1 つにつき毎秒 10 回までに抑えるので、
 * 他人への攻撃の踏み台にはなりにくい。サーバー設定の udpPort が 0 なら開かない。
 */
object StunResponder {
    @Volatile
    var port: Int = 0
        private set

    private var channel: DatagramChannel? = null
    private var thread: Thread? = null

    fun start(configuredPort: Int) {
        stop()
        if (configuredPort == 0) return
        val ch = try {
            DatagramChannel.open().bind(InetSocketAddress(configuredPort))
        } catch (e: Exception) {
            KeshinMod.LOGGER.warn("UDP の受付をポート {} で開けませんでした: {}", configuredPort, e.toString())
            return
        }
        channel = ch
        port = configuredPort
        thread = Thread({ loop(ch) }, "keshin-stun").apply { isDaemon = true; start() }
        KeshinMod.LOGGER.info("UDP の受付をポート {} で開きました", configuredPort)
    }

    fun stop() {
        port = 0
        runCatching { channel?.close() }
        channel = null
        thread = null
    }

    private fun loop(ch: DatagramChannel) {
        val buf = ByteBuffer.allocate(1500)
        val counts = HashMap<java.net.InetAddress, IntArray>() // [秒, 回数]
        while (ch.isOpen) {
            try {
                buf.clear()
                val from = ch.receive(buf) as? InetSocketAddress ?: continue
                buf.flip()
                if (buf.remaining() !in 20..548) continue
                val sec = (System.currentTimeMillis() / 1000).toInt()
                val c = counts.getOrPut(from.address) { intArrayOf(sec, 0) }
                if (c[0] != sec) { c[0] = sec; c[1] = 0 }
                if (++c[1] > 10) continue
                if (counts.size > 4096) counts.clear()
                val req = ByteArray(buf.remaining()).also { buf.get(it) }
                val resp = Stun.response(req, Endpoint.of(from)) ?: continue
                ch.send(ByteBuffer.wrap(resp), from)
            } catch (e: java.nio.channels.ClosedChannelException) {
                return
            } catch (e: Exception) {
                KeshinMod.LOGGER.debug("UDP の受付でエラー: {}", e.toString())
            }
        }
    }
}
