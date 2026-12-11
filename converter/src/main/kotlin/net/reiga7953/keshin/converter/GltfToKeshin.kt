package net.reiga7953.keshin.converter

import net.reiga7953.keshin.converter.gltf.GltfDocument
import net.reiga7953.keshin.converter.gltf.GltfException
import net.reiga7953.keshin.converter.gltf.bool
import net.reiga7953.keshin.converter.gltf.float
import net.reiga7953.keshin.converter.gltf.floats
import net.reiga7953.keshin.converter.gltf.int
import net.reiga7953.keshin.converter.gltf.ints
import net.reiga7953.keshin.converter.gltf.obj
import net.reiga7953.keshin.converter.gltf.str
import net.reiga7953.keshin.converter.gltf.strings
import net.reiga7953.keshin.format.AlphaMode
import net.reiga7953.keshin.format.Bone
import net.reiga7953.keshin.format.Material
import net.reiga7953.keshin.format.KeshinAvatar
import net.reiga7953.keshin.format.KeshinLimits
import net.reiga7953.keshin.format.KeshinMeta
import net.reiga7953.keshin.format.Mesh
import net.reiga7953.keshin.format.Morph
import net.reiga7953.keshin.format.Shading
import net.reiga7953.keshin.format.SpringChain
import net.reiga7953.keshin.format.SpringCollider
import net.reiga7953.keshin.format.Texture
import net.reiga7953.keshin.humanoid.HumanoidMapper
import net.reiga7953.keshin.math.Mat4
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Transform
import net.reiga7953.keshin.math.Vec3
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.math.max
import kotlin.math.sqrt

/**
 * glTF を `.keshin` の中身に変換する。
 *
 * 1. ボーン: スキンのジョイントと、スキンなしメッシュの付いたノード、その祖先をボーンにする
 * 2. メッシュ: マテリアルごとに結合する。スキンなしのメッシュはノードに固定（ウェイト 1）
 * 3. 向きと接地: "-z" 向きなら Y 軸で 180 度回し、足元が y=0 になるよう下げる
 * 4. Humanoid: ボーン名から推定し、設定ファイルで上書き
 */
class GltfToKeshin(private val limits: KeshinLimits = KeshinLimits.DEFAULT) {


    class Result(val avatar: KeshinAvatar, val warnings: List<String>, val humanoidNames: Map<net.reiga7953.keshin.humanoid.HumanBone, String>)

    private class Node(
        val name: String,
        val children: IntArray,
        val local: Transform,
        val mesh: Int?,
        val skin: Int?,
    ) {
        var parent = -1
    }

    fun convert(doc: GltfDocument, config: AvatarConfig, fallbackName: String): Result {
        val warnings = ArrayList<String>()

        // ---------------------------------------------------------- ノード
        val nodes = doc.nodes.mapIndexed { i, n ->
            val local = n.floats("matrix")?.let { MatrixUtil.decompose(it) } ?: Transform(
                n.floats("translation")?.let { Vec3(it[0], it[1], it[2]) } ?: Vec3.ZERO,
                n.floats("rotation")?.let { Quat(it[0], it[1], it[2], it[3]).normalized() } ?: Quat.IDENTITY,
                n.floats("scale")?.let { Vec3(it[0], it[1], it[2]) } ?: Vec3.ONE,
            )
            Node(n.str("name") ?: "node_$i", n.ints("children") ?: IntArray(0), local, n.int("mesh"), n.int("skin"))
        }
        if (nodes.isEmpty()) throw GltfException("ノードがありません")
        nodes.forEachIndexed { i, n ->
            for (c in n.children) {
                val child = nodes.getOrNull(c) ?: throw GltfException("ノード $i の子 $c がありません")
                if (child.parent >= 0) throw GltfException("ノード $c に親が 2 つあります")
                child.parent = i
            }
        }
        val sceneIndex = doc.json.int("scene") ?: 0
        val roots = (doc.array("scenes").getOrNull(sceneIndex)?.ints("nodes")?.toList()
            ?: nodes.indices.filter { nodes[it].parent < 0 })
        val order = ArrayList<Int>()
        fun visit(i: Int, depth: Int) {
            if (depth > 256) throw GltfException("ノードの階層が深すぎます")
            order += i
            nodes[i].children.forEach { visit(it, depth + 1) }
        }
        roots.forEach { visit(it, 0) }
        val reachable = order.toHashSet()

        val globals = HashMap<Int, Mat4>()
        for (i in order) {
            val n = nodes[i]
            globals[i] = if (n.parent < 0) n.local.toMatrix() else globals.getValue(n.parent) * n.local.toMatrix()
        }

        // ---------------------------------------------------------- ボーン
        val skinJoints = doc.skins.map { it.ints("joints") ?: IntArray(0) }
        val needed = HashSet<Int>()
        skinJoints.forEach { js -> js.filter { it in reachable }.forEach { needed += it } }
        val meshNodes = order.filter { nodes[it].mesh != null }
        if (meshNodes.isEmpty()) throw GltfException("メッシュがありません")
        meshNodes.filter { nodes[it].skin == null }.forEach { needed += it }
        for (i in needed.toList()) {
            var p = nodes[i].parent
            while (p >= 0) { needed += p; p = nodes[p].parent }
        }
        val boneNodes = order.filter { it in needed }
        if (boneNodes.size > limits.maxBones) {
            throw GltfException("ボーンが多すぎます (${boneNodes.size} > ${limits.maxBones})。使っていないボーンを Blender などで削除してください")
        }
        val boneOf = HashMap<Int, Int>()
        boneNodes.forEachIndexed { bi, ni -> boneOf[ni] = bi }

        val ibmOf = HashMap<Int, Mat4>()
        doc.skins.forEachIndexed { si, skin ->
            val joints = skinJoints[si]
            val ibms = skin.int("inverseBindMatrices")?.let { doc.floats(it) }
            joints.forEachIndexed { k, node ->
                if (node !in ibmOf) ibmOf[node] = ibms?.let { Mat4(it.copyOfRange(k * 16, k * 16 + 16)) } ?: Mat4.identity()
            }
        }
        val usedNames = HashSet<String>()
        var bones = boneNodes.map { ni ->
            val n = nodes[ni]
            var name = n.name
            var k = 2
            while (!usedNames.add(name)) name = "${n.name}_${k++}"
            Bone(name, boneOf[n.parent] ?: -1, n.local, ibmOf[ni] ?: globals.getValue(ni).inverse())
        }

        // ---------------------------------------------------------- マテリアルとテクスチャ
        val materialMap = HashMap<Int, Int>()
        val materials = ArrayList<Material>()
        val textureMap = HashMap<Int, Int>()
        val textures = ArrayList<Texture>()

        fun textureFor(gltfTexture: Int?): Int {
            val image = gltfTexture?.let { doc.textures.getOrNull(it)?.int("source") } ?: return -1
            textureMap[image]?.let { return it }
            if (textures.size >= limits.maxTextures) {
                warnings += "テクスチャが ${limits.maxTextures} 枚を超えたので、画像 $image は使いません"
                return -1
            }
            val png = encodePng(doc.imageBytes(image), "image_$image", warnings) ?: return -1
            val (w, h) = net.reiga7953.keshin.format.PngInfo.size(png)!!
            textures += Texture(doc.images[image].str("name") ?: "image_$image", png, w, h)
            return (textures.size - 1).also { textureMap[image] = it }
        }

        fun materialFor(gltfMaterial: Int?): Int {
            val key = gltfMaterial ?: -1
            materialMap[key]?.let { return it }
            if (materials.size >= limits.maxMaterials) {
                throw GltfException("マテリアルが多すぎます (> ${limits.maxMaterials})。Blender でまとめてください")
            }
            val m = gltfMaterial?.let { doc.materials.getOrNull(it) }
            val name = m?.str("name") ?: "default"
            val pbr = m?.obj("pbrMetallicRoughness")
            val override = config.materials[name]
            val alpha = when (m?.str("alphaMode")) { "MASK" -> AlphaMode.CUTOUT; "BLEND" -> AlphaMode.BLEND; else -> AlphaMode.OPAQUE }
            val unlit = m?.obj("extensions")?.containsKey("KHR_materials_unlit") == true
            materials += Material(
                name = name,
                shading = override?.shading ?: if (unlit) Shading.UNLIT else Shading.TOON,
                baseColor = pbr?.floats("baseColorFactor") ?: floatArrayOf(1f, 1f, 1f, 1f),
                shadeColor = override?.shadeColor ?: floatArrayOf(0.75f, 0.75f, 0.8f),
                texture = textureFor(pbr?.obj("baseColorTexture")?.int("index")),
                alphaMode = override?.alphaMode ?: alpha,
                alphaCutoff = override?.alphaCutoff ?: m?.float("alphaCutoff") ?: 0.5f,
                emissive = m?.floats("emissiveFactor") ?: floatArrayOf(0f, 0f, 0f),
                doubleSided = m?.bool("doubleSided") ?: false,
            )
            return (materials.size - 1).also { materialMap[key] = it }
        }

        // ---------------------------------------------------------- 物体（ギミックの表示・非表示の単位）
        if (order.size > limits.maxObjects) throw GltfException("ノードが多すぎます (${order.size} > ${limits.maxObjects})")
        val objectOf = HashMap<Int, Int>()
        order.forEachIndexed { oi, ni -> objectOf[ni] = oi }
        val objectNames = order.map { nodes[it].name }
        val objectParents = order.map { ni -> objectOf[nodes[ni].parent] ?: -1 }
        val objectBones = order.map { ni -> boneOf[ni] ?: -1 }

        // ---------------------------------------------------------- メッシュ
        // ギミックで物体ごと・マテリアル枠ごとに表示や差し替えができるよう、primitive ごとに 1 メッシュにする
        val meshList = ArrayList<Mesh>()
        val morphList = ArrayList<Morph>()
        for (ni in meshNodes) {
            val node = nodes[ni]
            val mesh = doc.meshes.getOrNull(node.mesh!!) ?: throw GltfException("メッシュ ${node.mesh} がありません")
            val targetNames = mesh.obj("extras")?.get("targetNames")?.strings() ?: emptyList()
            val defaultWeights = mesh.floats("weights")
            val skinIndex = node.skin
            val primitives = (mesh["primitives"] as? JsonArray)?.map { it.jsonObject } ?: emptyList()
            for ((pi, prim) in primitives.withIndex()) {
                val mode = prim.int("mode") ?: 4
                if (mode != 4) {
                    warnings += "${node.name} の primitive $pi は三角形ではないので無視します (mode=$mode)"
                    continue
                }
                val attrs = prim.obj("attributes") ?: continue
                val pos = doc.floats(attrs.int("POSITION") ?: continue)
                val count = pos.size / 3
                var nrm = attrs.int("NORMAL")?.let { doc.floats(it) }
                val uv = attrs.int("TEXCOORD_0")?.let { doc.floats(it) } ?: FloatArray(count * 2)
                val idx = prim.int("indices")?.let { doc.ints(it) } ?: IntArray(count) { it }
                if (idx.any { it !in 0 until count }) throw GltfException("${node.name} の頂点番号が範囲外です")
                if (attrs.int("JOINTS_1") != null) warnings += "${node.name}: 1 頂点 5 本目以降のウェイトは無視します"

                val joints: IntArray
                val weights: FloatArray
                val skinned = skinIndex != null && attrs.int("JOINTS_0") != null && attrs.int("WEIGHTS_0") != null
                if (skinned) {
                    val js = skinJoints[skinIndex!!]
                    val raw = doc.ints(attrs.int("JOINTS_0")!!)
                    weights = doc.floats(attrs.int("WEIGHTS_0")!!)
                    joints = IntArray(raw.size) { k ->
                        val nodeIdx = js.getOrNull(raw[k]) ?: throw GltfException("${node.name} のジョイント番号が範囲外です")
                        boneOf[nodeIdx] ?: 0
                    }
                } else {
                    if (skinIndex != null) warnings += "${node.name} はスキン付きですが JOINTS_0 / WEIGHTS_0 がないので、ノードに固定します"
                    val bone = boneOf[ni] ?: boneOf[nodes[ni].parent] ?: 0
                    joints = IntArray(count * 4).also { j -> for (v in 0 until count) j[v * 4] = bone }
                    weights = FloatArray(count * 4).also { w -> for (v in 0 until count) w[v * 4] = 1f }
                    val g = globals.getValue(ni)
                    transformPositions(g, pos)
                    nrm?.let { transformDirs(g, it) }
                }
                if (nrm == null) nrm = computeNormals(pos, idx)
                normalizeWeights(weights)

                val matIndex = materialFor(prim.int("material"))
                if (meshList.size >= limits.maxMeshes) {
                    throw GltfException("メッシュ（物体 × マテリアル）が多すぎます (> ${limits.maxMeshes})。Blender で結合してください")
                }
                val meshIndex = meshList.size
                val name = if (primitives.size > 1) "${node.name}#$pi" else node.name
                meshList += Mesh(name, matIndex, pos, nrm, uv, joints, weights, idx, obj = objectOf.getValue(ni), slot = pi)

                (prim["targets"] as? JsonArray)?.forEachIndexed { ti, t ->
                    val delta = t.jsonObject.int("POSITION")?.let { doc.floats(it) } ?: return@forEachIndexed
                    if (!skinned) transformDirs(globals.getValue(ni), delta)
                    val morphName = targetNames.getOrNull(ti) ?: "morph_$ti"
                    morphList += Morph(morphName, meshIndex, delta, defaultWeights?.getOrNull(ti) ?: 0f)
                }
            }
        }
        if (meshList.isEmpty()) throw GltfException("三角形のメッシュがありません")
        var meshes: List<Mesh> = meshList
        var morphs: List<Morph> = morphList
        if (morphs.size > limits.maxMorphs) {
            warnings += "シェイプキーが ${morphs.size} 個あるので、先頭の ${limits.maxMorphs} 個だけ残します"
            morphs = morphs.take(limits.maxMorphs)
        }

        // ---------------------------------------------------------- 向きと接地
        val facingRot = if (config.facing == "-z") Quat.axisAngle(Vec3.UP, Math.PI.toFloat()) else Quat.IDENTITY
        val rotM = Mat4.fromTRS(Vec3.ZERO, facingRot, Vec3.ONE)
        var minY = Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (m in meshes) {
            for (v in 0 until m.vertexCount) {
                val y = rotM.transformPoint(Vec3(m.positions[v * 3], m.positions[v * 3 + 1], m.positions[v * 3 + 2])).y
                minY = minOf(minY, y); maxY = maxOf(maxY, y)
            }
        }
        // 頂点はバインドポーズ。スキンのジョイントで見た位置で測るのが正確だが、ほとんどのモデルで一致する
        val model = Mat4.fromTRS(Vec3(0f, -minY, 0f), facingRot, Vec3.ONE)
        val modelInv = model.inverse()
        meshes.forEach { m -> transformPositions(model, m.positions); transformDirs(model, m.normals) }
        morphs.forEach { transformDirs(model, it.deltaPositions) }
        bones = bones.map { b ->
            val rest = if (b.parent < 0) Transform(model.transformPoint(b.rest.t), (facingRot * b.rest.r).normalized(), b.rest.s) else b.rest
            Bone(b.name, b.parent, rest, b.inverseBind * modelInv)
        }

        val measured = maxY - minY
        val height = config.height ?: measured
        if (height !in 0.3f..3f) warnings += "身長が ${"%.2f".format(height)} m です。単位（cm と m）を確認するか、設定ファイルの height で指定してください"

        // ---------------------------------------------------------- Humanoid
        val names = bones.map { it.name }
        val parents = bones.map { it.parent }.toIntArray()
        val mapped = HumanoidMapper.map(names, parents, config.humanoid)
        if (mapped.missingRequired.isNotEmpty()) {
            warnings += "Humanoid の必須ボーンが見つかりません: ${mapped.missingRequired.joinToString()}。設定ファイルの humanoid で指定してください（アニメーションが不完全になります）"
        }
        val humanOfBone = mapped.mapping.entries.associate { (h, i) -> i to h }
        bones = bones.mapIndexed { i, b -> Bone(b.name, b.parent, b.rest, b.inverseBind, humanOfBone[i]) }

        // ---------------------------------------------------------- 揺れもの
        fun boneByName(n: String) = names.indexOf(n).also { if (it < 0) throw GltfException("揺れもの設定のボーン '$n' がありません") }
        val springs = config.springBones.map { s ->
            SpringChain(
                s.name, s.bones.map { boneByName(it) }.toIntArray(), s.stiffness, s.drag, s.gravity, s.radius,
                s.colliders.map { c -> SpringCollider(boneByName(c.bone), c.offset[0], c.offset[1], c.offset[2], c.radius) },
            )
        }

        // ---------------------------------------------------------- ギミック・表情
        val gimmick = GimmickBuilder(objectNames, objectParents, objectBones, meshes, morphs, materials, textures, limits, warnings)
        config.hidden.forEach { path ->
            val o = gimmick.findObject(path)
            if (o >= 0) gimmick.setDefaultActive(o, false) else warnings += "hidden に書いた物体 '$path' が見つかりません"
        }
        val unity = config.unity?.let { u -> gimmick.importUnity(u) }
        val configExpressions = gimmick.configExpressions(config.expressions, unity?.clips?.size ?: 0)

        val avatar = KeshinAvatar(
            meta = KeshinMeta(
                name = (config.name ?: fallbackName).take(64),
                author = (config.author ?: "").take(64),
                baseHeight = height,
                licenseConfirmed = config.licenseConfirmed,
                source = "gltf",
            ),
            bones = bones, meshes = meshes, materials = materials,
            textures = TextureFinisher(config.textures, limits, warnings).finish(textures),
            morphs = morphs, springChains = springs,
            objects = gimmick.objects(),
            parameters = unity?.parameters ?: emptyList(),
            clips = (unity?.clips ?: emptyList()) + configExpressions.first,
            layers = unity?.layers ?: emptyList(),
            menus = unity?.menus ?: emptyList(),
            expressions = (unity?.expressions ?: emptyList()) + configExpressions.second,
            icons = unity?.icons ?: emptyList(),
        )
        if (meshes.size > MATERIAL_SLOT_NOTICE) {
            warnings += "マテリアル枠（物体 × マテリアル）が ${meshes.size} 個あります。$MATERIAL_SLOT_NOTICE を超えると描画が重くなるので、Blender で結合するとよいです"
        }
        if (avatar.triangleCount > limits.maxTriangles) {
            throw GltfException("ポリゴン数が上限を超えています (${avatar.triangleCount} > ${limits.maxTriangles})。Blender で減らしてください")
        }
        return Result(avatar, warnings, mapped.mapping.mapValues { names[it.value] })
    }

    private fun encodePng(bytes: ByteArray, label: String, warnings: MutableList<String>): ByteArray? {
        val img = runCatching { ImageIO.read(ByteArrayInputStream(bytes)) }.getOrNull()
        if (img == null) {
            warnings += "$label を読めないので使いません（PNG / JPEG のみ対応）"
            return null
        }
        var out: BufferedImage = img
        val maxSide = max(img.width, img.height)
        if (maxSide > limits.maxTextureSize) {
            val s = limits.maxTextureSize.toDouble() / maxSide
            val w = max(1, (img.width * s).toInt()); val h = max(1, (img.height * s).toInt())
            out = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB).also { dst ->
                val g = dst.createGraphics()
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                g.drawImage(img, 0, 0, w, h, null)
                g.dispose()
            }
            warnings += "$label を ${img.width}x${img.height} から ${w}x$h に縮小しました"
        }
        return ByteArrayOutputStream().also { ImageIO.write(out, "png", it) }.toByteArray()
    }

    companion object {
        /** 本家の PC 版で「Poor」に収まる上限と同じ。これを超えたら注意を出す（上限ではない） */
        const val MATERIAL_SLOT_NOTICE = 32

        fun transformPositions(m: Mat4, a: FloatArray) {
            val tmp = FloatArray(3)
            for (v in 0 until a.size / 3) {
                m.transformPoint(a[v * 3], a[v * 3 + 1], a[v * 3 + 2], tmp)
                tmp.copyInto(a, v * 3)
            }
        }

        fun transformDirs(m: Mat4, a: FloatArray) {
            for (v in 0 until a.size / 3) {
                val r = m.transformDir(Vec3(a[v * 3], a[v * 3 + 1], a[v * 3 + 2]))
                a[v * 3] = r.x; a[v * 3 + 1] = r.y; a[v * 3 + 2] = r.z
            }
        }

        fun computeNormals(pos: FloatArray, idx: IntArray): FloatArray {
            val n = FloatArray(pos.size)
            for (t in 0 until idx.size / 3) {
                val a = idx[t * 3]; val b = idx[t * 3 + 1]; val c = idx[t * 3 + 2]
                val pa = Vec3(pos[a * 3], pos[a * 3 + 1], pos[a * 3 + 2])
                val e1 = Vec3(pos[b * 3], pos[b * 3 + 1], pos[b * 3 + 2]) - pa
                val e2 = Vec3(pos[c * 3], pos[c * 3 + 1], pos[c * 3 + 2]) - pa
                val f = e1.cross(e2)
                for (v in intArrayOf(a, b, c)) { n[v * 3] += f.x; n[v * 3 + 1] += f.y; n[v * 3 + 2] += f.z }
            }
            for (v in 0 until n.size / 3) {
                val l = sqrt(n[v * 3] * n[v * 3] + n[v * 3 + 1] * n[v * 3 + 1] + n[v * 3 + 2] * n[v * 3 + 2])
                if (l > 1e-8f) { n[v * 3] /= l; n[v * 3 + 1] /= l; n[v * 3 + 2] /= l } else n[v * 3 + 1] = 1f
            }
            return n
        }

        fun normalizeWeights(w: FloatArray) = net.reiga7953.keshin.format.KeshinCodec.normalizeWeights(w)
    }
}

/** 行列を平行移動・回転・拡縮に分ける（せん断は無視）。 */
object MatrixUtil {
    fun decompose(m: FloatArray): Transform {
        val t = Vec3(m[12], m[13], m[14])
        var sx = sqrt(m[0] * m[0] + m[1] * m[1] + m[2] * m[2])
        val sy = sqrt(m[4] * m[4] + m[5] * m[5] + m[6] * m[6])
        val sz = sqrt(m[8] * m[8] + m[9] * m[9] + m[10] * m[10])
        val det = m[0] * (m[5] * m[10] - m[6] * m[9]) - m[4] * (m[1] * m[10] - m[2] * m[9]) + m[8] * (m[1] * m[6] - m[2] * m[5])
        if (det < 0) sx = -sx
        val r00 = m[0] / sx; val r10 = m[1] / sx; val r20 = m[2] / sx
        val r01 = m[4] / sy; val r11 = m[5] / sy; val r21 = m[6] / sy
        val r02 = m[8] / sz; val r12 = m[9] / sz; val r22 = m[10] / sz
        val trace = r00 + r11 + r22
        val q = when {
            trace > 0 -> {
                val s = sqrt(trace + 1f) * 2f
                Quat((r21 - r12) / s, (r02 - r20) / s, (r10 - r01) / s, 0.25f * s)
            }
            r00 > r11 && r00 > r22 -> {
                val s = sqrt(1f + r00 - r11 - r22) * 2f
                Quat(0.25f * s, (r01 + r10) / s, (r02 + r20) / s, (r21 - r12) / s)
            }
            r11 > r22 -> {
                val s = sqrt(1f + r11 - r00 - r22) * 2f
                Quat((r01 + r10) / s, 0.25f * s, (r12 + r21) / s, (r02 - r20) / s)
            }
            else -> {
                val s = sqrt(1f + r22 - r00 - r11) * 2f
                Quat((r02 + r20) / s, (r12 + r21) / s, 0.25f * s, (r10 - r01) / s)
            }
        }
        return Transform(t, q.normalized(), Vec3(sx, sy, sz))
    }
}
