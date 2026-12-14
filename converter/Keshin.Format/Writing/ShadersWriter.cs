using System.Collections.Generic;
using System.Text;
using Keshin.Format.Model;

namespace Keshin.Format.Writing
{
    /// <summary>
    /// shaders.json と shaders/&lt;番号&gt;.glsl を書く（設計書「変換シェーダー」）。GLSL のファイルは、プログラムのパスを並べた順に 0 番から付ける。
    /// 値は数 1 つならそのまま、2〜4 個なら配列で書く。名前（列挙）は先頭を小文字にした英語で書く
    /// </summary>
    public static class ShadersWriter
    {
        public const string FileName = "shaders.json";
        public const int Version = 1;

        public static string SourceName(int index) => $"shaders/{index}.glsl";

        /// <summary>GLSL のファイルの中身（番号の順）</summary>
        public static List<byte[]> Sources(Avatar a)
        {
            var list = new List<byte[]>();
            foreach (var p in a.Shaders.Programs)
            {
                foreach (var s in p.Passes) list.Add(Encoding.ASCII.GetBytes(s.Source));
            }
            return list;
        }

        public static byte[] Write(Avatar a)
        {
            var set = a.Shaders;
            var programs = new List<object?>();
            var source = 0;
            foreach (var p in set.Programs)
            {
                var defaults = new JsonObject();
                foreach (var d in p.Defaults) defaults.Add(d.Key, Name(d.Value.ToString()));
                var passes = new List<object?>();
                foreach (var s in p.Passes) passes.Add(new JsonObject { { "name", s.Name }, { "source", source++ } });
                programs.Add(new JsonObject { { "shader", p.Shader }, { "keywords", new List<object?>(p.Keywords) }, { "defaults", defaults }, { "passes", passes } });
            }
            var materials = new List<object?>();
            foreach (var entry in set.Materials)
            {
                var m = entry.Value;
                var passes = new List<object?>();
                foreach (var s in m.Passes)
                {
                    var o = new JsonObject { { "cull", Name(s.Cull.ToString()) } };
                    if (s.Blend != null) o.Add("blend", new List<object?> { Name(s.Blend.Src.ToString()), Name(s.Blend.Dst.ToString()), Name(s.Blend.SrcAlpha.ToString()), Name(s.Blend.DstAlpha.ToString()) });
                    o.Add("zWrite", s.ZWrite);
                    passes.Add(o);
                }
                var values = new JsonObject();
                foreach (var v in m.Values)
                {
                    if (v.Value.Length == 1)
                    {
                        values.Add(v.Key, v.Value[0]);
                    }
                    else
                    {
                        var list = new List<object?>(v.Value.Length);
                        foreach (var f in v.Value) list.Add(f);
                        values.Add(v.Key, list);
                    }
                }
                var o2 = new JsonObject { { "material", entry.Key }, { "program", m.Program }, { "queue", m.Queue } };
                if (m.Uv != null) o2.Add("uv", new List<object?> { m.Uv[0], m.Uv[1], m.Uv[2], m.Uv[3] });
                o2.Add("passes", passes);
                o2.Add("values", values);
                if (m.Textures.Count > 0)
                {
                    var textures = new JsonObject();
                    foreach (var t in m.Textures)
                    {
                        var x = t.Value;
                        var tex = new JsonObject
                        {
                            { "image", x.Image }, { "srgb", x.Srgb },
                            { "wrap", new List<object?> { Name(x.WrapU.ToString()), Name(x.WrapV.ToString()) } },
                            { "filter", Name(x.Filter.ToString()) },
                        };
                        if (!x.Mipmaps) tex.Add("mipmaps", false);
                        textures.Add(t.Key, tex);
                    }
                    o2.Add("textures", textures);
                }
                materials.Add(o2);
            }
            var root = new JsonObject { { "version", Version } };
            if (set.Notices.Count > 0) root.Add("notices", new List<object?>(set.Notices));
            root.Add("programs", programs);
            root.Add("materials", materials);
            return JsonWriter.WriteUtf8(root);
        }

        /// <summary>列挙の名前の先頭を小文字にする（OneMinusSrcAlpha → oneMinusSrcAlpha）</summary>
        private static string Name(string s) => char.ToLowerInvariant(s[0]) + s.Substring(1);
    }
}
