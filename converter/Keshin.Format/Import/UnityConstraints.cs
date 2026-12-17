using System;
using System.Collections.Generic;
using System.Numerics;
using K = Keshin.Format.Model;
using static Keshin.Format.Import.UnityValues;

namespace Keshin.Format.Import
{
    /// <summary>
    /// Unity のコンストレイント（値の木。形は書き出しスクリプトの constraints-unity.json と同じ）を読み、ノードに当てて
    /// constraints.json の中身（<see cref="K.ConstraintSet"/>）にする（設計書「constraints.json」の「Unity から写すとき」）。CLI と Unity アドオンで使う。
    /// <list type="bullet">
    /// <item>位置・ずれ・aim・up・worldUpVector は x、オイラー角は y と z の符号を反転して右手系に直し、オイラー角はクォータニオンにする。
    /// roll はそのまま（Unity の LookRotation × AngleAxis(−roll, 前) は、右手系では前の軸の周りに +roll）</item>
    /// <item>入れるのは、有効で、物体が表示中で、Is Active が真のものだけ。Lock は見ない。
    /// 無効でも FX のクリップで有効にできるもの（canEnable）は入れ、最初は無効として gimmick.json の disabledConstraints に書く</item>
    /// <item>アバターの外にあるか glb に見つからない source は外し、残りが無ければコンストレイントごと入れない</item>
    /// <item>自分の物体を指す source はそのまま入れる（今の姿勢を使う。前のフレームの結果へ寄せる仕掛けに使われる）</item>
    /// <item>VRChat Constraints は、Unity のコンストレイントと同じ形の木に、VRChat だけの欄（solveInLocalSpace・freezeToWorld・smoothing。無ければ偽か 0）を足して書く。
    /// Target Transform で別の物体を動かすものは、node に動かす物体、owner に部品を持つ物体を書く。
    /// ローカルで解く、World Up が None の Aim Constraint は、VRChat の計算が分からないので入れない</item>
    /// </list>
    /// </summary>
    public static class UnityConstraints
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

            /// <summary>部品を持つ物体の道筋。動かす物体と違うとき（VRChat の Target Transform）だけ</summary>
            public string? Owner { get; set; }

            public List<SourceEntry> Sources { get; } = new List<SourceEntry>();

            /// <summary>aim の worldUpObject、lookAt の（useUpObject が真のときの）worldUpObject</summary>
            public string? UpNode { get; set; }

            public bool Enabled { get; set; }

            /// <summary>無効だが、FX のクリップで有効にできる</summary>
            public bool CanEnable { get; set; }

            public bool Active { get; set; }
            public bool IsActive { get; set; }
        }

        public sealed class Source
        {
            public List<Entry> Constraints { get; } = new List<Entry>();
        }

        /// <summary><see cref="Apply"/> が読んだコンストレイント 1 つを、どこへ入れたか</summary>
        public sealed class Placed
        {
            public Placed(int constraint, int[] sources)
            {
                Constraint = constraint;
                Sources = sources;
            }

            /// <summary>入れたコンストレイントの番号（constraints.json の中の位置）。入れなかったら -1</summary>
            public int Constraint { get; }

            /// <summary>読んだ source の番号ごとの、入れた source の番号。外したものは -1</summary>
            public int[] Sources { get; }
        }

        /// <summary>値の木を読む。<paramref name="what"/> はメッセージに使う名前（ファイル名など）</summary>
        public static Source Parse(IDictionary<string, object?> root, string what)
        {
            if (OptStr(root, "format") != Format)
            {
                throw new ImportException($"コンストレイントのファイル {what} は Unity の書き出しスクリプトが書いたもの（format が {Format}）にします");
            }
            if (Int(root, "version", what) != 1) throw new ImportException($"コンストレイントのファイル {what} の版 {Int(root, "version", what)} は読めません（1 だけ）");
            var source = new Source();
            foreach (var c in Arr(root, "constraints", what))
            {
                var label = $"{what} のコンストレイント {source.Constraints.Count} 番";
                source.Constraints.Add(Constraint(c as IDictionary<string, object?> ?? throw new ImportException($"{label} がオブジェクトではありません"), label));
            }
            return source;
        }

        private static Entry Constraint(IDictionary<string, object?> o, string what)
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
                var t => throw new ImportException($"{what}「{name}」の種類 {t} は知りません"),
            };
            var c = new K.Constraint(name, type, -1) { Weight = Float(o, "weight", what) };
            var entry = new Entry(c, Str(o, "node", what))
            {
                Owner = OptStr(o, "owner"),
                Enabled = Bool(o, "enabled", what),
                CanEnable = OptBool(o, "canEnable", what),
                Active = Bool(o, "active", what),
                IsActive = Bool(o, "isActive", what),
            };
            c.LocalSpace = OptBool(o, "solveInLocalSpace", what);
            c.FreezeToWorld = OptBool(o, "freezeToWorld", what);
            // 負の値はなめらかにしないもの（0）とし、長すぎる値は constraints.json の上限に収める
            c.Smoothing = Math.Clamp(OptFloat(o, "smoothing", what, 0f), 0f, 3600f);
            foreach (var item in Arr(o, "sources", what))
            {
                var s = item as IDictionary<string, object?> ?? throw new ImportException($"{what}「{name}」の sources にオブジェクトではない値があります");
                entry.Sources.Add(new SourceEntry(OptStr(s, "node"), new K.ConstraintSource(-1, Float(s, "weight", what))));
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
                    var positions = Arr(o, "translationOffsets", what);
                    var rotations = Arr(o, "rotationOffsets", what);
                    if (positions.Count != entry.Sources.Count || rotations.Count != entry.Sources.Count)
                    {
                        throw new ImportException($"{what}「{name}」のずれの数が source の数（{entry.Sources.Count}）と合いません");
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
                        var w => throw new ImportException($"{what}「{name}」の worldUpType {w} は知りません"),
                    };
                    entry.UpNode = OptStr(o, "worldUpObject");
                    break;
                case K.ConstraintType.LookAt:
                    c.RestRotation = Euler(Vec(o, "rotationAtRest", what));
                    c.RotationOffset = Euler(Vec(o, "rotationOffset", what));
                    c.Roll = Float(o, "roll", what);
                    if (Bool(o, "useUpObject", what)) entry.UpNode = OptStr(o, "worldUpObject") ?? "";
                    break;
            }
            return entry;
        }

        /// <summary>
        /// ノードを当て、入れるものを選んで <paramref name="avatar"/> のコンストレイントにする。
        /// <paramref name="find"/> は骨の道筋からノードの番号（見つからないか、いくつも当てはまれば -1）。
        /// 返すのは、読んだコンストレイントの並びごとの入れた先（FX のクリップの曲線を当てるのに使う）
        /// </summary>
        public static Placed[] Apply(Source source, K.Avatar avatar, Func<string, int> find, List<string> warnings)
        {
            int Find(string? path) => path == null || path.Length == 0 || path[0] == '!' ? -1 : find(path);
            var placed = new Placed[source.Constraints.Count];
            var disabled = new List<string>();
            var missing = new List<string>();
            var noSource = new List<string>();
            var unknown = new List<string>();
            var lostOwners = new List<string>();
            var lostSources = 0;
            for (var index = 0; index < source.Constraints.Count; index++)
            {
                var e = source.Constraints[index];
                var c = e.Constraint;
                var label = $"{c.Name}（{TypeLabel(c.Type)}）";
                var sourceMap = new int[e.Sources.Count];
                for (var k = 0; k < sourceMap.Length; k++) sourceMap[k] = -1;
                placed[index] = new Placed(-1, sourceMap);
                if (!(e.Enabled || e.CanEnable) || !e.Active || !e.IsActive)
                {
                    disabled.Add(label);
                    continue;
                }
                if (c.LocalSpace && c.Type == K.ConstraintType.Aim && c.WorldUp == K.WorldUp.None)
                {
                    unknown.Add(label);
                    continue;
                }
                c.Node = Find(e.Node);
                if (c.Node < 0)
                {
                    missing.Add($"{label} {e.Node}");
                    continue;
                }
                if (e.Owner != null)
                {
                    c.Owner = Find(e.Owner);
                    // 部品を持つ物体が見つからなければ、動かす物体が表示中のときに解く
                    if (c.Owner < 0) lostOwners.Add($"{label} {e.Owner}");
                }
                for (var k = 0; k < e.Sources.Count; k++)
                {
                    var s = e.Sources[k];
                    var node = Find(s.Node);
                    if (node < 0)
                    {
                        lostSources++;
                        continue;
                    }
                    s.Source.Node = node;
                    sourceMap[k] = c.Sources.Count;
                    c.Sources.Add(s.Source);
                }
                // Freeze To World は source を使わないので、無くてもよい
                if (c.Sources.Count == 0 && !c.FreezeToWorld)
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
                if (!e.Enabled) avatar.Gimmick.DisabledConstraints.Add(avatar.Constraints.Constraints.Count);
                placed[index] = new Placed(avatar.Constraints.Constraints.Count, sourceMap);
                avatar.Constraints.Constraints.Add(c);
            }
            if (disabled.Count > 0) warnings.Add($"無効（FX でも有効にならない）か、表示されていないか、Is Active が偽のコンストレイント {disabled.Count} 個は入れませんでした（{Names(disabled)}）");
            if (unknown.Count > 0) warnings.Add($"ローカルで解く、World Up が None の Aim Constraint {unknown.Count} 個は入れませんでした（VRChat の計算が分からないため。{Names(unknown)}）");
            if (missing.Count > 0) warnings.Add($"動かすノードが glb に見つからないコンストレイント {missing.Count} 個は入れませんでした（{Names(missing)}）");
            if (lostOwners.Count > 0) warnings.Add($"部品を持つ物体が glb に見つからないコンストレイント {lostOwners.Count} 個は、動かす物体が表示中のときに解きます（{Names(lostOwners)}）");
            if (lostSources > 0) warnings.Add($"アバターの外にあるか glb に見つからない source {lostSources} 個を外しました");
            if (noSource.Count > 0) warnings.Add($"source が残らなかったコンストレイント {noSource.Count} 個は入れませんでした（{Names(noSource)}）");
            return placed;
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

        private static bool[] Axes(IDictionary<string, object?> o, string key, string what)
        {
            var a = Arr(o, key, what);
            if (a.Count != 3) throw new ImportException($"{what} の {key} は真偽 3 個にします");
            var result = new bool[3];
            for (var i = 0; i < 3; i++) result[i] = a[i] is bool b ? b : throw new ImportException($"{what} の {key} に真偽ではない値があります");
            return result;
        }
    }
}
