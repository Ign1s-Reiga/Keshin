using System.Numerics;
using System.Text.Json;
using K = Keshin.Format.Model;

namespace Keshin.Cli;

/// <summary>
/// Unity の書き出しスクリプト（tools/unity-export）が書いた constraints-unity.json を読み、glb のノードに当てて
/// constraints.json の中身（<see cref="K.ConstraintSet"/>）にする（設計書「constraints.json」の「Unity から写すとき」）。
/// <list type="bullet">
/// <item>位置・ずれ・aim・up・worldUpVector は x、オイラー角は y と z の符号を反転して右手系に直し、オイラー角はクォータニオンにする。roll は符号を反転する</item>
/// <item>入れるのは、有効で、物体が表示中で、Is Active が真のものだけ。Lock は見ない</item>
/// <item>アバターの外にあるか glb に見つからない source は外し、残りが無ければコンストレイントごと入れない</item>
/// </list>
/// </summary>
public static class ConstraintsImport
{
    public const string Format = "keshin-constraints-unity";

    /// <summary>読んだ source 1 つ。ノードはまだ道筋のまま（アバターの外なら「!」で始まり、無ければ null）</summary>
    public sealed class SourceEntry
    {
        public SourceEntry(string? node, K.ConstraintSource source)
        {
            Node = node;
            Source = source;
        }

        public string? Node { get; }

        /// <summary>ノードの番号はまだ入っていない</summary>
        public K.ConstraintSource Source { get; }
    }

    /// <summary>読んだコンストレイント 1 つ。ノードはまだ道筋のまま</summary>
    public sealed class Entry
    {
        public Entry(K.Constraint constraint, string node)
        {
            Constraint = constraint;
            Node = node;
        }

        /// <summary>ノード・source・upNode の番号はまだ入っていない</summary>
        public K.Constraint Constraint { get; }

        public string Node { get; }
        public List<SourceEntry> Sources { get; } = new List<SourceEntry>();

        /// <summary>aim の worldUpObject、lookAt の（useUpObject が真のときの）worldUpObject</summary>
        public string? UpNode { get; set; }

        public bool Enabled { get; set; }
        public bool Active { get; set; }
        public bool IsActive { get; set; }
    }

    public sealed class Source
    {
        public List<Entry> Constraints { get; } = new List<Entry>();
    }

    public static Source Read(string path)
    {
        byte[] bytes;
        try
        {
            bytes = File.ReadAllBytes(path);
        }
        catch (Exception e) when (e is IOException || e is UnauthorizedAccessException)
        {
            throw new ConvertException($"コンストレイントのファイル {path} を読めません: {e.Message}");
        }
        return Parse(bytes, path);
    }

    public static Source Parse(byte[] json, string what)
    {
        JsonDocument doc;
        try
        {
            doc = JsonDocument.Parse(json);
        }
        catch (JsonException e)
        {
            throw new ConvertException($"コンストレイントのファイル {what} を JSON として読めません: {e.Message}");
        }
        using (doc)
        {
            var root = doc.RootElement;
            if (root.ValueKind != JsonValueKind.Object || !root.TryGetProperty("format", out var format)
                || format.ValueKind != JsonValueKind.String || format.GetString() != Format)
            {
                throw new ConvertException($"コンストレイントのファイル {what} は Unity の書き出しスクリプトが書いたもの（format が {Format}）にします");
            }
            if (Int(root, "version", what) != 1) throw new ConvertException($"コンストレイントのファイル {what} の版 {Int(root, "version", what)} は読めません（1 だけ）");
            var source = new Source();
            foreach (var c in Arr(root, "constraints", what).EnumerateArray()) source.Constraints.Add(Constraint(c, $"{what} のコンストレイント {source.Constraints.Count} 番"));
            return source;
        }
    }

    private static Entry Constraint(JsonElement o, string what)
    {
        var name = Str(o, "name", what);
        var type = Str(o, "type", what) switch
        {
            "position" => K.ConstraintType.Position,
            "rotation" => K.ConstraintType.Rotation,
            "scale" => K.ConstraintType.Scale,
            "parent" => K.ConstraintType.Parent,
            "aim" => K.ConstraintType.Aim,
            "lookAt" => K.ConstraintType.LookAt,
            var t => throw new ConvertException($"{what}「{name}」の種類 {t} は知りません"),
        };
        var c = new K.Constraint(name, type, -1) { Weight = Float(o, "weight", what) };
        var entry = new Entry(c, Str(o, "node", what))
        {
            Enabled = Bool(o, "enabled", what),
            Active = Bool(o, "active", what),
            IsActive = Bool(o, "isActive", what),
        };
        foreach (var s in Arr(o, "sources", what).EnumerateArray())
        {
            var node = s.TryGetProperty("node", out var n) && n.ValueKind == JsonValueKind.String ? n.GetString() : null;
            entry.Sources.Add(new SourceEntry(node, new K.ConstraintSource(-1, Float(s, "weight", what))));
        }
        switch (type)
        {
            case K.ConstraintType.Position:
                c.PositionAxes = Axes(o, "translationAxis", what);
                c.RestPosition = Flip(Vec(o, "translationAtRest", what));
                c.PositionOffset = Flip(Vec(o, "translationOffset", what));
                break;
            case K.ConstraintType.Rotation:
                c.RotationAxes = Axes(o, "rotationAxis", what);
                c.RestRotation = Euler(Vec(o, "rotationAtRest", what));
                c.RotationOffset = Euler(Vec(o, "rotationOffset", what));
                break;
            case K.ConstraintType.Scale:
                c.ScaleAxes = Axes(o, "scalingAxis", what);
                c.RestScale = Vec(o, "scaleAtRest", what);
                c.ScaleOffset = Vec(o, "scaleOffset", what);
                break;
            case K.ConstraintType.Parent:
                c.PositionAxes = Axes(o, "translationAxis", what);
                c.RotationAxes = Axes(o, "rotationAxis", what);
                c.RestPosition = Flip(Vec(o, "translationAtRest", what));
                c.RestRotation = Euler(Vec(o, "rotationAtRest", what));
                var positions = Arr(o, "translationOffsets", what).EnumerateArray().ToArray();
                var rotations = Arr(o, "rotationOffsets", what).EnumerateArray().ToArray();
                if (positions.Length != entry.Sources.Count || rotations.Length != entry.Sources.Count)
                {
                    throw new ConvertException($"{what}「{name}」のずれの数が source の数（{entry.Sources.Count}）と合いません");
                }
                for (var i = 0; i < entry.Sources.Count; i++)
                {
                    entry.Sources[i].Source.Position = Flip(Vec(positions[i], $"{what}「{name}」の translationOffsets の {i} 番目"));
                    entry.Sources[i].Source.Rotation = Euler(Vec(rotations[i], $"{what}「{name}」の rotationOffsets の {i} 番目"));
                }
                break;
            case K.ConstraintType.Aim:
                c.RotationAxes = Axes(o, "rotationAxis", what);
                c.RestRotation = Euler(Vec(o, "rotationAtRest", what));
                c.RotationOffset = Euler(Vec(o, "rotationOffset", what));
                c.AimAxis = Flip(Vec(o, "aimVector", what));
                c.UpAxis = Flip(Vec(o, "upVector", what));
                c.WorldUpVector = Flip(Vec(o, "worldUpVector", what));
                c.WorldUp = Str(o, "worldUpType", what) switch
                {
                    "SceneUp" => K.WorldUp.Scene,
                    "ObjectUp" => K.WorldUp.Node,
                    "ObjectRotationUp" => K.WorldUp.NodeRotation,
                    "Vector" => K.WorldUp.Vector,
                    "None" => K.WorldUp.None,
                    var w => throw new ConvertException($"{what}「{name}」の worldUpType {w} は知りません"),
                };
                entry.UpNode = OptStr(o, "worldUpObject");
                break;
            case K.ConstraintType.LookAt:
                c.RestRotation = Euler(Vec(o, "rotationAtRest", what));
                c.RotationOffset = Euler(Vec(o, "rotationOffset", what));
                c.Roll = -Float(o, "roll", what);
                if (Bool(o, "useUpObject", what)) entry.UpNode = OptStr(o, "worldUpObject") ?? "";
                break;
        }
        return entry;
    }

    /// <summary>
    /// ノードを当て、入れるものを選んで <paramref name="avatar"/> のコンストレイントにする。
    /// <paramref name="find"/> は骨の道筋からノードの番号（見つからないか、いくつも当てはまれば -1）
    /// </summary>
    public static void Apply(Source source, K.Avatar avatar, Func<string, int> find, List<string> warnings)
    {
        int Find(string? path) => path == null || path.Length == 0 || path[0] == '!' ? -1 : find(path);
        var disabled = new List<string>();
        var missing = new List<string>();
        var noSource = new List<string>();
        var lostSources = 0;
        foreach (var e in source.Constraints)
        {
            var c = e.Constraint;
            var label = $"{c.Name}（{TypeLabel(c.Type)}）";
            if (!e.Enabled || !e.Active || !e.IsActive)
            {
                disabled.Add(label);
                continue;
            }
            c.Node = Find(e.Node);
            if (c.Node < 0)
            {
                missing.Add($"{label} {e.Node}");
                continue;
            }
            foreach (var s in e.Sources)
            {
                var node = Find(s.Node);
                if (node < 0 || node == c.Node)
                {
                    lostSources++;
                    continue;
                }
                s.Source.Node = node;
                c.Sources.Add(s.Source);
            }
            if (c.Sources.Count == 0)
            {
                noSource.Add(label);
                continue;
            }
            // lookAt は useUpObject が真のとき（UpNode が null でない）、aim は node と nodeRotation のときに上のノードを使う
            var needed = c.Type == K.ConstraintType.LookAt
                ? e.UpNode != null
                : c.Type == K.ConstraintType.Aim && (c.WorldUp == K.WorldUp.Node || c.WorldUp == K.WorldUp.NodeRotation);
            if (needed)
            {
                var up = Find(e.UpNode);
                if (up == c.Node) up = -1;
                if (up < 0)
                {
                    // 上の向きを決めるノードが無ければ、世界の上を使う
                    warnings.Add($"コンストレイント {label} の上の向きを決めるノード（{(string.IsNullOrEmpty(e.UpNode) ? "なし" : e.UpNode)}）が見つからないので、世界の上を使います");
                    if (c.Type == K.ConstraintType.Aim) c.WorldUp = K.WorldUp.Scene;
                }
                c.UpNode = up;
            }
            avatar.Constraints.Constraints.Add(c);
        }
        if (disabled.Count > 0) warnings.Add($"無効か、表示されていないか、Is Active が偽のコンストレイント {disabled.Count} 個は入れませんでした（{Names(disabled)}）");
        if (missing.Count > 0) warnings.Add($"動かすノードが glb に見つからないコンストレイント {missing.Count} 個は入れませんでした（{Names(missing)}）");
        if (lostSources > 0) warnings.Add($"アバターの外にあるか glb に見つからない source {lostSources} 個を外しました");
        if (noSource.Count > 0) warnings.Add($"source が残らなかったコンストレイント {noSource.Count} 個は入れませんでした（{Names(noSource)}）");
    }

    private static string TypeLabel(K.ConstraintType t) => t switch
    {
        K.ConstraintType.Position => "Position",
        K.ConstraintType.Rotation => "Rotation",
        K.ConstraintType.Scale => "Scale",
        K.ConstraintType.Parent => "Parent",
        K.ConstraintType.Aim => "Aim",
        _ => "Look At",
    };

    private static string Names(List<string> names) => string.Join("、", names.Take(5).Select(n => $"「{n}」")) + (names.Count > 5 ? " など" : "");

    // ------------------------------------------------------------ 値の直し方

    private static Vector3 Flip(Vector3 v) => new Vector3(-v.X, v.Y, v.Z);

    /// <summary>Unity のオイラー角（度、Z→X→Y の順）を、右手系に直したクォータニオンにする</summary>
    public static Quaternion Euler(Vector3 degrees)
    {
        Quaternion Axis(float x, float y, float z, float deg)
        {
            var h = deg * MathF.PI / 360f;
            var s = MathF.Sin(h);
            return new Quaternion(x * s, y * s, z * s, MathF.Cos(h));
        }
        // 右手系では y と z の角の符号が反対になる。順序はそのまま（Y × X × Z）
        var q = Mul(Mul(Axis(0, 1, 0, -degrees.Y), Axis(1, 0, 0, degrees.X)), Axis(0, 0, 1, -degrees.Z));
        return Quaternion.Normalize(q);
    }

    /// <summary>ハミルトン積 a × b（b を先に回す）</summary>
    private static Quaternion Mul(Quaternion a, Quaternion b) => new Quaternion(
        a.W * b.X + a.X * b.W + a.Y * b.Z - a.Z * b.Y,
        a.W * b.Y - a.X * b.Z + a.Y * b.W + a.Z * b.X,
        a.W * b.Z + a.X * b.Y - a.Y * b.X + a.Z * b.W,
        a.W * b.W - a.X * b.X - a.Y * b.Y - a.Z * b.Z);

    // ------------------------------------------------------------ 値の読み方

    private static JsonElement Get(JsonElement o, string key, string what, JsonValueKind kind)
    {
        if (!o.TryGetProperty(key, out var v)) throw new ConvertException($"{what} に {key} がありません");
        if (v.ValueKind != kind && !(kind == JsonValueKind.True && v.ValueKind == JsonValueKind.False))
        {
            throw new ConvertException($"{what} の {key} の型が違います");
        }
        return v;
    }

    private static string Str(JsonElement o, string key, string what) => Get(o, key, what, JsonValueKind.String).GetString()!;

    private static string? OptStr(JsonElement o, string key) => o.TryGetProperty(key, out var v) && v.ValueKind == JsonValueKind.String ? v.GetString() : null;

    private static bool Bool(JsonElement o, string key, string what) => Get(o, key, what, JsonValueKind.True).GetBoolean();

    private static JsonElement Arr(JsonElement o, string key, string what) => Get(o, key, what, JsonValueKind.Array);

    private static int Int(JsonElement o, string key, string what)
    {
        if (!Get(o, key, what, JsonValueKind.Number).TryGetInt32(out var v)) throw new ConvertException($"{what} の {key} が整数ではありません");
        return v;
    }

    private static float Float(JsonElement o, string key, string what)
    {
        var v = Get(o, key, what, JsonValueKind.Number).GetSingle();
        if (!float.IsFinite(v)) throw new ConvertException($"{what} の {key} が実数ではありません");
        return v;
    }

    private static Vector3 Vec(JsonElement o, string key, string what) => Vec(Arr(o, key, what), $"{what} の {key}");

    private static Vector3 Vec(JsonElement a, string what)
    {
        if (a.ValueKind != JsonValueKind.Array || a.GetArrayLength() != 3) throw new ConvertException($"{what} は数 3 個にします");
        var f = new float[3];
        var i = 0;
        foreach (var v in a.EnumerateArray())
        {
            if (v.ValueKind != JsonValueKind.Number || !float.IsFinite(v.GetSingle())) throw new ConvertException($"{what} に実数ではない値があります");
            f[i++] = v.GetSingle();
        }
        return new Vector3(f[0], f[1], f[2]);
    }

    private static bool[] Axes(JsonElement o, string key, string what)
    {
        var a = Arr(o, key, what);
        if (a.GetArrayLength() != 3) throw new ConvertException($"{what} の {key} は真偽 3 個にします");
        return a.EnumerateArray().Select(v => v.ValueKind == JsonValueKind.True ? true : v.ValueKind == JsonValueKind.False ? false
            : throw new ConvertException($"{what} の {key} に真偽ではない値があります")).ToArray();
    }
}
