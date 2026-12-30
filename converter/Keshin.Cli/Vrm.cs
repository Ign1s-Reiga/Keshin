using System.Numerics;
using System.Text.Json;

namespace Keshin.Cli;

/// <summary>
/// VRM の拡張（設計書「CLI の読み込み（glTF・VRM）」）。glTF の JSON から、1.0 は VRMC_vrm と VRMC_materials_mtoon、0.x は VRM を読む。
/// 取り出すのは Humanoid の骨の対応・名前と作者・利用条件・MToon の影と、揺れもの（スプリングボーン。1.0 は VRMC_springBone）。
/// 表情はシェイプキーの組み合わせだけを読む。1.0 のコンストレイント（VRMC_node_constraint）も読む
/// </summary>
public sealed class Vrm
{
    private Vrm(int version)
    {
        Version = version;
    }

    /// <summary>0（VRM 0.x）か 1（VRM 1.0）</summary>
    public int Version { get; }

    public string? Name { get; private set; }
    public string? Author { get; private set; }

    /// <summary>利用条件を読める形にしたもの</summary>
    public string License { get; private set; } = "";

    /// <summary>Humanoid の骨（VRM 1.0 の名前。0.x の親指は 1.0 の名前に直す）と、glTF のノードの番号</summary>
    public List<KeyValuePair<string, int>> HumanBones { get; } = new List<KeyValuePair<string, int>>();

    /// <summary>glTF のマテリアルの番号ごとの MToon の影</summary>
    public Dictionary<int, Shade> MToon { get; } = new Dictionary<int, Shade>();

    /// <summary>入れない VRM の機能</summary>
    public List<string> Skipped { get; } = new List<string>();

    /// <summary>読めなかった値</summary>
    public List<string> Warnings { get; } = new List<string>();

    /// <summary>揺れもの（スプリングボーン）の鎖。ノードは glTF の番号、向きは VRM のまま</summary>
    public List<SpringChain> Springs { get; } = new List<SpringChain>();

    /// <summary>揺れもののコライダー。0.x はコライダーのグループの球を並べたもの</summary>
    public List<SpringCollider> SpringColliders { get; } = new List<SpringCollider>();

    /// <summary>揺れもののコライダーのグループ（<see cref="SpringColliders"/> の番号）</summary>
    public List<List<int>> SpringColliderGroups { get; } = new List<List<int>>();

    /// <summary>表情（1.0 はプリセットのあとにカスタム、0.x は blendShapeGroups の順）</summary>
    public List<Expression> Expressions { get; } = new List<Expression>();

    /// <summary>コンストレイント（1.0 の VRMC_node_constraint。ノードの順）</summary>
    public List<NodeConstraint> Constraints { get; } = new List<NodeConstraint>();

    /// <summary>VRM のコンストレイント 1 つ。ノードは glTF の番号</summary>
    public sealed class NodeConstraint
    {
        public NodeConstraint(int node, string kind, int source, Vector3 axis, float weight)
        {
            Node = node;
            Kind = kind;
            Source = source;
            Axis = axis;
            Weight = weight;
        }

        /// <summary>動かすノード</summary>
        public int Node { get; }

        /// <summary>roll・aim・rotation</summary>
        public string Kind { get; }

        public int Source { get; }

        /// <summary>roll はねじれを写す軸（+X・+Y・+Z）、aim は source へ向ける軸（±X・±Y・±Z）。rotation は使わない</summary>
        public Vector3 Axis { get; }

        /// <summary>0～1</summary>
        public float Weight { get; }
    }

    /// <summary>VRM の表情 1 つ。Keshin に入れるのはシェイプキーの組み合わせだけ</summary>
    public sealed class Expression
    {
        public Expression(string name, string preset)
        {
            Name = name;
            Preset = preset;
        }

        /// <summary>表示する名前</summary>
        public string Name { get; }

        /// <summary>VRM 1.0 のプリセットの名前（happy など。0.x の joy などは 1.0 の名前に直す）。カスタムは空</summary>
        public string Preset { get; }

        /// <summary>シェイプキー（glTF のノードの番号、そのメッシュのシェイプキーの番号、重み 0～1）</summary>
        public List<(int Node, int Morph, float Weight)> Binds { get; } = new List<(int Node, int Morph, float Weight)>();

        /// <summary>この表情の間はまばたきを止める（1.0 の overrideBlink が block）</summary>
        public bool BlocksBlink { get; set; }

        /// <summary>入れない、色とテクスチャの変化（1.0 の materialColorBinds・textureTransformBinds、0.x の materialValues）の数</summary>
        public int MaterialBinds { get; set; }
    }

    /// <summary>揺れものの関節の値（VRM 1.0 の joint。既定値は仕様のもの）</summary>
    public sealed class SpringJoint
    {
        public int Node { get; set; } = -1;
        public float HitRadius { get; set; }
        public float Stiffness { get; set; } = 1f;
        public float GravityPower { get; set; }
        public Vector3 GravityDir { get; set; } = new Vector3(0f, -1f, 0f);
        public float DragForce { get; set; } = 0.5f;
    }

    /// <summary>
    /// 揺れものの鎖。1.0 は spring 1 つで、<see cref="Joints"/> に関節が並ぶ。0.x は boneGroup 1 つで、<see cref="Roots"/> に根元の骨が並び、
    /// 値はすべての関節で <see cref="Template"/> のもの（関節の並べ方は読み込む側が UniVRM 0.x と同じに決める）
    /// </summary>
    public sealed class SpringChain
    {
        public string Name { get; set; } = "";

        /// <summary>慣性を測る基準のノード。無ければ -1</summary>
        public int Center { get; set; } = -1;

        public List<SpringJoint> Joints { get; } = new List<SpringJoint>();
        public List<int> Roots { get; } = new List<int>();
        public SpringJoint Template { get; } = new SpringJoint();
        public List<int> ColliderGroups { get; } = new List<int>();
    }

    /// <summary>揺れもののコライダー（球かカプセル。位置はノードの局所の座標）</summary>
    public sealed class SpringCollider
    {
        public int Node { get; set; } = -1;
        public bool Capsule { get; set; }
        public Vector3 Offset { get; set; }
        public Vector3 Tail { get; set; }
        public float Radius { get; set; }
    }

    /// <summary>
    /// MToon の影を Keshin の影（lilToon と同じ式。光の当たり具合 v = dot(N, L) × 0.5 + 0.5 の上で、境目 ± ぼかし/2 の間で影から光へ変わる）に直したもの
    /// </summary>
    public sealed class Shade
    {
        public Shade(Vector3 color, float lo, float hi, int image, int texture = -1)
        {
            Color = color;
            Border = Math.Clamp((lo + hi) / 2f, 0f, 1f);
            Blur = Math.Clamp(hi - lo, 0f, 1f);
            Image = image;
            Texture = image >= 0 ? texture : -1;
            OutOfRange = lo < 0f || hi > 1f;
        }

        /// <summary>MToon の影の色（線形 RGB）。テクスチャがあれば、これにテクスチャの色を掛けたものが影になる</summary>
        public Vector3 Color { get; }

        public float Border { get; }
        public float Blur { get; }

        /// <summary>影のテクスチャの画像（glTF の images の番号）。無ければ -1</summary>
        public int Image { get; }

        /// <summary>影のテクスチャ（glTF の textures の番号。サンプラーを読むのに使う）。無ければ -1</summary>
        public int Texture { get; }

        /// <summary>影から光へ変わる範囲が 0～1 をはみ出していて、Keshin では端（真裏か真正面の近く）の明るさが少し違う</summary>
        public bool OutOfRange { get; }
    }

    /// <summary>glTF の JSON の根から読む。VRM の拡張が無ければ null</summary>
    public static Vrm? Read(JsonElement root)
    {
        if (!root.TryGetProperty("extensions", out var ext) || ext.ValueKind != JsonValueKind.Object) return null;
        if (ext.TryGetProperty("VRMC_vrm", out var v1) && v1.ValueKind == JsonValueKind.Object) return Read1(root, ext, v1);
        if (ext.TryGetProperty("VRM", out var v0) && v0.ValueKind == JsonValueKind.Object) return Read0(root, v0);
        return null;
    }

    // ------------------------------------------------------------ VRM 1.0

    private static Vrm Read1(JsonElement root, JsonElement ext, JsonElement vrm)
    {
        var v = new Vrm(1);
        if (Obj(vrm, "humanoid") is JsonElement humanoid && Obj(humanoid, "humanBones") is JsonElement bones)
        {
            foreach (var b in bones.EnumerateObject())
            {
                if (b.Value.ValueKind == JsonValueKind.Object && Int(b.Value, "node") is int node) v.HumanBones.Add(new KeyValuePair<string, int>(b.Name, node));
                else v.Warnings.Add($"VRM の骨 {b.Name} のノードが読めないので使いません");
            }
        }
        if (Obj(vrm, "meta") is JsonElement meta)
        {
            v.Name = Text(meta, "name");
            if (meta.TryGetProperty("authors", out var authors) && authors.ValueKind == JsonValueKind.Array)
            {
                var names = authors.EnumerateArray().Where(a => a.ValueKind == JsonValueKind.String).Select(a => a.GetString()!).Where(a => a.Length > 0).ToList();
                if (names.Count > 0) v.Author = string.Join("、", names);
            }
            v.License = "VRM 1.0 の利用条件: " + string.Join("、", new[]
            {
                $"ライセンス {Text(meta, "licenseUrl") ?? "（なし）"}",
                $"アバターとして使える人 {Word(Text(meta, "avatarPermission"), AvatarPermission)}",
                $"商用 {Word(Text(meta, "commercialUsage"), CommercialUsage)}",
                $"再配布 {YesNo(Bool(meta, "allowRedistribution"))}",
                $"改変 {Word(Text(meta, "modification"), Modification)}",
                $"クレジット表記 {Word(Text(meta, "creditNotation"), CreditNotation)}",
            }.Concat(Text(meta, "otherLicenseUrl") is string other && other.Length > 0 ? new[] { $"その他の条件 {other}" } : Array.Empty<string>()));
        }
        if (Obj(vrm, "expressions") is JsonElement expressions) ReadExpressions1(v, expressions);
        if (Obj(ext, "VRMC_springBone") is JsonElement springBone) ReadSprings1(v, springBone);
        ReadConstraints1(v, root);

        if (root.TryGetProperty("materials", out var materials) && materials.ValueKind == JsonValueKind.Array)
        {
            var m = 0;
            foreach (var material in materials.EnumerateArray())
            {
                if (material.ValueKind == JsonValueKind.Object && Obj(material, "extensions") is JsonElement mext && Obj(mext, "VRMC_materials_mtoon") is JsonElement mtoon)
                {
                    var color = Vector(mtoon, "shadeColorFactor") ?? Vector3.Zero;
                    var shift = Float(mtoon, "shadingShiftFactor") ?? 0f;
                    var toony = Float(mtoon, "shadingToonyFactor") ?? 0.9f;
                    var texture = Obj(mtoon, "shadeMultiplyTexture") is JsonElement t && Int(t, "index") is int index ? index : -1;
                    var image = texture >= 0 ? ImageOf(root, texture) : -1;
                    // shading = linearstep(−1 + toony, 1 − toony, dot(N, L) + shift) を、v = dot(N, L) × 0.5 + 0.5 の上の範囲にする
                    v.MToon[m] = new Shade(color, (toony - shift) / 2f, 1f - (toony + shift) / 2f, image, texture);
                }
                m++;
            }
        }
        return v;
    }

    /// <summary>VRMC_springBone の colliders・colliderGroups・springs。内向きのコライダーと平面（VRMC_springBone_extended_collider）は、もとの形のほうを使う</summary>
    private static void ReadSprings1(Vrm v, JsonElement sb)
    {
        var extended = false;
        if (sb.TryGetProperty("colliders", out var colliders) && colliders.ValueKind == JsonValueKind.Array)
        {
            foreach (var c in colliders.EnumerateArray())
            {
                var collider = new SpringCollider { Node = c.ValueKind == JsonValueKind.Object ? Int(c, "node") ?? -1 : -1 };
                v.SpringColliders.Add(collider);
                if (c.ValueKind != JsonValueKind.Object || Obj(c, "shape") is not JsonElement shape)
                {
                    collider.Node = -1;
                    continue;
                }
                if (Obj(c, "extensions") is JsonElement cext && cext.TryGetProperty("VRMC_springBone_extended_collider", out _)) extended = true;
                if (Obj(shape, "sphere") is JsonElement sphere)
                {
                    collider.Offset = Vector(sphere, "offset") ?? Vector3.Zero;
                    collider.Radius = Float(sphere, "radius") ?? 0f;
                }
                else if (Obj(shape, "capsule") is JsonElement capsule)
                {
                    collider.Capsule = true;
                    collider.Offset = Vector(capsule, "offset") ?? Vector3.Zero;
                    collider.Tail = Vector(capsule, "tail") ?? Vector3.Zero;
                    collider.Radius = Float(capsule, "radius") ?? 0f;
                }
                else
                {
                    collider.Node = -1;
                }
            }
        }
        if (extended) v.Skipped.Add("内向きのコライダーと平面（もとの球とカプセルにします）");
        if (sb.TryGetProperty("colliderGroups", out var groups) && groups.ValueKind == JsonValueKind.Array)
        {
            foreach (var g in groups.EnumerateArray()) v.SpringColliderGroups.Add(Ints(g, "colliders"));
        }
        if (!sb.TryGetProperty("springs", out var springs) || springs.ValueKind != JsonValueKind.Array) return;
        foreach (var s in springs.EnumerateArray())
        {
            if (s.ValueKind != JsonValueKind.Object) continue;
            var chain = new SpringChain { Name = Text(s, "name") ?? "", Center = Int(s, "center") ?? -1 };
            chain.ColliderGroups.AddRange(Ints(s, "colliderGroups"));
            if (s.TryGetProperty("joints", out var joints) && joints.ValueKind == JsonValueKind.Array)
            {
                foreach (var j in joints.EnumerateArray())
                {
                    if (j.ValueKind != JsonValueKind.Object) continue;
                    chain.Joints.Add(new SpringJoint
                    {
                        Node = Int(j, "node") ?? -1,
                        HitRadius = Float(j, "hitRadius") ?? 0f,
                        Stiffness = Float(j, "stiffness") ?? 1f,
                        GravityPower = Float(j, "gravityPower") ?? 0f,
                        GravityDir = Vector(j, "gravityDir") ?? new Vector3(0f, -1f, 0f),
                        DragForce = Float(j, "dragForce") ?? 0.5f,
                    });
                }
            }
            v.Springs.Add(chain);
        }
    }

    /// <summary>VRM 1.0 のプリセットの表情の、表示する名前</summary>
    private static readonly Dictionary<string, string> PresetNames = new Dictionary<string, string>(StringComparer.Ordinal)
    {
        ["happy"] = "Happy",
        ["angry"] = "Angry",
        ["sad"] = "Sad",
        ["relaxed"] = "Relaxed",
        ["surprised"] = "Surprised",
        ["aa"] = "Aa",
        ["ih"] = "Ih",
        ["ou"] = "Ou",
        ["ee"] = "Ee",
        ["oh"] = "Oh",
        ["blink"] = "Blink",
        ["blinkLeft"] = "Blink Left",
        ["blinkRight"] = "Blink Right",
        ["lookUp"] = "Look Up",
        ["lookDown"] = "Look Down",
        ["lookLeft"] = "Look Left",
        ["lookRight"] = "Look Right",
        ["neutral"] = "Neutral",
    };

    /// <summary>VRMC_vrm の expressions（preset と custom）</summary>
    private static void ReadExpressions1(Vrm v, JsonElement expressions)
    {
        void Add(string name, string preset, JsonElement e)
        {
            if (e.ValueKind != JsonValueKind.Object) return;
            var x = new Expression(name, preset);
            if (e.TryGetProperty("morphTargetBinds", out var binds) && binds.ValueKind == JsonValueKind.Array)
            {
                foreach (var b in binds.EnumerateArray())
                {
                    if (b.ValueKind == JsonValueKind.Object && Int(b, "node") is int node && Int(b, "index") is int index) x.Binds.Add((node, index, Math.Clamp(Float(b, "weight") ?? 0f, 0f, 1f)));
                    else v.Warnings.Add($"VRM の表情「{name}」に、ノードかシェイプキーの番号が読めない指定があるので使いません");
                }
            }
            x.MaterialBinds = Count(e, "materialColorBinds") + Count(e, "textureTransformBinds");
            x.BlocksBlink = Text(e, "overrideBlink") == "block";
            v.Expressions.Add(x);
        }
        if (Obj(expressions, "preset") is JsonElement preset)
        {
            foreach (var p in preset.EnumerateObject())
            {
                if (PresetNames.TryGetValue(p.Name, out var label)) Add(label, p.Name, p.Value);
                else Add(p.Name, "", p.Value);
            }
        }
        if (Obj(expressions, "custom") is JsonElement custom)
        {
            foreach (var c in custom.EnumerateObject()) Add(c.Name, "", c.Value);
        }
    }

    /// <summary>配列の要素の数（配列でなければ 0）</summary>
    private static int Count(JsonElement e, string name) =>
        e.ValueKind == JsonValueKind.Object && e.TryGetProperty(name, out var a) && a.ValueKind == JsonValueKind.Array ? a.GetArrayLength() : 0;

    private static readonly Dictionary<string, Vector3> RollAxes = new Dictionary<string, Vector3>(StringComparer.Ordinal)
    {
        ["X"] = Vector3.UnitX,
        ["Y"] = Vector3.UnitY,
        ["Z"] = Vector3.UnitZ,
    };

    private static readonly Dictionary<string, Vector3> AimAxes = new Dictionary<string, Vector3>(StringComparer.Ordinal)
    {
        ["PositiveX"] = Vector3.UnitX,
        ["NegativeX"] = -Vector3.UnitX,
        ["PositiveY"] = Vector3.UnitY,
        ["NegativeY"] = -Vector3.UnitY,
        ["PositiveZ"] = Vector3.UnitZ,
        ["NegativeZ"] = -Vector3.UnitZ,
    };

    /// <summary>ノードの VRMC_node_constraint の constraint（roll・aim・rotation のどれか 1 つ）</summary>
    private static void ReadConstraints1(Vrm v, JsonElement root)
    {
        if (!root.TryGetProperty("nodes", out var nodes) || nodes.ValueKind != JsonValueKind.Array) return;
        var node = -1;
        foreach (var n in nodes.EnumerateArray())
        {
            node++;
            if (n.ValueKind != JsonValueKind.Object || Obj(n, "extensions") is not JsonElement ext || Obj(ext, "VRMC_node_constraint") is not JsonElement nc) continue;
            NodeConstraint? x = null;
            if (Obj(nc, "constraint") is JsonElement c)
            {
                NodeConstraint? Make(string kind, JsonElement e, Vector3? axis) =>
                    Int(e, "source") is int source && axis != null ? new NodeConstraint(node, kind, source, axis.Value, Math.Clamp(Float(e, "weight") ?? 1f, 0f, 1f)) : null;
                if (Obj(c, "roll") is JsonElement roll) x = Make("roll", roll, RollAxes.TryGetValue(Text(roll, "rollAxis") ?? "", out var r) ? r : null);
                else if (Obj(c, "aim") is JsonElement aim) x = Make("aim", aim, AimAxes.TryGetValue(Text(aim, "aimAxis") ?? "", out var a) ? a : null);
                else if (Obj(c, "rotation") is JsonElement rotation) x = Make("rotation", rotation, Vector3.UnitX);
            }
            if (x != null) v.Constraints.Add(x);
            else v.Warnings.Add($"ノード {node} 番の VRM のコンストレイントが読めないので使いません");
        }
    }

    // ------------------------------------------------------------ VRM 0.x

    /// <summary>VRM 0.x の親指は、VRM 1.0 と名前が 1 つずれている</summary>
    private static readonly Dictionary<string, string> Thumbs0 = new Dictionary<string, string>(StringComparer.Ordinal)
    {
        ["leftThumbProximal"] = "leftThumbMetacarpal",
        ["leftThumbIntermediate"] = "leftThumbProximal",
        ["leftThumbDistal"] = "leftThumbDistal",
        ["rightThumbProximal"] = "rightThumbMetacarpal",
        ["rightThumbIntermediate"] = "rightThumbProximal",
        ["rightThumbDistal"] = "rightThumbDistal",
    };

    private static Vrm Read0(JsonElement root, JsonElement vrm)
    {
        var v = new Vrm(0);
        if (Obj(vrm, "humanoid") is JsonElement humanoid && humanoid.TryGetProperty("humanBones", out var bones) && bones.ValueKind == JsonValueKind.Array)
        {
            foreach (var b in bones.EnumerateArray())
            {
                var name = b.ValueKind == JsonValueKind.Object ? Text(b, "bone") : null;
                var node = b.ValueKind == JsonValueKind.Object ? Int(b, "node") : null;
                if (name == null || node == null)
                {
                    v.Warnings.Add("VRM の骨の対応に、骨の名前かノードが読めないものがあるので使いません");
                    continue;
                }
                v.HumanBones.Add(new KeyValuePair<string, int>(Thumbs0.TryGetValue(name, out var renamed) ? renamed : name, node.Value));
            }
        }
        if (Obj(vrm, "meta") is JsonElement meta)
        {
            v.Name = Text(meta, "title");
            v.Author = Text(meta, "author");
            var license = Text(meta, "licenseName");
            var otherLicense = Text(meta, "otherLicenseUrl");
            var otherPermission = Text(meta, "otherPermissionUrl");
            var parts = new List<string>
            {
                $"ライセンス {Word(license, LicenseName0)}{(otherLicense is { Length: > 0 } ? $"（{otherLicense}）" : "")}",
                $"アバターとして使える人 {Word(Text(meta, "allowedUserName"), AllowedUser0)}",
                $"暴力表現 {Word(Text(meta, "violentUssageName"), Usage0)}",
                $"性的表現 {Word(Text(meta, "sexualUssageName"), Usage0)}",
                $"商用 {Word(Text(meta, "commercialUssageName"), Usage0)}",
            };
            if (otherPermission is { Length: > 0 }) parts.Add($"その他の条件 {otherPermission}");
            v.License = "VRM 0.x の利用条件: " + string.Join("、", parts);
        }
        if (Obj(vrm, "blendShapeMaster") is JsonElement blend && blend.TryGetProperty("blendShapeGroups", out var groups) && groups.ValueKind == JsonValueKind.Array) ReadExpressions0(v, root, groups);
        if (Obj(vrm, "secondaryAnimation") is JsonElement secondary) ReadSprings0(v, secondary);

        if (vrm.TryGetProperty("materialProperties", out var props) && props.ValueKind == JsonValueKind.Array)
        {
            var names = new List<string?>();
            if (root.TryGetProperty("materials", out var materials) && materials.ValueKind == JsonValueKind.Array)
            {
                foreach (var m in materials.EnumerateArray()) names.Add(m.ValueKind == JsonValueKind.Object ? Text(m, "name") : null);
            }
            var i = 0;
            foreach (var p in props.EnumerateArray())
            {
                var index = i++;
                if (p.ValueKind != JsonValueKind.Object || Text(p, "shader") != "VRM/MToon") continue;
                var name = Text(p, "name");
                // 0.x のマテリアルの値は、glTF の materials と同じ順に並ぶ。名前が合わなければ名前で探す
                var m = index < names.Count && names[index] == name ? index : names.IndexOf(name);
                if (m < 0)
                {
                    v.Warnings.Add($"VRM の MToon の値「{name}」に当たるマテリアルが無いので使いません");
                    continue;
                }
                var vectors = Obj(p, "vectorProperties");
                var floats = Obj(p, "floatProperties");
                var textures = Obj(p, "textureProperties");
                // 0.x の色は Unity のマテリアルの値（sRGB）のまま入っている。MToon のシェーダーの既定は (0.97, 0.81, 0.86)
                var color = (vectors is JsonElement vs ? Vector(vs, "_ShadeColor") : null) ?? new Vector3(0.97f, 0.81f, 0.86f);
                color = new Vector3(SrgbToLinear(color.X), SrgbToLinear(color.Y), SrgbToLinear(color.Z));
                var shift = (floats is JsonElement fs ? Float(fs, "_ShadeShift") : null) ?? 0f;
                var toony = (floats is JsonElement ft ? Float(ft, "_ShadeToony") : null) ?? 0.9f;
                var texture = textures is JsonElement ts && Int(ts, "_ShadeTexture") is int shadeIndex ? shadeIndex : -1;
                var image = texture >= 0 ? ImageOf(root, texture) : -1;
                // lightIntensity = saturate((dot(N, L) − shift) / (lerp(1, shift, toony) − shift)) を、v = dot(N, L) × 0.5 + 0.5 の上の範囲にする
                var high = 1f + (shift - 1f) * toony;
                v.MToon[m] = new Shade(color, (shift + 1f) / 2f, (high + 1f) / 2f, image, texture);
            }
        }
        return v;
    }

    /// <summary>VRM 0.x の表情のプリセットの名前と、VRM 1.0 のプリセットの名前</summary>
    private static readonly Dictionary<string, string> Presets0 = new Dictionary<string, string>(StringComparer.Ordinal)
    {
        ["neutral"] = "neutral",
        ["a"] = "aa",
        ["i"] = "ih",
        ["u"] = "ou",
        ["e"] = "ee",
        ["o"] = "oh",
        ["blink"] = "blink",
        ["joy"] = "happy",
        ["angry"] = "angry",
        ["sorrow"] = "sad",
        ["fun"] = "relaxed",
        ["surprised"] = "surprised",
        ["lookup"] = "lookUp",
        ["lookdown"] = "lookDown",
        ["lookleft"] = "lookLeft",
        ["lookright"] = "lookRight",
        ["blink_l"] = "blinkLeft",
        ["blink_r"] = "blinkRight",
    };

    /// <summary>
    /// blendShapeMaster の blendShapeGroups。シェイプキーはメッシュの番号で指すので、そのメッシュを持つノードすべてに当てる。重みは 0～100
    /// </summary>
    private static void ReadExpressions0(Vrm v, JsonElement root, JsonElement groups)
    {
        var nodesOfMesh = new Dictionary<int, List<int>>();
        if (root.TryGetProperty("nodes", out var nodes) && nodes.ValueKind == JsonValueKind.Array)
        {
            var i = 0;
            foreach (var n in nodes.EnumerateArray())
            {
                if (n.ValueKind == JsonValueKind.Object && Int(n, "mesh") is int mesh)
                {
                    if (!nodesOfMesh.TryGetValue(mesh, out var list)) nodesOfMesh[mesh] = list = new List<int>();
                    list.Add(i);
                }
                i++;
            }
        }
        foreach (var g in groups.EnumerateArray())
        {
            if (g.ValueKind != JsonValueKind.Object) continue;
            var preset = Presets0.TryGetValue((Text(g, "presetName") ?? "").ToLowerInvariant(), out var p) ? p : "";
            var name = preset.Length > 0 ? PresetNames[preset] : Text(g, "name") is { Length: > 0 } n ? n : $"Expression {v.Expressions.Count}";
            var x = new Expression(name, preset);
            if (g.TryGetProperty("binds", out var binds) && binds.ValueKind == JsonValueKind.Array)
            {
                foreach (var b in binds.EnumerateArray())
                {
                    if (b.ValueKind != JsonValueKind.Object || Int(b, "mesh") is not int mesh || Int(b, "index") is not int index || !nodesOfMesh.TryGetValue(mesh, out var owners))
                    {
                        v.Warnings.Add($"VRM の表情「{name}」に、メッシュかシェイプキーの番号が読めない指定があるので使いません");
                        continue;
                    }
                    var weight = Math.Clamp((Float(b, "weight") ?? 0f) / 100f, 0f, 1f);
                    foreach (var node in owners) x.Binds.Add((node, index, weight));
                }
            }
            x.MaterialBinds = Count(g, "materialValues");
            v.Expressions.Add(x);
        }
    }

    /// <summary>secondaryAnimation の colliderGroups（ノードと球の並び）と boneGroups（値と根元の骨）。0.x の綴りは stiffiness</summary>
    private static void ReadSprings0(Vrm v, JsonElement secondary)
    {
        if (secondary.TryGetProperty("colliderGroups", out var groups) && groups.ValueKind == JsonValueKind.Array)
        {
            foreach (var g in groups.EnumerateArray())
            {
                var members = new List<int>();
                var node = g.ValueKind == JsonValueKind.Object ? Int(g, "node") ?? -1 : -1;
                if (g.ValueKind == JsonValueKind.Object && g.TryGetProperty("colliders", out var spheres) && spheres.ValueKind == JsonValueKind.Array)
                {
                    foreach (var c in spheres.EnumerateArray())
                    {
                        if (c.ValueKind != JsonValueKind.Object) continue;
                        members.Add(v.SpringColliders.Count);
                        v.SpringColliders.Add(new SpringCollider { Node = node, Offset = Xyz(c, "offset") ?? Vector3.Zero, Radius = Float(c, "radius") ?? 0f });
                    }
                }
                v.SpringColliderGroups.Add(members);
            }
        }
        if (!secondary.TryGetProperty("boneGroups", out var bones) || bones.ValueKind != JsonValueKind.Array) return;
        foreach (var b in bones.EnumerateArray())
        {
            if (b.ValueKind != JsonValueKind.Object) continue;
            var chain = new SpringChain { Name = Text(b, "comment") ?? "", Center = Int(b, "center") ?? -1 };
            chain.Roots.AddRange(Ints(b, "bones"));
            chain.ColliderGroups.AddRange(Ints(b, "colliderGroups"));
            chain.Template.HitRadius = Float(b, "hitRadius") ?? 0f;
            chain.Template.Stiffness = Float(b, "stiffiness") ?? 1f;
            chain.Template.GravityPower = Float(b, "gravityPower") ?? 0f;
            chain.Template.GravityDir = Xyz(b, "gravityDir") ?? new Vector3(0f, -1f, 0f);
            chain.Template.DragForce = Float(b, "dragForce") ?? 0.5f;
            v.Springs.Add(chain);
        }
    }

    // ------------------------------------------------------------ 値の読み方と、利用条件の言葉

    private static readonly Dictionary<string, string> AvatarPermission = new Dictionary<string, string>
    {
        ["onlyAuthor"] = "作者だけ",
        ["onlySeparatelyLicensedPerson"] = "別に許可を受けた人だけ",
        ["everyone"] = "だれでも",
    };

    private static readonly Dictionary<string, string> CommercialUsage = new Dictionary<string, string>
    {
        ["personalNonProfit"] = "個人の非営利だけ",
        ["personalProfit"] = "個人なら営利も可",
        ["corporation"] = "法人も可",
    };

    private static readonly Dictionary<string, string> Modification = new Dictionary<string, string>
    {
        ["prohibited"] = "禁止",
        ["allowModification"] = "可（改変したものの再配布は不可）",
        ["allowModificationRedistribution"] = "可（改変したものの再配布も可）",
    };

    private static readonly Dictionary<string, string> CreditNotation = new Dictionary<string, string>
    {
        ["required"] = "必要",
        ["unnecessary"] = "不要",
    };

    private static readonly Dictionary<string, string> AllowedUser0 = new Dictionary<string, string>
    {
        ["OnlyAuthor"] = "作者だけ",
        ["ExplicitlyLicensedPerson"] = "許可を受けた人だけ",
        ["Everyone"] = "だれでも",
    };

    private static readonly Dictionary<string, string> Usage0 = new Dictionary<string, string>
    {
        ["Disallow"] = "不可",
        ["Allow"] = "可",
    };

    private static readonly Dictionary<string, string> LicenseName0 = new Dictionary<string, string>
    {
        ["Redistribution_Prohibited"] = "再配布禁止",
        ["Other"] = "その他",
    };

    private static string Word(string? value, Dictionary<string, string> words) =>
        value == null ? "（なし）" : words.TryGetValue(value, out var w) ? w : value;

    private static string YesNo(bool? value) => value == null ? "（なし）" : value.Value ? "可" : "不可";

    private static JsonElement? Obj(JsonElement e, string name) =>
        e.TryGetProperty(name, out var v) && v.ValueKind == JsonValueKind.Object ? v : null;

    private static string? Text(JsonElement e, string name) =>
        e.TryGetProperty(name, out var v) && v.ValueKind == JsonValueKind.String ? v.GetString() : null;

    private static bool? Bool(JsonElement e, string name) =>
        e.TryGetProperty(name, out var v) && (v.ValueKind == JsonValueKind.True || v.ValueKind == JsonValueKind.False) ? v.GetBoolean() : null;

    private static int? Int(JsonElement e, string name) =>
        e.TryGetProperty(name, out var v) && v.ValueKind == JsonValueKind.Number && v.TryGetInt32(out var i) ? i : null;

    private static float? Float(JsonElement e, string name) =>
        e.TryGetProperty(name, out var v) && v.ValueKind == JsonValueKind.Number && v.TryGetSingle(out var f) && float.IsFinite(f) ? f : null;

    /// <summary>[r, g, b, …] の最初の 3 つ</summary>
    private static Vector3? Vector(JsonElement e, string name)
    {
        if (!e.TryGetProperty(name, out var v) || v.ValueKind != JsonValueKind.Array || v.GetArrayLength() < 3) return null;
        var c = new float[3];
        for (var k = 0; k < 3; k++)
        {
            if (v[k].ValueKind != JsonValueKind.Number || !v[k].TryGetSingle(out c[k]) || !float.IsFinite(c[k])) return null;
        }
        return new Vector3(c[0], c[1], c[2]);
    }

    /// <summary>0.x の {x, y, z}</summary>
    private static Vector3? Xyz(JsonElement e, string name)
    {
        if (Obj(e, name) is not JsonElement o) return null;
        var x = Float(o, "x");
        var y = Float(o, "y");
        var z = Float(o, "z");
        return x != null && y != null && z != null ? new Vector3(x.Value, y.Value, z.Value) : null;
    }

    /// <summary>整数の配列（整数でない要素は飛ばす）</summary>
    private static List<int> Ints(JsonElement e, string name)
    {
        var list = new List<int>();
        if (e.ValueKind != JsonValueKind.Object || !e.TryGetProperty(name, out var a) || a.ValueKind != JsonValueKind.Array) return list;
        foreach (var x in a.EnumerateArray())
        {
            if (x.ValueKind == JsonValueKind.Number && x.TryGetInt32(out var i)) list.Add(i);
        }
        return list;
    }

    /// <summary>テクスチャ（glTF の textures の番号）の画像の番号。無ければ -1</summary>
    private static int ImageOf(JsonElement root, int texture)
    {
        if (!root.TryGetProperty("textures", out var textures) || textures.ValueKind != JsonValueKind.Array) return -1;
        if (texture < 0 || texture >= textures.GetArrayLength() || textures[texture].ValueKind != JsonValueKind.Object) return -1;
        return Int(textures[texture], "source") ?? -1;
    }

    /// <summary>拡張が使われているか（extensionsUsed に名前がある）</summary>
    private static bool Used(JsonElement root, string extension) =>
        root.TryGetProperty("extensionsUsed", out var used) && used.ValueKind == JsonValueKind.Array &&
        used.EnumerateArray().Any(u => u.ValueKind == JsonValueKind.String && u.GetString() == extension);

    private static float SrgbToLinear(float c) =>
        c <= 0.04045f ? c / 12.92f : MathF.Pow((c + 0.055f) / 1.055f, 2.4f);
}
