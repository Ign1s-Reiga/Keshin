package net.reiga7953.keshin.format

import net.reiga7953.keshin.model.BlendFactor
import net.reiga7953.keshin.model.ConvertedShaders
import net.reiga7953.keshin.model.CullMode
import net.reiga7953.keshin.model.DefaultTexture
import net.reiga7953.keshin.model.TextureFilter
import net.reiga7953.keshin.model.TextureWrap
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** shaders.json と shaders/<番号>.glsl */
class ShadersReaderTest {
    private fun TestKeshin.program(i: Int) = shaders.a("programs").at(i)

    private fun TestKeshin.material(i: Int) = shaders.a("materials").at(i)

    @Test
    fun readsShaders() = checkShaders(KeshinReader.read(TestKeshin().build()).shaders)

    /** [TestKeshin] の shaders.json を読んだ値。C# が書いた見本にも使う */
    fun checkShaders(s: ConvertedShaders) {
        assertEquals(listOf("lilToon: MIT License, Copyright (c) 2020-present lilxyzw"), s.notices)
        val p = s.programs.single()
        assertEquals("Hidden/lilToonMultiOutline", p.shader)
        assertEquals(listOf("_NORMALMAP"), p.keywords)
        assertEquals(mapOf("_MainTex" to DefaultTexture.WHITE, "_BumpMap" to DefaultTexture.BUMP), p.defaults)
        assertEquals(listOf("FORWARD", "FORWARD_OUTLINE"), p.passes.map { it.name })
        assertEquals(TestKeshin.SHADER_FORWARD, p.passes[0].source)
        assertEquals(TestKeshin.SHADER_OUTLINE, p.passes[1].source)
        assertEquals(3, s.materials.size)
        val m = s[0]!!
        assertNull(s[1])
        assertNull(s[2])
        assertEquals(0, m.program)
        assertEquals(2450, m.queue)
        assertContentEquals(floatArrayOf(2f, 1f, 0.5f, 0f), m.uv)
        assertEquals(CullMode.BACK, m.passes[0].cull)
        assertNull(m.passes[0].blend)
        assertTrue(m.passes[0].zWrite)
        assertEquals(CullMode.FRONT, m.passes[1].cull)
        assertEquals(BlendFactor.SRC_ALPHA, m.passes[1].blend!!.src)
        assertEquals(BlendFactor.ONE_MINUS_SRC_ALPHA, m.passes[1].blend!!.dst)
        assertEquals(BlendFactor.ONE, m.passes[1].blend!!.srcAlpha)
        assertEquals(BlendFactor.ONE_MINUS_SRC_ALPHA, m.passes[1].blend!!.dstAlpha)
        assertFalse(m.passes[1].zWrite)
        assertEquals(listOf("_Color", "_Cutoff", "_MainTex_ST"), m.values.keys.toList())
        assertContentEquals(floatArrayOf(1f, 0.5f, 0.25f, 1f), m.values["_Color"])
        assertContentEquals(floatArrayOf(0.5f), m.values["_Cutoff"])
        assertContentEquals(floatArrayOf(1f, 1f, 0f, 0f), m.values["_MainTex_ST"])
        val t = m.textures["_MainTex"]!!
        assertEquals(1, t.image)
        assertTrue(t.srgb)
        assertEquals(TextureWrap.REPEAT, t.wrapU)
        assertEquals(TextureWrap.CLAMP, t.wrapV)
        assertEquals(TextureFilter.BILINEAR, t.filter)
        assertFalse(t.mipmaps)
        assertEquals(setOf("_MainTex"), m.textures.keys)
    }

    @Test
    fun defaultsOfOptionalFields() {
        val a = KeshinReader.read(TestKeshin().apply { material(0).remove("uv"); material(0).o("textures").o("_MainTex").remove("mipmaps") }.build())
        assertNull(a.shaders[0]!!.uv)
        assertTrue(a.shaders[0]!!.textures["_MainTex"]!!.mipmaps)
    }

    @Test
    fun readsLicenseLengthNotices() {
        val text = "MIT License\n\n" + "あ".repeat(4096 - 13)
        assertEquals(listOf(text), KeshinReader.read(TestKeshin().apply { shaders!!["notices"] = arr(text) }.build()).shaders.notices)
        assertRejects("shaders.json.notices[0] が長すぎます") { shaders!!["notices"] = arr(text + "x") }
    }

    @Test
    fun countsShaderOnlyTextureMemorySeparately() {
        // 画像 1（8×6。192 バイト）を変換シェーダーだけが使うようにする。Mod 独自が使うのは画像 0（4×2。32 バイト）
        val file = TestKeshin().apply { glb.json.a("materials").at(2).o("pbrMetallicRoughness").o("baseColorTexture")["index"] = 0 }.build()
        val a = KeshinReader.read(file, KeshinLimits.DEFAULT.copy(maxTextureMemoryBytes = 200))
        assertEquals(setOf(1), a.shaders.onlyImages(a.materials.map { it.image }.toSet()))
        assertRejectsFile("変換シェーダーだけが使うテクスチャを展開したときのメモリが上限を超えています", file, KeshinLimits.DEFAULT.copy(maxTextureMemoryBytes = 100))
        // Mod 独自が使う画像は今までどおり数える
        assertRejectsFile("テクスチャを展開したときのメモリが上限を超えています（0 MB", TestKeshin().build(), KeshinLimits.DEFAULT.copy(maxTextureMemoryBytes = 100))
    }

    @Test
    fun noFileMeansNoShaders() {
        val a = KeshinReader.read(TestKeshin().apply { shaders = null; shaderSources.clear() }.build())
        assertSame(ConvertedShaders.EMPTY, a.shaders)
        assertTrue(a.shaders.isEmpty)
    }

    @Test
    fun rejectsBrokenShaders() {
        assertRejects("shaders.json.version の 2 は読めない版です") { shaders!!["version"] = 2 }
        assertRejects("shaders.json.extra は知らない欄です") { shaders!!["extra"] = 1 }
        assertRejects("shaders.json.programs[0].passes が空です") { program(0)["passes"] = arr() }
        assertRejects("shaders.json.programs[0].passes[0].source が範囲外です") { program(0).a("passes").at(0)["source"] = 2 }
        assertRejects("shaders.json.programs[0].passes[0].name の \"FOR WARD\" は名前として使えません") { program(0).a("passes").at(0)["name"] = "FOR WARD" }
        assertRejects("shaders.json.programs[0].defaults._BumpMap の \"blue\" は知らない既定のテクスチャです") { program(0).o("defaults")["_BumpMap"] = "blue" }
        assertRejects("shaders.json.materials[0].material が範囲外です") { material(0)["material"] = 3 }
        assertRejects("shaders.json.materials[0].program が範囲外です") { material(0)["program"] = 1 }
        assertRejects("shaders.json.materials[0].queue が範囲外です") { material(0)["queue"] = 5001 }
        assertRejects("shaders.json.materials[0].queue がありません") { material(0).remove("queue") }
        assertRejects("shaders.json.materials[0].uv の数（2）が 4 ではありません") { material(0)["uv"] = arr(1, 1) }
        assertRejects("shaders.json.materials[0].uv の拡大が 0 です") { material(0)["uv"] = arr(1, 0, 0, 0) }
        assertRejects("shaders.json.materials[0].passes の数（1）がプログラムのパスの数（2）と違います") { material(0)["passes"] = arr(obj("cull" to "back")) }
        assertRejects("shaders.json.materials[0].passes[0].cull の \"both\" は知らない裏面の消し方です") { material(0).a("passes").at(0)["cull"] = "both" }
        assertRejects("shaders.json.materials[0].passes[1].blend[0] の \"add\" は知らない混ぜ方です") { material(0).a("passes").at(1)["blend"] = arr("add", "one", "one", "zero") }
        assertRejects("shaders.json.materials[0].passes[1].blend の数（2）が 4 ではありません") { material(0).a("passes").at(1)["blend"] = arr("one", "one") }
        assertRejects("shaders.json.materials[0].values._Color の数（5）が 2〜4 ではありません") { material(0).o("values")["_Color"] = arr(1, 1, 1, 1, 1) }
        assertRejects("shaders.json.materials[0].values._Cutoff は数か数の配列ではありません") { material(0).o("values")["_Cutoff"] = "0.5" }
        assertRejects("shaders.json.materials[0].textures._EmissionMap はプログラムの 2D テクスチャの欄（defaults）にありません") {
            material(0).o("textures")["_EmissionMap"] = obj("image" to 0, "wrap" to arr("repeat", "repeat"), "filter" to "point")
        }
        assertRejects("shaders.json.materials[0].textures._MainTex.image が範囲外です") { material(0).o("textures").o("_MainTex")["image"] = 2 }
        assertRejects("shaders.json.materials[0].textures._MainTex.wrap[1] の \"wrap\" は知らない繰り返し方です") { material(0).o("textures").o("_MainTex")["wrap"] = arr("repeat", "wrap") }
        assertRejects("shaders.json.materials[1].material のマテリアル 0 がほかの欄と重なっています") { shaders.a("materials").add(material(0)) }
        assertRejects("shaders/1.glsl を使うパスがありません") { program(0)["passes"] = arr(obj("name" to "FORWARD", "source" to 0)); material(0)["passes"] = arr(obj("cull" to "back")) }
        assertRejects("shaders/0.glsl の 14 バイト目に使えない文字") { shaderSources[0] = "#ifdef VERTEX\u0001" }
        assertRejects("shaders/ の GLSL があるのに shaders.json がありません") { shaders = null }
    }

    @Test
    fun rejectsBrokenShaderFiles() {
        assertRejectsEntries("shaders/2.glsl の番号が飛んでいます") { e -> e.add(e.indexOfFirst { it.first == "shaders/1.glsl" } + 1, "shaders/2.glsl" to "x".toByteArray()); e.remove("shaders/1.glsl") }
        assertRejectsEntries("shaders.json の並びが決まりと違います") { e ->
            val json = e.first { it.first == "shaders.json" }
            e.remove("shaders.json")
            e.add(e.indexOfFirst { it.first == "shaders/1.glsl" } + 1, json)
        }
        assertRejects("shaders/0.glsl が大きすぎます", KeshinLimits(maxShaderSourceBytes = 16)) {}
        assertRejects("shaders/ の GLSL が多すぎます", KeshinLimits(maxShaderSources = 1)) {}
    }
}
