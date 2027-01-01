using System.Formats.Tar;
using System.IO.Compression;
using System.Numerics;
using System.Text.Json;
using System.Text.Json.Nodes;
using Keshin.Cli;
using Keshin.Format.Model;

namespace Keshin.Format.Tests;

public class GltfImporterTest
{
    private static (Avatar Avatar, List<string> Warnings) Import(TestGltf g, ImportOptions? options = null)
    {
        var loadWarnings = new List<string>();
        var model = GltfImporter.ParseGlb(g.Build(), loadWarnings);
        var importer = new GltfImporter(model, options ?? new ImportOptions { Humanoid = new(), Height = 1f });
        importer.Warnings.AddRange(loadWarnings);
        var avatar = importer.Run();
        return (avatar, importer.Warnings);
    }

    private static void Close(Vector3 expected, Vector3 actual) =>
        Assert.True(Vector3.Distance(expected, actual) < 1e-5f, $"{expected} != {actual}");

    private static JsonObject Mesh(JsonObject attributes, int? indices = null, int? mode = null)
    {
        var p = new JsonObject { ["attributes"] = attributes };
        if (indices != null) p["indices"] = indices;
        if (mode != null) p["mode"] = mode;
        return new JsonObject { ["primitives"] = new JsonArray(p) };
    }

    [Fact]
    public void KeepsOnlyNodesReachableFromTheScene()
    {
        var g = new TestGltf();
        g.Json["nodes"] = new JsonArray(
            new JsonObject { ["name"] = "A", ["children"] = TestGltf.Ints(2, 3) },
            new JsonObject { ["name"] = "Lonely" },
            new JsonObject(),
            new JsonObject { ["name"] = "M", ["matrix"] = TestGltf.Numbers(2, 0, 0, 0, 0, 2, 0, 0, 0, 0, 2, 0, 1, 2, 3, 1) });
        g.Scene(0);
        var (a, warnings) = Import(g);
        Assert.Equal(new[] { "A", "node2", "M" }, a.Nodes.Select(n => n.Name));
        Assert.Equal(new[] { 1, 2 }, a.Nodes[0].Children);
        Close(new Vector3(1, 2, 3), a.Nodes[2].Translation);
        Close(new Vector3(2, 2, 2), a.Nodes[2].Scale);
        Assert.Contains(warnings, w => w.Contains("シーンから辿れないノード 1 個を落としました"));
    }

    [Fact]
    public void TurnsStripsIntoTrianglesAndFillsMissingAttributes()
    {
        var g = new TestGltf();
        var quad = g.Floats("VEC3", 0, 0, 0, 1, 0, 0, 0, 1, 0, 1, 1, 0);
        var tangent = g.Floats("VEC4", 1, 0, 0, 1, 1, 0, 0, 1, 1, 0, 0, 1, 1, 0, 0, 1);
        var mesh = Mesh(new JsonObject { ["POSITION"] = quad, ["TANGENT"] = tangent }, mode: 5);
        ((JsonArray)mesh["primitives"]!).Add(new JsonObject { ["attributes"] = new JsonObject { ["POSITION"] = g.Floats("VEC3", 0, 0, 0) }, ["mode"] = 0 });
        g.Json["meshes"] = new JsonArray(mesh);
        g.Json["nodes"] = new JsonArray(new JsonObject { ["name"] = "Quad", ["mesh"] = 0 });
        g.Scene(0);
        var (a, warnings) = Import(g);
        var p = a.Meshes.Single().Primitives.Single();
        Assert.Equal(6, p.Indices.Length);
        Assert.All(p.Normals, n => Close(Vector3.UnitZ, n));
        Assert.Equal(new Vector2[4], p.Uv0);
        Assert.Null(p.Joints);
        Assert.Contains(warnings, w => w.Contains("POINTS のプリミティブは三角形ではないので落としました"));
        Assert.Contains(warnings, w => w.Contains("頂点の属性 TANGENT は使わないので落としました"));
    }

    [Fact]
    public void MergesEightBoneWeightsIntoFour()
    {
        var g = new TestGltf();
        var nodes = new JsonArray();
        // 骨は J0 を根にした木（SharpGLTF はスキンの骨が 1 つの根の下にあることを求める）
        nodes.Add(new JsonObject { ["name"] = "J0", ["children"] = TestGltf.Ints(1, 2, 3, 4, 5) });
        for (var i = 1; i < 6; i++) nodes.Add(new JsonObject { ["name"] = $"J{i}" });
        nodes.Add(new JsonObject { ["name"] = "Skinned", ["mesh"] = 0, ["skin"] = 0 });
        g.Json["nodes"] = nodes;
        g.Scene(0, 6);
        g.Json["skins"] = new JsonArray(new JsonObject { ["joints"] = TestGltf.Ints(0, 1, 2, 3, 4, 5) });
        g.Json["meshes"] = new JsonArray(Mesh(new JsonObject
        {
            ["POSITION"] = g.Floats("VEC3", 0, 0, 0, 1, 0, 0, 0, 1, 0),
            ["JOINTS_0"] = g.UShorts("VEC4", 0, 1, 2, 3, 1, 0, 0, 0, 1, 0, 0, 0),
            ["WEIGHTS_0"] = g.Floats("VEC4", 0.1f, 0.2f, 0.05f, 0.05f, 1, 0, 0, 0, 1, 0, 0, 0),
            ["JOINTS_1"] = g.UShorts("VEC4", 4, 5, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
            ["WEIGHTS_1"] = g.Floats("VEC4", 0.3f, 0.3f, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
        }, g.Indices(0, 1, 2)));
        var (a, warnings) = Import(g);
        var p = a.Meshes.Single().Primitives.Single();
        Assert.Equal(new[] { 4, 5, 1, 0 }, p.Joints!.Take(4));
        Assert.Equal(new[] { 0.3f, 0.3f, 0.2f, 0.1f }, p.Weights!.Take(4));
        Assert.Equal(new[] { 1, 0, 0, 0 }, p.Joints!.Skip(4).Take(4));
        Assert.Equal(6, a.Skins.Single().Joints.Count);
        Assert.Equal(0, a.Nodes[6].Skin);
        Assert.Contains(warnings, w => w.Contains("骨の重みを、重い順に 4 本へまとめました（1 頂点）"));
        Assert.Contains(warnings, w => w.Contains("逆バインド行列がないので、初期姿勢から作りました"));
    }

    [Fact]
    public void ReadsShapeKeysAndTheirNames()
    {
        var g = new TestGltf();
        var mesh = Mesh(new JsonObject
        {
            ["POSITION"] = g.Floats("VEC3", 0, 0, 0, 1, 0, 0, 0, 1, 0),
            ["NORMAL"] = g.Floats("VEC3", 0, 0, 1, 0, 0, 1, 0, 0, 1),
        }, g.Indices(0, 1, 2));
        mesh["primitives"]![0]!["targets"] = new JsonArray(
            new JsonObject { ["POSITION"] = g.Floats("VEC3", 0, 0.1f, 0, 0, 0, 0, 0, 0, 0) },
            new JsonObject { ["POSITION"] = g.Floats("VEC3", 0, 0, 0, 0, 0, 0, 0, 0, 0), ["NORMAL"] = g.Floats("VEC3", 0, 1, 0, 0, 1, 0, 0, 1, 0) });
        mesh["weights"] = TestGltf.Numbers(0.5f, 2f);
        mesh["extras"] = new JsonObject { ["targetNames"] = new JsonArray("Blink", "") };
        g.Json["meshes"] = new JsonArray(mesh);
        g.Json["nodes"] = new JsonArray(new JsonObject { ["name"] = "Face", ["mesh"] = 0 }, new JsonObject { ["name"] = "Copy", ["mesh"] = 0 });
        g.Scene(0, 1);
        var (a, warnings) = Import(g);
        Assert.Equal(2, a.Meshes.Count);
        Assert.Equal(new[] { 0, 1 }, a.Nodes.Select(n => n.Mesh));
        var face = a.Meshes[0];
        Assert.Equal(new[] { "Blink", "morph1" }, face.MorphNames);
        Assert.Equal(new[] { 0.5f, 1f }, face.MorphWeights);
        var p = face.Primitives.Single();
        Assert.Equal(0.1f, p.Morphs[0].Positions[0].Y);
        Assert.Null(p.Morphs[0].Normals);
        Assert.NotNull(p.Morphs[1].Normals);
        Assert.Contains(warnings, w => w.Contains("シェイプキーの最初の重みを 0～1 に収めました"));
        Assert.Contains(warnings, w => w.Contains("を複数のノードが使っているので、ノード「Copy」の分を複製しました"));
    }

    /// <summary>プリミティブどうしが頂点を共有するメッシュ（UniVRM の VRM など）は、プリミティブごとに三角形が使う頂点だけを持つ</summary>
    [Fact]
    public void KeepsOnlyTheVerticesEachPrimitiveUses()
    {
        var g = new TestGltf();
        var attributes = new JsonObject
        {
            ["POSITION"] = g.Floats("VEC3", 0, 0, 0, 1, 0, 0, 0, 1, 0, 2, 0, 0, 2, 1, 0),
            ["NORMAL"] = g.Floats("VEC3", 0, 0, 1, 0, 0, 1, 0, 0, 1, 0, 0, 1, 0, 1, 0),
            ["TEXCOORD_0"] = g.Floats("VEC2", 0, 0, 0.25f, 0, 0.5f, 0, 0.75f, 0, 1, 0),
        };
        // シェイプキーは 1 番と 3 番の頂点を動かす（どちらのプリミティブも同じアクセサーを使う）
        var smile = g.Floats("VEC3", 0, 0, 0, 0, 0.1f, 0, 0, 0, 0, 0, 0.3f, 0, 0, 0, 0);
        JsonObject Primitive(int indices) => new JsonObject
        {
            ["attributes"] = attributes.DeepClone(),
            ["indices"] = indices,
            ["targets"] = new JsonArray(new JsonObject { ["POSITION"] = smile }),
        };
        g.Json["meshes"] = new JsonArray(new JsonObject
        {
            ["primitives"] = new JsonArray(Primitive(g.Indices(0, 1, 2)), Primitive(g.Indices(2, 3, 4))),
            ["extras"] = new JsonObject { ["targetNames"] = new JsonArray("Smile") },
        });
        g.Json["nodes"] = new JsonArray(new JsonObject { ["name"] = "Face", ["mesh"] = 0 });
        g.Scene(0);
        var (a, _) = Import(g);
        var prims = a.Meshes.Single().Primitives;
        Assert.Equal(new[] { new Vector3(0, 0, 0), new Vector3(1, 0, 0), new Vector3(0, 1, 0) }, prims[0].Positions);
        Assert.Equal(new[] { 0, 1, 2 }, prims[0].Indices);
        Assert.Equal(new[] { Vector3.Zero, new Vector3(0, 0.1f, 0), Vector3.Zero }, prims[0].Morphs[0].Positions);
        Assert.Equal(new[] { new Vector3(0, 1, 0), new Vector3(2, 0, 0), new Vector3(2, 1, 0) }, prims[1].Positions);
        Assert.Equal(new[] { Vector3.UnitZ, Vector3.UnitZ, Vector3.UnitY }, prims[1].Normals);
        Assert.Equal(new[] { new Vector2(0.5f, 0), new Vector2(0.75f, 0), new Vector2(1, 0) }, prims[1].Uv0);
        Assert.Equal(new[] { 0, 1, 2 }, prims[1].Indices);
        Assert.Equal(new[] { Vector3.Zero, new Vector3(0, 0.3f, 0), Vector3.Zero }, prims[1].Morphs[0].Positions);
    }

    [Fact]
    public void ConvertsMaterialsAndPassesImagesThrough()
    {
        var g = new TestGltf();
        g.Json["nodes"] = new JsonArray(new JsonObject { ["name"] = "N" });
        g.Scene(0);
        g.Json["extensionsUsed"] = new JsonArray("KHR_materials_unlit");
        g.Json["materials"] = new JsonArray(
            new JsonObject
            {
                ["name"] = "Body",
                ["pbrMetallicRoughness"] = new JsonObject
                {
                    ["baseColorFactor"] = TestGltf.Numbers(1, 0.5f, 0.25f, 1),
                    ["baseColorTexture"] = new JsonObject { ["index"] = 0, ["texCoord"] = 1 },
                },
                ["emissiveFactor"] = TestGltf.Numbers(1, 0, 0),
                ["alphaMode"] = "MASK",
                ["alphaCutoff"] = 0.25f,
                ["doubleSided"] = true,
            },
            new JsonObject
            {
                ["pbrMetallicRoughness"] = new JsonObject { ["baseColorFactor"] = TestGltf.Numbers(2, 0, 0, 1) },
                ["extensions"] = new JsonObject { ["KHR_materials_unlit"] = new JsonObject() },
            });
        g.Json["samplers"] = new JsonArray(new JsonObject { ["magFilter"] = 9728, ["minFilter"] = 9984, ["wrapS"] = 33071, ["wrapT"] = 33648 });
        g.Json["textures"] = new JsonArray(new JsonObject { ["source"] = g.Image(TestImages.Png(4, 2), "image/png"), ["sampler"] = 0 });
        var (a, warnings) = Import(g);

        var body = a.Materials[0];
        Assert.Equal("Body", body.Name);
        Assert.Equal(Shading.Toon, body.Shading);
        Assert.Equal(new Vector4(1, 0.5f, 0.25f, 1), body.BaseColor);
        Assert.Equal(0, body.Image);
        Assert.Equal(new Sampler(9728, 9984, Sampler.ClampToEdge, Sampler.MirroredRepeat), body.Sampler);
        Assert.Equal(AlphaMode.Mask, body.AlphaMode);
        Assert.Equal(0.25f, body.AlphaCutoff);
        Assert.True(body.DoubleSided);
        Assert.Equal(new Vector3(1, 0, 0), body.Emissive);

        var unlit = a.Materials[1];
        Assert.Equal("material1", unlit.Name);
        Assert.Equal(Shading.Unlit, unlit.Shading);
        Assert.Equal(new Vector4(1, 0, 0, 1), unlit.BaseColor);
        Assert.Equal(-1, unlit.Image);

        var image = a.Images.Single();
        Assert.Equal(ImageFormat.Png, image.Format);
        Assert.Equal((4, 2), (image.Width, image.Height));
        Assert.Equal(TestImages.Png(4, 2), image.Bytes);
        Assert.Contains(warnings, w => w.Contains("2 つ目の UV を使っていますが、1 つ目の UV として扱います"));
        Assert.Contains(warnings, w => w.Contains("マテリアル「material1」の基本の色を 0～1 に収めました"));
        Assert.Contains(warnings, w => w.Contains("検査を省いて読みました"));
    }

    /// <summary>
    /// 発光のテクスチャは、拡大・ずらしが基本のテクスチャと同じ時だけ使う（UV は基本のテクスチャに合わせて焼くため）。
    /// 違う時は、テクスチャの無い発光で全体が光らないように、発光を入れない
    /// </summary>
    [Fact]
    public void UsesTheEmissiveTextureOnlyWhenItSharesTheBaseUv()
    {
        var g = new TestGltf();
        g.Json["nodes"] = new JsonArray(new JsonObject { ["name"] = "N" });
        g.Scene(0);
        g.Json["extensionsUsed"] = new JsonArray("KHR_texture_transform");
        JsonObject Moved() => new JsonObject { ["KHR_texture_transform"] = new JsonObject { ["scale"] = TestGltf.Numbers(2, 2) } };
        g.Json["materials"] = new JsonArray(
            new JsonObject
            {
                ["name"] = "Glow",
                ["pbrMetallicRoughness"] = new JsonObject { ["baseColorTexture"] = new JsonObject { ["index"] = 0 } },
                ["emissiveFactor"] = TestGltf.Numbers(0, 1, 0.5f),
                ["emissiveTexture"] = new JsonObject { ["index"] = 1 },
            },
            new JsonObject
            {
                ["name"] = "Moved",
                ["pbrMetallicRoughness"] = new JsonObject { ["baseColorTexture"] = new JsonObject { ["index"] = 0 } },
                ["emissiveFactor"] = TestGltf.Numbers(1, 1, 1),
                ["emissiveTexture"] = new JsonObject { ["index"] = 1, ["extensions"] = Moved() },
            },
            new JsonObject
            {
                ["name"] = "BothMoved",
                ["pbrMetallicRoughness"] = new JsonObject { ["baseColorTexture"] = new JsonObject { ["index"] = 0, ["extensions"] = Moved() } },
                ["emissiveFactor"] = TestGltf.Numbers(1, 1, 1),
                ["emissiveTexture"] = new JsonObject { ["index"] = 1, ["extensions"] = Moved() },
            });
        g.Json["samplers"] = new JsonArray(new JsonObject { ["magFilter"] = 9728, ["wrapS"] = 33071 });
        g.Json["textures"] = new JsonArray(
            new JsonObject { ["source"] = g.Image(TestImages.Png(4, 4), "image/png") },
            new JsonObject { ["source"] = g.Image(TestImages.Png(2, 2), "image/png"), ["sampler"] = 0 });
        var (a, warnings) = Import(g);

        var glow = a.Materials[0];
        Assert.Equal(new Vector3(0, 1, 0.5f), glow.Emissive);
        Assert.Equal(1, glow.EmissiveImage);
        Assert.Equal(new Sampler(9728, null, Sampler.ClampToEdge, Sampler.Repeat), glow.EmissiveSampler);
        Assert.Equal((2, 2), (a.Images[1].Width, a.Images[1].Height));

        var moved = a.Materials[1];
        Assert.Equal(Vector3.Zero, moved.Emissive);
        Assert.Equal(-1, moved.EmissiveImage);
        Assert.Contains(warnings, w => w.Contains("マテリアル「Moved」の発光は、テクスチャの拡大・ずらしが基本のテクスチャと違うので入れませんでした"));

        var both = a.Materials[2];
        Assert.Equal(Vector3.One, both.Emissive);
        Assert.Equal(1, both.EmissiveImage);
        Assert.DoesNotContain(warnings, w => w.Contains("BothMoved"));
        Assert.Equal(2, a.Images.Count);
    }

    [Fact]
    public void MapsHumanoidBonesByNodeName()
    {
        var map = TestGltf.HumanoidNames.Select(n => new KeyValuePair<string, string>(char.ToLowerInvariant(n[0]) + n.Substring(1), n)).ToList();
        map.Add(new("leftThumbIntermediate", "LeftHand"));
        var (a, warnings) = Import(TestGltf.HumanoidAvatar(), new ImportOptions { Humanoid = map });
        Assert.Equal(0, a.Humanoid[HumanBone.Hips]);
        Assert.Equal(14, a.Humanoid[HumanBone.RightFoot]);
        Assert.False(a.Humanoid.ContainsKey(HumanBone.Chest));
        Assert.Contains(warnings, w => w.Contains("対応表の骨のうち、Keshin で使わない 1 個は使いません（leftThumbIntermediate）"));

        string Fails(List<KeyValuePair<string, string>>? humanoid, Action<TestGltf>? edit = null)
        {
            var g = TestGltf.HumanoidAvatar();
            edit?.Invoke(g);
            return Assert.Throws<ConvertException>(() => Import(g, new ImportOptions { Humanoid = humanoid })).Message;
        }
        Assert.Contains("--humanoid で対応表", Fails(null));
        Assert.Contains("対応表の hips のノード「Pelvis」が見つかりません", Fails(new() { new("hips", "Pelvis") }));
        Assert.Contains("対応表の hips のノード「Hips」に当てはまるノードが 2 個あります（「Hips」、「Hips/Hips」）",
            Fails(new() { new("hips", "Hips") }, g => g.Json["nodes"]![15]!["name"] = "Hips"));
        // 親からの道筋なら区別できる
        var g2 = TestGltf.HumanoidAvatar();
        g2.Json["nodes"]![15]!["name"] = "Hips";
        var (byPath, _) = Import(g2, new ImportOptions { Humanoid = new() { new("hips", "Hips/Hips"), new("spine", "Hips/Spine") } });
        Assert.Equal(15, byPath.Humanoid[HumanBone.Hips]);
        Assert.Equal(1, byPath.Humanoid[HumanBone.Spine]);
    }

    [Fact]
    public void TellsSameNamedSiblingsApartByTheirNumber()
    {
        // 衣装を重ねたアバターのように、同じ親の下に Spine が 2 つ並ぶ。2 つ目の Spine の子を「Spine[1]」で指す
        var g = new TestGltf();
        g.Json["nodes"] = new JsonArray(
            new JsonObject { ["name"] = "Root", ["children"] = TestGltf.Ints(1, 2, 3) },
            new JsonObject { ["name"] = "Spine" },
            new JsonObject { ["name"] = "Spine", ["children"] = TestGltf.Ints(4) },
            new JsonObject { ["name"] = "Other" },
            new JsonObject { ["name"] = "Tip" });
        g.Scene(0);
        JsonObject Rotation(string node, string source) => new()
        {
            ["type"] = "rotation", ["name"] = node, ["enabled"] = true, ["active"] = true, ["isActive"] = true, ["locked"] = false,
            ["node"] = node, ["weight"] = 1f, ["sources"] = new JsonArray(new JsonObject { ["node"] = source, ["weight"] = 1f }),
            ["rotationAtRest"] = TestGltf.Numbers(0, 0, 0), ["rotationOffset"] = TestGltf.Numbers(0, 0, 0), ["rotationAxis"] = new JsonArray(true, true, true),
        };
        var constraints = UnityJson.ParseConstraints(System.Text.Encoding.UTF8.GetBytes(new JsonObject
        {
            ["format"] = "keshin-constraints-unity",
            ["version"] = 1,
            ["constraints"] = new JsonArray(Rotation("Root/Spine[1]/Tip", "Root/Spine[0]"), Rotation("Root/Other", "Root/Spine")),
        }.ToJsonString()), "test");
        var (a, warnings) = Import(g, new ImportOptions { Humanoid = new(), Height = 1f, Constraints = constraints });
        var tip = Assert.Single(a.Constraints.Constraints, c => c.Name == "Root/Spine[1]/Tip");
        Assert.Equal("Tip", a.Nodes[tip.Node].Name);
        Assert.Equal(2, a.Nodes.FindIndex(n => n.Children.Contains(tip.Node)));
        Assert.Equal(1, tip.Sources.Single().Node);
        // 番号の無い「Spine」は 2 つに当てはまるので、その source は外れる
        Assert.DoesNotContain(a.Constraints.Constraints, c => c.Name == "Root/Other");
        Assert.Contains(warnings, w => w.Contains("source が残らなかったコンストレイント 1 個"));
    }

    [Fact]
    public void BakesTextureTransformsIntoUvs()
    {
        var g = new TestGltf();
        g.Json["extensionsUsed"] = new JsonArray("KHR_texture_transform");
        g.Json["materials"] = new JsonArray(new JsonObject
        {
            ["name"] = "Tiled",
            ["pbrMetallicRoughness"] = new JsonObject
            {
                ["baseColorTexture"] = new JsonObject
                {
                    ["index"] = 0,
                    ["extensions"] = new JsonObject { ["KHR_texture_transform"] = new JsonObject { ["offset"] = TestGltf.Numbers(0.5f, 0), ["scale"] = TestGltf.Numbers(2, 2) } },
                },
            },
        });
        g.Json["textures"] = new JsonArray(new JsonObject { ["source"] = g.Image(TestImages.Png(2, 2), "image/png") });
        var mesh = Mesh(new JsonObject
        {
            ["POSITION"] = g.Floats("VEC3", 0, 0, 0, 1, 0, 0, 0, 1, 0),
            ["TEXCOORD_0"] = g.Floats("VEC2", 0, 0, 1, 1, 0.25f, 0.5f),
        }, g.Indices(0, 1, 2));
        mesh["primitives"]![0]!["material"] = 0;
        g.Json["meshes"] = new JsonArray(mesh);
        g.Json["nodes"] = new JsonArray(new JsonObject { ["name"] = "N", ["mesh"] = 0 });
        g.Scene(0);
        var (a, warnings) = Import(g);
        Assert.Equal(new[] { new Vector2(0.5f, 0), new Vector2(2.5f, 2), new Vector2(1, 1) }, a.Meshes[0].Primitives[0].Uv0);
        Assert.Contains(warnings, w => w.Contains("テクスチャの変換（KHR_texture_transform）を UV に焼き込みました（マテリアル 1 個）"));
    }

    [Fact]
    public void TakesTheBaseHeightFromTheMeshInTheRestPose()
    {
        var map = TestGltf.HumanoidNames.Select(n => new KeyValuePair<string, string>(char.ToLowerInvariant(n[0]) + n.Substring(1), n)).ToList();
        // スキン付きの体は 0.5～1.5 m
        var (skinned, _) = Import(TestGltf.HumanoidAvatar(), new ImportOptions { Humanoid = map });
        Assert.Equal(1f, skinned.Meta.BaseHeight, 5);
        var (given, _) = Import(TestGltf.HumanoidAvatar(), new ImportOptions { Humanoid = map, Height = 1.42f });
        Assert.Equal(1.42f, given.Meta.BaseHeight);

        // スキンのないメッシュは、ノードの姿勢で動かしてから測る（0～0.5 を 2 倍して 2 m 上げる）
        var g = new TestGltf();
        g.Json["meshes"] = new JsonArray(Mesh(new JsonObject { ["POSITION"] = g.Floats("VEC3", 0, 0, 0, 1, 0, 0, 0, 0.5f, 0) }, g.Indices(0, 1, 2)));
        g.Json["nodes"] = new JsonArray(new JsonObject { ["name"] = "Box", ["mesh"] = 0, ["translation"] = TestGltf.Numbers(0, 2, 0), ["scale"] = TestGltf.Numbers(2, 2, 2) });
        g.Scene(0);
        var (box, _) = Import(g, new ImportOptions { Humanoid = new() });
        Assert.Equal(1f, box.Meta.BaseHeight, 5);
    }
}

public class CliTest
{
    private static (int Code, string Output, string Error) Run(params string[] args)
    {
        var output = new StringWriter();
        var error = new StringWriter();
        var code = Program.Run(args, output, error);
        return (code, output.ToString(), error.ToString());
    }

    [Fact]
    public void ConvertsAGlbIntoAKeshinFile()
    {
        var dir = Directory.CreateTempSubdirectory("keshin-cli-").FullName;
        var input = Path.Combine(dir, "avatar.glb");
        File.WriteAllBytes(input, TestGltf.HumanoidAvatar().Build());
        var map = Path.Combine(dir, "humanoid.json");
        File.WriteAllText(map, TestGltf.HumanoidMapJson());

        var (code, output, error) = Run(input, "--humanoid", map, "--author", "me", "--license-confirmed");
        Assert.True(code == 0, error);
        Assert.Contains("avatar.keshin に書き出しました", output);
        Assert.Contains("ノード 16、メッシュ 1（プリミティブ 1）、ポリゴン 1、頂点 3、シェイプキー 0", output);
        Assert.Contains("基準身長 1 m", output);

        using var tar = new TarReader(new GZipStream(File.OpenRead(Path.Combine(dir, "avatar.keshin")), CompressionMode.Decompress));
        var first = tar.GetNextEntry()!;
        Assert.Equal("manifest.json", first.Name);
        var manifest = JsonDocument.Parse(first.DataStream!).RootElement;
        Assert.Equal("avatar", manifest.GetProperty("name").GetString());
        Assert.Equal("me", manifest.GetProperty("author").GetString());
        Assert.Equal("gltf", manifest.GetProperty("source").GetString());
        Assert.True(manifest.GetProperty("licenseConfirmed").GetBoolean());
        Assert.Equal("0-Hips", manifest.GetProperty("humanoid").GetProperty("hips").GetString());
        var names = new List<string>();
        for (var e = tar.GetNextEntry(); e != null; e = tar.GetNextEntry()) names.Add(e.Name);
        Assert.Equal(new[] { "model.glb", "textures/0.png" }, names);
    }

    [Fact]
    public void JpegOptionWritesJpegTextures()
    {
        var dir = Directory.CreateTempSubdirectory("keshin-cli-").FullName;
        var input = Path.Combine(dir, "avatar.glb");
        File.WriteAllBytes(input, TestGltf.HumanoidAvatar().Build());
        var map = Path.Combine(dir, "humanoid.json");
        File.WriteAllText(map, TestGltf.HumanoidMapJson());
        var (code, _, error) = Run(input, "--humanoid", map, "--jpeg");
        Assert.True(code == 0, error);
        using var tar = new TarReader(new GZipStream(File.OpenRead(Path.Combine(dir, "avatar.keshin")), CompressionMode.Decompress));
        var names = new List<string>();
        for (var e = tar.GetNextEntry(); e != null; e = tar.GetNextEntry()) names.Add(e.Name);
        Assert.Equal(new[] { "manifest.json", "model.glb", "textures/0.jpg", "textures/0.alpha.png" }, names);
    }

    [Fact]
    public void ReportsMistakesInTheArguments()
    {
        Assert.Equal(2, Run().Code);
        Assert.Contains("入力のファイルがありません", Run().Error);
        Assert.Contains("知らない指定です: --jpg", Run("a.glb", "--jpg").Error);
        Assert.Contains("--height の値 -1 は正の実数", Run("a.glb", "--height", "-1").Error);
        Assert.Contains("入力は 1 つだけにします", Run("a.glb", "b.glb").Error);
        Assert.Equal(0, Run("--help").Code);
    }

    [Fact]
    public void ReportsFilesThatCannotBeConverted()
    {
        var dir = Directory.CreateTempSubdirectory("keshin-cli-").FullName;
        var missing = Run(Path.Combine(dir, "none.glb"));
        Assert.Equal(1, missing.Code);
        Assert.Contains("glTF として読めません", missing.Error);

        var input = Path.Combine(dir, "avatar.glb");
        File.WriteAllBytes(input, TestGltf.HumanoidAvatar().Build());
        var noMap = Run(input);
        Assert.Equal(1, noMap.Code);
        Assert.Contains("--humanoid で対応表", noMap.Error);

        var map = Path.Combine(dir, "humanoid.json");
        File.WriteAllText(map, "{\"hips\": \"Hips\"}");
        var partial = Run(input, "--humanoid", map);
        Assert.Equal(1, partial.Code);
        Assert.Contains("Humanoid の必須の骨 spine がありません", partial.Error);
    }
}
