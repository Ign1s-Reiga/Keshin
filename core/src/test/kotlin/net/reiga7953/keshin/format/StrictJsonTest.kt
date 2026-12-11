package net.reiga7953.keshin.format

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class StrictJsonTest {

    private fun parse(text: String, maxDepth: Int = StrictJson.DEFAULT_MAX_DEPTH, maxStringBytes: Int = StrictJson.DEFAULT_MAX_STRING_BYTES) =
        StrictJson.parse(text.toByteArray(Charsets.UTF_8), "t.json", maxDepth, maxStringBytes)

    private fun rejects(text: String, contains: String? = null) {
        val e = assertFailsWith<KeshinFormatException> { parse(text) }
        if (contains != null) assertTrue(contains in e.message!!, e.message)
    }

    @Test
    fun readsOrdinaryDocument() {
        val o = parse(
            """
            {
              "name": "SELESTIA", "version": 1, "baseHeight": 1.42, "light": false,
              "humanoid": { "hips": "2-Hips" },
              "keys": [0, 1, null, null],
              "empty": {}, "none": []
            }
            """.trimIndent(),
        )
        assertEquals(listOf("name", "version", "baseHeight", "light", "humanoid", "keys", "empty", "none"), o.keys.toList())
        assertEquals("SELESTIA", o.string("name"))
        assertEquals(1, o.int("version", 1..1))
        assertEquals(1.42f, o.float("baseHeight"))
        assertEquals(false, o.bool("light", true))
        assertEquals("2-Hips", o.obj("humanoid").string("hips"))
        assertEquals(4, o.array("keys").size)
        assertSame(JsonNull, o.array("keys").items[2])
        assertEquals("t.json.humanoid", o.obj("humanoid").path)
        assertNull(o.stringOrNull("author"))
        assertEquals(true, o.bool("missing", true))
    }

    @Test
    fun decodesEscapesAndSurrogatePairs() {
        val o = parse("""{"s": "a\"b\\c\/d\b\f\n\r\tあ😀", "jp": "帽子"}""")
        assertEquals("a\"b\\c/d\b\u000C\n\r\tあ😀", o.string("s"))
        assertEquals("帽子", o.string("jp"))
    }

    @Test
    fun floatsAreRoundedLikeFloatParsing() {
        val o = parse("""{"a": 0.1, "b": -0, "c": 1e-50, "d": 3.4028235e38, "e": 16777217}""")
        assertEquals(0.1f, o.float("a"))
        assertEquals(-0f, o.float("b"))
        assertEquals(0f, o.float("c"))
        assertEquals(Float.MAX_VALUE, o.float("d"))
        assertEquals(16777216f, o.float("e"))
    }

    @Test
    fun integerFieldsRejectFractionsAndExponents() {
        val o = parse("""{"a": 1.0, "b": 1e2, "c": 300, "d": 99999999999999999999}""")
        assertFailsWith<KeshinFormatException> { o.int("a", 0..10) }
        assertFailsWith<KeshinFormatException> { o.int("b", 0..1000) }
        assertEquals(300, o.int("c", 0..300))
        val e = assertFailsWith<KeshinFormatException> { o.int("c", 0..255) }
        assertTrue("t.json.c" in e.message!!)
        assertFailsWith<KeshinFormatException> { o.int("d", 0..Int.MAX_VALUE) }
    }

    @Test
    fun wrongTypesAndMissingKeysAreReportedWithTheirPlace() {
        val o = parse("""{"clips": [{"name": 3}], "n": null}""")
        val clip = o.array("clips").objects()[0]
        val e = assertFailsWith<KeshinFormatException> { clip.string("name") }
        assertTrue("t.json.clips[0].name" in e.message!!, e.message)
        assertFailsWith<KeshinFormatException> { clip.string("length") }
        // メンバーの null は「なし」ではなく型の違いとして拒む（なしはキーを書かない）
        assertFailsWith<KeshinFormatException> { o.stringOrNull("n") }
    }

    @Test
    fun rejectsDuplicateKeys() {
        rejects("""{"a": 1, "a": 2}""", "2 回")
        rejects("""{"o": {"x": 1, "y": 2, "x": 3}}""", "2 回")
        // 別のオブジェクトなら同じキーでよい
        parse("""{"a": {"x": 1}, "b": {"x": 2}}""")
    }

    @Test
    fun rejectsTooDeepNesting() {
        val ok = "{\"a\":".repeat(15) + "{}" + "}".repeat(15)
        parse(ok)
        val deep = "{\"a\":".repeat(16) + "{}" + "}".repeat(16)
        rejects(deep, "深すぎ")
        rejects("{\"a\":" + "[".repeat(16) + "]".repeat(16) + "}", "深すぎ")
    }

    @Test
    fun rejectsLongStrings() {
        parse("""{"s": "${"a".repeat(1024)}"}""")
        rejects("""{"s": "${"a".repeat(1025)}"}""", "長すぎ")
        // バイト数で数える（「あ」は 3 バイト）
        parse("""{"s": "${"あ".repeat(341)}"}""")
        rejects("""{"s": "${"あ".repeat(342)}"}""", "長すぎ")
    }

    @Test
    fun rejectsBadEncoding() {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "{}".toByteArray()
        assertFailsWith<KeshinFormatException> { StrictJson.parse(bom, "t.json") }
        val brokenUtf8 = "{\"s\": \"".toByteArray() + byteArrayOf(0xC3.toByte()) + "\"}".toByteArray()
        assertFailsWith<KeshinFormatException> { StrictJson.parse(brokenUtf8, "t.json") }
        // サロゲートを UTF-8 で直接書いたもの（CESU-8）も壊れた UTF-8
        val cesu = "{\"s\": \"".toByteArray() + byteArrayOf(0xED.toByte(), 0xA0.toByte(), 0x80.toByte()) + "\"}".toByteArray()
        assertFailsWith<KeshinFormatException> { StrictJson.parse(cesu, "t.json") }
    }

    @Test
    fun rejectsMalformedSyntax() {
        val bad = listOf(
            "", "[]", "1", "\"s\"", "{", "{}}", "{} x", "{,}", """{"a" 1}""", """{"a": 1,}""", """{"a": [1,]}""",
            """{"a": [,1]}""", """{a: 1}""", """{'a': 1}""", """{"a": 01}""", """{"a": +1}""", """{"a": 1.}""",
            """{"a": .5}""", """{"a": -}""", """{"a": 1e}""", """{"a": NaN}""", """{"a": Infinity}""", """{"a": tru}""",
            """{"a": "\x"}""", """{"a": "\u12"}""", """{"a": "\ud800"}""", """{"a": "\udc00x"}""", "{\"a\": \"\u0001\"}",
            "{\"a\": 1}", """{"a": 1e39}""", """{"a": -1e39}""", """{"a": "unterminated}""",
        )
        for (text in bad) {
            assertFailsWith<KeshinFormatException>("「$text」を拒むはず") { parse(text) }
        }
    }

    @Test
    fun arraysOfNumbersAndStrings() {
        val o = parse("""{"i": [0, 5, 9], "f": [0.5, -1], "s": ["x", "y"], "mixed": [1, "a"]}""")
        assertContentEquals(intArrayOf(0, 5, 9), o.array("i").ints(0..9))
        assertContentEquals(floatArrayOf(0.5f, -1f), o.array("f").floats())
        assertEquals(listOf("x", "y"), o.array("s").strings())
        val e = assertFailsWith<KeshinFormatException> { o.array("mixed").ints(0..9) }
        assertTrue("t.json.mixed[1]" in e.message!!, e.message)
        assertFailsWith<KeshinFormatException> { o.array("i").ints(0..8) }
        assertFailsWith<KeshinFormatException> { o.array("f").floats(0f..1f) }
    }
}
