using System.Collections.Generic;
using System.Linq;
using System.Text.RegularExpressions;

namespace Keshin.Format.Shaders
{
    /// <summary>ばらの uniform 1 つ（GLSL の型と、配列なら長さ）</summary>
    public sealed class GlslUniform
    {
        public GlslUniform(string name, string type, int arrayLength)
        {
            Name = name;
            Type = type;
            ArrayLength = arrayLength;
        }

        public string Name { get; }

        /// <summary>float・int・uint・bool・vecN・ivecN・uvecN・bvecN・matN・matNxM のどれか</summary>
        public string Type { get; }

        /// <summary>配列でなければ 0</summary>
        public int ArrayLength { get; }

        /// <summary>数の欄の数（float・int・uint・bool は 1、vecN は N）。行列は 0</summary>
        public int Components
        {
            get
            {
                if (Type.StartsWith("mat")) return 0;
                var last = Type[Type.Length - 1];
                return last >= '2' && last <= '4' ? last - '0' : 1;
            }
        }
    }

    /// <summary>テクスチャ 1 つ（sampler2D・samplerCube・sampler3D・sampler2DArray・isampler2D など）</summary>
    public sealed class GlslSampler
    {
        public GlslSampler(string name, string type)
        {
            Name = name;
            Type = type;
        }

        public string Name { get; }

        public string Type { get; }
    }

    /// <summary>
    /// Unity が OpenGL 向けに変換した GLSL（設計書「変換シェーダー」。頂点と画素の段が #ifdef VERTEX・#ifdef FRAGMENT で分かれている）の宣言を読む。
    /// 読むのは行の頭から始まるばらの uniform とテクスチャだけで、uniform の塊（UNITY_BINDING の付いたもの）の中身は読まない。
    /// 両方の段に同じ名前があれば 1 つにまとめ、最初に出た順に並べる
    /// </summary>
    public sealed class GlslDeclarations
    {
        private static readonly Regex Uniform = new Regex(
            @"^uniform\s+(?:highp\s+|mediump\s+|lowp\s+)?(float|int|uint|bool|[biu]?vec[234]|mat[234](?:x[234])?)\s+(\w+)(?:\[(\d+)\])?;\s*$",
            RegexOptions.Multiline | RegexOptions.CultureInvariant);

        private static readonly Regex Sampler = new Regex(
            @"^(?:UNITY_LOCATION\(\d+\)\s+)?uniform\s+(?:highp\s+|mediump\s+|lowp\s+)?([iu]?sampler\w+)\s+(\w+);\s*$",
            RegexOptions.Multiline | RegexOptions.CultureInvariant);

        private static readonly Regex Stage = new Regex(@"^#ifdef (VERTEX|FRAGMENT|GEOMETRY|HULL|DOMAIN)\s*$", RegexOptions.Multiline | RegexOptions.CultureInvariant);

        private GlslDeclarations(List<GlslUniform> uniforms, List<GlslSampler> samplers, List<string> stages)
        {
            Uniforms = uniforms;
            Samplers = samplers;
            Stages = stages;
        }

        public IReadOnlyList<GlslUniform> Uniforms { get; }

        public IReadOnlyList<GlslSampler> Samplers { get; }

        /// <summary>文章にある段（VERTEX・FRAGMENT・GEOMETRY・HULL・DOMAIN）の、出た順</summary>
        public IReadOnlyList<string> Stages { get; }

        /// <summary>頂点と画素の段だけがあるか（Minecraft には幾何シェーダーとテッセレーションの段が無い）</summary>
        public bool OnlyVertexAndFragment => Stages.Count == 2 && Stages.Contains("VERTEX") && Stages.Contains("FRAGMENT");

        public static GlslDeclarations Read(string source)
        {
            var uniforms = new List<GlslUniform>();
            var samplers = new List<GlslSampler>();
            var stages = new List<string>();
            var seen = new HashSet<string>();
            foreach (Match m in Stage.Matches(source))
            {
                if (!stages.Contains(m.Groups[1].Value)) stages.Add(m.Groups[1].Value);
            }
            foreach (Match m in Uniform.Matches(source))
            {
                if (!seen.Add(m.Groups[2].Value)) continue;
                var length = m.Groups[3].Success ? int.Parse(m.Groups[3].Value, System.Globalization.CultureInfo.InvariantCulture) : 0;
                uniforms.Add(new GlslUniform(m.Groups[2].Value, m.Groups[1].Value, length));
            }
            foreach (Match m in Sampler.Matches(source))
            {
                if (!seen.Add(m.Groups[2].Value)) continue;
                samplers.Add(new GlslSampler(m.Groups[2].Value, m.Groups[1].Value));
            }
            return new GlslDeclarations(uniforms, samplers, stages);
        }
    }
}
