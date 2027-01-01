using System;
using System.Collections.Generic;
using System.Globalization;
using System.Linq;
using System.Numerics;
using System.Text;
using Keshin.Format.Audio;
using Keshin.Format.Model;

namespace Keshin.Format.Writing
{
    /// <summary>
    /// 書き出す前の検査（設計書「書き出し（共通部分）」）。読む側（Kotlin の KeshinReader）が拒むものを書く前に見つけ、
    /// 何がどれだけ超えたかを 1 件ずつ出す。見るのは名前、数の上限、参照、値の範囲、画像の見出しとメモリ。
    /// 見つけたものは、決まりに合わない「問題」と、サーバー設定で上げられる上限を超えた「上限超え」に分ける。
    /// ノードの木の形や頂点の属性の数は <see cref="GlbWriter"/> が書くときに確かめ、
    /// 書いたファイルの大きさは <see cref="KeshinWriter"/> が確かめる。
    /// </summary>
    public static class KeshinValidator
    {
        /// <summary>問題と上限超えをまとめて返す</summary>
        public static IReadOnlyList<string> Check(Avatar avatar, KeshinLimits? limits = null)
        {
            var (problems, overLimits) = Inspect(avatar, limits);
            var all = new List<string>(problems);
            all.AddRange(overLimits);
            return all;
        }

        /// <summary>問題（決まりに合わないもの）と上限超え（サーバー設定の limits で上げれば読めるもの）を分けて返す</summary>
        public static (IReadOnlyList<string> Problems, IReadOnlyList<string> OverLimits) Inspect(Avatar avatar, KeshinLimits? limits = null)
        {
            var checker = new Checker(avatar, limits ?? KeshinLimits.Default);
            checker.Run();
            return (checker.Problems, checker.OverLimits);
        }

        /// <summary>
        /// 問題があれば、すべての問題を並べた <see cref="KeshinWriteException"/> を投げる。
        /// <paramref name="overLimits"/> を渡せば上限超えは止めずにそこへ足し、渡さなければ問題として扱う
        /// </summary>
        public static void Require(Avatar avatar, KeshinLimits? limits = null, List<string>? overLimits = null)
        {
            var (found, over) = Inspect(avatar, limits);
            var problems = new List<string>(found);
            if (overLimits != null) overLimits.AddRange(over);
            else problems.AddRange(over);
            if (problems.Count == 0) return;
            var sb = new StringBuilder($"書き出せません（問題が {problems.Count} 件あります）");
            foreach (var p in problems) sb.Append("\n- ").Append(p);
            throw new KeshinWriteException(sb.ToString());
        }

        private sealed class Checker
        {
            private static readonly UTF8Encoding StrictUtf8 = new UTF8Encoding(false, true);
            private static readonly HashSet<int> MagFilters = new HashSet<int> { 9728, 9729 };
            private static readonly HashSet<int> MinFilters = new HashSet<int> { 9728, 9729, 9984, 9985, 9986, 9987 };
            private static readonly HashSet<int> Wraps = new HashSet<int> { Model.Sampler.ClampToEdge, Model.Sampler.MirroredRepeat, Model.Sampler.Repeat };

            private readonly Avatar a;
            private readonly KeshinLimits l;

            public Checker(Avatar avatar, KeshinLimits limits)
            {
                a = avatar;
                l = limits;
            }

            public List<string> Problems { get; } = new List<string>();

            public List<string> OverLimits { get; } = new List<string>();

            public void Run()
            {
                Meta();
                Nodes();
                Meshes();
                Materials();
                Images();
                Icons();
                Humanoid();
                Gimmick();
                Springs();
                Constraints();
                Motions();
                Shaders();
                Sounds();
                Particles();
            }

            // ------------------------------------------------------------ 共通

            private void Problem(string message) => Problems.Add(message);

            /// <summary>サーバー設定の limits で上げられる上限を超えた</summary>
            private void OverLimit(string message) => OverLimits.Add(message);

            private static string N(long v) => v.ToString("N0", CultureInfo.InvariantCulture);

            private static string F(float v) => v.ToString("G9", CultureInfo.InvariantCulture);

            private static bool Finite(float v) => !float.IsNaN(v) && !float.IsInfinity(v);

            /// <summary>英数字で終わる語（キーの名前など）のあとに日本語を続けるときは空白を挟む</summary>
            private static string Sp(string s) => s.Length > 0 && s[s.Length - 1] < 0x80 && char.IsLetterOrDigit(s[s.Length - 1]) ? s + " " : s;

            /// <summary>名前などの文字列。<paramref name="required"/> なら空も問題にする</summary>
            private void Text(string what, string? s, bool required)
            {
                what = Sp(what);
                if (s == null)
                {
                    Problem($"{what}がありません");
                    return;
                }
                int bytes;
                try
                {
                    bytes = StrictUtf8.GetByteCount(s);
                }
                catch (EncoderFallbackException)
                {
                    Problem($"{what}に UTF-8 にできない文字（対になっていないサロゲート）があります");
                    return;
                }
                if (required && bytes == 0) Problem($"{what}が空です");
                else if (bytes > l.MaxStringBytes) Problem($"{what}が長すぎます（{N(bytes)} バイト。{N(l.MaxStringBytes)} バイトまで）");
            }

            private void Count(string what, long count, long max, string unit)
            {
                if (count > max) OverLimit($"{Sp(what)}が多すぎます（{N(count)} {unit}。{N(max)} {unit}まで）");
            }

            private void Number(string what, float v)
            {
                if (!Finite(v)) Problem($"{Sp(what)}が実数ではありません（{F(v)}）");
            }

            private void Range(string what, float v, float min, float max)
            {
                if (!(v >= min && v <= max)) Problem($"{what} {F(v)} が範囲外です（{F(min)}～{F(max)}）");
            }

            private void Vec(string what, Vector3 v)
            {
                if (!Finite(v.X) || !Finite(v.Y) || !Finite(v.Z)) Problem($"{Sp(what)}に実数でない値があります");
            }

            /// <summary>0..size-1 の番号。<paramref name="optional"/> なら -1（なし）も許す</summary>
            private bool Index(string what, int v, int size, string target, bool optional = false)
            {
                if (optional && v == -1) return true;
                if (v >= 0 && v < size) return true;
                Problem($"{Sp(what)}の番号 {v} が範囲外です（{target}は {N(size)} 個）");
                return false;
            }

            private void Distinct(string what, List<int> values, string target)
            {
                var seen = new HashSet<int>();
                foreach (var v in values) if (!seen.Add(v)) Problem($"{Sp(what)}に同じ{target}（{v} 番）が 2 回あります");
            }

            private static string Label(int index, string name) => $"{index} 番「{name}」";

            /// <summary>
            /// 曲線のキー（時刻, 値, 入りの傾き, 出の傾き の 4 つ組）。時刻は増えていく順で、傾きの無限大は段差として書ける。
            /// <paramref name="position"/> なら時刻の代わりに鎖の位置（0～1）
            /// </summary>
            private void Keys(string what, float[]? keys, bool position, Func<float, string?>? value = null)
            {
                var w = Sp(what);
                var unit = position ? "位置" : "時刻";
                if (keys == null || keys.Length == 0)
                {
                    Problem($"{w}にキーがありません");
                    return;
                }
                if (keys.Length % 4 != 0)
                {
                    Problem($"{w}のキーの並びの長さが 4 の倍数ではありません（キー 1 つは{unit}・値・入りの傾き・出の傾きの 4 つ）");
                    return;
                }
                var count = keys.Length / 4;
                Count($"{w}のキー", count, l.MaxKeysPerTrack, "個");
                for (var k = 0; k < count; k++)
                {
                    var t = keys[k * 4];
                    var v = keys[k * 4 + 1];
                    var where = $"{w}の {k} 番目のキー";
                    if (!Finite(t)) Problem($"{where}の{unit}が実数ではありません");
                    else if (position && !(t >= 0f && t <= 1f)) Problem($"{where}の位置 {F(t)} が範囲外です（0～1）");
                    if (k > 0 && !(t > keys[k * 4 - 4]))
                    {
                        Problem($"{w}の{unit}が増えていく順ではありません（{k} 番目のキー）");
                    }
                    if (!Finite(v)) Problem($"{where}の値が実数ではありません");
                    else if (value?.Invoke(v) is string bad) Problem($"{where}の値 {F(v)} は {bad}");
                    if (float.IsNaN(keys[k * 4 + 2]) || float.IsNaN(keys[k * 4 + 3])) Problem($"{where}の傾きに NaN があります");
                }
            }

            // ------------------------------------------------------------ manifest.json

            private void Meta()
            {
                Text("表示名", a.Meta.Name, false);
                Text("作者", a.Meta.Author, false);
                Text("変換元", a.Meta.Source, false);
                var h = a.Meta.BaseHeight;
                if (!(h >= 0.05f && h <= 20f)) Problem($"基準身長 {F(h)} m が範囲外です（0.05～20 m）");
            }

            private void Humanoid()
            {
                foreach (var bone in HumanBones.Required)
                {
                    if (!a.Humanoid.ContainsKey(bone)) Problem($"Humanoid の必須の骨 {bone.JsonName()} がありません");
                }
                var owner = new Dictionary<int, HumanBone>();
                foreach (HumanBone bone in Enum.GetValues(typeof(HumanBone)))
                {
                    if (!a.Humanoid.TryGetValue(bone, out var node)) continue;
                    if (!Index($"Humanoid の骨 {bone.JsonName()} のノード", node, a.Nodes.Count, "ノード")) continue;
                    if (owner.TryGetValue(node, out var other)) Problem($"Humanoid の骨 {other.JsonName()} と {bone.JsonName()} が同じノード（{node} 番）を使っています");
                    else owner[node] = bone;
                }
            }

            // ------------------------------------------------------------ model.glb

            private void Nodes()
            {
                Count("ノード", a.Nodes.Count, l.MaxNodes, "個");
                for (var i = 0; i < a.Nodes.Count; i++)
                {
                    var node = a.Nodes[i];
                    Text($"ノード {i} 番の名前", node.Name, true);
                    Vec($"ノード {i} 番の位置", node.Translation);
                    Vec($"ノード {i} 番の拡縮", node.Scale);
                    var q = node.Rotation;
                    if (!Finite(q.X) || !Finite(q.Y) || !Finite(q.Z) || !Finite(q.W) || q.LengthSquared() == 0f) Problem($"ノード {i} 番の回転が正しいクォータニオンではありません");
                }
                var bones = new HashSet<int>();
                foreach (var skin in a.Skins) foreach (var j in skin.Joints) bones.Add(j);
                Count("骨にするノード", bones.Count, l.MaxBones, "本");
            }

            private void Meshes()
            {
                long primitives = 0, morphs = 0, vertices = 0, triangles = 0, morphVertices = 0;
                for (var m = 0; m < a.Meshes.Count; m++)
                {
                    var mesh = a.Meshes[m];
                    primitives += mesh.Primitives.Count;
                    morphs += mesh.MorphNames.Count;
                    for (var k = 0; k < mesh.MorphNames.Count; k++) Text($"メッシュ {m} 番のシェイプキー {k} 番の名前", mesh.MorphNames[k], true);
                    for (var k = 0; k < mesh.MorphWeights.Count; k++) Range($"メッシュ {m} 番のシェイプキー {k} 番の最初の重み", mesh.MorphWeights[k], 0f, 1f);
                    foreach (var p in mesh.Primitives)
                    {
                        vertices += p.Positions.Length;
                        triangles += p.Indices.Length / 3;
                        if (p.Tangents != null && p.Tangents.Any(t => t.W != 1f && t.W != -1f)) Problem($"メッシュ {m} の接線の w が ±1 ではありません");
                        foreach (var t in p.Morphs) morphVertices += MovedVertices(t);
                    }
                }
                Count("プリミティブ（マテリアル枠）", primitives, l.MaxMeshes, "個");
                Count("シェイプキー", morphs, l.MaxMorphs, "個");
                Count("シェイプキーの差分を持つ頂点", morphVertices, l.MaxMorphVertices, "個");
                Count("頂点", vertices, l.MaxVertices, "個");
                Count("ポリゴン", triangles, l.MaxTriangles, "枚");
            }

            /// <summary>位置・法線・接線のどれかの差分がちょうど 0 でない頂点の数（読む側がメモリに置く数）</summary>
            private static int MovedVertices(MorphTarget t)
            {
                var count = 0;
                for (var v = 0; v < t.Positions.Length; v++)
                {
                    if (t.Positions[v] != Vector3.Zero || (t.Normals != null && v < t.Normals.Length && t.Normals[v] != Vector3.Zero) || (t.Tangents != null && v < t.Tangents.Length && t.Tangents[v] != Vector3.Zero)) count++;
                }
                return count;
            }

            private void Materials()
            {
                Count("マテリアル", a.Materials.Count, l.MaxMaterials, "個");
                for (var i = 0; i < a.Materials.Count; i++)
                {
                    var m = a.Materials[i];
                    Text($"マテリアル {i} 番の名前", m.Name, true);
                    var what = $"マテリアル {Label(i, m.Name)}";
                    Unit($"{what}の基本の色", new[] { m.BaseColor.X, m.BaseColor.Y, m.BaseColor.Z, m.BaseColor.W });
                    Unit($"{what}の発光の色", new[] { m.Emissive.X, m.Emissive.Y, m.Emissive.Z });
                    if (m.ShadeColor is Vector3 shade) Unit($"{what}の影の色", new[] { shade.X, shade.Y, shade.Z });
                    var shadow = new (string Name, float? Value)[]
                    {
                        ("影の境目", m.ShadeBorder), ("影のぼかし", m.ShadeBlur), ("影の強さ", m.ShadeStrength), ("2 段目の影の境目", m.Shade2ndBorder),
                        ("2 段目の影のぼかし", m.Shade2ndBlur), ("影の境目の色の幅", m.ShadeBorderRange),
                    };
                    foreach (var (name, value) in shadow)
                    {
                        if (value is float v) Unit($"{what}の{name}", new[] { v });
                    }
                    if (m.Shade2ndColor is Vector4 second) Unit($"{what}の 2 段目の影の色", new[] { second.X, second.Y, second.Z, second.W });
                    if (m.ShadeBorderColor is Vector3 borderColor) Unit($"{what}の影の境目の色", new[] { borderColor.X, borderColor.Y, borderColor.Z });
                    var hasShadow = shadow.Any(s => s.Value != null) || m.Shade2ndColor != null || m.ShadeBorderColor != null;
                    if (hasShadow && m.ShadeColor == null) Problem($"{what}に影の色が無いのに、影の境目などがあります");
                    if (!(m.AlphaCutoff >= 0f) || float.IsInfinity(m.AlphaCutoff)) Problem($"{what}の切り抜きのしきい値 {F(m.AlphaCutoff)} が範囲外です（0 以上）");
                    Index($"{what}の画像", m.Image, a.Images.Count, "画像", optional: true);
                    Sampler(what, m.Sampler);
                    Index($"{what}の影の画像", m.ShadeImage, a.Images.Count, "画像", optional: true);
                    if (m.ShadeImage >= 0 && m.ShadeColor == null) Problem($"{what}に影の色が無いのに、影の画像があります");
                    Sampler($"{what}の影の画像", m.ShadeSampler);
                    Index($"{what}の発光の画像", m.EmissiveImage, a.Images.Count, "画像", optional: true);
                    Sampler($"{what}の発光の画像", m.EmissiveSampler);
                }
            }

            private void Sampler(string what, Sampler s)
            {
                if (s.MagFilter is int mag && !MagFilters.Contains(mag)) Problem($"{what}の拡大の方法 {mag} は使えません");
                if (s.MinFilter is int min && !MinFilters.Contains(min)) Problem($"{what}の縮小の方法 {min} は使えません");
                if (!Wraps.Contains(s.WrapS) || !Wraps.Contains(s.WrapT)) Problem($"{what}の繰り返しの方法（{s.WrapS}, {s.WrapT}）は使えません");
            }

            /// <summary>色の成分（0～1）</summary>
            private void Unit(string what, float[] values)
            {
                foreach (var v in values)
                {
                    if (!(v >= 0f && v <= 1f))
                    {
                        Problem($"{what}に範囲外の値 {F(v)} があります（0～1）");
                        return;
                    }
                }
            }

            // ------------------------------------------------------------ 画像

            private void Images()
            {
                Count("テクスチャの画像", a.Images.Count, l.MaxTextures, "枚");
                // Mod 独自が使う画像と、変換シェーダーだけが使う画像とで、メモリを別に数える
                // パーティクルの画像も Mod 独自が使う
                var shaderOnly = a.Shaders.OnlyImages(a.Materials.SelectMany(m => m.UsedImages).Concat(a.Particles.Systems.Where(s => s.Image >= 0).Select(s => s.Image)));
                long memory = 0, shaderMemory = 0;
                for (var i = 0; i < a.Images.Count; i++)
                {
                    var im = a.Images[i];
                    var png = im.Format == ImageFormat.Png;
                    var path = $"textures/{i}.{(png ? "png" : "jpg")}";
                    var size = Header(path, im, png);
                    if (size is (int w, int h))
                    {
                        if (w < 1 || w > l.MaxTextureSize || h < 1 || h > l.MaxTextureSize)
                        {
                            OverLimit($"{path} の大きさ {w}×{h} が上限を超えています（1 辺 {N(l.MaxTextureSize)} px まで）");
                        }
                        if (shaderOnly.Contains(i)) shaderMemory += (long)w * h * 4;
                        else memory += (long)w * h * 4;
                    }
                    if (im.Alpha == null) continue;
                    var alphaPath = $"textures/{i}.alpha.png";
                    if (png)
                    {
                        Problem($"{path} は PNG なので、透明度の画像（{alphaPath}）は付けられません");
                        continue;
                    }
                    FileSize(alphaPath, im.Alpha.Length);
                    var alpha = ImageInfo.PngSize(im.Alpha);
                    if (alpha == null) Problem($"{alphaPath} が PNG として読めません");
                    else if (ImageInfo.PngColorType(im.Alpha) != 0) Problem($"{alphaPath} がグレースケールの PNG（色の種類 0）ではありません");
                    else if (size != null && alpha != size) Problem($"{alphaPath} の大きさ {alpha.Value.Width}×{alpha.Value.Height} が本体の {size.Value.Width}×{size.Value.Height} と違います");
                }
                if (memory > l.MaxTextureMemoryBytes)
                {
                    OverLimit($"テクスチャを展開したときのメモリが上限を超えています（{N(memory / (1024 * 1024))} MB。{N(l.MaxTextureMemoryBytes / (1024 * 1024))} MB まで）");
                }
                if (shaderMemory > l.MaxTextureMemoryBytes)
                {
                    OverLimit($"変換シェーダーだけが使うテクスチャを展開したときのメモリが上限を超えています（{N(shaderMemory / (1024 * 1024))} MB。{N(l.MaxTextureMemoryBytes / (1024 * 1024))} MB まで）");
                }
            }

            private void Icons()
            {
                Count("アイコン", a.Icons.Count, l.MaxIcons, "枚");
                for (var i = 0; i < a.Icons.Count; i++)
                {
                    var icon = a.Icons[i];
                    var path = $"icons/{i}.png";
                    if (icon.Format != ImageFormat.Png)
                    {
                        Problem($"{path} は PNG にします（アイコンは PNG だけ）");
                        continue;
                    }
                    if (icon.Alpha != null) Problem($"{path} に透明度の画像は付けられません");
                    if (Header(path, icon, true) is (int w, int h) && (w < 1 || w > l.MaxIconSize || h < 1 || h > l.MaxIconSize))
                    {
                        OverLimit($"{path} の大きさ {w}×{h} が上限を超えています（1 辺 {N(l.MaxIconSize)} px まで）");
                    }
                }
            }

            /// <summary>ファイルの大きさと見出しを確かめ、見出しの大きさを返す。読めなければ null</summary>
            private (int Width, int Height)? Header(string path, Image im, bool png)
            {
                FileSize(path, im.Bytes.Length);
                var size = png ? ImageInfo.PngSize(im.Bytes) : ImageInfo.JpegSize(im.Bytes);
                if (size == null)
                {
                    Problem($"{path} が {(png ? "PNG" : "JPEG")} として読めません");
                    return null;
                }
                if (size.Value.Width != im.Width || size.Value.Height != im.Height)
                {
                    Problem($"{path} の見出しの大きさ {size.Value.Width}×{size.Value.Height} が、指定の {im.Width}×{im.Height} と違います");
                }
                return size;
            }

            private void FileSize(string path, int bytes)
            {
                if (bytes > l.MaxImageFileBytes) OverLimit($"{path} が大きすぎます（{N(bytes)} バイト。{N(l.MaxImageFileBytes)} バイトまで）");
            }

            // ------------------------------------------------------------ gimmick.json

            private void Gimmick()
            {
                var g = a.Gimmick;
                for (var i = 0; i < g.Hidden.Count; i++) Index($"ギミックの hidden の {i} 番目", g.Hidden[i], a.Nodes.Count, "ノード");
                Distinct("ギミックの hidden", g.Hidden, "ノード");
                for (var i = 0; i < g.Disabled.Count; i++)
                {
                    var node = g.Disabled[i];
                    if (Index($"ギミックの disabled の {i} 番目", node, a.Nodes.Count, "ノード") && a.Nodes[node].Mesh < 0) Problem($"ギミックの disabled の {i} 番目のノード {node} 番にはメッシュがありません");
                }
                Distinct("ギミックの disabled", g.Disabled, "ノード");
                for (var i = 0; i < g.DisabledSprings.Count; i++) Index($"ギミックの disabledSprings の {i} 番目", g.DisabledSprings[i], a.Springs.Springs.Count, "揺れもの");
                Distinct("ギミックの disabledSprings", g.DisabledSprings, "揺れもの");
                for (var i = 0; i < g.DisabledConstraints.Count; i++) Index($"ギミックの disabledConstraints の {i} 番目", g.DisabledConstraints[i], a.Constraints.Constraints.Count, "コンストレイント");
                Distinct("ギミックの disabledConstraints", g.DisabledConstraints, "コンストレイント");
                for (var i = 0; i < g.DisabledColliders.Count; i++) Index($"ギミックの disabledColliders の {i} 番目", g.DisabledColliders[i], a.Springs.Colliders.Count, "コライダー");
                Distinct("ギミックの disabledColliders", g.DisabledColliders, "コライダー");
                for (var i = 0; i < g.DisabledSounds.Count; i++) Index($"ギミックの disabledSounds の {i} 番目", g.DisabledSounds[i], a.Sounds.Sources.Count, "音");
                Distinct("ギミックの disabledSounds", g.DisabledSounds, "音");
                for (var i = 0; i < g.DisabledParticleEmissions.Count; i++) Index($"ギミックの disabledParticleEmissions の {i} 番目", g.DisabledParticleEmissions[i], a.Particles.Systems.Count, "パーティクル");
                Distinct("ギミックの disabledParticleEmissions", g.DisabledParticleEmissions, "パーティクル");
                for (var i = 0; i < g.DisabledParticleRenderers.Count; i++) Index($"ギミックの disabledParticleRenderers の {i} 番目", g.DisabledParticleRenderers[i], a.Particles.Systems.Count, "パーティクル");
                Distinct("ギミックの disabledParticleRenderers", g.DisabledParticleRenderers, "パーティクル");

                Count("パラメーター", g.Parameters.Count, l.MaxParameters, "個");
                var names = new HashSet<string>(StringComparer.Ordinal);
                for (var i = 0; i < g.Parameters.Count; i++)
                {
                    var p = g.Parameters[i];
                    Text($"パラメーター {i} 番の名前", p.Name, true);
                    if (p.Name != null && !names.Add(p.Name)) Problem($"パラメーター {i} 番の名前「{p.Name}」は、ほかのパラメーターと同じです");
                    var d = p.Default;
                    var ok = p.Type switch
                    {
                        ParamType.Bool => d == 0f || d == 1f,
                        ParamType.Int => d >= 0f && d <= 255f && d == (float)Math.Round(d),
                        ParamType.Trigger => d == 0f,
                        _ => d >= -1f && d <= 1f,
                    };
                    if (!ok) Problem($"パラメーター {Label(i, p.Name ?? "")}の初期値 {F(d)} は {GimmickWriter.TypeName(p.Type)} の値として範囲外です");
                    if (p.Type == ParamType.Trigger && (p.Saved || p.Synced)) Problem($"パラメーター {Label(i, p.Name ?? "")}はトリガーなので、覚えておくことも同期することもできません");
                    if (p.AnimatorType is ParamType animator && (animator == p.Type || animator == ParamType.Trigger || p.Type == ParamType.Trigger))
                    {
                        Problem($"パラメーター {Label(i, p.Name ?? "")}の FX での型 {GimmickWriter.TypeName(animator)} は使えません（型と違い、どちらもトリガーでないこと）");
                    }
                }

                Count("アニメーション", g.Clips.Count, l.MaxClips, "個");
                for (var i = 0; i < g.Clips.Count; i++) Clip(i, g.Clips[i]);

                Count("レイヤー", g.Layers.Count, l.MaxLayers, "個");
                for (var i = 0; i < g.Layers.Count; i++) Layer(i, g.Layers[i]);

                Count("表情メニュー", g.Menus.Count, l.MaxMenus, "個");
                for (var i = 0; i < g.Menus.Count; i++) Menu(i, g.Menus[i]);

                Count("表情", g.Expressions.Count, l.MaxExpressions, "個");
                for (var i = 0; i < g.Expressions.Count; i++)
                {
                    var e = g.Expressions[i];
                    var what = $"表情 {Label(i, e.Name ?? "")}";
                    Text($"表情 {i} 番の名前", e.Name, false);
                    if (e.Gesture < 0 || e.Gesture > 7) Problem($"{what}のハンドジェスチャーの番号 {e.Gesture} が範囲外です（0～7）");
                    Index($"{what}のアニメーション", e.Clip, g.Clips.Count, "アニメーション", optional: true);
                }

                if (g.Poses != null) CheckPoses(g.Poses);
            }

            private void CheckPoses(Poses p)
            {
                var g = a.Gimmick;
                if (Index("寝姿勢のパラメーター", p.Parameter, g.Parameters.Count, "パラメーター") && g.Parameters[p.Parameter].Type != ParamType.Int)
                {
                    Problem($"寝姿勢のパラメーター {Label(p.Parameter, g.Parameters[p.Parameter].Name ?? "")}が int ではありません");
                }
                if (p.Items.Count == 0) Problem("寝姿勢の items が空です");
                if (p.Items.Count > 255) Problem($"寝姿勢の items が多すぎます（{N(p.Items.Count)} 個。255 個まで）");
                var values = new HashSet<int>();
                for (var i = 0; i < p.Items.Count; i++)
                {
                    var item = p.Items[i];
                    var what = $"寝姿勢の items の {i} 番目";
                    if (item.Value < 1 || item.Value > 255) Problem($"{what}の値 {item.Value} が範囲外です（1～255）");
                    else if (!values.Add(item.Value)) Problem($"{what}の値 {item.Value} がほかの寝姿勢と同じです");
                    var motion = item.Motion ?? "";
                    if (MotionSet.PoseValue(motion) < 0) Problem($"{what}のモーション「{motion}」は寝姿勢の名前（pose.1～pose.255）ではありません");
                    else if (!a.Motions.Motions.Exists(m => m.Name == motion)) Problem($"{what}のモーション「{motion}」が motions.json にありません");
                    Index($"{what}の timeParameter", item.TimeParameter, g.Parameters.Count, "パラメーター", optional: true);
                }
            }

            private void Clip(int index, AnimClip c)
            {
                var what = $"アニメーション {Label(index, c.Name ?? "")}";
                Text($"アニメーション {index} 番の名前", c.Name, false);
                Range($"{what}の長さ（秒）", c.Length, 0f, 3600f);
                Count($"{what}の曲線", c.Tracks.Count, l.MaxTracksPerClip, "本");
                for (var t = 0; t < c.Tracks.Count; t++) Track($"{what}の曲線 {t} 番", c.Tracks[t]);
                if (c.AdditiveReference != null)
                {
                    Index($"{what}の加算の基準のアニメーション", c.AdditiveReference.Clip, a.Gimmick.Clips.Count, "アニメーション");
                    Range($"{what}の加算の基準の時刻（秒）", c.AdditiveReference.Time, 0f, 3600f);
                }
            }

            private void Track(string what, Track t)
            {
                var kind = GimmickWriter.KindName(t.Kind);
                void Forbid(bool present, string key)
                {
                    if (present) Problem($"{what}は kind が {kind} なので {key} は書けません");
                }
                Func<float, string?>? value = null;
                if (!Index($"{what}のノード", t.Node, a.Nodes.Count, "ノード")) return;
                if (t.Kind != TrackKind.SpringEnabled && t.Kind != TrackKind.SpringCollision) Forbid(t.Spring != -1, "spring");
                if (t.Kind != TrackKind.ColliderEnabled) Forbid(t.Collider != -1, "collider");
                if (t.Kind != TrackKind.SoundEnabled) Forbid(t.Sound != -1, "sound");
                if (t.Kind != TrackKind.ParticleEmission && t.Kind != TrackKind.ParticleRenderer) Forbid(t.Particle != -1, "particle");
                var forConstraint = t.Kind == TrackKind.ConstraintEnabled || t.Kind == TrackKind.ConstraintWeight || t.Kind == TrackKind.ConstraintSourceWeight;
                if (!forConstraint) Forbid(t.Constraint != -1, "constraint");
                var meshIndex = a.Nodes[t.Node].Mesh;
                var mesh = meshIndex >= 0 && meshIndex < a.Meshes.Count ? a.Meshes[meshIndex] : null;
                bool NeedMesh(string why)
                {
                    if (mesh != null) return true;
                    Problem($"{what}のノード {t.Node} 番にはメッシュがありません（{why}）");
                    return false;
                }

                switch (t.Kind)
                {
                    case TrackKind.Active:
                    case TrackKind.RendererEnabled:
                        if (t.Kind == TrackKind.RendererEnabled) NeedMesh("表示を切り替えるメッシュ");
                        Forbid(t.Morph != -1, "morph");
                        Forbid(t.Slot != -1, "slot");
                        Forbid(t.Materials.Count > 0, "materials");
                        Forbid(t.Component != -1, "component");
                        value = v => v == 0f || v == 1f ? null : "0 か 1 にします";
                        break;
                    case TrackKind.ConstraintEnabled:
                    case TrackKind.ConstraintWeight:
                    case TrackKind.ConstraintSourceWeight:
                        if (Index($"{what}のコンストレイント", t.Constraint, a.Constraints.Constraints.Count, "コンストレイント"))
                        {
                            var c = a.Constraints.Constraints[t.Constraint];
                            var owner = c.Owner >= 0 ? c.Owner : c.Node;
                            if (owner != t.Node) Problem($"{what}のノード {t.Node} 番は、コンストレイント {Label(t.Constraint, c.Name ?? "")}の部品を持つノード（{owner} 番）ではありません");
                            if (t.Kind == TrackKind.ConstraintSourceWeight) Index($"{what}の source", t.Component, c.Sources.Count, "source ");
                        }
                        if (t.Kind != TrackKind.ConstraintSourceWeight) Forbid(t.Component != -1, "component");
                        Forbid(t.Morph != -1, "morph");
                        Forbid(t.Slot != -1, "slot");
                        Forbid(t.Materials.Count > 0, "materials");
                        if (t.Kind == TrackKind.ConstraintEnabled) value = v => v == 0f || v == 1f ? null : "0 か 1 にします";
                        else if (t.Kind == TrackKind.ConstraintWeight) value = v => v >= 0f && v <= 1f ? null : "0～1 にします";
                        break;
                    case TrackKind.Morph:
                        if (NeedMesh("シェイプキーを動かすメッシュ")) Index($"{what}のシェイプキー", t.Morph, mesh!.MorphNames.Count, "シェイプキー");
                        Forbid(t.Slot != -1, "slot");
                        Forbid(t.Materials.Count > 0, "materials");
                        Forbid(t.Component != -1, "component");
                        value = v => v >= 0f && v <= 1f ? null : "0～1 にします";
                        break;
                    case TrackKind.Material:
                        if (NeedMesh("マテリアルを差し替えるメッシュ")) Index($"{what}のマテリアル枠", t.Slot, mesh!.Primitives.Count, "マテリアル枠");
                        if (t.Materials.Count == 0) Problem($"{what}の materials が空です");
                        for (var i = 0; i < t.Materials.Count; i++) Index($"{what}の materials の {i} 番目", t.Materials[i], a.Materials.Count, "マテリアル");
                        Forbid(t.Morph != -1, "morph");
                        Forbid(t.Component != -1, "component");
                        var count = t.Materials.Count;
                        value = v => v == (float)Math.Round(v) && v >= 0f && v < count ? null : $"materials の中の位置（0～{count - 1}）にします";
                        break;
                    case TrackKind.SpringEnabled:
                    case TrackKind.SpringCollision:
                        if (Index($"{what}の揺れもの", t.Spring, a.Springs.Springs.Count, "揺れもの"))
                        {
                            var s = a.Springs.Springs[t.Spring];
                            var owner = s.Owner >= 0 ? s.Owner : s.Root;
                            if (owner != t.Node) Problem($"{what}のノード {t.Node} 番は、揺れもの {Label(t.Spring, s.Name ?? "")}の部品を持つノード（{owner} 番）ではありません");
                        }
                        Forbid(t.Morph != -1, "morph");
                        Forbid(t.Slot != -1, "slot");
                        Forbid(t.Materials.Count > 0, "materials");
                        Forbid(t.Component != -1, "component");
                        if (t.Kind == TrackKind.SpringEnabled) value = v => v == 0f || v == 1f ? null : "0 か 1 にします";
                        else value = v => v == 0f || v == 1f || v == 2f || v == 3f ? null : "0〜3（0 が none、1 が all、2 が self、3 が others）にします";
                        break;
                    case TrackKind.SoundEnabled:
                        if (Index($"{what}の音", t.Sound, a.Sounds.Sources.Count, "音"))
                        {
                            var s = a.Sounds.Sources[t.Sound];
                            if (s.Node != t.Node) Problem($"{what}のノード {t.Node} 番は、音 {Label(t.Sound, s.Name)}を鳴らすノード（{s.Node} 番）ではありません");
                        }
                        Forbid(t.Morph != -1, "morph");
                        Forbid(t.Slot != -1, "slot");
                        Forbid(t.Materials.Count > 0, "materials");
                        Forbid(t.Component != -1, "component");
                        value = v => v == 0f || v == 1f ? null : "0 か 1 にします";
                        break;
                    case TrackKind.ColliderEnabled:
                        if (Index($"{what}のコライダー", t.Collider, a.Springs.Colliders.Count, "コライダー"))
                        {
                            var c = a.Springs.Colliders[t.Collider];
                            if (c.Node != t.Node) Problem($"{what}のノード {t.Node} 番は、コライダー {Label(t.Collider, c.Name ?? "")}を付けるノード（{c.Node} 番）ではありません");
                        }
                        Forbid(t.Morph != -1, "morph");
                        Forbid(t.Slot != -1, "slot");
                        Forbid(t.Materials.Count > 0, "materials");
                        Forbid(t.Component != -1, "component");
                        value = v => v == 0f || v == 1f ? null : "0 か 1 にします";
                        break;
                    case TrackKind.ParticleEmission:
                    case TrackKind.ParticleRenderer:
                        if (Index($"{what}のパーティクル", t.Particle, a.Particles.Systems.Count, "パーティクル"))
                        {
                            var p = a.Particles.Systems[t.Particle];
                            if (p.Node != t.Node) Problem($"{what}のノード {t.Node} 番は、パーティクル {Label(t.Particle, p.Name)}を出すノード（{p.Node} 番）ではありません");
                        }
                        Forbid(t.Morph != -1, "morph");
                        Forbid(t.Slot != -1, "slot");
                        Forbid(t.Materials.Count > 0, "materials");
                        Forbid(t.Component != -1, "component");
                        value = v => v == 0f || v == 1f ? null : "0 か 1 にします";
                        break;
                    default:
                        var max = t.Kind == TrackKind.Rotation ? 3 : 2;
                        if (t.Component < 0 || t.Component > max) Problem($"{what}の component {t.Component} が範囲外です（0～{max}）");
                        Forbid(t.Morph != -1, "morph");
                        Forbid(t.Slot != -1, "slot");
                        Forbid(t.Materials.Count > 0, "materials");
                        break;
                }
                Keys(what, t.Keys, false, value);
            }

            private void Layer(int index, AnimLayer layer)
            {
                var g = a.Gimmick;
                var what = $"レイヤー {Label(index, layer.Name ?? "")}";
                Text($"レイヤー {index} 番の名前", layer.Name, false);
                Range($"{what}の重み", layer.Weight, 0f, 1f);
                if (layer.Mask != null)
                {
                    for (var i = 0; i < layer.Mask.Count; i++) Index($"{what}のマスクの {i} 番目", layer.Mask[i], a.Nodes.Count, "ノード");
                    Distinct($"{what}のマスク", layer.Mask, "ノード");
                }
                Count($"{what}の状態", layer.States.Count, l.MaxStatesPerLayer, "個");
                if (layer.States.Count > 0) Index($"{what}の最初の状態", layer.DefaultState, layer.States.Count, "状態");
                Count($"{what}の入口の遷移", layer.Entry.Count, l.MaxTransitions, "個");
                for (var e = 0; e < layer.Entry.Count; e++)
                {
                    Index($"{what}の入口の遷移 {e} 番の行き先", layer.Entry[e].Destination, layer.States.Count, "状態");
                    Conditions($"{what}の入口の遷移 {e} 番", layer.Entry[e].Conditions);
                }
                for (var s = 0; s < layer.States.Count; s++)
                {
                    var state = layer.States[s];
                    var sw = $"{what}の状態 {Label(s, state.Name ?? "")}";
                    Text($"{what}の状態 {s} 番の名前", state.Name, false);
                    Number($"{sw}の速さ", state.Speed);
                    Index($"{sw}の timeParameter", state.TimeParameter, g.Parameters.Count, "パラメーター", optional: true);
                    if (Index($"{sw}の speedParameter", state.SpeedParameter, g.Parameters.Count, "パラメーター", optional: true) && state.SpeedParameter >= 0)
                    {
                        var sp = g.Parameters[state.SpeedParameter];
                        if ((sp.AnimatorType ?? sp.Type) != ParamType.Float) Problem($"{sw}の speedParameter {Label(state.SpeedParameter, sp.Name ?? "")}が FX で float ではありません");
                    }
                    if (state.Motion != null)
                    {
                        var count = 0;
                        Motion($"{sw}の motion", state.Motion, 0, ref count);
                        Count($"{sw}の motion の中のアニメーションとブレンドツリー", count, l.MaxBlendMotions, "個");
                    }
                    Transitions($"{sw}の遷移", state.Transitions, layer.States.Count);
                }
                Transitions($"{what}の anyState", layer.AnyState, layer.States.Count);
            }

            /// <summary>状態で流すもの。ブレンドツリーは子へたどり、<paramref name="count"/> にアニメーションとブレンドツリーの数を足す</summary>
            private void Motion(string what, Motion m, int depth, ref int count)
            {
                var g = a.Gimmick;
                what = Sp(what);
                count++;
                switch (m)
                {
                    case ClipMotion c:
                        Index($"{what}のアニメーション", c.Clip, g.Clips.Count, "アニメーション");
                        break;
                    case BlendTreeMotion b:
                        if (depth + 1 > l.MaxBlendDepth)
                        {
                            OverLimit($"{what}のブレンドツリーの入れ子が深すぎます（{N(l.MaxBlendDepth)} 段まで）");
                            return;
                        }
                        var plane = b.Type != BlendType.Simple1D && b.Type != BlendType.Direct;
                        if (b.Type != BlendType.Direct) Index($"{what}のパラメーター", b.Parameter, g.Parameters.Count, "パラメーター");
                        if (plane) Index($"{what}の縦のパラメーター", b.ParameterY, g.Parameters.Count, "パラメーター");
                        Count($"{what}の子", b.Children.Count, l.MaxBlendChildren, "個");
                        for (var c = 0; c < b.Children.Count; c++)
                        {
                            var child = b.Children[c];
                            var cw = $"{what}の子 {c} 番";
                            if (b.Type == BlendType.Simple1D) Number($"{cw}のしきい値", child.Threshold);
                            if (plane)
                            {
                                Number($"{cw}の点の x", child.X);
                                Number($"{cw}の点の y", child.Y);
                            }
                            if (b.Type == BlendType.Direct) Index($"{cw}のパラメーター", child.Parameter, g.Parameters.Count, "パラメーター");
                            if (!(child.TimeScale >= BlendChild.MinTimeScale && child.TimeScale <= BlendChild.MaxTimeScale)) Problem($"{cw}の速さ {F(child.TimeScale)} が範囲外です（0.001～1000）");
                            Range($"{cw}の周期のずれ", child.CycleOffset, -BlendChild.MaxCycleOffset, BlendChild.MaxCycleOffset);
                            if (child.Motion == null) Problem($"{Sp(cw)}に motion がありません");
                            else Motion(cw, child.Motion, depth + 1, ref count);
                        }
                        break;
                    default:
                        Problem($"{what}の種類 {m.GetType().Name} は書けません");
                        break;
                }
            }

            private void Transitions(string what, List<Transition> list, int stateCount)
            {
                var g = a.Gimmick;
                Count(what, list.Count, l.MaxTransitions, "個");
                for (var i = 0; i < list.Count; i++)
                {
                    var t = list[i];
                    var tw = $"{what} {i} 番";
                    Index($"{tw}の行き先", t.Destination, stateCount, "状態", optional: true);
                    Number($"{tw}の終了時刻", t.ExitTime);
                    Range($"{tw}の切り替えの秒数", t.Duration, 0f, 60f);
                    Range($"{tw}のオフセット", t.Offset, 0f, 1f);
                    Conditions(tw, t.Conditions);
                    Count($"{tw}の行き先の分かれ", t.Branches.Count, l.MaxTransitions, "個");
                    for (var b = 0; b < t.Branches.Count; b++)
                    {
                        Index($"{tw}の行き先の分かれ {b} 番の行き先", t.Branches[b].Destination, stateCount, "状態", optional: true);
                        Conditions($"{tw}の行き先の分かれ {b} 番", t.Branches[b].Conditions);
                    }
                }
            }

            private void Conditions(string what, List<Condition> list)
            {
                var g = a.Gimmick;
                Count($"{what}の条件", list.Count, l.MaxConditions, "個");
                for (var c = 0; c < list.Count; c++)
                {
                    var p = list[c].Parameter;
                    if (Index($"{what}の条件 {c} 番のパラメーター", p, g.Parameters.Count, "パラメーター") && g.Parameters[p].Type == ParamType.Trigger && list[c].Mode != ConditionMode.If)
                    {
                        Problem($"{what}の条件 {c} 番はトリガーのパラメーターなので、if だけが使えます");
                    }
                    Number($"{what}の条件 {c} 番のしきい値", list[c].Threshold);
                }
            }

            private void Menu(int index, ExpressionMenu menu)
            {
                var g = a.Gimmick;
                var what = $"表情メニュー {Label(index, menu.Name ?? "")}";
                Text($"表情メニュー {index} 番の名前", menu.Name, false);
                Count($"{what}の項目", menu.Controls.Count, l.MaxMenuControls, "個");
                for (var i = 0; i < menu.Controls.Count; i++)
                {
                    var c = menu.Controls[i];
                    var cw = $"{what}の項目 {Label(i, c.Name ?? "")}";
                    Text($"{what}の項目 {i} 番の名前", c.Name, false);
                    Index($"{cw}のパラメーター", c.Parameter, g.Parameters.Count, "パラメーター", optional: true);
                    Number($"{cw}の値", c.Value);
                    Index($"{cw}のアイコン", c.Icon, a.Icons.Count, "アイコン", optional: true);
                    Count($"{cw}のつまみのパラメーター", c.SubParameters.Count, l.MaxSubParameters, "個");
                    for (var s = 0; s < c.SubParameters.Count; s++) Index($"{cw}のつまみのパラメーター {s} 番目", c.SubParameters[s], g.Parameters.Count, "パラメーター");
                    Index($"{cw}のサブメニュー", c.SubMenu, g.Menus.Count, "表情メニュー", optional: true);
                }
            }

            // ------------------------------------------------------------ springs.json

            private void Springs()
            {
                var set = a.Springs;
                Count("揺れもの", set.Springs.Count, l.MaxSpringChains, "個");
                Count("揺れもののコライダー", set.Colliders.Count, l.MaxColliders, "個");
                var globals = 0;
                for (var i = 0; i < set.Colliders.Count; i++)
                {
                    var c = set.Colliders[i];
                    var what = $"コライダー {Label(i, c.Name ?? "")}";
                    Text($"コライダー {i} 番の名前", c.Name, false);
                    Index($"{what}のノード", c.Node, a.Nodes.Count, "ノード");
                    Number($"{what}の半径", c.Radius);
                    Number($"{what}の長さ", c.Height);
                    Vec($"{what}の位置", c.Position);
                    var q = c.Rotation;
                    if (!Finite(q.X) || !Finite(q.Y) || !Finite(q.Z) || !Finite(q.W) || q.LengthSquared() == 0f) Problem($"{what}の回転が正しいクォータニオンではありません");
                    if (!c.Global) continue;
                    if (c.Shape == ColliderShape.Plane) Problem($"{what}は平面なので global にできません（sphere と capsule だけ）");
                    globals++;
                }
                Count("global のコライダー", globals, l.MaxGlobalColliders, "個");

                var handNames = new HashSet<string>();
                for (var i = 0; i < set.HandColliders.Count; i++)
                {
                    var c = set.HandColliders[i];
                    var what = $"手のコライダー {Label(i, c.Name ?? "")}";
                    if (Array.IndexOf(HandCollider.Names, c.Name) < 0) Problem($"{what}の名前が {string.Join("・", HandCollider.Names)} のどれでもありません");
                    else if (!handNames.Add(c.Name!)) Problem($"{what}が重なっています");
                    Index($"{what}のノード", c.Node, a.Nodes.Count, "ノード");
                    Number($"{what}の半径", c.Radius);
                    Number($"{what}の長さ", c.Height);
                    if (c.Radius < 0f || c.Height < 0f) Problem($"{what}の半径か長さが負です");
                    if (c.IsFinger) continue;
                    Vec($"{what}の位置", c.Position);
                    var q = c.Rotation;
                    if (!Finite(q.X) || !Finite(q.Y) || !Finite(q.Z) || !Finite(q.W) || q.LengthSquared() == 0f) Problem($"{what}の回転が正しいクォータニオンではありません");
                }

                for (var i = 0; i < set.Springs.Count; i++)
                {
                    var s = set.Springs[i];
                    var what = $"揺れもの {Label(i, s.Name ?? "")}";
                    Text($"揺れもの {i} 番の名前", s.Name, false);
                    Index($"{what}の根元のノード", s.Root, a.Nodes.Count, "ノード");
                    Index($"{what}の owner のノード", s.Owner, a.Nodes.Count, "ノード", optional: true);
                    for (var k = 0; k < s.Ignore.Count; k++) Index($"{what}の ignore の {k} 番目", s.Ignore[k], a.Nodes.Count, "ノード");
                    Distinct($"{what}の ignore", s.Ignore, "ノード");
                    if (s.Endpoint is Vector3 endpoint) Vec($"{what}の endpoint", endpoint);
                    Value(what, "pull", s.Pull);
                    Value(what, "spring", s.SpringForce);
                    Value(what, "momentum", s.Momentum);
                    Value(what, "stiffness", s.Stiffness);
                    Value(what, "gravity", s.Gravity);
                    Value(what, "gravityFalloff", s.GravityFalloff);
                    Value(what, "immobile", s.Immobile);
                    if (s.Limit != null)
                    {
                        Value(what, "limit.maxAngle", s.Limit.MaxAngle);
                        Value(what, "limit.maxPitch", s.Limit.MaxPitch);
                        Value(what, "limit.maxYaw", s.Limit.MaxYaw);
                        Vec($"{what}の limit.rotation", s.Limit.Rotation);
                    }
                    Value(what, "radius", s.Radius);
                    for (var k = 0; k < s.Colliders.Count; k++) Index($"{what}の colliders の {k} 番目", s.Colliders[k], set.Colliders.Count, "コライダー");
                    Distinct($"{what}の colliders", s.Colliders, "コライダー");
                    Value(what, "stretchMotion", s.StretchMotion);
                    Value(what, "maxStretch", s.MaxStretch);
                    Value(what, "maxSquish", s.MaxSquish);
                    Value(what, "grabMovement", s.GrabMovement);
                    if (s.Parameter != null) Text($"{what}の parameter", s.Parameter, true);
                }
                VrmSprings();
            }

            /// <summary>VRM のスプリングボーンの 1 つの鎖に持てる関節の数</summary>
            public const int MaxVrmJoints = 256;

            /// <summary>
            /// VRM のスプリングボーン（設計書「VRM の揺れもの（スプリングボーン）の計算」）。関節は 1〜<see cref="MaxVrmJoints"/> 個（1 つなら tail が要る）で、次の関節は前の関節の子孫、
            /// どの関節もほかの関節（ほかの鎖のものも）と重ならない。center は最初の関節かその祖先。値は回る関節だけ確かめる
            /// </summary>
            private void VrmSprings()
            {
                var set = a.Springs;
                Count("VRM の揺れもの", set.VrmSprings.Count, l.MaxSpringChains, "個");
                Count("VRM の揺れもののコライダー", set.VrmColliders.Count, l.MaxColliders, "個");
                for (var i = 0; i < set.VrmColliders.Count; i++)
                {
                    var c = set.VrmColliders[i];
                    var what = $"VRM のコライダー {i} 番";
                    Index($"{what}のノード", c.Node, a.Nodes.Count, "ノード");
                    Vec($"{what}の offset", c.Offset);
                    if (c.Shape == VrmColliderShape.Capsule) Vec($"{what}の tail", c.Tail);
                    Range($"{what}の半径", c.Radius, 0f, float.MaxValue);
                }
                var parents = new int[a.Nodes.Count];
                Array.Fill(parents, -1);
                for (var i = 0; i < a.Nodes.Count; i++)
                {
                    foreach (var c in a.Nodes[i].Children) if (c >= 0 && c < parents.Length) parents[c] = i;
                }
                bool Below(int ancestor, int node)
                {
                    for (var n = parents[node]; n >= 0; n = parents[n]) if (n == ancestor) return true;
                    return false;
                }
                var used = new HashSet<int>();
                for (var i = 0; i < set.VrmSprings.Count; i++)
                {
                    var s = set.VrmSprings[i];
                    var what = $"VRM の揺れもの {Label(i, s.Name ?? "")}";
                    Text($"VRM の揺れもの {i} 番の名前", s.Name, false);
                    if (s.Joints.Count < 2 && !(s.Joints.Count == 1 && s.Joints[0].Tail != null)) Problem($"{what}に回る関節がありません（関節が 1 つなら tail が要ります）");
                    Count($"{what}の関節", s.Joints.Count, MaxVrmJoints, "個");
                    var nodesOk = true;
                    for (var k = 0; k < s.Joints.Count; k++)
                    {
                        var j = s.Joints[k];
                        var jw = $"{what}の関節 {k} 番";
                        if (!Index($"{jw}のノード", j.Node, a.Nodes.Count, "ノード"))
                        {
                            nodesOk = false;
                            continue;
                        }
                        if (!used.Add(j.Node)) Problem($"{jw}のノードが、ほかの関節と重なっています");
                        var last = k == s.Joints.Count - 1;
                        if (!last && j.Tail != null) Problem($"{jw}は最後の関節でないので tail を持てません");
                        if (last && j.Tail == null) continue;
                        Range($"{jw}の hitRadius", j.HitRadius, 0f, float.MaxValue);
                        Range($"{jw}の stiffness", j.Stiffness, 0f, float.MaxValue);
                        Range($"{jw}の gravityPower", j.GravityPower, 0f, float.MaxValue);
                        Vec($"{jw}の gravityDir", j.GravityDir);
                        Range($"{jw}の dragForce", j.DragForce, 0f, 1f);
                        if (j.Tail is { } tail) Vec($"{jw}の tail", tail);
                    }
                    if (nodesOk)
                    {
                        for (var k = 1; k < s.Joints.Count; k++)
                        {
                            if (!Below(s.Joints[k - 1].Node, s.Joints[k].Node)) Problem($"{what}の関節 {k} 番が、関節 {k - 1} 番の子孫ではありません");
                        }
                    }
                    if (s.Center >= 0 && Index($"{what}の center", s.Center, a.Nodes.Count, "ノード") && nodesOk && s.Joints.Count > 0)
                    {
                        var first = s.Joints[0].Node;
                        if (s.Center != first && !Below(s.Center, first)) Problem($"{what}の center が、最初の関節かその祖先ではありません");
                    }
                    for (var k = 0; k < s.Colliders.Count; k++) Index($"{what}の colliders の {k} 番目", s.Colliders[k], set.VrmColliders.Count, "コライダー");
                    Distinct($"{what}の colliders", s.Colliders, "コライダー");
                }
            }

            /// <summary>揺れものの数値の欄と、あれば鎖の位置ごとの倍率の曲線</summary>
            private void Value(string what, string key, SpringValue? v)
            {
                if (v == null)
                {
                    Problem($"{what}の {key} がありません");
                    return;
                }
                Number($"{what}の {key}", v.Value);
                if (v.Curve != null) Keys($"{what}の {key}Curve", v.Curve, true);
            }

            // ------------------------------------------------------------ constraints.json

            private void Constraints()
            {
                var list = a.Constraints.Constraints;
                Count("コンストレイント", list.Count, l.MaxConstraints, "個");
                for (var i = 0; i < list.Count; i++)
                {
                    var c = list[i];
                    var what = $"コンストレイント {Label(i, c.Name ?? "")}";
                    Text($"コンストレイント {i} 番の名前", c.Name, true);
                    var nodeOk = Index($"{what}のノード", c.Node, a.Nodes.Count, "ノード");
                    if (c.Owner != -1) Index($"{what}の部品を持つノード", c.Owner, a.Nodes.Count, "ノード");
                    Range($"{what}の weight", c.Weight, 0f, 1f);
                    Range($"{what}の smoothing", c.Smoothing, 0f, 3600f);
                    if (c.Sources.Count == 0 && !c.FreezeToWorld) Problem($"{what}に source がありません");
                    Count($"{what}の source", c.Sources.Count, l.MaxConstraintSources, "個");
                    for (var k = 0; k < c.Sources.Count; k++)
                    {
                        var s = c.Sources[k];
                        var sw = $"{what}の source の {k} 番目";
                        // 自分のノードも指せる（今の姿勢を使う）
                        Index($"{sw}のノード", s.Node, a.Nodes.Count, "ノード");
                        // source の重みは合計で割って使うので、負や 1 より大きい値も許す（Unity のデータにある）
                        Number($"{sw}の weight", s.Weight);
                        if (c.Type != ConstraintType.Parent) continue;
                        Vec($"{sw}の位置のずれ", s.Position);
                        Quat($"{sw}の回転のずれ", s.Rotation);
                    }
                    Axes($"{what}の位置の成分", c.PositionAxes);
                    Axes($"{what}の回転の成分", c.RotationAxes);
                    Axes($"{what}の拡大率の成分", c.ScaleAxes);
                    Vec($"{what}の rest の位置", c.RestPosition);
                    Quat($"{what}の rest の回転", c.RestRotation);
                    Vec($"{what}の rest の拡大率", c.RestScale);
                    Vec($"{what}の位置の offset", c.PositionOffset);
                    Quat($"{what}の回転の offset", c.RotationOffset);
                    Vec($"{what}の拡大率の offset", c.ScaleOffset);
                    switch (c.Type)
                    {
                        case ConstraintType.Aim:
                            NonZero($"{what}の aim", c.AimAxis);
                            NonZero($"{what}の up", c.UpAxis);
                            if (ConstraintsWriter.UsesVector(c.WorldUp)) NonZero($"{what}の worldUpVector", c.WorldUpVector);
                            if (ConstraintsWriter.UsesNode(c.WorldUp)) UpNode(what, c, nodeOk, false);
                            if (c.LocalSpace && c.WorldUp == WorldUp.None) Problem($"{what}は worldUp が none なので localSpace にできません");
                            break;
                        case ConstraintType.LookAt:
                            Number($"{what}の roll", c.Roll);
                            UpNode(what, c, nodeOk, true);
                            break;
                        case ConstraintType.VrmRoll:
                        case ConstraintType.VrmAim:
                        case ConstraintType.VrmRotation:
                            VrmConstraint(what, c, nodeOk);
                            break;
                    }
                }
            }

            /// <summary>VRM のコンストレイント: source は自分以外の 1 つ、VRChat だけの欄は使わない、軸は決まった向き</summary>
            private void VrmConstraint(string what, Constraint c, bool nodeOk)
            {
                if (c.Sources.Count != 1) Problem($"{what}の source は 1 つにします（{c.Sources.Count} 個あります）");
                else if (nodeOk && c.Sources[0].Node == c.Node) Problem($"{what}の source が自分のノードを指しています");
                if (c.LocalSpace || c.FreezeToWorld || c.Smoothing != 0f) Problem($"{what}は VRM のコンストレイントなので、localSpace・freezeToWorld・smoothing を使えません");
                var axis = ConstraintsWriter.AxisName(c.VrmAxis);
                if (c.Type == ConstraintType.VrmRoll && axis is not ("+x" or "+y" or "+z")) Problem($"{what}の軸が +X・+Y・+Z のどれかではありません");
                if (c.Type == ConstraintType.VrmAim && axis == null) Problem($"{what}の軸が ±X・±Y・±Z のどれかではありません");
            }

            private void Axes(string what, bool[]? axes)
            {
                if (axes == null || axes.Length != 3) Problem($"{what}が 3 つの真偽ではありません");
            }

            private void Quat(string what, Quaternion q)
            {
                if (!Finite(q.X) || !Finite(q.Y) || !Finite(q.Z) || !Finite(q.W) || q.LengthSquared() == 0f) Problem($"{what}が正しいクォータニオンではありません");
            }

            private void NonZero(string what, Vector3 v)
            {
                Vec(what, v);
                if (v.LengthSquared() == 0f) Problem($"{Sp(what)}の長さが 0 です");
            }

            private void UpNode(string what, Constraint c, bool nodeOk, bool optional)
            {
                if (Index($"{what}の upNode", c.UpNode, a.Nodes.Count, "ノード", optional) && nodeOk && c.UpNode == c.Node) Problem($"{what}の upNode が自分のノードを指しています");
            }

            // ------------------------------------------------------------ motions.json

            private void Motions()
            {
                var set = a.Motions;
                if (set.IsEmpty) return;
                if (set.Fps < MotionSet.MinFps || set.Fps > MotionSet.MaxFps) Problem($"モーションの fps {set.Fps} が {MotionSet.MinFps}〜{MotionSet.MaxFps} の外です");
                Count("モーション", set.Motions.Count, l.MaxMotions, "個");
                var seen = new HashSet<string>();
                for (var i = 0; i < set.Motions.Count; i++)
                {
                    var m = set.Motions[i];
                    var name = m.Name ?? "";
                    var what = $"モーション {Label(i, name)}";
                    if (!MotionSet.IsName(name)) Problem($"{what}は状態の名前ではありません（{string.Join("・", MotionSet.Names)}・hand.left.0～7・hand.right.0～7・pose.1～255）");
                    else if (!seen.Add(name)) Problem($"{what}と同じ名前のモーションがほかにもあります");
                    var hand = MotionSet.HandOf(name);
                    if (m.Frames < 1) Problem($"{what}のフレームの数 {m.Frames} が 1 より少ないです");
                    Count($"{what}のフレーム", m.Frames, l.MaxMotionFrames, "個");
                    foreach (var kv in m.Rotations)
                    {
                        var bw = $"{what}の bones.{kv.Key.JsonName()}";
                        if (!a.Humanoid.ContainsKey(kv.Key)) Problem($"{bw} は Humanoid の対応に無い骨です");
                        if (hand is (bool left, _) && !MotionSet.IsFingerOf(kv.Key, left)) Problem($"{bw} は{(left ? "左" : "右")}手の指の骨ではありません（手の形に書けるのはその手の指だけ）");
                        var rotations = kv.Value ?? Array.Empty<Quaternion>();
                        Frames(bw, rotations.Length, m.Frames);
                        for (var k = 0; k < rotations.Length; k++) Quat($"{Sp(bw)}の {k} 番のフレーム", rotations[k]);
                    }
                    if (m.Hips == null) continue;
                    if (hand != null) Problem($"{what}は手の形なので hips は書けません");
                    Frames($"{what}の hips", m.Hips.Length, m.Frames);
                    for (var k = 0; k < m.Hips.Length; k++)
                    {
                        var v = m.Hips[k];
                        var hw = $"{what}の hips の {k} 番のフレーム";
                        Vec(hw, v);
                        if (Math.Abs(v.X) > MotionSet.MaxHips || Math.Abs(v.Y) > MotionSet.MaxHips || Math.Abs(v.Z) > MotionSet.MaxHips) Problem($"{hw}が ±{MotionSet.MaxHips} m を超えています");
                    }
                }
            }

            /// <summary>フレームごとの値の数。フレームの数か、ずっと同じなら 1</summary>
            private void Frames(string what, int count, int frames)
            {
                if (count != frames && count != 1) Problem($"{Sp(what)}の数 {count} がフレームの数（{frames}）でも 1 でもありません");
            }

            // ------------------------------------------------------------ shaders.json

            /// <summary>uniform・テクスチャの欄・キーワード・パスの名前（読む側と同じ。英字か _ で始まる英数字と _、64 文字まで）</summary>
            private static readonly System.Text.RegularExpressions.Regex ShaderName = new System.Text.RegularExpressions.Regex("^[A-Za-z_][A-Za-z0-9_]{0,63}$");

            private void GlslName(string what, string s)
            {
                if (!ShaderName.IsMatch(s)) Problem($"{Sp(what)}の「{s}」は名前として使えません（英字か _ で始まる英数字と _、64 文字まで）");
            }

            private void Sounds()
            {
                var set = a.Sounds;
                Count("音を鳴らす場所", set.Sources.Count, l.MaxSoundSources, "個");
                Count("音のファイル", set.Clips.Count, l.MaxSoundClips, "個");
                long bytes = 0;
                var used = new bool[set.Clips.Count];
                var channels = new int[set.Clips.Count];
                for (var i = 0; i < set.Clips.Count; i++)
                {
                    var c = set.Clips[i];
                    var what = $"音のファイル {Label(i, c.Name)}";
                    Text($"音のファイル {i} 番の名前", c.Name, false);
                    bytes += c.Wav.Length;
                    if (c.Wav.Length > l.MaxSoundClipBytes) OverLimit($"{what}が大きすぎます（{N(c.Wav.Length)} バイト。{N(l.MaxSoundClipBytes)} バイトまで）");
                    var info = ImaAdpcm.Info(c.Wav);
                    if (info == null) Problem($"{what}が決まりどおりの IMA ADPCM の WAV ではありません（1 か 2 チャンネル、{N(ImaAdpcm.MinSampleRate)}～{N(ImaAdpcm.MaxSampleRate)} Hz）");
                    else channels[i] = info.Channels;
                }
                if (bytes > l.MaxSoundClipsBytes) OverLimit($"音のファイルの合計が大きすぎます（{N(bytes)} バイト。{N(l.MaxSoundClipsBytes)} バイトまで）");
                for (var i = 0; i < set.Sources.Count; i++)
                {
                    var s = set.Sources[i];
                    var what = $"音 {Label(i, s.Name)}";
                    Text($"音 {i} 番の名前", s.Name, false);
                    Index($"{what}のノード", s.Node, a.Nodes.Count, "ノード");
                    if (Index($"{what}の音のファイル", s.Clip, set.Clips.Count, "音のファイル"))
                    {
                        used[s.Clip] = true;
                        if (s.SpatialBlend > 0f && channels[s.Clip] == 2) Problem($"{what}は場所から聞こえる音（spatialBlend が 0 より大きい）なので、音のファイルを 1 チャンネルにします");
                    }
                    Range($"{what}の volume", s.Volume, 0f, 1f);
                    Range($"{what}の pitch", s.Pitch, 0.5f, 2f);
                    Range($"{what}の spatialBlend", s.SpatialBlend, 0f, 1f);
                    Range($"{what}の minDistance", s.MinDistance, 0f, 1_000_000f);
                    Range($"{what}の maxDistance", s.MaxDistance, 0f, 1_000_000f);
                    if (s.MaxDistance < s.MinDistance) Problem($"{what}の maxDistance {F(s.MaxDistance)} が minDistance {F(s.MinDistance)} より小さいです");
                }
                for (var i = 0; i < used.Length; i++) if (!used[i]) Problem($"音のファイル {Label(i, set.Clips[i].Name)}をどの音も使っていません");
            }

            // ------------------------------------------------------------ particles.json

            private void Particles()
            {
                var set = a.Particles;
                Count("パーティクル", set.Systems.Count, l.MaxParticleSystems, "個");
                for (var i = 0; i < set.Systems.Count; i++)
                {
                    var s = set.Systems[i];
                    var what = $"パーティクル {Label(i, s.Name)}";
                    Text($"パーティクル {i} 番の名前", s.Name, false);
                    Index($"{what}のノード", s.Node, a.Nodes.Count, "ノード");
                    Positive($"{what}の duration", s.Duration, MaxTime);
                    Range($"{what}の startDelay", s.StartDelay, 0f, MaxTime);
                    Between($"{what}の lifetime", s.Lifetime, 0f, MaxTime, positive: true);
                    Between($"{what}の speed", s.Speed, -MaxSpeed, MaxSpeed);
                    Between($"{what}の size", s.Size, 0f, MaxLength);
                    Rgba($"{what}の color の 1 つ目", s.ColorMin, 1f);
                    Rgba($"{what}の color の 2 つ目", s.ColorMax, 1f);
                    Range($"{what}の gravity", s.Gravity, -MaxGravity, MaxGravity);
                    Positive($"{what}の simulationSpeed", s.SimulationSpeed, MaxSimulationSpeed);
                    if (s.MaxParticles < 0) Problem($"{what}の maxParticles {s.MaxParticles} が負です");
                    else if (s.MaxParticles > l.MaxParticlesPerSystem) OverLimit($"{what}の maxParticles が多すぎます（{N(s.MaxParticles)} 個。{N(l.MaxParticlesPerSystem)} 個まで）");
                    Range($"{what}の rate", s.Rate, 0f, MaxRate);
                    Count($"{what}のバースト", s.Bursts.Count, l.MaxParticleBursts, "個");
                    for (var b = 0; b < s.Bursts.Count; b++) Burst($"{what}のバースト {b} 番", s.Bursts[b]);
                    if (s.Shape != null) Shape($"{what}の shape", s.Shape);
                    if (s.ColorOverLifetime != null) Gradient($"{what}の colorOverLifetime", s.ColorOverLifetime);
                    if (s.SizeOverLifetime != null)
                    {
                        var keys = s.SizeOverLifetime;
                        Keys($"{what}の sizeOverLifetime", keys, false);
                        for (var k = 0; k + 3 < keys.Length; k += 4)
                        {
                            if (Finite(keys[k]) && !(keys[k] >= 0f && keys[k] <= 1f)) Problem($"{what}の sizeOverLifetime の {k / 4} 番目のキーの時刻 {F(keys[k])} が範囲外です（0～1）");
                        }
                    }
                    Index($"{what}の画像", s.Image, a.Images.Count, "画像", optional: true);
                    Rgba($"{what}の tint", s.Tint, MaxTint);
                }
            }

            /// <summary>パーティクルの時間（秒）の上限</summary>
            private const float MaxTime = 100_000f;

            private const float MaxSpeed = 100_000f, MaxLength = 100_000f, MaxGravity = 1_000f, MaxSimulationSpeed = 100f, MaxRate = 100_000f, MaxTint = 16f;

            /// <summary>Unity のバーストの数は 16 ビットの整数</summary>
            private const int MaxBurstCount = 32767, MaxBurstCycles = 100_000;

            /// <summary>0 より大きく <paramref name="max"/> まで</summary>
            private void Positive(string what, float v, float max)
            {
                if (!(v > 0f && v <= max)) Problem($"{what} {F(v)} が範囲外です（0 より大きく {F(max)} まで）");
            }

            private void Between(string what, FloatRange r, float min, float max, bool positive = false)
            {
                var w = Sp(what);
                if (positive)
                {
                    Positive($"{w}の最小", r.Min, max);
                    Positive($"{w}の最大", r.Max, max);
                }
                else
                {
                    Range($"{w}の最小", r.Min, min, max);
                    Range($"{w}の最大", r.Max, min, max);
                }
                if (r.Max < r.Min) Problem($"{w}の最大 {F(r.Max)} が最小 {F(r.Min)} より小さいです");
            }

            private void Rgba(string what, Vector4 c, float max)
            {
                if (!(c.X >= 0f && c.X <= max && c.Y >= 0f && c.Y <= max && c.Z >= 0f && c.Z <= max && c.W >= 0f && c.W <= max))
                {
                    Problem($"{Sp(what)}の値が範囲外です（どれも 0～{F(max)}）");
                }
            }

            private void Burst(string what, ParticleBurst b)
            {
                Range($"{what}の time", b.Time, 0f, MaxTime);
                if (b.MinCount < 0 || b.MaxCount > MaxBurstCount || b.MaxCount < b.MinCount) Problem($"{what}の count {b.MinCount}～{b.MaxCount} が範囲外です（0～{N(MaxBurstCount)} で、最小が最大以下）");
                if (b.Cycles < 1 || b.Cycles > MaxBurstCycles) Problem($"{what}の cycles {b.Cycles} が範囲外です（1～{N(MaxBurstCycles)}）");
                Positive($"{what}の interval", b.Interval, MaxTime);
                Range($"{what}の probability", b.Probability, 0f, 1f);
            }

            private void Shape(string what, ParticleShape s)
            {
                var w = Sp(what);
                if (ParticlesWriter.UsesRadius(s.Type))
                {
                    Range($"{w}の radius", s.Radius, 0f, MaxLength);
                    Range($"{w}の radiusThickness", s.RadiusThickness, 0f, 1f);
                }
                if (s.Type == ParticleShapeType.Cone || s.Type == ParticleShapeType.ConeVolume) Range($"{w}の angle", s.Angle, 0f, 90f);
                if (s.Type == ParticleShapeType.ConeVolume) Range($"{w}の length", s.Length, 0f, MaxLength);
                Vec($"{w}の position", s.Position);
                var q = s.Rotation;
                if (!Finite(q.X) || !Finite(q.Y) || !Finite(q.Z) || !Finite(q.W) || !(MathF.Abs(q.Length() - 1f) <= 1e-3f)) Problem($"{w}の rotation が単位クォータニオンではありません");
                Vec($"{w}の scale", s.Scale);
            }

            private void Gradient(string what, ParticleGradient g)
            {
                var w = Sp(what);
                if (g.Colors.Count < 1 || g.Colors.Count > l.MaxGradientKeys) Problem($"{w}の色のキーの数 {g.Colors.Count} が範囲外です（1～{l.MaxGradientKeys} 個）");
                if (g.Alphas.Count < 1 || g.Alphas.Count > l.MaxGradientKeys) Problem($"{w}の透明度のキーの数 {g.Alphas.Count} が範囲外です（1～{l.MaxGradientKeys} 個）");
                for (var k = 0; k < g.Colors.Count; k++)
                {
                    var (t, c) = g.Colors[k];
                    GradientTime($"{w}の色の {k} 番目のキー", t, k > 0 ? g.Colors[k - 1].Time : (float?)null);
                    Rgba($"{w}の色の {k} 番目のキー", new Vector4(c, 1f), 1f);
                }
                for (var k = 0; k < g.Alphas.Count; k++)
                {
                    var (t, alpha) = g.Alphas[k];
                    GradientTime($"{w}の透明度の {k} 番目のキー", t, k > 0 ? g.Alphas[k - 1].Time : (float?)null);
                    Range($"{w}の透明度の {k} 番目のキーの値", alpha, 0f, 1f);
                }
            }

            private void GradientTime(string what, float t, float? previous)
            {
                Range($"{what}の時刻", t, 0f, 1f);
                if (previous is float p && !(t >= p)) Problem($"{what}の時刻 {F(t)} が前のキーの時刻 {F(p)} より前です");
            }

            private void Shaders()
            {
                var set = a.Shaders;
                if (set.IsEmpty)
                {
                    if (set.Materials.Count > 0) Problem("変換シェーダーのプログラムが無いのに、マテリアルの対応があります");
                    return;
                }
                if (set.Notices.Count > 64) Problem($"配布の表示が多すぎます（{set.Notices.Count} 個。64 個まで）");
                foreach (var n in set.Notices) if (n.Length > 4096) Problem("配布の表示が長すぎます（4096 文字まで）");
                Count("変換シェーダーのプログラム", set.Programs.Count, l.MaxShaderPrograms, "個");
                var sources = 0;
                long sourceBytes = 0;
                for (var i = 0; i < set.Programs.Count; i++)
                {
                    var p = set.Programs[i];
                    var what = $"変換シェーダーのプログラム {i} 番（{p.Shader}）";
                    if (p.Shader.Length == 0 || p.Shader.Length > 256) Problem($"{what}のシェーダーの名前の長さが 1〜256 文字ではありません");
                    if (p.Keywords.Count > 256) Problem($"{what}のキーワードが多すぎます（256 個まで）");
                    foreach (var k in p.Keywords) GlslName($"{what}のキーワード", k);
                    Count($"{what}のテクスチャの欄", p.Defaults.Count, l.MaxShaderTextures, "個");
                    var names = new HashSet<string>();
                    foreach (var d in p.Defaults)
                    {
                        GlslName($"{what}のテクスチャの欄", d.Key);
                        if (!names.Add(d.Key)) Problem($"{what}のテクスチャの欄「{d.Key}」が重なっています");
                    }
                    if (p.Passes.Count == 0) Problem($"{what}にパスがありません");
                    Count($"{what}のパス", p.Passes.Count, l.MaxShaderPasses, "個");
                    foreach (var s in p.Passes)
                    {
                        GlslName($"{what}のパス", s.Name);
                        var pw = $"{what}のパス {s.Name} の GLSL";
                        if (s.Source.Length == 0) Problem($"{pw}が空です");
                        foreach (var c in s.Source)
                        {
                            if (c != '\t' && c != '\n' && c != '\r' && (c < 0x20 || c > 0x7E))
                            {
                                Problem($"{pw}に ASCII の印字できる文字とタブ・改行のほかの文字（U+{(int)c:X4}）があります");
                                break;
                            }
                        }
                        if (s.Source.Length > l.MaxShaderSourceBytes) OverLimit($"{pw}が大きすぎます（{N(s.Source.Length)} バイト。{N(l.MaxShaderSourceBytes)} バイトまで）");
                        sources++;
                        sourceBytes += s.Source.Length;
                    }
                }
                Count("変換シェーダーの GLSL のファイル", sources, l.MaxShaderSources, "個");
                if (sourceBytes > l.MaxShaderSourcesBytes) OverLimit($"変換シェーダーの GLSL の合計が大きすぎます（{N(sourceBytes)} バイト。{N(l.MaxShaderSourcesBytes)} バイトまで）");

                foreach (var entry in set.Materials)
                {
                    var m = entry.Value;
                    var what = $"マテリアル {entry.Key} 番の変換シェーダー";
                    if (entry.Key < 0 || entry.Key >= a.Materials.Count) Problem($"{what}のマテリアルがありません");
                    if (m.Program < 0 || m.Program >= set.Programs.Count)
                    {
                        Problem($"{what}のプログラム {m.Program} 番がありません");
                        continue;
                    }
                    var p = set.Programs[m.Program];
                    if (m.Queue < 0 || m.Queue > 5000) Problem($"{what}の描く順番 {m.Queue} が 0〜5000 ではありません");
                    if (m.Uv != null)
                    {
                        if (m.Uv.Length != 4) Problem($"{what}の UV の焼き込みの数（{m.Uv.Length}）が 4 ではありません");
                        else if (m.Uv[0] == 0f || m.Uv[1] == 0f) Problem($"{what}の UV の焼き込みの拡大が 0 です（元の UV に戻せません）");
                        foreach (var f in m.Uv) Number($"{what}の UV の焼き込み", f);
                    }
                    if (m.Passes.Count != p.Passes.Count) Problem($"{what}の描き方の数（{m.Passes.Count}）がプログラムのパスの数（{p.Passes.Count}）と違います");
                    Count($"{what}の値", m.Values.Count, l.MaxShaderValues, "個");
                    var names = new HashSet<string>();
                    foreach (var v in m.Values)
                    {
                        GlslName($"{what}の値", v.Key);
                        if (!names.Add(v.Key)) Problem($"{what}の値「{v.Key}」が重なっています");
                        if (v.Value.Length < 1 || v.Value.Length > 4) Problem($"{what}の値「{v.Key}」の数（{v.Value.Length}）が 1〜4 ではありません");
                        foreach (var f in v.Value) Number($"{what}の値「{v.Key}」", f);
                    }
                    var textures = new HashSet<string>();
                    foreach (var t in m.Textures)
                    {
                        if (!p.Defaults.Exists(d => d.Key == t.Key)) Problem($"{what}のテクスチャ「{t.Key}」がプログラムの 2D テクスチャの欄にありません");
                        if (!textures.Add(t.Key)) Problem($"{what}のテクスチャ「{t.Key}」が重なっています");
                        if (t.Value.Image < 0 || t.Value.Image >= a.Images.Count) Problem($"{what}のテクスチャ「{t.Key}」の画像 {t.Value.Image} 番がありません");
                    }
                }
            }
        }
    }
}
