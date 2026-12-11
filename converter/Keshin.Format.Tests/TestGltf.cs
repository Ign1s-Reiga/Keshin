using System.Text;
using System.Text.Json.Nodes;

namespace Keshin.Format.Tests;

/// <summary>
/// CLI の読み込みのテストに使う glb を組む。JSON は <see cref="Json"/> を直接書き、頂点などのデータは
/// <see cref="Floats"/> などで BIN に足して accessor の番号を受け取る。
/// </summary>
internal sealed class TestGltf
{
    private readonly MemoryStream bin = new();
    private readonly JsonArray views = new();
    private readonly JsonArray accessors = new();
    private readonly JsonArray images = new();

    public JsonObject Json { get; } = new() { ["asset"] = new JsonObject { ["version"] = "2.0" } };

    /// <summary>シーンの根のノード</summary>
    public void Scene(params int[] roots)
    {
        Json["scene"] = 0;
        Json["scenes"] = new JsonArray(new JsonObject { ["nodes"] = Ints(roots) });
    }

    public static JsonArray Ints(params int[] values) => new(values.Select(v => (JsonNode?)v).ToArray());

    public static JsonArray Numbers(params float[] values) => new(values.Select(v => (JsonNode?)v).ToArray());

    public int Floats(string type, params float[] v)
    {
        var data = new byte[v.Length * 4];
        Buffer.BlockCopy(v, 0, data, 0, data.Length);
        JsonArray? min = null, max = null;
        if (type == "VEC3")
        {
            min = new JsonArray();
            max = new JsonArray();
            for (var d = 0; d < 3; d++)
            {
                var values = v.Where((_, i) => i % 3 == d).ToArray();
                min.Add(values.Min());
                max.Add(values.Max());
            }
        }
        return Accessor(data, 5126, type, v.Length / Dims(type), min, max);
    }

    public int UShorts(string type, params int[] v) =>
        Accessor(v.SelectMany(x => BitConverter.GetBytes((ushort)x)).ToArray(), 5123, type, v.Length / Dims(type));

    public int Indices(params int[] v) =>
        Accessor(v.SelectMany(x => BitConverter.GetBytes((uint)x)).ToArray(), 5125, "SCALAR", v.Length);

    /// <summary>bufferView に入れた画像。images の番号を返す</summary>
    public int Image(byte[] bytes, string mimeType)
    {
        images.Add(new JsonObject { ["bufferView"] = View(bytes), ["mimeType"] = mimeType });
        return images.Count - 1;
    }

    public byte[] Build()
    {
        while (bin.Length % 4 != 0) bin.WriteByte(0);
        var json = (JsonObject)Json.DeepClone();
        if (accessors.Count > 0) json["accessors"] = accessors.DeepClone();
        if (views.Count > 0) json["bufferViews"] = views.DeepClone();
        if (images.Count > 0) json["images"] = images.DeepClone();
        if (bin.Length > 0) json["buffers"] = new JsonArray(new JsonObject { ["byteLength"] = bin.Length });
        var text = Encoding.UTF8.GetBytes(json.ToJsonString()).ToList();
        while (text.Count % 4 != 0) text.Add(0x20);
        var o = new MemoryStream();
        var w = new BinaryWriter(o);
        var total = 12 + 8 + text.Count + (bin.Length > 0 ? 8 + (int)bin.Length : 0);
        w.Write(0x46546C67u);
        w.Write(2u);
        w.Write((uint)total);
        w.Write((uint)text.Count);
        w.Write(0x4E4F534Au);
        w.Write(text.ToArray());
        if (bin.Length > 0)
        {
            w.Write((uint)bin.Length);
            w.Write(0x004E4942u);
            w.Write(bin.ToArray());
        }
        w.Flush();
        return o.ToArray();
    }

    private static int Dims(string type) => type switch
    {
        "SCALAR" => 1,
        "VEC2" => 2,
        "VEC3" => 3,
        "VEC4" => 4,
        "MAT4" => 16,
        _ => throw new ArgumentException(type),
    };

    private int View(byte[] data)
    {
        while (bin.Length % 4 != 0) bin.WriteByte(0);
        var offset = (int)bin.Length;
        bin.Write(data);
        views.Add(new JsonObject { ["buffer"] = 0, ["byteOffset"] = offset, ["byteLength"] = data.Length });
        return views.Count - 1;
    }

    private int Accessor(byte[] data, int componentType, string type, int count, JsonArray? min = null, JsonArray? max = null)
    {
        var a = new JsonObject { ["bufferView"] = View(data), ["componentType"] = componentType, ["count"] = count, ["type"] = type };
        if (min != null)
        {
            a["min"] = min;
            a["max"] = max;
        }
        accessors.Add(a);
        return accessors.Count - 1;
    }

    /// <summary>Humanoid の必須の骨 15 個（その名前のノード）</summary>
    public static readonly string[] HumanoidNames =
    {
        "Hips", "Spine", "Head", "LeftUpperArm", "LeftLowerArm", "LeftHand", "RightUpperArm", "RightLowerArm", "RightHand",
        "LeftUpperLeg", "LeftLowerLeg", "LeftFoot", "RightUpperLeg", "RightLowerLeg", "RightFoot",
    };

    /// <summary>HumanoidNames の対応表（`{"hips": "Hips", ...}`）</summary>
    public static string HumanoidMapJson() =>
        new JsonObject(HumanoidNames.Select(n => new KeyValuePair<string, JsonNode?>(char.ToLowerInvariant(n[0]) + n.Substring(1), n))).ToJsonString();

    /// <summary>
    /// 変換できるひととおりのアバター。Hips は (0, 1, 0) にあり、体（Body）は Hips と Spine の 2 本の骨のスキン付きの三角形。
    /// 初期姿勢での体の高さは 0.5～1.5 m（基準身長 1 m）。マテリアル 1 つと PNG のテクスチャ 1 枚
    /// </summary>
    public static TestGltf HumanoidAvatar()
    {
        var g = new TestGltf();
        int[] parent = { -1, 0, 1, 1, 3, 4, 1, 6, 7, 0, 9, 10, 0, 12, 13, 0 };
        var nodes = new JsonArray();
        for (var i = 0; i < parent.Length; i++)
        {
            var node = new JsonObject { ["name"] = i < 15 ? HumanoidNames[i] : "Body" };
            var children = Enumerable.Range(0, parent.Length).Where(c => parent[c] == i).ToArray();
            if (children.Length > 0) node["children"] = Ints(children);
            nodes.Add(node);
        }
        nodes[0]!["translation"] = Numbers(0, 1, 0);
        nodes[15]!["mesh"] = 0;
        nodes[15]!["skin"] = 0;
        g.Json["nodes"] = nodes;
        g.Scene(0);
        var ibm = new float[32];
        for (var j = 0; j < 2; j++)
        {
            ibm[j * 16] = ibm[j * 16 + 5] = ibm[j * 16 + 10] = ibm[j * 16 + 15] = 1f;
            ibm[j * 16 + 13] = -1f;
        }
        g.Json["skins"] = new JsonArray(new JsonObject { ["joints"] = Ints(0, 1), ["inverseBindMatrices"] = g.Floats("MAT4", ibm) });
        var attributes = new JsonObject
        {
            ["POSITION"] = g.Floats("VEC3", 0, 0.5f, 0, 0.5f, 0.5f, 0, 0, 1.5f, 0),
            ["NORMAL"] = g.Floats("VEC3", 0, 0, 1, 0, 0, 1, 0, 0, 1),
            ["TEXCOORD_0"] = g.Floats("VEC2", 0, 0, 1, 0, 0, 1),
            ["JOINTS_0"] = g.UShorts("VEC4", 0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0),
            ["WEIGHTS_0"] = g.Floats("VEC4", 1, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0),
        };
        g.Json["meshes"] = new JsonArray(new JsonObject
        {
            ["primitives"] = new JsonArray(new JsonObject { ["attributes"] = attributes, ["indices"] = g.Indices(0, 1, 2), ["material"] = 0 }),
        });
        g.Json["materials"] = new JsonArray(new JsonObject
        {
            ["name"] = "Skin",
            ["pbrMetallicRoughness"] = new JsonObject { ["baseColorTexture"] = new JsonObject { ["index"] = 0 } },
        });
        g.Json["textures"] = new JsonArray(new JsonObject { ["source"] = g.Image(TestImages.Png(4, 4), "image/png") });
        return g;
    }
}
