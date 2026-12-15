using System.Collections.Generic;

namespace Keshin.Format.Model
{
    /// <summary>
    /// 書き出しのときにアバターのマテリアルのシェーダーを変換したもの（設計書「変換シェーダー」。shaders.json と shaders/&lt;番号&gt;.glsl）。
    /// GLSL は Unity が OpenGL 向けに変換したままで、Minecraft で使うための書き換えは Mod が読み込むときに行う。
    /// 変換シェーダーの無いマテリアルは Mod 独自のシェーダーで描く。空なら shaders.json を書かない
    /// </summary>
    public sealed class ConvertedShaderSet
    {
        public List<ShaderProgram> Programs { get; } = new List<ShaderProgram>();

        /// <summary>glTF のマテリアルの番号ごとの変換シェーダー。無いマテリアルは入れない</summary>
        public SortedDictionary<int, MaterialShader> Materials { get; } = new SortedDictionary<int, MaterialShader>();

        /// <summary>配布の表示（変換したシェーダーの著作権の表示など）</summary>
        public List<string> Notices { get; } = new List<string>();

        public bool IsEmpty => Programs.Count == 0;

        /// <summary>
        /// 変換シェーダーが使う画像のうち、<paramref name="used"/>（Mod 独自のマテリアルが使う画像）に無いもの。
        /// テクスチャのメモリの上限は、Mod 独自が使う画像とこれとで別に数える（Mod 独自で描くあいだは読み込まなくてよいため）
        /// </summary>
        public HashSet<int> OnlyImages(IEnumerable<int> used)
        {
            var set = new HashSet<int>(used);
            var only = new HashSet<int>();
            foreach (var m in Materials.Values)
            {
                foreach (var t in m.Textures) if (!set.Contains(t.Value.Image)) only.Add(t.Value.Image);
            }
            return only;
        }
    }

    /// <summary>シェーダーとキーワードの組 1 つ。マテリアルの値の違うものは同じプログラムを使う</summary>
    public sealed class ShaderProgram
    {
        public ShaderProgram(string shader)
        {
            Shader = shader;
        }

        /// <summary>元のシェーダーの名前（lilToon は lilToonMulti に写したあとの名前）</summary>
        public string Shader { get; }

        public List<string> Keywords { get; } = new List<string>();

        /// <summary>2D テクスチャの欄ごとの、テクスチャが無いときの色（Unity の既定のテクスチャ）。並べたとおりに書く</summary>
        public List<KeyValuePair<string, DefaultTexture>> Defaults { get; } = new List<KeyValuePair<string, DefaultTexture>>();

        /// <summary>描く順のパス</summary>
        public List<ShaderPassSource> Passes { get; } = new List<ShaderPassSource>();
    }

    /// <summary>パス 1 つの GLSL（Unity が OpenGL 向けに変換したもの。頂点と画素の段が #ifdef VERTEX・#ifdef FRAGMENT で分かれている）</summary>
    public sealed class ShaderPassSource
    {
        public ShaderPassSource(string name, string source)
        {
            Name = name;
            Source = source;
        }

        public string Name { get; }

        public string Source { get; }
    }

    /// <summary>Unity の既定のテクスチャ（説明書の値。知らない名前は Gray）</summary>
    public enum DefaultTexture
    {
        White,
        Black,
        Gray,
        Bump,
        Red,
    }

    /// <summary>マテリアル 1 つの変換シェーダー</summary>
    public sealed class MaterialShader
    {
        public MaterialShader(int program, int queue)
        {
            Program = program;
            Queue = queue;
        }

        /// <summary><see cref="ConvertedShaderSet.Programs"/> の番号</summary>
        public int Program { get; }

        /// <summary>Unity の描く順番（renderQueue。0〜5000）</summary>
        public int Queue { get; }

        /// <summary>
        /// 頂点の UV（TEXCOORD_0）に焼き込んだ拡大・ずらし（Unity の _ST と同じ並びで、拡大 U・V、ずらし U・V）。
        /// glTF の UV を (u, 1 − v) に戻してから、ずらしを引いて拡大で割ると Unity のメッシュの UV になる。null なら焼き込んでいない
        /// </summary>
        public float[]? Uv { get; set; }

        /// <summary>プログラムのパスと同じ並びの描き方（lilToon は裏面や混ぜ方をマテリアルの欄で決める）</summary>
        public List<PassState> Passes { get; } = new List<PassState>();

        /// <summary>GLSL の uniform の名前ごとの値（1〜4 個。色は線形にしておく。テクスチャの _ST なども入れる）。並べたとおりに書く</summary>
        public List<KeyValuePair<string, float[]>> Values { get; } = new List<KeyValuePair<string, float[]>>();

        /// <summary>2D テクスチャの欄ごとのテクスチャ。無い欄はプログラムの既定の色。並べたとおりに書く</summary>
        public List<KeyValuePair<string, ShaderTexture>> Textures { get; } = new List<KeyValuePair<string, ShaderTexture>>();
    }

    public sealed class PassState
    {
        public CullMode Cull { get; set; } = CullMode.Back;

        /// <summary>色の混ぜ方。null なら混ぜずに上書きする</summary>
        public BlendState? Blend { get; set; }

        public bool ZWrite { get; set; } = true;
    }

    public enum CullMode
    {
        Off,
        Front,
        Back,
    }

    /// <summary>色の混ぜ方（色とアルファを別に決める）</summary>
    public sealed class BlendState
    {
        public BlendState(BlendFactor src, BlendFactor dst, BlendFactor srcAlpha, BlendFactor dstAlpha)
        {
            Src = src;
            Dst = dst;
            SrcAlpha = srcAlpha;
            DstAlpha = dstAlpha;
        }

        public BlendFactor Src { get; }

        public BlendFactor Dst { get; }

        public BlendFactor SrcAlpha { get; }

        public BlendFactor DstAlpha { get; }
    }

    /// <summary>Unity の BlendMode と同じ並び</summary>
    public enum BlendFactor
    {
        Zero,
        One,
        DstColor,
        SrcColor,
        OneMinusDstColor,
        SrcAlpha,
        OneMinusSrcColor,
        DstAlpha,
        OneMinusDstAlpha,
        SrcAlphaSaturate,
        OneMinusSrcAlpha,
    }

    /// <summary>テクスチャ 1 枚（glTF の images の番号と、読み方）</summary>
    public sealed class ShaderTexture
    {
        public ShaderTexture(int image)
        {
            Image = image;
        }

        public int Image { get; }

        public bool Srgb { get; set; }

        public TextureWrap WrapU { get; set; } = TextureWrap.Repeat;

        public TextureWrap WrapV { get; set; } = TextureWrap.Repeat;

        public TextureFilter Filter { get; set; } = TextureFilter.Bilinear;

        /// <summary>Unity のテクスチャがミップマップを持っていたか</summary>
        public bool Mipmaps { get; set; } = true;
    }

    /// <summary>Unity の TextureWrapMode と同じ並び</summary>
    public enum TextureWrap
    {
        Repeat,
        Clamp,
        Mirror,
        MirrorOnce,
    }

    /// <summary>Unity の FilterMode と同じ並び</summary>
    public enum TextureFilter
    {
        Point,
        Bilinear,
        Trilinear,
    }
}
