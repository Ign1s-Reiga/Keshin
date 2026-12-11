package net.reiga7953.keshin.format

import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/**
 * `.keshin` の入れ物（gzip で圧縮した ustar の tar）を前から順に読む（設計書「入れ物（gzip と tar）」）。
 *
 * - gzip はメンバー 1 つだけを許し、CRC-32 と長さを確かめる。見出しの付加情報（ファイル名など）は読み飛ばす
 * - 展開した量を数えながら進み、[maxTotalBytes] を超えたらそこで止める（圧縮爆弾の対策）
 * - 見出しに書かれた長さだけで大きな配列を先に取らない。中身が実際に届いた分だけ広げる
 * - tar は普通のファイルの見出しだけを許し、目印・版・検査値・名前・長さを確かめる
 * - 終わりの印（0 だけの 512 バイトを 2 つ）の後ろは、0 だけを許す
 *
 * [next] を null が返るまで呼んで、はじめて全体を確かめたことになる（gzip の検査値は最後に見る）。
 * 使い終わったら [close] する。
 */
class KeshinArchiveReader(private val file: ByteArray, private val maxTotalBytes: Long) : AutoCloseable {

    class Entry(val name: String, val bytes: ByteArray)

    private val inflater = Inflater(true)
    private val crc = CRC32()
    private var total = 0L
    private val names = HashSet<String>()
    private val block = ByteArray(BLOCK)
    private var ended = false

    init {
        val bodyStart = try {
            readGzipHeader()
        } catch (e: KeshinFormatException) {
            inflater.end()
            throw e
        }
        inflater.setInput(file, bodyStart, file.size - bodyStart)
    }

    /**
     * 次のファイルを読む。終わりなら null。
     * [check] には見出しの名前と大きさを渡す。許さないなら例外を投げる（中身を展開する前に止められる）。
     */
    fun next(check: (name: String, size: Int) -> Unit = { _, _ -> }): Entry? {
        if (ended) return null
        inflateFully(block, 0, BLOCK)
        if (block.all { it == ZERO }) {
            inflateFully(block, 0, BLOCK)
            if (!block.all { it == ZERO }) bad("tar の終わりの印が途中で切れています")
            finish()
            return null
        }
        val (name, size) = parseHeader(block)
        if (!names.add(name)) bad("$name が 2 回入っています")
        check(name, size)
        val data = readData(size)
        val pad = (BLOCK - size % BLOCK) % BLOCK
        if (pad > 0) {
            inflateFully(block, 0, pad)
            for (k in 0 until pad) if (block[k] != ZERO) bad("$name の後ろの詰め物が 0 ではありません")
        }
        return Entry(name, data)
    }

    override fun close() {
        inflater.end()
    }

    // ------------------------------------------------------------------ gzip

    private fun u8(at: Int): Int = file[at].toInt() and 0xFF

    private fun u32(at: Int): Long =
        u8(at).toLong() or (u8(at + 1).toLong() shl 8) or (u8(at + 2).toLong() shl 16) or (u8(at + 3).toLong() shl 24)

    /** gzip の見出しを読み、本体の始まりの位置を返す */
    private fun readGzipHeader(): Int {
        fun need(n: Int, at: Int) {
            if (at + n > file.size) bad("gzip の見出しが途中で切れています")
        }
        need(10, 0)
        if (u8(0) != 0x1F || u8(1) != 0x8B) bad("gzip ではありません")
        if (u8(2) != 8) bad("gzip の圧縮方式が Deflate ではありません")
        val flags = u8(3)
        if (flags and 0xE0 != 0) bad("gzip の見出しのフラグが不正です")
        var p = 10
        if (flags and FEXTRA != 0) {
            need(2, p)
            val xlen = u8(p) or (u8(p + 1) shl 8)
            p += 2
            need(xlen, p)
            p += xlen
        }
        if (flags and FNAME != 0) p = skipZeroTerminated(p)
        if (flags and FCOMMENT != 0) p = skipZeroTerminated(p)
        if (flags and FHCRC != 0) {
            need(2, p)
            val expected = (CRC32().apply { update(file, 0, p) }.value and 0xFFFF).toInt()
            if (expected != (u8(p) or (u8(p + 1) shl 8))) bad("gzip の見出しの検査値が合いません")
            p += 2
        }
        return p
    }

    private fun skipZeroTerminated(from: Int): Int {
        var p = from
        while (p < file.size && file[p] != ZERO) p++
        if (p >= file.size) bad("gzip の見出しが途中で切れています")
        return p + 1
    }

    /** 中身を読む。配列は最初は小さく取り、届いた分に合わせて倍に広げる */
    private fun readData(size: Int): ByteArray {
        var data = ByteArray(minOf(size, FIRST_CHUNK))
        var filled = 0
        while (filled < size) {
            if (filled == data.size) data = data.copyOf(minOf(size.toLong(), data.size * 2L).toInt())
            inflateFully(data, filled, data.size - filled)
            filled = data.size
        }
        return data
    }

    /** 展開して [dst] の範囲を埋める */
    private fun inflateFully(dst: ByteArray, off: Int, len: Int) {
        var o = off
        val end = off + len
        while (o < end) {
            val n = inflate(dst, o, end - o)
            if (n == 0) {
                if (inflater.finished()) bad("tar が途中で切れています")
                bad("圧縮データが途中で切れています")
            }
            o += n
        }
    }

    /** 展開した量は数えて上限と比べ、検査値にも足す */
    private fun inflate(dst: ByteArray, off: Int, len: Int): Int {
        val n = try {
            inflater.inflate(dst, off, len)
        } catch (_: DataFormatException) {
            bad("圧縮データが壊れています")
        }
        crc.update(dst, off, n)
        total += n
        if (total > maxTotalBytes) bad("展開後の大きさが上限を超えています（$maxTotalBytes バイトまで）")
        return n
    }

    /** 終わりの印の後ろ（0 だけを許す）と、gzip の末尾を確かめる */
    private fun finish() {
        ended = true
        val buf = ByteArray(64 * 1024)
        while (!inflater.finished()) {
            val n = inflate(buf, 0, buf.size)
            if (n == 0 && !inflater.finished()) bad("圧縮データが途中で切れています")
            for (k in 0 until n) if (buf[k] != ZERO) bad("tar の終わりの後ろに余計なデータがあります")
        }
        // 末尾は CRC-32 と長さの 8 バイトだけ。その後ろに 2 つ目のメンバーや余計なデータを置かない
        val rest = inflater.remaining
        if (rest < 8) bad("gzip の末尾が途中で切れています")
        if (rest > 8) bad("gzip のメンバーが 2 つ以上あるか、後ろに余計なデータがあります")
        val at = file.size - 8
        if (u32(at) != crc.value) bad("gzip の検査値（CRC-32）が合いません")
        if (u32(at + 4) != (total and 0xFFFFFFFFL)) bad("gzip に書かれた長さが展開した長さと合いません")
    }

    // ------------------------------------------------------------------ tar

    private fun parseHeader(b: ByteArray): Pair<String, Int> {
        // 検査値は、見出し 512 バイトの和（検査値の欄は空白 8 つとして数える）
        var sum = 0L
        for (k in 0 until BLOCK) sum += if (k in 148 until 156) 0x20 else (b[k].toInt() and 0xFF)
        if (octal(b, 148, 8, "検査値") != sum) bad("tar の見出しの検査値が合いません")
        if (!matches(b, 257, USTAR_MAGIC) || !matches(b, 263, USTAR_VERSION)) bad("tar が ustar 形式ではありません")
        val type = b[156].toInt() and 0xFF
        if (type != '0'.code) bad("tar に普通のファイル以外のもの（種類 ${describeType(type)}）が入っています")
        for (k in 345 until 500) if (b[k] != ZERO) bad("tar の名前の前半の欄は使えません")
        var len = 0
        while (len < 100 && b[len] != ZERO) len++
        for (k in len until 100) if (b[k] != ZERO) bad("tar の名前の欄の後ろに余計なデータがあります")
        val name = String(b, 0, len, Charsets.ISO_8859_1)
        checkName(name)
        val size = octal(b, 124, 12, "長さ")
        if (size > Int.MAX_VALUE || size > maxTotalBytes - total) bad("$name が展開後の大きさの上限を超えます")
        return name to size.toInt()
    }

    private fun matches(b: ByteArray, at: Int, expected: ByteArray): Boolean {
        for (k in expected.indices) if (b[at + k] != expected[k]) return false
        return true
    }

    private fun describeType(type: Int): String = if (type in 0x21..0x7E) "'${type.toChar()}'" else "0x%02x".format(type)

    /** 8 進の欄。前に空白、後ろに NUL か空白があってよい。数字が 1 つもなければ不正 */
    private fun octal(b: ByteArray, off: Int, len: Int, what: String): Long {
        val end = off + len
        var k = off
        while (k < end && b[k] == SPACE) k++
        var value = 0L
        var digits = 0
        while (k < end) {
            val c = b[k].toInt()
            if (c < '0'.code || c > '7'.code) break
            value = value * 8 + (c - '0'.code)
            digits++
            k++
        }
        if (digits == 0) bad("tar の見出しの${what}が 8 進の数ではありません")
        while (k < end) {
            if (b[k] != ZERO && b[k] != SPACE) bad("tar の見出しの${what}が 8 進の数ではありません")
            k++
        }
        return value
    }

    /** 名前に使える文字（ASCII の小文字・数字・`.`・`_`・`-` と区切りの `/`）と形だけを確かめる。表との照合は読む側で行う */
    private fun checkName(name: String) {
        if (name.isEmpty()) bad("tar に名前のないファイルが入っています")
        for (c in name) {
            val ok = c in 'a'..'z' || c in '0'..'9' || c == '.' || c == '_' || c == '-' || c == '/'
            if (!ok) bad("tar のファイル名に使えない文字があります: $name")
        }
        for (segment in name.split('/')) {
            if (segment.isEmpty() || segment == "." || segment == "..") bad("tar のファイル名の形が不正です: $name")
        }
    }

    private fun bad(message: String): Nothing = throw KeshinFormatException(message)

    private companion object {
        const val BLOCK = 512
        const val FIRST_CHUNK = 64 * 1024
        const val ZERO: Byte = 0
        const val SPACE: Byte = 0x20
        const val FHCRC = 2
        const val FEXTRA = 4
        const val FNAME = 8
        const val FCOMMENT = 16
        val USTAR_MAGIC = "ustar\u0000".toByteArray(Charsets.ISO_8859_1)
        val USTAR_VERSION = "00".toByteArray(Charsets.ISO_8859_1)
    }
}
