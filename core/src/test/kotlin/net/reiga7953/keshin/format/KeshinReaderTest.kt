package net.reiga7953.keshin.format

import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.AlphaMode
import net.reiga7953.keshin.model.Avatar
import net.reiga7953.keshin.model.Gimmick
import net.reiga7953.keshin.model.ImageFormat
import net.reiga7953.keshin.model.MagFilter
import net.reiga7953.keshin.model.MinFilter
import net.reiga7953.keshin.model.Sampler
import net.reiga7953.keshin.model.Shading
import net.reiga7953.keshin.model.Springs
import net.reiga7953.keshin.model.Wrap
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** 全体の読み込み、tar の中の並び、manifest.json、画像の検査 */
class KeshinReaderTest {

    private fun assertClose(expected: FloatArray, actual: FloatArray?, eps: Float = 1e-6f) {
        assertNotNull(actual)
        assertEquals(expected.size, actual.size)
        for (i in expected.indices) assertTrue(kotlin.math.abs(expected[i] - actual[i]) <= eps, "[$i] ${expected[i]} != ${actual[i]}")
    }

    @Test
    fun readsTheModel() = checkModel(KeshinReader.read(TestKeshin().build()))

    /**
     * [TestKeshin] の中身を読んだ値。C# が書いた同じ中身の見本（[SampleFilesTest]）にも使う。
     * [weights] は頂点ごとに 4 つの骨の重みで、読み込みは合計を 1 に直し、全部 0 なら 1 本目を 1 にする。
     */
    fun checkModel(
        a: Avatar,
        weights: FloatArray = floatArrayOf(1f, 0f, 0f, 0f, 128 / 255f, 127 / 255f, 0f, 0f, 1f, 0f, 0f, 0f, 0.5f, 0.5f, 0f, 0f),
    ) {
        assertEquals("テスト", a.meta.name)
        assertEquals("me", a.meta.author)
        assertEquals("unity", a.meta.source)
        assertTrue(a.meta.licenseConfirmed)
        assertEquals(1.5f, a.meta.baseHeight)

        assertEquals(18, a.nodes.size)
        assertEquals("Hat", a.nodes[0].name)
        assertEquals(4, a.nodes[0].parent)
        assertEquals(-1, a.nodes[1].parent)
        assertContentEquals(intArrayOf(4, 5, 8), a.nodes[3].children)
        assertEquals(Vec3(0f, 0.9f, 0f), a.nodes[2].rest.t)
        assertTrue(Quat.approxEquals(Quat(0f, 0.70710677f, 0f, 0.70710677f), a.nodes[0].rest.r))
        assertEquals(Vec3(2f, 2f, 2f), a.nodes[1].rest.s)
        assertEquals(1, a.nodes[0].mesh)
        assertEquals(0, a.nodes[17].mesh)
        assertEquals(-1, a.nodes[4].mesh)

        // 親は子より先。Hat（0 番）は Head（4 番）の後ろ
        assertEquals(1, a.nodeOrder[0])
        assertContentEquals((0..17).toList(), a.nodeOrder.sorted())
        val position = IntArray(18).also { p -> a.nodeOrder.forEachIndexed { k, n -> p[n] = k } }
        for ((i, n) in a.nodes.withIndex()) if (n.parent >= 0) assertTrue(position[n.parent] < position[i], "ノード $i")

        val skin = a.skins.single()
        assertContentEquals((2..16).toList().toIntArray(), skin.joints)
        assertEquals(-3f, skin.inverseBind[3][1, 3])
        assertEquals(1f, skin.inverseBind[3][0, 0])

        val body = a.meshes[0]
        assertEquals(17, body.node)
        assertEquals(0, body.skin)
        assertEquals(0, body.firstPrimitive)
        assertEquals(0, body.firstMorph)
        assertEquals(listOf("Smile"), body.morphNames)
        assertClose(floatArrayOf(0.25f), body.morphWeights)
        val p = body.primitives.single()
        assertEquals(0, p.material)
        assertEquals(4, p.vertexCount)
        assertContentEquals(intArrayOf(0, 1, 2, 0, 2, 3), p.indices)
        assertContentEquals(intArrayOf(0, 1, 0, 0, 1, 2, 0, 0, 0, 0, 0, 0, 3, 14, 0, 0), p.joints)
        assertClose(weights, p.weights)
        assertClose(floatArrayOf(-0.1f, 1f, 0f, 0.1f, 1f, 0f, 0.1f, 1.2f, 0f, -0.1f, 1.2f, 0f), p.positions)
        assertClose(floatArrayOf(0f, 1f, 1f, 1f, 1f, 0f, 0f, 0f), p.uv0)
        assertNull(p.uv1)
        assertNull(p.colors)
        assertContentEquals(intArrayOf(0, 1, 2, 3), p.morphs.single().vertices)
        assertEquals(0.01f, p.morphs.single().positions[1])
        assertNull(p.morphs.single().normals)
        assertContentEquals(TestKeshin.BODY_TANGENTS, p.tangents)
        assertContentEquals(TestKeshin.SMILE_TANGENTS, p.morphs.single().tangents)

        val hat = a.meshes[1]
        assertEquals(0, hat.node)
        assertEquals(-1, hat.skin)
        assertEquals(1, hat.firstPrimitive)
        assertEquals(1, hat.firstMorph)
        val hp = hat.primitives.single()
        assertNull(hp.joints)
        assertNull(hp.weights)
        assertContentEquals(intArrayOf(0, 1, 2), hp.indices)
        assertClose(floatArrayOf(0.5f, 0.5f, 0.5f, 0.5f, 0.5f, 0.5f), hp.uv1)
        assertClose(floatArrayOf(1f, 0f, 0f, 1f, 0f, 1f, 0f, 1f, 0f, 0f, 1f, 0.2f), hp.colors)
        // Tilt は位置か法線が動く 1 番と 2 番の頂点だけを持つ（2 番の位置の差分は 0）。Flat は動く頂点が無い
        assertEquals(listOf("Tilt", "Flat"), hat.morphNames)
        assertClose(floatArrayOf(0f, 0f), hat.morphWeights)
        val tilt = hp.morphs[0]
        assertContentEquals(intArrayOf(1, 2), tilt.vertices)
        assertContentEquals(floatArrayOf(0f, 0.02f, 0f, 0f, 0f, 0f), tilt.positions)
        assertContentEquals(floatArrayOf(0f, -0.1f, 0.1f, 0f, 0f, 0.5f), tilt.normals)
        assertNull(tilt.tangents)
        assertEquals(0, hp.morphs[1].vertices.size)
        assertEquals(0, hp.morphs[1].positions.size)
        assertEquals(2, a.primitiveCount)
        assertEquals(3, a.morphCount)
        assertEquals(3, a.triangleCount)
        assertEquals(7, a.vertexCount)
    }

    @Test
    fun readsMaterialsImagesAndHumanoid() = checkMaterialsImagesAndHumanoid(KeshinReader.read(TestKeshin().build()))

    /** [TestKeshin] のマテリアル・画像・Humanoid を読んだ値。C# が書いた見本にも使う */
    fun checkMaterialsImagesAndHumanoid(a: Avatar) {
        val (body, hat, blue) = a.materials
        assertEquals("Body", body.name)
        assertEquals(Shading.TOON, body.shading)
        assertClose(floatArrayOf(0.5f, 0.4f, 0.6f), body.shadeColor)
        val shadow = body.shadow!!
        assertEquals(0.3f, shadow.border)
        assertEquals(0.2f, shadow.blur)
        assertEquals(0.9f, shadow.strength)
        assertClose(floatArrayOf(0.1f, 0.2f, 0.3f, 0.8f), shadow.secondColor)
        assertEquals(0.05f, shadow.secondBorder)
        assertEquals(0.4f, shadow.secondBlur)
        assertClose(floatArrayOf(0.7f, 0.8f, 0.9f), shadow.borderColor)
        assertEquals(0.08f, shadow.borderRange)
        assertClose(floatArrayOf(1f, 1f, 1f, 1f), body.baseColor)
        assertEquals(0, body.image)
        assertEquals(MagFilter.NEAREST, body.sampler.magFilter)
        assertEquals(MinFilter.NEAREST_MIPMAP_NEAREST, body.sampler.minFilter)
        assertEquals(Wrap.CLAMP_TO_EDGE, body.sampler.wrapS)
        assertEquals(Wrap.REPEAT, body.sampler.wrapT)
        assertEquals(AlphaMode.CUTOUT, body.alphaMode)
        assertEquals(0.3f, body.alphaCutoff)
        assertTrue(body.doubleSided)

        assertEquals(Shading.UNLIT, hat.shading)
        assertNull(hat.shadeColor)
        assertClose(floatArrayOf(1f, 0f, 0f, 1f), hat.baseColor)
        assertEquals(-1, hat.image)
        assertSame(Sampler.DEFAULT, hat.sampler)
        assertEquals(AlphaMode.OPAQUE, hat.alphaMode)
        assertEquals(false, hat.doubleSided)

        assertEquals("Hat-Blue", blue.name)
        assertEquals(1, blue.image)
        assertSame(Sampler.DEFAULT, blue.sampler)
        assertClose(floatArrayOf(0.1f, 0.2f, 0.3f), blue.emissive)
        assertEquals(AlphaMode.BLEND, blue.alphaMode)

        val (png, jpg) = a.images
        assertEquals(ImageFormat.PNG, png.format)
        assertEquals(4 to 2, png.width to png.height)
        assertNull(png.alpha)
        assertEquals(ImageFormat.JPEG, jpg.format)
        assertEquals(8 to 6, jpg.width to jpg.height)
        assertNotNull(jpg.alpha)
        assertEquals(2 to 2, a.icons.single().let { it.width to it.height })

        assertEquals(2, a.humanoid[HumanBone.HIPS])
        assertEquals(4, a.humanoid[HumanBone.HEAD])
        assertEquals(16, a.humanoid[HumanBone.RIGHT_FOOT])
        assertEquals(-1, a.humanoid[HumanBone.CHEST])
    }

    @Test
    fun optionalFilesMayBeLeftOut() {
        val a = KeshinReader.read(TestKeshin().apply { gimmick = null; springs = null }.build())
        assertSame(Gimmick.EMPTY, a.gimmick)
        assertSame(Springs.EMPTY, a.springs)
        // 空の JSON も空のギミックとして読む
        val b = KeshinReader.read(TestKeshin().apply { gimmick = obj(); springs = obj() }.build())
        assertEquals(0, b.gimmick.clips.size)
        assertEquals(0, b.springs.springs.size)
    }

    // ------------------------------------------------------------------ tar の中の並び

    @Test
    fun rejectsBadEntryLists() {
        assertRejectsEntries("先頭のファイルが manifest.json ではありません") { it.add(0, it.removeAt(1)) }
        assertRejectsEntries("並びが決まりと違います") { it.add(1, it.removeAt(2)) }
        assertRejectsEntries("並びが決まりと違います") { it.add(it.removeAt(3)) }
        assertRejectsEntries("入れられないファイル") { it += "readme.txt" to ByteArray(1) }
        assertRejectsEntries("入れられないファイル") { it += "textures/01.png" to TestKeshin.png(1, 1) }
        assertRejectsEntries("入れられないファイル") { it += "textures/2.gif" to ByteArray(1) }
        assertRejectsEntries("入れられないファイル") { it += "previews/0.png" to TestKeshin.png(1, 1) }
        assertRejectsEntries("使えない文字") { it += "Readme.txt" to ByteArray(1) }
        assertRejectsEntries("model.glb がありません") { it.remove("model.glb") }
        // 同じ番号の PNG と JPEG
        assertRejectsEntries("並びが決まりと違います") { it.add(it.indexOfFirst { e -> e.first == "textures/1.jpg" }, "textures/0.jpg" to TestKeshin.jpeg(1, 1)) }
        assertRejectsEntries("を指す glTF の画像がありません") { it.add(it.size - 1, "textures/5.png" to TestKeshin.png(1, 1)) }
        assertRejectsEntries("textures/0.png がありません") { it.remove("textures/0.png") }
        assertRejectsEntries("textures/1.alpha.png がありません") { it.remove("textures/1.alpha.png") }
        assertRejectsEntries("番号が飛んでいます") { it[it.size - 1] = "icons/1.png" to TestKeshin.png(1, 1) }
    }

    @Test
    fun rejectsOversizedFiles() {
        assertRejectsFile("ファイルが大きすぎます", TestKeshin().build(), KeshinLimits.DEFAULT.copy(maxFileBytes = 100))
        assertRejectsFile("manifest.json が大きすぎます", TestKeshin().build(), KeshinLimits.DEFAULT.copy(maxManifestBytes = 16))
        assertRejectsFile("model.glb が大きすぎます", TestKeshin().build(), KeshinLimits.DEFAULT.copy(maxModelBytes = 64))
        assertRejectsFile("gimmick.json が大きすぎます", TestKeshin().build(), KeshinLimits.DEFAULT.copy(maxGimmickBytes = 64))
        assertRejectsFile("springs.json が大きすぎます", TestKeshin().build(), KeshinLimits.DEFAULT.copy(maxSpringsBytes = 64))
        assertRejectsFile("textures/0.png が大きすぎます", TestKeshin().build(), KeshinLimits.DEFAULT.copy(maxImageFileBytes = 16))
        assertRejectsFile("上限", TestKeshin().build(), KeshinLimits.DEFAULT.copy(maxExtractedBytes = 4096))
    }

    // ------------------------------------------------------------------ manifest.json

    @Test
    fun rejectsBadManifests() {
        assertRejects("\"keshin\" ではありません") { manifest["format"] = "vrm" }
        assertRejects("版 2 は読めません") { manifest["version"] = 2 }
        assertRejects("manifest.json.version がありません") { manifest.remove("version") }
        assertRejects("manifest.json.baseHeight が範囲外です") { manifest["baseHeight"] = 0.01f }
        assertRejects("manifest.json.name が長すぎます") { manifest["name"] = "あ".repeat(86) }
        assertRejects("必須の骨") { manifest.o("humanoid").remove("head") }
        assertRejects("にも使われています") { manifest.o("humanoid")["chest"] = "3-Spine" }
        assertRejects("の名前が、ノード 2 番の名前 \"Hips\" と合いません") { manifest.o("humanoid")["hips"] = "2-Hip" }
        assertRejects("の形ではありません") { manifest.o("humanoid")["hips"] = "02-Hips" }
        assertRejects("の形ではありません") { manifest.o("humanoid")["hips"] = "Hips" }
        assertRejects("番号が範囲外です") { manifest.o("humanoid")["hips"] = "99-Hips" }
        // 読めない版なら、model.glb などが壊れていても版の問題として止まる
        assertRejectsEntries("版 2 は読めません") { e ->
            e.replace("manifest.json", TestJson.bytes(TestKeshin().manifest.also { it["version"] = 2 }))
            e.replace("model.glb", ByteArray(4))
        }
    }

    // ------------------------------------------------------------------ 画像

    @Test
    fun rejectsBadImages() {
        assertRejectsEntries("PNG として読めません") { it.replace("textures/0.png", "not a png".toByteArray()) }
        assertRejectsEntries("JPEG として読めません") { it.replace("textures/1.jpg", TestKeshin.png(8, 6)) }
        assertRejectsEntries("が本体の 8×6 と違います") { it.replace("textures/1.alpha.png", TestKeshin.grayPng(4, 4)) }
        assertRejectsEntries("グレースケールの PNG ではありません") { it.replace("textures/1.alpha.png", TestKeshin.png(8, 6)) }
        assertRejectsEntries("icons/0.png の大きさ 300×1 が上限を超えています") { it.replace("icons/0.png", TestKeshin.png(300, 1)) }
        assertRejects("textures/1.alpha.png を指す glTF の画像がありません") { glb.json.a("images").at(1).remove("extensions") }
        assertRejectsFile("1 辺 4 px まで", TestKeshin().build(), KeshinLimits.DEFAULT.copy(maxTextureSize = 4))
        assertRejectsFile("メモリが上限を超えています", TestKeshin().build(), KeshinLimits.DEFAULT.copy(maxTextureMemoryBytes = 100))
        assertRejectsFile("アイコンが多すぎます", TestKeshin().build(), KeshinLimits.DEFAULT.copy(maxIcons = 0))
    }

    // ------------------------------------------------------------------ 壊したファイル

    /** 中のファイルのバイトを乱数で書き換え、入れ物は正しく組み直して読む */
    @Test
    fun brokenContentsNeverThrowAnythingElse() {
        val base = TestKeshin().entries()
        val rnd = Random(20261211)
        var accepted = 0
        repeat(4000) {
            val entries = base.map { it.first to it.second.copyOf() }
            val bytes = entries[rnd.nextInt(4)].second
            repeat(1 + rnd.nextInt(3)) { bytes[rnd.nextInt(bytes.size)] = rnd.nextInt(256).toByte() }
            try {
                KeshinReader.read(TestKeshin.pack(entries))
                accepted++
            } catch (_: KeshinFormatException) {
                // 期待どおり
            }
        }
        // 名前や数の一部だけが変わったものは読めてよい。すべて拒むなら書き換えが効いていない
        assertTrue(accepted < 4000)
    }

    /** ファイル全体（圧縮後）のバイトを乱数で書き換える */
    @Test
    fun brokenFilesNeverThrowAnythingElse() {
        val base = TestKeshin().build()
        val rnd = Random(7)
        repeat(1000) {
            val bytes = base.copyOf()
            repeat(1 + rnd.nextInt(3)) { bytes[rnd.nextInt(bytes.size)] = rnd.nextInt(256).toByte() }
            try {
                KeshinReader.read(bytes)
            } catch (_: KeshinFormatException) {
                // 期待どおり
            }
        }
    }
}
