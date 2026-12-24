using System;
using System.Collections.Generic;
using System.Numerics;
using K = Keshin.Format.Model;
using static Keshin.Format.Import.UnityValues;

namespace Keshin.Format.Import
{
    /// <summary>
    /// Unity の PhysBone とそのコライダー（値の木。形は書き出しスクリプトの springs-unity.json と同じ）を読み、
    /// ノードに当てて springs.json の中身（<see cref="K.SpringSet"/>）にする。CLI と Unity アドオンで使う。
    /// <list type="bullet">
    /// <item>読むときに、向きと位置を「共通の決まり」の規則で右手系に直す（位置は x、回転は y と z、オイラー角は y と z の符号を反転）</item>
    /// <item>入れるのは、有効でアバターの中で表示されている PhysBone とコライダーだけ（無効なものは VRChat でも動かない）</item>
    /// <item>無効な PhysBone も、FX のクリップで有効にできるもの（canEnable）は入れ、最初は無効として gimmick.json の disabledSprings に書く</item>
    /// <item>骨は根からの道筋で探す（Humanoid の対応表と同じ。道筋の末尾が合えばよい）</item>
    /// </list>
    /// </summary>
    public static class UnitySprings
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

            /// <summary>部品を持つ物体の道筋。無ければ根元と同じ</summary>
            public string? Owner { get; set; }

            public List<string> Ignore { get; } = new List<string>();

            /// <summary>コライダーの並びの中の番号</summary>
            public List<int> Colliders { get; } = new List<int>();

            public bool Enabled { get; set; }
            public bool Active { get; set; }

            /// <summary>無効でも、FX のクリップで有効にできる</summary>
            public bool CanEnable { get; set; }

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

            /// <summary>無効でも、FX のクリップで有効にできる</summary>
            public bool CanEnable { get; set; }
        }

        public sealed class Source
        {
            public List<SpringEntry> Springs { get; } = new List<SpringEntry>();
            public List<ColliderEntry> Colliders { get; } = new List<ColliderEntry>();

            /// <summary>アバター記述子の手と指のコライダー（無効にしたものと、骨の無いものは入れない）。骨は道筋のまま</summary>
            public List<(K.HandCollider Collider, string Node)> Hands { get; } = new List<(K.HandCollider, string)>();
        }

        /// <summary>値の木を読む。<paramref name="what"/> はメッセージに使う名前（ファイル名など）</summary>
        public static Source Parse(IDictionary<string, object?> root, string what)
        {
            if (OptStr(root, "format") != Format)
            {
                throw new ImportException($"揺れもののファイル {what} は Unity の書き出しスクリプトが書いたもの（format が {Format}）にします");
            }
            if (Int(root, "version", what) != 1) throw new ImportException($"揺れもののファイル {what} の版 {Int(root, "version", what)} は読めません（1 だけ）");
            var source = new Source();
            foreach (var c in Arr(root, "colliders", what)) source.Colliders.Add(Collider(Obj(c, $"{what} のコライダー {source.Colliders.Count} 番"), $"{what} のコライダー {source.Colliders.Count} 番"));
            foreach (var s in Arr(root, "springs", what))
            {
                var label = $"{what} の PhysBone {source.Springs.Count} 番";
                source.Springs.Add(Spring(Obj(s, label), label, source.Colliders.Count));
            }
            // 手と指のコライダーは、記述子の Automatic の値を SDK に埋めさせてから書いたもの。古い書き出しには無い
            if (root.ContainsKey("handColliders"))
            {
                foreach (var h in Arr(root, "handColliders", what))
                {
                    var label = $"{what} の手のコライダー {source.Hands.Count} 番";
                    var hand = Hand(Obj(h, label), label);
                    if (hand != null) source.Hands.Add(hand.Value);
                }
            }
            return source;
        }

        private static IDictionary<string, object?> Obj(object? v, string what) => v as IDictionary<string, object?> ?? throw new ImportException($"{what} がオブジェクトではありません");

        private static SpringEntry Spring(IDictionary<string, object?> o, string what, int colliderCount)
        {
            var name = Str(o, "name", what);
            var version = Int(o, "version", what) switch
            {
                0 => K.PhysBoneVersion.V1_0,
                1 => K.PhysBoneVersion.V1_1,
                var v => throw new ImportException($"{what}「{name}」の版 {v} は知りません（0 が 1.0、1 が 1.1）"),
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
                AllowCollision = Allowed(o, "allowCollision", "collisionFilter", what),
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
                var v => throw new ImportException($"{what}「{name}」の limitType {v} は知りません"),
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
                Owner = OptStr(o, "owner"),
                Enabled = Bool(o, "enabled", what),
                Active = Bool(o, "active", what),
                CanEnable = o.TryGetValue("canEnable", out var canEnable) && canEnable is true,
                RotationCurves = o.ContainsKey("limitRotationXCurve") || o.ContainsKey("limitRotationYCurve") || o.ContainsKey("limitRotationZCurve"),
            };
            foreach (var p in Arr(o, "ignore", what))
            {
                entry.Ignore.Add(p as string ?? throw new ImportException($"{what}「{name}」の ignore は骨の道筋（文字列）の並びにします"));
            }
            foreach (var c in Arr(o, "colliders", what))
            {
                var index = c is int i ? i : c is long l && l >= 0 && l < int.MaxValue ? (int)l : -1;
                if (index < 0 || index >= colliderCount) throw new ImportException($"{what}「{name}」の colliders に、コライダーの番号ではない値があります");
                if (!entry.Colliders.Contains(index)) entry.Colliders.Add(index);
            }
            return entry;
        }

        private static ColliderEntry Collider(IDictionary<string, object?> o, string what)
        {
            var name = Str(o, "name", what);
            var shape = Int(o, "shapeType", what) switch
            {
                0 => K.ColliderShape.Sphere,
                1 => K.ColliderShape.Capsule,
                2 => K.ColliderShape.Plane,
                var v => throw new ImportException($"{what}「{name}」の shapeType {v} は知りません（0 が球、1 がカプセル、2 が平面）"),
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
                CanEnable = o.TryGetValue("canEnable", out var canEnable) && canEnable is true,
            };
        }

        /// <summary>
        /// 記述子の手と指のコライダー 1 つ。state は Automatic 0・Custom 1・Disabled 2 で、無効なものと骨の無いもの（node が空）は null。
        /// 指は位置と回転を使わない（骨の並びから形を作る）ので、無くてもよい
        /// </summary>
        private static (K.HandCollider, string)? Hand(IDictionary<string, object?> o, string what)
        {
            var name = Str(o, "name", what);
            if (Array.IndexOf(K.HandCollider.Names, name) < 0) throw new ImportException($"{what}の名前「{name}」は {string.Join("・", K.HandCollider.Names)} のどれでもありません");
            var state = Int(o, "state", what);
            if (state < 0 || state > 2) throw new ImportException($"{what}（{name}）の state {state} は 0〜2 ではありません");
            var node = Str(o, "node", what);
            if (state == 2 || node.Length == 0) return null;
            var c = new K.HandCollider(name, -1)
            {
                Radius = Float(o, "radius", what),
                Height = Float(o, "height", what),
            };
            if (!c.IsFinger)
            {
                var position = Vec(o, "position", what);
                var rotation = Floats(o, "rotation", 4, what);
                c.Position = new Vector3(-position.X, position.Y, position.Z);
                c.Rotation = new Quaternion(rotation[0], -rotation[1], -rotation[2], rotation[3]);
            }
            return (c, node);
        }

        /// <summary>
        /// 骨をノードに当て、入れるものを選んで <paramref name="avatar"/> の揺れものにする。
        /// <paramref name="find"/> は骨の道筋からノードの番号（見つからないか、いくつも当てはまれば -1）
        /// 読んだ並びの番号から入れた揺れものの番号（入れなかったものは -1）を返す
        /// </summary>
        public static int[] Apply(Source source, K.Avatar avatar, Func<string, int> find, List<string> warnings) => Apply(source, avatar, find, warnings, out _);

        /// <summary>
        /// <see cref="Apply(Source, K.Avatar, Func{string, int}, List{string})"/> と同じ。<paramref name="colliders"/> には、読んだコライダーの並びの番号から入れたコライダーの番号
        /// （入れなかったものは -1）を返す
        /// </summary>
        public static int[] Apply(Source source, K.Avatar avatar, Func<string, int> find, List<string> warnings, out int[] colliders)
        {
            var set = avatar.Springs;
            // コライダーは、入れる揺れものが使うものと global のものだけ。読んだ並びの番号 → 書く番号
            var colliderMap = new Dictionary<int, int>();
            var colliderNodes = new int[source.Colliders.Count];
            var startOffColliders = new List<string>();
            for (var i = 0; i < source.Colliders.Count; i++)
            {
                var c = source.Colliders[i];
                colliderNodes[i] = (c.Enabled || c.CanEnable) && c.Active ? find(c.Node) : -1;
            }
            int UseCollider(int index)
            {
                if (colliderMap.TryGetValue(index, out var known)) return known;
                var e = source.Colliders[index];
                var c = e.Collider;
                c.Node = colliderNodes[index];
                if (!e.Enabled)
                {
                    avatar.Gimmick.DisabledColliders.Add(set.Colliders.Count);
                    startOffColliders.Add(c.Name);
                }
                set.Colliders.Add(c);
                colliderMap[index] = set.Colliders.Count - 1;
                return set.Colliders.Count - 1;
            }

            var disabled = new List<string>();
            var missing = new List<string>();
            var startOff = new List<string>();
            var lostOwners = new List<string>();
            var droppedColliderRefs = 0;
            var map = new int[source.Springs.Count];
            for (var i = 0; i < source.Springs.Count; i++)
            {
                var e = source.Springs[i];
                var s = e.Spring;
                map[i] = -1;
                if (!(e.Enabled || e.CanEnable) || !e.Active)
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
                if (e.Owner != null && e.Owner != e.Root)
                {
                    var owner = find(e.Owner);
                    if (owner < 0) lostOwners.Add($"{s.Name}（{e.Owner}）");
                    else s.Owner = owner;
                }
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
                map[i] = set.Springs.Count;
                if (!e.Enabled)
                {
                    avatar.Gimmick.DisabledSprings.Add(map[i]);
                    startOff.Add(s.Name);
                }
                set.Springs.Add(s);
            }
            for (var i = 0; i < source.Colliders.Count; i++)
            {
                if (source.Colliders[i].Collider.Global && colliderNodes[i] >= 0) UseCollider(i);
            }
            var lostHands = new List<string>();
            var handNames = new HashSet<string>();
            foreach (var (hand, path) in source.Hands)
            {
                if (!handNames.Add(hand.Name)) continue;
                var node = find(path);
                if (node < 0)
                {
                    lostHands.Add($"{hand.Name}（{path}）");
                    continue;
                }
                hand.Node = node;
                set.HandColliders.Add(hand);
            }

            if (disabled.Count > 0) warnings.Add($"無効か、表示されていない PhysBone {disabled.Count} 個は入れませんでした（{Names(disabled)}）");
            if (startOff.Count > 0) warnings.Add($"FX のクリップで有効にする PhysBone {startOff.Count} 個は、最初は無効として入れました（{Names(startOff)}）");
            if (missing.Count > 0) warnings.Add($"根元の骨が glb に見つからない PhysBone {missing.Count} 個は入れませんでした（{Names(missing)}）");
            if (lostOwners.Count > 0) warnings.Add($"部品を持つ物体が glb に見つからない PhysBone {lostOwners.Count} 個は、根元が部品を持つものとしました（{Names(lostOwners)}）");
            if (droppedColliderRefs > 0) warnings.Add($"無効か、glb に骨が見つからないコライダーへの参照 {droppedColliderRefs} 個を外しました");
            if (lostHands.Count > 0) warnings.Add($"骨が glb に見つからない手と指のコライダー {lostHands.Count} 個は入れませんでした（{Names(lostHands)}）");
            if (startOffColliders.Count > 0) warnings.Add($"FX のクリップで有効にするコライダー {startOffColliders.Count} 個は、最初は無効として入れました（{Names(startOffColliders)}）");
            colliders = new int[source.Colliders.Count];
            for (var i = 0; i < colliders.Length; i++) colliders[i] = colliderMap.TryGetValue(i, out var written) ? written : -1;
            return map;
        }

        /// <summary>
        /// 数値と、あれば `&lt;名前&gt;Curve`。曲線の位置は 0～1 に収まるキーだけ残す
        /// （傾きの null は段差。Keshin の曲線と同じく無限大にする）
        /// </summary>
        private static K.SpringValue Value(IDictionary<string, object?> o, string key, string what)
        {
            var value = Float(o, key, what);
            if (!o.TryGetValue(key + "Curve", out var c)) return new K.SpringValue(value);
            if (!(c is IList<object?> items) || items.Count % 4 != 0) throw new ImportException($"{what} の {key}Curve は (位置, 値, 入りの傾き, 出の傾き) の並びにします");
            var keys = new List<float>();
            for (var i = 0; i < items.Count; i += 4)
            {
                float At(int k, bool slope)
                {
                    var v = items[i + k];
                    if (slope && v == null) return float.PositiveInfinity;
                    var f = Number(v);
                    if (!IsNumber(v) || !Finite(f)) throw new ImportException($"{what} の {key}Curve に実数ではない値があります");
                    return f;
                }
                var t = At(0, false);
                if (t < 0f || t > 1f || (keys.Count > 0 && !(t > keys[keys.Count - 4]))) continue;
                keys.Add(t);
                keys.Add(At(1, false));
                keys.Add(At(2, true));
                keys.Add(At(3, true));
            }
            return new K.SpringValue(value, keys.Count > 0 ? keys.ToArray() : null);
        }

        private static K.Permission Allowed(IDictionary<string, object?> o, string key, string filter, string what)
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
            var f = OptObj(o, filter);
            if (f != null)
            {
                if (f.TryGetValue("allowSelf", out var a) && a is false) self = false;
                if (f.TryGetValue("allowOthers", out var b) && b is false) others = false;
            }
            return self && others ? K.Permission.All : self ? K.Permission.Self : others ? K.Permission.Others : K.Permission.None;
        }
    }
}
