package net.reiga7953.keshin.format

import net.reiga7953.keshin.math.Mat4
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Transform
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.AlphaMode
import net.reiga7953.keshin.model.ImageFormat
import net.reiga7953.keshin.model.MagFilter
import net.reiga7953.keshin.model.Material
import net.reiga7953.keshin.model.Mesh
import net.reiga7953.keshin.model.MinFilter
import net.reiga7953.keshin.model.MorphTarget
import net.reiga7953.keshin.model.Node
import net.reiga7953.keshin.model.Primitive
import net.reiga7953.keshin.model.Sampler
import net.reiga7953.keshin.model.Shading
import net.reiga7953.keshin.model.Skin
import net.reiga7953.keshin.model.ToonShadow
import net.reiga7953.keshin.model.Wrap
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** glb を読んだ結果。画像は形式と透明度の有無だけ（中身は tar の中の別のファイル） */
internal class GlbModel(
    val nodes: List<Node>,
    val nodeOrder: IntArray,
    val skins: List<Skin>,
    val meshes: List<Mesh>,
    val materials: List<Material>,
    val images: List<GlbImage>,
) {
    val nodeNames: List<String> = nodes.map { it.name }
    val materialNames: List<String> = materials.map { it.name }
}

/** glTF の画像 1 つ。[alpha] は `KESHIN_image_alpha` で透明度の画像を指しているか */
internal class GlbImage(val format: ImageFormat, val alpha: Boolean)

/**
 * `model.glb` を読む（設計書「model.glb」）。glb の枠と、glTF の使ってよい範囲を確かめ、メモリ上の形にする。
 * 範囲の外の機能や拡張を見つけたら拒む。
 */
internal object GlbReader {
    const val SOURCE = "model.glb"
    const val EXT_UNLIT = "KHR_materials_unlit"
    const val EXT_TOON = "KESHIN_materials_toon"
    const val EXT_ALPHA = "KESHIN_image_alpha"
    val EXTENSIONS = setOf(EXT_UNLIT, EXT_TOON, EXT_ALPHA)

    fun read(bytes: ByteArray, limits: KeshinLimits): GlbModel = GlbParser(bytes, limits).parse()
}

private class GlbParser(private val file: ByteArray, private val limits: KeshinLimits) {
    private val buf: ByteBuffer = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN)
    private var binStart = 0
    private var binLength = 0
    private var bufferLength = 0
    private var used: Set<String> = emptySet()
    private val views = ArrayList<View>()
    private val accessors = ArrayList<Accessor>()

    private class View(val start: Int, val length: Int)

    /** [start] は glb の中の位置。bufferView が無ければ -1（中身は全部 0 に、[sparse] があればその値を重ねる） */
    private class Accessor(val start: Int, val componentType: Int, val type: String, val count: Int, val normalized: Boolean, val sparse: Sparse?)

    /** アクセサーの sparse。[indexStart]・[valueStart] は glb の中の位置 */
    private class Sparse(val count: Int, val indexStart: Int, val indexType: Int, val valueStart: Int)

    /** シェイプキーの差分のうち、ちょうど 0 でない頂点の番号（小さい順）と、その順の xyz */
    private class Deltas(val vertices: IntArray, val values: FloatArray)

    fun parse(): GlbModel {
        val g = readFrame()
        readRoot(g)
        readBuffer(g)
        readBufferViews(g)
        readAccessors(g)
        val samplers = readSamplers(g)
        val images = readImages(g)
        val textures = readTextures(g, images.size, samplers)
        val materials = readMaterials(g, textures)
        val tree = readNodes(g)
        val skins = readSkins(g, tree.nodes.size)
        val meshes = readMeshes(g, tree, skins, materials.size)
        return GlbModel(tree.nodes, tree.order, skins, meshes, materials, images)
    }

    // ------------------------------------------------------------------ 枠

    private fun u32(at: Int): Long = buf.getInt(at).toLong() and 0xFFFFFFFFL

    private fun readFrame(): JsonObject {
        if (file.size < 28) reject("$SOURCE が短すぎます")
        if (u32(0) != MAGIC) reject("$SOURCE が glb ではありません")
        if (u32(4) != 2L) reject("$SOURCE の glb の版が 2 ではありません")
        if (u32(8) != file.size.toLong()) reject("$SOURCE に書かれた長さがファイルの長さと合いません")
        val jsonLength = u32(12)
        if (u32(16) != CHUNK_JSON) reject("$SOURCE の最初の塊が JSON ではありません")
        if (jsonLength % 4 != 0L) reject("$SOURCE の JSON の塊の長さが 4 の倍数ではありません")
        val jsonEnd = 20L + jsonLength
        if (jsonEnd + 8 > file.size) reject("$SOURCE に BIN の塊がありません")
        val bin = u32(jsonEnd.toInt())
        if (u32(jsonEnd.toInt() + 4) != CHUNK_BIN) reject("$SOURCE の 2 つ目の塊が BIN ではありません")
        if (bin % 4 != 0L) reject("$SOURCE の BIN の塊の長さが 4 の倍数ではありません")
        if (jsonEnd + 8 + bin != file.size.toLong()) reject("$SOURCE の BIN の塊の長さがファイルの残りと合いません（途中で切れているか、後ろに余計なデータがあります）")
        binStart = (jsonEnd + 8).toInt()
        binLength = bin.toInt()
        return StrictJson.parse(file.copyOfRange(20, jsonEnd.toInt()), SOURCE)
    }

    // ------------------------------------------------------------------ いちばん外

    private fun readRoot(g: JsonObject) {
        val asset = g.obj("asset")
        if (asset.string("version") != "2.0") reject("${asset.at("version")} が \"2.0\" ではありません")
        g.forbid(listOf("animations", "cameras"), "アニメーションは gimmick.json に書く")
        g.forbid(listOf("extensionsRequired"), "ほかのツールでも開けるように書かない")
        val list = g.arrayOrNull("extensionsUsed")?.strings() ?: emptyList()
        for (e in list) if (e !in GlbReader.EXTENSIONS) reject("${g.at("extensionsUsed")} の拡張 $e は使えません")
        if (list.toSet().size != list.size) reject("${g.at("extensionsUsed")} に同じ拡張が 2 回あります")
        used = list.toSet()
        checkExtensions(g, emptySet())
        checkExtensions(asset, emptySet())
    }

    /** `extensions` のキーが [allowed] の中にあり、`extensionsUsed` にも書かれていることを確かめる */
    private fun checkExtensions(o: JsonObject, allowed: Set<String>): JsonObject? {
        val ext = o.objOrNull("extensions") ?: return null
        for (k in ext.keys) {
            if (k !in allowed) reject("${ext.path} で拡張 $k は使えません")
            if (k !in used) reject("${ext.path} の拡張 $k が extensionsUsed に書かれていません")
        }
        return ext
    }

    // ------------------------------------------------------------------ buffers・bufferViews・accessors

    private fun readBuffer(g: JsonObject) {
        val buffers = g.array("buffers")
        if (buffers.size != 1) reject("${buffers.path} は 1 つだけです")
        val b = buffers.objects()[0]
        b.forbid(listOf("uri"), "glb の BIN を指す")
        checkExtensions(b, emptySet())
        bufferLength = b.int("byteLength", 1..Int.MAX_VALUE)
        if (bufferLength > binLength || binLength - bufferLength > 3) reject("${b.at("byteLength")} が BIN の塊の長さと合いません")
        for (i in binStart + bufferLength until file.size) if (file[i] != ZERO) reject("$SOURCE の BIN の塊の詰め物が 0 ではありません")
    }

    private fun readBufferViews(g: JsonObject) {
        for (v in g.arrayOrNull("bufferViews")?.objects() ?: emptyList()) {
            v.int("buffer", 0..0)
            v.forbid(listOf("byteStride"), "詰めて並べる")
            checkExtensions(v, emptySet())
            val offset = v.intOrNull("byteOffset", 0..Int.MAX_VALUE) ?: 0
            if (offset % 4 != 0) reject("${v.at("byteOffset")} が 4 の倍数ではありません")
            val length = v.int("byteLength", 1..Int.MAX_VALUE)
            if (offset.toLong() + length > bufferLength) reject("${v.path} の範囲が BIN の外です")
            views += View(binStart + offset, length)
        }
    }

    private fun readAccessors(g: JsonObject) {
        for (a in g.arrayOrNull("accessors")?.objects() ?: emptyList()) {
            checkExtensions(a, emptySet())
            val view = a.indexOrNull("bufferView", views.size, "bufferView")
            val componentType = a.int("componentType", 0..Int.MAX_VALUE)
            val type = a.string("type")
            val components = COMPONENTS[type] ?: reject("${a.at("type")} の \"$type\" は使えません")
            val size = COMPONENT_SIZE[componentType] ?: reject("${a.at("componentType")} の $componentType は使えません")
            if ((type to componentType) !in ALLOWED) reject("${a.path} の型（$type と ${COMPONENT_NAME[componentType]}）の組み合わせは使えません")
            val count = a.int("count", 1..Int.MAX_VALUE)
            var start = -1
            if (view != null) {
                val offset = a.intOrNull("byteOffset", 0..Int.MAX_VALUE) ?: 0
                if (offset % size != 0) reject("${a.at("byteOffset")} が部品の大きさ（$size バイト）の倍数ではありません")
                val v = views[view]
                if (offset.toLong() + count.toLong() * components * size > v.length) reject("${a.path} が bufferView の外を指しています")
                start = v.start + offset
            } else if (a["byteOffset"] != null) {
                reject("${a.at("byteOffset")} は、bufferView が無いので書けません")
            }
            val sparse = a.objOrNull("sparse")?.let { s ->
                // 一部の頂点だけを書く形はシェイプキーの差分だけに使う。そのときは bufferView を書かない（ほかの頂点は 0）
                if (view != null) reject("${a.path} は sparse と bufferView を両方は書けません（sparse を使うときは bufferView を書かない）")
                checkExtensions(s, emptySet())
                val n = s.int("count", 1..count)
                val ix = s.obj("indices")
                checkExtensions(ix, emptySet())
                val iv = views[ix.index("bufferView", views.size, "bufferView")]
                val indexType = ix.int("componentType", 0..Int.MAX_VALUE)
                if (indexType != UNSIGNED_BYTE && indexType != UNSIGNED_SHORT && indexType != UNSIGNED_INT) {
                    reject("${ix.at("componentType")} の $indexType は使えません（unsigned byte か unsigned short か unsigned int にする）")
                }
                val indexSize = COMPONENT_SIZE.getValue(indexType)
                val io = ix.intOrNull("byteOffset", 0..Int.MAX_VALUE) ?: 0
                if (io % indexSize != 0) reject("${ix.at("byteOffset")} が部品の大きさ（$indexSize バイト）の倍数ではありません")
                if (io.toLong() + n.toLong() * indexSize > iv.length) reject("${ix.path} が bufferView の外を指しています")
                val vs = s.obj("values")
                checkExtensions(vs, emptySet())
                val vv = views[vs.index("bufferView", views.size, "bufferView")]
                val vo = vs.intOrNull("byteOffset", 0..Int.MAX_VALUE) ?: 0
                if (vo % size != 0) reject("${vs.at("byteOffset")} が部品の大きさ（$size バイト）の倍数ではありません")
                if (vo.toLong() + n.toLong() * components * size > vv.length) reject("${vs.path} が bufferView の外を指しています")
                Sparse(n, iv.start + io, indexType, vv.start + vo)
            }
            accessors += Accessor(start, componentType, type, count, a.bool("normalized", false), sparse)
        }
    }

    private fun accessor(o: JsonObject, key: String): Accessor = accessors[o.index(key, accessors.size, "アクセサー")]

    /** 全部の要素を bufferView に持つアクセサーか確かめる（bufferView を書かない形と sparse は、シェイプキーの差分だけ） */
    private fun dense(a: Accessor, where: String) {
        if (a.sparse != null) reject("$where は sparse を使えません（sparse はシェイプキーの差分だけ）")
        if (a.start < 0) reject("$where のアクセサーに bufferView がありません（bufferView を書かなくてよいのはシェイプキーの差分だけ）")
    }

    private fun expect(a: Accessor, where: String, type: String, componentType: Int, normalized: Boolean) {
        dense(a, where)
        if (a.type != type || a.componentType != componentType) {
            reject("$where の型が決まりと違います（$type の ${COMPONENT_NAME[componentType]} にする）")
        }
        if (a.normalized != normalized) reject("$where の normalized は $normalized にします")
    }

    private fun floats(a: Accessor, where: String, type: String): FloatArray {
        expect(a, where, type, FLOAT, false)
        val out = FloatArray(a.count * COMPONENTS.getValue(type))
        for (k in out.indices) {
            val f = buf.getFloat(a.start + 4 * k)
            if (!f.isFinite()) reject("$where に NaN か無限大があります")
            out[k] = f
        }
        return out
    }

    /** VEC4 の unsigned byte（normalized）を 0..1 にする */
    private fun unitBytes(a: Accessor, where: String): FloatArray {
        expect(a, where, "VEC4", UNSIGNED_BYTE, true)
        return FloatArray(a.count * 4) { (file[a.start + it].toInt() and 0xFF) / 255f }
    }

    private fun shorts(a: Accessor, where: String): IntArray {
        expect(a, where, "VEC4", UNSIGNED_SHORT, false)
        return IntArray(a.count * 4) { buf.getShort(a.start + 2 * it).toInt() and 0xFFFF }
    }

    private fun triangles(a: Accessor, where: String, vertexCount: Int): IntArray {
        dense(a, where)
        if (a.type != "SCALAR" || (a.componentType != UNSIGNED_SHORT && a.componentType != UNSIGNED_INT)) {
            reject("$where の型が決まりと違います（SCALAR の unsigned short か unsigned int にする）")
        }
        if (a.normalized) reject("$where の normalized は false にします")
        if (a.count % 3 != 0) reject("$where の数が 3 の倍数ではありません")
        val wide = a.componentType == UNSIGNED_INT
        return IntArray(a.count) {
            val v = if (wide) buf.getInt(a.start + 4 * it).toLong() and 0xFFFFFFFFL else (buf.getShort(a.start + 2 * it).toLong() and 0xFFFFL)
            if (v >= vertexCount) reject("$where の頂点の番号 $v が頂点数 $vertexCount を超えています")
            v.toInt()
        }
    }

    // ------------------------------------------------------------------ 画像とマテリアル

    /**
     * シェイプキーの差分（VEC3 の float）を読み、ちょうど 0 でない頂点だけを返す。
     * 全部の頂点を bufferView に持つ形、一部の頂点だけを sparse に持つ形（bufferView は書かない）、どちらも書かない形（全部 0）を読める
     */
    private fun deltas(a: Accessor, where: String): Deltas {
        if (a.type != "VEC3" || a.componentType != FLOAT) reject("$where の型が決まりと違います（VEC3 の float にする）")
        if (a.normalized) reject("$where の normalized は false にします")
        val s = a.sparse
        val n = s?.count ?: if (a.start >= 0) a.count else 0
        val vertices = IntArray(n)
        val values = FloatArray(n * 3)
        var k = 0
        var last = -1L
        for (i in 0 until n) {
            val v: Long
            val at: Int
            if (s != null) {
                v = when (s.indexType) {
                    UNSIGNED_BYTE -> file[s.indexStart + i].toLong() and 0xFFL
                    UNSIGNED_SHORT -> buf.getShort(s.indexStart + 2 * i).toLong() and 0xFFFFL
                    else -> buf.getInt(s.indexStart + 4 * i).toLong() and 0xFFFFFFFFL
                }
                if (v <= last) reject("$where の sparse の頂点の番号が小さい順に並んでいません（$last の次が $v）")
                if (v >= a.count) reject("$where の sparse の頂点の番号 $v が頂点数 ${a.count} を超えています")
                last = v
                at = s.valueStart + 12 * i
            } else {
                v = i.toLong()
                at = a.start + 12 * i
            }
            val x = buf.getFloat(at)
            val y = buf.getFloat(at + 4)
            val z = buf.getFloat(at + 8)
            if (!x.isFinite() || !y.isFinite() || !z.isFinite()) reject("$where に NaN か無限大があります")
            if (x == 0f && y == 0f && z == 0f) continue
            vertices[k] = v.toInt()
            values[k * 3] = x; values[k * 3 + 1] = y; values[k * 3 + 2] = z
            k++
        }
        return Deltas(vertices.copyOf(k), values.copyOf(k * 3))
    }

    /** 位置・法線・接線の差分を、どれかがちょうど 0 でない頂点の並びにまとめる（その頂点に無い差分は 0） */
    private fun morphTarget(p: Deltas, n: Deltas?, t: Deltas?): MorphTarget {
        val parts = listOfNotNull(p, n, t)
        // 小さい順の並びどうしを合わせる。1 回目で数を数え、2 回目で詰める
        fun merge(out: IntArray?): Int {
            val at = IntArray(parts.size)
            var count = 0
            while (true) {
                var next = Int.MAX_VALUE
                for ((j, d) in parts.withIndex()) if (at[j] < d.vertices.size && d.vertices[at[j]] < next) next = d.vertices[at[j]]
                if (next == Int.MAX_VALUE) return count
                for ((j, d) in parts.withIndex()) if (at[j] < d.vertices.size && d.vertices[at[j]] == next) at[j]++
                out?.set(count, next)
                count++
            }
        }
        val vertices = IntArray(merge(null))
        merge(vertices)
        fun spread(d: Deltas?): FloatArray? {
            if (d == null) return null
            val out = FloatArray(vertices.size * 3)
            var i = 0
            for ((j, v) in d.vertices.withIndex()) {
                while (vertices[i] != v) i++
                d.values.copyInto(out, i * 3, j * 3, j * 3 + 3)
            }
            return out
        }
        return MorphTarget(vertices, spread(p)!!, spread(n), spread(t))
    }

    private fun readSamplers(g: JsonObject): List<Sampler> = (g.arrayOrNull("samplers")?.objects() ?: emptyList()).map { s ->
        checkExtensions(s, emptySet())
        Sampler(
            s.intOrNull("magFilter", 0..Int.MAX_VALUE)?.let { v -> MagFilter.entries.firstOrNull { it.gl == v } ?: reject("${s.at("magFilter")} の $v は使えません") },
            s.intOrNull("minFilter", 0..Int.MAX_VALUE)?.let { v -> MinFilter.entries.firstOrNull { it.gl == v } ?: reject("${s.at("minFilter")} の $v は使えません") },
            wrap(s, "wrapS"),
            wrap(s, "wrapT"),
        )
    }

    private fun wrap(s: JsonObject, key: String): Wrap {
        val v = s.intOrNull(key, 0..Int.MAX_VALUE) ?: return Wrap.REPEAT
        return Wrap.entries.firstOrNull { it.gl == v } ?: reject("${s.at(key)} の $v は使えません")
    }

    private fun readImages(g: JsonObject): List<GlbImage> {
        val list = g.arrayOrNull("images")?.limit(limits.maxTextures, "画像")?.objects() ?: emptyList()
        return list.mapIndexed { i, im ->
            im.forbid(listOf("bufferView"), "画像は textures/ のファイルを uri で指す")
            val uri = im.string("uri")
            val format = when (uri) {
                "textures/$i.png" -> ImageFormat.PNG
                "textures/$i.jpg" -> ImageFormat.JPEG
                else -> reject("${im.at("uri")} の \"$uri\" は使えません（\"textures/$i.png\" か \"textures/$i.jpg\" にする）")
            }
            val mime = if (format == ImageFormat.PNG) "image/png" else "image/jpeg"
            if (im.string("mimeType") != mime) reject("${im.at("mimeType")} が uri の拡張子と合いません（\"$mime\" にする）")
            val alpha = checkExtensions(im, setOf(GlbReader.EXT_ALPHA))?.objOrNull(GlbReader.EXT_ALPHA)?.let { a ->
                if (format != ImageFormat.JPEG) reject("${a.path} は JPEG の画像にだけ付けられます")
                val alphaUri = a.string("uri")
                if (alphaUri != "textures/$i.alpha.png") reject("${a.at("uri")} の \"$alphaUri\" は使えません（\"textures/$i.alpha.png\" にする）")
                true
            } ?: false
            GlbImage(format, alpha)
        }
    }

    /** glTF の textures。画像の番号とサンプラーの組 */
    private fun readTextures(g: JsonObject, imageCount: Int, samplers: List<Sampler>): List<Pair<Int, Sampler>> =
        (g.arrayOrNull("textures")?.objects() ?: emptyList()).map { t ->
            checkExtensions(t, emptySet())
            val image = t.index("source", imageCount, "画像")
            val sampler = t.indexOrNull("sampler", samplers.size, "サンプラー")?.let { samplers[it] } ?: Sampler.DEFAULT
            image to sampler
        }

    private fun readMaterials(g: JsonObject, textures: List<Pair<Int, Sampler>>): List<Material> {
        val list = g.arrayOrNull("materials")?.limit(limits.maxMaterials, "マテリアル")?.objects() ?: emptyList()
        return list.map { m ->
            val name = m.text("name", limits.maxStringBytes, allowEmpty = false)
            val pbr = m.objOrNull("pbrMetallicRoughness")
            if (pbr != null) checkExtensions(pbr, emptySet())
            val baseColor = pbr?.fixedFloatsOrNull("baseColorFactor", 4, 0f..1f) ?: floatArrayOf(1f, 1f, 1f, 1f)
            var image = -1
            var sampler = Sampler.DEFAULT
            /** textureInfo（index と texCoord 0）の画像とサンプラー */
            fun texture(info: JsonObject): Pair<Int, Sampler> {
                checkExtensions(info, emptySet())
                val texture = textures[info.index("index", textures.size, "テクスチャ")]
                info.intOrNull("texCoord", 0..0)
                return texture
            }
            pbr?.objOrNull("baseColorTexture")?.let { info ->
                val (i, s) = texture(info)
                image = i
                sampler = s
            }
            val emissive = m.fixedFloatsOrNull("emissiveFactor", 3, 0f..1f) ?: floatArrayOf(0f, 0f, 0f)
            val emissiveTexture = m.objOrNull("emissiveTexture")?.let { texture(it) }
            val alphaMode = m.choiceOrNull("alphaMode", ALPHA_MODES) ?: AlphaMode.OPAQUE
            val cutoff = m.floatOrNull("alphaCutoff", 0f..Float.MAX_VALUE) ?: 0.5f
            val ext = checkExtensions(m, setOf(GlbReader.EXT_UNLIT, GlbReader.EXT_TOON))
            val unlit = ext?.objOrNull(GlbReader.EXT_UNLIT) != null
            val shadeTexture = ext?.objOrNull(GlbReader.EXT_TOON)?.objOrNull("shadeMultiplyTexture")?.let { texture(it) }
            val shadow = ext?.objOrNull(GlbReader.EXT_TOON)?.let { t ->
                val d = ToonShadow(floatArrayOf(0f, 0f, 0f))
                ToonShadow(
                    t.array("shadeColorFactor").fixedFloats(3, 0f..1f),
                    t.floatOrNull("shadeBorder", 0f..1f) ?: d.border,
                    t.floatOrNull("shadeBlur", 0f..1f) ?: d.blur,
                    t.floatOrNull("shadeStrength", 0f..1f) ?: d.strength,
                    t.fixedFloatsOrNull("shade2ndColorFactor", 4, 0f..1f) ?: d.secondColor,
                    t.floatOrNull("shade2ndBorder", 0f..1f) ?: d.secondBorder,
                    t.floatOrNull("shade2ndBlur", 0f..1f) ?: d.secondBlur,
                    t.fixedFloatsOrNull("shadeBorderColorFactor", 3, 0f..1f) ?: d.borderColor,
                    t.floatOrNull("shadeBorderRange", 0f..1f) ?: d.borderRange,
                )
            }
            Material(
                name, if (unlit) Shading.UNLIT else Shading.TOON, baseColor, shadow, image, sampler,
                alphaMode, cutoff, emissive, m.bool("doubleSided", false),
                shadeTexture?.first ?: -1, shadeTexture?.second ?: Sampler.DEFAULT,
                emissiveTexture?.first ?: -1, emissiveTexture?.second ?: Sampler.DEFAULT,
            )
        }
    }

    // ------------------------------------------------------------------ ノード

    private class Tree(val nodes: List<Node>, val order: IntArray, val meshUser: IntArray, val skinOf: IntArray)

    private fun readNodes(g: JsonObject): Tree {
        val list = g.array("nodes").limit(limits.maxNodes, "ノード").objects()
        val n = list.size
        if (n == 0) reject("$SOURCE にノードがありません")
        val meshCount = g.arrayOrNull("meshes")?.size ?: 0
        val skinCount = g.arrayOrNull("skins")?.size ?: 0
        val parent = IntArray(n) { -1 }
        val children = arrayOfNulls<IntArray>(n)
        val meshOf = IntArray(n) { -1 }
        val skinOf = IntArray(n) { -1 }
        val names = ArrayList<String>(n)
        val rests = ArrayList<Transform>(n)
        for ((i, o) in list.withIndex()) {
            names += o.text("name", limits.maxStringBytes, allowEmpty = false)
            o.forbid(listOf("matrix"), "姿勢は translation・rotation・scale で書く")
            o.forbid(listOf("camera", "weights"), "使わない")
            checkExtensions(o, emptySet())
            val t = o.vec3OrNull("translation") ?: Vec3.ZERO
            val r = o.arrayOrNull("rotation")?.unitQuat() ?: Quat.IDENTITY
            val s = o.vec3OrNull("scale") ?: Vec3.ONE
            rests += Transform(t, r, s)
            val ch = o.arrayOrNull("children")?.indexArray(n, "ノード") ?: IntArray(0)
            for (c in ch) {
                if (c == i) reject("${o.at("children")} に自分自身があります")
                if (parent[c] == i) reject("${o.at("children")} に同じノード（$c 番）が 2 回あります")
                if (parent[c] != -1) reject("ノード $c 番の親が 2 つあります（${parent[c]} 番と $i 番）")
                parent[c] = i
            }
            children[i] = ch
            meshOf[i] = o.indexOrNull("mesh", meshCount, "メッシュ") ?: -1
            skinOf[i] = o.indexOrNull("skin", skinCount, "スキン") ?: -1
            if (skinOf[i] >= 0 && meshOf[i] < 0) reject("${o.at("skin")} はメッシュのないノードには付けられません")
        }

        val scenes = g.array("scenes")
        if (scenes.size != 1) reject("${scenes.path} はシーン 1 つだけです")
        g.int("scene", 0..0)
        val scene = scenes.objects()[0]
        checkExtensions(scene, emptySet())
        val roots = scene.arrayOrNull("nodes")?.indexArray(n, "ノード") ?: IntArray(0)
        val isRoot = BooleanArray(n)
        for (r in roots) {
            if (parent[r] != -1) reject("${scene.at("nodes")} のノード $r 番に親があります")
            if (isRoot[r]) reject("${scene.at("nodes")} に同じノード（$r 番）が 2 回あります")
            isRoot[r] = true
        }
        // 根から深さ優先で並べる。どのノードも親は 1 つなので、各ノードは高々 1 回しか出てこない
        val order = IntArray(n)
        var count = 0
        val stack = ArrayDeque<Int>()
        for (k in roots.indices.reversed()) stack.addLast(roots[k])
        while (stack.isNotEmpty()) {
            val i = stack.removeLast()
            order[count++] = i
            val ch = children[i]!!
            for (k in ch.indices.reversed()) stack.addLast(ch[k])
        }
        if (count != n) reject("$SOURCE のノードが木の形になっていません（シーンから辿れないノードがあります）")

        val meshUser = IntArray(meshCount) { -1 }
        for (i in 0 until n) {
            val m = meshOf[i]
            if (m < 0) continue
            if (meshUser[m] != -1) reject("メッシュ $m 番を 2 つのノード（${meshUser[m]} 番と $i 番）が使っています")
            meshUser[m] = i
        }
        for (m in 0 until meshCount) if (meshUser[m] == -1) reject("メッシュ $m 番を使うノードがありません")

        val nodes = List(n) { Node(names[it], parent[it], children[it]!!, rests[it], meshOf[it]) }
        return Tree(nodes, order, meshUser, skinOf)
    }

    // ------------------------------------------------------------------ スキン

    private fun readSkins(g: JsonObject, nodeCount: Int): List<Skin> {
        val bones = HashSet<Int>()
        val skins = (g.arrayOrNull("skins")?.objects() ?: emptyList()).map { s ->
            checkExtensions(s, emptySet())
            val jointsArray = s.array("joints").limit(limits.maxBones, "骨")
            if (jointsArray.size == 0) reject("${jointsArray.path} が空です")
            val joints = jointsArray.indexArray(nodeCount, "ノード")
            joints.requireDistinct(jointsArray.path, "ノード")
            bones.addAll(joints.asList())
            val where = s.at("inverseBindMatrices")
            val a = accessor(s, "inverseBindMatrices")
            val m = floats(a, where, "MAT4")
            if (a.count != joints.size) reject("$where の数（${a.count}）が joints の数（${joints.size}）と合いません")
            Skin(joints, List(joints.size) { j -> Mat4(m.copyOfRange(16 * j, 16 * j + 16)) })
        }
        if (bones.size > limits.maxBones) reject("$SOURCE の骨が多すぎます（${bones.size} 本。${limits.maxBones} まで）")
        return skins
    }

    // ------------------------------------------------------------------ メッシュ

    private var primitiveTotal = 0
    private var vertexTotal = 0L
    private var triangleTotal = 0L
    private var morphTotal = 0
    private var morphVertexTotal = 0L

    private fun readMeshes(g: JsonObject, tree: Tree, skins: List<Skin>, materialCount: Int): List<Mesh> {
        val list = g.arrayOrNull("meshes")?.objects() ?: emptyList()
        return list.mapIndexed { mi, mo ->
            checkExtensions(mo, emptySet())
            val node = tree.meshUser[mi]
            val skin = tree.skinOf[node]
            val jointCount = if (skin >= 0) skins[skin].joints.size else 0
            val prims = mo.array("primitives")
            if (prims.size == 0) reject("${prims.path} が空です")
            val firstPrimitive = primitiveTotal
            primitiveTotal += prims.size
            if (primitiveTotal > limits.maxMeshes) reject("$SOURCE のプリミティブ（マテリアル枠）が多すぎます（${limits.maxMeshes} まで）")
            val primitives = prims.objects().map { readPrimitive(it, skin >= 0, jointCount, materialCount) }
            val targetCount = primitives[0].morphs.size
            if (primitives.any { it.morphs.size != targetCount }) reject("${mo.path} のプリミティブごとにシェイプキーの数が違います")

            val namesArray = mo.objOrNull("extras")?.arrayOrNull("targetNames")
            val names = if (namesArray == null) {
                if (targetCount > 0) reject("${mo.path}.extras.targetNames がありません（シェイプキーの名前）")
                emptyList()
            } else {
                if (namesArray.size != targetCount) reject("${namesArray.path} の数（${namesArray.size}）がシェイプキーの数（$targetCount）と合いません")
                List(namesArray.size) { namesArray.items[it].asText(namesArray.at(it), limits.maxStringBytes, allowEmpty = false) }
            }
            val weights = mo.arrayOrNull("weights")?.fixedFloats(targetCount, 0f..1f) ?: FloatArray(targetCount)
            val firstMorph = morphTotal
            morphTotal += targetCount
            if (morphTotal > limits.maxMorphs) reject("$SOURCE のシェイプキーが多すぎます（${limits.maxMorphs} まで）")
            Mesh(node, skin, primitives, names, weights, firstPrimitive, firstMorph)
        }
    }

    private fun readPrimitive(p: JsonObject, skinned: Boolean, jointCount: Int, materialCount: Int): Primitive {
        checkExtensions(p, emptySet())
        val mode = p.intOrNull("mode", 0..Int.MAX_VALUE) ?: TRIANGLES
        if (mode != TRIANGLES) reject("${p.at("mode")} は 4（三角形）だけです")
        val material = p.indexOrNull("material", materialCount, "マテリアル") ?: -1
        val attrs = p.obj("attributes")
        for (k in attrs.keys) if (k !in ATTRIBUTES) reject("${attrs.at(k)} は使えません")

        val position = accessor(attrs, "POSITION")
        val vertexCount = position.count
        vertexTotal += vertexCount
        if (vertexTotal > limits.maxVertices) reject("$SOURCE の頂点が多すぎます（${limits.maxVertices} まで）")
        fun attribute(key: String): Accessor? {
            if (attrs[key] == null) return null
            val a = accessor(attrs, key)
            if (a.count != vertexCount) reject("${attrs.at(key)} の数（${a.count}）が POSITION の数（$vertexCount）と違います")
            return a
        }
        fun required(key: String): Accessor = attribute(key) ?: reject("${attrs.at(key)} がありません")

        val positions = floats(position, attrs.at("POSITION"), "VEC3")
        val normals = floats(required("NORMAL"), attrs.at("NORMAL"), "VEC3")
        val tangents = attribute("TANGENT")?.let { a ->
            val t = floats(a, attrs.at("TANGENT"), "VEC4")
            for (v in 0 until vertexCount) if (t[v * 4 + 3] != 1f && t[v * 4 + 3] != -1f) reject("${attrs.at("TANGENT")} の $v 番の頂点の w が ±1 ではありません")
            t
        }
        val uv0 = floats(required("TEXCOORD_0"), attrs.at("TEXCOORD_0"), "VEC2")
        val uv1 = attribute("TEXCOORD_1")?.let { floats(it, attrs.at("TEXCOORD_1"), "VEC2") }
        val colors = attribute("COLOR_0")?.let { unitBytes(it, attrs.at("COLOR_0")) }

        var joints: IntArray? = null
        var weights: FloatArray? = null
        if (skinned) {
            joints = shorts(required("JOINTS_0"), attrs.at("JOINTS_0"))
            for (j in joints) if (j >= jointCount) reject("${attrs.at("JOINTS_0")} の骨の番号 $j がスキンの骨の数 $jointCount を超えています")
            weights = normalizedWeights(unitBytes(required("WEIGHTS_0"), attrs.at("WEIGHTS_0")))
        } else {
            attrs.forbid(listOf("JOINTS_0", "WEIGHTS_0"), "スキンのないメッシュ")
        }

        val indices = triangles(accessor(p, "indices"), p.at("indices"), vertexCount)
        triangleTotal += indices.size / 3
        if (triangleTotal > limits.maxTriangles) reject("$SOURCE のポリゴンが多すぎます（${limits.maxTriangles} まで）")

        val morphs = (p.arrayOrNull("targets")?.objects() ?: emptyList()).map { t ->
            for (k in t.keys) if (k != "POSITION" && k != "NORMAL" && k != "TANGENT") reject("${t.at(k)} は使えません（シェイプキーは POSITION・NORMAL・TANGENT だけ）")
            if (t["TANGENT"] != null && tangents == null) reject("${t.at("TANGENT")} は、プリミティブに TANGENT が無いので使えません")
            fun target(key: String): Accessor? {
                if (t[key] == null) return null
                val a = accessor(t, key)
                if (a.count != vertexCount) reject("${t.at(key)} の数（${a.count}）がメッシュの頂点数（$vertexCount）と違います")
                return a
            }
            val dp = target("POSITION") ?: reject("${t.at("POSITION")} がありません")
            val morph = morphTarget(
                deltas(dp, t.at("POSITION")),
                target("NORMAL")?.let { deltas(it, t.at("NORMAL")) },
                target("TANGENT")?.let { deltas(it, t.at("TANGENT")) },
            )
            morphVertexTotal += morph.vertices.size
            if (morphVertexTotal > limits.maxMorphVertices) reject("$SOURCE のシェイプキーの差分を持つ頂点が多すぎます（シェイプキーごとに数えて ${limits.maxMorphVertices} まで）")
            morph
        }
        return Primitive(material, positions, normals, uv0, uv1, colors, joints, weights, indices, morphs, tangents)
    }

    /** 頂点ごとに重みの合計を 1 にする。全部 0 なら 1 本目を 1 にする */
    private fun normalizedWeights(w: FloatArray): FloatArray {
        for (v in 0 until w.size / 4) {
            val i = v * 4
            val sum = w[i] + w[i + 1] + w[i + 2] + w[i + 3]
            if (sum <= 0f) {
                w[i] = 1f; w[i + 1] = 0f; w[i + 2] = 0f; w[i + 3] = 0f
            } else {
                for (k in 0 until 4) w[i + k] /= sum
            }
        }
        return w
    }

    private companion object {
        const val SOURCE = GlbReader.SOURCE
        const val MAGIC = 0x46546C67L
        const val CHUNK_JSON = 0x4E4F534AL
        const val CHUNK_BIN = 0x004E4942L
        const val ZERO: Byte = 0
        const val TRIANGLES = 4
        const val UNSIGNED_BYTE = 5121
        const val UNSIGNED_SHORT = 5123
        const val UNSIGNED_INT = 5125
        const val FLOAT = 5126
        val COMPONENTS = mapOf("SCALAR" to 1, "VEC2" to 2, "VEC3" to 3, "VEC4" to 4, "MAT4" to 16)
        val COMPONENT_SIZE = mapOf(UNSIGNED_BYTE to 1, UNSIGNED_SHORT to 2, UNSIGNED_INT to 4, FLOAT to 4)
        val COMPONENT_NAME = mapOf(UNSIGNED_BYTE to "unsigned byte", UNSIGNED_SHORT to "unsigned short", UNSIGNED_INT to "unsigned int", FLOAT to "float")

        /** 設計書「頂点の属性の型」に出てくる組み合わせ */
        val ALLOWED = setOf(
            "SCALAR" to UNSIGNED_SHORT, "SCALAR" to UNSIGNED_INT,
            "VEC2" to FLOAT, "VEC3" to FLOAT, "MAT4" to FLOAT,
            "VEC4" to UNSIGNED_BYTE, "VEC4" to UNSIGNED_SHORT, "VEC4" to FLOAT,
        )
        val ATTRIBUTES = setOf("POSITION", "NORMAL", "TANGENT", "TEXCOORD_0", "TEXCOORD_1", "COLOR_0", "JOINTS_0", "WEIGHTS_0")
        val ALPHA_MODES = mapOf("OPAQUE" to AlphaMode.OPAQUE, "MASK" to AlphaMode.CUTOUT, "BLEND" to AlphaMode.BLEND)
    }
}
