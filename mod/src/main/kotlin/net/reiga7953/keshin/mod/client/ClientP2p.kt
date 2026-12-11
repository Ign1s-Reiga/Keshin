package net.reiga7953.keshin.mod.client

import net.reiga7953.keshin.mod.KeshinMod
import net.reiga7953.keshin.mod.network.PeerAnswerC2S
import net.reiga7953.keshin.mod.network.PeerOfferC2S
import net.reiga7953.keshin.p2p.AvatarManifest
import net.reiga7953.keshin.p2p.Endpoint
import net.reiga7953.keshin.p2p.EphemeralKey
import net.reiga7953.keshin.p2p.FileStorage
import net.reiga7953.keshin.p2p.P2pSettings
import net.reiga7953.keshin.p2p.PeerOffer
import net.reiga7953.keshin.p2p.PeerSession
import net.reiga7953.keshin.p2p.SecureChannel
import net.reiga7953.keshin.p2p.Stun
import net.reiga7953.keshin.p2p.SwarmNode
import net.reiga7953.keshin.p2p.WireMessage
import net.reiga7953.keshin.p2p.isGlobalUnicast
import net.minecraft.client.Minecraft
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.nio.ByteBuffer
import java.nio.channels.DatagramChannel
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * クライアントの P2P。専用のスレッドで UDP を受け、接続（[PeerSession]）と断片の受け渡し（[SwarmNode]）を回す。
 *
 * ゲームのスレッドからは [start] / [need] / [onOffer] などを呼ぶだけで、実際の処理は P2P のスレッドで行う。
 * 結果（受け取ったアバター、サーバーへ送る申し込み）はゲームのスレッドへ戻してから扱う。
 *
 * - つなぐのは、そのアバターを使っている近くの人だけ（サーバーが知らせた人）
 * - 申し込む前と、申し込みを受けたときに [P2pSettings.allows] で確かめる（ホワイトリスト）
 * - 両方から同時に申し込んだら、UUID の小さい方の申し込みを使う
 */
object ClientP2p {
    data class Status(val holders: Int, val progress: Float)

    /** アバターの識別子 → 受け取りの様子（ゲームのスレッドから読む） */
    val status = ConcurrentHashMap<String, Status>()

    @Volatile
    var running = false
        private set

    private val commands = ConcurrentLinkedQueue<() -> Unit>()
    private var thread: Thread? = null

    // ---------------------------------------------------------------- ここから下は P2P のスレッドだけが触る
    private var channel: DatagramChannel? = null
    private var selector: Selector? = null
    private var node: SwarmNode? = null
    private var selfId: UUID = UUID(0, 0)
    private var settings = P2pSettings()
    private var partialDir: Path? = null
    private var localPort = 0

    private val sessions = HashMap<UUID, PeerSession>()
    private val byTag = HashMap<Int, PeerSession>()
    private val attached = HashSet<UUID>()
    private val pendingOut = HashMap<UUID, Pair<EphemeralKey, Long>>()
    private val failedAt = HashMap<UUID, Long>()

    private class Want(val manifest: AvatarManifest, val holders: MutableSet<UUID>, val onDone: (ByteArray?) -> Unit)

    private val wants = HashMap<String, Want>()

    private var serverStun: InetSocketAddress? = null
    private val stunServers = ArrayList<InetSocketAddress>()
    private val stunTx = HashMap<String, Long>()
    private val mapped = LinkedHashSet<Endpoint>()
    private var candidates: List<Endpoint> = emptyList()
    private var lastGather = 0L
    private var lastMaintain = 0L

    // ================================================================ ゲームのスレッドから呼ぶ

    fun start(self: UUID, s: P2pSettings, workDir: Path) {
        stop()
        if (!s.enabled) return
        running = true
        post {
            selfId = self; settings = s
            partialDir = workDir.resolve("partial").also { d ->
                runCatching { Files.createDirectories(d); Files.list(d).use { it.forEach { f -> Files.deleteIfExists(f) } } }
            }
            val ch = DatagramChannel.open()
            ch.bind(InetSocketAddress(0))
            ch.configureBlocking(false)
            localPort = (ch.localAddress as InetSocketAddress).port
            val sel = Selector.open()
            ch.register(sel, SelectionKey.OP_READ)
            channel = ch; selector = sel
            node = SwarmNode(s.uploadKiBps * 1024L, now())
            resolveStunServers(s.stunServers)
            KeshinMod.LOGGER.info("P2P を UDP {} 番で始めました", localPort)
        }
        thread = Thread(::loop, "keshin-p2p").apply { isDaemon = true; start() }
    }

    fun stop() {
        if (!running) return
        running = false
        thread?.join(1000)
        thread = null
        commands.clear()
        status.clear()
    }

    /** サーバーの UDP 受付。サーバーの住所はゲームの接続先から取る */
    fun setServerStun(address: InetSocketAddress?) = post { serverStun = address; lastGather = 0 }

    /** 手元にそろっているアバターを、配れるものとして登録する */
    fun serve(manifest: AvatarManifest, file: Path) = post {
        val n = node ?: return@post
        runCatching { n.addComplete(manifest, FileStorage(file, manifest.fileSize, writable = false)) }
            .onFailure { KeshinMod.LOGGER.warn("配るファイルを開けません: {}", it.toString()) }
    }

    /**
     * アバターを集める。[holders] はそのアバターを使っている近くの人。
     * 何度呼んでもよく、2 回目以降は持っている人を足すだけ。そろったら [onDone] をゲームのスレッドで呼ぶ。
     */
    fun need(manifest: AvatarManifest, holders: Collection<UUID>, onDone: (ByteArray?) -> Unit) = post {
        val n = node ?: return@post
        val w = wants[manifest.id]
        if (w != null) { w.holders += holders; return@post }
        val dir = partialDir ?: return@post
        val storage = runCatching { FileStorage(dir.resolve("${manifest.id}.part"), manifest.fileSize, writable = true) }.getOrNull() ?: return@post
        val want = Want(manifest, holders.toMutableSet()) { bytes -> Minecraft.getInstance().execute { onDone(bytes) } }
        wants[manifest.id] = want
        n.startDownload(manifest, storage, now()) { bytes ->
            wants.remove(manifest.id)
            status.remove(manifest.id)
            want.onDone(bytes)
        }
    }

    fun forget(avatarId: String) = post { wants.remove(avatarId); node?.remove(avatarId); status.remove(avatarId) }

    /** その人が近くからいなくなった */
    fun peerLeft(id: UUID) = post {
        wants.values.forEach { it.holders -= id }
        sessions[id]?.close("範囲外")
    }

    fun connectedPeers(): Set<UUID> = connectedSnapshot

    @Volatile
    private var connectedSnapshot: Set<UUID> = emptySet()

    fun onOffer(from: UUID, bytes: ByteArray) = post { handleOffer(from, bytes) }

    fun onAnswer(from: UUID, accept: Boolean, bytes: ByteArray) = post { handleAnswer(from, accept, bytes) }

    private fun post(block: () -> Unit) {
        if (running) commands += block
    }

    // ================================================================ P2P のスレッド

    private fun now() = System.currentTimeMillis()

    private fun loop() {
        val buf = ByteBuffer.allocate(2048)
        try {
            while (running) {
                while (true) (commands.poll() ?: break).invoke()
                val sel = selector
                if (sel == null) { Thread.sleep(5); continue }
                sel.select(5)
                sel.selectedKeys().clear()
                val ch = channel ?: continue
                while (true) {
                    buf.clear()
                    val from = ch.receive(buf) as? InetSocketAddress ?: break
                    buf.flip()
                    val bytes = ByteArray(buf.remaining()).also { buf.get(it) }
                    onDatagram(from, bytes)
                }
                val t = now()
                if (t - lastMaintain >= 50) { lastMaintain = t; maintain(t) }
                node?.tick(t)
                if (t - lastGather >= 60_000) { lastGather = t; gather() }
            }
        } catch (e: Throwable) {
            KeshinMod.LOGGER.error("P2P のスレッドが止まりました", e)
        } finally {
            sessions.values.forEach { it.close("終了") }
            sessions.clear(); byTag.clear(); attached.clear(); pendingOut.clear(); wants.clear(); failedAt.clear()
            runCatching { selector?.close() }; runCatching { channel?.close() }
            selector = null; channel = null; node = null
            connectedSnapshot = emptySet()
        }
    }

    private fun sendRaw(to: Endpoint, bytes: ByteArray) {
        runCatching { channel?.send(ByteBuffer.wrap(bytes), to.toInet()) }
    }

    private fun onDatagram(from: InetSocketAddress, bytes: ByteArray) {
        // STUN の返事（4〜7 バイト目が STUN の決まった値で、取引番号が待っているもの）
        if (bytes.size >= 20 && ByteBuffer.wrap(bytes, 4, 4).int == 0x2112A442) {
            val tx = bytes.copyOfRange(8, 20)
            val key = tx.joinToString("") { "%02x".format(it) }
            if (stunTx.remove(key) != null) {
                Stun.parseResponse(bytes, tx)?.let { e -> mapped += e; while (mapped.size > 4) mapped.remove(mapped.first()); rebuildCandidates() }
                return
            }
        }
        val tag = PeerSession.tagOf(bytes) ?: return
        byTag[tag]?.handleDatagram(Endpoint.of(from), bytes, now())
    }

    /** 接続の状態を見て、つなぐ・外す */
    private fun maintain(t: Long) {
        val n = node ?: return
        for ((id, s) in sessions.entries.toList()) {
            s.tick(t)
            when (s.state) {
                PeerSession.State.CONNECTED -> if (attached.add(id)) n.attach(link(id, s), t)
                PeerSession.State.CLOSED -> {
                    sessions.remove(id); byTag.remove(s.recvTag)
                    if (attached.remove(id)) n.detach(id)
                    if (s.closeReason == "穴あけに失敗") failedAt[id] = t
                }
                PeerSession.State.PUNCHING -> {}
            }
        }
        pendingOut.entries.removeIf { (id, p) -> (t - p.second > 15_000).also { if (it) failedAt[id] = t } }
        // 欲しいアバターを使っている人へ申し込む
        for (w in wants.values) for (h in w.holders) {
            if (h == selfId || h in sessions || h in pendingOut || n.isBanned(h)) continue
            if ((failedAt[h] ?: Long.MIN_VALUE / 2) > t - 60_000) continue
            if (!settings.allows(h, sessions.size + pendingOut.size)) continue
            offer(h, t)
        }
        connectedSnapshot = attached.toSet()
        for (id in wants.keys) n.download(id)?.let { status[id] = Status(it.holders, it.progress) }
    }

    private fun link(id: UUID, s: PeerSession) = object : SwarmNode.Link {
        override val peerId = id
        override fun send(m: WireMessage) = s.sendMessage(m, now())
        override fun close(reason: String) = s.close(reason)
    }.also { l -> s.onMessage = { m -> node?.onMessage(id, m, now()) } }

    private fun offer(to: UUID, t: Long) {
        val key = EphemeralKey.generate()
        pendingOut[to] = key to t
        val bytes = PeerOffer(candidates, key.publicRaw).encode()
        Minecraft.getInstance().execute { ClientNetwork.sendToServer(PeerOfferC2S(to, bytes)) }
    }

    private fun handleOffer(from: UUID, bytes: ByteArray) {
        val n = node ?: return
        val offer = PeerOffer.decode(bytes) ?: return
        val allowed = !n.isBanned(from) && settings.allows(from, sessions.size + pendingOut.size - (if (from in pendingOut) 1 else 0))
        if (!allowed) {
            Minecraft.getInstance().execute { ClientNetwork.sendToServer(PeerAnswerC2S(from, false, ByteArray(0))) }
            return
        }
        if (from in pendingOut) {
            // 同時に申し込んだ: UUID の小さい方が申し込む側になる
            if (selfId < from) return
            pendingOut.remove(from)
        }
        sessions.remove(from)?.let { old -> old.close("つなぎ直し"); byTag.remove(old.recvTag); if (attached.remove(from)) n.detach(from) }
        val key = EphemeralKey.generate()
        val channel = runCatching { SecureChannel.derive(key, offer.publicKey, selfId, from, initiator = false) }.getOrNull() ?: return
        open(from, channel, offer)
        val answer = PeerOffer(candidates, key.publicRaw).encode()
        Minecraft.getInstance().execute { ClientNetwork.sendToServer(PeerAnswerC2S(from, true, answer)) }
    }

    private fun handleAnswer(from: UUID, accept: Boolean, bytes: ByteArray) {
        val (key, _) = pendingOut.remove(from) ?: return
        if (!accept) { failedAt[from] = now(); return }
        if (!settings.allows(from, sessions.size)) return
        val offer = PeerOffer.decode(bytes) ?: return
        val channel = runCatching { SecureChannel.derive(key, offer.publicKey, selfId, from, initiator = true) }.getOrNull() ?: return
        open(from, channel, offer)
    }

    private fun open(peer: UUID, channel: SecureChannel, offer: PeerOffer) {
        val s = PeerSession(peer, channel, offer.usableCandidates(), ::sendRaw, now())
        sessions[peer] = s
        byTag[s.recvTag] = s
    }

    // ---------------------------------------------------------------- 自分のアドレスの候補

    private fun resolveStunServers(list: List<String>) {
        // 名前解決は時間がかかることがあるので別のスレッドで行い、結果だけ戻す
        Thread({
            val out = list.flatMap { s ->
                val i = s.lastIndexOf(':')
                val port = s.substring(i + 1).toIntOrNull() ?: return@flatMap emptyList()
                runCatching { InetAddress.getAllByName(s.substring(0, i)).map { InetSocketAddress(it, port) } }.getOrDefault(emptyList())
            }
            post { stunServers.clear(); stunServers += out; lastGather = 0 }
        }, "keshin-p2p-dns").apply { isDaemon = true; start() }
    }

    private fun gather() {
        rebuildCandidates()
        val targets = listOfNotNull(serverStun) + stunServers
        stunTx.clear()
        for (t in targets) {
            val req = Stun.request()
            stunTx[req.transactionId.joinToString("") { "%02x".format(it) }] = now()
            runCatching { channel?.send(ByteBuffer.wrap(req.bytes), t) }
        }
    }

    private fun rebuildCandidates() {
        val local = ArrayList<Endpoint>()
        runCatching {
            for (ni in NetworkInterface.getNetworkInterfaces()) {
                if (!ni.isUp || ni.isLoopback || ni.isVirtual) continue
                for (a in ni.inetAddresses) {
                    when {
                        a is Inet6Address && a.isGlobalUnicast() -> local += Endpoint.of(a, localPort)
                        a is Inet4Address && a.isSiteLocalAddress -> local += Endpoint.of(a, localPort)
                    }
                }
            }
        }
        candidates = (mapped.toList() + local).distinct().sortedByDescending { it.isV6 }.take(PeerOffer.MAX_CANDIDATES)
    }
}
