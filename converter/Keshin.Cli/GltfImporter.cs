using System.Numerics;
using System.Text.Json.Nodes;
using Keshin.Format.Import;
using Keshin.Format.Writing;
using G = SharpGLTF.Schema2;
using K = Keshin.Format.Model;

namespace Keshin.Cli;

/// <summary>
/// glTF 2.0 を読み、`.keshin` の使ってよい範囲に直して <see cref="K.Avatar"/> にする（設計書「CLI の読み込み（glTF・VRM）」）。
/// 直せるものは直して <see cref="Warnings"/> に書き、直せないものは <see cref="ConvertException"/> で止める。
/// 決まりに合うかどうかの最後の確かめは、書き出すときの検査（KeshinValidator）に任せる。
/// VRM（<see cref="Vrm"/>）なら、骨の対応・名前と作者・MToon の影を拡張から取り、0.x は +Z 向きに回す
/// </summary>
public sealed class GltfImporter
{
    private static readonly HashSet<string> KnownAttributes = new HashSet<string>(StringComparer.Ordinal)
    {
        "POSITION", "NORMAL", "TEXCOORD_0", "TEXCOORD_1", "COLOR_0", "JOINTS_0", "WEIGHTS_0", "JOINTS_1", "WEIGHTS_1",
    };

    private readonly G.ModelRoot model;
    private readonly ImportOptions options;
    private readonly Vrm? vrm;
    private readonly K.Avatar avatar = new K.Avatar();

    /// <summary>足した 1×1 の白い画像の番号（<see cref="WhiteImage"/>）。まだなら -1</summary>
    private int whiteImage = -1;

    /// <summary>glTF のノードの番号 → 書き出すノードの番号</summary>
    private readonly Dictionary<int, int> nodeMap = new Dictionary<int, int>();

    private readonly Dictionary<int, int> skinMap = new Dictionary<int, int>();
    private readonly Dictionary<int, int> imageMap = new Dictionary<int, int>();
    private readonly HashSet<int> usedMeshes = new HashSet<int>();
    private readonly HashSet<string> warnedOnce = new HashSet<string>(StringComparer.Ordinal);

    /// <summary>テクスチャの変換（KHR_texture_transform）を UV に焼き込むマテリアル（glTF の番号）</summary>
    private readonly Dictionary<int, G.TextureTransform> uvTransforms = new Dictionary<int, G.TextureTransform>();

    private List<G.Node> nodes = new List<G.Node>();
    private int[] parents = Array.Empty<int>();
    private Matrix4x4[]? worlds;
    private string[]? paths;
    private string[]? indexedPaths;

    public GltfImporter(G.ModelRoot model, ImportOptions options, Vrm? vrm = null)
    {
        this.model = model;
        this.options = options;
        this.vrm = vrm;
    }

    /// <summary>直したことと、落としたもの</summary>
    public List<string> Warnings { get; } = new List<string>();

    /// <summary>.glb・.gltf を読む。glTF として読めなければ <see cref="ConvertException"/></summary>
    public static G.ModelRoot Load(string path, List<string> warnings) => Read(s => G.ModelRoot.Load(path, s), path, warnings);

    /// <summary>glb のバイト列を読む</summary>
    public static G.ModelRoot ParseGlb(byte[] glb, List<string> warnings) => Read(s => G.ModelRoot.ParseGLB(glb, s), "glb", warnings);

    /// <summary>
    /// 決まりに合わないところを直しながら読み、それでも読めなければ検査を省いて読み直す
    /// （値の範囲などを少し外れたファイルも変換できるように。外れた値はこのあと直す）
    /// </summary>
    private static G.ModelRoot Read(Func<G.ReadSettings, G.ModelRoot> read, string what, List<string> warnings)
    {
        try
        {
            return read(new G.ReadSettings { Validation = SharpGLTF.Validation.ValidationMode.TryFix });
        }
        catch (Exception first) when (!(first is ConvertException))
        {
            G.ModelRoot model;
            try
            {
                model = read(new G.ReadSettings { Validation = SharpGLTF.Validation.ValidationMode.Skip });
            }
            catch (Exception)
            {
                throw new ConvertException($"{what} を glTF として読めません: {first.Message}");
            }
            warnings.Add($"glTF の決まりに合わないところがあるので、検査を省いて読みました（{first.Message}）");
            return model;
        }
    }

    public K.Avatar Run()
    {
        var scene = model.DefaultScene ?? (model.LogicalScenes.Count > 0 ? model.LogicalScenes[0] : null)
            ?? throw new ConvertException("シーンがありません");
        if (vrm != null)
        {
            if (vrm.Version == 0 && (options.Springs != null || options.Constraints != null))
            {
                throw new ConvertException("VRM 0.x は向きを回して読むので、--springs と --constraints は一緒に使えません");
            }
            if (vrm.License.Length > 0) Warn(vrm.License + "。この条件で使ってよいかを確かめてから --license-confirmed を付けてください");
            if (vrm.Skipped.Count > 0) Warn($"VRM の{string.Join("・", vrm.Skipped)}は入れません");
            Warnings.AddRange(vrm.Warnings);
        }
        Nodes(scene);
        Materials();
        Meshes();
        if (vrm?.Version == 0) TurnAround();
        Humanoid();
        VrmSprings();
        VrmExpressions();
        VrmConstraints();
        if (options.Springs != null)
        {
            // 骨が見つからないか、いくつも当てはまるものは入れない（SpringsImport が警告する）
            UnitySprings.Apply(options.Springs, avatar, path => FindByPath(path) is { Count: 1 } m ? m[0] : -1, Warnings);
        }
        if (options.Constraints != null)
        {
            UnityConstraints.Apply(options.Constraints, avatar, path => FindByPath(path) is { Count: 1 } m ? m[0] : -1, Warnings);
        }
        avatar.Meta.Name = options.Name ?? (vrm?.Name is { Length: > 0 } vrmName ? vrmName : options.FallbackName);
        avatar.Meta.Author = options.Author ?? vrm?.Author ?? "";
        avatar.Meta.Source = vrm != null ? "vrm" : "gltf";
        avatar.Meta.LicenseConfirmed = options.LicenseConfirmed;
        avatar.Meta.BaseHeight = options.Height ?? MeshHeight();
        return avatar;
    }

    private void Warn(string message) => Warnings.Add(message);

    private void WarnOnce(string key, string message)
    {
        if (warnedOnce.Add(key)) Warn(message);
    }

    private static string Label(string? name, string kind, int index) => string.IsNullOrEmpty(name) ? $"{kind} {index} 番" : $"「{name}」";

    // ------------------------------------------------------------ ノード

    /// <summary>シーンから辿れるノードだけを、glTF の番号の順に書く</summary>
    private void Nodes(G.Scene scene)
    {
        var seen = new HashSet<int>();
        var reachable = new List<G.Node>();
        void Visit(G.Node n)
        {
            if (!seen.Add(n.LogicalIndex)) return;
            reachable.Add(n);
            foreach (var c in n.VisualChildren) Visit(c);
        }
        foreach (var root in scene.VisualChildren) Visit(root);
        if (reachable.Count == 0) throw new ConvertException("シーンにノードがありません");
        reachable.Sort((x, y) => x.LogicalIndex.CompareTo(y.LogicalIndex));
        var dropped = model.LogicalNodes.Count - reachable.Count;
        if (dropped > 0) Warn($"シーンから辿れないノード {dropped} 個を落としました");

        nodes = reachable;
        for (var i = 0; i < nodes.Count; i++) nodeMap[nodes[i].LogicalIndex] = i;
        parents = new int[nodes.Count];
        for (var i = 0; i < parents.Length; i++) parents[i] = -1;
        foreach (var n in nodes)
        {
            var k = new K.Node(string.IsNullOrEmpty(n.Name) ? $"node{n.LogicalIndex}" : n.Name);
            var (s, r, t) = Transform(n);
            k.Scale = s;
            k.Rotation = r;
            k.Translation = t;
            avatar.Nodes.Add(k);
        }
        for (var i = 0; i < nodes.Count; i++)
        {
            foreach (var c in nodes[i].VisualChildren)
            {
                var child = nodeMap[c.LogicalIndex];
                avatar.Nodes[i].Children.Add(child);
                parents[child] = i;
            }
        }
    }

    /// <summary>ノードの姿勢。matrix で書かれていれば位置・回転・拡縮に分ける</summary>
    private static (Vector3 S, Quaternion R, Vector3 T) Transform(G.Node n)
    {
        var local = n.LocalTransform;
        if (!local.IsMatrix) return (local.Scale, local.Rotation, local.Translation);
        if (!Matrix4x4.Decompose(n.LocalMatrix, out var s, out var r, out var t))
        {
            throw new ConvertException($"ノード{Label(n.Name, "ノード", n.LogicalIndex)}の matrix を位置・回転・拡縮に分けられません");
        }
        return (s, Quaternion.Normalize(r), t);
    }

    /// <summary>初期姿勢での各ノードの世界の行列（System.Numerics の並び。親の行列を右から掛ける）</summary>
    private Matrix4x4 World(int node)
    {
        if (worlds == null)
        {
            worlds = new Matrix4x4[avatar.Nodes.Count];
            var done = new bool[worlds.Length];
            Matrix4x4 Compute(int i)
            {
                if (done[i]) return worlds[i];
                var n = avatar.Nodes[i];
                var local = Matrix4x4.CreateScale(n.Scale) * Matrix4x4.CreateFromQuaternion(n.Rotation) * Matrix4x4.CreateTranslation(n.Translation);
                worlds[i] = parents[i] < 0 ? local : local * Compute(parents[i]);
                done[i] = true;
                return worlds[i];
            }
            for (var i = 0; i < worlds.Length; i++) Compute(i);
        }
        return worlds[node];
    }

    // ------------------------------------------------------------ マテリアルと画像

    /// <summary>マテリアルは glTF の並びのまま、すべて書く（番号を変えないため）</summary>
    private void Materials()
    {
        foreach (var m in model.LogicalMaterials)
        {
            var name = string.IsNullOrEmpty(m.Name) ? $"material{m.LogicalIndex}" : m.Name;
            var k = new K.Material(name)
            {
                Shading = m.Unlit ? K.Shading.Unlit : K.Shading.Toon,
                DoubleSided = m.DoubleSided,
                AlphaMode = m.Alpha switch
                {
                    G.AlphaMode.MASK => K.AlphaMode.Mask,
                    G.AlphaMode.BLEND => K.AlphaMode.Blend,
                    _ => K.AlphaMode.Opaque,
                },
                AlphaCutoff = Math.Max(0f, m.AlphaCutoff),
            };
            if (m.FindChannel("BaseColor") is G.MaterialChannel baseColor)
            {
                var c = Clamp01($"マテリアル「{name}」の基本の色", baseColor.Color);
                k.BaseColor = c;
                if (baseColor.Texture != null)
                {
                    if (baseColor.TextureCoordinate != 0) Warn($"マテリアル「{name}」のテクスチャは 2 つ目の UV を使っていますが、1 つ目の UV として扱います");
                    var transform = baseColor.TextureTransform;
                    if (transform != null && (transform.Offset != Vector2.Zero || transform.Scale != Vector2.One || transform.Rotation != 0f))
                    {
                        uvTransforms[m.LogicalIndex] = transform;
                    }
                    var image = ImageOf(baseColor.Texture, name);
                    if (image >= 0)
                    {
                        k.Image = image;
                        k.Sampler = SamplerOf(baseColor.TextureSampler ?? baseColor.Texture.Sampler);
                    }
                }
            }
            var mtoon = vrm != null && vrm.MToon.ContainsKey(m.LogicalIndex);
            if (m.FindChannel("Emissive") is G.MaterialChannel emissive)
            {
                var c = Clamp01($"マテリアル「{name}」の発光の色", new Vector4(emissive.Color.X, emissive.Color.Y, emissive.Color.Z, 0f));
                k.Emissive = new Vector3(c.X, c.Y, c.Z);
                if (emissive.Texture != null && k.Emissive != Vector3.Zero) EmissiveTexture(k, m, emissive, name, mtoon);
            }
            if (vrm != null && vrm.MToon.TryGetValue(m.LogicalIndex, out var shade))
            {
                var baseImage = m.FindChannel("BaseColor") is G.MaterialChannel b && b.Texture?.PrimaryImage != null ? b.Texture.PrimaryImage.LogicalIndex : -1;
                MToon(k, shade, baseImage);
            }
            avatar.Materials.Add(k);
        }
    }

    /// <summary>
    /// MToon の影を Keshin の影にする。MToon は KHR_materials_unlit を一緒に持つが、トゥーンとして描く。
    /// Keshin の影は「元の色 × 影の色」なので、MToon の影（影の色 × 影のテクスチャ）を基本の色で割って影の色にする。
    /// 影のテクスチャが基本のテクスチャと違えば（無ければ）、影の側のテクスチャとして持たせる（<see cref="ShadeTexture"/>）
    /// </summary>
    private void MToon(K.Material k, Vrm.Shade shade, int baseImage)
    {
        k.Shading = K.Shading.Toon;
        float Ratio(float s, float b) => b > 0f ? s / b : 0f;
        var ratio = new Vector3(Ratio(shade.Color.X, k.BaseColor.X), Ratio(shade.Color.Y, k.BaseColor.Y), Ratio(shade.Color.Z, k.BaseColor.Z));
        var clamped = Vector3.Clamp(ratio, Vector3.Zero, Vector3.One);
        if (clamped != ratio) Warn($"マテリアル「{k.Name}」の MToon の影の色が基本の色より明るいので、基本の色と同じまでにしました");
        k.ShadeColor = clamped;
        k.ShadeBorder = shade.Border;
        k.ShadeBlur = shade.Blur;
        k.ShadeStrength = 1f;
        if (shade.Image != baseImage) ShadeTexture(k, shade);
        if (shade.OutOfRange) Warn($"マテリアル「{k.Name}」の MToon の影の境目が範囲をはみ出すので、真裏か真正面に近いところの明るさが少し違います");
    }

    /// <summary>
    /// MToon の影のテクスチャが基本のテクスチャと違う時、影の側でそのテクスチャ（無ければ白）を使う。
    /// Mod は影の色を「影の色の比 × 影のテクスチャ ÷ 基本のテクスチャ」にするので、影は MToon と同じ「影の色 × 影のテクスチャ」になる。
    /// MToon はどのテクスチャも基本のテクスチャの拡大・ずらしで読むので、UV はそのまま使える
    /// </summary>
    private void ShadeTexture(K.Material k, Vrm.Shade shade)
    {
        if (shade.Texture < 0)
        {
            k.ShadeImage = WhiteImage();
            return;
        }
        var texture = model.LogicalTextures[shade.Texture];
        var image = ImageOf(texture, k.Name);
        if (image < 0)
        {
            Warn($"マテリアル「{k.Name}」の MToon の影のテクスチャが読めないので、影の色だけを、基本の色に対する比で写しました");
            return;
        }
        k.ShadeImage = image;
        k.ShadeSampler = SamplerOf(texture.Sampler);
    }

    /// <summary>
    /// 発光のテクスチャ（発光の色に掛ける）。UV は基本のテクスチャの拡大・ずらしで焼いてあるので、拡大・ずらしが基本のテクスチャと同じ時だけ使える
    /// （MToon はどのテクスチャも基本のテクスチャの拡大・ずらしで読むので、いつでも使える）。使えない時は、光りすぎないように発光を入れない
    /// </summary>
    private void EmissiveTexture(K.Material k, G.Material m, G.MaterialChannel emissive, string name, bool mtoon)
    {
        if (emissive.TextureCoordinate != 0) Warn($"マテリアル「{name}」の発光のテクスチャは 2 つ目の UV を使っていますが、1 つ目の UV として扱います");
        var baseTransform = m.FindChannel("BaseColor") is G.MaterialChannel b && b.Texture != null ? b.TextureTransform : null;
        if (!mtoon && !SameTransform(emissive.TextureTransform, baseTransform))
        {
            Warn($"マテリアル「{name}」の発光は、テクスチャの拡大・ずらしが基本のテクスチャと違うので入れませんでした");
            k.Emissive = Vector3.Zero;
            return;
        }
        var image = ImageOf(emissive.Texture, name);
        if (image < 0)
        {
            Warn($"マテリアル「{name}」の発光は、テクスチャが読めないので入れませんでした");
            k.Emissive = Vector3.Zero;
            return;
        }
        k.EmissiveImage = image;
        k.EmissiveSampler = SamplerOf(emissive.TextureSampler ?? emissive.Texture.Sampler);
    }

    private static bool SameTransform(G.TextureTransform? a, G.TextureTransform? b)
    {
        static (Vector2, Vector2, float) Of(G.TextureTransform? t) => t == null ? (Vector2.Zero, Vector2.One, 0f) : (t.Offset, t.Scale, t.Rotation);
        return Of(a) == Of(b);
    }

    /// <summary>1×1 の白い画像（影のテクスチャが無い MToon の、影の側のテクスチャ）。初めてなら足す</summary>
    private int WhiteImage()
    {
        if (whiteImage < 0)
        {
            var png = new SkiaImageCodec().EncodePng(new Keshin.Format.Images.RgbaImage(1, 1, new byte[] { 255, 255, 255, 255 }));
            avatar.Images.Add(new K.Image(K.ImageFormat.Png, png, 1, 1));
            whiteImage = avatar.Images.Count - 1;
        }
        return whiteImage;
    }

    private Vector4 Clamp01(string what, Vector4 v)
    {
        var c = Vector4.Clamp(v, Vector4.Zero, Vector4.One);
        if (c != v) Warn($"{what}を 0～1 に収めました");
        return c;
    }

    /// <summary>テクスチャの画像の番号。PNG・JPEG でなければ代わりの画像を探し、無ければ -1（テクスチャなし）</summary>
    private int ImageOf(G.Texture texture, string material)
    {
        foreach (var img in new[] { texture.PrimaryImage, texture.FallbackImage })
        {
            if (img == null) continue;
            if (imageMap.TryGetValue(img.LogicalIndex, out var known)) return known;
            var content = img.Content;
            if (!content.IsPng && !content.IsJpg) continue;
            var bytes = content.Content.ToArray();
            var png = content.IsPng;
            var size = png ? ImageInfo.PngSize(bytes) : ImageInfo.JpegSize(bytes);
            if (size == null)
            {
                Warn($"画像{Label(img.Name, "画像", img.LogicalIndex)}の見出しが読めないので使いません");
                continue;
            }
            avatar.Images.Add(new K.Image(png ? K.ImageFormat.Png : K.ImageFormat.Jpeg, bytes, size.Value.Width, size.Value.Height));
            imageMap[img.LogicalIndex] = avatar.Images.Count - 1;
            return avatar.Images.Count - 1;
        }
        Warn($"マテリアル「{material}」のテクスチャは PNG でも JPEG でもないので使いません");
        return -1;
    }

    private static K.Sampler SamplerOf(G.TextureSampler? s)
    {
        if (s == null) return K.Sampler.Default;
        int? Filter(int v, params int[] allowed) => Array.IndexOf(allowed, v) >= 0 ? v : (int?)null;
        int Wrap(int v) => v == K.Sampler.ClampToEdge || v == K.Sampler.MirroredRepeat ? v : K.Sampler.Repeat;
        var sampler = new K.Sampler(
            Filter((int)s.MagFilter, 9728, 9729),
            Filter((int)s.MinFilter, 9728, 9729, 9984, 9985, 9986, 9987),
            Wrap((int)s.WrapS),
            Wrap((int)s.WrapT));
        return sampler.IsDefault ? K.Sampler.Default : sampler;
    }

    // ------------------------------------------------------------ メッシュ

    private void Meshes()
    {
        var skinWithoutMesh = new List<string>();
        for (var i = 0; i < nodes.Count; i++)
        {
            var gNode = nodes[i];
            var gMesh = gNode.Mesh;
            if (gMesh == null)
            {
                if (gNode.Skin != null) skinWithoutMesh.Add(avatar.Nodes[i].Name);
                continue;
            }
            var label = Label(gMesh.Name, "メッシュ", gMesh.LogicalIndex);
            if (!usedMeshes.Add(gMesh.LogicalIndex)) Warn($"メッシュ{label}を複数のノードが使っているので、ノード「{avatar.Nodes[i].Name}」の分を複製しました");
            var skin = gNode.Skin != null ? SkinOf(gNode.Skin) : -1;
            var mesh = Mesh(gMesh, gNode, label, skin);
            if (mesh == null) continue;
            avatar.Meshes.Add(mesh);
            avatar.Nodes[i].Mesh = avatar.Meshes.Count - 1;
            avatar.Nodes[i].Skin = skin;
        }
        if (skinWithoutMesh.Count > 0)
        {
            var shown = string.Join("、", skinWithoutMesh.Take(5).Select(n => $"「{n}」"));
            Warn($"スキンがあるのにメッシュのないノード {skinWithoutMesh.Count} 個は、スキンを使いません（{shown}{(skinWithoutMesh.Count > 5 ? " など" : "")}）");
        }
        if (uvTransforms.Count > 0) Warn($"テクスチャの変換（KHR_texture_transform）を UV に焼き込みました（マテリアル {uvTransforms.Count} 個）");
    }

    private int SkinOf(G.Skin gSkin)
    {
        if (skinMap.TryGetValue(gSkin.LogicalIndex, out var known)) return known;
        var label = Label(gSkin.Name, "スキン", gSkin.LogicalIndex);
        var hasMatrices = gSkin.GetInverseBindMatricesAccessor() != null;
        var skin = new K.Skin();
        for (var j = 0; j < gSkin.JointsCount; j++)
        {
            var (joint, inverseBind) = gSkin.GetJoint(j);
            if (!nodeMap.TryGetValue(joint.LogicalIndex, out var node))
            {
                throw new ConvertException($"スキン{label}の骨{Label(joint.Name, "ノード", joint.LogicalIndex)}がシーンから辿れません");
            }
            skin.Joints.Add(node);
            if (hasMatrices)
            {
                skin.InverseBindMatrices.Add(inverseBind);
            }
            else
            {
                Matrix4x4.Invert(World(node), out var inverse);
                skin.InverseBindMatrices.Add(inverse);
            }
        }
        if (!hasMatrices) Warn($"スキン{label}に逆バインド行列がないので、初期姿勢から作りました");
        avatar.Skins.Add(skin);
        skinMap[gSkin.LogicalIndex] = avatar.Skins.Count - 1;
        return avatar.Skins.Count - 1;
    }

    private K.Mesh? Mesh(G.Mesh gMesh, G.Node gNode, string label, int skin)
    {
        var targetCount = gMesh.Primitives.Count > 0 ? gMesh.Primitives[0].MorphTargetsCount : 0;
        if (gMesh.Primitives.Any(p => p.MorphTargetsCount != targetCount)) throw new ConvertException($"メッシュ{label}のプリミティブごとにシェイプキーの数が違います");
        var jointCount = skin >= 0 ? avatar.Skins[skin].Joints.Count : 0;
        var mesh = new K.Mesh();
        foreach (var p in gMesh.Primitives)
        {
            var prim = Primitive(p, label, skin >= 0, jointCount, targetCount);
            if (prim != null) mesh.Primitives.Add(prim);
        }
        if (mesh.Primitives.Count == 0)
        {
            Warn($"メッシュ{label}に三角形がないので落としました");
            return null;
        }
        mesh.MorphNames.AddRange(TargetNames(gMesh, targetCount));
        var weights = gNode.MorphWeights != null && gNode.MorphWeights.Count == targetCount ? gNode.MorphWeights : gMesh.MorphWeights;
        if (weights != null && weights.Count == targetCount && weights.Any(w => w != 0f))
        {
            foreach (var w in weights) mesh.MorphWeights.Add(Math.Clamp(w, 0f, 1f));
            if (weights.Any(w => w < 0f || w > 1f)) Warn($"メッシュ{label}のシェイプキーの最初の重みを 0～1 に収めました");
        }
        return mesh;
    }

    /// <summary>シェイプキーの名前。extras.targetNames が無いか空なら morph&lt;番号&gt;</summary>
    private static List<string> TargetNames(G.Mesh gMesh, int count)
    {
        var names = new List<string>();
        var array = gMesh.Extras is System.Text.Json.Nodes.JsonObject extras ? extras["targetNames"] as JsonArray : null;
        for (var k = 0; k < count; k++)
        {
            string? name = null;
            if (array != null && array.Count == count && array[k] is JsonValue v && v.TryGetValue<string>(out var s)) name = s;
            names.Add(string.IsNullOrEmpty(name) ? $"morph{k}" : name!);
        }
        return names;
    }

    private K.Primitive? Primitive(G.MeshPrimitive p, string label, bool skinned, int jointCount, int targetCount)
    {
        switch (p.DrawPrimitiveType)
        {
            case G.PrimitiveType.TRIANGLES:
            case G.PrimitiveType.TRIANGLE_STRIP:
            case G.PrimitiveType.TRIANGLE_FAN:
                break;
            default:
                Warn($"メッシュ{label}の {p.DrawPrimitiveType} のプリミティブは三角形ではないので落としました");
                return null;
        }
        var position = p.GetVertexAccessor("POSITION");
        if (position == null)
        {
            Warn($"メッシュ{label}に POSITION のないプリミティブがあるので落としました");
            return null;
        }
        var positions = position.AsVector3Array().ToArray();
        var n = positions.Length;
        var indices = new List<int>();
        foreach (var (a, b, c) in p.GetTriangleIndices())
        {
            indices.Add(a);
            indices.Add(b);
            indices.Add(c);
        }
        if (indices.Count == 0)
        {
            Warn($"メッシュ{label}に三角形のないプリミティブがあるので落としました");
            return null;
        }
        foreach (var key in p.VertexAccessors.Keys)
        {
            if (!KnownAttributes.Contains(key)) WarnOnce("attr:" + key, $"頂点の属性 {key} は使わないので落としました");
        }

        var prim = new K.Primitive
        {
            Material = p.Material?.LogicalIndex ?? -1,
            Positions = positions,
            Indices = indices.ToArray(),
        };
        prim.Normals = Vectors3(p, "NORMAL", n, label) ?? ComputeNormals(positions, prim.Indices);
        prim.Uv0 = Vectors2(p, "TEXCOORD_0", n, label) ?? new Vector2[n];
        if (p.Material != null && uvTransforms.TryGetValue(p.Material.LogicalIndex, out var uvTransform)) prim.Uv0 = BakeUv(prim.Uv0, uvTransform);
        prim.Uv1 = Vectors2(p, "TEXCOORD_1", n, label);
        var colors = p.GetVertexAccessor("COLOR_0");
        if (colors != null)
        {
            prim.Colors = colors.AsColorArray(1f).ToArray();
            if (prim.Colors.Length != n) throw new ConvertException($"メッシュ{label}の COLOR_0 の数が頂点数と違います");
        }
        if (skinned)
        {
            SkinWeights(p, prim, n, jointCount, label);
        }
        else if (p.GetVertexAccessor("JOINTS_0") != null)
        {
            Warn($"メッシュ{label}はスキンがないので、骨の重みを落としました");
        }
        for (var k = 0; k < targetCount; k++)
        {
            var target = p.GetMorphTargetAccessors(k);
            var dp = target.TryGetValue("POSITION", out var pa) ? pa.AsVector3Array().ToArray() : new Vector3[n];
            var dn = target.TryGetValue("NORMAL", out var na) ? na.AsVector3Array().ToArray() : null;
            if (dp.Length != n || (dn != null && dn.Length != n)) throw new ConvertException($"メッシュ{label}のシェイプキー {k} 番の頂点数がメッシュと違います");
            foreach (var key in target.Keys)
            {
                if (key != "POSITION" && key != "NORMAL") WarnOnce("morph:" + key, $"シェイプキーの {key} は使わないので落としました");
            }
            prim.Morphs.Add(new K.MorphTarget(dp, dn));
        }
        KeepUsedVertices(prim);
        return prim;
    }

    /// <summary>
    /// 三角形が使う頂点だけを元の順に残す。glTF では 1 つのメッシュのプリミティブが頂点を共有することがあり（UniVRM の VRM など）、
    /// そのまま写すと、どのプリミティブもメッシュ全部の頂点とそのシェイプキーの差分を持ってしまう。使わない頂点は描かれないので、見た目は変わらない
    /// </summary>
    private static void KeepUsedVertices(K.Primitive prim)
    {
        var n = prim.Positions.Length;
        var map = new int[n];
        foreach (var i in prim.Indices)
        {
            if (i < 0 || i >= n) return; // 範囲外の番号は書き出しのときに知らせる
            map[i] = 1;
        }
        var count = 0;
        for (var v = 0; v < n; v++) map[v] = map[v] != 0 ? count++ : -1;
        if (count == n) return;
        T[] Pick<T>(T[] a, int per = 1)
        {
            var o = new T[count * per];
            for (var v = 0; v < n; v++)
            {
                if (map[v] >= 0) Array.Copy(a, v * per, o, map[v] * per, per);
            }
            return o;
        }
        prim.Positions = Pick(prim.Positions);
        prim.Normals = Pick(prim.Normals);
        prim.Uv0 = Pick(prim.Uv0);
        if (prim.Uv1 != null) prim.Uv1 = Pick(prim.Uv1);
        if (prim.Colors != null) prim.Colors = Pick(prim.Colors);
        if (prim.Tangents != null) prim.Tangents = Pick(prim.Tangents);
        if (prim.Joints != null) prim.Joints = Pick(prim.Joints, 4);
        if (prim.Weights != null) prim.Weights = Pick(prim.Weights, 4);
        for (var k = 0; k < prim.Morphs.Count; k++)
        {
            var t = prim.Morphs[k];
            prim.Morphs[k] = new K.MorphTarget(Pick(t.Positions), t.Normals == null ? null : Pick(t.Normals), t.Tangents == null ? null : Pick(t.Tangents));
        }
        prim.Indices = prim.Indices.Select(i => map[i]).ToArray();
    }

    private static Vector3[]? Vectors3(G.MeshPrimitive p, string key, int n, string label)
    {
        var a = p.GetVertexAccessor(key);
        if (a == null) return null;
        var v = a.AsVector3Array().ToArray();
        if (v.Length != n) throw new ConvertException($"メッシュ{label}の {key} の数が頂点数と違います");
        return v;
    }

    /// <summary>
    /// KHR_texture_transform を UV に焼き込む。拡張の決まりどおり、平行移動・回転・拡縮の順に掛けた行列を (u, v, 1) に掛ける
    /// （u' = ox + cos·sx·u + sin·sy·v、v' = oy − sin·sx·u + cos·sy·v）
    /// </summary>
    public static Vector2[] BakeUv(Vector2[] uv, G.TextureTransform t)
    {
        var cos = MathF.Cos(t.Rotation);
        var sin = MathF.Sin(t.Rotation);
        var result = new Vector2[uv.Length];
        for (var i = 0; i < uv.Length; i++)
        {
            var u = uv[i].X * t.Scale.X;
            var v = uv[i].Y * t.Scale.Y;
            result[i] = new Vector2(t.Offset.X + cos * u + sin * v, t.Offset.Y - sin * u + cos * v);
        }
        return result;
    }

    private static Vector2[]? Vectors2(G.MeshPrimitive p, string key, int n, string label)
    {
        var a = p.GetVertexAccessor(key);
        if (a == null) return null;
        var v = a.AsVector2Array().ToArray();
        if (v.Length != n) throw new ConvertException($"メッシュ{label}の {key} の数が頂点数と違います");
        return v;
    }

    /// <summary>面の向きと広さで重みを付けた頂点の法線</summary>
    public static Vector3[] ComputeNormals(Vector3[] positions, int[] indices)
    {
        var normals = new Vector3[positions.Length];
        for (var i = 0; i + 2 < indices.Length; i += 3)
        {
            var a = indices[i];
            var b = indices[i + 1];
            var c = indices[i + 2];
            if (a >= positions.Length || b >= positions.Length || c >= positions.Length) continue;
            var face = Vector3.Cross(positions[b] - positions[a], positions[c] - positions[a]);
            normals[a] += face;
            normals[b] += face;
            normals[c] += face;
        }
        for (var i = 0; i < normals.Length; i++)
        {
            normals[i] = normals[i].LengthSquared() > 0f ? Vector3.Normalize(normals[i]) : Vector3.UnitY;
        }
        return normals;
    }

    /// <summary>骨の番号と重み。JOINTS_1・WEIGHTS_1 があれば、重い順に 4 本へまとめる</summary>
    private void SkinWeights(G.MeshPrimitive p, K.Primitive prim, int n, int jointCount, string label)
    {
        var j0 = p.GetVertexAccessor("JOINTS_0");
        var w0 = p.GetVertexAccessor("WEIGHTS_0");
        prim.Joints = new int[n * 4];
        prim.Weights = new float[n * 4];
        if (j0 == null || w0 == null)
        {
            Warn($"メッシュ{label}はスキンがあるのに骨の重みがないので、すべて 1 本目の骨に付けました");
            for (var v = 0; v < n; v++) prim.Weights[v * 4] = 1f;
            return;
        }
        var joints = new List<IList<Vector4>> { j0.AsVector4Array() };
        var weights = new List<IList<Vector4>> { w0.AsVector4Array() };
        var j1 = p.GetVertexAccessor("JOINTS_1");
        var w1 = p.GetVertexAccessor("WEIGHTS_1");
        if (j1 != null && w1 != null)
        {
            joints.Add(j1.AsVector4Array());
            weights.Add(w1.AsVector4Array());
        }
        if (joints.Any(a => a.Count != n) || weights.Any(a => a.Count != n)) throw new ConvertException($"メッシュ{label}の骨の番号か重みの数が頂点数と違います");

        var merged = 0;
        var sum = new Dictionary<int, float>();
        for (var v = 0; v < n; v++)
        {
            sum.Clear();
            for (var set = 0; set < joints.Count; set++)
            {
                var jv = joints[set][v];
                var wv = weights[set][v];
                Add((int)jv.X, wv.X);
                Add((int)jv.Y, wv.Y);
                Add((int)jv.Z, wv.Z);
                Add((int)jv.W, wv.W);
            }
            var top = sum.Where(kv => kv.Value > 0f).OrderByDescending(kv => kv.Value).ThenBy(kv => kv.Key).ToList();
            if (top.Count > 4) merged++;
            for (var k = 0; k < Math.Min(4, top.Count); k++)
            {
                if (top[k].Key < 0 || top[k].Key >= jointCount) throw new ConvertException($"メッシュ{label}の骨の番号 {top[k].Key} がスキンの骨の数 {jointCount} を超えています");
                prim.Joints[v * 4 + k] = top[k].Key;
                prim.Weights[v * 4 + k] = top[k].Value;
            }
        }
        if (merged > 0) Warn($"メッシュ{label}の骨の重みを、重い順に 4 本へまとめました（{merged} 頂点）");

        void Add(int joint, float weight)
        {
            if (!(weight > 0f)) return;
            sum[joint] = sum.TryGetValue(joint, out var w) ? w + weight : weight;
        }
    }

    /// <summary>
    /// VRM 0.x は −Z を向くので、Y 軸まわりに 180° 回して +Z 向きにする。親のノードは足さず、すべてのノードの姿勢・頂点（シェイプキーと接線も）・
    /// 逆バインド行列を、180° 回す行列 R で挟む（ノードは R·L·R⁻¹、頂点は R·v、逆バインド行列は R·M·R⁻¹）。R は X と Z の符号を変えるだけなので、面の向きは変わらない
    /// </summary>
    private void TurnAround()
    {
        static Vector3 Turn(Vector3 v) => new Vector3(-v.X, v.Y, -v.Z);
        static void TurnAll(Vector3[]? a)
        {
            if (a == null) return;
            for (var i = 0; i < a.Length; i++) a[i] = Turn(a[i]);
        }
        foreach (var n in avatar.Nodes)
        {
            n.Translation = Turn(n.Translation);
            n.Rotation = new Quaternion(-n.Rotation.X, n.Rotation.Y, -n.Rotation.Z, n.Rotation.W);
        }
        foreach (var mesh in avatar.Meshes)
        {
            foreach (var p in mesh.Primitives)
            {
                TurnAll(p.Positions);
                TurnAll(p.Normals);
                if (p.Tangents != null)
                {
                    for (var i = 0; i < p.Tangents.Length; i++) p.Tangents[i] = new Vector4(-p.Tangents[i].X, p.Tangents[i].Y, -p.Tangents[i].Z, p.Tangents[i].W);
                }
                foreach (var t in p.Morphs)
                {
                    TurnAll(t.Positions);
                    TurnAll(t.Normals);
                    TurnAll(t.Tangents);
                }
            }
        }
        foreach (var skin in avatar.Skins)
        {
            for (var j = 0; j < skin.InverseBindMatrices.Count; j++)
            {
                var m = skin.InverseBindMatrices[j];
                // R·M·R⁻¹（R = diag(−1, 1, −1, 1)）は、行と列の符号の積を掛けることになる
                skin.InverseBindMatrices[j] = new Matrix4x4(
                    m.M11, -m.M12, m.M13, -m.M14,
                    -m.M21, m.M22, -m.M23, m.M24,
                    m.M31, -m.M32, m.M33, -m.M34,
                    -m.M41, m.M42, -m.M43, m.M44);
            }
        }
        worlds = null;
    }

    // ------------------------------------------------------------ 揺れもの（VRM のスプリングボーン）

    /// <summary>VRM 0.x の末端に足す仮の先の長さ（m。UniVRM 0.x と同じ）</summary>
    private const float VirtualTail = 0.07f;

    /// <summary>VRM のスプリングボーンの 1 つの鎖に入れられる関節の数（仕様の上限）</summary>
    private const int MaxVrmJoints = 256;

    /// <summary>
    /// VRM のスプリングボーンを、ノードを Keshin の番号に直して入れる（設計書「VRM の揺れもの（スプリングボーン）の計算」）。0.x は向きを回したので、コライダーの位置と重力の向きも回す。
    /// 0.x の鎖は UniVRM 0.x と同じく、根元の骨から下のすべての骨を関節にし、先は最初の子（無ければ、親からの向きに 7 cm 伸ばした仮の先）。
    /// 2 番目からの子はそこから新しい鎖にする。決まりに合わない鎖（関節が子孫の順に並んでいない・ほかの関節と重なる・多すぎる）は入れずに警告する
    /// </summary>
    private void VrmSprings()
    {
        if (vrm == null || vrm.Springs.Count == 0) return;
        var turn = vrm.Version == 0;
        Vector3 Turn(Vector3 p) => turn ? new Vector3(-p.X, p.Y, -p.Z) : p;
        int Map(int gltf) => gltf >= 0 && nodeMap.TryGetValue(gltf, out var k) ? k : -1;

        var colliderMap = new int[vrm.SpringColliders.Count];
        for (var i = 0; i < vrm.SpringColliders.Count; i++)
        {
            var c = vrm.SpringColliders[i];
            var node = Map(c.Node);
            colliderMap[i] = -1;
            if (node < 0)
            {
                Warn($"VRM の揺れもののコライダー {i} 番は、形かノードが読めないので入れません");
                continue;
            }
            colliderMap[i] = avatar.Springs.VrmColliders.Count;
            avatar.Springs.VrmColliders.Add(new K.VrmCollider(node, c.Capsule ? K.VrmColliderShape.Capsule : K.VrmColliderShape.Sphere)
            {
                Offset = Turn(c.Offset),
                Tail = Turn(c.Tail),
                Radius = MathF.Max(c.Radius, 0f),
            });
        }
        List<int> CollidersOf(Vrm.SpringChain s)
        {
            var list = new List<int>();
            foreach (var g in s.ColliderGroups)
            {
                if (g < 0 || g >= vrm.SpringColliderGroups.Count) continue;
                foreach (var c in vrm.SpringColliderGroups[g])
                {
                    if (c >= 0 && c < colliderMap.Length && colliderMap[c] >= 0 && !list.Contains(colliderMap[c])) list.Add(colliderMap[c]);
                }
            }
            return list;
        }
        bool Below(int ancestor, int node)
        {
            for (var n = parents[node]; n >= 0; n = parents[n]) if (n == ancestor) return true;
            return false;
        }
        K.VrmJoint JointOf(int node, Vrm.SpringJoint j) => new K.VrmJoint(node)
        {
            HitRadius = MathF.Max(j.HitRadius, 0f),
            Stiffness = MathF.Max(j.Stiffness, 0f),
            GravityPower = MathF.Max(j.GravityPower, 0f),
            GravityDir = Turn(j.GravityDir),
            DragForce = Math.Clamp(j.DragForce, 0f, 1f),
        };
        var used = new HashSet<int>();
        void Add(string name, int center, List<K.VrmJoint> joints, List<int> colliders)
        {
            var label = name.Length > 0 ? $"「{name}」" : $"{avatar.Springs.VrmSprings.Count} 番";
            if (joints.Count == 0 || (joints.Count == 1 && joints[0].Tail == null))
            {
                Warn($"VRM の揺れもの{label}は、回る関節が無いので入れません");
                return;
            }
            if (joints.Count > MaxVrmJoints)
            {
                Warn($"VRM の揺れもの{label}は、関節が多すぎるので入れません（{joints.Count} 個。{MaxVrmJoints} 個まで）");
                return;
            }
            for (var k = 1; k < joints.Count; k++)
            {
                if (Below(joints[k - 1].Node, joints[k].Node)) continue;
                Warn($"VRM の揺れもの{label}は、関節が親から子の順に並んでいないので入れません");
                return;
            }
            if (joints.Any(j => used.Contains(j.Node)) || joints.Select(j => j.Node).Distinct().Count() != joints.Count)
            {
                Warn($"VRM の揺れもの{label}は、関節がほかの関節と重なるので入れません");
                return;
            }
            if (center >= 0 && center != joints[0].Node && !Below(center, joints[0].Node))
            {
                Warn($"VRM の揺れもの{label}の center が最初の関節かその祖先ではないので、center を使いません");
                center = -1;
            }
            foreach (var j in joints) used.Add(j.Node);
            var spring = new K.VrmSpring(name) { Center = center };
            spring.Joints.AddRange(joints);
            spring.Colliders.AddRange(colliders);
            avatar.Springs.VrmSprings.Add(spring);
        }

        foreach (var s in vrm.Springs)
        {
            var center = Map(s.Center);
            if (s.Center >= 0 && center < 0) Warn($"VRM の揺れもの「{s.Name}」の center のノードが無いので、center を使いません");
            var colliders = CollidersOf(s);
            if (vrm.Version == 1)
            {
                var joints = new List<K.VrmJoint>();
                foreach (var j in s.Joints)
                {
                    var node = Map(j.Node);
                    if (node < 0) break;
                    joints.Add(JointOf(node, j));
                }
                if (joints.Count != s.Joints.Count)
                {
                    Warn($"VRM の揺れもの「{s.Name}」は、関節のノードが無いので入れません");
                    continue;
                }
                Add(s.Name, center, joints, colliders);
                continue;
            }
            // 0.x: 根元から最初の子をたどって 1 本の鎖にし、2 番目からの子は新しい鎖にする。
            // UniVRM 0.x の行きがけ順と同じく、深いところの枝から、同じ骨の枝は子の順に
            foreach (var r in s.Roots)
            {
                var root = Map(r);
                if (root < 0)
                {
                    Warn($"VRM の揺れもの「{s.Name}」の根元の骨（glTF のノード {r} 番）が無いので、その鎖を入れません");
                    continue;
                }
                var starts = new Stack<int>();
                starts.Push(root);
                while (starts.Count > 0)
                {
                    var n = starts.Pop();
                    var joints = new List<K.VrmJoint>();
                    var branches = new List<List<int>>();
                    while (true)
                    {
                        joints.Add(JointOf(n, s.Template));
                        var kids = avatar.Nodes[n].Children;
                        if (kids.Count == 0) break;
                        branches.Add(kids.Skip(1).ToList());
                        n = kids[0];
                    }
                    // 末端の仮の先: 親から末端への向きに 7 cm（世界の長さ）伸ばした所を、末端のノードの局所の位置にする
                    var leaf = joints[^1].Node;
                    if (parents[leaf] >= 0)
                    {
                        var at = World(leaf).Translation;
                        var dir = at - World(parents[leaf]).Translation;
                        if (dir.LengthSquared() > 1e-12f && Matrix4x4.Invert(World(leaf), out var inverse))
                        {
                            joints[^1].Tail = Vector3.Transform(at + Vector3.Normalize(dir) * VirtualTail, inverse);
                        }
                    }
                    Add((s.Name.Length > 0 ? s.Name : "secondary") + "/" + avatar.Nodes[joints[0].Node].Name, center, joints, colliders);
                    foreach (var b in branches)
                    {
                        for (var k = b.Count - 1; k >= 0; k--) starts.Push(b[k]);
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------ VRM の表情

    /// <summary>ActionMenu の表情に並べる VRM のプリセット（この順。カスタムの表情はこのあと、まばたきは最後）</summary>
    private static readonly string[] MenuPresets = { "happy", "angry", "sad", "relaxed", "surprised" };

    /// <summary>自動のまばたきの周期（秒）と、目を閉じていく・閉じた・開いた時刻</summary>
    private const float BlinkPeriod = 4f;
    private static readonly float[] BlinkTimes = { 3.82f, 3.9f, 3.98f };

    /// <summary>
    /// VRM の表情をギミックにする（設計書「CLI の読み込み（glTF・VRM）」）。
    /// 喜び・怒り・悲しみ・安らぎ・驚きとカスタムの表情、まばたきを ActionMenu の表情に並べる（表情ごとに、シェイプキーを決めた重みにするアニメーション）。
    /// まばたきの表情があれば、4 秒ごとにまばたきするレイヤーを足す。まばたきを止める表情（overrideBlink が block）は、まばたきのシェイプキーを 0 にする。
    /// 口の形（aa など）・視線・neutral は ActionMenu に出さない。色とテクスチャの変化は入れない
    /// </summary>
    private void VrmExpressions()
    {
        if (vrm == null || vrm.Expressions.Count == 0) return;
        var g = avatar.Gimmick;
        var unreadable = new HashSet<string>(StringComparer.Ordinal);

        // 表情のシェイプキーの重み（Keshin のノードとシェイプキーの番号ごと。同じシェイプキーを何度も指していれば足して 1 まで）
        Dictionary<(int Node, int Morph), float> Weights(Vrm.Expression e)
        {
            var weights = new Dictionary<(int Node, int Morph), float>();
            foreach (var (gNode, morph, weight) in e.Binds)
            {
                if (!nodeMap.TryGetValue(gNode, out var node) || avatar.Nodes[node].Mesh < 0 || morph < 0 || morph >= avatar.Meshes[avatar.Nodes[node].Mesh].MorphNames.Count)
                {
                    unreadable.Add(e.Name);
                    continue;
                }
                weights[(node, morph)] = Math.Min(1f, weights.GetValueOrDefault((node, morph)) + weight);
            }
            return weights;
        }

        K.Track Morph(int node, int morph, float[] keys) => new K.Track(K.TrackKind.Morph, node, keys) { Morph = morph };

        var blink = vrm.Expressions.FirstOrDefault(e => e.Preset == "blink") is Vrm.Expression b ? Weights(b) : new Dictionary<(int Node, int Morph), float>();
        var shown = vrm.Expressions.Where(e => Array.IndexOf(MenuPresets, e.Preset) >= 0).OrderBy(e => Array.IndexOf(MenuPresets, e.Preset))
            .Concat(vrm.Expressions.Where(e => e.Preset.Length == 0))
            .Concat(vrm.Expressions.Where(e => e.Preset == "blink"))
            .ToList();
        var empty = new List<string>();
        foreach (var e in shown)
        {
            if (g.Expressions.Count >= new Keshin.Format.KeshinLimits().MaxExpressions)
            {
                Warn($"VRM の表情が多いので、{g.Expressions.Count} 個目までを入れました");
                break;
            }
            var weights = e.Preset == "blink" ? blink : Weights(e);
            if (weights.Count == 0)
            {
                empty.Add(e.Name);
                continue;
            }
            var clip = new K.AnimClip("vrm.expression." + (e.Preset.Length > 0 ? e.Preset : e.Name), 0f);
            foreach (var kv in weights) clip.Tracks.Add(Morph(kv.Key.Node, kv.Key.Morph, new[] { 0f, kv.Value, 0f, 0f }));
            if (e.BlocksBlink)
            {
                foreach (var kv in blink) if (!weights.ContainsKey(kv.Key)) clip.Tracks.Add(Morph(kv.Key.Node, kv.Key.Morph, new[] { 0f, 0f, 0f, 0f }));
            }
            g.Clips.Add(clip);
            g.Expressions.Add(new K.Expression(e.Name) { Clip = g.Clips.Count - 1 });
        }

        if (blink.Count > 0)
        {
            var auto = new K.AnimClip("vrm.blink.auto", BlinkPeriod) { Loop = true };
            foreach (var kv in blink)
            {
                auto.Tracks.Add(Morph(kv.Key.Node, kv.Key.Morph, new[]
                {
                    0f, 0f, 0f, 0f,
                    BlinkTimes[0], 0f, 0f, 0f,
                    BlinkTimes[1], kv.Value, 0f, 0f,
                    BlinkTimes[2], 0f, 0f, 0f,
                    BlinkPeriod, 0f, 0f, 0f,
                }));
            }
            g.Clips.Add(auto);
            var layer = new K.AnimLayer("VRM blink");
            layer.States.Add(new K.AnimState("Blink") { Motion = new K.ClipMotion(g.Clips.Count - 1) });
            g.Layers.Add(layer);
        }

        if (unreadable.Count > 0) Warn($"VRM の表情（{string.Join("・", unreadable)}）に、無いノードかシェイプキーを指す指定があるので、そこは使いません");
        if (empty.Count > 0) Warn($"VRM の表情（{string.Join("・", empty)}）は、シェイプキーを動かさないので入れません");
        var materials = vrm.Expressions.Where(e => e.MaterialBinds > 0).Select(e => e.Name).ToList();
        if (materials.Count > 0) Warn($"VRM の表情（{string.Join("・", materials)}）の色とテクスチャの変化は入れません（シェイプキーだけを入れます）");
    }

    // ------------------------------------------------------------ VRM のコンストレイント

    /// <summary>
    /// VRM 1.0 のコンストレイント（VRMC_node_constraint）を、VRM の計算のまま解くコンストレイント（vrmRoll・vrmAim・vrmRotation）にする。
    /// 初期姿勢は Keshin のノードの初期姿勢（glTF のまま）を使うので、ここでは軸と weight と source だけを写す
    /// </summary>
    private void VrmConstraints()
    {
        if (vrm == null || vrm.Constraints.Count == 0) return;
        foreach (var c in vrm.Constraints)
        {
            if (!nodeMap.TryGetValue(c.Node, out var node) || !nodeMap.TryGetValue(c.Source, out var source))
            {
                Warn($"VRM のコンストレイント（ノード {c.Node} 番）は、ノードか source がシーンから辿れないので入れません");
                continue;
            }
            if (node == source)
            {
                Warn($"VRM のコンストレイント（ノード「{avatar.Nodes[node].Name}」）は、source が自分自身なので入れません");
                continue;
            }
            var type = c.Kind switch
            {
                "roll" => K.ConstraintType.VrmRoll,
                "aim" => K.ConstraintType.VrmAim,
                _ => K.ConstraintType.VrmRotation,
            };
            var k = new K.Constraint($"VRM {c.Kind} {avatar.Nodes[node].Name}", type, node) { Weight = c.Weight, VrmAxis = c.Axis };
            k.Sources.Add(new K.ConstraintSource(source, 1f));
            avatar.Constraints.Constraints.Add(k);
        }
    }

    // ------------------------------------------------------------ Humanoid と身長

    /// <summary>ノードの道筋（シーンの根からのノードの名前を / でつないだもの）</summary>
    private string[] Paths()
    {
        if (paths != null) return paths;
        var result = new string[avatar.Nodes.Count];
        string PathOf(int i) => result[i] ??= parents[i] < 0 ? avatar.Nodes[i].Name : PathOf(parents[i]) + "/" + avatar.Nodes[i].Name;
        for (var i = 0; i < result.Length; i++) PathOf(i);
        return paths = result;
    }

    /// <summary>
    /// 同じ名前の兄弟を区別した道筋。同じ名前の兄弟がいるノードだけ、名前のあとに同じ名前の兄弟の中での順番（0 から、glb の子の並び）を
    /// 「[番号]」で付ける（Unity の書き出しスクリプトの KeshinPaths と同じ決まり）
    /// </summary>
    private string[] IndexedPaths()
    {
        if (indexedPaths != null) return indexedPaths;
        var segment = new string[avatar.Nodes.Count];
        var roots = Enumerable.Range(0, avatar.Nodes.Count).Where(i => parents[i] < 0).ToList();
        for (var i = 0; i < avatar.Nodes.Count; i++)
        {
            var siblings = parents[i] < 0 ? roots : avatar.Nodes[parents[i]].Children;
            var name = avatar.Nodes[i].Name;
            var same = 0;
            var index = 0;
            foreach (var s in siblings)
            {
                if (avatar.Nodes[s].Name != name) continue;
                if (s == i) index = same;
                same++;
            }
            segment[i] = same > 1 ? $"{name}[{index}]" : name;
        }
        var result = new string[avatar.Nodes.Count];
        string PathOf(int i) => result[i] ??= parents[i] < 0 ? segment[i] : PathOf(parents[i]) + "/" + segment[i];
        for (var i = 0; i < result.Length; i++) PathOf(i);
        return indexedPaths = result;
    }

    /// <summary>
    /// 「/」を含めば道筋の末尾で、含まなければ名前で探す。当てはまるノードの番号をすべて返す。
    /// 道筋は、まず同じ名前の兄弟を区別した形（<see cref="IndexedPaths"/>）で探し、無ければ名前だけの形で探す
    /// </summary>
    private List<int> FindByPath(string value)
    {
        var byPath = value.Contains('/');
        var matches = new List<int>();
        if (value.Length == 0) return matches;
        foreach (var all in new[] { IndexedPaths(), Paths() })
        {
            for (var i = 0; i < avatar.Nodes.Count; i++)
            {
                var hit = byPath ? all[i] == value || all[i].EndsWith("/" + value, StringComparison.Ordinal) : avatar.Nodes[i].Name == value;
                if (hit) matches.Add(i);
            }
            if (matches.Count > 0 || !byPath) break;
        }
        return matches;
    }

    private void Humanoid()
    {
        if (options.Humanoid == null && vrm != null)
        {
            VrmHumanoid(vrm);
            return;
        }
        if (options.Humanoid == null) throw new ConvertException("Humanoid の骨の対応がありません。--humanoid で対応表（骨の名前からノードの名前へ）を渡してください");
        var unknown = new List<string>();
        foreach (var kv in options.Humanoid)
        {
            if (!K.HumanBones.TryParse(kv.Key, out var bone))
            {
                unknown.Add(kv.Key);
                continue;
            }
            var matches = FindByPath(kv.Value);
            if (matches.Count == 0) throw new ConvertException($"対応表の {kv.Key} のノード「{kv.Value}」が見つかりません");
            if (matches.Count > 1)
            {
                var where = string.Join("、", matches.Take(3).Select(i => $"「{Paths()[i]}」"));
                throw new ConvertException($"対応表の {kv.Key} のノード「{kv.Value}」に当てはまるノードが {matches.Count} 個あります（{where}）。親の名前から「親/ノード」のように書くと区別できます");
            }
            avatar.Humanoid[bone] = matches[0];
        }
        if (unknown.Count > 0)
        {
            Warn($"対応表の骨のうち、Keshin で使わない {unknown.Count} 個は使いません（{string.Join("、", unknown.Take(5))}{(unknown.Count > 5 ? " など" : "")}）");
        }
    }

    /// <summary>VRM の骨の対応（glTF のノードの番号）を使う</summary>
    private void VrmHumanoid(Vrm v)
    {
        var unknown = new List<string>();
        foreach (var kv in v.HumanBones)
        {
            if (!K.HumanBones.TryParse(kv.Key, out var bone))
            {
                unknown.Add(kv.Key);
                continue;
            }
            if (!nodeMap.TryGetValue(kv.Value, out var node))
            {
                Warn($"VRM の骨 {kv.Key} のノード {kv.Value} 番がシーンから辿れないので使いません");
                continue;
            }
            avatar.Humanoid[bone] = node;
        }
        if (unknown.Count > 0)
        {
            Warn($"VRM の骨のうち、Keshin で使わない {unknown.Count} 個は使いません（{string.Join("、", unknown.Take(5))}{(unknown.Count > 5 ? " など" : "")}）");
        }
    }

    /// <summary>初期姿勢でのメッシュの高さ（頂点の Y の最大 − 最小）</summary>
    private float MeshHeight()
    {
        var height = K.AvatarGeometry.RestHeight(avatar);
        if (!(height > 0f)) throw new ConvertException("初期姿勢でのメッシュの高さが 0 なので、基準身長を決められません。--height で渡してください");
        return height;
    }
}
