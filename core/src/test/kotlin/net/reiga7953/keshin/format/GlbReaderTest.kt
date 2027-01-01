package net.reiga7953.keshin.format

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertContentEquals

/** model.glb の枠と、glTF の使ってよい範囲の検査 */
class GlbReaderTest {

    private fun nodes(k: TestKeshin) = k.glb.json.a("nodes")

    private fun primitive(k: TestKeshin, mesh: Int = 0) = k.glb.json.a("meshes").at(mesh).a("primitives").at(0)

    /** model.glb のバイト列を書き換える */
    private fun rejectsModel(contains: String, edit: (ByteArray) -> ByteArray) {
        val k = TestKeshin()
        assertRejectsFile(contains, TestKeshin.pack(k.entries(edit(k.glb.build()))))
    }

    private fun ByteArray.putU32(at: Int, v: Int) = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN).putInt(at, v)

    @Test
    fun rejectsBrokenFrames() {
        rejectsModel("短すぎます") { ByteArray(20) }
        rejectsModel("glb ではありません") { it.also { b -> b[0] = 0 } }
        rejectsModel("glb の版が 2 ではありません") { it.also { b -> b.putU32(4, 1) } }
        rejectsModel("書かれた長さがファイルの長さと合いません") { it + ByteArray(4) }
        rejectsModel("最初の塊が JSON ではありません") { it.also { b -> b.putU32(16, 0x004E4942) } }
        rejectsModel("JSON の塊の長さが 4 の倍数ではありません") { it.also { b -> b.putU32(12, ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).getInt(12) - 1) } }
        rejectsModel("BIN の塊がありません") { b ->
            val jsonLength = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).getInt(12)
            b.copyOf(20 + jsonLength).also { it.putU32(8, it.size) }
        }
        rejectsModel("BIN の塊の長さがファイルの残りと合いません") { b ->
            (b + ByteArray(4)).also { it.putU32(8, it.size) }
        }
        rejectsModel("2 つ目の塊が BIN ではありません") { b ->
            val jsonLength = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).getInt(12)
            b.also { it.putU32(20 + jsonLength + 4, 0x4E4F534A) }
        }
        rejectsModel("JSON が不正です") { TestGlb.frame("{\"asset\":{}} x".toByteArray(), ByteArray(4)) }
        // buffers[0].byteLength を 1 減らすと、BIN の最後の 1 バイト（0 ではない）が詰め物の扱いになる
        assertRejects("BIN の塊の詰め物が 0 ではありません") { glb.editBuffer = { it["byteLength"] = (it["byteLength"] as Int) - 1 } }
    }

    @Test
    fun rejectsFeaturesOutsideTheProfile() {
        assertRejects("asset.version が \"2.0\" ではありません") { glb.json["asset"] = obj("version" to "1.0") }
        assertRejects("model.glb.animations は書けません") { glb.json["animations"] = arr() }
        assertRejects("model.glb.cameras は書けません") { glb.json["cameras"] = arr() }
        assertRejects("model.glb.extensionsRequired は書けません") { glb.json["extensionsRequired"] = arr(GlbReader.EXT_UNLIT) }
        assertRejects("拡張 KHR_draco_mesh_compression は使えません") { glb.json.a("extensionsUsed") += "KHR_draco_mesh_compression" }
        assertRejects("同じ拡張が 2 回あります") { glb.json.a("extensionsUsed") += GlbReader.EXT_UNLIT }
        assertRejects("で拡張 KHR_materials_unlit は使えません") { nodes(this).at(3)["extensions"] = obj(GlbReader.EXT_UNLIT to obj()) }
        assertRejects("extensionsUsed に書かれていません") { glb.json.a("extensionsUsed").remove(GlbReader.EXT_UNLIT) }
        assertRejects("matrix は書けません") { nodes(this).at(3)["matrix"] = arr(1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1) }
        assertRejects("camera は書けません") { nodes(this).at(3)["camera"] = 0 }
        assertRejects("単位クォータニオンではありません") { nodes(this).at(0)["rotation"] = arr(0, 1, 0, 1) }
        assertRejects("nodes[5].name が空です") { nodes(this).at(5)["name"] = "" }
        assertRejects("nodes[5].name がありません") { nodes(this).at(5).remove("name") }
        assertRejects("materials[1].name がありません") { glb.json.a("materials").at(1).remove("name") }
        assertRejects("buffers[0].uri は書けません") { glb.editBuffer = { it["uri"] = "a.bin" } }
        assertRejects("byteLength が BIN の塊の長さと合いません") { glb.editBuffer = { it["byteLength"] = (it["byteLength"] as Int) - 4 } }
        assertRejects("byteStride は書けません") { glb.bufferViews.at(0)["byteStride"] = 12 }
        assertRejects("byteOffset が 4 の倍数ではありません") { glb.bufferViews.at(0)["byteOffset"] = 2 }
        assertRejects("bufferViews[0] の範囲が BIN の外です") { glb.bufferViews.at(0)["byteLength"] = 1 shl 20 }
        assertRejects("sparse と bufferView を両方は書けません") { glb.accessors.at(0)["sparse"] = obj() }
        assertRejects("bufferView の外を指しています") { glb.accessors.at(bodyPositions)["count"] = 5 }
        assertRejects("bufferView がありません") { glb.accessors.at(0).remove("bufferView") }
        assertRejects("の組み合わせは使えません") { glb.accessors.at(bodyPositions)["componentType"] = 5121 }
        assertRejects("の \"MAT3\" は使えません") { glb.accessors.at(bodyPositions)["type"] = "MAT3" }
        assertRejects("JOINTS_0 の型が決まりと違います") { glb.accessors.at(bodyJoints)["componentType"] = 5121 }
        assertRejects("WEIGHTS_0 の normalized は true にします") { glb.accessors.at(bodyWeights).remove("normalized") }
    }

    @Test
    fun rejectsBrokenTrees() {
        assertRejects("親が 2 つあります") { nodes(this).at(1).a("children") += 4 }
        assertRejects("同じノード（17 番）が 2 回あります") { nodes(this).at(1).a("children") += 17 }
        assertRejects("に自分自身があります") { nodes(this).at(3).a("children") += 3 }
        assertRejects("木の形になっていません") {
            // Hips を RightFoot の子にして、根から辿れない輪を作る
            nodes(this).at(1)["children"] = arr(17)
            nodes(this).at(16)["children"] = arr(2)
        }
        assertRejects("木の形になっていません") { glb.json["scenes"] = arr(obj("nodes" to arr())) }
        assertRejects("のノード 2 番に親があります") { glb.json["scenes"] = arr(obj("nodes" to arr(1, 2))) }
        assertRejects("シーン 1 つだけです") { glb.json["scenes"] = arr(obj("nodes" to arr(1)), obj()) }
        assertRejects("model.glb.scene がありません") { glb.json.remove("scene") }
        assertRejects("2 つのノード（1 番と 17 番）が使っています") { nodes(this).at(1)["mesh"] = 0 }
        assertRejects("メッシュ 1 番を使うノードがありません") { nodes(this).at(0).remove("mesh") }
        assertRejects("メッシュのないノードには付けられません") { nodes(this).at(2)["skin"] = 0 }
        assertRejects("ノードがありません") { glb.json["nodes"] = arr() }
    }

    @Test
    fun rejectsBrokenMeshes() {
        assertRejects("mode は 4（三角形）だけです") { primitive(this)["mode"] = 1 }
        assertRejects("TANGENT の 1 番の頂点の w が ±1 ではありません") {
            primitive(this).o("attributes")["TANGENT"] = glb.floats("VEC4", 1f, 0f, 0f, 1f, 1f, 0f, 0f, 0.5f, 1f, 0f, 0f, 1f, 1f, 0f, 0f, -1f)
        }
        assertRejects("TANGENT の数（1）が POSITION の数（4）と違います") { primitive(this).o("attributes")["TANGENT"] = glb.floats("VEC4", 1f, 0f, 0f, 1f) }
        assertRejects("TANGENT は、プリミティブに TANGENT が無いので使えません") { primitive(this).o("attributes").remove("TANGENT") }
        assertRejects("NORMAL がありません") { primitive(this).o("attributes").remove("NORMAL") }
        assertRejects("indices がありません") { primitive(this).remove("indices") }
        assertRejects("の数（3）が POSITION の数（4）と違います") { primitive(this).o("attributes")["NORMAL"] = glb.floats("VEC3", 0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f) }
        assertRejects("NaN か無限大があります") {
            primitive(this).o("attributes")["POSITION"] = glb.floats("VEC3", Float.NaN, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)
        }
        assertRejects("頂点の番号 9 が頂点数 4 を超えています") { primitive(this)["indices"] = glb.indices16(0, 1, 9) }
        assertRejects("数が 3 の倍数ではありません") { primitive(this)["indices"] = glb.indices16(0, 1, 2, 3) }
        assertRejects("スキンの骨の数 15 を超えています") { primitive(this).o("attributes")["JOINTS_0"] = glb.shorts4(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 15, 0, 0, 0) }
        assertRejects("JOINTS_0 がありません") { primitive(this).o("attributes").remove("JOINTS_0") }
        assertRejects("JOINTS_0 は書けません（スキンのないメッシュ）") { nodes(this).at(17).remove("skin") }
        assertRejects("シェイプキーは POSITION・NORMAL・TANGENT だけ") { primitive(this).a("targets").at(0)["COLOR_0"] = 0 }
        assertRejects("targets[0].POSITION がありません") { primitive(this).a("targets").at(0).remove("POSITION") }
        assertRejects("targetNames の数（2）がシェイプキーの数（1）と合いません") { glb.json.a("meshes").at(0).o("extras")["targetNames"] = arr("A", "B") }
        assertRejects("extras.targetNames がありません") { glb.json.a("meshes").at(0).remove("extras") }
        assertRejects("weights の要素は 1 個です") { glb.json.a("meshes").at(0)["weights"] = arr(0, 0) }
        assertRejects("weights[0] が範囲外です") { glb.json.a("meshes").at(0)["weights"] = arr(1.5f) }
        assertRejects("primitives が空です") { glb.json.a("meshes").at(0)["primitives"] = arr() }
        assertRejects("inverseBindMatrices の数（15）が joints の数（14）と合いません") { glb.json.a("skins").at(0).a("joints").removeAt(14) }
        assertRejects("joints に同じノード（2 番）が 2 回あります") { glb.json.a("skins").at(0).a("joints")[1] = 2 }
    }

    @Test
    fun rejectsBrokenMaterialsAndImages() {
        val images = { k: TestKeshin -> k.glb.json.a("images") }
        assertRejects("\"textures/1.png\" は使えません") { images(this).at(0)["uri"] = "textures/1.png" }
        assertRejects("mimeType が uri の拡張子と合いません") { images(this).at(0)["mimeType"] = "image/jpeg" }
        assertRejects("mimeType がありません") { images(this).at(0).remove("mimeType") }
        assertRejects("images[0].bufferView は書けません") { images(this).at(0)["bufferView"] = 0 }
        assertRejects("JPEG の画像にだけ付けられます") {
            images(this).at(0)["extensions"] = obj(GlbReader.EXT_ALPHA to obj("uri" to "textures/0.alpha.png"))
        }
        assertRejects("\"textures/1.alpha.png\" にする") { images(this).at(1).o("extensions").o(GlbReader.EXT_ALPHA)["uri"] = "textures/2.alpha.png" }
        val materials = { k: TestKeshin -> k.glb.json.a("materials") }
        assertRejects("texCoord が範囲外です") { materials(this).at(2).o("pbrMetallicRoughness").o("baseColorTexture")["texCoord"] = 1 }
        assertRejects("baseColorFactor の要素は 4 個です") { materials(this).at(1).o("pbrMetallicRoughness")["baseColorFactor"] = arr(1, 0, 0) }
        assertRejects("alphaMode の値 \"ADD\" は使えません") { materials(this).at(1)["alphaMode"] = "ADD" }
        assertRejects("shadeColorFactor がありません") { materials(this).at(0).o("extensions")[GlbReader.EXT_TOON] = obj() }
        assertRejects("shadeBlur") { materials(this).at(0).o("extensions").o(GlbReader.EXT_TOON)["shadeBlur"] = 1.5f }
        assertRejects("shade2ndColorFactor の要素は 4 個です") { materials(this).at(0).o("extensions").o(GlbReader.EXT_TOON)["shade2ndColorFactor"] = arr(0.1f, 0.2f, 0.3f) }
        assertRejects("extensionsUsed の拡張 KHR_texture_transform は使えません") { glb.json.a("extensionsUsed") += "KHR_texture_transform" }
        assertRejects("baseColorTexture.extensions で拡張 KHR_texture_transform は使えません") {
            materials(this).at(2).o("pbrMetallicRoughness").o("baseColorTexture")["extensions"] = obj("KHR_texture_transform" to obj())
        }
        assertRejects("magFilter の 1 は使えません") { glb.json.a("samplers").at(0)["magFilter"] = 1 }
        assertRejects("wrapT の 0 は使えません") { glb.json.a("samplers").at(0)["wrapT"] = 0 }
        assertRejects("source がありません") { glb.json.a("textures").at(1).remove("source") }
        assertRejects("の番号 5 が範囲外です（テクスチャ は 2 個）") { materials(this).at(2).o("pbrMetallicRoughness").o("baseColorTexture")["index"] = 5 }
    }

    @Test
    fun rejectsTooMuch() {
        val k = TestKeshin().build()
        assertRejectsFile("ポリゴンが多すぎます", k, KeshinLimits.DEFAULT.copy(maxTriangles = 2))
        assertRejectsFile("頂点が多すぎます", k, KeshinLimits.DEFAULT.copy(maxVertices = 5))
        assertRejectsFile("ノードが多すぎます", k, KeshinLimits.DEFAULT.copy(maxNodes = 10))
        assertRejectsFile("骨が多すぎます", k, KeshinLimits.DEFAULT.copy(maxBones = 10))
        assertRejectsFile("マテリアルが多すぎます", k, KeshinLimits.DEFAULT.copy(maxMaterials = 2))
        assertRejectsFile("プリミティブ（マテリアル枠）が多すぎます", k, KeshinLimits.DEFAULT.copy(maxMeshes = 1))
        assertRejectsFile("シェイプキーが多すぎます", k, KeshinLimits.DEFAULT.copy(maxMorphs = 0))
        // 体の Smile が 4 つ、帽子の Tilt が 2 つ、Flat が 0 で 6 つ
        KeshinReader.read(k, KeshinLimits.DEFAULT.copy(maxMorphVertices = 6))
        assertRejectsFile("シェイプキーの差分を持つ頂点が多すぎます", k, KeshinLimits.DEFAULT.copy(maxMorphVertices = 5))
        assertRejectsFile("画像が多すぎます", k, KeshinLimits.DEFAULT.copy(maxTextures = 1))
    }

    /** シェイプキーの差分は、全部の頂点の形で書いても、ちょうど 0 でない頂点だけを持つ */
    @Test
    fun keepsOnlyMovedVerticesOfDenseShapeKeys() {
        val a = KeshinReader.read(TestKeshin().apply {
            primitive(this).a("targets").at(0)["POSITION"] = glb.floats("VEC3", 0f, 0.01f, 0f, 0f, 0f, 0f, -0f, 0f, 0f, 0f, 0f, 0.3f)
            primitive(this).a("targets").at(0).remove("TANGENT")
        }.build())
        val smile = a.meshes[0].primitives[0].morphs[0]
        // 2 番の頂点の -0 は 0 と同じに扱う
        assertContentEquals(intArrayOf(0, 3), smile.vertices)
        assertContentEquals(floatArrayOf(0f, 0.01f, 0f, 0f, 0f, 0.3f), smile.positions)
    }

    /** sparse の番号は unsigned byte・unsigned short・unsigned int のどれでもよい */
    @Test
    fun readsEverySparseIndexType() {
        for (type in listOf(5121, 5123, 5125)) {
            val a = KeshinReader.read(TestKeshin().apply {
                hatTilt(this)["POSITION"] = glb.sparseVec3(3, type, intArrayOf(0, 2), 0.5f, 0f, 0f, 0f, 0f, -0.5f)
            }.build())
            val tilt = a.meshes[1].primitives[0].morphs[0]
            assertContentEquals(intArrayOf(0, 1, 2), tilt.vertices, "番号の型 $type")
            assertContentEquals(floatArrayOf(0.5f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, -0.5f), tilt.positions, "番号の型 $type")
        }
    }

    @Test
    fun rejectsBrokenSparse() {
        assertRejects("sparse と bufferView を両方は書けません") { glb.accessors.at(hatTiltPositions)["bufferView"] = 0 }
        assertRejects("小さい順に並んでいません（2 の次が 1）") { hatTilt(this)["NORMAL"] = glb.sparseVec3(3, 5121, intArrayOf(2, 1), 0f, 1f, 0f, 0f, 1f, 0f) }
        assertRejects("小さい順に並んでいません（1 の次が 1）") { hatTilt(this)["NORMAL"] = glb.sparseVec3(3, 5121, intArrayOf(1, 1), 0f, 1f, 0f, 0f, 1f, 0f) }
        assertRejects("頂点の番号 3 が頂点数 3 を超えています") { hatTilt(this)["POSITION"] = glb.sparseVec3(3, 5123, intArrayOf(3), 0f, 1f, 0f) }
        assertRejects("の 5126 は使えません（unsigned byte か unsigned short か unsigned int にする）") { glb.accessors.at(hatTiltPositions).o("sparse").o("indices")["componentType"] = 5126 }
        assertRejects("sparse.count が範囲外です") { glb.accessors.at(hatTiltPositions).o("sparse")["count"] = 0 }
        assertRejects("sparse.count が範囲外です") { glb.accessors.at(hatTiltPositions).o("sparse")["count"] = 4 }
        assertRejects("sparse.indices が bufferView の外を指しています") { glb.accessors.at(hatTiltNormals).o("sparse")["count"] = 3 }
        assertRejects("sparse.values が bufferView の外を指しています") { glb.accessors.at(hatTiltPositions).o("sparse").o("values")["byteOffset"] = 4 }
        assertRejects("sparse.indices.byteOffset が部品の大きさ（2 バイト）の倍数ではありません") { glb.accessors.at(hatTiltNormals).o("sparse").o("indices")["byteOffset"] = 1 }
        assertRejects("は、bufferView が無いので書けません") { glb.accessors.at(hatFlat)["byteOffset"] = 0 }
        assertRejects("に NaN か無限大があります") { hatTilt(this)["POSITION"] = glb.sparseVec3(3, 5121, intArrayOf(1), 0f, Float.NaN, 0f) }
        assertRejects("VEC3 の float にする") { hatTilt(this)["POSITION"] = glb.floats("VEC2", 0f, 0f, 0f, 0f, 0f, 0f) }
        // 全部の要素を持たない形は、シェイプキーの差分のほかには使えない
        assertRejects("attributes.POSITION は sparse を使えません（sparse はシェイプキーの差分だけ）") {
            glb.json.a("meshes").at(1).a("primitives").at(0).o("attributes")["POSITION"] = glb.sparseVec3(3, 5121, intArrayOf(1), 0f, 1f, 0f)
        }
        assertRejects("attributes.NORMAL のアクセサーに bufferView がありません") { glb.json.a("meshes").at(1).a("primitives").at(0).o("attributes")["NORMAL"] = hatFlat }
    }

    private fun hatTilt(k: TestKeshin) = k.glb.json.a("meshes").at(1).a("primitives").at(0).a("targets").at(0)

    @Test
    fun readsTangents() {
        val tangents = floatArrayOf(1f, 0f, 0f, 1f, 0f, 1f, 0f, -1f, 0f, 0f, 1f, 1f, 1f, 0f, 0f, -1f)
        val delta = FloatArray(12) { it * 0.1f }
        val a = KeshinReader.read(TestKeshin().apply {
            primitive(this).o("attributes")["TANGENT"] = glb.floats("VEC4", *tangents)
            primitive(this).a("targets").at(0)["TANGENT"] = glb.floats("VEC3", *delta)
        }.build())
        val p = a.meshes[0].primitives[0]
        kotlin.test.assertContentEquals(tangents, p.tangents)
        kotlin.test.assertContentEquals(delta, p.morphs[0].tangents)
        kotlin.test.assertNull(KeshinReader.read(TestKeshin().build()).meshes[1].primitives[0].tangents)
    }

    /** 発光の画像（emissiveTexture）と影の画像（トゥーンの拡張の shadeMultiplyTexture）を、テクスチャのサンプラーと一緒に読む */
    @Test
    fun readsShadeAndEmissiveTextures() {
        val materials = { k: TestKeshin -> k.glb.json.a("materials") }
        val a = KeshinReader.read(TestKeshin().apply {
            materials(this).at(0)["emissiveTexture"] = obj("index" to 1)
            materials(this).at(0).o("extensions").o(GlbReader.EXT_TOON)["shadeMultiplyTexture"] = obj("index" to 0)
        }.build())
        val m = a.materials[0]
        kotlin.test.assertEquals(1, m.emissiveImage)
        kotlin.test.assertEquals(net.reiga7953.keshin.model.Sampler.DEFAULT, m.emissiveSampler)
        kotlin.test.assertEquals(0, m.shadeImage)
        kotlin.test.assertEquals(net.reiga7953.keshin.model.MagFilter.NEAREST, m.shadeSampler.magFilter)
        // 基本・影・発光の順（同じ画像なら何度でも出る）
        kotlin.test.assertEquals(listOf(0, 0, 1), m.usedImages)
        val plain = KeshinReader.read(TestKeshin().build()).materials[0]
        kotlin.test.assertEquals(-1, plain.emissiveImage)
        kotlin.test.assertEquals(-1, plain.shadeImage)
        assertRejects("texCoord が範囲外です") { materials(this).at(0)["emissiveTexture"] = obj("index" to 1, "texCoord" to 1) }
        assertRejects("の番号 3 が範囲外です（テクスチャ は 2 個）") {
            materials(this).at(0).o("extensions").o(GlbReader.EXT_TOON)["shadeMultiplyTexture"] = obj("index" to 3)
        }
    }
}
