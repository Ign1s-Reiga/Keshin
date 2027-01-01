package net.reiga7953.keshin

import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.math.Mat4
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Transform
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.AlphaMode
import net.reiga7953.keshin.model.Avatar
import net.reiga7953.keshin.model.AvatarMeta
import net.reiga7953.keshin.model.Gimmick
import net.reiga7953.keshin.model.Humanoid
import net.reiga7953.keshin.model.Image
import net.reiga7953.keshin.model.ImageFormat
import net.reiga7953.keshin.model.Material
import net.reiga7953.keshin.model.Mesh
import net.reiga7953.keshin.model.MorphTarget
import net.reiga7953.keshin.model.Node
import net.reiga7953.keshin.model.Primitive
import net.reiga7953.keshin.model.Sampler
import net.reiga7953.keshin.model.Shading
import net.reiga7953.keshin.model.Skin
import net.reiga7953.keshin.model.Springs
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater

/** テスト用の小さなアバター。ファイルを通さず、メモリ上の形を直接組む。 */
object TestAvatars {

    /** 1x1 の白い PNG を作る（ImageIO を使わずに書く）。 */
    fun tinyPng(width: Int = 1, height: Int = 1): ByteArray {
        fun chunk(type: String, data: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            val len = data.size
            out.write(byteArrayOf((len ushr 24).toByte(), (len ushr 16).toByte(), (len ushr 8).toByte(), len.toByte()))
            val td = type.toByteArray(Charsets.US_ASCII) + data
            out.write(td)
            val crc = CRC32().apply { update(td) }.value
            out.write(byteArrayOf((crc ushr 24).toByte(), (crc ushr 16).toByte(), (crc ushr 8).toByte(), crc.toByte()))
            return out.toByteArray()
        }
        fun be(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
        val ihdr = be(width) + be(height) + byteArrayOf(8, 6, 0, 0, 0)
        val raw = ByteArray(height * (1 + width * 4)) { i -> if (i % (1 + width * 4) == 0) 0 else -1 }
        val def = Deflater().apply { setInput(raw); finish() }
        val buf = ByteArray(raw.size + 64)
        val n = def.deflate(buf)
        val sig = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        return sig + chunk("IHDR", ihdr) + chunk("IDAT", buf.copyOf(n)) + chunk("IEND", ByteArray(0))
    }

    fun material(name: String, image: Int = -1, baseColor: FloatArray = floatArrayOf(1f, 1f, 1f, 1f)) =
        Material(name, Shading.TOON, baseColor, null, image, Sampler.DEFAULT, AlphaMode.OPAQUE, 0.5f, floatArrayOf(0f, 0f, 0f), false)

    /** ノードの指定。親は自分より前に置く */
    class NodeSpec(val name: String, val parent: Int, val rest: Transform)

    /**
     * ノードを並べ、[meshNode] にメッシュ 0（プリミティブ 1 つ）を付けたアバターを組む。
     * [joints] が空でなければスキンを付け、逆バインド行列は初期姿勢から出す。
     */
    fun build(
        name: String,
        baseHeight: Float,
        specs: List<NodeSpec>,
        meshNode: Int,
        joints: IntArray,
        primitive: Primitive,
        morphNames: List<String> = emptyList(),
        humanoid: Map<HumanBone, Int> = emptyMap(),
        materials: List<Material> = listOf(material("mat")),
        images: List<Image> = emptyList(),
        icons: List<Image> = emptyList(),
        gimmick: Gimmick = Gimmick.EMPTY,
        /** シェイプキーの初期の重み。null なら 0 */
        morphWeights: FloatArray? = null,
    ): Avatar {
        val globals = ArrayList<Mat4>()
        for ((i, s) in specs.withIndex()) {
            require(s.parent < i)
            globals += if (s.parent < 0) s.rest.toMatrix() else globals[s.parent] * s.rest.toMatrix()
        }
        val nodes = specs.mapIndexed { i, s ->
            Node(s.name, s.parent, specs.indices.filter { specs[it].parent == i }.toIntArray(), s.rest, if (i == meshNode) 0 else -1)
        }
        val skins = if (joints.isEmpty()) emptyList() else listOf(Skin(joints, joints.map { globals[it].inverse() }))
        val mesh = Mesh(meshNode, if (joints.isEmpty()) -1 else 0, listOf(primitive), morphNames, morphWeights ?: FloatArray(morphNames.size), 0, 0)
        val human = IntArray(HumanBone.entries.size) { -1 }
        for ((bone, node) in humanoid) human[bone.ordinal] = node
        return Avatar(
            AvatarMeta(name, "test", "test", true, baseHeight),
            nodes, IntArray(nodes.size) { it }, skins, listOf(mesh), materials, images, icons,
            Humanoid(human), gimmick, Springs.EMPTY,
        )
    }

    /**
     * 2 本の骨（0 番 root と 1 番 tip）に 1 枚の板（2 番 plate、tip の子）。先端の頂点は tip にだけ付く。
     * シェイプキー「stretch」は先端の頂点を上へ 0.5 動かす。
     */
    fun twoBone(
        materials: List<Material> = listOf(material("mat", image = 0)),
        gimmick: Gimmick = Gimmick.EMPTY,
    ): Avatar {
        val primitive = Primitive(
            material = 0,
            positions = floatArrayOf(0f, 0f, 0f, 0f, 2f, 0f, 1f, 0f, 0f),
            normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
            uv0 = floatArrayOf(0f, 0f, 0f, 1f, 1f, 0f),
            uv1 = null,
            colors = null,
            joints = intArrayOf(0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0),
            weights = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f),
            indices = intArrayOf(0, 1, 2),
            morphs = listOf(MorphTarget.dense(floatArrayOf(0f, 0f, 0f, 0f, 0.5f, 0f, 0f, 0f, 0f), null)),
        )
        val png = tinyPng()
        return build(
            "two-bone", 2f,
            listOf(NodeSpec("root", -1, Transform.IDENTITY), NodeSpec("tip", 0, Transform(Vec3(0f, 1f, 0f))), NodeSpec("plate", 1, Transform.IDENTITY)),
            meshNode = 2, joints = intArrayOf(0, 1), primitive = primitive, morphNames = listOf("stretch"),
            materials = materials, images = listOf(Image(ImageFormat.PNG, png, 1, 1, null)),
            icons = listOf(Image(ImageFormat.PNG, png, 1, 1, null)), gimmick = gimmick,
        )
    }

    /**
     * スキンのないメッシュ 1 つ。0 番 root（2 倍に拡大）の子の 1 番 holder に付いた三角形。
     * holder の位置は (0, 1, 0) なので、モデル空間では root の拡大で (0, 2, 0) に来る。
     */
    fun rigid(): Avatar = build(
        "rigid", 1f,
        listOf(NodeSpec("root", -1, Transform(s = Vec3(2f, 2f, 2f))), NodeSpec("holder", 0, Transform(Vec3(0f, 1f, 0f)))),
        meshNode = 1, joints = IntArray(0),
        primitive = Primitive(
            0, floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f), floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
            FloatArray(6), null, null, null, null, intArrayOf(0, 1, 2), emptyList(),
        ),
    )

    /**
     * T ポーズの最小限の人型。身長はおよそ 1.6 m。+Z が前、+X がアバターの左。
     * 0〜16 番が骨、その次がメッシュを持つノード。スキンの骨の番号はノードの番号と同じ。
     * [eyes] なら、17・18 番に目の骨（頭から (±0.03, 0.06, 0.07)）を足し、メッシュのノードは 19 番になる。
     * [primitive] を渡さなければ、左手の先・頭・腰に 1 頂点ずつの三角形 1 枚
     */
    fun humanoid(primitive: Primitive? = null, eyes: Boolean = false): Avatar {
        val bones = listOf(
            Triple("Hips", -1, Vec3(0f, 0.9f, 0f)),
            Triple("Spine", 0, Vec3(0f, 0.1f, 0f)),
            Triple("Chest", 1, Vec3(0f, 0.15f, 0f)),
            Triple("Neck", 2, Vec3(0f, 0.2f, 0f)),
            Triple("Head", 3, Vec3(0f, 0.08f, 0f)),
            Triple("Upper_arm.L", 2, Vec3(0.18f, 0.15f, 0f)),
            Triple("Lower_arm.L", 5, Vec3(0.25f, 0f, 0f)),
            Triple("Hand.L", 6, Vec3(0.22f, 0f, 0f)),
            Triple("Upper_arm.R", 2, Vec3(-0.18f, 0.15f, 0f)),
            Triple("Lower_arm.R", 8, Vec3(-0.25f, 0f, 0f)),
            Triple("Hand.R", 9, Vec3(-0.22f, 0f, 0f)),
            Triple("Upper_leg.L", 0, Vec3(0.09f, -0.05f, 0f)),
            Triple("Lower_leg.L", 11, Vec3(0f, -0.42f, 0f)),
            Triple("Foot.L", 12, Vec3(0f, -0.4f, 0f)),
            Triple("Upper_leg.R", 0, Vec3(-0.09f, -0.05f, 0f)),
            Triple("Lower_leg.R", 14, Vec3(0f, -0.42f, 0f)),
            Triple("Foot.R", 15, Vec3(0f, -0.4f, 0f)),
        )
        val specs = if (eyes) bones + listOf(Triple("Eye.L", 4, Vec3(0.03f, 0.06f, 0.07f)), Triple("Eye.R", 4, Vec3(-0.03f, 0.06f, 0.07f))) else bones
        val humans = mapOf(
            "Hips" to HumanBone.HIPS, "Spine" to HumanBone.SPINE, "Chest" to HumanBone.CHEST,
            "Neck" to HumanBone.NECK, "Head" to HumanBone.HEAD,
            "Upper_arm.L" to HumanBone.LEFT_UPPER_ARM, "Lower_arm.L" to HumanBone.LEFT_LOWER_ARM, "Hand.L" to HumanBone.LEFT_HAND,
            "Upper_arm.R" to HumanBone.RIGHT_UPPER_ARM, "Lower_arm.R" to HumanBone.RIGHT_LOWER_ARM, "Hand.R" to HumanBone.RIGHT_HAND,
            "Upper_leg.L" to HumanBone.LEFT_UPPER_LEG, "Lower_leg.L" to HumanBone.LEFT_LOWER_LEG, "Foot.L" to HumanBone.LEFT_FOOT,
            "Upper_leg.R" to HumanBone.RIGHT_UPPER_LEG, "Lower_leg.R" to HumanBone.RIGHT_LOWER_LEG, "Foot.R" to HumanBone.RIGHT_FOOT,
            "Eye.L" to HumanBone.LEFT_EYE, "Eye.R" to HumanBone.RIGHT_EYE,
        )
        // 左手の先に 1 頂点、頭に 1 頂点、腰に 1 頂点
        val triangle = primitive ?: Primitive(
            0,
            positions = floatArrayOf(0.85f, 1.3f, 0f, 0f, 1.55f, 0f, 0f, 0.9f, 0f),
            normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
            uv0 = FloatArray(6),
            uv1 = null,
            colors = null,
            joints = intArrayOf(7, 0, 0, 0, 4, 0, 0, 0, 0, 0, 0, 0),
            weights = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f),
            indices = intArrayOf(0, 1, 2),
            morphs = emptyList(),
        )
        val nodeSpecs = specs.map { (name, parent, t) -> NodeSpec(name, parent, Transform(t)) } + NodeSpec("Body", -1, Transform.IDENTITY)
        val humanoid = specs.withIndex().associate { (i, s) -> humans.getValue(s.first) to i }
        return build(
            "humanoid", 1.6f, nodeSpecs, meshNode = specs.size, joints = IntArray(17) { it }, primitive = triangle,
            humanoid = humanoid, materials = listOf(material("skin")),
        )
    }

    /**
     * A ポーズ（腕を下へ 45°、脚を外へ 5° 開く）で、ノードごとに軸の向きがばらばらな Humanoid。
     * 胸と左上腕のあいだには Humanoid でないノードを挟み、つま先も持つ。T ポーズへの補正とモーションの当てはめを確かめる。
     */
    fun aPoseHumanoid(): Avatar {
        class W(val name: String, val parent: Int, val pos: Vec3, val bone: HumanBone?)
        val arm = Vec3(0.70710677f, -0.70710677f, 0f)
        val leg = Vec3(0.08715574f, -0.9961947f, 0f)
        fun mirror(v: Vec3) = Vec3(-v.x, v.y, v.z)
        val upperArmL = Vec3(0.18f, 1.3f, 0f)
        val lowerArmL = upperArmL + arm * 0.25f
        val upperLegL = Vec3(0.09f, 0.85f, 0f)
        val lowerLegL = upperLegL + leg * 0.42f
        val footL = lowerLegL + leg * 0.4f
        val specs = listOf(
            W("Armature", -1, Vec3.ZERO, null),
            W("Hips", 0, Vec3(0f, 0.9f, 0f), HumanBone.HIPS),
            W("Spine", 1, Vec3(0f, 1.0f, 0f), HumanBone.SPINE),
            W("Chest", 2, Vec3(0f, 1.15f, 0f), HumanBone.CHEST),
            W("Neck", 3, Vec3(0f, 1.35f, 0f), HumanBone.NECK),
            W("Head", 4, Vec3(0f, 1.43f, 0f), HumanBone.HEAD),
            W("Helper.L", 3, Vec3(0.1f, 1.3f, 0f), null),
            W("Upper_arm.L", 6, upperArmL, HumanBone.LEFT_UPPER_ARM),
            W("Lower_arm.L", 7, lowerArmL, HumanBone.LEFT_LOWER_ARM),
            W("Hand.L", 8, lowerArmL + arm * 0.22f, HumanBone.LEFT_HAND),
            W("Upper_arm.R", 3, mirror(upperArmL), HumanBone.RIGHT_UPPER_ARM),
            W("Lower_arm.R", 10, mirror(lowerArmL), HumanBone.RIGHT_LOWER_ARM),
            W("Hand.R", 11, mirror(lowerArmL + arm * 0.22f), HumanBone.RIGHT_HAND),
            W("Upper_leg.L", 1, upperLegL, HumanBone.LEFT_UPPER_LEG),
            W("Lower_leg.L", 13, lowerLegL, HumanBone.LEFT_LOWER_LEG),
            W("Foot.L", 14, footL, HumanBone.LEFT_FOOT),
            W("Toes.L", 15, footL + Vec3(0f, -0.03f, 0.12f), HumanBone.LEFT_TOES),
            W("Upper_leg.R", 1, mirror(upperLegL), HumanBone.RIGHT_UPPER_LEG),
            W("Lower_leg.R", 17, mirror(lowerLegL), HumanBone.RIGHT_LOWER_LEG),
            W("Foot.R", 18, mirror(footL), HumanBone.RIGHT_FOOT),
            W("Toes.R", 19, mirror(footL + Vec3(0f, -0.03f, 0.12f)), HumanBone.RIGHT_TOES),
        )
        // ノードごとの軸の向き。ルートだけはモデル空間にそろえる
        fun rot(i: Int) = if (i == 0) Quat.IDENTITY else Quat.axisAngle(Vec3(1f + i % 3, 2f - i % 2, 0.5f * i), 0.4f * i)
        val nodeSpecs = specs.mapIndexed { i, w ->
            val pr = if (w.parent < 0) Quat.IDENTITY else rot(w.parent)
            val pp = if (w.parent < 0) Vec3.ZERO else specs[w.parent].pos
            NodeSpec(w.name, w.parent, Transform(pr.conjugate().rotate(w.pos - pp), (pr.conjugate() * rot(i)).normalized()))
        } + NodeSpec("Body", -1, Transform.IDENTITY)
        val prim = Primitive(0, FloatArray(3), floatArrayOf(0f, 0f, 1f), FloatArray(2), null, null, null, null, intArrayOf(0, 0, 0), emptyList())
        val humanoid = specs.withIndex().filter { it.value.bone != null }.associate { (i, w) -> w.bone!! to i }
        return build("apose", 1.6f, nodeSpecs, meshNode = specs.size, joints = IntArray(0), primitive = prim, humanoid = humanoid)
    }
}
