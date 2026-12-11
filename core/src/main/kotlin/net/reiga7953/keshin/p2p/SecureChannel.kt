package net.reiga7953.keshin.p2p

import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.interfaces.XECPublicKey
import java.security.spec.NamedParameterSpec
import java.security.spec.XECPublicKeySpec
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 接続ごとの一時的な鍵。X25519 の鍵の組を毎回作り、公開鍵（32 バイト）だけをサーバー経由で相手に渡す。
 * Java 標準の機能だけを使う（Java 11 以降）。
 */
class EphemeralKey private constructor(private val pair: KeyPair) {
    /** 公開鍵の生の 32 バイト（リトルエンディアン） */
    val publicRaw: ByteArray = encodePublic(pair.public as XECPublicKey)

    fun agree(remotePublicRaw: ByteArray): ByteArray {
        require(remotePublicRaw.size == 32) { "公開鍵の長さが不正です" }
        val ka = KeyAgreement.getInstance("X25519")
        ka.init(pair.private)
        ka.doPhase(decodePublic(remotePublicRaw), true)
        val shared = ka.generateSecret()
        // 相手が小さな位数の点を送ってきたときの全ゼロの共有値を拒む
        require(shared.any { it != 0.toByte() }) { "不正な公開鍵です" }
        return shared
    }

    companion object {
        fun generate(): EphemeralKey = EphemeralKey(KeyPairGenerator.getInstance("X25519").generateKeyPair())

        private fun encodePublic(k: XECPublicKey): ByteArray {
            val be = k.u.toByteArray()
            val out = ByteArray(32)
            for (i in be.indices) {
                val j = be.size - 1 - i
                if (i < 32) out[i] = be[j]
            }
            return out
        }

        private fun decodePublic(raw: ByteArray): java.security.PublicKey {
            val be = raw.reversedArray()
            be[0] = (be[0].toInt() and 0x7F).toByte()
            val spec = XECPublicKeySpec(NamedParameterSpec.X25519, BigInteger(1, be))
            return KeyFactory.getInstance("X25519").generatePublic(spec)
        }
    }
}

/**
 * 共有した鍵から作る暗号化の通り道。ChaCha20-Poly1305 で暗号化し、番号付きで再送や差し込みを見分ける。
 *
 * 鍵は HKDF-SHA256 で方向ごとに分ける。両者の UUID と公開鍵を混ぜるので、
 * サーバーが渡した相手以外とは同じ鍵にならない。
 */
class SecureChannel private constructor(
    private val sendKey: ByteArray,
    private val recvKey: ByteArray,
    /** 自分が送る暗号化パケットの頭に付ける番号（受け取った側が接続を見分ける） */
    val sendTag: Int,
    val recvTag: Int,
) {
    private var sendCounter = 0L
    private var recvMax = -1L
    private var recvWindow = 0L

    /** 暗号化する。[header] は暗号化しないが改ざんは検出される */
    fun seal(header: ByteArray, plain: ByteArray): ByteArray {
        val counter = sendCounter++
        val cipher = Cipher.getInstance("ChaCha20-Poly1305")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(sendKey, "ChaCha20"), IvParameterSpec(nonce(counter)))
        cipher.updateAAD(header)
        val ct = cipher.doFinal(plain)
        return ByteBuffer.allocate(8 + ct.size).putLong(counter).put(ct).array()
    }

    /** 復号する。改ざん・再送・古すぎる番号なら null */
    fun open(header: ByteArray, packet: ByteArray): ByteArray? {
        if (packet.size < 8 + 16) return null
        val counter = ByteBuffer.wrap(packet, 0, 8).long
        if (counter < 0 || !fresh(counter)) return null
        val plain = try {
            val cipher = Cipher.getInstance("ChaCha20-Poly1305")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(recvKey, "ChaCha20"), IvParameterSpec(nonce(counter)))
            cipher.updateAAD(header)
            cipher.doFinal(packet, 8, packet.size - 8)
        } catch (e: javax.crypto.AEADBadTagException) {
            return null
        }
        accept(counter)
        return plain
    }

    private fun fresh(c: Long): Boolean = when {
        c > recvMax -> true
        recvMax - c >= 64 -> false
        else -> (recvWindow ushr (recvMax - c).toInt()) and 1L == 0L
    }

    private fun accept(c: Long) {
        if (c > recvMax) {
            val shift = c - recvMax
            recvWindow = if (shift >= 64) 1L else (recvWindow shl shift.toInt()) or 1L
            recvMax = c
        } else {
            recvWindow = recvWindow or (1L shl (recvMax - c).toInt())
        }
    }

    private fun nonce(counter: Long): ByteArray = ByteBuffer.allocate(12).putInt(0).putLong(counter).array()

    companion object {
        /**
         * [initiator] は接続を申し込んだ側。両者で同じ引数（自分と相手を入れ替えたもの）を渡せば、対になる通り道ができる。
         */
        fun derive(
            key: EphemeralKey, remotePublic: ByteArray,
            localId: UUID, remoteId: UUID, initiator: Boolean,
        ): SecureChannel {
            val shared = key.agree(remotePublic)
            val (iPub, rPub) = if (initiator) key.publicRaw to remotePublic else remotePublic to key.publicRaw
            val (iId, rId) = if (initiator) localId to remoteId else remoteId to localId
            val salt = AvatarManifest.sha256(iPub + rPub)
            val info = "keshin p2p 1|$iId|$rId".toByteArray(Charsets.UTF_8)
            val okm = hkdf(salt, shared, info, 32 + 32 + 4 + 4)
            val i2r = okm.copyOfRange(0, 32)
            val r2i = okm.copyOfRange(32, 64)
            val tagI = ByteBuffer.wrap(okm, 64, 4).int
            val tagR = ByteBuffer.wrap(okm, 68, 4).int.let { if (it == tagI) it xor 1 else it }
            return if (initiator) SecureChannel(i2r, r2i, tagI, tagR) else SecureChannel(r2i, i2r, tagR, tagI)
        }

        fun hkdf(salt: ByteArray, ikm: ByteArray, info: ByteArray, length: Int): ByteArray {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(salt, "HmacSHA256"))
            val prk = mac.doFinal(ikm)
            mac.init(SecretKeySpec(prk, "HmacSHA256"))
            val out = ByteArray(length)
            var t = ByteArray(0)
            var pos = 0
            var i = 1
            while (pos < length) {
                mac.update(t); mac.update(info); mac.update(i.toByte())
                t = mac.doFinal()
                val n = minOf(t.size, length - pos)
                System.arraycopy(t, 0, out, pos, n)
                pos += n; i++
            }
            return out
        }
    }
}
