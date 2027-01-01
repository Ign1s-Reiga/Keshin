package net.reiga7953.keshin.model

import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.math.Mat4
import net.reiga7953.keshin.math.Transform

/**
 * `.keshin` を読んだ結果。
 *
 * glTF と同じくノードとスキンで持つ。番号はどれもファイルの中の番号のまま
 * （ノードは glTF の nodes、マテリアルは materials、画像は images の番号）。
 * 座標系は Y 上向き、メートル単位、アバターは +Z を向く右手系。
 */
class Avatar(
    val meta: AvatarMeta,
    val nodes: List<Node>,
    /** 親を子より先に並べたノードの番号（シーンの根から深さ優先）。姿勢はこの順で計算する */
    val nodeOrder: IntArray,
    val skins: List<Skin>,
    val meshes: List<Mesh>,
    val materials: List<Material>,
    /** glTF の images の番号どおり */
    val images: List<Image>,
    /** メニューのアイコン（`icons/<番号>.png`） */
    val icons: List<Image>,
    val humanoid: Humanoid,
    val gimmick: Gimmick,
    val springs: Springs,
    val constraints: Constraints = Constraints.EMPTY,
    val motions: AvatarMotions = AvatarMotions.EMPTY,
    /** 書き出しのときにマテリアルのシェーダーを変換したもの（`shaders.json`。無ければ空） */
    val shaders: ConvertedShaders = ConvertedShaders.EMPTY,
    /** 音（`sounds.json` と `sounds/`。無ければ空） */
    val sounds: Sounds = Sounds.EMPTY,
    /** パーティクル（`particles.json`。無ければ空） */
    val particles: Particles = Particles.EMPTY,
) {
    /** プリミティブの通し番号の数（ギミックのマテリアルの差し替えはこの番号で指す） */
    val primitiveCount: Int get() = meshes.sumOf { it.primitives.size }

    /** シェイプキーの通し番号の数（ギミックのシェイプキーはこの番号で指す） */
    val morphCount: Int get() = meshes.sumOf { it.morphNames.size }

    val triangleCount: Int get() = meshes.sumOf { m -> m.primitives.sumOf { it.indices.size / 3 } }

    val vertexCount: Int get() = meshes.sumOf { m -> m.primitives.sumOf { it.vertexCount } }
}

class AvatarMeta(
    val name: String,
    val author: String,
    /** 変換元（`unity`・`gltf` など）。情報用 */
    val source: String,
    /** 元アバターの利用規約を確認したと申告したか */
    val licenseConfirmed: Boolean,
    /** 初期姿勢での身長（m）。拡大縮小の基準 */
    val baseHeight: Float,
)

/** ノード。骨も物体もこれで表す */
class Node(
    val name: String,
    /** 親の番号。根は -1。親の番号が自分より大きいこともある（順番は [Avatar.nodeOrder]） */
    val parent: Int,
    val children: IntArray,
    /** 初期姿勢（親から見た位置・回転・拡縮） */
    val rest: Transform,
    /** 持っているメッシュの番号。なければ -1 */
    val mesh: Int,
)

/** スキン。骨にするノードの並びと、それぞれの逆バインド行列 */
class Skin(val joints: IntArray, val inverseBind: List<Mat4>)

class Mesh(
    /** このメッシュを持つノード（1 つのメッシュを使うノードは 1 つだけ） */
    val node: Int,
    /** スキンの番号。なければ -1（ノードに付いて動く） */
    val skin: Int,
    /** 1 つが Unity のマテリアル枠 1 つに当たる。番号が枠の番号 */
    val primitives: List<Primitive>,
    /** シェイプキーの名前（`extras.targetNames`） */
    val morphNames: List<String>,
    /** シェイプキーの最初の重み（0..1） */
    val morphWeights: FloatArray,
    /** このメッシュの最初のプリミティブの通し番号 */
    val firstPrimitive: Int,
    /** このメッシュの最初のシェイプキーの通し番号 */
    val firstMorph: Int,
)

class Primitive(
    /** マテリアルの番号。なければ -1 */
    val material: Int,
    /** xyz を頂点数ぶん */
    val positions: FloatArray,
    /** xyz を頂点数ぶん */
    val normals: FloatArray,
    /** uv を頂点数ぶん（左上が原点） */
    val uv0: FloatArray,
    /** 2 つ目の UV。なければ null */
    val uv1: FloatArray?,
    /** 頂点カラー RGBA 0..1（線形）。なければ null */
    val colors: FloatArray?,
    /** 骨の番号（スキンの joints の中の番号）を 1 頂点 4 つ。スキンがなければ null */
    val joints: IntArray?,
    /** 重みを 1 頂点 4 つ。合計は 1 に直してある。スキンがなければ null */
    val weights: FloatArray?,
    /** 三角形の頂点の番号（表は反時計回り） */
    val indices: IntArray,
    /** メッシュのシェイプキーと同じ数・同じ順 */
    val morphs: List<MorphTarget>,
    /**
     * 接線 xyzw を頂点数ぶん（glTF の TANGENT。xyz は法線と同じ空間、w は従接線の向きで ±1。従接線は cross(法線, 接線) × w）。
     * 変換シェーダーのマテリアルのプリミティブだけが持つ。無ければ null
     */
    val tangents: FloatArray? = null,
) {
    val vertexCount: Int get() = positions.size / 3
}

/**
 * シェイプキー 1 つぶんの差分。差分がちょうど 0 でない頂点だけを持ち、ほかの頂点の差分は 0。
 * [vertices] はその頂点の番号を小さい順に並べたもの。[positions]・[normals]・[tangents] は、その順に頂点ごとの xyz を並べる。
 * [normals]・[tangents] は、その差分を持たないシェイプキーなら null
 */
class MorphTarget(val vertices: IntArray, val positions: FloatArray, val normals: FloatArray?, val tangents: FloatArray? = null) {
    init {
        require(positions.size == vertices.size * 3 && (normals == null || normals.size == positions.size) && (tangents == null || tangents.size == positions.size)) { "差分の数が頂点の数と合いません" }
        for (i in 1 until vertices.size) require(vertices[i - 1] < vertices[i]) { "頂点の番号が小さい順に並んでいません" }
    }

    companion object {
        /** 全部の頂点の差分（頂点ごとに xyz）から作る。位置・法線・接線の差分がどれもちょうど 0 の頂点は持たない */
        fun dense(positions: FloatArray, normals: FloatArray?, tangents: FloatArray? = null): MorphTarget {
            fun moved(a: FloatArray?, v: Int) = a != null && (a[v * 3] != 0f || a[v * 3 + 1] != 0f || a[v * 3 + 2] != 0f)
            val vertices = (0 until positions.size / 3).filter { moved(positions, it) || moved(normals, it) || moved(tangents, it) }.toIntArray()
            fun pick(a: FloatArray?) = a?.let { FloatArray(vertices.size * 3) { i -> a[vertices[i / 3] * 3 + i % 3] } }
            return MorphTarget(vertices, pick(positions)!!, pick(normals), pick(tangents))
        }
    }
}

enum class Shading { UNLIT, TOON }

enum class AlphaMode { OPAQUE, CUTOUT, BLEND }

class Material(
    val name: String,
    val shading: Shading,
    /** RGBA 0..1（線形） */
    val baseColor: FloatArray,
    /** 影の付け方（`KESHIN_materials_toon`）。null なら付いていない */
    val shadow: ToonShadow?,
    /** 画像の番号（glTF の images）。なければ -1 */
    val image: Int,
    val sampler: Sampler,
    val alphaMode: AlphaMode,
    val alphaCutoff: Float,
    /** RGB 0..1（線形） */
    val emissive: FloatArray,
    val doubleSided: Boolean,
    /** 影の側で基本のテクスチャの代わりに使う画像の番号（`KESHIN_materials_toon` の shadeMultiplyTexture）。なければ -1 */
    val shadeImage: Int = -1,
    val shadeSampler: Sampler = Sampler.DEFAULT,
    /** 発光の画像の番号（emissiveTexture。[emissive] に掛ける）。なければ -1 */
    val emissiveImage: Int = -1,
    val emissiveSampler: Sampler = Sampler.DEFAULT,
) {
    /** 影の色 RGB 0..1（線形）。null なら付いていない */
    val shadeColor: FloatArray? get() = shadow?.color

    /** Mod 独自の描き方で使う画像の番号（基本・影・発光。無いものは除く） */
    val usedImages: List<Int> get() = listOf(image, shadeImage, emissiveImage).filter { it >= 0 }
}

/**
 * 影の付け方（lilToon 2.4.1 の影の欄を写したもの。設計書「lilToon の影」）。値はどれも 0..1、色は線形。
 * 無い欄の既定は、境目 0.5・ぼかし 0.1・強さ 1、2 段目なし（強さ 0。境目 0.15・ぼかし 0.1）、境目の色なし（黒・幅 0）
 */
class ToonShadow(
    /** 影の色 RGB（lilToon の _ShadowColor） */
    val color: FloatArray,
    /** 影の境目（_ShadowBorder） */
    val border: Float = 0.5f,
    /** 影の境目のぼかし（_ShadowBlur） */
    val blur: Float = 0.1f,
    /** 影の強さ（_ShadowStrength） */
    val strength: Float = 1f,
    /** 2 段目の影の色 RGB と強さ A（_Shadow2ndColor） */
    val secondColor: FloatArray = floatArrayOf(0f, 0f, 0f, 0f),
    /** 2 段目の影の境目（_Shadow2ndBorder） */
    val secondBorder: Float = 0.15f,
    /** 2 段目の影の境目のぼかし（_Shadow2ndBlur） */
    val secondBlur: Float = 0.1f,
    /** 影の境目の色 RGB（_ShadowBorderColor） */
    val borderColor: FloatArray = floatArrayOf(0f, 0f, 0f),
    /** 影の境目の色の幅（_ShadowBorderRange） */
    val borderRange: Float = 0f,
)

/** テクスチャの拡大・縮小の方法と繰り返し（glTF の samplers の値） */
class Sampler(val magFilter: MagFilter?, val minFilter: MinFilter?, val wrapS: Wrap, val wrapT: Wrap) {
    companion object {
        /** glTF の既定（方法は描画側に任せ、繰り返す） */
        val DEFAULT = Sampler(null, null, Wrap.REPEAT, Wrap.REPEAT)
    }
}

enum class MagFilter(val gl: Int) { NEAREST(9728), LINEAR(9729) }

enum class MinFilter(val gl: Int) {
    NEAREST(9728), LINEAR(9729),
    NEAREST_MIPMAP_NEAREST(9984), LINEAR_MIPMAP_NEAREST(9985),
    NEAREST_MIPMAP_LINEAR(9986), LINEAR_MIPMAP_LINEAR(9987),
}

enum class Wrap(val gl: Int) { CLAMP_TO_EDGE(33071), MIRRORED_REPEAT(33648), REPEAT(10497) }

enum class ImageFormat { PNG, JPEG }

/**
 * 符号化したままの画像。展開は描画側で行う。
 * JPEG の透明度は [alpha]（同じ大きさのグレースケール PNG）に持つ。
 */
class Image(val format: ImageFormat, val bytes: ByteArray, val width: Int, val height: Int, val alpha: ByteArray?) {
    /** RGBA で展開したときのメモリ */
    val memoryBytes: Long get() = width.toLong() * height * 4
}

/** Humanoid の骨からノードの番号への対応 */
class Humanoid(private val nodes: IntArray) {
    init {
        require(nodes.size == HumanBone.entries.size)
    }

    /** なければ -1 */
    operator fun get(bone: HumanBone): Int = nodes[bone.ordinal]
}
