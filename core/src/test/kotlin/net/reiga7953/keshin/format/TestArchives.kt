package net.reiga7953.keshin.format

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater

/**
 * テスト用の tar.gz の組み立て。設計書「入れ物（gzip と tar）」の書く値どおりに組み、
 * 壊れた入れ物を作るために見出しの欄を差し替えられるようにしてある。
 */
object TestArchives {
    /** 見出しの欄。差し替えた後で検査値を計算する（[fixChecksum] が false なら、わざと 1 ずらす） */
    class Header(
        var name: String,
        var size: Int,
        var type: Char = '0',
        var magic: String = "ustar\u0000",
        var version: String = "00",
        var prefix: String = "",
        var fixChecksum: Boolean = true,
    )

    fun header(h: Header): ByteArray {
        val b = ByteArray(512)
        fun put(at: Int, s: String) = s.toByteArray(Charsets.ISO_8859_1).copyInto(b, at)
        put(0, h.name)
        put(100, "0000644\u0000")
        put(108, "0000000\u0000")
        put(116, "0000000\u0000")
        put(124, "%011o".format(h.size) + "\u0000")
        put(136, "00000000000\u0000")
        b[156] = h.type.code.toByte()
        put(257, h.magic)
        put(263, h.version)
        put(329, "0000000\u0000")
        put(337, "0000000\u0000")
        put(345, h.prefix)
        // 検査値: 欄を空白 8 つとして足し、8 進 6 桁・NUL・空白で書く
        put(148, "        ")
        val sum = b.sumOf { it.toInt() and 0xFF } + if (h.fixChecksum) 0 else 1
        put(148, "%06o".format(sum) + "\u0000 ")
        return b
    }

    /** ファイルを並べた tar。[headers] で見出しを差し替えられる。[trailer] は終わりの印（既定は 0 の 1024 バイト） */
    fun tar(
        entries: List<Pair<String, ByteArray>>,
        headers: (Header) -> Unit = {},
        trailer: ByteArray = ByteArray(1024),
        padding: Byte = 0,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        for ((name, data) in entries) {
            out.write(header(Header(name, data.size).also(headers)))
            out.write(data)
            val pad = (512 - data.size % 512) % 512
            out.write(ByteArray(pad) { padding })
        }
        out.write(trailer)
        return out.toByteArray()
    }

    /** 書く側の決まった 10 バイトの見出し（1F 8B 08 00 00000000 00 FF） */
    val GZIP_HEADER = byteArrayOf(0x1F, 0x8B.toByte(), 8, 0, 0, 0, 0, 0, 0, 0xFF.toByte())

    /** gzip にする。[header] で見出しを差し替えられる */
    fun gzip(raw: ByteArray, header: ByteArray = GZIP_HEADER): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(header)
        val d = Deflater(Deflater.BEST_COMPRESSION, true)
        d.setInput(raw)
        d.finish()
        val buf = ByteArray(64 * 1024)
        while (!d.finished()) out.write(buf, 0, d.deflate(buf))
        d.end()
        val crc = CRC32().apply { update(raw) }.value
        out.write(le32(crc))
        out.write(le32(raw.size.toLong()))
        return out.toByteArray()
    }

    fun tarGz(vararg entries: Pair<String, ByteArray>): ByteArray = gzip(tar(entries.toList()))

    private fun le32(v: Long) = byteArrayOf(v.toByte(), (v ushr 8).toByte(), (v ushr 16).toByte(), (v ushr 24).toByte())
}
