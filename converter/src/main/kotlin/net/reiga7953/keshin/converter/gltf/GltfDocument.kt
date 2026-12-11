package net.reiga7953.keshin.converter.gltf

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64

/**
 * glTF 2.0（.gltf / .glb）を読み、アクセサーから数値配列を取り出す。
 * 外部ライブラリは JSON パーサーだけ。拡張は KHR_materials_unlit だけ見る。
 */
class GltfDocument(val json: JsonObject, private val buffers: List<ByteArray>, private val baseDir: Path?) {

    fun array(name: String): List<JsonObject> = (json[name] as? JsonArray)?.map { it.jsonObject } ?: emptyList()

    val nodes by lazy { array("nodes") }
    val meshes by lazy { array("meshes") }
    val skins by lazy { array("skins") }
    val materials by lazy { array("materials") }
    val textures by lazy { array("textures") }
    val images by lazy { array("images") }
    private val accessors by lazy { array("accessors") }
    private val bufferViews by lazy { array("bufferViews") }

    // ------------------------------------------------------------------ アクセサー

    private fun componentCount(type: String) = when (type) {
        "SCALAR" -> 1; "VEC2" -> 2; "VEC3" -> 3; "VEC4" -> 4; "MAT2" -> 4; "MAT3" -> 9; "MAT4" -> 16
        else -> throw GltfException("未対応のアクセサー型 $type")
    }

    private fun componentSize(ct: Int) = when (ct) {
        5120, 5121 -> 1; 5122, 5123 -> 2; 5125, 5126 -> 4
        else -> throw GltfException("未対応の成分型 $ct")
    }

    class AccessorInfo(val count: Int, val components: Int)

    fun accessorInfo(index: Int): AccessorInfo {
        val a = accessors.getOrNull(index) ?: throw GltfException("アクセサー $index がありません")
        return AccessorInfo(a.int("count")!!, componentCount(a.str("type")!!))
    }

    /** 数値を float で取り出す。normalized な整数は 0..1（符号付きは -1..1）に直す。 */
    fun floats(index: Int): FloatArray = read(index) { buf, ct, normalized ->
        when (ct) {
            5126 -> buf.float
            5121 -> (buf.get().toInt() and 0xFF).let { if (normalized) it / 255f else it.toFloat() }
            5120 -> buf.get().toInt().let { if (normalized) maxOf(it / 127f, -1f) else it.toFloat() }
            5123 -> (buf.short.toInt() and 0xFFFF).let { if (normalized) it / 65535f else it.toFloat() }
            5122 -> buf.short.toInt().let { if (normalized) maxOf(it / 32767f, -1f) else it.toFloat() }
            5125 -> (buf.int.toLong() and 0xFFFFFFFFL).toFloat()
            else -> throw GltfException("未対応の成分型 $ct")
        }
    }

    fun ints(index: Int): IntArray {
        val f = read(index) { buf, ct, _ ->
            when (ct) {
                5121 -> (buf.get().toInt() and 0xFF).toFloat()
                5123 -> (buf.short.toInt() and 0xFFFF).toFloat()
                5125 -> buf.int.toFloat()
                else -> throw GltfException("整数のアクセサーではありません (成分型 $ct)")
            }
        }
        return IntArray(f.size) { f[it].toInt() }
    }

    private inline fun read(index: Int, crossinline elem: (ByteBuffer, Int, Boolean) -> Float): FloatArray {
        val a = accessors.getOrNull(index) ?: throw GltfException("アクセサー $index がありません")
        if (a["sparse"] != null) throw GltfException("sparse アクセサーには未対応です（アクセサー $index）")
        val count = a.int("count")!!
        val comps = componentCount(a.str("type")!!)
        val ct = a.int("componentType")!!
        val normalized = a.bool("normalized") ?: false
        val out = FloatArray(count * comps)
        val bvIndex = a.int("bufferView") ?: return out // bufferView なしは全部 0
        val bv = bufferViews[bvIndex]
        val buffer = buffers.getOrNull(bv.int("buffer")!!) ?: throw GltfException("バッファがありません")
        val base = (bv.int("byteOffset") ?: 0) + (a.int("byteOffset") ?: 0)
        val elemSize = componentSize(ct) * comps
        val stride = bv.int("byteStride") ?: elemSize
        if (count > 0 && base + stride * (count - 1) + elemSize > buffer.size) throw GltfException("アクセサー $index がバッファの外を指しています")
        val bb = ByteBuffer.wrap(buffer).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until count) {
            bb.position(base + i * stride)
            for (c in 0 until comps) out[i * comps + c] = elem(bb, ct, normalized)
        }
        return out
    }

    /** 画像のバイト列（PNG / JPEG）。 */
    fun imageBytes(index: Int): ByteArray {
        val img = images.getOrNull(index) ?: throw GltfException("画像 $index がありません")
        img.int("bufferView")?.let { bvIndex ->
            val bv = bufferViews[bvIndex]
            val buffer = buffers[bv.int("buffer")!!]
            val off = bv.int("byteOffset") ?: 0
            return buffer.copyOfRange(off, off + bv.int("byteLength")!!)
        }
        val uri = img.str("uri") ?: throw GltfException("画像 $index にデータがありません")
        return loadUri(uri, baseDir)
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun read(path: Path): GltfDocument {
            val bytes = Files.readAllBytes(path)
            return if (bytes.size >= 12 && String(bytes, 0, 4, Charsets.US_ASCII) == "glTF") readGlb(bytes, path.parent)
            else readGltf(String(bytes, Charsets.UTF_8), path.parent)
        }

        fun readGlb(bytes: ByteArray, baseDir: Path? = null): GltfDocument {
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            bb.position(4)
            val version = bb.int
            if (version != 2) throw GltfException("glTF $version には未対応です（2.0 のみ）")
            val length = bb.int
            if (length > bytes.size) throw GltfException("GLB が途中で切れています")
            var jsonText: String? = null
            var bin: ByteArray? = null
            while (bb.position() + 8 <= length) {
                val chunkLen = bb.int
                val chunkType = bb.int
                val start = bb.position()
                if (start + chunkLen > length) throw GltfException("GLB のチャンクが壊れています")
                when (chunkType) {
                    0x4E4F534A -> jsonText = String(bytes, start, chunkLen, Charsets.UTF_8)
                    0x004E4942 -> bin = bytes.copyOfRange(start, start + chunkLen)
                }
                bb.position(start + chunkLen)
            }
            val root = json.parseToJsonElement(jsonText ?: throw GltfException("GLB に JSON がありません")).jsonObject
            val buffers = (root["buffers"] as? JsonArray)?.mapIndexed { i, b ->
                val uri = b.jsonObject.str("uri")
                when {
                    uri != null -> loadUri(uri, baseDir)
                    i == 0 -> bin ?: throw GltfException("GLB にバイナリがありません")
                    else -> throw GltfException("バッファ $i にデータがありません")
                }
            } ?: emptyList()
            return GltfDocument(root, buffers, baseDir)
        }

        fun readGltf(text: String, baseDir: Path?): GltfDocument {
            val root = json.parseToJsonElement(text).jsonObject
            val buffers = (root["buffers"] as? JsonArray)?.map { b ->
                loadUri(b.jsonObject.str("uri") ?: throw GltfException(".gltf のバッファに uri がありません"), baseDir)
            } ?: emptyList()
            return GltfDocument(root, buffers, baseDir)
        }

        private fun loadUri(uri: String, baseDir: Path?): ByteArray {
            if (uri.startsWith("data:")) {
                val comma = uri.indexOf(',')
                if (comma < 0 || !uri.substring(0, comma).endsWith(";base64")) throw GltfException("未対応の data URI です")
                return Base64.getDecoder().decode(uri.substring(comma + 1))
            }
            val dir = baseDir ?: throw GltfException("外部ファイル $uri を読めません")
            val decoded = java.net.URLDecoder.decode(uri, Charsets.UTF_8)
            val p = dir.resolve(decoded).normalize()
            if (!p.startsWith(dir.normalize())) throw GltfException("フォルダの外を指す uri は読みません: $uri")
            return Files.readAllBytes(p)
        }
    }
}

class GltfException(message: String) : Exception(message)

// ---------------------------------------------------------------------- JSON 補助

fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
fun JsonObject.float(key: String): Float? = (this[key] as? JsonPrimitive)?.floatOrNull
fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
fun JsonObject.floats(key: String): FloatArray? = (this[key] as? JsonArray)?.map { it.jsonPrimitive.floatOrNull ?: 0f }?.toFloatArray()
fun JsonObject.ints(key: String): IntArray? = (this[key] as? JsonArray)?.map { it.jsonPrimitive.intOrNull ?: 0 }?.toIntArray()
fun JsonElement.strings(): List<String> = (this as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull } ?: emptyList()
