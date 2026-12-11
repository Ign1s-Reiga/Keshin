package net.reiga7953.keshin.converter.unity

/**
 * Unity が書き出す YAML（.prefab / .unity / .controller / .anim / .asset / .mat / .meta）を読む。
 *
 * 一般の YAML ではなく、Unity が実際に出す形だけを扱う:
 * - `--- !u!<クラス番号> &<ファイル内 ID>` で始まる複数の文書
 * - インデントによるマップと、キーと同じ深さに並ぶ `- ` のリスト
 * - `{fileID: 0, guid: ..., type: 2}` のような 1 行のフローマップ / `[]`
 * - 一重・二重引用符の文字列（`あ` のようなエスケープ、複数行）と、複数行に続く素の文字列
 *
 * 値は Map / List / String / null で返す。数値も文字列のまま持ち、使う側で変換する。
 */
object UnityYaml {

    class Doc(val classId: Int, val fileId: Long, val type: String, val body: Map<String, Any?>, val stripped: Boolean)

    private class Line(val indent: Int, val text: String)

    private val HEADER = Regex("""^--- !u!(\d+) &(-?\d+)( stripped)?""")

    fun parse(text: String): List<Doc> {
        val docs = ArrayList<Doc>()
        var header: MatchResult? = null
        val buf = ArrayList<Line>()
        fun flush() {
            val h = header ?: return
            val parsed = if (buf.isEmpty()) emptyMap() else (Parser(buf).parseDocument() as? Map<*, *>) ?: emptyMap<String, Any?>()
            val type = parsed.keys.firstOrNull()?.toString() ?: ""
            @Suppress("UNCHECKED_CAST")
            val body = (parsed[type] as? Map<String, Any?>) ?: emptyMap()
            docs += Doc(h.groupValues[1].toInt(), h.groupValues[2].toLong(), type, body, h.groupValues[3].isNotEmpty())
            buf.clear()
        }
        for (raw in text.lineSequence()) {
            val line = raw.trimEnd('\r')
            if (line.startsWith("---")) {
                flush()
                header = HEADER.find(line)
                continue
            }
            if (line.startsWith("%") || line.isBlank()) continue
            val indent = line.indexOfFirst { it != ' ' }
            buf += Line(indent, line.substring(indent))
        }
        flush()
        return docs
    }

    /** ヘッダーのない YAML（.meta など）を 1 つのマップとして読む */
    fun parsePlain(text: String): Map<String, Any?> {
        val lines = text.lineSequence().map { it.trimEnd('\r') }.filter { it.isNotBlank() && !it.startsWith("%") && !it.startsWith("---") }
            .map { l -> val i = l.indexOfFirst { it != ' ' }; Line(i, l.substring(i)) }.toList()
        @Suppress("UNCHECKED_CAST")
        return if (lines.isEmpty()) emptyMap() else (Parser(lines).parseDocument() as? Map<String, Any?>) ?: emptyMap()
    }

    private class Parser(src: List<Line>) {
        private val lines = src.toMutableList()
        private var i = 0

        fun parseDocument(): Any? = if (lines.isEmpty()) null else parseNode(lines[0].indent)

        private fun isSeqItem(t: String) = t == "-" || t.startsWith("- ")

        private fun parseNode(indent: Int): Any? {
            if (i >= lines.size) return null
            return if (isSeqItem(lines[i].text)) parseSeq(lines[i].indent) else parseMap(indent)
        }

        private fun splitKey(t: String): Pair<String, String>? {
            if (t.isEmpty() || t[0] in "{['\"") return null
            val idx = t.indexOf(": ")
            if (idx > 0) return t.substring(0, idx) to t.substring(idx + 2).trim()
            if (t.endsWith(":")) return t.dropLast(1) to ""
            return null
        }

        private fun parseMap(indent: Int): Map<String, Any?> {
            val m = LinkedHashMap<String, Any?>()
            while (i < lines.size) {
                val l = lines[i]
                if (l.indent != indent || isSeqItem(l.text)) break
                val (k, rest) = splitKey(l.text) ?: break
                i++
                m[k] = valueAfterKey(rest, indent)
            }
            return m
        }

        private fun valueAfterKey(rest: String, indent: Int): Any? {
            if (rest.isEmpty()) {
                if (i < lines.size) {
                    val nx = lines[i]
                    if (nx.indent > indent) return parseNode(nx.indent)
                    if (nx.indent == indent && isSeqItem(nx.text)) return parseSeq(indent)
                }
                return null
            }
            return inline(rest, indent)
        }

        private fun parseSeq(indent: Int): List<Any?> {
            val list = ArrayList<Any?>()
            while (i < lines.size) {
                val l = lines[i]
                if (l.indent != indent || !isSeqItem(l.text)) break
                val content = if (l.text == "-") "" else l.text.substring(2).trimStart()
                val contentIndent = indent + (l.text.length - content.length)
                if (content.isEmpty()) {
                    i++
                    list += if (i < lines.size && lines[i].indent > indent) parseNode(lines[i].indent) else null
                    continue
                }
                if (splitKey(content) != null) {
                    // "- key: value" はマップの始まり。続くキーは "- " の分だけ深い
                    lines[i] = Line(contentIndent, content)
                    list += parseMap(contentIndent)
                } else {
                    i++
                    list += inline(content, indent)
                }
            }
            return list
        }

        /** 行の残り（値）を読む。閉じていない引用符や括弧は次の行へ続ける */
        private fun inline(first: String, indent: Int): Any? {
            var text = first
            fun continueWhile(cond: (String) -> Boolean, joiner: String) {
                // 閉じていない引用符・括弧は、閉じるまで次の行を足す。
                // 二重引用符の行末の \ は改行を消す（空白も入れない）
                while (cond(text) && i < lines.size) {
                    text = if (joiner == " " && text.endsWith("\\") && !text.endsWith("\\\\")) text.dropLast(1) + lines[i].text
                    else text + joiner + lines[i].text
                    i++
                }
            }
            when (text[0]) {
                '"' -> continueWhile({ !closedDouble(it) }, " ")
                '\'' -> continueWhile({ !closedSingle(it) }, " ")
                '{', '[' -> continueWhile({ depth(it) > 0 }, " ")
                else -> {
                    // 素の文字列は、より深いインデントの行に続く
                    while (i < lines.size && lines[i].indent > indent && !isSeqItem(lines[i].text)) {
                        text = text + " " + lines[i].text
                        i++
                    }
                }
            }
            return Flow(text).value()
        }

        private fun closedDouble(s: String): Boolean {
            var k = 1
            while (k < s.length) {
                when (s[k]) {
                    '\\' -> k++
                    '"' -> return true
                }
                k++
            }
            return false
        }

        private fun closedSingle(s: String): Boolean {
            var k = 1
            while (k < s.length) {
                if (s[k] == '\'') {
                    if (k + 1 < s.length && s[k + 1] == '\'') k++ else return true
                }
                k++
            }
            return false
        }

        private fun depth(s: String): Int {
            var d = 0
            var q: Char? = null
            var k = 0
            while (k < s.length) {
                val c = s[k]
                if (q != null) {
                    if (c == '\\' && q == '"') k++ else if (c == q) q = null
                } else when (c) {
                    '"', '\'' -> q = c
                    '{', '[' -> d++
                    '}', ']' -> d--
                }
                k++
            }
            return d
        }
    }

    /** フローの値（{...} / [...] / 引用符 / 素の文字列）を読む */
    private class Flow(private val s: String) {
        private var p = 0

        fun value(): Any? {
            skip()
            if (p >= s.length) return null
            return when (s[p]) {
                '{' -> map()
                '[' -> list()
                '"' -> doubleQuoted()
                '\'' -> singleQuoted()
                else -> plain(inFlow = false)
            }
        }

        private fun skip() {
            while (p < s.length && s[p] == ' ') p++
        }

        private fun item(): Any? {
            skip()
            if (p >= s.length) return null
            return when (s[p]) {
                '{' -> map()
                '[' -> list()
                '"' -> doubleQuoted()
                '\'' -> singleQuoted()
                else -> plain(inFlow = true)
            }
        }

        private fun map(): Map<String, Any?> {
            val m = LinkedHashMap<String, Any?>()
            p++ // {
            while (true) {
                skip()
                if (p >= s.length) break
                if (s[p] == '}') { p++; break }
                val keyStart = p
                while (p < s.length && s[p] != ':' && s[p] != '}' && s[p] != ',') p++
                val key = s.substring(keyStart, p).trim()
                var v: Any? = null
                if (p < s.length && s[p] == ':') {
                    p++
                    v = item()
                }
                if (key.isNotEmpty()) m[key] = v
                skip()
                if (p < s.length && s[p] == ',') p++
            }
            return m
        }

        private fun list(): List<Any?> {
            val out = ArrayList<Any?>()
            p++ // [
            while (true) {
                skip()
                if (p >= s.length) break
                if (s[p] == ']') { p++; break }
                out += item()
                skip()
                if (p < s.length && s[p] == ',') p++
            }
            return out
        }

        private fun plain(inFlow: Boolean): String {
            val start = p
            while (p < s.length && !(inFlow && (s[p] == ',' || s[p] == '}' || s[p] == ']'))) p++
            return s.substring(start, p).trim()
        }

        private fun singleQuoted(): String {
            val sb = StringBuilder()
            p++
            while (p < s.length) {
                val c = s[p]
                if (c == '\'') {
                    if (p + 1 < s.length && s[p + 1] == '\'') { sb.append('\''); p += 2; continue }
                    p++; break
                }
                sb.append(c); p++
            }
            return sb.toString()
        }

        private fun doubleQuoted(): String {
            val sb = StringBuilder()
            p++
            while (p < s.length) {
                val c = s[p]
                if (c == '"') { p++; break }
                if (c == '\\' && p + 1 < s.length) {
                    val e = s[p + 1]
                    p += 2
                    when (e) {
                        'n' -> sb.append('\n'); 't' -> sb.append('\t'); 'r' -> sb.append('\r'); '0' -> sb.append('\u0000')
                        '"' -> sb.append('"'); '\\' -> sb.append('\\'); '/' -> sb.append('/'); ' ' -> sb.append(' ')
                        'x' -> { sb.append(s.substring(p, p + 2).toInt(16).toChar()); p += 2 }
                        'u' -> { sb.append(s.substring(p, p + 4).toInt(16).toChar()); p += 4 }
                        'U' -> { sb.appendCodePoint(s.substring(p, p + 8).toInt(16)); p += 8 }
                        else -> sb.append(e)
                    }
                    continue
                }
                sb.append(c); p++
            }
            return sb.toString()
        }
    }
}

// ---------------------------------------------------------------------- 値の取り出し

@Suppress("UNCHECKED_CAST")
fun Any?.ymap(key: String): Map<String, Any?>? = (this as? Map<String, Any?>)?.get(key) as? Map<String, Any?>
fun Any?.ylist(key: String): List<Any?> = ((this as? Map<*, *>)?.get(key) as? List<Any?>) ?: emptyList()
fun Any?.ystr(key: String): String? = (this as? Map<*, *>)?.get(key)?.toString()
fun Any?.yfloat(key: String): Float? = ystr(key)?.let { parseUnityFloat(it) }
fun Any?.yint(key: String): Int? = ystr(key)?.toDoubleOrNull()?.toInt()
fun Any?.ybool(key: String): Boolean = yint(key)?.let { it != 0 } ?: false

fun parseUnityFloat(s: String): Float? = when (s.trim()) {
    "Infinity", "inf", ".inf" -> Float.POSITIVE_INFINITY
    "-Infinity", "-inf", "-.inf" -> Float.NEGATIVE_INFINITY
    "NaN", ".nan" -> Float.NaN
    else -> s.trim().toFloatOrNull()
}

/** `{fileID: ..., guid: ..., type: ...}` の参照 */
data class URef(val fileId: Long, val guid: String?) {
    val isNull: Boolean get() = fileId == 0L
}

fun Any?.yref(key: String): URef? = ymap(key)?.let { m -> URef(m.ystr("fileID")?.toLongOrNull() ?: 0L, m.ystr("guid")?.takeIf { it.isNotEmpty() }) }
fun Any?.asRef(): URef? = (this as? Map<*, *>)?.let { m -> URef(m["fileID"]?.toString()?.toLongOrNull() ?: 0L, m["guid"]?.toString()?.takeIf { it.isNotEmpty() }) }
