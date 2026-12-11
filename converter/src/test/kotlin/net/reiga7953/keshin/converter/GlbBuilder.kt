package net.reiga7953.keshin.converter

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** テスト用に GLB を組み立てる。 */
class GlbBuilder {
    private val bin = ByteArrayOutputStream()
    private val views = ArrayList<JsonElement>()
    private val accessors = ArrayList<JsonElement>()

    private fun align() {
        while (bin.size() % 4 != 0) bin.write(0)
    }

    private fun view(bytes: ByteArray): Int {
        align()
        val offset = bin.size()
        bin.write(bytes)
        views += obj("buffer" to 0, "byteOffset" to offset, "byteLength" to bytes.size)
        return views.size - 1
    }

    fun floats(data: FloatArray, type: String): Int {
        val bb = ByteBuffer.allocate(data.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        data.forEach { bb.putFloat(it) }
        val comps = mapOf("SCALAR" to 1, "VEC2" to 2, "VEC3" to 3, "VEC4" to 4, "MAT4" to 16).getValue(type)
        accessors += obj("bufferView" to view(bb.array()), "componentType" to 5126, "count" to data.size / comps, "type" to type)
        return accessors.size - 1
    }

    fun ushorts(data: IntArray, type: String): Int {
        val bb = ByteBuffer.allocate(data.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        data.forEach { bb.putShort(it.toShort()) }
        val comps = if (type == "VEC4") 4 else 1
        accessors += obj("bufferView" to view(bb.array()), "componentType" to 5123, "count" to data.size / comps, "type" to type)
        return accessors.size - 1
    }

    fun imageView(bytes: ByteArray): Int = view(bytes)

    fun build(root: Map<String, Any?>): ByteArray {
        align()
        val full = root.toMutableMap()
        full["asset"] = mapOf("version" to "2.0")
        full["buffers"] = listOf(mapOf("byteLength" to bin.size()))
        full["bufferViews"] = JsonArray(views)
        full["accessors"] = JsonArray(accessors)
        var json = toJson(full).toString().toByteArray(Charsets.UTF_8)
        while (json.size % 4 != 0) json += ' '.code.toByte()
        val binBytes = bin.toByteArray()
        val total = 12 + 8 + json.size + 8 + binBytes.size
        val bb = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        bb.putInt(0x46546C67); bb.putInt(2); bb.putInt(total)
        bb.putInt(json.size); bb.putInt(0x4E4F534A); bb.put(json)
        bb.putInt(binBytes.size); bb.putInt(0x004E4942); bb.put(binBytes)
        return bb.array()
    }

    companion object {
        fun obj(vararg pairs: Pair<String, Any?>): JsonObject = toJson(mapOf(*pairs)) as JsonObject

        fun toJson(v: Any?): JsonElement = when (v) {
            null -> kotlinx.serialization.json.JsonNull
            is JsonElement -> v
            is String -> JsonPrimitive(v)
            is Number -> JsonPrimitive(v)
            is Boolean -> JsonPrimitive(v)
            is Map<*, *> -> JsonObject(v.entries.associate { (k, x) -> k as String to toJson(x) })
            is List<*> -> JsonArray(v.map { toJson(it) })
            is FloatArray -> JsonArray(v.map { JsonPrimitive(it) })
            is IntArray -> JsonArray(v.map { JsonPrimitive(it) })
            else -> error("unsupported ${v::class}")
        }
    }
}
