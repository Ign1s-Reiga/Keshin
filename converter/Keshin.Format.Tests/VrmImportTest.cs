using System.Numerics;
using System.Text.Json.Nodes;
using Keshin.Cli;
using Keshin.Format.Model;

namespace Keshin.Format.Tests;

public class VrmImportTest
{
    private static (Avatar Avatar, List<string> Warnings) Import(TestGltf g, ImportOptions? options = null)
    {
        var bytes = g.Build();
        var warnings = new List<string>();
        var model = GltfImporter.ParseGlb(bytes, warnings);
        using var json = GltfJson.Parse(bytes, "glb");
        var importer = new GltfImporter(model, options ?? new ImportOptions { Height = 1f }, Vrm.Read(json.RootElement));
        importer.Warnings.AddRange(warnings);
        return (importer.Run(), importer.Warnings);
    }

    private static void Close(Vector3 expected, Vector3 actual) =>
        Assert.True(Vector3.Distance(expected, actual) < 1e-5f, $"{expected} != {actual}");

    private static void Close(float expected, float? actual) =>
        Assert.True(actual != null && MathF.Abs(expected - actual.Value) < 1e-5f, $"{expected} != {actual}");

    /// <summary>HumanoidAvatar の骨の、VRM 1.0 の humanBones（名前 → {node}）</summary>
    private static JsonObject Bones1() =>
        new JsonObject(TestGltf.HumanoidNames.Select((n, i) => new KeyValuePair<string, JsonNode?>(char.ToLowerInvariant(n[0]) + n.Substring(1), new JsonObject { ["node"] = i })));

    private static TestGltf Vrm1(JsonObject? meta = null)
    {
        var g = TestGltf.HumanoidAvatar();
        g.Json["extensionsUsed"] = new JsonArray("VRMC_vrm");
        g.Json["extensions"] = new JsonObject
        {
            ["VRMC_vrm"] = new JsonObject
            {
                ["specVersion"] = "1.0",
                ["meta"] = meta ?? new JsonObject { ["name"] = "Test", ["authors"] = new JsonArray("A", "B"), ["licenseUrl"] = "https://example.com/license" },
                ["humanoid"] = new JsonObject { ["humanBones"] = Bones1() },
            },
        };
        return g;
    }

    [Fact]
    public void Vrm1GivesTheBonesNameAndAuthor()
    {
        var meta = new JsonObject
        {
            ["name"] = "Test",
            ["authors"] = new JsonArray("A", "B"),
            ["licenseUrl"] = "https://example.com/license",
            ["avatarPermission"] = "everyone",
            ["commercialUsage"] = "personalNonProfit",
            ["allowRedistribution"] = false,
            ["modification"] = "prohibited",
            ["creditNotation"] = "required",
        };
        var (a, warnings) = Import(Vrm1(meta), new ImportOptions { Height = 1f, FallbackName = "file" });
        for (var i = 0; i < TestGltf.HumanoidNames.Length; i++)
        {
            Assert.True(HumanBones.TryParse(char.ToLowerInvariant(TestGltf.HumanoidNames[i][0]) + TestGltf.HumanoidNames[i].Substring(1), out var bone));
            Assert.Equal(i, a.Humanoid[bone]);
        }
        Assert.Equal("Test", a.Meta.Name);
        Assert.Equal("A、B", a.Meta.Author);
        Assert.Equal("vrm", a.Meta.Source);
        Assert.False(a.Meta.LicenseConfirmed);
        // 1.0 は +Z 向きなので回さない
        Close(new Vector3(0, 1, 0), a.Nodes[0].Translation);
        var license = Assert.Single(warnings, w => w.StartsWith("VRM 1.0 の利用条件", StringComparison.Ordinal));
        Assert.Contains("ライセンス https://example.com/license、アバターとして使える人 だれでも、商用 個人の非営利だけ、再配布 不可、改変 禁止、クレジット表記 必要", license);
        Assert.Contains("--license-confirmed", license);
    }

    [Fact]
    public void GivenOptionsWinOverTheVrm()
    {
        var map = TestGltf.HumanoidNames.Select((n, i) => new KeyValuePair<string, string>(char.ToLowerInvariant(n[0]) + n.Substring(1), TestGltf.HumanoidNames[i])).ToList();
        // 対応表では左右の手を入れ替える
        map[5] = new KeyValuePair<string, string>("leftHand", "RightHand");
        var (a, _) = Import(Vrm1(), new ImportOptions { Height = 1f, Name = "Given", Author = "Me", Humanoid = map });
        Assert.Equal("Given", a.Meta.Name);
        Assert.Equal("Me", a.Meta.Author);
        Assert.Equal(8, a.Humanoid[HumanBone.LeftHand]);
    }

    [Fact]
    public void WithoutVrmNamesTheFallbackIsUsed()
    {
        var (a, _) = Import(Vrm1(new JsonObject { ["licenseUrl"] = "u" }), new ImportOptions { Height = 1f, FallbackName = "file" });
        Assert.Equal("file", a.Meta.Name);
        Assert.Equal("", a.Meta.Author);
    }

    /// <summary>
    /// 0.x は Y 軸まわりに 180° 回す。ノードの位置と回転、頂点、逆バインド行列がそろって回り、親指の名前は 1.0 の名前に直る
    /// </summary>
    [Fact]
    public void Vrm0IsTurnedAroundAndItsThumbsRenamed()
    {
        var g = new TestGltf();
        var half = MathF.Sin(MathF.PI / 12);
        g.Json["nodes"] = new JsonArray(
            new JsonObject { ["name"] = "Root", ["translation"] = TestGltf.Numbers(1, 2, 3), ["rotation"] = TestGltf.Numbers(half, 0, 0, MathF.Cos(MathF.PI / 12)), ["children"] = TestGltf.Ints(1) },
            new JsonObject { ["name"] = "Thumb", ["translation"] = TestGltf.Numbers(0.1f, 0, 0.05f) },
            new JsonObject { ["name"] = "Body", ["mesh"] = 0, ["skin"] = 0 });
        g.Scene(0, 2);
        var ibm = new float[16];
        ibm[0] = ibm[5] = ibm[10] = ibm[15] = 1f;
        ibm[12] = -1f;
        ibm[13] = -2f;
        ibm[14] = -3f;
        g.Json["skins"] = new JsonArray(new JsonObject { ["joints"] = TestGltf.Ints(0), ["inverseBindMatrices"] = g.Floats("MAT4", ibm) });
        var attributes = new JsonObject
        {
            ["POSITION"] = g.Floats("VEC3", 1, 2, 4, 2, 2, 3, 1, 3, 3),
            ["NORMAL"] = g.Floats("VEC3", 0, 0, 1, 0, 0, 1, 0, 0, 1),
            ["JOINTS_0"] = g.UShorts("VEC4", 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
            ["WEIGHTS_0"] = g.Floats("VEC4", 1, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0),
        };
        g.Json["meshes"] = new JsonArray(new JsonObject { ["primitives"] = new JsonArray(new JsonObject { ["attributes"] = attributes, ["indices"] = g.Indices(0, 1, 2) }) });
        g.Json["extensionsUsed"] = new JsonArray("VRM");
        g.Json["extensions"] = new JsonObject
        {
            ["VRM"] = new JsonObject
            {
                ["meta"] = new JsonObject { ["title"] = "Old", ["author"] = "C", ["licenseName"] = "Redistribution_Prohibited", ["allowedUserName"] = "OnlyAuthor" },
                ["humanoid"] = new JsonObject
                {
                    ["humanBones"] = new JsonArray(
                        new JsonObject { ["bone"] = "hips", ["node"] = 0 },
                        new JsonObject { ["bone"] = "leftThumbIntermediate", ["node"] = 1 },
                        new JsonObject { ["bone"] = "tail", ["node"] = 1 }),
                },
            },
        };
        var (a, warnings) = Import(g);
        Assert.Equal(0, a.Humanoid[HumanBone.Hips]);
        Assert.Equal(1, a.Humanoid[HumanBone.LeftThumbProximal]);
        Assert.False(a.Humanoid.ContainsKey(HumanBone.LeftThumbMetacarpal));
        Assert.Contains(warnings, w => w.Contains("Keshin で使わない 1 個は使いません（tail）"));
        Assert.Equal("Old", a.Meta.Name);
        Assert.Equal("C", a.Meta.Author);
        Assert.Contains(warnings, w => w.StartsWith("VRM 0.x の利用条件: ライセンス 再配布禁止、アバターとして使える人 作者だけ", StringComparison.Ordinal));

        Close(new Vector3(-1, 2, -3), a.Nodes[0].Translation);
        var r = a.Nodes[0].Rotation;
        Assert.True(MathF.Abs(r.X + half) < 1e-6f && r.Y == 0f && r.Z == 0f, r.ToString());
        Close(new Vector3(-0.1f, 0, -0.05f), a.Nodes[1].Translation);
        var p = a.Meshes[0].Primitives[0];
        Close(new Vector3(-1, 2, -4), p.Positions[0]);
        Close(new Vector3(-2, 2, -3), p.Positions[1]);
        Close(new Vector3(0, 0, -1), p.Normals[0]);
        // 逆バインド行列も同じく回る（根の位置 (1, 2, 3) を打ち消していたものが、(−1, 2, −3) を打ち消す）
        var m = a.Skins[0].InverseBindMatrices[0];
        Close(new Vector3(1, -2, 3), m.Translation);
    }

    private static TestGltf WithMToon1(JsonObject mtoon, float[] baseColor)
    {
        var g = Vrm1();
        var material = (JsonObject)((JsonArray)g.Json["materials"]!)[0]!;
        ((JsonObject)material["pbrMetallicRoughness"]!)["baseColorFactor"] = TestGltf.Numbers(baseColor);
        material["extensions"] = new JsonObject { ["KHR_materials_unlit"] = new JsonObject(), ["VRMC_materials_mtoon"] = mtoon };
        g.Json["extensionsUsed"] = new JsonArray("VRMC_vrm", "KHR_materials_unlit", "VRMC_materials_mtoon");
        return g;
    }

    /// <summary>
    /// MToon 1.0 の shading = linearstep(−1 + toony, 1 − toony, dot(N, L) + shift) は、v = dot(N, L) × 0.5 + 0.5 の上では (toony − shift)/2 ～ 1 − (toony + shift)/2。
    /// shift −0.1・toony 0.9 なら 0.5～0.6 なので、境目 0.55・ぼかし 0.1。影の色は基本の色に対する比
    /// </summary>
    [Fact]
    public void MToon1BecomesTheKeshinShade()
    {
        var mtoon = new JsonObject
        {
            ["specVersion"] = "1.0",
            ["shadeColorFactor"] = TestGltf.Numbers(0.3f, 0.3f, 0.2f),
            ["shadingShiftFactor"] = -0.1f,
            ["shadingToonyFactor"] = 0.9f,
            ["shadeMultiplyTexture"] = new JsonObject { ["index"] = 0 },
        };
        var (a, warnings) = Import(WithMToon1(mtoon, new[] { 0.6f, 0.6f, 0.8f, 1f }));
        var k = a.Materials[0];
        Assert.Equal(Shading.Toon, k.Shading);
        Close(new Vector3(0.5f, 0.5f, 0.25f), k.ShadeColor!.Value);
        Close(0.55f, k.ShadeBorder);
        Close(0.1f, k.ShadeBlur);
        Close(1f, k.ShadeStrength);
        Assert.DoesNotContain(warnings, w => w.Contains("MToon"));
    }

    [Fact]
    public void MToonWithoutTheBaseTextureAsItsShadeTextureIsWarned()
    {
        var mtoon = new JsonObject { ["specVersion"] = "1.0", ["shadeColorFactor"] = TestGltf.Numbers(0.9f, 0.9f, 0.9f), ["shadingShiftFactor"] = 0.5f };
        var (a, warnings) = Import(WithMToon1(mtoon, new[] { 0.6f, 0.6f, 0.6f, 1f }));
        // 影が基本の色より明るければ、基本の色と同じまで
        Close(Vector3.One, a.Materials[0].ShadeColor!.Value);
        Assert.Contains(warnings, w => w.Contains("MToon の影の色が基本の色より明るい"));
        Assert.Contains(warnings, w => w.Contains("MToon の影のテクスチャは使いません"));
        // 既定の toony 0.9 と shift 0.5 で 0.2～0.3
        Close(0.25f, a.Materials[0].ShadeBorder);
        Close(0.1f, a.Materials[0].ShadeBlur);
    }

    /// <summary>
    /// MToon 0.x は saturate((dot(N, L) − shift) / (lerp(1, shift, toony) − shift)) なので、shift 0・toony 0.9 なら dot(N, L) で 0～0.1、
    /// v では 0.5～0.55（境目 0.525・ぼかし 0.05）。影の色は sRGB で入っているので線形に直す
    /// </summary>
    [Fact]
    public void MToon0BecomesTheKeshinShade()
    {
        var g = Vrm1();
        g.Json["extensionsUsed"] = new JsonArray("VRM", "KHR_materials_unlit");
        ((JsonObject)((JsonArray)g.Json["materials"]!)[0]!)["extensions"] = new JsonObject { ["KHR_materials_unlit"] = new JsonObject() };
        var bones = TestGltf.HumanoidNames.Select((n, i) => (JsonNode?)new JsonObject { ["bone"] = char.ToLowerInvariant(n[0]) + n.Substring(1), ["node"] = i }).ToArray();
        g.Json["extensions"] = new JsonObject
        {
            ["VRM"] = new JsonObject
            {
                ["humanoid"] = new JsonObject { ["humanBones"] = new JsonArray(bones) },
                ["materialProperties"] = new JsonArray(new JsonObject
                {
                    ["name"] = "Skin",
                    ["shader"] = "VRM/MToon",
                    ["floatProperties"] = new JsonObject { ["_ShadeShift"] = 0f, ["_ShadeToony"] = 0.9f },
                    ["vectorProperties"] = new JsonObject { ["_ShadeColor"] = TestGltf.Numbers(1f, 0.5f, 0f, 1f) },
                    ["textureProperties"] = new JsonObject { ["_MainTex"] = 0, ["_ShadeTexture"] = 0 },
                }),
            },
        };
        var (a, warnings) = Import(g);
        var k = a.Materials[0];
        Assert.Equal(Shading.Toon, k.Shading);
        Close(new Vector3(1f, 0.21404114f, 0f), k.ShadeColor!.Value);
        Close(0.525f, k.ShadeBorder);
        Close(0.05f, k.ShadeBlur);
        Assert.DoesNotContain(warnings, w => w.Contains("MToon"));
    }

    [Fact]
    public void TheCommandReadsVrmWithoutAHumanoidMap()
    {
        var dir = Directory.CreateTempSubdirectory("keshin-cli-").FullName;
        var input = Path.Combine(dir, "avatar.vrm");
        File.WriteAllBytes(input, Vrm1().Build());
        var output = new StringWriter();
        var error = new StringWriter();
        var code = Program.Run(new[] { input }, output, error);
        Assert.True(code == 0, error.ToString());
        Assert.True(File.Exists(Path.Combine(dir, "avatar.keshin")));
        Assert.Contains("VRM 1.0 の利用条件", output.ToString());
    }
}
