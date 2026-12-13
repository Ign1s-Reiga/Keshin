using System;
using UnityEngine;
using UnityEngine.Rendering;
using K = Keshin.Format.Model;
using N = System.Numerics;

namespace Keshin.Unity
{
    /// <summary>マテリアルから読んだもの。メインテクスチャの拡大・ずらし（_MainTex_ST）は UV に焼き込む</summary>
    internal sealed class MaterialInfo
    {
        public MaterialInfo(K.Material material, Texture? mainTexture, Vector2 scale, Vector2 offset)
        {
            Material = material;
            MainTexture = mainTexture;
            Scale = scale;
            Offset = offset;
        }

        public K.Material Material { get; }
        public Texture? MainTexture { get; }
        public Vector2 Scale { get; }
        public Vector2 Offset { get; }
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
            if (m.HasProperty("_Color")) k.BaseColor = Linear4(m.GetColor("_Color"));
            k.AlphaMode = lil ? LilAlpha(m, shader) : m.HasProperty("_Mode") && shader.StartsWith("Standard", StringComparison.Ordinal) ? StandardAlpha(m) : OtherAlpha(m);
            if (m.HasProperty("_Cutoff")) k.AlphaCutoff = Mathf.Max(0f, m.GetFloat("_Cutoff"));
            if (lil)
            {
                if (On(m, "_UseEmission") && m.HasProperty("_EmissionColor")) k.Emissive = Linear3(m.GetColor("_EmissionColor"));
                if (On(m, "_UseShadow") && m.HasProperty("_ShadowColor")) ReadShadow(m, k);
                else NoShadow(k);
            }
            else if (m.IsKeywordEnabled("_EMISSION") && m.HasProperty("_EmissionColor"))
            {
                k.Emissive = Linear3(m.GetColor("_EmissionColor"));
            }
            k.DoubleSided = m.HasProperty("_Cull") && Mathf.RoundToInt(m.GetFloat("_Cull")) == (int)CullMode.Off;

            Texture? main = m.HasProperty("_MainTex") ? m.GetTexture("_MainTex") : null;
            var scale = Vector2.one;
            var offset = Vector2.zero;
            if (main != null)
            {
                scale = m.GetTextureScale("_MainTex");
                offset = m.GetTextureOffset("_MainTex");
                k.Sampler = new K.Sampler(
                    main.filterMode == FilterMode.Point ? K.Sampler.Nearest : (int?)null,
                    main.filterMode == FilterMode.Point ? K.Sampler.Nearest : (int?)null,
                    Wrap(main.wrapModeU),
                    Wrap(main.wrapModeV));
            }
            return new MaterialInfo(k, main, scale, offset);
        }

        private static bool On(Material m, string name) => m.HasProperty(name) && m.GetFloat(name) > 0.5f;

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

        /// <summary>lilToon の描画の種類（_TransparentMode: 0 不透明、1 切り抜き、2 半透明、3 屈折、4 ファー、5 ファーの切り抜き、6 宝石）</summary>
        private static K.AlphaMode LilAlpha(Material m, string shader)
        {
            if (m.HasProperty("_TransparentMode"))
            {
                switch (Mathf.RoundToInt(m.GetFloat("_TransparentMode")))
                {
                    case 0: return K.AlphaMode.Opaque;
                    case 1:
                    case 5: return K.AlphaMode.Mask;
                    default: return K.AlphaMode.Blend;
                }
            }
            if (shader.IndexOf("Cutout", StringComparison.OrdinalIgnoreCase) >= 0) return K.AlphaMode.Mask;
            if (shader.IndexOf("Trans", StringComparison.OrdinalIgnoreCase) >= 0) return K.AlphaMode.Blend;
            return K.AlphaMode.Opaque;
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
