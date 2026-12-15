using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Reflection;
using Keshin.Format;
using Keshin.Format.Shaders;
using UnityEditor;
using UnityEditor.Rendering;
using UnityEngine;
using UnityEngine.Rendering;
using K = Keshin.Format.Model;
using Object = UnityEngine.Object;

namespace Keshin.Unity
{
    /// <summary>
    /// マテリアルのシェーダーを OpenGL 向けの GLSL に変換し、shaders.json に入れる（設計書「変換シェーダーの本番の作り」）。
    /// <list type="bullet">
    /// <item>変換するのは lilToon 本体（2.4.1 で確かめた）の不透明・切り抜き・半透明と、その輪郭線付き。写しを lilToonMulti にし、lilToon の
    /// lilMaterialUtils.SetupMultiMaterial でキーワードを付けてから変換する（元のマテリアルは変えない）。lilToonMulti のマテリアルはそのキーワードのまま変換する</item>
    /// <item>パスは FORWARD（と輪郭線の FORWARD_OUTLINE）。光の入力は主な平行光と環境光（SH）だけにし、キーワードは DIRECTIONAL と LIGHTPROBE_SH を足す。
    /// 影・頂点の光・ライトマップ・霧・インスタンシングは無し。パスが持たないキーワードは渡さない</item>
    /// <item>描き方（裏面・混ぜ方・深度の書き込み）は元のマテリアルの欄から取る（lilToon のパスはこれらを欄で決めている）。Minecraft で同じにできない描き方
    /// （ステンシル・深度の比べ方・ColorMask・Offset・BlendOp）を使うマテリアルは変換しない。AlphaToMask は Minecraft に MSAA が無いので見ない</item>
    /// <item>値は GLSL が宣言しているばらの uniform のうち、マテリアルの欄（とテクスチャの _ST・_TexelSize）だけを入れる。色は線形にし、[Gamma] の付いた数も線形にする。
    /// それ以外の uniform（Unity が入れるもの）は Mod が作る</item>
    /// <item>2D テクスチャは、マテリアルの欄のものだけを画像として入れる。マテリアルの欄でない 2D テクスチャを使うシェーダーは変換しない（Unity が何を入れるかを決められないため）</item>
    /// </list>
    /// 変換しなかったマテリアルは Mod 独自で描く。理由ごとにまとめて注意に出す
    /// </summary>
    internal sealed class ShaderConverter
    {
        private const string Multi = "_lil/lilToonMulti";
        private const string MultiOutline = "Hidden/lilToonMultiOutline";

        /// <summary>光の入力（主な平行光と環境光の SH）。Mod が Minecraft の光から作る</summary>
        private static readonly string[] Globals = { "DIRECTIONAL", "LIGHTPROBE_SH" };

        /// <summary>lilToon 本体のシェーダーと、写す先と _TransparentMode（0 不透明、1 切り抜き、2 半透明）</summary>
        private static readonly Dictionary<string, (string Multi, int Mode)> LilToon = new Dictionary<string, (string, int)>
        {
            ["lilToon"] = (Multi, 0),
            ["Hidden/lilToonCutout"] = (Multi, 1),
            ["Hidden/lilToonTransparent"] = (Multi, 2),
            ["Hidden/lilToonOnePassTransparent"] = (Multi, 2),
            ["Hidden/lilToonOutline"] = (MultiOutline, 0),
            ["Hidden/lilToonCutoutOutline"] = (MultiOutline, 1),
            ["Hidden/lilToonTransparentOutline"] = (MultiOutline, 2),
            ["Hidden/lilToonOnePassTransparentOutline"] = (MultiOutline, 2),
        };

        private readonly AvatarReader reader;
        private readonly List<string> warnings;
        private readonly bool png;
        private readonly KeshinLimits limits = KeshinLimits.Default;
        private readonly MethodInfo? setup;
        private readonly Dictionary<string, Program> programs = new Dictionary<string, Program>();
        private readonly Dictionary<string, List<string>> skipped = new Dictionary<string, List<string>>();
        private readonly List<(K.MaterialShader Shader, string Name, int Image, int Components)> texelSizes = new List<(K.MaterialShader, string, int, int)>();
        private long sourceBytes;
        private int sourceCount;

        private ShaderConverter(AvatarReader reader, bool png, List<string> warnings)
        {
            this.reader = reader;
            this.png = png;
            this.warnings = warnings;
            setup = Type.GetType("lilToon.lilMaterialUtils, lilToon.Editor")?.GetMethod("SetupMultiMaterial", BindingFlags.Public | BindingFlags.Static, null, new[] { typeof(Material) }, null);
        }

        /// <summary>変換できるシェーダーか（書き出し画面の一覧に使う。マテリアルの描き方の条件は見ない）</summary>
        public static bool CanConvert(Shader? shader) => shader != null && (LilToon.ContainsKey(shader.name) || shader.name == Multi || shader.name == MultiOutline);

        /// <summary>
        /// アバターのマテリアルを変換して <see cref="K.Avatar.Shaders"/> に入れ、要るテクスチャを画像に足す。
        /// 返したものの <see cref="FillTexelSizes"/> を、画像の大きさが決まってから呼ぶ
        /// </summary>
        public static ShaderConverter Convert(AvatarReader reader, bool png, List<string> warnings)
        {
            var c = new ShaderConverter(reader, png, warnings);
            c.Run();
            return c;
        }

        private void Run()
        {
            var candidates = reader.MaterialList.Where(e => CanConvert(e.Unity.shader)).ToList();
            if (candidates.Count == 0) return;
            if (PlayerSettings.colorSpace != ColorSpace.Linear)
            {
                warnings.Add("プロジェクトの色空間が Linear でないので、変換シェーダーを入れません（変換シェーダーは線形で計算する前提です）");
                return;
            }
            var notice = LilToonNotice();
            if (notice == null) return;

            foreach (var (unity, index, info) in reader.MaterialList)
            {
                if (!CanConvert(unity.shader))
                {
                    Skip(Unsupported(unity.shader), unity.name);
                    continue;
                }
                var why = Convert(unity, index, info);
                if (why != null) Skip(why, unity.name);
            }
            var set = reader.Avatar.Shaders;
            if (set.Programs.Count > 0) set.Notices.Add(notice);
            else set.Materials.Clear();
            if (set.Materials.Count > 0) warnings.Add($"変換シェーダーにしたマテリアル: {set.Materials.Count} 個（シェーダーとキーワードの組 {set.Programs.Count}、GLSL {sourceCount} 個・{sourceBytes / 1024:N0} KB）");
            foreach (var s in skipped.OrderByDescending(s => s.Value.Count)) warnings.Add($"変換シェーダーにしないマテリアル（Mod 独自で描きます）: {s.Key} … {s.Value.Count} 個（{AvatarReader.Names(s.Value)}）");
        }

        /// <summary>_TexelSize（1/幅, 1/高さ, 幅, 高さ）を、縮めたあとの画像の大きさで入れる</summary>
        public void FillTexelSizes()
        {
            foreach (var (shader, name, image, components) in texelSizes)
            {
                var img = reader.Avatar.Images[image];
                var v = new[] { 1f / img.Width, 1f / img.Height, img.Width, img.Height };
                shader.Values.Add(new KeyValuePair<string, float[]>(name, v.Take(components).ToArray()));
            }
        }

        private void Skip(string why, string material)
        {
            if (!skipped.TryGetValue(why, out var list)) skipped[why] = list = new List<string>();
            list.Add(material);
        }

        private static string Unsupported(Shader? shader)
        {
            if (shader == null) return "シェーダーが無い";
            var name = shader.name;
            bool Has(string part) => name.IndexOf(part, StringComparison.OrdinalIgnoreCase) >= 0;
            var lil = name.StartsWith("Hidden/lilToon", StringComparison.Ordinal) || name.StartsWith("_lil/", StringComparison.Ordinal);
            if (!lil) return $"{name}（変換できるのは lilToon 本体のシェーダーだけ）";
            if (Has("Fur")) return $"{name}（毛を作る幾何シェーダーが Minecraft に無い）";
            if (Has("Gem") || Has("Refraction")) return $"{name}（後ろの画面を写し取る GrabPass が要る）";
            if (Has("TwoPass")) return $"{name}（lilToonMulti に、裏面を先に描くパスが無い）";
            if (Has("Tessellation")) return $"{name}（テッセレーションの段が Minecraft に無い）";
            return $"{name}（lilToonMulti に写して同じになるかを確かめていない）";
        }

        /// <summary>lilToon の LICENSE（MIT。配るときは著作権と許諾の表示を付ける）。見つからなければ注意を出して null</summary>
        private string? LilToonNotice()
        {
            var shader = Shader.Find("lilToon");
            var path = shader != null ? AssetDatabase.GetAssetPath(shader) : "";
            if (path.Length == 0)
            {
                warnings.Add("lilToon が見つからないので、変換シェーダーを入れません");
                return null;
            }
            var package = UnityEditor.PackageManager.PackageInfo.FindForAssetPath(path);
            var root = package != null ? package.resolvedPath : Path.GetDirectoryName(Path.GetDirectoryName(Path.GetFullPath(path)));
            var license = root != null ? Path.Combine(root, "LICENSE") : "";
            if (!File.Exists(license))
            {
                warnings.Add($"lilToon の LICENSE（{license}）が見つからないので、変換シェーダーを入れません（配るときに著作権の表示が要るため）");
                return null;
            }
            var text = $"lilToon {(package != null ? package.version : "")}".TrimEnd() + "\n\n" + File.ReadAllText(license).Replace("\r\n", "\n").Trim();
            if (text.Length > 4096)
            {
                warnings.Add("lilToon の LICENSE が長すぎるので、変換シェーダーを入れません");
                return null;
            }
            return text;
        }

        // ------------------------------------------------------------ マテリアル

        /// <summary>変換したら null、しなければ理由</summary>
        private string? Convert(Material m, int index, MaterialInfo info)
        {
            var name = m.shader.name;
            var multi = LilToon.TryGetValue(name, out var target) ? target.Multi : name;
            if (!LilToon.ContainsKey(name))
            {
                var mode = m.HasProperty("_TransparentMode") ? Mathf.RoundToInt(m.GetFloat("_TransparentMode")) : 0;
                if (mode < 0 || mode > 2) return $"{name} の _TransparentMode が {mode}（屈折・ファー・宝石）";
            }
            var outline = multi == MultiOutline;
            var states = new List<K.PassState>();
            var why = PassState(m, "", states) ?? (outline ? PassState(m, "Outline", states) : null);
            if (why != null) return why;
            float[]? uv = null;
            if (info.Scale != Vector2.one || info.Offset != Vector2.zero)
            {
                if (info.Scale.x == 0f || info.Scale.y == 0f) return "メインテクスチャの拡大が 0（UV を元に戻せない）";
                uv = new[] { info.Scale.x, info.Scale.y, info.Offset.x, info.Offset.y };
            }

            var shader = Shader.Find(multi);
            if (shader == null) return $"{multi} が見つからない";
            var copy = new Material(m) { name = m.name };
            try
            {
                if (multi != name)
                {
                    if (setup == null) return "lilToon の lilMaterialUtils.SetupMultiMaterial が見つからない";
                    copy.shader = shader;
                    copy.SetFloat("_TransparentMode", target.Mode);
                    setup.Invoke(null, new object[] { copy });
                }
                var keywords = copy.enabledKeywords.Select(k => k.name).Concat(Globals).Distinct().OrderBy(k => k, StringComparer.Ordinal).ToArray();
                var key = multi + "|" + string.Join(" ", keywords);
                if (!programs.TryGetValue(key, out var program)) programs[key] = program = Compile(shader, keywords, outline ? new[] { "FORWARD", "FORWARD_OUTLINE" } : new[] { "FORWARD" });
                if (program.Problem != null) return program.Problem;

                // 画像は、変換すると決まってから足す（変換しないマテリアルのテクスチャを入れないため）
                var values = new List<KeyValuePair<string, float[]>>();
                var texels = new List<(string Name, Texture Texture, Shader Shader, string Property, int Components)>();
                var textures = new List<(string Name, Texture Texture, Shader Shader)>();
                why = Values(m, copy, program, values, texels) ?? Textures(m, copy, program, textures);
                if (why != null) return why;
                if (values.Count + texels.Count > limits.MaxShaderValues) return $"値が多すぎる（{values.Count + texels.Count} 個。{limits.MaxShaderValues} 個まで）";
                if (program.Index < 0 && (why = Add(program)) != null) return why;

                var k = new K.MaterialShader(program.Index, m.renderQueue) { Uv = uv };
                k.Passes.AddRange(states);
                k.Values.AddRange(values);
                foreach (var (texture, t, s) in textures) k.Textures.Add(new KeyValuePair<string, K.ShaderTexture>(texture, ShaderTexture(t, s, texture)));
                foreach (var (uniform, t, s, property, components) in texels) texelSizes.Add((k, uniform, Image(t, s, property), components));
                reader.Avatar.Shaders.Materials[index] = k;
                return null;
            }
            finally
            {
                Object.DestroyImmediate(copy);
            }
        }

        private static float F(Material m, string name, float fallback) => m.shader.FindPropertyIndex(name) >= 0 ? m.GetFloat(name) : fallback;

        /// <summary>
        /// パス 1 つの描き方（lilToon 2.4.1 の FORWARD と FORWARD_OUTLINE が使う欄。輪郭線は欄の名前に Outline が付く）。
        /// 既定値は lilToonMulti の欄の既定値で、欄の無いマテリアルに使う
        /// </summary>
        private static string? PassState(Material m, string p, List<K.PassState> states)
        {
            var what = p.Length > 0 ? "輪郭線の" : "";
            if (F(m, $"_{p}StencilComp", 8) != 8 || F(m, $"_{p}StencilPass", 0) != 0 || F(m, $"_{p}StencilFail", 0) != 0 || F(m, $"_{p}StencilZFail", 0) != 0) return $"{what}ステンシルを使う";
            var zTest = F(m, $"_{p}ZTest", p.Length > 0 ? 2 : 4);
            // 2 は Less、4 は LessEqual。Minecraft ではどちらも LessEqual で描く（違いは同じ深さのときだけ）
            if (zTest != 2 && zTest != 4) return $"{what}深度の比べ方が {zTest}（Less・LessEqual でない）";
            if (F(m, $"_{p}ZClip", 1) != 1) return $"{what}ZClip を切っている";
            if (F(m, $"_{p}ColorMask", 15) != 15) return $"{what}色の書き込みを絞っている（ColorMask）";
            if (F(m, $"_{p}OffsetFactor", 0) != 0 || F(m, $"_{p}OffsetUnits", 0) != 0) return $"{what}深度をずらしている（Offset）";
            if (F(m, $"_{p}BlendOp", 0) != 0 || F(m, $"_{p}BlendOpAlpha", 0) != 0) return $"{what}混ぜ方の演算が足し算でない（BlendOp）";
            var cull = Mathf.RoundToInt(F(m, $"_{p}Cull", p.Length > 0 ? 1 : 2));
            if (cull < 0 || cull > 2) return $"{what}裏面の消し方が {cull}";
            var factors = new[] { "SrcBlend", "DstBlend", "SrcBlendAlpha", "DstBlendAlpha" }.Select(n => Mathf.RoundToInt(F(m, $"_{p}{n}", n.StartsWith("Src") ? 1 : 0))).ToArray();
            if (factors.Any(f => f < 0 || f > 10)) return $"{what}混ぜ方の値が 0〜10 でない";
            var blend = factors[0] == 1 && factors[1] == 0 && factors[2] == 1 && factors[3] == 0
                ? null
                : new K.BlendState((K.BlendFactor)factors[0], (K.BlendFactor)factors[1], (K.BlendFactor)factors[2], (K.BlendFactor)factors[3]);
            states.Add(new K.PassState { Cull = (K.CullMode)cull, Blend = blend, ZWrite = F(m, $"_{p}ZWrite", 1) != 0 });
            return null;
        }

        /// <summary>
        /// ばらの uniform のうち、マテリアルの欄のもの。欄は元のマテリアル（無ければ写し）から読む。
        /// 色は rgb を線形にし、[Gamma] の付いた数とベクトル（xyz）も線形にする（Unity が線形の色空間でするのと同じ）
        /// </summary>
        private static string? Values(Material m, Material copy, Program program, List<KeyValuePair<string, float[]>> values, List<(string, Texture, Shader, string, int)> texels)
        {
            foreach (var u in program.Uniforms)
            {
                if (u.ArrayLength > 0 || u.Components == 0) continue;
                var source = Declaring(m, copy, u.Name);
                if (source != null)
                {
                    var s = source.shader;
                    var i = s.FindPropertyIndex(u.Name);
                    var gamma = (s.GetPropertyFlags(i) & ShaderPropertyFlags.Gamma) != 0;
                    float[] v;
                    switch (s.GetPropertyType(i))
                    {
                        case ShaderPropertyType.Color:
                            var c = source.GetColor(u.Name);
                            var l = c.linear;
                            v = new[] { l.r, l.g, l.b, c.a };
                            break;
                        case ShaderPropertyType.Vector:
                            var vec = source.GetVector(u.Name);
                            v = gamma ? new[] { Mathf.GammaToLinearSpace(vec.x), Mathf.GammaToLinearSpace(vec.y), Mathf.GammaToLinearSpace(vec.z), vec.w } : new[] { vec.x, vec.y, vec.z, vec.w };
                            break;
                        case ShaderPropertyType.Float:
                        case ShaderPropertyType.Range:
                            var f = source.GetFloat(u.Name);
                            v = new[] { gamma ? Mathf.GammaToLinearSpace(f) : f };
                            break;
                        case ShaderPropertyType.Int:
                            v = new[] { (float)source.GetInteger(u.Name) };
                            break;
                        default:
                            return $"テクスチャの欄 {u.Name} を数として使う";
                    }
                    if (u.Components > v.Length) return $"欄 {u.Name} の数（{v.Length}）より GLSL の {u.Type} の数が多い";
                    values.Add(new KeyValuePair<string, float[]>(u.Name, v.Take(u.Components).ToArray()));
                    continue;
                }
                var (texture, suffix) = TextureOf(m, copy, u.Name);
                if (texture == null) continue;
                var property = TextureName(u.Name, suffix);
                switch (suffix)
                {
                    case "_ST":
                        var scale = texture.GetTextureScale(property);
                        var offset = texture.GetTextureOffset(property);
                        values.Add(new KeyValuePair<string, float[]>(u.Name, new[] { scale.x, scale.y, offset.x, offset.y }.Take(u.Components).ToArray()));
                        break;
                    case "_TexelSize":
                        var t = texture.GetTexture(property);
                        if (t == null) return $"テクスチャの無い欄の {u.Name} を使う（Unity の既定のテクスチャの大きさを決められない）";
                        if (t.dimension != TextureDimension.Tex2D) return $"2D でないテクスチャの {u.Name} を使う";
                        texels.Add((u.Name, t, texture.shader, property, u.Components));
                        break;
                    case "_HDR":
                        var dim = texture.shader.GetPropertyTextureDimension(texture.shader.FindPropertyIndex(property));
                        if (dim != TextureDimension.Cube) return $"2D テクスチャの {u.Name} を使う";
                        break;
                }
            }
            return null;
        }

        private static string TextureName(string uniform, string suffix) => uniform.Substring(0, uniform.Length - suffix.Length);

        /// <summary>
        /// 欄を宣言しているシェーダーのマテリアル（元を先に見て、無ければ写し）。Material.HasProperty はシェーダーが宣言していない欄でも
        /// マテリアルに値が残っていれば真になるので、シェーダーの宣言で見る
        /// </summary>
        private static Material? Declaring(Material m, Material copy, string name) => m.shader.FindPropertyIndex(name) >= 0 ? m : copy.shader.FindPropertyIndex(name) >= 0 ? copy : null;

        /// <summary>_ST・_TexelSize・_HDR の付いた uniform の、テクスチャの欄を持つマテリアル（元か写し）。無ければ null</summary>
        private static (Material? Material, string Suffix) TextureOf(Material m, Material copy, string uniform)
        {
            foreach (var suffix in new[] { "_ST", "_TexelSize", "_HDR" })
            {
                if (!uniform.EndsWith(suffix, StringComparison.Ordinal)) continue;
                var name = TextureName(uniform, suffix);
                foreach (var x in new[] { m, copy })
                {
                    var i = x.shader.FindPropertyIndex(name);
                    if (i >= 0 && x.shader.GetPropertyType(i) == ShaderPropertyType.Texture) return (x, suffix);
                }
            }
            return (null, "");
        }

        /// <summary>2D テクスチャの欄のうち、マテリアルにテクスチャのあるもの。3D や配列の欄にテクスチャがあれば変換しない</summary>
        private static string? Textures(Material m, Material copy, Program program, List<(string, Texture, Shader)> textures)
        {
            foreach (var s in program.Samplers)
            {
                var source = Declaring(m, copy, s.Name);
                var t = source != null ? source.GetTexture(s.Name) : null;
                if (s.Type == "sampler2D")
                {
                    if (t == null) continue;
                    if (t.dimension != TextureDimension.Tex2D) return $"欄 {s.Name} のテクスチャが 2D でない";
                    textures.Add((s.Name, t, source!.shader));
                }
                else if (s.Type != "samplerCube" && t != null)
                {
                    return $"欄 {s.Name}（{s.Type}）のテクスチャを使う（Minecraft で結べない）";
                }
            }
            return null;
        }

        /// <summary>画像に足して、読み方を付ける</summary>
        private K.ShaderTexture ShaderTexture(Texture t, Shader shader, string property) => new K.ShaderTexture(Image(t, shader, property))
        {
            Srgb = t.isDataSRGB,
            WrapU = Wrap(t.wrapModeU),
            WrapV = Wrap(t.wrapModeV),
            Filter = t.filterMode == FilterMode.Point ? K.TextureFilter.Point : t.filterMode == FilterMode.Trilinear ? K.TextureFilter.Trilinear : K.TextureFilter.Bilinear,
            Mipmaps = t.mipmapCount > 1,
        };

        /// <summary>テクスチャを画像に足して番号を返す。法線マップと PNG の指定があれば PNG で書く</summary>
        private int Image(Texture t, Shader shader, string property)
        {
            var image = reader.ImageOf(new TextureSource(t));
            var normal = (shader.GetPropertyFlags(shader.FindPropertyIndex(property)) & ShaderPropertyFlags.Normal) != 0 ||
                         AssetImporter.GetAtPath(AssetDatabase.GetAssetPath(t)) is TextureImporter ti && ti.textureType == TextureImporterType.NormalMap;
            if (png || normal) reader.PngImages.Add(image);
            return image;
        }

        private static K.TextureWrap Wrap(TextureWrapMode w) => w switch
        {
            TextureWrapMode.Clamp => K.TextureWrap.Clamp,
            TextureWrapMode.Mirror => K.TextureWrap.Mirror,
            TextureWrapMode.MirrorOnce => K.TextureWrap.MirrorOnce,
            _ => K.TextureWrap.Repeat,
        };

        // ------------------------------------------------------------ プログラム

        /// <summary>シェーダーとキーワードの組 1 つ。マテリアルが使うまでは shaders.json に入れない（<see cref="Index"/> が -1）</summary>
        private sealed class Program
        {
            public Program(string? problem)
            {
                Problem = problem;
            }

            public string? Problem { get; }
            public int Index { get; set; } = -1;
            public K.ShaderProgram? Shader { get; set; }
            public List<GlslUniform> Uniforms { get; } = new List<GlslUniform>();
            public List<GlslSampler> Samplers { get; } = new List<GlslSampler>();
        }

        private string? Add(Program program)
        {
            var set = reader.Avatar.Shaders;
            if (set.Programs.Count >= limits.MaxShaderPrograms) return $"シェーダーとキーワードの組が多すぎる（{limits.MaxShaderPrograms} まで）";
            var bytes = program.Shader!.Passes.Sum(p => (long)p.Source.Length);
            if (sourceCount + program.Shader.Passes.Count > limits.MaxShaderSources || sourceBytes + bytes > limits.MaxShaderSourcesBytes) return "GLSL の合計が上限を超える";
            program.Index = set.Programs.Count;
            set.Programs.Add(program.Shader);
            sourceCount += program.Shader.Passes.Count;
            sourceBytes += bytes;
            return null;
        }

        /// <summary>パスを OpenGL Core 向けに変換する。使えなければ <see cref="Program.Problem"/> に理由を入れる</summary>
        private Program Compile(Shader shader, string[] keywords, string[] passNames)
        {
            var data = ShaderUtil.GetShaderData(shader);
            var sub = data.ActiveSubshader;
            var k = new K.ShaderProgram(shader.name);
            k.Keywords.AddRange(keywords);
            var program = new Program(null) { Shader = k };
            foreach (var passName in passNames)
            {
                var index = -1;
                for (var p = 0; p < sub.PassCount; p++) if (sub.GetPass(p).Name == passName) index = p;
                if (index < 0) return new Program($"{shader.name} にパス {passName} が無い");
                var pass = sub.GetPass(index);
                var lightMode = pass.FindTagValue(new ShaderTagId("LightMode")).name;
                if (!string.Equals(lightMode, "ForwardBase", StringComparison.OrdinalIgnoreCase)) return new Program($"{shader.name} のパス {passName} の LightMode が {lightMode}");
                var declared = new HashSet<string>(ShaderUtil.GetPassKeywords(shader, new PassIdentifier((uint)data.ActiveSubshaderIndex, (uint)index)).Select(x => x.name));
                var used = keywords.Where(declared.Contains).ToArray();
                var result = pass.CompileVariant(UnityEditor.Rendering.ShaderType.Vertex, used, UnityEditor.Rendering.ShaderCompilerPlatform.OpenGLCore, BuildTarget.StandaloneWindows64);
                if (!result.Success)
                {
                    var messages = string.Join(" / ", result.Messages.Select(x => x.message).Take(3));
                    return new Program($"{shader.name} のパス {passName} を変換できない（{messages}）");
                }
                var bytes = result.ShaderData;
                var length = bytes.Length;
                while (length > 0 && bytes[length - 1] == 0) length--;
                for (var i = 0; i < length; i++)
                {
                    var b = bytes[i];
                    if (b != 0x09 && b != 0x0A && b != 0x0D && (b < 0x20 || b > 0x7E)) return new Program($"{shader.name} のパス {passName} の GLSL に ASCII でない文字がある");
                }
                if (length > limits.MaxShaderSourceBytes) return new Program($"{shader.name} のパス {passName} の GLSL が大きすぎる（{length / 1024:N0} KB）");
                var source = System.Text.Encoding.ASCII.GetString(bytes, 0, length);
                var d = GlslDeclarations.Read(source);
                if (!d.OnlyVertexAndFragment) return new Program($"{shader.name} のパス {passName} に頂点と画素のほかの段（{string.Join("・", d.Stages)}）がある");
                foreach (var u in d.Uniforms) if (program.Uniforms.All(x => x.Name != u.Name)) program.Uniforms.Add(u);
                foreach (var s in d.Samplers)
                {
                    if (program.Samplers.Any(x => x.Name == s.Name)) continue;
                    if (s.Type == "sampler2D")
                    {
                        var i = shader.FindPropertyIndex(s.Name);
                        if (i < 0 || shader.GetPropertyType(i) != ShaderPropertyType.Texture || shader.GetPropertyTextureDimension(i) != TextureDimension.Tex2D)
                        {
                            return new Program($"マテリアルの欄でない 2D テクスチャ {s.Name} を使う（Unity が入れるものを決められない）");
                        }
                        k.Defaults.Add(new KeyValuePair<string, K.DefaultTexture>(s.Name, Default(shader.GetPropertyTextureDefaultName(i))));
                    }
                    program.Samplers.Add(s);
                }
                k.Passes.Add(new K.ShaderPassSource(passName, source));
            }
            if (k.Defaults.Count > limits.MaxShaderTextures) return new Program($"テクスチャの欄が多すぎる（{k.Defaults.Count} 個。{limits.MaxShaderTextures} 個まで）");
            return program;
        }

        /// <summary>Unity の既定のテクスチャの名前（説明書: white・black・gray・bump・red。空や知らない名前は gray）</summary>
        private static K.DefaultTexture Default(string name) => name switch
        {
            "white" => K.DefaultTexture.White,
            "black" => K.DefaultTexture.Black,
            "bump" => K.DefaultTexture.Bump,
            "red" => K.DefaultTexture.Red,
            _ => K.DefaultTexture.Gray,
        };
    }
}
