using System;
using System.Collections.Generic;
using Keshin.Format.Images;
using UnityEngine;
using UnityEngine.Rendering;
using K = Keshin.Format.Model;
using N = System.Numerics;

namespace Keshin.Unity
{
    /// <summary>
    /// マテリアルから読んだもの。メインテクスチャの拡大・ずらし（_MainTex_ST）は UV に焼き込む。
    /// <see cref="AlphaMask"/> があれば、画像はメインテクスチャ（無ければ白）にアルファマスク（<see cref="AlphaMaskTexture"/>。無ければ白）を焼き込んだものにする
    /// </summary>
    internal sealed class MaterialInfo
    {
        public MaterialInfo(K.Material material, Texture? mainTexture, Vector2 scale, Vector2 offset, Texture? alphaMaskTexture = null, AlphaMaskSettings? alphaMask = null)
        {
            Material = material;
            MainTexture = mainTexture;
            Scale = scale;
            Offset = offset;
            AlphaMaskTexture = alphaMaskTexture;
            AlphaMask = alphaMask;
        }

        public K.Material Material { get; }
        public Texture? MainTexture { get; }
        public Vector2 Scale { get; }
        public Vector2 Offset { get; }
        public Texture? AlphaMaskTexture { get; }
        public AlphaMaskSettings? AlphaMask { get; }

        /// <summary>発光の画像（マテリアルの発光の色に掛ける）。無ければ null</summary>
        public Texture? EmissionTexture { get; set; }

        /// <summary>このマテリアルで再現できなかったことの知らせ</summary>
        public List<string> Warnings { get; } = new List<string>();
    }

    /// <summary>
    /// シェーダーのプロパティから、メインテクスチャ・色・透明の扱い・発光・影（lilToon の影の欄）・両面を拾う（設計書「Unity アドオンが読むもの」のマテリアル）。
    /// lilToon と Standard はそれぞれの欄を見て、ほかのシェーダーは描画の順番とキーワードから決める。色は線形にして 0〜1 に収める
    /// </summary>
    internal static class MaterialReader
    {
        public static MaterialInfo Read(Material m)
        {
            var shader = m.shader != null ? m.shader.name : "";
            var lil = shader.IndexOf("lilToon", StringComparison.OrdinalIgnoreCase) >= 0 || m.HasProperty("_lilToonVersion");
            var k = new K.Material(m.name)
            {
                Shading = !lil && shader.IndexOf("Unlit", StringComparison.OrdinalIgnoreCase) >= 0 ? K.Shading.Unlit : K.Shading.Toon,
            };
            var lilRender = lil && shader.IndexOf("lilToon", StringComparison.OrdinalIgnoreCase) >= 0 ? LilRender(m, shader) : -1;
            if (m.HasProperty("_Color")) k.BaseColor = Linear4(m.GetColor("_Color"));
            k.AlphaMode = lil ? LilAlpha(m, shader) : m.HasProperty("_Mode") && shader.StartsWith("Standard", StringComparison.Ordinal) ? StandardAlpha(m) : OtherAlpha(m);
            if (m.HasProperty("_Cutoff")) k.AlphaCutoff = Mathf.Max(0f, m.GetFloat("_Cutoff"));
            Texture? main = m.HasProperty("_MainTex") ? m.GetTexture("_MainTex") : null;
            var warnings = new List<string>();
            Texture? emission = null;
            if (lil)
            {
                if (On(m, "_UseEmission") && m.HasProperty("_EmissionColor")) emission = LilEmission(m, k, main, warnings);
                if (On(m, "_UseEmission2nd")) warnings.Add($"マテリアル「{m.name}」の 2 つ目の発光は入れませんでした");
                if (On(m, "_UseShadow") && m.HasProperty("_ShadowColor")) ReadShadow(m, k);
                else NoShadow(k);
            }
            else if (m.IsKeywordEnabled("_EMISSION") && m.HasProperty("_EmissionColor"))
            {
                emission = OtherEmission(m, k, main, shader.StartsWith("Standard", StringComparison.Ordinal), warnings);
            }
            k.DoubleSided = m.HasProperty("_Cull") && Mathf.RoundToInt(m.GetFloat("_Cull")) == (int)CullMode.Off;

            var scale = Vector2.one;
            var offset = Vector2.zero;
            if (main != null)
            {
                scale = m.GetTextureScale("_MainTex");
                offset = m.GetTextureOffset("_MainTex");
                k.Sampler = SamplerOf(main);
            }
            if (emission != null) k.EmissiveSampler = SamplerOf(emission);
            MaterialInfo info;
            if (lilRender > 0 && k.AlphaMode != K.AlphaMode.Opaque && m.HasProperty("_AlphaMaskMode"))
            {
                var mode = Mathf.RoundToInt(m.GetFloat("_AlphaMaskMode"));
                if (mode >= 1 && mode <= 4)
                {
                    var (maskTexture, settings) = ReadAlphaMask(m, mode, k, main);
                    info = new MaterialInfo(k, main, scale, offset, maskTexture, settings);
                }
                else info = new MaterialInfo(k, main, scale, offset);
            }
            else info = new MaterialInfo(k, main, scale, offset);
            info.EmissionTexture = emission;
            info.Warnings.AddRange(warnings);
            return info;
        }

        private static bool On(Material m, string name) => m.HasProperty(name) && m.GetFloat(name) > 0.5f;

        private static float FloatOr(Material m, string name, float fallback) => m.HasProperty(name) ? m.GetFloat(name) : fallback;

        private static K.Sampler SamplerOf(Texture t) => new K.Sampler(
            t.filterMode == FilterMode.Point ? K.Sampler.Nearest : (int?)null,
            t.filterMode == FilterMode.Point ? K.Sampler.Nearest : (int?)null,
            Wrap(t.wrapModeU),
            Wrap(t.wrapModeV));

        /// <summary>
        /// 画像 [name] が、基本の画像と同じ UV で読めるか。UV は基本の画像の拡大・ずらし（_MainTex_ST）で焼いてあるので、拡大・ずらしが同じ時だけ読める
        /// </summary>
        private static bool SameUv(Material m, string name, Texture? main)
        {
            var mainScale = main != null ? m.GetTextureScale("_MainTex") : Vector2.one;
            var mainOffset = main != null ? m.GetTextureOffset("_MainTex") : Vector2.zero;
            return m.GetTextureScale(name) == mainScale && m.GetTextureOffset(name) == mainOffset;
        }

        /// <summary>
        /// lilToon の発光（lil_common_frag.hlsl の lilEmission）。色（_EmissionColor）× 発光の画像（_EmissionMap）を、強さ（_EmissionBlend × 色の A）で足す。
        /// 発光の画像は UV0 で、拡大・ずらしが基本の画像と同じで、流れも回りもしない時だけ使える。使えない時と、範囲を絞るマスク（_EmissionBlendMask）がある時は、
        /// 光りすぎないように発光を入れない。点滅・グラデーション・基本の色との混ぜ・足す以外の混ぜ方は、知らせて止まった色で足す
        /// </summary>
        private static Texture? LilEmission(Material m, K.Material k, Texture? main, List<string> warnings)
        {
            var map = m.HasProperty("_EmissionMap") ? m.GetTexture("_EmissionMap") : null;
            if (map != null)
            {
                var uvMode = Mathf.RoundToInt(FloatOr(m, "_EmissionMap_UVMode", 0f));
                var moves = m.HasProperty("_EmissionMap_ScrollRotate") && m.GetVector("_EmissionMap_ScrollRotate") != Vector4.zero;
                if (uvMode != 0 || moves || !SameUv(m, "_EmissionMap", main))
                {
                    warnings.Add($"マテリアル「{m.name}」の発光は、画像の UV が基本の画像と違うので入れませんでした");
                    return null;
                }
            }
            if (m.HasProperty("_EmissionBlendMask") && m.GetTexture("_EmissionBlendMask") != null)
            {
                warnings.Add($"マテリアル「{m.name}」の発光は、範囲を絞るマスクがあるので入れませんでした");
                return null;
            }
            var c = m.GetColor("_EmissionColor");
            var strength = Mathf.Clamp01(FloatOr(m, "_EmissionBlend", 1f) * c.a);
            var l = c.linear;
            k.Emissive = new N.Vector3(Mathf.Clamp01(l.r * strength), Mathf.Clamp01(l.g * strength), Mathf.Clamp01(l.b * strength));
            var changes = new List<string>();
            if (m.HasProperty("_EmissionBlink") && m.GetVector("_EmissionBlink").x > 0f) changes.Add("点滅");
            if (On(m, "_EmissionUseGrad")) changes.Add("色のグラデーション");
            if (FloatOr(m, "_EmissionMainStrength", 0f) > 0f) changes.Add("基本の色との混ぜ");
            if (FloatOr(m, "_EmissionFluorescence", 0f) > 0f) changes.Add("蛍光");
            if (Mathf.RoundToInt(FloatOr(m, "_EmissionBlendMode", 1f)) != 1) changes.Add("足す以外の混ぜ方");
            if (changes.Count > 0) warnings.Add($"マテリアル「{m.name}」の発光の{string.Join("・", changes)}は再現せず、止まった色で足します");
            return map;
        }

        /// <summary>
        /// lilToon 以外の発光。色（_EmissionColor）× 発光の画像（_EmissionMap）。Standard はどの画像も基本の画像の UV で読むのでそのまま使い、
        /// ほかのシェーダーは拡大・ずらしが基本の画像と同じ時だけ使う。使えない時は、光りすぎないように発光を入れない
        /// </summary>
        private static Texture? OtherEmission(Material m, K.Material k, Texture? main, bool standard, List<string> warnings)
        {
            var map = m.HasProperty("_EmissionMap") ? m.GetTexture("_EmissionMap") : null;
            if (map != null && !standard && !SameUv(m, "_EmissionMap", main))
            {
                warnings.Add($"マテリアル「{m.name}」の発光は、画像の UV が基本の画像と違うので入れませんでした");
                return null;
            }
            k.Emissive = Linear3(m.GetColor("_EmissionColor"));
            return map;
        }

        /// <summary>
        /// lilToon のアルファマスク（lil_common_frag.hlsl の OVERRIDE_ALPHAMASK）。lilToon は不透明の描き方（LIL_RENDER 0）では使わないので、切り抜きと半透明だけで読む。
        /// マスクはメインテクスチャのサンプラーで読み、無ければ白（シェーダーの既定）。_Color の a も焼き込むので、基本の色の a は 1 にする
        /// </summary>
        private static (Texture? Mask, AlphaMaskSettings Settings) ReadAlphaMask(Material m, int mode, K.Material k, Texture? main)
        {
            var mask = m.HasProperty("_AlphaMask") ? m.GetTexture("_AlphaMask") : null;
            var settings = new AlphaMaskSettings(mode, m.HasProperty("_AlphaMaskScale") ? m.GetFloat("_AlphaMaskScale") : 1f, m.HasProperty("_AlphaMaskValue") ? m.GetFloat("_AlphaMaskValue") : 0f, k.BaseColor.W)
            {
                MaskSrgb = mask != null && mask.isDataSRGB,
                Clamp = main != null && main.wrapMode == TextureWrapMode.Clamp,
            };
            if (mask != null)
            {
                var st = m.GetTextureScale("_AlphaMask");
                var offset = m.GetTextureOffset("_AlphaMask");
                settings.MaskScaleU = st.x;
                settings.MaskScaleV = st.y;
                settings.MaskOffsetU = offset.x;
                settings.MaskOffsetV = offset.y;
            }
            k.BaseColor = new N.Vector4(k.BaseColor.X, k.BaseColor.Y, k.BaseColor.Z, 1f);
            return (mask, settings);
        }

        /// <summary>lilToon の影（設計書「lilToon の影」）。色は線形にし、2 段目の色の A（強さ）はそのまま。無い欄は書かない</summary>
        private static void ReadShadow(Material m, K.Material k)
        {
            k.ShadeColor = Linear3(m.GetColor("_ShadowColor"));
            k.ShadeBorder = Unit(m, "_ShadowBorder");
            k.ShadeBlur = Unit(m, "_ShadowBlur");
            k.ShadeStrength = Unit(m, "_ShadowStrength");
            if (m.HasProperty("_Shadow2ndColor"))
            {
                var c = m.GetColor("_Shadow2ndColor");
                var rgb = Linear3(c);
                k.Shade2ndColor = new N.Vector4(rgb.X, rgb.Y, rgb.Z, Mathf.Clamp01(c.a));
            }
            k.Shade2ndBorder = Unit(m, "_Shadow2ndBorder");
            k.Shade2ndBlur = Unit(m, "_Shadow2ndBlur");
            if (m.HasProperty("_ShadowBorderColor")) k.ShadeBorderColor = Linear3(m.GetColor("_ShadowBorderColor"));
            k.ShadeBorderRange = Unit(m, "_ShadowBorderRange");
        }

        /// <summary>
        /// lilToon で影を切ったマテリアル。Unity では影が付かず平らな色に見えるので、強さ 0 の影として書く
        /// （影の付け方が無いと、Mod はバニラの面の向きの明るさで暗くする）
        /// </summary>
        private static void NoShadow(K.Material k)
        {
            k.ShadeColor = N.Vector3.One;
            k.ShadeStrength = 0f;
        }

        private static float? Unit(Material m, string name) => m.HasProperty(name) ? Mathf.Clamp01(m.GetFloat(name)) : (float?)null;

        private static K.AlphaMode LilAlpha(Material m, string shader)
        {
            if (shader.IndexOf("lilToon", StringComparison.OrdinalIgnoreCase) < 0) return OtherAlpha(m);
            // 宝石は、後ろを写した上に色を足して描く（_SrcBlend・_DstBlend が One・One）ので、半透明にすると基本の色の a（0 のことがある）で消えてしまう。描き方を写すまでは不透明のまま
            if (shader.IndexOf("Gem", StringComparison.OrdinalIgnoreCase) >= 0) return K.AlphaMode.Opaque;
            switch (LilRender(m, shader))
            {
                case 1: return K.AlphaMode.Mask;
                case 2: return K.AlphaMode.Blend;
                default: return K.AlphaMode.Opaque;
            }
        }

        /// <summary>
        /// lilToon の描き方（シェーダーの LIL_RENDER。0 不透明、1 切り抜き、2 半透明）。lilToon 2.4.1 では、シェーダーの種類ごとに使うパス（ltspass_opaque・ltspass_cutout・ltspass_transparent）か
        /// LIL_RENDER の定義で決まっていて、インスペクターの設定（_TransparentMode）は描き方に使われない（値が残っていないマテリアルもある）。
        /// lilToonMulti だけは、キーワードで決まる（lil_replace_keywords.hlsl: UNITY_UI_CLIP_RECT か屈折なら 2、UNITY_UI_ALPHACLIP かファーなら 1）
        /// </summary>
        private static int LilRender(Material m, string shader)
        {
            bool Has(string part) => shader.IndexOf(part, StringComparison.OrdinalIgnoreCase) >= 0;
            if (Has("Multi"))
            {
                if (Has("Refraction") || m.IsKeywordEnabled("UNITY_UI_CLIP_RECT")) return 2;
                if (Has("Fur") || m.IsKeywordEnabled("UNITY_UI_ALPHACLIP")) return 1;
                return 0;
            }
            if (Has("Cutout")) return 1;
            if (Has("Transparent") || Has("TwoPass") || Has("Refraction") || Has("Gem") || Has("Fur") || Has("Overlay")) return 2;
            return 0;
        }

        /// <summary>Standard の _Mode（0 不透明、1 切り抜き、2 フェード、3 半透明）</summary>
        private static K.AlphaMode StandardAlpha(Material m)
        {
            switch (Mathf.RoundToInt(m.GetFloat("_Mode")))
            {
                case 1: return K.AlphaMode.Mask;
                case 2:
                case 3: return K.AlphaMode.Blend;
                default: return K.AlphaMode.Opaque;
            }
        }

        /// <summary>ほかのシェーダーは、描画の順番（AlphaTest は 2450、Transparent は 3000）とキーワードで決める</summary>
        private static K.AlphaMode OtherAlpha(Material m)
        {
            if (m.renderQueue >= (int)RenderQueue.Transparent) return K.AlphaMode.Blend;
            if (m.renderQueue >= (int)RenderQueue.AlphaTest || m.IsKeywordEnabled("_ALPHATEST_ON")) return K.AlphaMode.Mask;
            return K.AlphaMode.Opaque;
        }

        private static int Wrap(TextureWrapMode w) => w switch
        {
            TextureWrapMode.Clamp => K.Sampler.ClampToEdge,
            TextureWrapMode.Mirror => K.Sampler.MirroredRepeat,
            TextureWrapMode.MirrorOnce => K.Sampler.MirroredRepeat,
            _ => K.Sampler.Repeat,
        };

        private static N.Vector4 Linear4(Color c)
        {
            var l = c.linear;
            return new N.Vector4(Mathf.Clamp01(l.r), Mathf.Clamp01(l.g), Mathf.Clamp01(l.b), Mathf.Clamp01(c.a));
        }

        private static N.Vector3 Linear3(Color c)
        {
            var l = c.linear;
            return new N.Vector3(Mathf.Clamp01(l.r), Mathf.Clamp01(l.g), Mathf.Clamp01(l.b));
        }
    }
}
