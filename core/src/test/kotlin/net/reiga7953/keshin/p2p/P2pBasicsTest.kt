package net.reiga7953.keshin.p2p

import java.util.BitSet
import java.util.UUID
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class P2pBasicsTest {
    private val a = UUID.fromString("00000000-0000-0000-0000-00000000000a")
    private val b = UUID.fromString("00000000-0000-0000-0000-00000000000b")

    @Test
    fun manifestRoundTripAndVerify() {
        val data = Random(1).nextBytes(600_000)
        val m = AvatarManifest.build(data, 256 * 1024)
        assertEquals(3, m.pieceCount)
        assertEquals(600_000 - 2 * 262_144, m.pieceLength(2))
        val back = AvatarManifest.decode(m.encode())
        assertEquals(m.id, back.id)
        assertTrue(back.verifyPiece(1, data.copyOfRange(262_144, 524_288)))
        assertFalse(back.verifyPiece(1, data.copyOfRange(0, 262_144)))
        assertTrue(back.verifyFile(data))
        // 指定しなければ 256 KiB に分ける
        assertEquals(AvatarManifest.DEFAULT_PIECE, AvatarManifest.build(data).pieceSize)
    }

    @Test
    fun largeFilesUseLargerPiecesSoTheManifestFitsAPacket() {
        val mib = 1024L * 1024
        // 256 KiB の断片で目録が 30 KiB に収まるのは 958 個（約 239 MiB）まで
        assertEquals(256 * 1024, AvatarManifest.pieceSizeFor(100 * mib))
        assertEquals(256 * 1024, AvatarManifest.pieceSizeFor(958 * 256 * 1024L))
        assertEquals(512 * 1024, AvatarManifest.pieceSizeFor(958 * 256 * 1024L + 1))
        assertEquals(2 * 1024 * 1024, AvatarManifest.pieceSizeFor(AvatarManifest.MAX_FILE))
        for (size in listOf(1L, 230 * mib, 500 * mib, 959 * mib, AvatarManifest.MAX_FILE)) {
            assertTrue(AvatarManifest.encodedSize(size, AvatarManifest.pieceSizeFor(size)) <= AvatarManifest.MAX_ENCODED_BYTES, "$size")
        }
        assertFailsWith<IllegalArgumentException> { AvatarManifest.pieceSizeFor(AvatarManifest.MAX_FILE + 1) }
        // 断片 2 MiB の目録も読める。符号化した大きさは encodedSize と同じ
        val m = AvatarManifest.build(ByteArray(3 * 1024 * 1024), 2 * 1024 * 1024)
        assertEquals(AvatarManifest.encodedSize(m.fileSize, m.pieceSize), m.encode().size.toLong())
        assertEquals(m.id, AvatarManifest.decode(m.encode()).id)
        assertEquals(2048, m.blockCount(0))
    }

    @Test
    fun manifestRejectsBadInput() {
        val m = AvatarManifest.build(ByteArray(100_000), 65_536)
        val enc = m.encode()
        assertFailsWith<ManifestException> { AvatarManifest.decode(enc.copyOf(enc.size - 1)) }
        assertFailsWith<ManifestException> { AvatarManifest.decode(enc, maxFileBytes = 1000) }
        val wrongCount = enc.copyOf().also { it[it.size - 32 * 2 - 1] = 9 }
        assertFailsWith<ManifestException> { AvatarManifest.decode(wrongCount) }
        assertFailsWith<ManifestException> { AvatarManifest.decode(ByteArray(10)) }
    }

    @Test
    fun pieceBufferVerifiesPieces() {
        val data = Random(2).nextBytes(40_000)
        val m = AvatarManifest.build(data, 16_384)
        val buf = PieceBuffer(m, MemoryStorage(m.fileSize))
        // 断片 2（最後、短い）を正しく
        for (blk in 0 until m.blockCount(2)) {
            val off = 2 * 16_384 + blk * 1024
            val r = buf.receive(2, blk, data.copyOfRange(off, off + m.blockLength(2, blk)))
            assertEquals(if (blk == m.blockCount(2) - 1) PieceBuffer.Result.PieceVerified else PieceBuffer.Result.Stored, r)
        }
        assertTrue(buf.has(2))
        // 断片 0 を壊して
        for (blk in 0 until m.blockCount(0)) {
            val bytes = data.copyOfRange(blk * 1024, blk * 1024 + 1024).also { if (blk == 3) it[0] = (it[0] + 1).toByte() }
            val r = buf.receive(0, blk, bytes)
            if (blk == m.blockCount(0) - 1) assertEquals(PieceBuffer.Result.PieceCorrupt, r)
        }
        assertFalse(buf.has(0))
        assertEquals(PieceBuffer.Result.Invalid, buf.receive(0, 0, ByteArray(5)))
        assertNull(buf.assemble())
    }

    @Test
    fun wireMessagesRoundTrip() {
        val bits = BitSet().apply { set(0); set(9) }
        val msgs = listOf(
            WireMessage.Want(7, ByteArray(32) { it.toByte() }), WireMessage.Unwant(7),
            WireMessage.Have(7, 10, bits), WireMessage.HavePiece(7, 3),
            WireMessage.Request(7, 3, 5, 64), WireMessage.Cancel(7, 3),
            WireMessage.Block(7, 3, 5, ByteArray(1024) { 1 }), WireMessage.Reject(7, 3),
            WireMessage.Ping(42), WireMessage.Pong(42), WireMessage.Close("bye"),
        )
        for (m in msgs) {
            val back = WireMessage.decode(WireMessage.encode(m))!!

            assertEquals(m::class, back::class)
            when (m) {
                is WireMessage.Want -> assertContentEquals(m.avatarId, (back as WireMessage.Want).avatarId)
                is WireMessage.Block -> assertContentEquals(m.data, (back as WireMessage.Block).data)
                is WireMessage.Have -> assertEquals(m.bits, (back as WireMessage.Have).bits)
                else -> assertEquals(m, back)
            }
        }
    }

    @Test
    fun wireMessagesRejectGarbage() {
        assertNull(WireMessage.decode(byteArrayOf()))
        assertNull(WireMessage.decode(byteArrayOf(99)))
        assertNull(WireMessage.decode(WireMessage.encode(WireMessage.Ping(1)) + 0))
        val req = WireMessage.encode(WireMessage.Request(1, 1, 1, 1)).also { it[it.size - 1] = 0 }
        assertNull(WireMessage.decode(req))
        val have = WireMessage.encode(WireMessage.Have(1, 3, BitSet().apply { set(0) })).also { it[it.size - 1] = 0xFF.toByte() }
        assertNull(WireMessage.decode(have)) // 断片の数より先のビット
    }

    @Test
    fun secureChannelAgreesAndRejectsTampering() {
        val ka = EphemeralKey.generate(); val kb = EphemeralKey.generate()
        val ca = SecureChannel.derive(ka, kb.publicRaw, a, b, initiator = true)
        val cb = SecureChannel.derive(kb, ka.publicRaw, b, a, initiator = false)
        assertEquals(ca.sendTag, cb.recvTag)
        assertEquals(cb.sendTag, ca.recvTag)
        assertNotEquals(ca.sendTag, ca.recvTag)
        val h = byteArrayOf(3, 1, 2, 3, 4)
        val p1 = ca.seal(h, "hello".toByteArray())
        assertEquals("hello", String(cb.open(h, p1)!!))
        assertNull(cb.open(h, p1), "同じパケットの再送は拒む")
        val p2 = ca.seal(h, "x".toByteArray()).also { it[10] = (it[10] + 1).toByte() }
        assertNull(cb.open(h, p2))
        val p3 = ca.seal(h, "y".toByteArray())
        assertNull(cb.open(byteArrayOf(9, 9, 9, 9, 9), p3), "見出しの改ざんも見つける")
        // 少し順番が入れ替わっても受け取れる
        val q1 = ca.seal(h, "1".toByteArray()); val q2 = ca.seal(h, "2".toByteArray())
        assertEquals("2", String(cb.open(h, q2)!!)); assertEquals("1", String(cb.open(h, q1)!!))
        // 違う相手（UUID）として作った鍵では読めない
        val wrong = SecureChannel.derive(kb, ka.publicRaw, b, UUID.randomUUID(), initiator = false)
        assertNull(wrong.open(h, ca.seal(h, "z".toByteArray())))
    }

    @Test
    fun stunRequestResponse() {
        for (addr in listOf("203.0.113.5:40000", "[2001:db8::7]:5555")) {
            val observed = Endpoint.parse(addr)!!
            val req = Stun.request()
            val resp = Stun.response(req.bytes, observed)!!
            assertEquals(observed, Stun.parseResponse(resp, req.transactionId))
            assertNull(Stun.parseResponse(resp, ByteArray(12)))
        }
        assertNull(Stun.response(ByteArray(20), Endpoint.parse("1.2.3.4:5")!!))
    }

    @Test
    fun endpointsAndOffers() {
        assertEquals("1.2.3.4:5", Endpoint.parse("1.2.3.4:5").toString())
        assertNull(Endpoint.parse("example.com:5"))
        assertNull(Endpoint.parse("1.2.3:5"))
        assertNull(Endpoint.parse("1.2.3.4:0"))
        assertFalse(Endpoint.parse("127.0.0.1:5")!!.isAcceptableRemote())
        assertFalse(Endpoint.parse("[fe80::1]:5")!!.isAcceptableRemote())
        assertFalse(Endpoint.parse("224.0.0.1:5")!!.isAcceptableRemote())
        assertTrue(Endpoint.parse("192.168.1.2:5")!!.isAcceptableRemote())
        val offer = PeerOffer(listOf(Endpoint.parse("198.51.100.1:1000")!!, Endpoint.parse("[2001:db8::1]:2000")!!, Endpoint.parse("127.0.0.1:1")!!), ByteArray(32) { 5 })
        val back = PeerOffer.decode(offer.encode())!!
        assertEquals(offer.candidates, back.candidates)
        assertEquals(listOf("[2001:db8:0:0:0:0:0:1]:2000", "198.51.100.1:1000"), back.usableCandidates().map { it.toString() })
        assertNull(PeerOffer.decode(offer.encode() + 1))
    }

    @Test
    fun settingsWhitelist() {
        val s = P2pSettings()
        assertTrue(s.allows(a, 0), "初期値では誰とでもつなぐ（オプトアウト）")
        assertFalse(s.allows(a, 8), "同時接続数の上限")
        assertFalse(s.copy(enabled = false).allows(a, 0))
        val w = s.copy(whitelistEnabled = true, whitelist = setOf(b))
        assertFalse(w.allows(a, 0)); assertTrue(w.allows(b, 0))
        assertTrue(s.copy(whitelist = setOf(b)).allows(a, 0), "一覧があってもオフなら全員")
    }

    @Test
    fun tokenBucketLimitsRate() {
        val t = TokenBucket(1000, 1000, 0)
        assertTrue(t.take(1000, 0))
        assertFalse(t.take(1, 0))
        assertTrue(t.take(500, 500))
        assertFalse(t.take(600, 500))
    }
}
