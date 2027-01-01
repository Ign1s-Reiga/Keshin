using System.Globalization;
using System.Reflection;
using Keshin.Format;
using Keshin.Format.Writing;

namespace Keshin.Cli;

/// <summary>glTF を `.keshin` に変換するコマンド</summary>
public static class Program
{
    public const string Usage =
        "使い方: keshin <入力.glb|.gltf> [-o <出力.keshin>] --humanoid <対応表.json>\n" +
        "       keshin <入力.vrm> [-o <出力.keshin>]\n" +
        "          [--springs <springs-unity.json>] [--constraints <constraints-unity.json>]\n" +
        "          [--name <表示名>] [--author <作者>] [--license-confirmed] [--height <m>] [--jpeg] [--over-limits]\n" +
        "  -o, --output         出力先。省くと入力の拡張子を .keshin にしたもの\n" +
        "  --humanoid           Humanoid の骨の名前（hips など）からノードの名前への対応表（JSON）。VRM なら省いてよい（VRM の対応を使う）\n" +
        "  --springs            PhysBone とコライダーを Unity の値のまま書いた JSON（VRChat のアバターは Unity アドオンで書き出せば入る）\n" +
        "  --constraints        コンストレイント（Position・Rotation・Parent など）を Unity の値のまま書いた JSON\n" +
        "  --name               表示名。省くと VRM の名前、無ければ入力のファイル名\n" +
        "  --author             作者。省くと VRM の作者\n" +
        "  --license-confirmed  元アバターの利用規約を確認したと申告する\n" +
        "  --height             基準身長（m）。省くと初期姿勢でのメッシュの高さ\n" +
        "  --jpeg               テクスチャをすべて JPEG にする（透明度は別の PNG）。省くと PNG（縮めない画像は元のまま）\n" +
        "  --over-limits        数や大きさの上限を超えても書き出す（警告にする）。受け取る側で上限を上げないと読めない";

    public static int Main(string[] args) => Run(args, Console.Out, Console.Error);

    /// <summary>このツールの版（リリースではタグの版。組み立てのときに付くコミットの印は除く）</summary>
    public static string ToolVersion
    {
        get
        {
            var v = typeof(Program).Assembly.GetCustomAttribute<AssemblyInformationalVersionAttribute>()?.InformationalVersion ?? "";
            var plus = v.IndexOf('+');
            return plus >= 0 ? v.Substring(0, plus) : v;
        }
    }

    /// <summary>変換する。戻り値は 0 が成功、1 が変換の失敗、2 が引数の誤り</summary>
    public static int Run(string[] args, TextWriter output, TextWriter error)
    {
        Options o;
        try
        {
            o = Options.Parse(args);
        }
        catch (ArgumentException e)
        {
            error.WriteLine(e.Message);
            error.WriteLine(Usage);
            return 2;
        }
        if (o.Help)
        {
            output.WriteLine($"keshin {ToolVersion}（.keshin 形式の版 {KeshinFormat.Version}）");
            output.WriteLine(Usage);
            return 0;
        }

        GltfImporter? importer = null;
        try
        {
            var import = new ImportOptions
            {
                Name = o.Name,
                FallbackName = Path.GetFileNameWithoutExtension(o.Input),
                Author = o.Author,
                LicenseConfirmed = o.LicenseConfirmed,
                Height = o.Height,
                Humanoid = o.HumanoidMap != null ? ImportOptions.ReadHumanoidMap(o.HumanoidMap) : null,
                Springs = o.Springs != null ? UnityJson.ReadSprings(o.Springs) : null,
                Constraints = o.Constraints != null ? UnityJson.ReadConstraints(o.Constraints) : null,
            };
            var loadWarnings = new List<string>();
            var model = GltfImporter.Load(o.Input, loadWarnings);
            using var json = GltfJson.Read(o.Input);
            importer = new GltfImporter(model, import, Vrm.Read(json.RootElement));
            importer.Warnings.AddRange(loadWarnings);
            var avatar = importer.Run();
            Format.Model.UnusedMorphs.Drop(avatar, importer.Warnings);
            ImageProcessing.Apply(avatar, new SkiaImageCodec(), o.Jpeg, KeshinLimits.Default, importer.Warnings);
            var overLimits = o.OverLimits ? new List<string>() : null;
            var file = KeshinWriter.Write(avatar, overLimits: overLimits);
            if (overLimits != null)
            {
                foreach (var over in overLimits) importer.Warnings.Add($"上限超え（受け取る側で上限を上げないと読めません）: {over}");
            }
            File.WriteAllBytes(o.Output, file);
            Summary(output, o.Output, avatar, file.Length);
            Warnings(output, importer.Warnings);
            return 0;
        }
        catch (Exception e) when (e is ConvertException || e is KeshinWriteException || e is IOException || e is UnauthorizedAccessException)
        {
            if (importer != null) Warnings(error, importer.Warnings);
            error.WriteLine("変換できません: " + e.Message);
            return 1;
        }
    }

    private static void Summary(TextWriter w, string path, Format.Model.Avatar a, int bytes)
    {
        var c = CultureInfo.InvariantCulture;
        var primitives = a.Meshes.Sum(m => m.Primitives.Count);
        var triangles = a.Meshes.Sum(m => m.Primitives.Sum(p => p.Indices.Length / 3));
        var vertices = a.Meshes.Sum(m => m.Primitives.Sum(p => p.Positions.Length));
        var morphs = a.Meshes.Sum(m => m.MorphNames.Count);
        var memory = a.Images.Sum(i => i.MemoryBytes) / (1024.0 * 1024.0);
        w.WriteLine($"{path} に書き出しました（{bytes.ToString("N0", c)} バイト）");
        w.WriteLine($"  ノード {a.Nodes.Count}、メッシュ {a.Meshes.Count}（プリミティブ {primitives}）、ポリゴン {triangles.ToString("N0", c)}、頂点 {vertices.ToString("N0", c)}、シェイプキー {morphs}");
        w.WriteLine($"  マテリアル {a.Materials.Count}、テクスチャ {a.Images.Count} 枚（展開すると {memory.ToString("0.0", c)} MB）、基準身長 {a.Meta.BaseHeight.ToString("0.###", c)} m");
        var s = a.Springs;
        if (s.Springs.Count + s.Colliders.Count + s.HandColliders.Count > 0) w.WriteLine($"  揺れもの {s.Springs.Count}、コライダー {s.Colliders.Count}、手と指のコライダー {s.HandColliders.Count}");
        if (s.VrmSprings.Count > 0) w.WriteLine($"  VRM の揺れもの {s.VrmSprings.Count}（関節 {s.VrmSprings.Sum(v => v.Joints.Count)}）、コライダー {s.VrmColliders.Count}");
        if (a.Gimmick.Expressions.Count > 0) w.WriteLine($"  表情 {a.Gimmick.Expressions.Count}{(a.Gimmick.Layers.Any(l => l.Name == "VRM blink") ? "、自動のまばたき" : "")}");
        if (!a.Constraints.IsEmpty) w.WriteLine($"  コンストレイント {a.Constraints.Constraints.Count}");
    }

    private static void Warnings(TextWriter w, IReadOnlyList<string> warnings)
    {
        if (warnings.Count == 0) return;
        w.WriteLine($"警告（{warnings.Count} 件）");
        foreach (var warning in warnings) w.WriteLine("  - " + warning);
    }

    /// <summary>コマンドの引数</summary>
    public sealed class Options
    {
        public string Input { get; private set; } = "";
        public string Output { get; private set; } = "";
        public string? HumanoidMap { get; private set; }
        public string? Springs { get; private set; }
        public string? Constraints { get; private set; }
        public string? Name { get; private set; }
        public string? Author { get; private set; }
        public bool LicenseConfirmed { get; private set; }
        public float? Height { get; private set; }
        public bool Jpeg { get; private set; }
        public bool OverLimits { get; private set; }
        public bool Help { get; private set; }

        /// <summary>引数が誤っていれば <see cref="ArgumentException"/></summary>
        public static Options Parse(string[] args)
        {
            var o = new Options();
            string? input = null;
            for (var i = 0; i < args.Length; i++)
            {
                var a = args[i];
                string Value()
                {
                    if (i + 1 >= args.Length) throw new ArgumentException($"{a} の後ろに値がありません");
                    return args[++i];
                }
                switch (a)
                {
                    case "-h":
                    case "--help":
                        o.Help = true;
                        break;
                    case "-o":
                    case "--output":
                        o.Output = Value();
                        break;
                    case "--humanoid":
                        o.HumanoidMap = Value();
                        break;
                    case "--springs":
                        o.Springs = Value();
                        break;
                    case "--constraints":
                        o.Constraints = Value();
                        break;
                    case "--name":
                        o.Name = Value();
                        break;
                    case "--author":
                        o.Author = Value();
                        break;
                    case "--license-confirmed":
                        o.LicenseConfirmed = true;
                        break;
                    case "--jpeg":
                        o.Jpeg = true;
                        break;
                    case "--over-limits":
                        o.OverLimits = true;
                        break;
                    case "--height":
                        var text = Value();
                        if (!float.TryParse(text, NumberStyles.Float, CultureInfo.InvariantCulture, out var h) || !(h > 0f) || float.IsInfinity(h))
                        {
                            throw new ArgumentException($"--height の値 {text} は正の実数（m）にします");
                        }
                        o.Height = h;
                        break;
                    default:
                        if (a.StartsWith("-", StringComparison.Ordinal)) throw new ArgumentException($"知らない指定です: {a}");
                        if (input != null) throw new ArgumentException($"入力は 1 つだけにします（{input} と {a}）");
                        input = a;
                        break;
                }
            }
            if (o.Help) return o;
            o.Input = input ?? throw new ArgumentException("入力のファイルがありません");
            if (o.Output.Length == 0) o.Output = Path.ChangeExtension(o.Input, ".keshin");
            if (Path.GetFullPath(o.Output) == Path.GetFullPath(o.Input)) throw new ArgumentException("出力先が入力と同じです");
            return o;
        }
    }
}
