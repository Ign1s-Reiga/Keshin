using System.Numerics;
using System.Text.Json;
using K = Keshin.Format.Model;

namespace Keshin.Cli;

/// <summary>
/// Unity の書き出しスクリプト（tools/unity-export）が書いた springs-unity.json を読み、glb のノードに当てて
/// springs.json の中身（<see cref="K.SpringSet"/>）にする。
/// <list type="bullet">
/// <item>読むときに、向きと位置を「共通の決まり」の規則で右手系に直す（位置は x、回転は y と z、オイラー角は y と z の符号を反転）</item>
/// <item>入れるのは、有効でアバターの中で表示されている PhysBone とコライダーだけ（無効なものは VRChat でも動かない）</item>
/// <item>骨は根からの道筋で探す（Humanoid の対応表と同じ。道筋の末尾が合えばよい）</item>
/// </list>
/// </summary>
public static class SpringsImport
{
    public const string Format = "keshin-springs-unity";

    /// <summary>読んだ PhysBone 1 つ。骨はまだ道筋のまま</summary>
    public sealed class SpringEntry
    {
        public SpringEntry(K.Spring spring, string root)
        {
            Spring = spring;
            Root = root;
        }

        /// <summary>根元・ignore・コライダーの番号はまだ入っていない</summary>
        public K.Spring Spring { get; }

        public string Root { get; }
        public List<string> Ignore { get; } = new List<string>();

        /// <summary>ファイルの colliders の中の番号</summary>
        public List<int> Colliders { get; } = new List<int>();

        public bool Enabled { get; set; }
        public bool Active { get; set; }

        /// <summary>範囲の向きの曲線があった（Keshin の形には無いので使わない）</summary>
        public bool RotationCurves { get; set; }
    }

    /// <summary>読んだコライダー 1 つ。付けるノードはまだ道筋のまま</summary>
    public sealed class ColliderEntry
    {
        public ColliderEntry(K.SpringCollider collider, string node)
        {
            Collider = collider;
            Node = node;
        }

        public K.SpringCollider Collider { get; }
        public string Node { get; }
        public bool Enabled { get; set; }
        public bool Active { get; set; }
    }

    public sealed class Source
    {
        public List<SpringEntry> Springs { get; } = new List<SpringEntry>();
        public List<ColliderEntry> Colliders { get; } = new List<ColliderEntry>();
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
            throw new ConvertException($"揺れもののファイル {path} を読めません: {e.Message}");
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
            throw new ConvertException($"揺れもののファイル {what} を JSON として読めません: {e.Message}");
        }
        using (doc)
        {
            var root = doc.RootElement;
            if (root.ValueKind != JsonValueKind.Object || !root.TryGetProperty("format", out var format)
                || format.ValueKind != JsonValueKind.String || format.GetString() != Format)
            {
                throw new ConvertException($"揺れもののファイル {what} は Unity の書き出しスクリプトが書いたもの（format が {Format}）にします");
            }
            if (Int(root, "version", what) != 1) throw new ConvertException($"揺れもののファイル {what} の版 {Int(root, "version", what)} は読めません（1 だけ）");
            var source = new Source();
            var colliders = Arr(root, "colliders", what);
            foreach (var c in colliders.EnumerateArray()) source.Colliders.Add(Collider(c, $"{what} のコライダー {source.Colliders.Count} 番"));
            foreach (var s in Arr(root, "springs", what).EnumerateArray()) source.Springs.Add(Spring(s, $"{what} の PhysBone {source.Springs.Count} 番", source.Colliders.Count));
            return source;
        }
    }

    private static SpringEntry Spring(JsonElement o, string what, int colliderCount)
    {
        var name = Str(o, "name", what);
        var version = Int(o, "version", what) switch
        {
            0 => K.PhysBoneVersion.V1_0,
            1 => K.PhysBoneVersion.V1_1,
            var v => throw new ConvertException($"{what}「{name}」の版 {v} は知りません（0 が 1.0、1 が 1.1）"),
        };
        var s = new K.Spring(name, version, -1)
        {
            Integration = Int(o, "integrationType", what) == 1 ? K.Integration.Advanced : K.Integration.Simplified,
            MultiChild = Int(o, "multiChildType", what) switch
            {
                1 => K.MultiChild.First,
                2 => K.MultiChild.Average,
                _ => K.MultiChild.Ignore,
            },
            Pull = Value(o, "pull", what),
            Stiffness = Value(o, "stiffness", what),
            Gravity = Value(o, "gravity", what),
            GravityFalloff = Value(o, "gravityFalloff", what),
            Immobile = Value(o, "immobile", what),
            ImmobileType = Int(o, "immobileType", what) == 1 ? K.ImmobileType.World : K.ImmobileType.AllMotion,
            Radius = Value(o, "radius", what),
            AllowCollision = Allowed(o, "allowCollision", "collisionFilter", what) != K.Permission.None,
            StretchMotion = Value(o, "stretchMotion", what),
            MaxStretch = Value(o, "maxStretch", what),
            MaxSquish = Value(o, "maxSquish", what),
            AllowGrabbing = Allowed(o, "allowGrabbing", "grabFilter", what),
            AllowPosing = Allowed(o, "allowPosing", "poseFilter", what),
            GrabMovement = Float(o, "grabMovement", what),
            SnapToHand = Bool(o, "snapToHand", what),
            IsAnimated = Bool(o, "isAnimated", what),
            ResetWhenDisabled = Bool(o, "resetWhenDisabled", what),
        };
        // PhysBone は spring の欄を、Advanced のときは momentum として使う
        var spring = Value(o, "spring", what);
        s.SpringForce = spring;
        s.Momentum = new K.SpringValue(spring.Value, spring.Curve);
        var endpoint = Vec(o, "endpointPosition", what);
        if (endpoint != Vector3.Zero) s.Endpoint = new Vector3(-endpoint.X, endpoint.Y, endpoint.Z);
        var parameter = Str(o, "parameter", what);
        if (parameter.Length > 0) s.Parameter = parameter;

        var limitType = Int(o, "limitType", what) switch
        {
            0 => K.LimitType.None,
            1 => K.LimitType.Angle,
            2 => K.LimitType.Hinge,
            3 => K.LimitType.Polar,
            var v => throw new ConvertException($"{what}「{name}」の limitType {v} は知りません"),
        };
        if (limitType != K.LimitType.None)
        {
            // 角度・ヒンジの上限とポーラーの縦の上限は maxAngleX、ポーラーの横の上限は maxAngleZ
            var x = Value(o, "maxAngleX", what);
            var r = Vec(o, "limitRotation", what);
            s.Limit = new K.SpringLimit(limitType)
            {
                MaxAngle = x,
                MaxPitch = new K.SpringValue(x.Value, x.Curve),
                MaxYaw = Value(o, "maxAngleZ", what),
                Rotation = new Vector3(r.X, -r.Y, -r.Z),
            };
        }

        var entry = new SpringEntry(s, Str(o, "root", what))
        {
            Enabled = Bool(o, "enabled", what),
            Active = Bool(o, "active", what),
            RotationCurves = o.TryGetProperty("limitRotationXCurve", out _) || o.TryGetProperty("limitRotationYCurve", out _) || o.TryGetProperty("limitRotationZCurve", out _),
        };
        foreach (var p in Arr(o, "ignore", what).EnumerateArray())
        {
            if (p.ValueKind != JsonValueKind.String) throw new ConvertException($"{what}「{name}」の ignore は骨の道筋（文字列）の並びにします");
            entry.Ignore.Add(p.GetString()!);
        }
        foreach (var c in Arr(o, "colliders", what).EnumerateArray())
        {
            if (!c.TryGetInt32(out var index) || index < 0 || index >= colliderCount) throw new ConvertException($"{what}「{name}」の colliders に、コライダーの番号ではない値があります");
            if (!entry.Colliders.Contains(index)) entry.Colliders.Add(index);
        }
        return entry;
    }

    private static ColliderEntry Collider(JsonElement o, string what)
    {
        var name = Str(o, "name", what);
        var shape = Int(o, "shapeType", what) switch
        {
            0 => K.ColliderShape.Sphere,
            1 => K.ColliderShape.Capsule,
            2 => K.ColliderShape.Plane,
            var v => throw new ConvertException($"{what}「{name}」の shapeType {v} は知りません（0 が球、1 がカプセル、2 が平面）"),
        };
        var position = Vec(o, "position", what);
        var rotation = Floats(o, "rotation", 4, what);
        var c = new K.SpringCollider(name, -1, shape)
        {
            Radius = Float(o, "radius", what),
            Height = Float(o, "height", what),
            Position = new Vector3(-position.X, position.Y, position.Z),
            Rotation = new Quaternion(rotation[0], -rotation[1], -rotation[2], rotation[3]),
            InsideBounds = Bool(o, "insideBounds", what),
            BonesAsSphere = Bool(o, "bonesAsSpheres", what),
            // 「Other」（相手を絞る）も、ほかの揺れものに当たるものとして扱う
            Global = shape != K.ColliderShape.Plane && Int(o, "globalCollision", what) != 0,
        };
        return new ColliderEntry(c, Str(o, "node", what))
        {
            Enabled = Bool(o, "enabled", what),
            Active = Bool(o, "active", what),
        };
    }

    /// <summary>
    /// 骨をノードに当て、入れるものを選んで <paramref name="avatar"/> の揺れものにする。
    /// <paramref name="find"/> は骨の道筋からノードの番号（見つからないか、いくつも当てはまれば -1）
    /// </summary>
    public static void Apply(Source source, K.Avatar avatar, Func<string, int> find, List<string> warnings)
    {
        var set = avatar.Springs;
        // コライダーは、入れる揺れものが使うものと global のものだけ。ファイルの番号 → 書く番号
        var colliderMap = new Dictionary<int, int>();
        var colliderNodes = new int[source.Colliders.Count];
        for (var i = 0; i < source.Colliders.Count; i++)
        {
            var c = source.Colliders[i];
            colliderNodes[i] = c.Enabled && c.Active ? find(c.Node) : -1;
        }
        int UseCollider(int index)
        {
            if (colliderMap.TryGetValue(index, out var known)) return known;
            var c = source.Colliders[index].Collider;
            c.Node = colliderNodes[index];
            set.Colliders.Add(c);
            colliderMap[index] = set.Colliders.Count - 1;
            return set.Colliders.Count - 1;
        }

        var disabled = new List<string>();
        var missing = new List<string>();
        var droppedColliderRefs = 0;
        foreach (var e in source.Springs)
        {
            var s = e.Spring;
            if (!e.Enabled || !e.Active)
            {
                disabled.Add(s.Name);
                continue;
            }
            var root = find(e.Root);
            if (root < 0)
            {
                missing.Add($"{s.Name}（{e.Root}）");
                continue;
            }
            s.Root = root;
            var lostIgnore = 0;
            foreach (var path in e.Ignore)
            {
                var node = find(path);
                if (node < 0) lostIgnore++;
                else if (!s.Ignore.Contains(node)) s.Ignore.Add(node);
            }
            if (lostIgnore > 0) warnings.Add($"PhysBone「{s.Name}」の ignore のうち、glb に見つからない骨 {lostIgnore} 個を外しました");
            foreach (var index in e.Colliders)
            {
                if (colliderNodes[index] < 0) droppedColliderRefs++;
                else s.Colliders.Add(UseCollider(index));
            }
            if (e.RotationCurves) warnings.Add($"PhysBone「{s.Name}」の範囲の向きの曲線（limitRotation の Curve）は使いません");
            set.Springs.Add(s);
        }
        for (var i = 0; i < source.Colliders.Count; i++)
        {
            if (source.Colliders[i].Collider.Global && colliderNodes[i] >= 0) UseCollider(i);
        }

        if (disabled.Count > 0) warnings.Add($"無効か、表示されていない PhysBone {disabled.Count} 個は入れませんでした（{Names(disabled)}）");
        if (missing.Count > 0) warnings.Add($"根元の骨が glb に見つからない PhysBone {missing.Count} 個は入れませんでした（{Names(missing)}）");
        if (droppedColliderRefs > 0) warnings.Add($"無効か、glb に骨が見つからないコライダーへの参照 {droppedColliderRefs} 個を外しました");
    }

    private static string Names(List<string> names) => string.Join("、", names.Take(5).Select(n => $"「{n}」")) + (names.Count > 5 ? " など" : "");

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

    private static float[] Floats(JsonElement o, string key, int count, string what)
    {
        var a = Arr(o, key, what);
        if (a.GetArrayLength() != count) throw new ConvertException($"{what} の {key} は数 {count} 個にします");
        var result = new float[count];
        var i = 0;
        foreach (var v in a.EnumerateArray())
        {
            if (v.ValueKind != JsonValueKind.Number || !float.IsFinite(v.GetSingle())) throw new ConvertException($"{what} の {key} に実数ではない値があります");
            result[i++] = v.GetSingle();
        }
        return result;
    }

    private static Vector3 Vec(JsonElement o, string key, string what)
    {
        var f = Floats(o, key, 3, what);
        return new Vector3(f[0], f[1], f[2]);
    }

    /// <summary>
    /// 数値と、あれば `&lt;名前&gt;Curve`。曲線の位置は 0～1 に収まるキーだけ残す
    /// （傾きの null は段差。Keshin の曲線と同じく無限大にする）
    /// </summary>
    private static K.SpringValue Value(JsonElement o, string key, string what)
    {
        var value = Float(o, key, what);
        if (!o.TryGetProperty(key + "Curve", out var c)) return new K.SpringValue(value);
        if (c.ValueKind != JsonValueKind.Array || c.GetArrayLength() % 4 != 0) throw new ConvertException($"{what} の {key}Curve は (位置, 値, 入りの傾き, 出の傾き) の並びにします");
        var items = c.EnumerateArray().ToArray();
        var keys = new List<float>();
        for (var i = 0; i < items.Length; i += 4)
        {
            float At(int k, bool slope)
            {
                var v = items[i + k];
                if (slope && v.ValueKind == JsonValueKind.Null) return float.PositiveInfinity;
                if (v.ValueKind != JsonValueKind.Number || !float.IsFinite(v.GetSingle())) throw new ConvertException($"{what} の {key}Curve に実数ではない値があります");
                return v.GetSingle();
            }
            var t = At(0, false);
            if (t < 0f || t > 1f || (keys.Count > 0 && !(t > keys[^4]))) continue;
            keys.Add(t);
            keys.Add(At(1, false));
            keys.Add(At(2, true));
            keys.Add(At(3, true));
        }
        return new K.SpringValue(value, keys.Count > 0 ? keys.ToArray() : null);
    }

    private static K.Permission Allowed(JsonElement o, string key, string filter, string what)
    {
        switch (Int(o, key, what))
        {
            case 0:
                return K.Permission.None;
            case 1:
                return K.Permission.All;
        }
        // 「Other」: 自分とほかの人のどちらに許すかを絞り込みで決める
        var self = true;
        var others = true;
        if (o.TryGetProperty(filter, out var f) && f.ValueKind == JsonValueKind.Object)
        {
            if (f.TryGetProperty("allowSelf", out var a) && a.ValueKind == JsonValueKind.False) self = false;
            if (f.TryGetProperty("allowOthers", out var b) && b.ValueKind == JsonValueKind.False) others = false;
        }
        return self && others ? K.Permission.All : self ? K.Permission.Self : others ? K.Permission.Others : K.Permission.None;
    }
}
