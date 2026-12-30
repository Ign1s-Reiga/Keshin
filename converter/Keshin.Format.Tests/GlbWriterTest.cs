using System.Numerics;
using System.Text;
using System.Text.Json;
using Keshin.Format.Model;
using Keshin.Format.Writing;
using SharpGLTF.Validation;
using Image = Keshin.Format.Model.Image;
using ModelRoot = SharpGLTF.Schema2.ModelRoot;
using ReadSettings = SharpGLTF.Schema2.ReadSettings;

namespace Keshin.Format.Tests;

public class GlbWriterTest
{
    /// <summary>glb を JSON と BIN に分ける</summary>
    private static (JsonElement Json, byte[] Bin) Split(byte[] glb)
    {
        Assert.Equal(0x46546C67u, BitConverter.ToUInt32(glb, 0));
        Assert.Equal(2u, BitConverter.ToUInt32(glb, 4));
        Assert.Equal((uint)glb.Length, BitConverter.ToUInt32(glb, 8));
        var jsonLength = (int)BitConverter.ToUInt32(glb, 12);
        Assert.Equal(0, jsonLength % 4);
        Assert.Equal(0x4E4F534Au, BitConverter.ToUInt32(glb, 16));
        var json = JsonDocument.Parse(Encoding.UTF8.GetString(glb, 20, jsonLength)).RootElement;
        var binLength = (int)BitConverter.ToUInt32(glb, 20 + jsonLength);
        Assert.Equal(0x004E4942u, BitConverter.ToUInt32(glb, 24 + jsonLength));
        Assert.Equal(glb.Length, 28 + jsonLength + binLength);
        return (json, glb.Skip(28 + jsonLength).ToArray());
    }

    [Fact]
    public void WritesGltfThatPassesStrictValidation()
    {
        var glb = GlbWriter.Write(TestAvatars.TwoBone());
        var model = ModelRoot.ReadGLB(new MemoryStream(glb), new ReadSettings { Validation = ValidationMode.Strict });
        Assert.Equal(3, model.LogicalNodes.Count);
        Assert.Single(model.LogicalSkins);
        Assert.Equal(2, model.LogicalSkins[0].JointsCount);
        var prim = model.LogicalMeshes.Single().Primitives.Single();
        Assert.Equal(1, prim.MorphTargetsCount);
        Assert.Equal(2, model.LogicalMaterials.Count);
    }

    [Fact]
    public void FollowsTheProfile()
    {
        var (json, bin) = Split(GlbWriter.Write(TestAvatars.TwoBone()));
        Assert.Equal("2.0", json.GetProperty("asset").GetProperty("version").GetString());
        Assert.Equal(0, json.GetProperty("scene").GetInt32());
        Assert.Equal(new[] { 0, 2 }, json.GetProperty("scenes")[0].GetProperty("nodes").EnumerateArray().Select(e => e.GetInt32()));
        Assert.Equal(new[] { "KHR_materials_unlit", "KESHIN_materials_toon" }, json.GetProperty("extensionsUsed").EnumerateArray().Select(e => e.GetString()));
        Assert.False(json.TryGetProperty("extensionsRequired", out _));
        Assert.Single(json.GetProperty("buffers").EnumerateArray());
        foreach (var view in json.GetProperty("bufferViews").EnumerateArray())
        {
            Assert.False(view.TryGetProperty("byteStride", out _));
            Assert.Equal(0, view.GetProperty("byteOffset").GetInt32() % 4);
        }
        var accessors = json.GetProperty("accessors");
        var attrs = json.GetProperty("meshes")[0].GetProperty("primitives")[0].GetProperty("attributes");
        JsonElement Acc(string name) => accessors[attrs.GetProperty(name).GetInt32()];
        Assert.Equal(5123, Acc("JOINTS_0").GetProperty("componentType").GetInt32());
        Assert.Equal(5121, Acc("WEIGHTS_0").GetProperty("componentType").GetInt32());
        Assert.True(Acc("WEIGHTS_0").GetProperty("normalized").GetBoolean());
        Assert.Equal(5121, Acc("COLOR_0").GetProperty("componentType").GetInt32());
        // 重みは頂点ごとに合計 255
        var weightsView = json.GetProperty("bufferViews")[Acc("WEIGHTS_0").GetProperty("bufferView").GetInt32()];
        var offset = weightsView.GetProperty("byteOffset").GetInt32();
        for (var v = 0; v < 3; v++) Assert.Equal(255, bin.Skip(offset + v * 4).Take(4).Sum(b => b));
        Assert.Equal(new byte[] { 128, 127, 0, 0 }, bin.Skip(offset + 8).Take(4).ToArray());
        var mesh = json.GetProperty("meshes")[0];
        Assert.Equal("stretch", mesh.GetProperty("extras").GetProperty("targetNames")[0].GetString());
        Assert.Equal(0.25f, mesh.GetProperty("weights")[0].GetSingle());
        var body = json.GetProperty("materials")[0];
        Assert.Equal("MASK", body.GetProperty("alphaMode").GetString());
        Assert.Equal(0.3f, body.GetProperty("alphaCutoff").GetSingle());
        Assert.Equal(0.4f, body.GetProperty("extensions").GetProperty("KESHIN_materials_toon").GetProperty("shadeColorFactor")[1].GetSingle());
        var toon = body.GetProperty("extensions").GetProperty("KESHIN_materials_toon");
        Assert.Equal(0.3f, toon.GetProperty("shadeBorder").GetSingle());
        Assert.Equal(0.5f, toon.GetProperty("shade2ndColorFactor")[3].GetSingle());
        Assert.False(toon.TryGetProperty("shadeStrength", out _));
        Assert.False(toon.TryGetProperty("shadeBorderColorFactor", out _));
        Assert.True(json.GetProperty("materials")[1].GetProperty("extensions").TryGetProperty("KHR_materials_unlit", out _));
        foreach (var material in json.GetProperty("materials").EnumerateArray())
        {
            var pbr = material.GetProperty("pbrMetallicRoughness");
            Assert.Equal(0f, pbr.GetProperty("metallicFactor").GetSingle());
            Assert.False(pbr.TryGetProperty("roughnessFactor", out _));
        }
    }

    [Fact]
    public void WritesImagesAsUris()
    {
        var a = TestAvatars.TwoBone();
        a.Images.Add(new Image(ImageFormat.Png, new byte[] { 1 }, 4, 2));
        a.Images.Add(new Image(ImageFormat.Jpeg, new byte[] { 2 }, 8, 6, alpha: new byte[] { 3 }));
        a.Materials[0].Image = 1;
        a.Materials[0].Sampler = new Sampler(Sampler.Nearest, Sampler.Nearest, Sampler.ClampToEdge, Sampler.Repeat);
        a.Materials[1].Image = 0;
        var (json, _) = Split(GlbWriter.Write(a));
        var images = json.GetProperty("images");
        Assert.Equal("textures/0.png", images[0].GetProperty("uri").GetString());
        Assert.Equal("image/png", images[0].GetProperty("mimeType").GetString());
        Assert.Equal("textures/1.jpg", images[1].GetProperty("uri").GetString());
        Assert.Equal("textures/1.alpha.png", images[1].GetProperty("extensions").GetProperty("KESHIN_image_alpha").GetProperty("uri").GetString());
        Assert.Contains("KESHIN_image_alpha", json.GetProperty("extensionsUsed").EnumerateArray().Select(e => e.GetString()));
        // 既定でないサンプラーだけを書く
        Assert.Single(json.GetProperty("samplers").EnumerateArray());
        Assert.Equal(2, json.GetProperty("textures").GetArrayLength());
        Assert.False(json.GetProperty("textures")[1].TryGetProperty("sampler", out _));
    }

    /// <summary>発光の画像は glTF の emissiveTexture、影の画像はトゥーンの拡張の shadeMultiplyTexture に、それぞれのサンプラーで書く</summary>
    [Fact]
    public void WritesShadeAndEmissiveTextures()
    {
        var a = TestAvatars.TwoBone();
        a.Images.Add(new Image(ImageFormat.Png, new byte[] { 1 }, 4, 2));
        a.Images.Add(new Image(ImageFormat.Png, new byte[] { 2 }, 1, 1));
        var body = a.Materials[0];
        body.Image = 0;
        body.ShadeImage = 1;
        body.ShadeSampler = new Sampler(Sampler.Nearest, Sampler.Nearest, Sampler.Repeat, Sampler.Repeat);
        body.EmissiveImage = 0;
        body.Emissive = new Vector3(0.5f, 0, 0);
        var (json, _) = Split(GlbWriter.Write(a));
        var textures = json.GetProperty("textures");
        var m = json.GetProperty("materials")[0];
        var emissive = textures[m.GetProperty("emissiveTexture").GetProperty("index").GetInt32()];
        Assert.Equal(0, emissive.GetProperty("source").GetInt32());
        Assert.False(emissive.TryGetProperty("sampler", out _));
        var shade = textures[m.GetProperty("extensions").GetProperty("KESHIN_materials_toon").GetProperty("shadeMultiplyTexture").GetProperty("index").GetInt32()];
        Assert.Equal(1, shade.GetProperty("source").GetInt32());
        var sampler = json.GetProperty("samplers")[shade.GetProperty("sampler").GetInt32()];
        Assert.Equal(Sampler.Nearest, sampler.GetProperty("magFilter").GetInt32());
        // 基本の画像と発光の画像は同じ画像・同じサンプラーなので、テクスチャも 1 つ
        Assert.Equal(m.GetProperty("pbrMetallicRoughness").GetProperty("baseColorTexture").GetProperty("index").GetInt32(), m.GetProperty("emissiveTexture").GetProperty("index").GetInt32());

        a.Materials[0].ShadeImage = 2;
        Assert.Throws<KeshinWriteException>(() => GlbWriter.Write(a));
    }

    [Fact]
    public void QuantizesWeightsToSum255()
    {
        Assert.Equal(new byte[] { 255, 0, 0, 0 }, GlbWriter.QuantizeWeights(1, 0, 0, 0));
        Assert.Equal(new byte[] { 128, 127, 0, 0 }, GlbWriter.QuantizeWeights(0.5f, 0.5f, 0, 0));
        Assert.Equal(new byte[] { 85, 85, 85, 0 }, GlbWriter.QuantizeWeights(1 / 3f, 1 / 3f, 1 / 3f, 0));
        Assert.Equal(new byte[] { 255, 0, 0, 0 }, GlbWriter.QuantizeWeights(0, 0, 0, 0));
        Assert.Equal(new byte[] { 0, 255, 0, 0 }, GlbWriter.QuantizeWeights(-1, 2, 0, 0));
        var rnd = new Random(1);
        for (var i = 0; i < 1000; i++)
        {
            var q = GlbWriter.QuantizeWeights(rnd.NextSingle(), rnd.NextSingle(), rnd.NextSingle(), rnd.NextSingle());
            Assert.Equal(255, q.Sum(b => b));
        }
    }

    [Fact]
    public void RejectsShapesOutsideTheProfile()
    {
        void Rejects(Action<Avatar> edit)
        {
            var a = TestAvatars.TwoBone();
            edit(a);
            Assert.Throws<KeshinWriteException>(() => GlbWriter.Write(a));
        }
        Rejects(a => a.Nodes[1].Mesh = 0); // 1 つのメッシュを 2 つのノードで使う
        Rejects(a => a.Nodes[1].Children.Add(0)); // 輪
        Rejects(a => a.Nodes[0].Children.Add(1)); // 親が 2 つ（同じ子を 2 回）
        Rejects(a => a.Nodes[1].Skin = 0); // メッシュのないノードにスキン
        Rejects(a => a.Nodes[2].Skin = -1); // スキンのないメッシュに骨の番号
        Rejects(a => a.Meshes[0].Primitives[0].Joints![4] = 2); // スキンの骨の数を超える
        Rejects(a => a.Meshes[0].Primitives[0].Positions[1] = new Vector3(float.NaN, 0, 0));
        Rejects(a => a.Meshes[0].Primitives[0].Indices = new[] { 0, 1, 3 });
        Rejects(a => a.Meshes[0].MorphNames.Add("extra"));
        Rejects(a => a.Skins[0].InverseBindMatrices.RemoveAt(1));
        Rejects(a => a.Nodes.Clear());
    }
}
