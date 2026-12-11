package net.reiga7953.keshin.format

/** テスト用の JSON の書き出し。Map・List・文字列・数・真偽・null と、FloatArray・IntArray を書ける */
object TestJson {
    fun write(value: Any?): String = StringBuilder().also { append(it, value) }.toString()

    fun bytes(value: Any?): ByteArray = write(value).toByteArray(Charsets.UTF_8)

    private fun append(sb: StringBuilder, v: Any?) {
        when (v) {
            null -> sb.append("null")
            is String -> quote(sb, v)
            is Boolean, is Int, is Long -> sb.append(v.toString())
            is Float -> {
                require(v.isFinite()) { "JSON に書けない数: $v" }
                sb.append(v.toString())
            }
            is Double -> {
                require(v.isFinite()) { "JSON に書けない数: $v" }
                sb.append(v.toString())
            }
            is FloatArray -> append(sb, v.toList())
            is IntArray -> append(sb, v.toList())
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for ((k, value) in v) {
                    if (!first) sb.append(',')
                    first = false
                    quote(sb, k as String)
                    sb.append(':')
                    append(sb, value)
                }
                sb.append('}')
            }
            is List<*> -> {
                sb.append('[')
                v.forEachIndexed { i, item ->
                    if (i > 0) sb.append(',')
                    append(sb, item)
                }
                sb.append(']')
            }
            else -> error("JSON に書けない値: $v")
        }
    }

    private fun quote(sb: StringBuilder, s: String) {
        sb.append('"')
        for (c in s) {
            when {
                c == '"' -> sb.append("\\\"")
                c == '\\' -> sb.append("\\\\")
                c < ' ' -> sb.append("\\u%04x".format(c.code))
                else -> sb.append(c)
            }
        }
        sb.append('"')
    }
}

/** 書き換えやすい JSON のオブジェクト */
fun obj(vararg pairs: Pair<String, Any?>): MutableMap<String, Any?> = linkedMapOf(*pairs)

/** 書き換えやすい JSON の配列 */
fun arr(vararg items: Any?): MutableList<Any?> = mutableListOf(*items)

@Suppress("UNCHECKED_CAST")
fun Any?.o(key: String): MutableMap<String, Any?> = (this as MutableMap<String, Any?>)[key] as MutableMap<String, Any?>

@Suppress("UNCHECKED_CAST")
fun Any?.a(key: String): MutableList<Any?> = (this as MutableMap<String, Any?>)[key] as MutableList<Any?>

@Suppress("UNCHECKED_CAST")
fun Any?.at(index: Int): MutableMap<String, Any?> = (this as MutableList<Any?>)[index] as MutableMap<String, Any?>
