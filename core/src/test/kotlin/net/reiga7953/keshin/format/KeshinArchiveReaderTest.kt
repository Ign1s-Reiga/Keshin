package net.reiga7953.keshin.format

import java.util.zip.CRC32
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KeshinArchiveReaderTest {

    private val manifest = """{"format":"keshin"}""".toByteArray()
    private val model = ByteArray(1300) { (it * 7).toByte() }

    /** 最後まで読んで、名前と中身を返す */
    private fun readAll(file: ByteArray, max: Long = 1L shl 30, check: (String, Int) -> Unit = { _, _ -> }): List<Pair<String, ByteArray>> =
        KeshinArchiveReader(file, max).use { r ->
            generateSequence { r.next(check) }.map { it.name to it.bytes }.toList()
        }

    private fun rejects(file: ByteArray, contains: String? = null, max: Long = 1L shl 30) {
        val e = assertFailsWith<KeshinFormatException> { readAll(file, max) }
        if (contains != null) assertTrue(contains in e.message!!, e.message)
    }

    @Test
    fun readsEntriesInOrder() {
        val seen = ArrayList<Pair<String, Int>>()
        val entries = readAll(TestArchives.tarGz("manifest.json" to manifest, "model.glb" to model)) { n, s -> seen += n to s }
        assertEquals(listOf("manifest.json", "model.glb"), entries.map { it.first })
        assertContentEquals(manifest, entries[0].second)
        assertContentEquals(model, entries[1].second)
        assertEquals(listOf("manifest.json" to manifest.size, "model.glb" to model.size), seen)
    }

    @Test
    fun readsEmptyBlockSizedAndLargeFiles() {
        // 大きいものは、配列を広げながら読む道を通る
        val large = ByteArray(300_000) { (it % 251).toByte() }
        val entries = readAll(TestArchives.tarGz("a.json" to ByteArray(0), "b.bin" to ByteArray(512) { 1 }, "textures/0.png" to ByteArray(1), "model.glb" to large))
        assertEquals(listOf(0, 512, 1, large.size), entries.map { it.second.size })
        assertContentEquals(large, entries[3].second)
    }

    @Test
    fun checkCanRejectAnEntry() {
        val file = TestArchives.tarGz("manifest.json" to manifest, "model.glb" to model)
        val e = assertFailsWith<KeshinFormatException> {
            readAll(file) { n, _ -> if (n == "model.glb") throw KeshinFormatException("stop at $n") }
        }
        assertEquals("stop at model.glb", e.message)
    }

    @Test
    fun acceptsStandardOptionalGzipFields() {
        // FNAME と FHCRC を付けた見出し（ほかのツールが付けることがある）
        val head = byteArrayOf(0x1F, 0x8B.toByte(), 8, 10, 0, 0, 0, 0, 0, 3) + "a.tar".toByteArray() + byteArrayOf(0)
        val crc = CRC32().apply { update(head) }.value
        val withCrc = head + byteArrayOf(crc.toByte(), (crc ushr 8).toByte())
        val tar = TestArchives.tar(listOf("manifest.json" to manifest))
        assertEquals(listOf("manifest.json"), readAll(TestArchives.gzip(tar, withCrc)).map { it.first })
        // FEXTRA と FCOMMENT
        val extra = byteArrayOf(0x1F, 0x8B.toByte(), 8, 20, 0, 0, 0, 0, 0, 3, 3, 0, 1, 2, 3) + "comment".toByteArray() + byteArrayOf(0)
        assertEquals(listOf("manifest.json"), readAll(TestArchives.gzip(tar, extra)).map { it.first })
        // 見出しの検査値が合わなければ拒む
        val broken = withCrc.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
        rejects(TestArchives.gzip(tar, broken), "見出しの検査値")
        // 見出しの途中で切れている
        rejects(head.copyOf(13), "見出し")
    }

    @Test
    fun rejectsBrokenGzip() {
        val good = TestArchives.tarGz("manifest.json" to manifest)
        rejects(byteArrayOf(0x1F), "見出し")
        rejects(good.copyOf().also { it[0] = 0 }, "gzip ではありません")
        rejects(good.copyOf().also { it[2] = 7 }, "Deflate")
        rejects(good.copyOf().also { it[3] = 0x20 }, "フラグ")
        // 検査値と長さ
        rejects(good.copyOf().also { it[it.size - 8] = (it[it.size - 8] + 1).toByte() }, "CRC-32")
        rejects(good.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }, "長さ")
        // 途中で切れている
        rejects(good.copyOf(good.size - 3), "末尾")
        rejects(good.copyOf(good.size / 2))
        // メンバーが 2 つ、後ろに余計なデータ
        rejects(good + good, "2 つ以上")
        rejects(good + byteArrayOf(0), "2 つ以上")
        // 圧縮データそのものが壊れている（Deflate の予約された種類 11）
        rejects(TestArchives.GZIP_HEADER + byteArrayOf(0x07, 0, 0, 0, 0, 0, 0, 0, 0), "壊れて")
    }

    @Test
    fun stopsWhenInflatedSizeExceedsTheLimit() {
        // 0 が 4 MB の、よく縮むファイル
        val bomb = TestArchives.tarGz("manifest.json" to manifest, "model.glb" to ByteArray(4 * 1024 * 1024))
        assertTrue(bomb.size < 64 * 1024)
        rejects(bomb, "上限", max = 1L shl 20)
        // 終わりの印の後ろに 0 が大量に続くものも数える
        val zeros = TestArchives.gzip(TestArchives.tar(listOf("manifest.json" to manifest), trailer = ByteArray(4 * 1024 * 1024)))
        rejects(zeros, "上限", max = 1L shl 20)
        // 上限の中なら、終わりの後ろの 0 は許す
        assertEquals(listOf("manifest.json"), readAll(zeros).map { it.first })
    }

    @Test
    fun rejectsBrokenTarHeaders() {
        val entries = listOf("manifest.json" to manifest)
        fun tarGz(edit: (TestArchives.Header) -> Unit) = TestArchives.gzip(TestArchives.tar(entries, edit))
        rejects(tarGz { it.fixChecksum = false }, "検査値")
        rejects(tarGz { it.magic = "ustar "; it.version = " \u0000" }, "ustar")
        rejects(tarGz { it.version = "01" }, "ustar")
        for (type in listOf('5', '2', '1', 'x', 'g', 'L', 'K', '\u0000')) {
            rejects(tarGz { it.type = type }, "普通のファイル以外")
        }
        rejects(tarGz { it.prefix = "textures" }, "前半")
    }

    @Test
    fun rejectsBadNames() {
        for (name in listOf("../a.json", "/a.json", "a//b.png", "Model.glb", "a b.json", "./a.json", "textures/", "a\\b.png", "テクスチャ.png")) {
            rejects(TestArchives.tarGz(name to manifest), "ファイル名")
        }
        rejects(TestArchives.tarGz("manifest.json" to manifest, "manifest.json" to manifest), "2 回")
    }

    @Test
    fun rejectsHiddenDataInPaddingAndAfterTheEnd() {
        val entries = listOf("manifest.json" to manifest)
        rejects(TestArchives.gzip(TestArchives.tar(entries, padding = 1)), "詰め物")
        // 終わりの印の後ろに 0 以外
        rejects(TestArchives.gzip(TestArchives.tar(entries, trailer = ByteArray(2048).also { it[1500] = 1 })), "終わりの後ろ")
        // 終わりの印の 2 つ目に 0 以外
        rejects(TestArchives.gzip(TestArchives.tar(entries, trailer = ByteArray(1024).also { it[700] = 1 })), "終わりの印")
        // 終わりの印がない
        rejects(TestArchives.gzip(TestArchives.tar(entries, trailer = ByteArray(0))), "途中で切れて")
    }

    @Test
    fun brokenFilesNeverThrowAnythingElse() {
        val good = TestArchives.tarGz("manifest.json" to manifest, "model.glb" to model, "textures/0.png" to ByteArray(700) { it.toByte() })
        val rnd = Random(7953)
        repeat(3000) {
            val bad = good.copyOf()
            repeat(1 + rnd.nextInt(4)) { bad[rnd.nextInt(bad.size)] = rnd.nextInt(256).toByte() }
            val cut = if (rnd.nextInt(5) == 0) bad.copyOf(rnd.nextInt(bad.size)) else bad
            try {
                readAll(cut, max = 1L shl 20)
            } catch (e: KeshinFormatException) {
                // 期待どおり
            }
        }
    }

    @Test
    fun nextReturnsNullAfterTheEnd() {
        KeshinArchiveReader(TestArchives.tarGz("manifest.json" to manifest), 1L shl 20).use { r ->
            r.next()
            assertNull(r.next())
            assertNull(r.next())
        }
    }
}
