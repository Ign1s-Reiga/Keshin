package net.reiga7953.keshin.format

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * `.keshin` の中の JSON（manifest.json・gimmick.json・springs.json）を読む。
 *
 * RFC 8259 に沿い、設計書「共通の決まり」に合わせて次のものを拒む。
 * - 同じオブジェクトの中の同じキーの 2 回目（kotlinx.serialization は黙って後の値を採るので使わない）
 * - 決めた深さより深い入れ子、決めた長さより長い文字列
 * - 壊れた UTF-8、BOM、文字列の中の制御文字、対になっていないサロゲート
 * - いちばん外がオブジェクトでないもの、値の後ろの余計な文字、末尾のカンマ
 * - f32 にすると無限大になる数（JSON には NaN も無限大も書けないが、桁あふれで無限大になるものがある）
 *
 * 問題があれば [KeshinFormatException]。メッセージには場所（`gimmick.json.clips[3].name` など）を入れる。
 */
object StrictJson {
    const val DEFAULT_MAX_DEPTH = 16

    /** 構文として読む文字列の上限。名前の 256 バイトなどの決まりは、読む側でそれぞれ確かめる */
    const val DEFAULT_MAX_STRING_BYTES = 1024

    /** [source] はメッセージに出す名前（`manifest.json` など） */
    fun parse(
        bytes: ByteArray,
        source: String,
        maxDepth: Int = DEFAULT_MAX_DEPTH,
        maxStringBytes: Int = DEFAULT_MAX_STRING_BYTES,
    ): JsonObject {
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            throw KeshinFormatException("$source の先頭に BOM があります")
        }
        val text = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString()
        } catch (e: CharacterCodingException) {
            throw KeshinFormatException("$source が UTF-8 として読めません")
        }
        val p = Parser(text, source, maxDepth, maxStringBytes)
        p.skipWs()
        if (p.atEnd() || p.current() != '{') p.fail("いちばん外はオブジェクトでなければなりません")
        val root = p.readValue(source, null, -1, 0) as JsonObject
        p.skipWs()
        if (!p.atEnd()) p.fail("値の後ろに余計な文字があります")
        return root
    }

    private class Parser(
        private val s: String,
        private val source: String,
        private val maxDepth: Int,
        private val maxStringBytes: Int,
    ) {
        private var i = 0

        fun atEnd() = i >= s.length

        fun current(): Char = s[i]

        fun fail(message: String): Nothing = throw KeshinFormatException("$source の JSON が不正です（${i + 1} 文字目）: $message")

        fun skipWs() {
            while (i < s.length) {
                val c = s[i]
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') i++ else break
            }
        }

        /**
         * 値を 1 つ読む。場所の文字列は入れ物（オブジェクト・配列）のときだけ作る
         * （数が何万も並ぶ配列で、1 つずつ文字列を作らないように）。
         */
        fun readValue(parent: String, key: String?, index: Int, depth: Int): JsonValue {
            skipWs()
            if (atEnd()) fail("値がありません")
            return when (val c = s[i]) {
                '{' -> readObject(childPath(parent, key, index), depth + 1)
                '[' -> readArray(childPath(parent, key, index), depth + 1)
                '"' -> JsonString(readString())
                't' -> { literal("true"); JsonBool.TRUE }
                'f' -> { literal("false"); JsonBool.FALSE }
                'n' -> { literal("null"); JsonNull }
                else -> if (c == '-' || c in '0'..'9') readNumber() else fail("値として読めない文字があります")
            }
        }

        private fun childPath(parent: String, key: String?, index: Int): String = when {
            key != null -> "$parent.$key"
            index >= 0 -> "$parent[$index]"
            else -> parent
        }

        private fun readObject(path: String, depth: Int): JsonObject {
            if (depth > maxDepth) fail("入れ子が深すぎます（$maxDepth 段まで）")
            i++ // {
            val members = LinkedHashMap<String, JsonValue>()
            skipWs()
            if (!atEnd() && s[i] == '}') { i++; return JsonObject(path, members) }
            while (true) {
                skipWs()
                if (atEnd() || s[i] != '"') fail("キーがありません")
                val key = readString()
                if (key in members) fail("キー \"$key\" が 2 回あります")
                skipWs()
                if (atEnd() || s[i] != ':') fail("':' がありません")
                i++
                members[key] = readValue(path, key, -1, depth)
                skipWs()
                if (atEnd()) fail("オブジェクトが閉じていません")
                when (s[i]) {
                    ',' -> i++
                    '}' -> { i++; return JsonObject(path, members) }
                    else -> fail("',' か '}' がありません")
                }
            }
        }

        private fun readArray(path: String, depth: Int): JsonArray {
            if (depth > maxDepth) fail("入れ子が深すぎます（$maxDepth 段まで）")
            i++ // [
            val items = ArrayList<JsonValue>()
            skipWs()
            if (!atEnd() && s[i] == ']') { i++; return JsonArray(path, items) }
            while (true) {
                items += readValue(path, null, items.size, depth)
                skipWs()
                if (atEnd()) fail("配列が閉じていません")
                when (s[i]) {
                    ',' -> i++
                    ']' -> { i++; return JsonArray(path, items) }
                    else -> fail("',' か ']' がありません")
                }
            }
        }

        private fun literal(word: String) {
            if (!s.startsWith(word, i)) fail("値として読めない文字があります")
            i += word.length
        }

        private fun readString(): String {
            i++ // "
            val sb = StringBuilder()
            while (true) {
                if (atEnd()) fail("文字列が閉じていません")
                val c = s[i++]
                when {
                    c == '"' -> break
                    c == '\\' -> {
                        if (atEnd()) fail("文字列が閉じていません")
                        sb.append(
                            when (val e = s[i++]) {
                                '"' -> '"'
                                '\\' -> '\\'
                                '/' -> '/'
                                'b' -> '\b'
                                'f' -> '\u000C'
                                'n' -> '\n'
                                'r' -> '\r'
                                't' -> '\t'
                                'u' -> readHex4()
                                else -> fail("不正なエスケープ \\$e があります")
                            },
                        )
                    }
                    c < ' ' -> fail("文字列に制御文字があります")
                    else -> sb.append(c)
                }
                // 1 文字は 1 バイト以上なので、文字数が上限を超えたらバイト数も超えている
                if (sb.length > maxStringBytes) fail("文字列が長すぎます（$maxStringBytes バイトまで）")
            }
            if (utf8Length(sb) > maxStringBytes) fail("文字列が長すぎます（$maxStringBytes バイトまで）")
            return sb.toString()
        }

        /** UTF-8 にしたときのバイト数。対になっていないサロゲート（\uD800 だけ、など）は拒む */
        private fun utf8Length(sb: CharSequence): Int {
            var n = 0
            var k = 0
            while (k < sb.length) {
                val ch = sb[k]
                when {
                    Character.isHighSurrogate(ch) -> {
                        if (k + 1 >= sb.length || !Character.isLowSurrogate(sb[k + 1])) fail("対になっていないサロゲートがあります")
                        n += 4
                        k += 2
                        continue
                    }
                    Character.isLowSurrogate(ch) -> fail("対になっていないサロゲートがあります")
                    ch.code < 0x80 -> n += 1
                    ch.code < 0x800 -> n += 2
                    else -> n += 3
                }
                k++
            }
            return n
        }

        private fun readHex4(): Char {
            if (i + 4 > s.length) fail("\\u の後ろに 16 進 4 桁がありません")
            var v = 0
            repeat(4) {
                val d = Character.digit(s[i++], 16)
                if (d < 0) fail("\\u の後ろに 16 進 4 桁がありません")
                v = v * 16 + d
            }
            return v.toChar()
        }

        private fun readNumber(): JsonNumber {
            val start = i
            if (s[i] == '-') i++
            if (atEnd()) fail("数が途中で切れています")
            when {
                s[i] == '0' -> i++
                s[i] in '1'..'9' -> while (!atEnd() && s[i] in '0'..'9') i++
                else -> fail("数の形が不正です")
            }
            var integer = true
            if (!atEnd() && s[i] == '.') {
                integer = false
                i++
                if (atEnd() || s[i] !in '0'..'9') fail("小数点の後ろに数字がありません")
                while (!atEnd() && s[i] in '0'..'9') i++
            }
            if (!atEnd() && (s[i] == 'e' || s[i] == 'E')) {
                integer = false
                i++
                if (!atEnd() && (s[i] == '+' || s[i] == '-')) i++
                if (atEnd() || s[i] !in '0'..'9') fail("指数に数字がありません")
                while (!atEnd() && s[i] in '0'..'9') i++
            }
            if (i - start > 64) fail("数が長すぎます")
            val text = s.substring(start, i)
            // 形は上で確かめてあるので、Java の読み取り（最も近い f32 に丸める）に渡してよい
            val f = text.toFloat()
            if (!f.isFinite()) fail("数が大きすぎます（f32 で無限大になります）")
            return JsonNumber(f, if (integer) text.toLongOrNull() else null)
        }
    }
}

/** [StrictJson] が返す値 */
sealed interface JsonValue

class JsonString(val value: String) : JsonValue

/**
 * 数。[float] は最も近い f32、[long] は小数点も指数もなく、Long に収まるときだけ入る。
 * 整数の欄に `1.0` や `1e2` が書かれていたら拒めるように、整数かどうかは書き方で決める。
 */
class JsonNumber(val float: Float, val long: Long?) : JsonValue

class JsonBool private constructor(val value: Boolean) : JsonValue {
    companion object {
        val TRUE = JsonBool(true)
        val FALSE = JsonBool(false)
    }
}

object JsonNull : JsonValue

/** 配列。[path] はメッセージ用の場所 */
class JsonArray(val path: String, val items: List<JsonValue>) : JsonValue {
    val size: Int get() = items.size

    fun at(index: Int): String = "$path[$index]"

    fun objects(): List<JsonObject> = items.mapIndexed { i, v -> v.asObject(at(i)) }

    fun strings(): List<String> = items.mapIndexed { i, v -> v.asString(at(i)) }

    fun ints(range: IntRange): IntArray = IntArray(items.size) { items[it].asInt(at(it), range) }

    fun floats(range: ClosedFloatingPointRange<Float>? = null): FloatArray = FloatArray(items.size) { items[it].asFloat(at(it), range) }
}

/** オブジェクト。キーの並びは書かれた順。[path] はメッセージ用の場所 */
class JsonObject(val path: String, private val members: Map<String, JsonValue>) : JsonValue {
    val keys: Set<String> get() = members.keys

    operator fun get(key: String): JsonValue? = members[key]

    fun at(key: String): String = "$path.$key"

    private fun missing(key: String): Nothing = throw KeshinFormatException("${at(key)} がありません")

    fun stringOrNull(key: String): String? = members[key]?.asString(at(key))

    fun string(key: String): String = stringOrNull(key) ?: missing(key)

    fun intOrNull(key: String, range: IntRange): Int? = members[key]?.asInt(at(key), range)

    fun int(key: String, range: IntRange): Int = intOrNull(key, range) ?: missing(key)

    fun floatOrNull(key: String, range: ClosedFloatingPointRange<Float>? = null): Float? = members[key]?.asFloat(at(key), range)

    fun float(key: String, range: ClosedFloatingPointRange<Float>? = null): Float = floatOrNull(key, range) ?: missing(key)

    fun boolOrNull(key: String): Boolean? = members[key]?.asBool(at(key))

    fun bool(key: String, default: Boolean): Boolean = boolOrNull(key) ?: default

    fun objOrNull(key: String): JsonObject? = members[key]?.asObject(at(key))

    fun obj(key: String): JsonObject = objOrNull(key) ?: missing(key)

    fun arrayOrNull(key: String): JsonArray? = members[key]?.asArray(at(key))

    fun array(key: String): JsonArray = arrayOrNull(key) ?: missing(key)
}

fun JsonValue.asString(where: String): String =
    (this as? JsonString)?.value ?: throw KeshinFormatException("$where が文字列ではありません")

fun JsonValue.asBool(where: String): Boolean =
    (this as? JsonBool)?.value ?: throw KeshinFormatException("$where が真偽値ではありません")

fun JsonValue.asObject(where: String): JsonObject =
    this as? JsonObject ?: throw KeshinFormatException("$where がオブジェクトではありません")

fun JsonValue.asArray(where: String): JsonArray =
    this as? JsonArray ?: throw KeshinFormatException("$where が配列ではありません")

fun JsonValue.asInt(where: String, range: IntRange): Int {
    val n = this as? JsonNumber ?: throw KeshinFormatException("$where が数ではありません")
    val v = n.long ?: throw KeshinFormatException("$where が整数ではありません")
    if (v < range.first || v > range.last) throw KeshinFormatException("$where が範囲外です ($v)")
    return v.toInt()
}

fun JsonValue.asFloat(where: String, range: ClosedFloatingPointRange<Float>? = null): Float {
    val n = this as? JsonNumber ?: throw KeshinFormatException("$where が数ではありません")
    if (range != null && n.float !in range) throw KeshinFormatException("$where が範囲外です (${n.float})")
    return n.float
}
