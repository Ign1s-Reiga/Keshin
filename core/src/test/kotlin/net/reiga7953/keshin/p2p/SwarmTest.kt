package net.reiga7953.keshin.p2p

import java.util.UUID
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 作り物の回線で、近くの人から断片を集める流れ全体を試す */
class SwarmTest {
    private class Sim(val loss: Double, seed: Int) {
        val rnd = Random(seed)
        var now = 0L
        val nodes = LinkedHashMap<UUID, SwarmNode>()
        val inFlight = ArrayList<Triple<UUID, UUID, WireMessage>>()
        val corrupt = HashSet<UUID>()
        val links = HashMap<Pair<UUID, UUID>, Boolean>()
        var delivered = 0

        fun add(id: UUID, rate: Long = 512 * 1024): SwarmNode = SwarmNode(rate, now).also { nodes[id] = it }

        fun connect(x: UUID, y: UUID) {
            links[x to y] = true; links[y to x] = true
            nodes.getValue(x).attach(link(x, y), now)
            nodes.getValue(y).attach(link(y, x), now)
        }

        fun disconnect(x: UUID, y: UUID) {
            links.remove(x to y); links.remove(y to x)
            nodes[x]?.detach(y); nodes[y]?.detach(x)
        }

        private fun link(from: UUID, to: UUID) = object : SwarmNode.Link {
            override val peerId = to
            override fun send(m: WireMessage): Boolean {
                if (links[from to to] != true) return false
                var msg = m
                if (from in corrupt && m is WireMessage.Block) msg = m.copy(data = m.data.copyOf().also { it[0] = (it[0] + 1).toByte() })
                // 実物と同じく、符号化して読み直す
                val wire = WireMessage.decode(WireMessage.encode(msg))!!
                if (rnd.nextDouble() >= loss) inFlight += Triple(from, to, wire)
                return true
            }
            override fun close(reason: String) { disconnect(from, to) }
        }

        fun step(ms: Long = 20) {
            now += ms
            val batch = ArrayList(inFlight); inFlight.clear()
            for ((f, t, m) in batch) if (links[f to t] == true) { nodes[t]?.onMessage(f, m, now); delivered++ }
            nodes.values.toList().forEach { it.tick(now) }
        }
    }

    private val seedA = UUID.randomUUID()
    private val bad = UUID.randomUUID()
    private val leechC = UUID.randomUUID()
    private val leechD = UUID.randomUUID()

    @Test
    fun downloadsFromSeveralPeersWithLossAndBansCorruptPeer() {
        val data = Random(7).nextBytes(1_500_000)
        val m = AvatarManifest.build(data, 64 * 1024)
        val sim = Sim(loss = 0.1, seed = 3)
        sim.add(seedA).addComplete(m, MemoryStorage.of(data))
        sim.add(bad).addComplete(m, MemoryStorage.of(data))
        sim.corrupt += bad
        val c = sim.add(leechC)
        val d = sim.add(leechD)
        var gotC: ByteArray? = null; var gotD: ByteArray? = null
        c.startDownload(m, MemoryStorage(m.fileSize), sim.now) { gotC = it }
        sim.connect(leechC, seedA); sim.connect(leechC, bad)
        repeat(50) { sim.step() }
        // D は後から来て、A と受け取り途中の C からも取る
        d.startDownload(m, MemoryStorage(m.fileSize), sim.now) { gotD = it }
        sim.connect(leechD, seedA); sim.connect(leechD, leechC)
        var steps = 0
        while ((gotC == null || gotD == null) && steps < 3000) { sim.step(); steps++ }
        assertNotNull(gotC, "C が受け取れていない"); assertNotNull(gotD, "D が受け取れていない")
        assertContentEquals(data, gotC); assertContentEquals(data, gotD)
        assertTrue(c.isBanned(bad), "壊れた断片を送った相手は締め出す")
        assertTrue(c.has(m.id) && d.has(m.id), "受け取ったものは次から配れる")
        assertTrue(sim.now < 30_000, "時間がかかりすぎ: ${sim.now} ms")
    }

    @Test
    fun uploadRateIsLimited() {
        val data = Random(8).nextBytes(400_000)
        val m = AvatarManifest.build(data, 64 * 1024)
        val sim = Sim(loss = 0.0, seed = 1)
        sim.add(seedA, rate = 100 * 1024).addComplete(m, MemoryStorage.of(data))
        var got: ByteArray? = null
        sim.add(leechC).startDownload(m, MemoryStorage(m.fileSize), 0) { got = it }
        sim.connect(leechC, seedA)
        while (got == null && sim.now < 20_000) sim.step()
        assertNotNull(got)
        // 毎秒 100 KB なら 400 KB に約 3.4 秒（最初にためた分を除く）以上かかる
        assertTrue(sim.now >= 3_000, "速すぎる: ${sim.now} ms")
    }

    @Test
    fun noHoldersMeansNoProgress() {
        val data = Random(9).nextBytes(100_000)
        val m = AvatarManifest.build(data, 16 * 1024)
        val sim = Sim(loss = 0.0, seed = 1)
        sim.add(seedA) // 持っていない
        val dl = sim.add(leechC).startDownload(m, MemoryStorage(m.fileSize), 0) { }!!
        sim.connect(leechC, seedA)
        repeat(100) { sim.step() }
        assertEquals(0, dl.holders)
        assertEquals(0f, dl.progress)
    }

    @Test
    fun peerLeavingMidwayIsRecoveredFromAnother() {
        val data = Random(10).nextBytes(800_000)
        val m = AvatarManifest.build(data, 64 * 1024)
        val sim = Sim(loss = 0.0, seed = 2)
        sim.add(seedA, rate = 200 * 1024).addComplete(m, MemoryStorage.of(data))
        sim.add(leechD, rate = 200 * 1024).addComplete(m, MemoryStorage.of(data))
        var got: ByteArray? = null
        sim.add(leechC).startDownload(m, MemoryStorage(m.fileSize), 0) { got = it }
        sim.connect(leechC, seedA); sim.connect(leechC, leechD)
        repeat(60) { sim.step() }
        sim.disconnect(leechC, seedA)
        while (got == null && sim.now < 30_000) sim.step()
        assertContentEquals(data, got)
        assertFalse(sim.nodes.getValue(leechC).isBanned(seedA))
    }

    @Test
    fun sessionsPunchEncryptAndClose() {
        val ka = EphemeralKey.generate(); val kb = EphemeralKey.generate()
        val ida = UUID.randomUUID(); val idb = UUID.randomUUID()
        val epA = Endpoint.parse("198.51.100.1:1000")!!; val epB = Endpoint.parse("203.0.113.2:2000")!!
        val net = ArrayList<Triple<Endpoint, Endpoint, ByteArray>>()
        lateinit var sa: PeerSession; lateinit var sb: PeerSession
        // A の候補には使えない宛先も混ぜる。B は A の候補を知らない（A 側からの合図で宛先を覚える）
        sa = PeerSession(idb, SecureChannel.derive(ka, kb.publicRaw, ida, idb, true), listOf(Endpoint.parse("192.0.2.9:9")!!, epB), { to, b -> net += Triple(epA, to, b) }, 0)
        sb = PeerSession(ida, SecureChannel.derive(kb, ka.publicRaw, idb, ida, false), emptyList(), { to, b -> net += Triple(epB, to, b) }, 0)
        val gotA = ArrayList<WireMessage>(); val gotB = ArrayList<WireMessage>()
        sa.onMessage = { gotA += it }; sb.onMessage = { gotB += it }
        var now = 0L
        fun pump() {
            repeat(5) {
                val batch = ArrayList(net); net.clear()
                for ((from, to, b) in batch) when (to) { epA -> sa.handleDatagram(from, b, now); epB -> sb.handleDatagram(from, b, now) }
            }
        }
        sa.tick(now); sb.tick(now); pump()
        assertEquals(PeerSession.State.CONNECTED, sa.state)
        assertEquals(PeerSession.State.CONNECTED, sb.state)
        assertEquals(epA, sb.remote)
        assertTrue(sa.sendMessage(WireMessage.HavePiece(1, 2), now)); pump()
        assertEquals(listOf<WireMessage>(WireMessage.HavePiece(1, 2)), gotB)
        // 関係のないパケットや再送は無視する
        assertFalse(sb.handleDatagram(epA, byteArrayOf(3, 0, 0, 0, 0, 1), now))
        // 生存確認
        now = 6_000; sa.tick(now); sb.tick(now); pump()
        now = 12_000; sa.tick(now); sb.tick(now); pump()
        assertEquals(PeerSession.State.CONNECTED, sa.state)
        sb.close("終わり"); pump()
        assertEquals(PeerSession.State.CLOSED, sa.state)
        assertEquals("終わり", sa.closeReason)
        assertTrue(gotA.isEmpty())
    }

    @Test
    fun punchingGivesUp() {
        val ka = EphemeralKey.generate(); val kb = EphemeralKey.generate()
        var sent = 0
        val s = PeerSession(UUID.randomUUID(), SecureChannel.derive(ka, kb.publicRaw, UUID.randomUUID(), UUID.randomUUID(), true),
            listOf(Endpoint.parse("192.0.2.1:1")!!), { _, _ -> sent++ }, 0)
        var now = 0L
        while (now <= 11_000) { s.tick(now); now += 50 }
        assertEquals(PeerSession.State.CLOSED, s.state)
        assertTrue(sent in 30..45, "合図の数: $sent")
        assertNull(s.remote)
    }
}
