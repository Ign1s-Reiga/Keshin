package net.reiga7953.keshin.format

import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt

/*
 * manifest・glb・gimmick・springs の読み込みで共通に使う小さな関数。
 * どれも問題があれば KeshinFormatException を投げ、メッセージには JSON の中の場所を入れる。
 */

internal fun reject(message: String): Nothing = throw KeshinFormatException(message)

/** UTF-8 のバイト数で長さを確かめた文字列。[allowEmpty] が偽なら空も拒む */
internal fun JsonValue.asText(where: String, maxBytes: Int, allowEmpty: Boolean): String {
    val s = asString(where)
    if (!allowEmpty && s.isEmpty()) reject("$where が空です")
    if (s.toByteArray(Charsets.UTF_8).size > maxBytes) reject("$where が長すぎます（$maxBytes バイトまで）")
    return s
}

internal fun JsonObject.textOrNull(key: String, maxBytes: Int, allowEmpty: Boolean = true): String? =
    this[key]?.asText(at(key), maxBytes, allowEmpty)

internal fun JsonObject.text(key: String, maxBytes: Int, allowEmpty: Boolean = true): String =
    textOrNull(key, maxBytes, allowEmpty) ?: reject("${at(key)} がありません")

/** 文字列の種類。[values] のキーのどれかでなければ拒む */
internal fun <T> JsonObject.choiceOrNull(key: String, values: Map<String, T>): T? {
    val s = stringOrNull(key) ?: return null
    return values[s] ?: reject("${at(key)} の値 \"$s\" は使えません（${values.keys.joinToString("、")} のどれか）")
}

internal fun <T> JsonObject.choice(key: String, values: Map<String, T>): T =
    choiceOrNull(key, values) ?: reject("${at(key)} がありません")

/** 決まった数の実数の配列 */
internal fun JsonArray.fixedFloats(n: Int, range: ClosedFloatingPointRange<Float>? = null): FloatArray {
    if (size != n) reject("$path の要素は $n 個です（${size} 個あります）")
    return floats(range)
}

internal fun JsonObject.fixedFloatsOrNull(key: String, n: Int, range: ClosedFloatingPointRange<Float>? = null): FloatArray? =
    arrayOrNull(key)?.fixedFloats(n, range)

internal fun JsonObject.vec3OrNull(key: String): Vec3? = fixedFloatsOrNull(key, 3)?.let { Vec3(it[0], it[1], it[2]) }

/** 単位クォータニオン (x, y, z, w)。長さが 1 から 0.001 より離れていれば拒み、そうでなければ長さを 1 に直す */
internal fun JsonArray.unitQuat(): Quat {
    val f = fixedFloats(4)
    val len = sqrt(f[0] * f[0] + f[1] * f[1] + f[2] * f[2] + f[3] * f[3])
    if (!(abs(len - 1f) <= UNIT_QUAT_TOLERANCE)) reject("$path が単位クォータニオンではありません（長さ $len）")
    return Quat(f[0] / len, f[1] / len, f[2] / len, f[3] / len)
}

internal const val UNIT_QUAT_TOLERANCE = 1e-3f

/** 0 から [size] − 1 までの番号。[what] はメッセージ用（「パラメーター」など） */
internal fun JsonValue.asIndex(where: String, size: Int, what: String): Int {
    val n = this as? JsonNumber ?: reject("$where が数ではありません")
    val v = n.long ?: reject("$where が整数ではありません")
    if (v !in 0..<size) reject("$where の番号 $v が範囲外です（$what は $size 個）")
    return v.toInt()
}

internal fun JsonObject.indexOrNull(key: String, size: Int, what: String): Int? = this[key]?.asIndex(at(key), size, what)

internal fun JsonObject.index(key: String, size: Int, what: String): Int = indexOrNull(key, size, what) ?: reject("${at(key)} がありません")

internal fun JsonArray.indexArray(size: Int, what: String): IntArray = IntArray(this.size) { items[it].asIndex(at(it), size, what) }

/**
 * 名前付きの参照 `"<番号>-<名前>"`（設計書「共通の決まり」）を番号にする。
 * 最初の `-` で分け、番号は 10 進で先頭に 0 を付けない。その番号の名前（[names]）と一致しなければ拒む。
 */
internal fun JsonValue.asNamedRef(where: String, names: List<String>, what: String): Int {
    val ref = asString(where)
    val dash = ref.indexOf('-')
    val digits = if (dash > 0) ref.substring(0, dash) else ""
    val wellFormed = digits.isNotEmpty() && digits.length <= 9 && digits.all { it in '0'..'9' } && (digits.length == 1 || digits[0] != '0')
    if (!wellFormed) reject("$where の参照 \"$ref\" は \"<番号>-<名前>\" の形ではありません")
    val index = digits.toInt()
    if (index >= names.size) reject("$where の参照 \"$ref\" の番号が範囲外です（$what は ${names.size} 個）")
    val name = ref.substring(dash + 1)
    if (name != names[index]) reject("$where の参照 \"$ref\" の名前が、$what $index 番の名前 \"${names[index]}\" と合いません")
    return index
}

internal fun JsonObject.namedRef(key: String, names: List<String>, what: String): Int =
    (this[key] ?: reject("${at(key)} がありません")).asNamedRef(at(key), names, what)

internal fun JsonArray.namedRefs(names: List<String>, what: String): IntArray =
    IntArray(size) { items[it].asNamedRef(at(it), names, what) }

/** 同じ番号が 2 回あれば拒む */
internal fun IntArray.requireDistinct(where: String, what: String) {
    val seen = HashSet<Int>()
    for (v in this) if (!seen.add(v)) reject("$where に同じ$what（$v 番）が 2 回あります")
}

/** 配列の要素の数の上限 */
internal fun JsonArray.limit(max: Int, what: String): JsonArray {
    if (size > max) reject("$path の${what}が多すぎます（${size} 個。$max まで）")
    return this
}

/**
 * 曲線のキー。(時刻, 値, 入りの傾き, 出の傾き) を 1 つのキーとして平らに並べたもの。
 * キーは 1 個以上 [maxKeys] 個まで、時刻は増えていく順。傾きの null は無限大（段差）にする。
 */
internal fun JsonArray.curveKeys(maxKeys: Int, timeRange: ClosedFloatingPointRange<Float>? = null): FloatArray {
    if (size == 0) reject("$path にキーがありません")
    if (size % 4 != 0) reject("$path の長さが 4 の倍数ではありません（キー 1 つは時刻・値・入りの傾き・出の傾きの 4 つ）")
    val count = size / 4
    if (count > maxKeys) reject("$path のキーが多すぎます（$count 個。$maxKeys まで）")
    val out = FloatArray(size)
    for (k in 0 until count) {
        val i = k * 4
        val t = items[i].asFloat(at(i), timeRange)
        if (k > 0 && !(t > out[i - 4])) reject("$path の時刻が増えていく順ではありません（${k} 番目のキー）")
        out[i] = t
        out[i + 1] = items[i + 1].asFloat(at(i + 1))
        out[i + 2] = items[i + 2].asSlope(at(i + 2))
        out[i + 3] = items[i + 3].asSlope(at(i + 3))
    }
    return out
}

private fun JsonValue.asSlope(where: String): Float = if (this is JsonNull) Float.POSITIVE_INFINITY else asFloat(where)

/** 書いてはいけないキーがあれば拒む（[why] はメッセージに足す理由） */
internal fun JsonObject.forbid(keys: Collection<String>, why: String) {
    for (k in keys) if (this[k] != null) reject("${at(k)} は書けません（$why）")
}

/** `upperChest` のような名前。enum の `UPPER_CHEST` から作る */
internal fun camelName(enumName: String): String {
    val parts = enumName.lowercase().split('_')
    return parts[0] + parts.drop(1).joinToString("") { p -> p.replaceFirstChar { it.uppercaseChar() } }
}
