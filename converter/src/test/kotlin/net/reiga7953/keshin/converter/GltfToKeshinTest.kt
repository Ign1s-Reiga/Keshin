package net.reiga7953.keshin.converter

import net.reiga7953.keshin.converter.gltf.GltfDocument
import net.reiga7953.keshin.format.AlphaMode
import net.reiga7953.keshin.format.KeshinCodec
import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.math.Mat4
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Transform
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.skin.Skinner
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GltfToKeshinTest {

    /**
     * Mixamo 風の名前の最小限の人型。足元は y=-0.5 にずらしてあり、接地で y=0 になるはず。
     * 頂点は 3 つ（左手・頭・腰）で、それぞれのボーンに付く。
     */
    private fun humanoidGlb(withTexture: Boolean = false): ByteArray {
        val g = GlbBuilder()
        val names = listOf(
            "mixamorig:Hips", "mixamorig:Spine", "mixamorig:Spine1", "mixamorig:Neck", "mixamorig:Head",
            "mixamorig:LeftArm", "mixamorig:LeftForeArm", "mixamorig:LeftHand",
            "mixamorig:RightArm", "mixamorig:RightForeArm", "mixamorig:RightHand",
            "mixamorig:LeftUpLeg", "mixamorig:LeftLeg", "mixamorig:LeftFoot",
            "mixamorig:RightUpLeg", "mixamorig:RightLeg", "mixamorig:RightFoot",
        )
        val parent = intArrayOf(-1, 0, 1, 2, 3, 2, 5, 6, 2, 8, 9, 0, 11, 12, 0, 14, 15)
        val t = listOf(
            Vec3(0f, 0.4f, 0f), Vec3(0f, 0.1f, 0f), Vec3(0f, 0.15f, 0f), Vec3(0f, 0.2f, 0f), Vec3(0f, 0.08f, 0f),
            Vec3(0.18f, 0.15f, 0f), Vec3(0.25f, 0f, 0f), Vec3(0.22f, 0f, 0f),
            Vec3(-0.18f, 0.15f, 0f), Vec3(-0.25f, 0f, 0f), Vec3(-0.22f, 0f, 0f),
            Vec3(0.09f, -0.05f, 0f), Vec3(0f, -0.42f, 0f), Vec3(0f, -0.4f, 0f),
            Vec3(-0.09f, -0.05f, 0f), Vec3(0f, -0.42f, 0f), Vec3(0f, -0.4f, 0f),
        )
        // ルート "Armature" (index 17) の下に Hips。Armature は y=-0.5（足元が y=-0.5 付近）
        val armature = 17
        val globals = arrayOfNulls<Mat4>(17)
        val armatureM = Mat4.fromTRS(Vec3(0f, -0.5f, 0f), Quat.IDENTITY, Vec3.ONE)
        for (i in 0 until 17) {
            val local = Transform(t[i]).toMatrix()
            globals[i] = if (parent[i] < 0) armatureM * local else globals[parent[i]]!! * local
        }
        val ibm = FloatArray(17 * 16).also { a -> for (i in 0 until 17) globals[i]!!.inverse().m.copyInto(a, i * 16) }
        // 頂点はバインドポーズのモデル空間（= Armature 込み）
        val handPos = globals[7]!!.translation()
        val headPos = globals[4]!!.translation() + Vec3(0f, 0.1f, 0f)
        val footPos = globals[13]!!.translation() + Vec3(0f, -0.08f, 0f)
        val pos = floatArrayOf(handPos.x, handPos.y, handPos.z, headPos.x, headPos.y, headPos.z, footPos.x, footPos.y, footPos.z)

        val nodes = ArrayList<Map<String, Any?>>()
        for (i in 0 until 17) {
            val children = (0 until 17).filter { parent[it] == i }.toIntArray()
            nodes += mapOf("name" to names[i], "translation" to floatArrayOf(t[i].x, t[i].y, t[i].z), "children" to children)
        }
        nodes += mapOf("name" to "Armature", "translation" to floatArrayOf(0f, -0.5f, 0f), "children" to intArrayOf(0, 18))
        nodes += mapOf("name" to "Body", "mesh" to 0, "skin" to 0)

        val images = ArrayList<Map<String, Any?>>()
        val textures = ArrayList<Map<String, Any?>>()
        val material = HashMap<String, Any?>(mapOf("name" to "Skin", "alphaMode" to "MASK"))
        if (withTexture) {
            val img = BufferedImage(4096, 16, BufferedImage.TYPE_INT_ARGB)
            val png = ByteArrayOutputStream().also { ImageIO.write(img, "png", it) }.toByteArray()
            images += mapOf("name" to "tex", "bufferView" to g.imageView(png), "mimeType" to "image/png")
            textures += mapOf("source" to 0)
            material["pbrMetallicRoughness"] = mapOf("baseColorTexture" to mapOf("index" to 0))
        }
        val mesh = mapOf(
            "name" to "Body",
            "extras" to mapOf("targetNames" to listOf("blink")),
            "primitives" to listOf(
                mapOf(
                    "attributes" to mapOf(
                        "POSITION" to g.floats(pos, "VEC3"),
                        "JOINTS_0" to g.ushorts(intArrayOf(7, 0, 0, 0, 4, 0, 0, 0, 13, 0, 0, 0), "VEC4"),
                        "WEIGHTS_0" to g.floats(floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f), "VEC4"),
                    ),
                    "indices" to g.ushorts(intArrayOf(0, 1, 2), "SCALAR"),
                    "material" to 0,
                    "targets" to listOf(mapOf("POSITION" to g.floats(floatArrayOf(0f, 0f, 0f, 0f, 0f, 0.01f, 0f, 0f, 0f), "VEC3"))),
                ),
            ),
        )
        return g.build(
            mapOf(
                "scene" to 0,
                "scenes" to listOf(mapOf("nodes" to intArrayOf(armature))),
                "nodes" to nodes,
                "meshes" to listOf(mesh),
                "materials" to listOf(material),
                "images" to images,
                "textures" to textures,
                "skins" to listOf(mapOf("joints" to IntArray(17) { it }, "inverseBindMatrices" to g.floats(ibm, "MAT4"))),
            ),
        )
    }

    private fun restPositions(avatar: net.reiga7953.keshin.format.KeshinAvatar): FloatArray {
        val s = Skinner(avatar.bones)
        s.update()
        val m = avatar.meshes.single()
        val out = FloatArray(m.vertexCount * 3)
        s.skin(m, out, FloatArray(out.size))
        return out
    }

    @Test
    fun convertsSkinnedHumanoid() {
        val doc = GltfDocument.readGlb(humanoidGlb())
        val r = GltfToKeshin().convert(doc, AvatarConfig(), "test")
        val a = r.avatar
        assertEquals(18, a.bones.size) // 17 + Armature
        assertEquals(HumanBone.entries.size - 5, a.bones.count { it.human != null }) // SHOULDER×2, UPPER_CHEST, TOES×2 なし
        assertEquals("mixamorig:LeftHand", a.bones[a.boneIndex(HumanBone.LEFT_HAND)].name)
        assertEquals(AlphaMode.CUTOUT, a.materials.single().alphaMode)
        assertEquals("blink", a.morphs.single().name)
        assertTrue(r.warnings.none { "必須" in it }, r.warnings.toString())

        // 接地: いちばん低い頂点が y=0
        val pos = a.meshes.single().positions
        assertEquals(0f, (0 until 3).minOf { pos[it * 3 + 1] }, 1e-5f)
        // レストポーズで変形しても頂点が動かない（IBM が正しく補正されている）
        val rest = restPositions(a)
        for (i in pos.indices) assertEquals(pos[i], rest[i], 1e-4f)
        // 身長は頂点の高さ
        assertTrue(a.meta.baseHeight in 1.2f..1.6f, "height ${a.meta.baseHeight}")

        // 書いて読める
        val bytes = KeshinCodec.write(a)
        assertEquals(a.bones.size, KeshinCodec.read(bytes).bones.size)
    }

    @Test
    fun facingMinusZIsRotated() {
        val doc = GltfDocument.readGlb(humanoidGlb())
        val plus = GltfToKeshin().convert(doc, AvatarConfig(), "t").avatar
        val minus = GltfToKeshin().convert(GltfDocument.readGlb(humanoidGlb()), AvatarConfig(facing = "-z"), "t").avatar
        val handPlus = plus.meshes.single().positions[0]
        val handMinus = minus.meshes.single().positions[0]
        assertEquals(-handPlus, handMinus, 1e-5f) // 左手の x が反転
        val rest = restPositions(minus)
        val p = minus.meshes.single().positions
        for (i in p.indices) assertEquals(p[i], rest[i], 1e-4f)
    }

    @Test
    fun downscalesLargeTextures() {
        val r = GltfToKeshin().convert(GltfDocument.readGlb(humanoidGlb(withTexture = true)), AvatarConfig(), "t")
        val tex = r.avatar.textures.single()
        assertEquals(2048, tex.width)
        assertEquals(8, tex.height)
        assertTrue(r.warnings.any { "縮小" in it })
    }

    @Test
    fun configOverridesAndSprings() {
        val cfg = AvatarConfig.parse(
            """
            { "name": "Custom", "height": 1.45, "licenseConfirmed": true,
              "humanoid": { "upper_chest": "mixamorig:Spine1" },
              "materials": { "Skin": { "alphaMode": "blend", "shading": "unlit" } },
              "springBones": [ { "name": "tail", "bones": ["mixamorig:LeftHand"], "stiffness": 0.7,
                                 "colliders": [ { "bone": "mixamorig:Head", "offset": [0, 0.1, 0], "radius": 0.12 } ] } ] }
            """.trimIndent(),
        )
        val a = GltfToKeshin().convert(GltfDocument.readGlb(humanoidGlb()), cfg, "t").avatar
        assertEquals("Custom", a.meta.name)
        assertEquals(1.45f, a.meta.baseHeight)
        assertTrue(a.meta.licenseConfirmed)
        assertEquals("mixamorig:Spine1", a.bones[a.boneIndex(HumanBone.UPPER_CHEST)].name)
        assertEquals(AlphaMode.BLEND, a.materials.single().alphaMode)
        assertEquals(0.7f, a.springChains.single().stiffness)
        assertEquals(0.12f, a.springChains.single().colliders.single().radius)
    }

    @Test
    fun rigidMeshIsBakedToItsNode() {
        val g = GlbBuilder()
        val glb = g.build(
            mapOf(
                "nodes" to listOf(
                    mapOf("name" to "Root", "translation" to floatArrayOf(0f, 1f, 0f), "children" to intArrayOf(1)),
                    mapOf("name" to "Hat", "translation" to floatArrayOf(0f, 0.5f, 0f), "mesh" to 0),
                ),
                "meshes" to listOf(
                    mapOf("primitives" to listOf(mapOf("attributes" to mapOf("POSITION" to g.floats(floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f), "VEC3"))))),
                ),
            ),
        )
        val a = GltfToKeshin().convert(GltfDocument.readGlb(glb), AvatarConfig(height = 1f), "rigid").avatar
        assertEquals(2, a.bones.size)
        val m = a.meshes.single()
        assertTrue(m.joints.filterIndexed { i, _ -> i % 4 == 0 }.all { it == 1 }, "all vertices on Hat")
        assertEquals(0f, m.positions[1], 1e-5f) // 接地で 1.5 → 0
        val rest = restPositions(a)
        for (i in m.positions.indices) assertEquals(m.positions[i], rest[i], 1e-4f)
        // 法線がなければ計算する
        assertEquals(1f, m.normals[2], 1e-5f)
    }

    @Test
    fun matrixDecomposeRoundTrips() {
        val q = Quat.axisAngle(Vec3(0.3f, 1f, 0.2f), 1.1f)
        val m = Mat4.fromTRS(Vec3(1f, 2f, 3f), q, Vec3(2f, 3f, 4f))
        val t = MatrixUtil.decompose(m.m)
        assertTrue(t.toMatrix().approxEquals(m), "decomposed:\n${t.toMatrix()}\nexpected:\n$m")
    }

    @Test
    fun cliConvertsAndInspects() {
        val dir = Files.createTempDirectory("keshin-cli")
        val input = dir.resolve("avatar.glb")
        Files.write(input, humanoidGlb())
        val log = ArrayList<String>()
        assertEquals(0, runCli(listOf("convert", input.toString(), "--name", "CLI", "--license-confirmed"), { log += it }), log.joinToString("\n"))
        val out = dir.resolve("avatar.keshin")
        assertTrue(Files.exists(out))
        assertEquals(0, runCli(listOf("inspect", out.toString()), { log += it }))
        assertTrue(log.any { "名前: CLI" in it })
        assertEquals(0, runCli(listOf("init-config", input.toString()), { log += it }))
        val cfg = AvatarConfig.load(dir.resolve("avatar.json"))
        assertEquals("mixamorig:Head", cfg.humanoid[HumanBone.HEAD])
        assertEquals(2, runCli(listOf("convert", dir.resolve("x.fbx").also { Files.write(it, ByteArray(1)) }.toString()), { log += it }))
    }
}
