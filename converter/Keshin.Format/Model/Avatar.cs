using System.Collections.Generic;
using System.Linq;
using System.Numerics;

namespace Keshin.Format.Model
{
    /// <summary>
    /// 書き出すアバター（設計書「.keshin 形式の仕様」）。番号はどれも、この中のリストの位置。
    /// 座標系は Y 上向き、メートル単位、アバターは +Z を向く右手系（glTF と同じ）。
    /// </summary>
    public sealed class Avatar
    {
        public AvatarMeta Meta { get; set; } = new AvatarMeta();
        public List<Node> Nodes { get; } = new List<Node>();
        public List<Skin> Skins { get; } = new List<Skin>();
        public List<Mesh> Meshes { get; } = new List<Mesh>();

        /// <summary>ギミックの差し替えにだけ使うマテリアルも並べてよい</summary>
        public List<Material> Materials { get; } = new List<Material>();

        /// <summary>符号化した画像。番号が glTF の images の番号になる</summary>
        public List<Image> Images { get; } = new List<Image>();

        /// <summary>メニューのアイコン（PNG）</summary>
        public List<Image> Icons { get; } = new List<Image>();

        /// <summary>Humanoid の骨からノードの番号への対応</summary>
        public Dictionary<HumanBone, int> Humanoid { get; } = new Dictionary<HumanBone, int>();

        /// <summary>空なら gimmick.json を書かない</summary>
        public Gimmick Gimmick { get; } = new Gimmick();

        /// <summary>空なら springs.json を書かない</summary>
        public SpringSet Springs { get; } = new SpringSet();

        /// <summary>空なら constraints.json を書かない</summary>
        public ConstraintSet Constraints { get; } = new ConstraintSet();

        /// <summary>空なら motions.json を書かない</summary>
        public MotionSet Motions { get; } = new MotionSet();

        /// <summary>空なら shaders.json と shaders/ を書かない</summary>
        public ConvertedShaderSet Shaders { get; } = new ConvertedShaderSet();

        /// <summary>空なら sounds.json と sounds/ を書かない</summary>
        public SoundSet Sounds { get; } = new SoundSet();

        /// <summary>空なら particles.json を書かない</summary>
        public ParticleSet Particles { get; } = new ParticleSet();
    }

    public sealed class AvatarMeta
    {
        public string Name { get; set; } = "";
        public string Author { get; set; } = "";

        /// <summary>変換元（unity・gltf など）。情報用</summary>
        public string Source { get; set; } = "";

        /// <summary>元アバターの利用規約を確認したと申告したか</summary>
        public bool LicenseConfirmed { get; set; }

        /// <summary>初期姿勢での身長（m）</summary>
        public float BaseHeight { get; set; }
    }

    /// <summary>ノード。骨も物体もこれで表す</summary>
    public sealed class Node
    {
        public Node(string name)
        {
            Name = name;
        }

        public string Name { get; set; }
        public List<int> Children { get; } = new List<int>();
        public Vector3 Translation { get; set; } = Vector3.Zero;
        public Quaternion Rotation { get; set; } = Quaternion.Identity;
        public Vector3 Scale { get; set; } = Vector3.One;

        /// <summary>メッシュの番号。なければ -1。1 つのメッシュを使うノードは 1 つだけ</summary>
        public int Mesh { get; set; } = -1;

        /// <summary>スキンの番号。なければ -1。メッシュのあるノードにだけ付けられる</summary>
        public int Skin { get; set; } = -1;
    }

    /// <summary>スキン。骨にするノードと、それぞれの逆バインド行列（System.Numerics の並び）</summary>
    public sealed class Skin
    {
        public List<int> Joints { get; } = new List<int>();
        public List<Matrix4x4> InverseBindMatrices { get; } = new List<Matrix4x4>();
    }

    public sealed class Mesh
    {
        /// <summary>1 つが Unity のマテリアル枠 1 つに当たる</summary>
        public List<Primitive> Primitives { get; } = new List<Primitive>();

        /// <summary>シェイプキーの名前。プリミティブの Morphs と同じ数・同じ順</summary>
        public List<string> MorphNames { get; } = new List<string>();

        /// <summary>シェイプキーの最初の重み（0〜1）。空ならすべて 0</summary>
        public List<float> MorphWeights { get; } = new List<float>();
    }

    public sealed class Primitive
    {
        /// <summary>マテリアルの番号。なければ -1</summary>
        public int Material { get; set; } = -1;

        public Vector3[] Positions { get; set; } = new Vector3[0];
        public Vector3[] Normals { get; set; } = new Vector3[0];

        /// <summary>
        /// 接線（glTF の TANGENT。xyz は法線と同じ空間の単位ベクトル、w は従接線の向きで ±1）。変換シェーダーのマテリアルのプリミティブだけが持つ。無ければ null
        /// </summary>
        public Vector4[]? Tangents { get; set; }

        /// <summary>左上が原点</summary>
        public Vector2[] Uv0 { get; set; } = new Vector2[0];
        public Vector2[]? Uv1 { get; set; }

        /// <summary>頂点カラー RGBA 0〜1（線形）。書き出すときに 8 bit にする</summary>
        public Vector4[]? Colors { get; set; }

        /// <summary>骨の番号（スキンの Joints の中の位置）を 1 頂点 4 つ。スキンがなければ null</summary>
        public int[]? Joints { get; set; }

        /// <summary>重みを 1 頂点 4 つ。書き出すときに合計 255 の 8 bit にする。スキンがなければ null</summary>
        public float[]? Weights { get; set; }

        /// <summary>三角形の頂点の番号（表は反時計回り）</summary>
        public int[] Indices { get; set; } = new int[0];

        public List<MorphTarget> Morphs { get; } = new List<MorphTarget>();

        public int VertexCount => Positions.Length;
    }

    /// <summary>シェイプキー 1 つぶんの頂点ごとの差分</summary>
    public sealed class MorphTarget
    {
        public MorphTarget(Vector3[] positions, Vector3[]? normals = null, Vector3[]? tangents = null)
        {
            Positions = positions;
            Normals = normals;
            Tangents = tangents;
        }

        public Vector3[] Positions { get; }
        public Vector3[]? Normals { get; }

        /// <summary>接線の xyz の差分。プリミティブが接線を持つときだけ</summary>
        public Vector3[]? Tangents { get; set; }
    }

    public enum Shading
    {
        Toon,
        Unlit,
    }

    public enum AlphaMode
    {
        Opaque,
        Mask,
        Blend,
    }

    public sealed class Material
    {
        public Material(string name)
        {
            Name = name;
        }

        public string Name { get; set; }
        public Shading Shading { get; set; } = Shading.Toon;

        /// <summary>RGBA 0〜1（線形）</summary>
        public Vector4 BaseColor { get; set; } = Vector4.One;

        /// <summary>影の色 RGB 0〜1（線形）。null なら既定の影の色</summary>
        public Vector3? ShadeColor { get; set; }

        /// <summary>影の境目（lilToon の _ShadowBorder。0〜1）。null なら書かない（読む側の既定は 0.5）。影の欄はどれも <see cref="ShadeColor"/> があるときだけ使える</summary>
        public float? ShadeBorder { get; set; }

        /// <summary>影の境目のぼかし（_ShadowBlur。0〜1）。null なら書かない（既定は 0.1）</summary>
        public float? ShadeBlur { get; set; }

        /// <summary>影の強さ（_ShadowStrength。0〜1）。null なら書かない（既定は 1）</summary>
        public float? ShadeStrength { get; set; }

        /// <summary>2 段目の影の色 RGB（線形）と強さ A（_Shadow2ndColor。0〜1）。null なら 2 段目なし</summary>
        public Vector4? Shade2ndColor { get; set; }

        /// <summary>2 段目の影の境目（_Shadow2ndBorder。0〜1）。null なら書かない（既定は 0.15）</summary>
        public float? Shade2ndBorder { get; set; }

        /// <summary>2 段目の影の境目のぼかし（_Shadow2ndBlur。0〜1）。null なら書かない（既定は 0.1）</summary>
        public float? Shade2ndBlur { get; set; }

        /// <summary>影の境目の色 RGB（_ShadowBorderColor。線形 0〜1）。null なら境目の色なし</summary>
        public Vector3? ShadeBorderColor { get; set; }

        /// <summary>影の境目の色の幅（_ShadowBorderRange。0〜1）。null なら書かない（既定は 0）</summary>
        public float? ShadeBorderRange { get; set; }

        /// <summary>
        /// 影の側で基本のテクスチャの代わりに使う画像の番号（MToon の shadeMultiplyTexture）。なければ -1。
        /// あるときの影の色は「基本の色の係数 × <see cref="ShadeColor"/> × この画像」になる。<see cref="ShadeColor"/> があるときだけ使える
        /// </summary>
        public int ShadeImage { get; set; } = -1;

        public Sampler ShadeSampler { get; set; } = Sampler.Default;

        /// <summary>画像の番号。なければ -1</summary>
        public int Image { get; set; } = -1;

        public Sampler Sampler { get; set; } = Sampler.Default;
        public AlphaMode AlphaMode { get; set; } = AlphaMode.Opaque;
        public float AlphaCutoff { get; set; } = 0.5f;

        /// <summary>RGB 0〜1（線形）</summary>
        public Vector3 Emissive { get; set; } = Vector3.Zero;

        /// <summary>発光の画像の番号（glTF の emissiveTexture。色は <see cref="Emissive"/> に掛ける）。なければ -1</summary>
        public int EmissiveImage { get; set; } = -1;

        public Sampler EmissiveSampler { get; set; } = Sampler.Default;

        /// <summary>Mod 独自の描き方で使う画像の番号（基本・影・発光。無いものは除く）</summary>
        public IEnumerable<int> UsedImages => new[] { Image, ShadeImage, EmissiveImage }.Where(i => i >= 0);

        public bool DoubleSided { get; set; }
    }

    /// <summary>テクスチャの拡大・縮小の方法と繰り返し。値は glTF の samplers の数</summary>
    public sealed class Sampler
    {
        public const int Nearest = 9728;
        public const int Linear = 9729;
        public const int ClampToEdge = 33071;
        public const int MirroredRepeat = 33648;
        public const int Repeat = 10497;

        public static readonly Sampler Default = new Sampler(null, null, Repeat, Repeat);

        public Sampler(int? magFilter, int? minFilter, int wrapS, int wrapT)
        {
            MagFilter = magFilter;
            MinFilter = minFilter;
            WrapS = wrapS;
            WrapT = wrapT;
        }

        public int? MagFilter { get; }
        public int? MinFilter { get; }
        public int WrapS { get; }
        public int WrapT { get; }

        public bool IsDefault => MagFilter == null && MinFilter == null && WrapS == Repeat && WrapT == Repeat;

        public override bool Equals(object? obj) =>
            obj is Sampler s && s.MagFilter == MagFilter && s.MinFilter == MinFilter && s.WrapS == WrapS && s.WrapT == WrapT;

        public override int GetHashCode() => ((MagFilter ?? 0) * 31 + (MinFilter ?? 0)) * 961 + WrapS * 31 + WrapT;
    }

    public enum ImageFormat
    {
        Png,
        Jpeg,
    }

    /// <summary>符号化した画像。JPEG の透明度は同じ大きさのグレースケール PNG で Alpha に持つ</summary>
    public sealed class Image
    {
        public Image(ImageFormat format, byte[] bytes, int width, int height, byte[]? alpha = null)
        {
            Format = format;
            Bytes = bytes;
            Width = width;
            Height = height;
            Alpha = alpha;
        }

        public ImageFormat Format { get; }
        public byte[] Bytes { get; }
        public int Width { get; }
        public int Height { get; }
        public byte[]? Alpha { get; }

        /// <summary>RGBA で展開したときのメモリ</summary>
        public long MemoryBytes => (long)Width * Height * 4;
    }
}
