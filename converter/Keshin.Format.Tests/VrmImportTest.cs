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
        // 影のテクスチャが基本のテクスチャと同じなら、影の側のテクスチャは要らない
        Assert.Equal(-1, k.ShadeImage);
        Assert.DoesNotContain(warnings, w => w.Contains("MToon"));
    }

    /// <summary>MToon の影のテクスチャが無ければ白なので、影の側は 1×1 の白い画像にする（基本のテクスチャの模様を影に出さない）</summary>
    [Fact]
    public void MToonWithoutAShadeTextureShadesWithWhite()
    {
        var mtoon = new JsonObject { ["specVersion"] = "1.0", ["shadeColorFactor"] = TestGltf.Numbers(0.9f, 0.9f, 0.9f), ["shadingShiftFactor"] = 0.5f };
        var (a, warnings) = Import(WithMToon1(mtoon, new[] { 0.6f, 0.6f, 0.6f, 1f }));
        // 影が基本の色より明るければ、基本の色と同じまで
        Close(Vector3.One, a.Materials[0].ShadeColor!.Value);
        Assert.Contains(warnings, w => w.Contains("MToon の影の色が基本の色より明るい"));
        Assert.DoesNotContain(warnings, w => w.Contains("影のテクスチャ"));
        var white = a.Images[a.Materials[0].ShadeImage];
        Assert.Equal((1, 1), (white.Width, white.Height));
        Assert.Equal(ImageFormat.Png, white.Format);
        // 既定の toony 0.9 と shift 0.5 で 0.2～0.3
        Close(0.25f, a.Materials[0].ShadeBorder);
        Close(0.1f, a.Materials[0].ShadeBlur);
    }

    /// <summary>MToon の影のテクスチャが基本のテクスチャと違えば、影の側のテクスチャとして、そのサンプラーと一緒に持たせる</summary>
    [Fact]
    public void MToonKeepsItsOwnShadeTexture()
    {
        var mtoon = new JsonObject
        {
            ["specVersion"] = "1.0",
            ["shadeColorFactor"] = TestGltf.Numbers(0.3f, 0.3f, 0.3f),
            ["shadeMultiplyTexture"] = new JsonObject { ["index"] = 1 },
        };
        var g = WithMToon1(mtoon, new[] { 0.6f, 0.6f, 0.6f, 1f });
        g.Json["samplers"] = new JsonArray(new JsonObject { ["magFilter"] = 9728, ["minFilter"] = 9728 });
        ((JsonArray)g.Json["textures"]!).Add(new JsonObject { ["source"] = g.Image(TestImages.Png(2, 2), "image/png"), ["sampler"] = 0 });
        var (a, warnings) = Import(g);
        var k = a.Materials[0];
        Assert.Equal(1, k.ShadeImage);
        Assert.Equal((2, 2), (a.Images[1].Width, a.Images[1].Height));
        Assert.Equal(new Sampler(9728, 9728, Sampler.Repeat, Sampler.Repeat), k.ShadeSampler);
        Close(new Vector3(0.5f, 0.5f, 0.5f), k.ShadeColor!.Value);
        Assert.DoesNotContain(warnings, w => w.Contains("影のテクスチャ"));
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

    /// <summary>
    /// HumanoidAvatar の Head（2 番。(0, 1, 0)）の下に髪の骨を足す: 16 Hair1（(0, 0.1, 0.05)）の下に 17 Hair2（(0, －0.1, 0)）→ 18 Hair3（(0, －0.1, 0)）、
    /// Hair1 の 2 番目の子に 19 HairB（(0.05, －0.1, 0)）
    /// </summary>
    private static void AddHair(TestGltf g)
    {
        var nodes = (JsonArray)g.Json["nodes"]!;
        nodes.Add(new JsonObject { ["name"] = "Hair1", ["translation"] = TestGltf.Numbers(0, 0.1f, 0.05f), ["children"] = TestGltf.Ints(17, 19) });
        nodes.Add(new JsonObject { ["name"] = "Hair2", ["translation"] = TestGltf.Numbers(0, -0.1f, 0), ["children"] = TestGltf.Ints(18) });
        nodes.Add(new JsonObject { ["name"] = "Hair3", ["translation"] = TestGltf.Numbers(0, -0.1f, 0) });
        nodes.Add(new JsonObject { ["name"] = "HairB", ["translation"] = TestGltf.Numbers(0.05f, -0.1f, 0) });
        ((JsonObject)nodes[2]!)["children"] = TestGltf.Ints(16);
    }

    /// <summary>髪の鎖 1 つ（Hair1〜Hair3。球とカプセルのコライダー）と、関節の順が逆で入れられない鎖 1 つを持つ VRM 1.0</summary>
    private static TestGltf Vrm1WithSprings()
    {
        var g = Vrm1();
        AddHair(g);
        ((JsonArray)g.Json["extensionsUsed"]!).Add("VRMC_springBone");
        ((JsonArray)g.Json["extensionsUsed"]!).Add("VRMC_springBone_extended_collider");
        ((JsonObject)g.Json["extensions"]!)["VRMC_springBone"] = new JsonObject
        {
            ["specVersion"] = "1.0",
            ["colliders"] = new JsonArray(
                new JsonObject { ["node"] = 2, ["shape"] = new JsonObject { ["sphere"] = new JsonObject { ["offset"] = TestGltf.Numbers(0, 0.1f, 0), ["radius"] = 0.08f } } },
                new JsonObject
                {
                    ["node"] = 1,
                    ["shape"] = new JsonObject { ["capsule"] = new JsonObject { ["offset"] = TestGltf.Numbers(0, 0, 0), ["tail"] = TestGltf.Numbers(0, 0.2f, 0), ["radius"] = 0.1f } },
                    ["extensions"] = new JsonObject { ["VRMC_springBone_extended_collider"] = new JsonObject() },
                }),
            ["colliderGroups"] = new JsonArray(new JsonObject { ["colliders"] = TestGltf.Ints(0) }, new JsonObject { ["colliders"] = TestGltf.Ints(1, 0) }),
            ["springs"] = new JsonArray(
                new JsonObject
                {
                    ["name"] = "Hair",
                    ["center"] = 0,
                    ["colliderGroups"] = TestGltf.Ints(0, 1),
                    ["joints"] = new JsonArray(
                        new JsonObject { ["node"] = 16, ["hitRadius"] = 0.02f, ["stiffness"] = 2f, ["gravityPower"] = 0.1f, ["gravityDir"] = TestGltf.Numbers(0, -1, 0), ["dragForce"] = 0.4f },
                        new JsonObject { ["node"] = 17 },
                        new JsonObject { ["node"] = 18 }),
                },
                new JsonObject { ["name"] = "Bad", ["joints"] = new JsonArray(new JsonObject { ["node"] = 19 }, new JsonObject { ["node"] = 18 }) }),
        };
        return g;
    }

    /// <summary>VRM 1.0 の揺れものは値をそのまま入れ、決まりに合わない鎖は入れない。内向きのコライダーの拡張は、もとの形のほうを使う</summary>
    [Fact]
    public void Vrm1SpringBonesAreReadAsTheyAre()
    {
        var (a, warnings) = Import(Vrm1WithSprings());
        var hair = Assert.Single(a.Springs.VrmSprings);
        Assert.Equal("Hair", hair.Name);
        Assert.Equal(0, hair.Center);
        Assert.Equal(new[] { 16, 17, 18 }, hair.Joints.Select(j => j.Node));
        var first = hair.Joints[0];
        Close(0.02f, first.HitRadius);
        Close(2f, first.Stiffness);
        Close(0.1f, first.GravityPower);
        Close(new Vector3(0, -1, 0), first.GravityDir);
        Close(0.4f, first.DragForce);
        // 省いた値は VRM の既定値
        Close(1f, hair.Joints[1].Stiffness);
        Close(0.5f, hair.Joints[1].DragForce);
        Assert.Null(hair.Joints[2].Tail);
        Assert.Equal(new[] { 0, 1 }, hair.Colliders);
        var sphere = a.Springs.VrmColliders[0];
        Assert.Equal(VrmColliderShape.Sphere, sphere.Shape);
        Close(new Vector3(0, 0.1f, 0), sphere.Offset);
        Close(0.08f, sphere.Radius);
        var capsule = a.Springs.VrmColliders[1];
        Assert.Equal(VrmColliderShape.Capsule, capsule.Shape);
        Close(new Vector3(0, 0.2f, 0), capsule.Tail);
        Assert.Contains(warnings, w => w.Contains("VRM の揺れもの「Bad」は、関節が親から子の順に並んでいないので入れません"));
        Assert.Contains(warnings, w => w.Contains("内向きのコライダーと平面"));
    }

    /// <summary>変換の結果に、VRM の揺れものの数を出す（PhysBone の揺れものが無ければ、その行は出さない）</summary>
    [Fact]
    public void SummaryCountsVrmSpringBones()
    {
        var dir = Directory.CreateTempSubdirectory("keshin-cli-").FullName;
        var input = Path.Combine(dir, "avatar.vrm");
        File.WriteAllBytes(input, Vrm1WithSprings().Build());
        var output = new StringWriter();
        var error = new StringWriter();
        Assert.True(Program.Run(new[] { input }, output, error) == 0, error.ToString());
        Assert.Contains("VRM の揺れもの 1（関節 3）、コライダー 2", output.ToString());
        Assert.DoesNotContain("手と指のコライダー", output.ToString());
    }

    /// <summary>HumanoidAvatar の体（15 番のノード、メッシュ 0 番）に、シェイプキー Smile・Blink・Mouth を足す</summary>
    private static void AddMorphs(TestGltf g)
    {
        var mesh = (JsonObject)((JsonArray)g.Json["meshes"]!)[0]!;
        mesh["primitives"]![0]!["targets"] = new JsonArray(
            new JsonObject { ["POSITION"] = g.Floats("VEC3", 0, 0.01f, 0, 0, 0, 0, 0, 0, 0) },
            new JsonObject { ["POSITION"] = g.Floats("VEC3", 0, 0, 0, 0, 0.01f, 0, 0, 0, 0) },
            new JsonObject { ["POSITION"] = g.Floats("VEC3", 0, 0, 0, 0, 0, 0, 0, 0.01f, 0) });
        mesh["extras"] = new JsonObject { ["targetNames"] = new JsonArray("Smile", "Blink", "Mouth") };
    }

    private static JsonObject Bind1(int node, int index, float weight) => new JsonObject { ["node"] = node, ["index"] = index, ["weight"] = weight };

    private static TestGltf Vrm1WithExpressions()
    {
        var g = Vrm1();
        AddMorphs(g);
        ((JsonObject)((JsonObject)g.Json["extensions"]!)["VRMC_vrm"]!)["expressions"] = new JsonObject
        {
            ["preset"] = new JsonObject
            {
                ["blink"] = new JsonObject { ["morphTargetBinds"] = new JsonArray(Bind1(15, 1, 1f)) },
                ["aa"] = new JsonObject { ["morphTargetBinds"] = new JsonArray(Bind1(15, 2, 1f)) },
                ["happy"] = new JsonObject
                {
                    ["morphTargetBinds"] = new JsonArray(Bind1(15, 0, 1f)),
                    ["materialColorBinds"] = new JsonArray(new JsonObject { ["material"] = 0, ["type"] = "color", ["targetValue"] = TestGltf.Numbers(1, 0, 0, 1) }),
                    ["overrideBlink"] = "block",
                },
            },
            ["custom"] = new JsonObject
            {
                ["Wink"] = new JsonObject { ["morphTargetBinds"] = new JsonArray(Bind1(15, 1, 0.5f), Bind1(15, 1, 0.7f)) },
                ["Ghost"] = new JsonObject { ["morphTargetBinds"] = new JsonArray(Bind1(3, 0, 1f)) },
            },
        };
        return g;
    }

    /// <summary>
    /// VRM 1.0 の表情は、喜び・怒り・悲しみ・安らぎ・驚き、カスタム、まばたきの順に ActionMenu の表情になる。口の形は出さない。
    /// まばたきがあれば 4 秒ごとにまばたきするレイヤーを足し、overrideBlink が block の表情はまばたきのシェイプキーを 0 にする
    /// </summary>
    [Fact]
    public void Vrm1ExpressionsBecomeMenuExpressionsWithAutoBlink()
    {
        var (a, warnings) = Import(Vrm1WithExpressions());
        var g = a.Gimmick;
        Assert.Equal(new[] { "Happy", "Wink", "Blink" }, g.Expressions.Select(e => e.Name));
        (int Node, int Morph, float Value)[] Morphs(Expression e) =>
            g.Clips[e.Clip].Tracks.Select(t => (t.Node, t.Morph, t.Keys[1])).OrderBy(t => t.Morph).ToArray();
        // 喜びはまばたきを止める
        Assert.Equal(new[] { (15, 0, 1f), (15, 1, 0f) }, Morphs(g.Expressions[0]));
        // 同じシェイプキーを 2 回指せば足して 1 まで
        Assert.Equal(new[] { (15, 1, 1f) }, Morphs(g.Expressions[1]));
        Assert.Equal(new[] { (15, 1, 1f) }, Morphs(g.Expressions[2]));
        Assert.All(g.Expressions, e => Assert.Equal(0f, g.Clips[e.Clip].Length));

        var layer = Assert.Single(g.Layers);
        Assert.Equal("VRM blink", layer.Name);
        var state = Assert.Single(layer.States);
        var auto = g.Clips[((ClipMotion)state.Motion!).Clip];
        Assert.True(auto.Loop);
        Assert.Equal(4f, auto.Length);
        var track = Assert.Single(auto.Tracks);
        Assert.Equal((TrackKind.Morph, 15, 1), (track.Kind, track.Node, track.Morph));
        Assert.Equal(new[] { 0f, 3.82f, 3.9f, 3.98f, 4f }, Enumerable.Range(0, track.Keys.Length / 4).Select(k => track.Keys[k * 4]));
        Assert.Equal(new[] { 0f, 0f, 1f, 0f, 0f }, Enumerable.Range(0, track.Keys.Length / 4).Select(k => track.Keys[k * 4 + 1]));

        Assert.Contains(warnings, w => w.Contains("VRM の表情（Ghost）に、無いノードかシェイプキーを指す指定がある"));
        Assert.Contains(warnings, w => w.Contains("VRM の表情（Ghost）は、シェイプキーを動かさないので入れません"));
        Assert.Contains(warnings, w => w.Contains("VRM の表情（Happy）の色とテクスチャの変化は入れません"));
        Assert.DoesNotContain(warnings, w => w.Contains("VRM の表情は入れません") || w.Contains("VRM の表情・"));
    }

    /// <summary>VRM 0.x の表情は、プリセットの名前を 1.0 の名前に直し、メッシュの番号で指したシェイプキーをそのメッシュのノードに当てる。重みは 0～100</summary>
    [Fact]
    public void Vrm0ExpressionsAreReadFromBlendShapeGroups()
    {
        var g = TestGltf.HumanoidAvatar();
        AddMorphs(g);
        JsonObject Group(string name, string preset, int index, float weight) => new JsonObject
        {
            ["name"] = name,
            ["presetName"] = preset,
            ["binds"] = new JsonArray(new JsonObject { ["mesh"] = 0, ["index"] = index, ["weight"] = weight }),
        };
        g.Json["extensionsUsed"] = new JsonArray("VRM");
        g.Json["extensions"] = new JsonObject
        {
            ["VRM"] = new JsonObject
            {
                ["humanoid"] = new JsonObject
                {
                    ["humanBones"] = new JsonArray(TestGltf.HumanoidNames.Select((n, i) => (JsonNode?)new JsonObject { ["bone"] = char.ToLowerInvariant(n[0]) + n.Substring(1), ["node"] = i }).ToArray()),
                },
                ["blendShapeMaster"] = new JsonObject
                {
                    ["blendShapeGroups"] = new JsonArray(Group("Blink", "Blink", 1, 50f), Group("Smirk", "unknown", 2, 100f), Group("Joy", "Joy", 0, 100f), Group("A", "A", 2, 100f)),
                },
            },
        };
        var (a, _) = Import(g);
        var e = a.Gimmick.Expressions;
        Assert.Equal(new[] { "Happy", "Smirk", "Blink" }, e.Select(x => x.Name));
        var happy = Assert.Single(a.Gimmick.Clips[e[0].Clip].Tracks);
        Assert.Equal((15, 0, 1f), (happy.Node, happy.Morph, happy.Keys[1]));
        var blink = Assert.Single(a.Gimmick.Clips[e[2].Clip].Tracks);
        Assert.Equal((15, 1, 0.5f), (blink.Node, blink.Morph, blink.Keys[1]));
        Assert.Equal("VRM blink", Assert.Single(a.Gimmick.Layers).Name);
    }

    /// <summary>表情を入れた VRM を書き出せて（検査を通り）、変換の結果に表情の数を出す</summary>
    [Fact]
    public void TheCommandWritesVrmExpressions()
    {
        var dir = Directory.CreateTempSubdirectory("keshin-cli-").FullName;
        var input = Path.Combine(dir, "avatar.vrm");
        File.WriteAllBytes(input, Vrm1WithExpressions().Build());
        var output = new StringWriter();
        var error = new StringWriter();
        Assert.True(Program.Run(new[] { input }, output, error) == 0, error.ToString());
        Assert.Contains("表情 3、自動のまばたき", output.ToString());
        Assert.True(File.Exists(Path.Combine(dir, "avatar.keshin")));
    }

    /// <summary>
    /// VRM 1.0 の VRMC_node_constraint（LeftHand を LeftLowerArm の X のねじれで回す roll、RightHand の −Y を RightLowerArm へ向ける aim、
    /// Head が Spine の回転を写す rotation、読めない roll）を、VRM の計算で解くコンストレイントにする
    /// </summary>
    private static TestGltf Vrm1WithConstraints()
    {
        var g = Vrm1();
        ((JsonArray)g.Json["extensionsUsed"]!).Add("VRMC_node_constraint");
        var nodes = (JsonArray)g.Json["nodes"]!;
        void Put(int node, JsonObject constraint) =>
            ((JsonObject)nodes[node]!)["extensions"] = new JsonObject { ["VRMC_node_constraint"] = new JsonObject { ["specVersion"] = "1.0", ["constraint"] = constraint } };
        Put(5, new JsonObject { ["roll"] = new JsonObject { ["source"] = 4, ["rollAxis"] = "X", ["weight"] = 0.5f } });
        Put(8, new JsonObject { ["aim"] = new JsonObject { ["source"] = 7, ["aimAxis"] = "NegativeY" } });
        Put(2, new JsonObject { ["rotation"] = new JsonObject { ["source"] = 1 } });
        Put(3, new JsonObject { ["roll"] = new JsonObject { ["source"] = 1 } });
        return g;
    }

    [Fact]
    public void Vrm1NodeConstraintsAreSolvedTheVrmWay()
    {
        var (a, warnings) = Import(Vrm1WithConstraints());
        var list = a.Constraints.Constraints;
        Assert.Equal(3, list.Count);
        var (roll, aim, copy) = (list.Single(c => c.Node == 5), list.Single(c => c.Node == 8), list.Single(c => c.Node == 2));
        Assert.Equal(ConstraintType.VrmRoll, roll.Type);
        Assert.Equal(Vector3.UnitX, roll.VrmAxis);
        Close(0.5f, roll.Weight);
        Assert.Equal(4, Assert.Single(roll.Sources).Node);
        Assert.Equal(ConstraintType.VrmAim, aim.Type);
        Assert.Equal(-Vector3.UnitY, aim.VrmAxis);
        Close(1f, aim.Weight);
        Assert.Equal(ConstraintType.VrmRotation, copy.Type);
        Assert.Equal(1, Assert.Single(copy.Sources).Node);
        Assert.Contains(warnings, w => w.Contains("ノード 3 番の VRM のコンストレイントが読めないので使いません"));
        Assert.DoesNotContain(warnings, w => w.Contains("コンストレイントは入れません"));

        // 書き出せる（検査を通る）
        var dir = Directory.CreateTempSubdirectory("keshin-cli-").FullName;
        var input = Path.Combine(dir, "avatar.vrm");
        File.WriteAllBytes(input, Vrm1WithConstraints().Build());
        var output = new StringWriter();
        var error = new StringWriter();
        Assert.True(Program.Run(new[] { input }, output, error) == 0, error.ToString());
        Assert.Contains("コンストレイント 3", output.ToString());
    }

    /// <summary>
    /// VRM 0.x の揺れものは、UniVRM 0.x と同じく根元から下のすべての骨を関節にする。最初の子をたどった鎖と、2 番目からの子の鎖に分け、末端には親からの向きに 7 cm の仮の先を付ける。
    /// 値はすべての関節に boneGroup のものを入れ、向きを回したのでコライダーの位置と重力の向きの X・Z の符号も変える
    /// </summary>
    [Fact]
    public void Vrm0SpringBonesAreSplitLikeUniVrm()
    {
        var g = TestGltf.HumanoidAvatar();
        AddHair(g);
        g.Json["extensionsUsed"] = new JsonArray("VRM");
        g.Json["extensions"] = new JsonObject
        {
            ["VRM"] = new JsonObject
            {
                ["meta"] = new JsonObject { ["title"] = "Old" },
                ["humanoid"] = new JsonObject
                {
                    ["humanBones"] = new JsonArray(TestGltf.HumanoidNames.Select((n, i) => (JsonNode?)new JsonObject { ["bone"] = char.ToLowerInvariant(n[0]) + n.Substring(1), ["node"] = i }).ToArray()),
                },
                ["secondaryAnimation"] = new JsonObject
                {
                    ["colliderGroups"] = new JsonArray(new JsonObject
                    {
                        ["node"] = 2,
                        ["colliders"] = new JsonArray(new JsonObject { ["offset"] = new JsonObject { ["x"] = 0.01f, ["y"] = 0.1f, ["z"] = 0.02f }, ["radius"] = 0.08f }),
                    }),
                    ["boneGroups"] = new JsonArray(new JsonObject
                    {
                        ["comment"] = "Hair",
                        ["stiffiness"] = 1.5f,
                        ["gravityPower"] = 0.2f,
                        ["gravityDir"] = new JsonObject { ["x"] = 0.6f, ["y"] = -0.8f, ["z"] = 0f },
                        ["dragForce"] = 0.4f,
                        ["center"] = -1,
                        ["hitRadius"] = 0.02f,
                        ["bones"] = TestGltf.Ints(16),
                        ["colliderGroups"] = TestGltf.Ints(0),
                    }),
                },
            },
        };
        var (a, _) = Import(g);
        Assert.Equal(2, a.Springs.VrmSprings.Count);
        var (main, branch) = (a.Springs.VrmSprings[0], a.Springs.VrmSprings[1]);
        Assert.Equal("Hair/Hair1", main.Name);
        Assert.Equal(new[] { 16, 17, 18 }, main.Joints.Select(j => j.Node));
        Assert.Equal("Hair/HairB", branch.Name);
        Assert.Equal(new[] { 19 }, branch.Joints.Select(j => j.Node));
        Assert.Equal(-1, main.Center);
        foreach (var j in main.Joints.Concat(branch.Joints))
        {
            Close(0.02f, j.HitRadius);
            Close(1.5f, j.Stiffness);
            Close(0.2f, j.GravityPower);
            Close(new Vector3(-0.6f, -0.8f, 0), j.GravityDir);
            Close(0.4f, j.DragForce);
        }
        Assert.Null(main.Joints[0].Tail);
        // Hair3 は Hair2 から真下にあるので、仮の先も真下へ 7 cm。HairB は Hair1 から (－0.05, －0.1, 0)（向きを回したもの）の向きへ 7 cm
        Close(new Vector3(0, -0.07f, 0), main.Joints[2].Tail!.Value);
        Close(Vector3.Normalize(new Vector3(-0.05f, -0.1f, 0)) * 0.07f, branch.Joints[0].Tail!.Value);
        Assert.Equal(new[] { 0 }, main.Colliders);
        Assert.Equal(new[] { 0 }, branch.Colliders);
        var sphere = Assert.Single(a.Springs.VrmColliders);
        Assert.Equal(2, sphere.Node);
        Close(new Vector3(-0.01f, 0.1f, -0.02f), sphere.Offset);
        Close(0.08f, sphere.Radius);
    }
}
