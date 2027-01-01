using System;
using System.Collections.Generic;
using System.IO;
using System.Numerics;
using Keshin.Format.Model;

namespace Keshin.Format.Writing
{
    /// <summary>
    /// model.glb を書く（設計書「model.glb」）。仕様の使ってよい範囲だけを書く。
    ///
    /// - JSON の塊は空白で、BIN の塊は 0 で 4 の倍数に埋める
    /// - 属性ごとに bufferView を 1 つ作り、4 の倍数の位置に詰めて置く（byteStride は書かない）
    /// - 画像は glb に埋め込まず、`textures/&lt;番号&gt;.png|jpg` を uri で指す
    /// - ノード・メッシュ・スキンの形が決まりに合わなければ <see cref="KeshinWriteException"/>
    /// </summary>
    public static class GlbWriter
    {
        public const string ExtUnlit = "KHR_materials_unlit";
        public const string ExtToon = "KESHIN_materials_toon";
        public const string ExtAlpha = "KESHIN_image_alpha";

        private const int UnsignedByte = 5121;
        private const int UnsignedShort = 5123;
        private const int UnsignedInt = 5125;
        private const int Float = 5126;

        public static byte[] Write(Avatar avatar) => new Builder(avatar).Build();

        /// <summary>
        /// 重み 4 つを、合計が 255 の 8 bit に丸める（大きい端数から 1 ずつ足す）。
        /// 合計が 0 以下なら 1 本目を 255 にする。
        /// </summary>
        public static byte[] QuantizeWeights(float w0, float w1, float w2, float w3)
        {
            var w = new[] { Math.Max(0f, w0), Math.Max(0f, w1), Math.Max(0f, w2), Math.Max(0f, w3) };
            var sum = w[0] + w[1] + w[2] + w[3];
            var result = new byte[4];
            if (!(sum > 0f))
            {
                result[0] = 255;
                return result;
            }
            var scaled = new double[4];
            var total = 0;
            for (var k = 0; k < 4; k++)
            {
                scaled[k] = w[k] / (double)sum * 255.0;
                result[k] = (byte)Math.Floor(scaled[k]);
                total += result[k];
            }
            while (total < 255)
            {
                var best = 0;
                var bestFrac = -1.0;
                for (var k = 0; k < 4; k++)
                {
                    var frac = scaled[k] - result[k];
                    if (frac > bestFrac)
                    {
                        best = k;
                        bestFrac = frac;
                    }
                }
                result[best]++;
                scaled[best] = result[best]; // 同じ所へ 2 度足さない
                total++;
            }
            return result;
        }

        private sealed class Builder
        {
            private readonly Avatar a;
            private readonly MemoryStream bin = new MemoryStream();
            private readonly List<object?> views = new List<object?>();
            private readonly List<object?> accessors = new List<object?>();
            private readonly List<object?> textures = new List<object?>();
            private readonly List<object?> samplers = new List<object?>();
            private readonly Dictionary<(int Image, Sampler Sampler), int> textureIndex = new Dictionary<(int, Sampler), int>();
            private readonly Dictionary<Sampler, int> samplerIndex = new Dictionary<Sampler, int>();

            public Builder(Avatar avatar)
            {
                a = avatar;
            }

            public byte[] Build()
            {
                var meshNode = CheckTree();
                var json = new JsonObject
                {
                    { "asset", new JsonObject { { "version", "2.0" }, { "generator", "Keshin.Format" } } },
                };
                var used = ExtensionsUsed();
                if (used.Count > 0) json.Add("extensionsUsed", used);
                json.Add("scene", 0);
                json.Add("scenes", new List<object?> { new JsonObject { { "nodes", Roots() } } });
                json.Add("nodes", Nodes());
                if (a.Meshes.Count > 0) json.Add("meshes", Meshes(meshNode));
                if (a.Skins.Count > 0) json.Add("skins", Skins());
                if (a.Materials.Count > 0) json.Add("materials", Materials());
                if (textures.Count > 0) json.Add("textures", textures);
                if (samplers.Count > 0) json.Add("samplers", samplers);
                if (a.Images.Count > 0) json.Add("images", Images());
                if (bin.Length == 0) bin.Write(new byte[4]); // BIN の塊は必ず置く
                json.Add("accessors", accessors);
                json.Add("bufferViews", views);
                json.Add("buffers", new List<object?> { new JsonObject { { "byteLength", (int)bin.Length } } });
                return Frame(JsonWriter.WriteUtf8(json), bin.ToArray());
            }

            // ------------------------------------------------------------ ノード

            private int[] parent = new int[0];

            /// <summary>どのノードも親は 1 つで、根から全部辿れることを確かめる。メッシュごとの持ち主のノードを返す</summary>
            private int[] CheckTree()
            {
                var n = a.Nodes.Count;
                if (n == 0) throw new KeshinWriteException("ノードがありません");
                parent = new int[n];
                for (var i = 0; i < n; i++) parent[i] = -1;
                for (var i = 0; i < n; i++)
                {
                    foreach (var c in a.Nodes[i].Children)
                    {
                        if (c < 0 || c >= n) throw new KeshinWriteException($"ノード {i} 番の子の番号 {c} が範囲外です");
                        if (c == i) throw new KeshinWriteException($"ノード {i} 番の子に自分自身があります");
                        if (parent[c] != -1) throw new KeshinWriteException($"ノード {c} 番の親が 2 つあります");
                        parent[c] = i;
                    }
                }
                var seen = 0;
                var stack = new Stack<int>();
                for (var i = 0; i < n; i++) if (parent[i] < 0) stack.Push(i);
                while (stack.Count > 0)
                {
                    var i = stack.Pop();
                    seen++;
                    foreach (var c in a.Nodes[i].Children) stack.Push(c);
                }
                if (seen != n) throw new KeshinWriteException("ノードが木の形になっていません（輪があります）");

                var meshNode = new int[a.Meshes.Count];
                for (var m = 0; m < meshNode.Length; m++) meshNode[m] = -1;
                for (var i = 0; i < n; i++)
                {
                    var node = a.Nodes[i];
                    if (node.Mesh >= a.Meshes.Count) throw new KeshinWriteException($"ノード {i} 番のメッシュの番号が範囲外です");
                    if (node.Skin >= a.Skins.Count) throw new KeshinWriteException($"ノード {i} 番のスキンの番号が範囲外です");
                    if (node.Skin >= 0 && node.Mesh < 0) throw new KeshinWriteException($"ノード {i} 番はメッシュがないのにスキンがあります");
                    if (node.Mesh < 0) continue;
                    if (meshNode[node.Mesh] != -1) throw new KeshinWriteException($"メッシュ {node.Mesh} 番を 2 つのノードが使っています");
                    meshNode[node.Mesh] = i;
                }
                for (var m = 0; m < meshNode.Length; m++)
                {
                    if (meshNode[m] < 0) throw new KeshinWriteException($"メッシュ {m} 番を使うノードがありません");
                }
                return meshNode;
            }

            private List<object?> Roots()
            {
                var roots = new List<object?>();
                for (var i = 0; i < a.Nodes.Count; i++) if (parent[i] < 0) roots.Add(i);
                return roots;
            }

            private List<object?> Nodes()
            {
                var list = new List<object?>();
                foreach (var node in a.Nodes)
                {
                    var o = new JsonObject { { "name", node.Name } };
                    if (node.Children.Count > 0) o.Add("children", node.Children);
                    if (node.Translation != Vector3.Zero) o.Add("translation", Floats(node.Translation));
                    if (node.Rotation != Quaternion.Identity) o.Add("rotation", Floats(Quaternion.Normalize(node.Rotation)));
                    if (node.Scale != Vector3.One) o.Add("scale", Floats(node.Scale));
                    if (node.Mesh >= 0) o.Add("mesh", node.Mesh);
                    if (node.Skin >= 0) o.Add("skin", node.Skin);
                    list.Add(o);
                }
                return list;
            }

            // ------------------------------------------------------------ メッシュ

            private List<object?> Meshes(int[] meshNode)
            {
                var list = new List<object?>();
                for (var m = 0; m < a.Meshes.Count; m++)
                {
                    var mesh = a.Meshes[m];
                    var skin = a.Nodes[meshNode[m]].Skin;
                    if (mesh.Primitives.Count == 0) throw new KeshinWriteException($"メッシュ {m} 番にプリミティブがありません");
                    var targetCount = mesh.MorphNames.Count;
                    var prims = new List<object?>();
                    for (var p = 0; p < mesh.Primitives.Count; p++)
                    {
                        prims.Add(Primitive(mesh.Primitives[p], $"メッシュ {m} 番のプリミティブ {p} 番", skin, targetCount));
                    }
                    var o = new JsonObject { { "primitives", prims } };
                    if (targetCount > 0)
                    {
                        if (mesh.MorphWeights.Count != 0 && mesh.MorphWeights.Count != targetCount)
                        {
                            throw new KeshinWriteException($"メッシュ {m} 番のシェイプキーの重みの数がシェイプキーの数と違います");
                        }
                        var weights = new List<object?>();
                        for (var k = 0; k < targetCount; k++) weights.Add(mesh.MorphWeights.Count == 0 ? 0f : mesh.MorphWeights[k]);
                        o.Add("weights", weights);
                        o.Add("extras", new JsonObject { { "targetNames", mesh.MorphNames } });
                    }
                    list.Add(o);
                }
                return list;
            }

            private JsonObject Primitive(Primitive p, string where, int skin, int targetCount)
            {
                var n = p.VertexCount;
                if (n == 0) throw new KeshinWriteException($"{where} に頂点がありません");
                if (p.Normals.Length != n || p.Uv0.Length != n) throw new KeshinWriteException($"{where} の法線か UV の数が頂点数と違います");
                if (p.Uv1 != null && p.Uv1.Length != n) throw new KeshinWriteException($"{where} の 2 つ目の UV の数が頂点数と違います");
                if (p.Tangents != null && p.Tangents.Length != n) throw new KeshinWriteException($"{where} の接線の数が頂点数と違います");
                if (p.Colors != null && p.Colors.Length != n) throw new KeshinWriteException($"{where} の頂点カラーの数が頂点数と違います");
                if (p.Indices.Length == 0 || p.Indices.Length % 3 != 0) throw new KeshinWriteException($"{where} の三角形の頂点の数が 3 の倍数ではありません");
                foreach (var i in p.Indices) if (i < 0 || i >= n) throw new KeshinWriteException($"{where} の三角形の頂点の番号 {i} が範囲外です");
                if (p.Material < -1 || p.Material >= a.Materials.Count) throw new KeshinWriteException($"{where} のマテリアルの番号が範囲外です");
                if (p.Morphs.Count != targetCount) throw new KeshinWriteException($"{where} のシェイプキーの数がメッシュのシェイプキーの名前の数と違います");

                var attrs = new JsonObject
                {
                    { "POSITION", Vec3(p.Positions, withBounds: true) },
                    { "NORMAL", Vec3(p.Normals, withBounds: false) },
                    { "TEXCOORD_0", Vec2(p.Uv0) },
                };
                if (p.Tangents != null) attrs.Add("TANGENT", Vec4(p.Tangents));
                if (p.Uv1 != null) attrs.Add("TEXCOORD_1", Vec2(p.Uv1));
                if (p.Colors != null) attrs.Add("COLOR_0", Colors(p.Colors));
                if (skin >= 0)
                {
                    if (p.Joints == null || p.Weights == null || p.Joints.Length != n * 4 || p.Weights.Length != n * 4)
                    {
                        throw new KeshinWriteException($"{where} はスキンのあるメッシュなので、骨の番号と重みが頂点ごとに 4 つ要ります");
                    }
                    attrs.Add("JOINTS_0", Joints(p.Joints, a.Skins[skin].Joints.Count, where));
                    attrs.Add("WEIGHTS_0", Weights(p.Weights));
                }
                else if (p.Joints != null || p.Weights != null)
                {
                    throw new KeshinWriteException($"{where} はスキンのないメッシュなので、骨の番号と重みは書けません");
                }
                var o = new JsonObject { { "attributes", attrs }, { "indices", Indices(p.Indices, n) } };
                if (p.Material >= 0) o.Add("material", p.Material);
                if (p.Morphs.Count > 0)
                {
                    var targets = new List<object?>();
                    foreach (var t in p.Morphs)
                    {
                        if (t.Positions.Length != n || (t.Normals != null && t.Normals.Length != n) || (t.Tangents != null && t.Tangents.Length != n))
                        {
                            throw new KeshinWriteException($"{where} のシェイプキーの頂点数がメッシュと違います");
                        }
                        if (t.Tangents != null && p.Tangents == null) throw new KeshinWriteException($"{where} は接線を持たないので、シェイプキーに接線の差分は書けません");
                        var target = new JsonObject { { "POSITION", Deltas(t.Positions, withBounds: true) } };
                        if (t.Normals != null) target.Add("NORMAL", Deltas(t.Normals, withBounds: false));
                        if (t.Tangents != null) target.Add("TANGENT", Deltas(t.Tangents, withBounds: false));
                        targets.Add(target);
                    }
                    o.Add("targets", targets);
                }
                return o;
            }

            private List<object?> Skins()
            {
                var list = new List<object?>();
                for (var s = 0; s < a.Skins.Count; s++)
                {
                    var skin = a.Skins[s];
                    if (skin.Joints.Count == 0) throw new KeshinWriteException($"スキン {s} 番に骨がありません");
                    if (skin.InverseBindMatrices.Count != skin.Joints.Count) throw new KeshinWriteException($"スキン {s} 番の逆バインド行列の数が骨の数と違います");
                    var seen = new HashSet<int>();
                    foreach (var j in skin.Joints)
                    {
                        if (j < 0 || j >= a.Nodes.Count) throw new KeshinWriteException($"スキン {s} 番の骨のノードの番号 {j} が範囲外です");
                        if (!seen.Add(j)) throw new KeshinWriteException($"スキン {s} 番に同じノード（{j} 番）が 2 回あります");
                    }
                    var data = new BinaryData();
                    foreach (var m in skin.InverseBindMatrices)
                    {
                        // System.Numerics の M11〜M44 の並びが、glTF の列優先の 16 個と同じ並びになる
                        data.Floats(m.M11, m.M12, m.M13, m.M14, m.M21, m.M22, m.M23, m.M24, m.M31, m.M32, m.M33, m.M34, m.M41, m.M42, m.M43, m.M44);
                    }
                    var acc = Accessor(data.ToArray(), Float, "MAT4", skin.Joints.Count);
                    list.Add(new JsonObject { { "joints", skin.Joints }, { "inverseBindMatrices", acc } });
                }
                return list;
            }

            // ------------------------------------------------------------ マテリアルと画像

            private List<object?> ExtensionsUsed()
            {
                var unlit = false;
                var toon = false;
                var alpha = false;
                foreach (var m in a.Materials)
                {
                    if (m.Shading == Shading.Unlit) unlit = true;
                    else if (m.ShadeColor != null) toon = true;
                }
                foreach (var im in a.Images) if (im.Alpha != null) alpha = true;
                var list = new List<object?>();
                if (unlit) list.Add(ExtUnlit);
                if (toon) list.Add(ExtToon);
                if (alpha) list.Add(ExtAlpha);
                return list;
            }

            private List<object?> Materials()
            {
                var list = new List<object?>();
                foreach (var m in a.Materials)
                {
                    var o = new JsonObject { { "name", m.Name } };
                    var pbr = new JsonObject();
                    if (m.BaseColor != Vector4.One) pbr.Add("baseColorFactor", Floats(m.BaseColor));
                    if (m.Image >= 0)
                    {
                        if (m.Image >= a.Images.Count) throw new KeshinWriteException($"マテリアル {m.Name} の画像の番号が範囲外です");
                        pbr.Add("baseColorTexture", new JsonObject { { "index", Texture(m.Image, m.Sampler) } });
                    }
                    // glTF では書かないと金属（1）になり、ほかのビューアで金属に見えるので 0 を書く。読む側は使わない
                    pbr.Add("metallicFactor", 0f);
                    o.Add("pbrMetallicRoughness", pbr);
                    if (m.Emissive != Vector3.Zero) o.Add("emissiveFactor", Floats(m.Emissive));
                    if (m.EmissiveImage >= 0)
                    {
                        if (m.EmissiveImage >= a.Images.Count) throw new KeshinWriteException($"マテリアル {m.Name} の発光の画像の番号が範囲外です");
                        o.Add("emissiveTexture", new JsonObject { { "index", Texture(m.EmissiveImage, m.EmissiveSampler) } });
                    }
                    if (m.AlphaMode == AlphaMode.Mask)
                    {
                        o.Add("alphaMode", "MASK");
                        o.Add("alphaCutoff", m.AlphaCutoff);
                    }
                    else if (m.AlphaMode == AlphaMode.Blend)
                    {
                        o.Add("alphaMode", "BLEND");
                    }
                    if (m.DoubleSided) o.Add("doubleSided", true);
                    if (m.Shading == Shading.Unlit)
                    {
                        o.Add("extensions", new JsonObject { { ExtUnlit, new JsonObject() } });
                    }
                    else if (m.ShadeColor is Vector3 shade)
                    {
                        var toon = new JsonObject { { "shadeColorFactor", Floats(shade) } };
                        if (m.ShadeBorder is float border) toon.Add("shadeBorder", border);
                        if (m.ShadeBlur is float blur) toon.Add("shadeBlur", blur);
                        if (m.ShadeStrength is float strength) toon.Add("shadeStrength", strength);
                        if (m.Shade2ndColor is Vector4 second) toon.Add("shade2ndColorFactor", Floats(second));
                        if (m.Shade2ndBorder is float border2) toon.Add("shade2ndBorder", border2);
                        if (m.Shade2ndBlur is float blur2) toon.Add("shade2ndBlur", blur2);
                        if (m.ShadeBorderColor is Vector3 borderColor) toon.Add("shadeBorderColorFactor", Floats(borderColor));
                        if (m.ShadeBorderRange is float range) toon.Add("shadeBorderRange", range);
                        if (m.ShadeImage >= 0)
                        {
                            if (m.ShadeImage >= a.Images.Count) throw new KeshinWriteException($"マテリアル {m.Name} の影の画像の番号が範囲外です");
                            toon.Add("shadeMultiplyTexture", new JsonObject { { "index", Texture(m.ShadeImage, m.ShadeSampler) } });
                        }
                        o.Add("extensions", new JsonObject { { ExtToon, toon } });
                    }
                    list.Add(o);
                }
                return list;
            }

            /// <summary>画像とサンプラーの組ごとに glTF の texture を 1 つ作る。既定のサンプラーは書かない</summary>
            private int Texture(int image, Sampler sampler)
            {
                if (textureIndex.TryGetValue((image, sampler), out var index)) return index;
                var t = new JsonObject { { "source", image } };
                if (!sampler.IsDefault)
                {
                    if (!samplerIndex.TryGetValue(sampler, out var si))
                    {
                        var s = new JsonObject();
                        if (sampler.MagFilter is int mag) s.Add("magFilter", mag);
                        if (sampler.MinFilter is int min) s.Add("minFilter", min);
                        if (sampler.WrapS != Sampler.Repeat) s.Add("wrapS", sampler.WrapS);
                        if (sampler.WrapT != Sampler.Repeat) s.Add("wrapT", sampler.WrapT);
                        samplers.Add(s);
                        si = samplers.Count - 1;
                        samplerIndex[sampler] = si;
                    }
                    t.Add("sampler", si);
                }
                textures.Add(t);
                index = textures.Count - 1;
                textureIndex[(image, sampler)] = index;
                return index;
            }

            private List<object?> Images()
            {
                var list = new List<object?>();
                for (var i = 0; i < a.Images.Count; i++)
                {
                    var im = a.Images[i];
                    var png = im.Format == ImageFormat.Png;
                    var o = new JsonObject
                    {
                        { "uri", $"textures/{i}.{(png ? "png" : "jpg")}" },
                        { "mimeType", png ? "image/png" : "image/jpeg" },
                    };
                    if (im.Alpha != null)
                    {
                        if (png) throw new KeshinWriteException($"画像 {i} 番は PNG なので、透明度の画像は付けられません");
                        o.Add("extensions", new JsonObject { { ExtAlpha, new JsonObject { { "uri", $"textures/{i}.alpha.png" } } } });
                    }
                    list.Add(o);
                }
                return list;
            }

            // ------------------------------------------------------------ アクセサー

            /// <summary>BIN に足して bufferView を作り、その番号を返す</summary>
            private int View(byte[] data)
            {
                while (bin.Length % 4 != 0) bin.WriteByte(0);
                var offset = (int)bin.Length;
                bin.Write(data, 0, data.Length);
                views.Add(new JsonObject { { "buffer", 0 }, { "byteOffset", offset }, { "byteLength", data.Length } });
                return views.Count - 1;
            }

            private int Accessor(byte[] data, int componentType, string type, int count, bool normalized = false, float[]? min = null, float[]? max = null)
            {
                var o = new JsonObject
                {
                    { "bufferView", View(data) },
                    { "componentType", componentType },
                    { "count", count },
                    { "type", type },
                };
                if (normalized) o.Add("normalized", true);
                if (min != null && max != null)
                {
                    o.Add("min", min);
                    o.Add("max", max);
                }
                accessors.Add(o);
                return accessors.Count - 1;
            }

            private int Vec3(Vector3[] v, bool withBounds)
            {
                var data = new BinaryData();
                var min = new Vector3(float.PositiveInfinity);
                var max = new Vector3(float.NegativeInfinity);
                foreach (var p in v)
                {
                    data.Floats(p.X, p.Y, p.Z);
                    min = Vector3.Min(min, p);
                    max = Vector3.Max(max, p);
                }
                return withBounds
                    ? Accessor(data.ToArray(), Float, "VEC3", v.Length, min: Floats(min), max: Floats(max))
                    : Accessor(data.ToArray(), Float, "VEC3", v.Length);
            }

            /// <summary>
            /// シェイプキーの差分。差分がちょうど 0 でない頂点だけを sparse で書くほうが小さければそうする（bufferView は書かず、ほかの頂点は 0）。
            /// 全部 0 なら bufferView も sparse も書かない（glTF の決まりで全部 0 になる）。どちらでもなければ全部の頂点を書く
            /// </summary>
            private int Deltas(Vector3[] v, bool withBounds)
            {
                var moved = new List<int>();
                for (var i = 0; i < v.Length; i++) if (v[i] != Vector3.Zero) moved.Add(i);
                var wide = v.Length > 65536;
                if (moved.Count > 0 && (long)moved.Count * ((wide ? 4 : 2) + 12) >= (long)v.Length * 12) return Vec3(v, withBounds);
                var o = new JsonObject { { "componentType", Float }, { "count", v.Length }, { "type", "VEC3" } };
                if (withBounds)
                {
                    // 書かない頂点の 0 も含めた範囲
                    var min = new Vector3(float.PositiveInfinity);
                    var max = new Vector3(float.NegativeInfinity);
                    foreach (var p in v)
                    {
                        min = Vector3.Min(min, p);
                        max = Vector3.Max(max, p);
                    }
                    o.Add("min", Floats(min));
                    o.Add("max", Floats(max));
                }
                if (moved.Count > 0)
                {
                    var indices = new BinaryData();
                    var values = new BinaryData();
                    foreach (var i in moved)
                    {
                        if (wide) indices.UInt((uint)i);
                        else indices.UShort(i);
                        values.Floats(v[i].X, v[i].Y, v[i].Z);
                    }
                    o.Add("sparse", new JsonObject
                    {
                        { "count", moved.Count },
                        { "indices", new JsonObject { { "bufferView", View(indices.ToArray()) }, { "componentType", wide ? UnsignedInt : UnsignedShort } } },
                        { "values", new JsonObject { { "bufferView", View(values.ToArray()) } } },
                    });
                }
                accessors.Add(o);
                return accessors.Count - 1;
            }

            private int Vec2(Vector2[] v)
            {
                var data = new BinaryData();
                foreach (var p in v) data.Floats(p.X, p.Y);
                return Accessor(data.ToArray(), Float, "VEC2", v.Length);
            }

            private int Vec4(Vector4[] v)
            {
                var data = new BinaryData();
                foreach (var p in v) data.Floats(p.X, p.Y, p.Z, p.W);
                return Accessor(data.ToArray(), Float, "VEC4", v.Length);
            }

            private int Colors(Vector4[] v)
            {
                var bytes = new byte[v.Length * 4];
                for (var i = 0; i < v.Length; i++)
                {
                    bytes[i * 4] = UnitByte(v[i].X);
                    bytes[i * 4 + 1] = UnitByte(v[i].Y);
                    bytes[i * 4 + 2] = UnitByte(v[i].Z);
                    bytes[i * 4 + 3] = UnitByte(v[i].W);
                }
                return Accessor(bytes, UnsignedByte, "VEC4", v.Length, normalized: true);
            }

            private int Joints(int[] joints, int jointCount, string where)
            {
                var data = new BinaryData();
                foreach (var j in joints)
                {
                    if (j < 0 || j >= jointCount) throw new KeshinWriteException($"{where} の骨の番号 {j} がスキンの骨の数 {jointCount} を超えています");
                    data.UShort(j);
                }
                return Accessor(data.ToArray(), UnsignedShort, "VEC4", joints.Length / 4);
            }

            private int Weights(float[] weights)
            {
                var bytes = new byte[weights.Length];
                for (var v = 0; v < weights.Length / 4; v++)
                {
                    var q = QuantizeWeights(weights[v * 4], weights[v * 4 + 1], weights[v * 4 + 2], weights[v * 4 + 3]);
                    Array.Copy(q, 0, bytes, v * 4, 4);
                }
                return Accessor(bytes, UnsignedByte, "VEC4", weights.Length / 4, normalized: true);
            }

            /// <summary>頂点が 65536 以下なら unsigned short、それより多ければ unsigned int</summary>
            private int Indices(int[] indices, int vertexCount)
            {
                var data = new BinaryData();
                var wide = vertexCount > 65536;
                foreach (var i in indices)
                {
                    if (wide) data.UInt((uint)i);
                    else data.UShort(i);
                }
                return Accessor(data.ToArray(), wide ? UnsignedInt : UnsignedShort, "SCALAR", indices.Length);
            }

            private static byte UnitByte(float f)
            {
                if (float.IsNaN(f)) throw new KeshinWriteException("頂点カラーに NaN があります");
                return (byte)Math.Round(Math.Min(1f, Math.Max(0f, f)) * 255f);
            }
        }

        private static float[] Floats(Vector3 v) => new[] { v.X, v.Y, v.Z };

        private static float[] Floats(Vector4 v) => new[] { v.X, v.Y, v.Z, v.W };

        private static float[] Floats(Quaternion q) => new[] { q.X, q.Y, q.Z, q.W };

        private static int Pad4(int n) => (n + 3) & ~3;

        /// <summary>glb の枠。JSON は空白で、BIN は 0 で 4 の倍数に埋める</summary>
        private static byte[] Frame(byte[] json, byte[] bin)
        {
            var jsonLength = Pad4(json.Length);
            var binLength = Pad4(bin.Length);
            var total = 12 + 8 + jsonLength + 8 + binLength;
            var data = new BinaryData();
            data.UInt(0x46546C67u);
            data.UInt(2);
            data.UInt((uint)total);
            data.UInt((uint)jsonLength);
            data.UInt(0x4E4F534Au);
            data.Bytes(json);
            for (var i = json.Length; i < jsonLength; i++) data.Byte(0x20);
            data.UInt((uint)binLength);
            data.UInt(0x004E4942u);
            data.Bytes(bin);
            for (var i = bin.Length; i < binLength; i++) data.Byte(0);
            return data.ToArray();
        }
    }

    /// <summary>リトルエンディアンで数を並べる。実数に NaN や無限大があれば拒む</summary>
    internal sealed class BinaryData
    {
        private readonly MemoryStream stream = new MemoryStream();
        private readonly BinaryWriter writer;

        public BinaryData()
        {
            writer = new BinaryWriter(stream);
        }

        public void Floats(params float[] values)
        {
            foreach (var f in values)
            {
                if (float.IsNaN(f) || float.IsInfinity(f)) throw new KeshinWriteException("NaN や無限大は書き出せません");
                writer.Write(f);
            }
        }

        public void UShort(int v)
        {
            if (v < 0 || v > 0xFFFF) throw new KeshinWriteException($"unsigned short に入らない数です: {v}");
            writer.Write((ushort)v);
        }

        public void UInt(uint v) => writer.Write(v);

        public void Byte(byte b) => writer.Write(b);

        public void Bytes(byte[] bytes) => writer.Write(bytes);

        public byte[] ToArray()
        {
            writer.Flush();
            return stream.ToArray();
        }
    }
}
