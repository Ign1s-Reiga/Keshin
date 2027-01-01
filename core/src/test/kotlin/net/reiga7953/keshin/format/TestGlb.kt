package net.reiga7953.keshin.format

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * テスト用の glb の組み立て。[json] に glTF の JSON を書き、頂点などは [floats] などで BIN に足す。
 * buffers・bufferViews・accessors は [build] のときに入れる（[json] に書いてあればそちらを使う）。
 */
class TestGlb {
    val json: MutableMap<String, Any?> = obj("asset" to obj("version" to "2.0"))
    private val bin = ByteArrayOutputStream()
    val bufferViews: MutableList<Any?> = arr()
    val accessors: MutableList<Any?> = arr()

    /** [build] のときに buffers[0] を書き換える */
    var editBuffer: (MutableMap<String, Any?>) -> Unit = {}

    private fun le(size: Int, fill: ByteBuffer.() -> Unit): ByteArray =
        ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).apply(fill).array()

    /** BIN に足して bufferView を作り、その番号を返す */
    fun view(bytes: ByteArray): Int {
        while (bin.size() % 4 != 0) bin.write(0)
        bufferViews += obj("buffer" to 0, "byteOffset" to bin.size(), "byteLength" to bytes.size)
        bin.write(bytes)
        return bufferViews.size - 1
    }

    fun accessor(bytes: ByteArray, componentType: Int, type: String, count: Int, normalized: Boolean = false): Int {
        val a = obj("bufferView" to view(bytes), "componentType" to componentType, "count" to count, "type" to type)
        if (normalized) a["normalized"] = true
        accessors += a
        return accessors.size - 1
    }

    fun floats(type: String, vararg v: Float): Int {
        val n = COMPONENTS.getValue(type)
        require(v.size % n == 0)
        return accessor(le(v.size * 4) { v.forEach { putFloat(it) } }, 5126, type, v.size / n)
    }

    /** VEC4 の unsigned byte。[normalized] は重みと頂点カラー */
    fun bytes4(normalized: Boolean, vararg v: Int): Int {
        require(v.size % 4 == 0)
        return accessor(ByteArray(v.size) { v[it].toByte() }, 5121, "VEC4", v.size / 4, normalized)
    }

    fun shorts4(vararg v: Int): Int {
        require(v.size % 4 == 0)
        return accessor(le(v.size * 2) { v.forEach { putShort(it.toShort()) } }, 5123, "VEC4", v.size / 4)
    }

    /** 一部の要素だけを sparse で持つ VEC3 の float（bufferView は書かない。ほかの要素は 0）。[indexType] は番号の型（5121・5123・5125） */
    fun sparseVec3(count: Int, indexType: Int, indices: IntArray, vararg values: Float): Int {
        require(values.size == indices.size * 3)
        val iv = when (indexType) {
            5121 -> view(ByteArray(indices.size) { indices[it].toByte() })
            5123 -> view(le(indices.size * 2) { indices.forEach { putShort(it.toShort()) } })
            else -> view(le(indices.size * 4) { indices.forEach { putInt(it) } })
        }
        val vv = view(le(values.size * 4) { values.forEach { putFloat(it) } })
        val sparse = obj("count" to indices.size, "indices" to obj("bufferView" to iv, "componentType" to indexType), "values" to obj("bufferView" to vv))
        accessors += obj("componentType" to 5126, "count" to count, "type" to "VEC3", "sparse" to sparse)
        return accessors.size - 1
    }

    /** bufferView も sparse も書かない VEC3 の float（全部 0） */
    fun zeroVec3(count: Int): Int {
        accessors += obj("componentType" to 5126, "count" to count, "type" to "VEC3")
        return accessors.size - 1
    }

    fun indices16(vararg v: Int): Int = accessor(le(v.size * 2) { v.forEach { putShort(it.toShort()) } }, 5123, "SCALAR", v.size)

    fun indices32(vararg v: Int): Int = accessor(le(v.size * 4) { v.forEach { putInt(it) } }, 5125, "SCALAR", v.size)

    fun build(): ByteArray {
        while (bin.size() % 4 != 0) bin.write(0)
        val binBytes = bin.toByteArray()
        val j = LinkedHashMap(json)
        j.putIfAbsent("buffers", arr(obj("byteLength" to binBytes.size).also(editBuffer)))
        if (bufferViews.isNotEmpty()) j.putIfAbsent("bufferViews", bufferViews)
        if (accessors.isNotEmpty()) j.putIfAbsent("accessors", accessors)
        return frame(TestJson.bytes(j), binBytes)
    }

    companion object {
        val COMPONENTS = mapOf("SCALAR" to 1, "VEC2" to 2, "VEC3" to 3, "VEC4" to 4, "MAT4" to 16)

        /** glb の枠。JSON は空白で、BIN は 0 で 4 の倍数に埋める */
        fun frame(jsonBytes: ByteArray, binBytes: ByteArray): ByteArray {
            val jsonPadded = jsonBytes + ByteArray((4 - jsonBytes.size % 4) % 4) { 0x20 }
            val binPadded = binBytes + ByteArray((4 - binBytes.size % 4) % 4)
            val total = 12 + 8 + jsonPadded.size + 8 + binPadded.size
            return ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN).apply {
                putInt(0x46546C67); putInt(2); putInt(total)
                putInt(jsonPadded.size); putInt(0x4E4F534A); put(jsonPadded)
                putInt(binPadded.size); putInt(0x004E4942); put(binPadded)
            }.array()
        }
    }
}
