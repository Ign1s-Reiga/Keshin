package net.reiga7953.keshin.p2p

import java.util.BitSet
import java.util.UUID

/**
 * 自分が持っているアバターを配り、欲しいアバターを近くの人から断片ごとに集める。
 *
 * - 受け取る側が「どの断片を誰から取るか」を決める。持っている人が少ない断片から取り、1つの断片は1人から受け取る
 * - 届かないブロックは受け取る側が頼み直す。相手ごとに一度に頼む量を、届けば増やし、遅れれば半分にする
 * - 断片の照合に失敗したら、その断片を送った相手を締め出し、別の相手から取り直す
 * - 配る量は [TokenBucket] で毎秒の上限を守る
 *
 * 通信そのもの（[Link]）とは切り離してあるので、試験では作り物の回線でつなげる。
 */
class SwarmNode(uploadBytesPerSec: Long, now: Long) {
    interface Link {
        val peerId: UUID
        fun send(m: WireMessage): Boolean
        fun close(reason: String)
    }

    /** 持っている（または受け取り途中の）アバター */
    internal class Content(val buffer: PieceBuffer) {
        val manifest get() = buffer.manifest
    }

    internal class Assignment(val peer: UUID, blockCount: Int) {
        val requested = BitSet(blockCount)
        val requestedAt = LongArray(blockCount)
        var lastReceive = 0L
    }

    internal class PeerDl {
        var have: BitSet? = null
        var inflight = 0
        var window = INITIAL_WINDOW
        var lastBlock = 0L
        var wantSentAt = 0L
    }

    inner class Download internal constructor(
        val manifest: AvatarManifest,
        internal val content: Content,
        val handle: Int,
        private val onDone: (ByteArray?) -> Unit,
    ) {
        internal val assignments = HashMap<Int, Assignment>()
        internal val peers = HashMap<UUID, PeerDl>()
        var lastProgress: Long = 0L
            internal set
        var finished = false
            internal set

        val progress: Float get() = content.buffer.completeCount.toFloat() / manifest.pieceCount

        /** その断片を1つでも持っている相手の数 */
        val holders: Int get() = peers.values.count { p -> p.have?.isEmpty == false }

        internal fun finish(data: ByteArray?) {
            finished = true
            onDone(data)
        }
    }

    private class Peer(val link: Link) {
        /** 相手の番号 → 相手が欲しがっているアバター */
        val wants = HashMap<Int, Content>()
        val queue = ArrayDeque<IntArray>() // [handle, piece, block]
    }

    private val contents = HashMap<String, Content>()
    private val downloads = HashMap<String, Download>()
    private val byHandle = HashMap<Int, Download>()
    private val peers = LinkedHashMap<UUID, Peer>()
    private val banned = HashSet<UUID>()
    private val upload = TokenBucket(uploadBytesPerSec, maxOf(uploadBytesPerSec / 4, 64L * 1024), now)
    private var nextHandle = 1
    private var rr = 0

    val peerIds: Set<UUID> get() = peers.keys

    fun isBanned(id: UUID) = id in banned

    // ------------------------------------------------------------------ 持っているもの

    /** 手元にそろっているアバターを、配れるものとして登録する */
    fun addComplete(manifest: AvatarManifest, storage: PieceStorage) {
        if (manifest.id in contents) return
        contents[manifest.id] = Content(PieceBuffer(manifest, storage, complete = true))
    }

    fun remove(id: String) {
        downloads.remove(id)?.let { d -> byHandle.remove(d.handle); peers.values.forEach { it.link.send(WireMessage.Unwant(d.handle)) } }
        contents.remove(id)
        peers.values.forEach { p -> p.wants.entries.removeIf { it.value.manifest.id == id }; p.queue.removeIf { q -> p.wants[q[0]] == null } }
    }

    fun has(id: String): Boolean = contents[id]?.buffer?.isComplete == true

    // ------------------------------------------------------------------ 受け取り

    /**
     * 受け取りを始める。そろって全体の照合に通ったら [onDone] にファイル全体を渡す。
     * 既に登録済みなら何もしない。
     */
    fun startDownload(manifest: AvatarManifest, storage: PieceStorage, now: Long, onDone: (ByteArray?) -> Unit): Download? {
        if (manifest.id in contents) return downloads[manifest.id]
        if (byHandle.size >= WireMessage.MAX_HANDLE) return null
        while (nextHandle in byHandle || nextHandle == 0) nextHandle = (nextHandle % WireMessage.MAX_HANDLE) + 1
        val content = Content(PieceBuffer(manifest, storage))
        val d = Download(manifest, content, nextHandle++, onDone)
        d.lastProgress = now
        contents[manifest.id] = content
        downloads[manifest.id] = d
        byHandle[d.handle] = d
        for (p in peers.values) want(p, d, now)
        return d
    }

    fun download(id: String): Download? = downloads[id]

    private fun want(p: Peer, d: Download, now: Long) {
        d.peers[p.link.peerId] = PeerDl().also { it.wantSentAt = now }
        p.link.send(WireMessage.Want(d.handle, d.manifest.idBytes))
    }

    // ------------------------------------------------------------------ 相手

    fun attach(link: Link, now: Long) {
        if (link.peerId in banned) { link.close("締め出し中"); return }
        if (link.peerId in peers) return
        val p = Peer(link)
        peers[link.peerId] = p
        for (d in downloads.values) if (!d.finished) want(p, d, now)
    }

    fun detach(id: UUID) {
        peers.remove(id) ?: return
        for (d in downloads.values) {
            d.peers.remove(id)
            unassignPeer(d, id)
        }
    }

    private fun ban(id: UUID, reason: String) {
        banned += id
        peers[id]?.link?.close(reason)
        detach(id)
    }

    fun onMessage(from: UUID, m: WireMessage, now: Long) {
        val p = peers[from] ?: return
        when (m) {
            is WireMessage.Want -> {
                if (p.wants.size >= MAX_WANTS_PER_PEER) return
                val c = contents[AvatarManifest.hex(m.avatarId)] ?: return
                p.wants[m.handle] = c
                p.link.send(WireMessage.Have(m.handle, c.manifest.pieceCount, c.buffer.haveBits()))
            }
            is WireMessage.Unwant -> { p.wants.remove(m.handle); p.queue.removeIf { it[0] == m.handle } }
            is WireMessage.Request -> onRequest(p, m)
            is WireMessage.Cancel -> p.queue.removeIf { it[0] == m.handle && it[1] == m.piece }
            is WireMessage.Have -> {
                val d = byHandle[m.handle] ?: return
                if (m.pieceCount != d.manifest.pieceCount) return
                d.peers.getOrPut(from) { PeerDl() }.have = m.bits.clone() as BitSet
            }
            is WireMessage.HavePiece -> {
                val d = byHandle[m.handle] ?: return
                if (m.piece !in 0 until d.manifest.pieceCount) return
                d.peers[from]?.let { it.have = (it.have ?: BitSet()).apply { set(m.piece) } }
            }
            is WireMessage.Block -> onBlock(from, m, now)
            is WireMessage.Reject -> {
                val d = byHandle[m.handle] ?: return
                d.peers[from]?.have?.clear(m.piece)
                val a = d.assignments[m.piece]
                if (a != null && a.peer == from) unassign(d, m.piece)
            }
            else -> {}
        }
    }

    private fun onRequest(p: Peer, m: WireMessage.Request) {
        val c = p.wants[m.handle] ?: return
        val man = c.manifest
        if (m.piece !in 0 until man.pieceCount || !c.buffer.has(m.piece)) {
            p.link.send(WireMessage.Reject(m.handle, m.piece)); return
        }
        val end = minOf(m.block + m.count, man.blockCount(m.piece))
        for (b in m.block until end) {
            if (p.queue.size >= MAX_QUEUE_PER_PEER) return
            p.queue.addLast(intArrayOf(m.handle, m.piece, b))
        }
    }

    private fun onBlock(from: UUID, m: WireMessage.Block, now: Long) {
        val d = byHandle[m.handle] ?: return
        val a = d.assignments[m.piece] ?: return
        if (a.peer != from || m.block !in 0 until d.manifest.blockCount(m.piece) || !a.requested[m.block]) return
        val pd = d.peers[from] ?: return
        a.requested.clear(m.block)
        pd.inflight = maxOf(0, pd.inflight - 1)
        pd.lastBlock = now
        a.lastReceive = now
        when (d.content.buffer.receive(m.piece, m.block, m.data)) {
            PieceBuffer.Result.Stored -> {
                pd.window = minOf(MAX_WINDOW, pd.window + 1)
                d.lastProgress = now
            }
            PieceBuffer.Result.PieceVerified -> {
                pd.window = minOf(MAX_WINDOW, pd.window + 1)
                d.lastProgress = now
                d.assignments.remove(m.piece)
                announcePiece(d.content, m.piece)
                if (d.content.buffer.isComplete) complete(d)
            }
            PieceBuffer.Result.PieceCorrupt -> {
                d.assignments.remove(m.piece)
                ban(from, "壊れた断片")
            }
            PieceBuffer.Result.Duplicate, PieceBuffer.Result.Invalid -> {}
        }
    }

    private fun announcePiece(c: Content, piece: Int) {
        for (p in peers.values) for ((h, wc) in p.wants) if (wc === c) p.link.send(WireMessage.HavePiece(h, piece))
    }

    private fun complete(d: Download) {
        downloads.remove(d.manifest.id)
        byHandle.remove(d.handle)
        for (p in peers.values) p.link.send(WireMessage.Unwant(d.handle))
        val data = d.content.buffer.assemble()
        if (data == null) contents.remove(d.manifest.id)
        d.finish(data)
    }

    private fun unassign(d: Download, piece: Int) {
        val a = d.assignments.remove(piece) ?: return
        d.peers[a.peer]?.let { it.inflight = maxOf(0, it.inflight - a.requested.cardinality()) }
        peers[a.peer]?.link?.send(WireMessage.Cancel(d.handle, piece))
        d.content.buffer.resetPiece(piece)
    }

    private fun unassignPeer(d: Download, id: UUID) {
        d.assignments.entries.filter { it.value.peer == id }.map { it.key }.forEach { piece ->
            d.assignments.remove(piece)
            d.content.buffer.resetPiece(piece)
        }
    }

    // ------------------------------------------------------------------ 毎回の処理

    fun tick(now: Long) {
        for (d in downloads.values.toList()) schedule(d, now)
        pumpUploads(now)
    }

    private fun schedule(d: Download, now: Long) {
        val man = d.manifest
        // 遅れたブロックを頼み直せるようにし、止まった相手から断片を引きはがす
        for ((piece, a) in d.assignments.entries.toList()) {
            val pd = d.peers[a.peer] ?: continue
            if (a.requested.cardinality() > 0 && now - maxOf(a.lastReceive, a.requestedAt.max()) > STALL_MS) {
                unassign(d, piece); pd.window = INITIAL_WINDOW; continue
            }
            var i = a.requested.nextSetBit(0)
            var timedOut = false
            while (i >= 0) {
                if (now - a.requestedAt[i] > BLOCK_TIMEOUT_MS) {
                    a.requested.clear(i); pd.inflight = maxOf(0, pd.inflight - 1); timedOut = true
                }
                i = a.requested.nextSetBit(i + 1)
            }
            if (timedOut) pd.window = maxOf(MIN_WINDOW, pd.window / 2)
        }
        // 返事（Have）がない相手には、欲しいものを伝え直す（UDP なので届かないことがある）
        for ((id, pd) in d.peers) {
            if (pd.have == null && now - pd.wantSentAt >= WANT_RETRY_MS) {
                pd.wantSentAt = now
                peers[id]?.link?.send(WireMessage.Want(d.handle, man.idBytes))
            }
        }
        // 持っている人の数（少ない断片から取る）
        val rarity = IntArray(man.pieceCount)
        for (pd in d.peers.values) pd.have?.let { h -> var i = h.nextSetBit(0); while (i in 0 until man.pieceCount) { rarity[i]++; i = h.nextSetBit(i + 1) } }

        for ((id, pd) in d.peers) {
            val have = pd.have ?: continue
            val p = peers[id] ?: continue
            while (pd.inflight < pd.window) {
                var sent = false
                for ((piece, a) in d.assignments) {
                    if (a.peer != id) continue
                    val run = nextRun(d, piece, a, pd.window - pd.inflight) ?: continue
                    for (b in run.first until run.first + run.second) { a.requested.set(b); a.requestedAt[b] = now }
                    pd.inflight += run.second
                    p.link.send(WireMessage.Request(d.handle, piece, run.first, run.second))
                    sent = true
                    break
                }
                if (sent) continue
                // 新しい断片を受け持ってもらう
                var best = -1
                for (piece in 0 until man.pieceCount) {
                    if (!have[piece] || d.content.buffer.has(piece) || piece in d.assignments) continue
                    if (best < 0 || rarity[piece] < rarity[best]) best = piece
                }
                if (best < 0) break
                d.assignments[best] = Assignment(id, man.blockCount(best)).also { it.lastReceive = now }
            }
        }
    }

    /** 断片 [piece] の、まだ頼んでいない連続したブロック（開始, 個数） */
    private fun nextRun(d: Download, piece: Int, a: Assignment, room: Int): Pair<Int, Int>? {
        val n = d.manifest.blockCount(piece)
        var b = 0
        while (b < n && (a.requested[b] || d.content.buffer.hasBlock(piece, b))) b++
        if (b >= n) return null
        var e = b
        while (e < n && e - b < minOf(room, WireMessage.MAX_REQUEST_BLOCKS) && !a.requested[e] && !d.content.buffer.hasBlock(piece, e)) e++
        return b to (e - b)
    }

    private fun pumpUploads(now: Long) {
        val list = peers.values.filter { it.queue.isNotEmpty() }
        if (list.isEmpty()) return
        var idle = 0
        while (idle < list.size) {
            rr = (rr + 1) % list.size
            val p = list[rr]
            val q = p.queue.firstOrNull()
            if (q == null) { idle++; continue }
            val c = p.wants[q[0]]
            val data = c?.buffer?.readBlock(q[1], q[2])
            if (data == null) { p.queue.removeFirst(); continue }
            if (!upload.take(data.size, now)) return
            p.queue.removeFirst()
            p.link.send(WireMessage.Block(q[0], q[1], q[2], data))
            idle = 0
        }
    }

    companion object {
        const val INITIAL_WINDOW = 32
        const val MIN_WINDOW = 4
        const val MAX_WINDOW = 512
        const val BLOCK_TIMEOUT_MS = 3_000L
        const val STALL_MS = 15_000L
        const val WANT_RETRY_MS = 2_000L
        const val MAX_WANTS_PER_PEER = 64
        const val MAX_QUEUE_PER_PEER = 2048
    }
}
