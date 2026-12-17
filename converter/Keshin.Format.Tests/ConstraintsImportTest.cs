using System.Formats.Tar;
using System.IO.Compression;
using System.Numerics;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;
using Keshin.Cli;
using Keshin.Format.Import;
using Keshin.Format.Model;

namespace Keshin.Format.Tests;

public class ConstraintsImportTest
{
    /// <summary>Unity の書き出しスクリプトが書く形のコンストレイント。種類ごとの欄は呼ぶ側で足す</summary>
    private static JsonObject Constraint(string type, string name, string node, params string?[] sources)
    {
        var list = new JsonArray();
        foreach (var s in sources)
        {
            var o = new JsonObject { ["weight"] = 1f };
            if (s != null) o["node"] = s;
            list.Add(o);
        }
        return new JsonObject
        {
            ["type"] = type,
            ["name"] = name,
            ["enabled"] = true,
            ["active"] = true,
            ["isActive"] = true,
            ["locked"] = false,
            ["node"] = node,
            ["weight"] = 1f,
            ["sources"] = list,
        };
    }

    private static JsonObject Rotation(string name, string node, params string?[] sources)
    {
        var o = Constraint("rotation", name, node, sources);
        o["rotationAtRest"] = TestGltf.Numbers(0, 0, 0);
        o["rotationOffset"] = TestGltf.Numbers(0, 0, 0);
        o["rotationAxis"] = new JsonArray(true, true, true);
        return o;
    }

    private static UnityConstraints.Source Parse(params JsonObject[] constraints) =>
        UnityJson.ParseConstraints(Encoding.UTF8.GetBytes(new JsonObject
        {
            ["format"] = "keshin-constraints-unity",
            ["version"] = 1,
            ["constraints"] = new JsonArray(constraints.Select(c => (JsonNode)c).ToArray()),
        }.ToJsonString()), "test");

    private static void Close(Vector3 expected, Vector3 actual) =>
        Assert.True(Vector3.Distance(expected, actual) < 1e-5f, $"{expected} != {actual}");

    private static void Close(Quaternion expected, Quaternion actual) =>
        Assert.True(MathF.Abs(Quaternion.Dot(expected, actual)) > 1 - 1e-6f, $"{expected} != {actual}");

    /// <summary>Unity のオイラー角（Z→X→Y）のクォータニオンを、右手系の規則 (x, -y, -z, w) で直したもの</summary>
    private static Quaternion Mirrored(float x, float y, float z)
    {
        var q = Quaternion.CreateFromYawPitchRoll(y * MathF.PI / 180f, x * MathF.PI / 180f, z * MathF.PI / 180f);
        return new Quaternion(q.X, -q.Y, -q.Z, q.W);
    }

    [Fact]
    public void TurnsUnityValuesIntoKeshinOnes()
    {
        var position = Constraint("position", "Move", "Hat", "Head");
        position["translationAtRest"] = TestGltf.Numbers(1, 2, 3);
        position["translationOffset"] = TestGltf.Numbers(4, 5, 6);
        position["translationAxis"] = new JsonArray(false, false, true);
        var rotation = Rotation("Turn", "Hat", "Head");
        rotation["rotationOffset"] = TestGltf.Numbers(10, 20, 30);
        var parent = Constraint("parent", "Follow", "Hat", "Head", "Spine");
        parent["translationAtRest"] = TestGltf.Numbers(1, 0, 0);
        parent["rotationAtRest"] = TestGltf.Numbers(0, 90, 0);
        parent["translationOffsets"] = new JsonArray(TestGltf.Numbers(1, 2, 3), TestGltf.Numbers(0, 0, 0));
        parent["rotationOffsets"] = new JsonArray(TestGltf.Numbers(0, 0, 45), TestGltf.Numbers(0, 0, 0));
        parent["translationAxis"] = new JsonArray(true, true, true);
        parent["rotationAxis"] = new JsonArray(true, false, true);
        var aim = Constraint("aim", "Aim", "Hat", "Head");
        aim["rotationAtRest"] = TestGltf.Numbers(0, 0, 0);
        aim["rotationOffset"] = TestGltf.Numbers(0, 0, 0);
        aim["rotationAxis"] = new JsonArray(true, true, true);
        aim["aimVector"] = TestGltf.Numbers(1, 0, 0);
        aim["upVector"] = TestGltf.Numbers(0, 1, 0);
        aim["worldUpType"] = "ObjectRotationUp";
        aim["worldUpVector"] = TestGltf.Numbers(1, 1, 0);
        aim["worldUpObject"] = "Spine";
        var look = Constraint("lookAt", "Look", "Hat", "Head");
        look["rotationAtRest"] = TestGltf.Numbers(0, 0, 0);
        look["rotationOffset"] = TestGltf.Numbers(90, 0, 0);
        look["roll"] = 15f;
        look["useUpObject"] = false;
        var source = Parse(position, rotation, parent, aim, look);
        var c = source.Constraints.Select(e => e.Constraint).ToList();

        Assert.Equal(ConstraintType.Position, c[0].Type);
        Close(new Vector3(-1, 2, 3), c[0].RestPosition);
        Close(new Vector3(-4, 5, 6), c[0].PositionOffset);
        Assert.Equal(new[] { false, false, true }, c[0].PositionAxes);
        Close(Mirrored(10, 20, 30), c[1].RotationOffset);
        Close(Mirrored(0, 90, 0), c[2].RestRotation);
        Close(new Vector3(-1, 2, 3), source.Constraints[2].Sources[0].Source.Position);
        Close(Mirrored(0, 0, 45), source.Constraints[2].Sources[0].Source.Rotation);
        Assert.Equal(new[] { true, false, true }, c[2].RotationAxes);
        Close(new Vector3(-1, 0, 0), c[3].AimAxis);
        Assert.Equal(WorldUp.NodeRotation, c[3].WorldUp);
        Close(new Vector3(-1, 1, 0), c[3].WorldUpVector);
        Assert.Equal("Spine", source.Constraints[3].UpNode);
        // Unity は LookRotation × AngleAxis(−roll, 前) で回す（Unity と VRChat で測った）。右手系では前の軸の周りに +roll
        Assert.Equal(15f, c[4].Roll);
        Close(Mirrored(0, 0, -15), Quaternion.CreateFromAxisAngle(Vector3.UnitZ, c[4].Roll * MathF.PI / 180f));
        Close(Mirrored(90, 0, 0), c[4].RotationOffset);
        Assert.Null(source.Constraints[4].UpNode);
    }

    [Fact]
    public void KeepsOnlyWorkingConstraintsAndSourcesInTheAvatar()
    {
        var hidden = Rotation("Hidden", "Hat", "Head");
        hidden["active"] = false;
        var off = Rotation("Off", "Hat", "Head");
        off["isActive"] = false;
        var parent = Constraint("parent", "Follow", "Hat", "!Outside", "Head", null, "Hat", "Spine");
        parent["translationAtRest"] = TestGltf.Numbers(0, 0, 0);
        parent["rotationAtRest"] = TestGltf.Numbers(0, 0, 0);
        parent["translationOffsets"] = new JsonArray(TestGltf.Numbers(0, 0, 0), TestGltf.Numbers(0, 1, 0), TestGltf.Numbers(0, 0, 0), TestGltf.Numbers(0, 0, 0), TestGltf.Numbers(0, 2, 0));
        parent["rotationOffsets"] = new JsonArray(TestGltf.Numbers(0, 0, 0), TestGltf.Numbers(0, 0, 0), TestGltf.Numbers(0, 0, 0), TestGltf.Numbers(0, 0, 0), TestGltf.Numbers(0, 0, 0));
        parent["translationAxis"] = new JsonArray(true, true, true);
        parent["rotationAxis"] = new JsonArray(true, true, true);
        var look = Constraint("lookAt", "Look", "Head", "Hat");
        look["rotationAtRest"] = TestGltf.Numbers(0, 0, 0);
        look["rotationOffset"] = TestGltf.Numbers(0, 0, 0);
        look["roll"] = 0f;
        look["useUpObject"] = true;
        look["worldUpObject"] = "Wing";
        var source = Parse(Rotation("Lost", "Tail", "Head"), hidden, off, parent, Rotation("Lonely", "Hat", "!Outside"), look);
        var avatar = new Avatar();
        var nodes = new[] { "Hips", "Spine", "Head", "Hat" };
        foreach (var n in nodes) avatar.Nodes.Add(new Node(n));
        var warnings = new List<string>();
        UnityConstraints.Apply(source, avatar, path => Array.IndexOf(nodes, path.Split('/').Last()), warnings);

        Assert.Equal(new[] { "Follow", "Look" }, avatar.Constraints.Constraints.Select(c => c.Name));
        var follow = avatar.Constraints.Constraints[0];
        Assert.Equal(3, follow.Node);
        // 自分（Hat）を指す source は残す
        Assert.Equal(new[] { 2, 3, 1 }, follow.Sources.Select(s => s.Node));
        Close(new Vector3(0, 1, 0), follow.Sources[0].Position);
        Close(new Vector3(0, 2, 0), follow.Sources[2].Position);
        Assert.Equal(-1, avatar.Constraints.Constraints[1].UpNode);
        Assert.Contains(warnings, w => w.Contains("無効（FX でも有効にならない）か、表示されていないか、Is Active が偽のコンストレイント 2 個は入れませんでした（「Hidden（Rotation）」、「Off（Rotation）」）"));
        Assert.Contains(warnings, w => w.Contains("動かすノードが glb に見つからないコンストレイント 1 個は入れませんでした（「Lost（Rotation） Tail」）"));
        Assert.Contains(warnings, w => w.Contains("source 3 個を外しました"));
        Assert.Contains(warnings, w => w.Contains("source が残らなかったコンストレイント 1 個は入れませんでした（「Lonely（Rotation）」）"));
        Assert.Contains(warnings, w => w.Contains("Look（Look At） の上の向きを決めるノード（Wing）が見つからないので、世界の上を使います"));
    }

    [Fact]
    public void AimWithoutItsUpNodeUsesTheSceneUp()
    {
        var aim = Constraint("aim", "Aim", "Hat", "Head");
        aim["rotationAtRest"] = TestGltf.Numbers(0, 0, 0);
        aim["rotationOffset"] = TestGltf.Numbers(0, 0, 0);
        aim["rotationAxis"] = new JsonArray(true, true, true);
        aim["aimVector"] = TestGltf.Numbers(0, 0, 1);
        aim["upVector"] = TestGltf.Numbers(0, 1, 0);
        aim["worldUpType"] = "ObjectUp";
        aim["worldUpVector"] = TestGltf.Numbers(0, 1, 0);
        var avatar = new Avatar();
        avatar.Nodes.Add(new Node("Head"));
        avatar.Nodes.Add(new Node("Hat"));
        var warnings = new List<string>();
        UnityConstraints.Apply(Parse(aim), avatar, path => path == "Head" ? 0 : path == "Hat" ? 1 : -1, warnings);
        var c = Assert.Single(avatar.Constraints.Constraints);
        Assert.Equal(WorldUp.Scene, c.WorldUp);
        Assert.Equal(-1, c.UpNode);
        Assert.Single(warnings);
    }

    [Fact]
    public void RejectsFilesFromSomewhereElse()
    {
        var e = Assert.Throws<ConvertException>(() => UnityJson.ParseConstraints(Encoding.UTF8.GetBytes("{\"constraints\": []}"), "x.json"));
        Assert.Contains("format が keshin-constraints-unity", e.Message);
        var broken = Rotation("Turn", "Hat", "Head");
        broken.Remove("rotationOffset");
        Assert.Contains("rotationOffset がありません", Assert.Throws<ConvertException>(() => Parse(broken)).Message);
        var odd = Constraint("parent", "Follow", "Hat", "Head");
        odd["translationAtRest"] = TestGltf.Numbers(0, 0, 0);
        odd["rotationAtRest"] = TestGltf.Numbers(0, 0, 0);
        odd["translationOffsets"] = new JsonArray();
        odd["rotationOffsets"] = new JsonArray();
        odd["translationAxis"] = new JsonArray(true, true, true);
        odd["rotationAxis"] = new JsonArray(true, true, true);
        Assert.Contains("ずれの数が source の数（1）と合いません", Assert.Throws<ConvertException>(() => Parse(odd)).Message);
    }

    /// <summary>VRChat Constraints だけの欄。ローカルで解く、World Up が None の Aim Constraint は入れない</summary>
    [Fact]
    public void ReadsTheVrchatKeys()
    {
        var local = Rotation("Local", "Hat", "Head");
        local["solveInLocalSpace"] = true;
        local["smoothing"] = 0.25f;
        var aim = Constraint("aim", "Aim", "Hat", "Head");
        aim["rotationAtRest"] = TestGltf.Numbers(0, 0, 0);
        aim["rotationOffset"] = TestGltf.Numbers(0, 0, 0);
        aim["rotationAxis"] = new JsonArray(true, true, true);
        aim["aimVector"] = TestGltf.Numbers(0, 0, 1);
        aim["upVector"] = TestGltf.Numbers(0, 1, 0);
        aim["worldUpType"] = "None";
        aim["worldUpVector"] = TestGltf.Numbers(0, 1, 0);
        aim["solveInLocalSpace"] = true;
        var source = Parse(Rotation("Plain", "Hat", "Head"), local, aim);
        Assert.False(source.Constraints[0].Constraint.LocalSpace);
        Assert.True(source.Constraints[1].Constraint.LocalSpace);
        Assert.Equal(0f, source.Constraints[0].Constraint.Smoothing);
        Assert.Equal(0.25f, source.Constraints[1].Constraint.Smoothing);

        var avatar = new Avatar();
        avatar.Nodes.Add(new Node("Head"));
        avatar.Nodes.Add(new Node("Hat"));
        var warnings = new List<string>();
        UnityConstraints.Apply(source, avatar, path => path == "Head" ? 0 : path == "Hat" ? 1 : -1, warnings);
        Assert.Equal(new[] { "Plain", "Local" }, avatar.Constraints.Constraints.Select(c => c.Name));
        Assert.Contains(warnings, w => w.Contains("ローカルで解く、World Up が None の Aim Constraint 1 個は入れませんでした"));

        // Freeze To World は source が無くても入れる
        var frozen = Rotation("Frozen", "Hat");
        frozen["freezeToWorld"] = true;
        frozen["owner"] = "Head";
        var lonely = Rotation("Lonely", "Hat");
        var away = Rotation("Away", "Hat", "Head");
        away["owner"] = "Somewhere";
        avatar.Constraints.Constraints.Clear();
        warnings.Clear();
        UnityConstraints.Apply(Parse(frozen, lonely, away), avatar, path => path == "Head" ? 0 : path == "Hat" ? 1 : -1, warnings);
        Assert.Equal(new[] { "Frozen", "Away" }, avatar.Constraints.Constraints.Select(c => c.Name));
        var stay = avatar.Constraints.Constraints[0];
        Assert.True(stay.FreezeToWorld);
        Assert.Empty(stay.Sources);
        Assert.Equal(0, stay.Owner);
        Assert.Equal(-1, avatar.Constraints.Constraints[1].Owner);
        Assert.Contains(warnings, w => w.Contains("source が残らなかったコンストレイント 1 個"));
        Assert.Contains(warnings, w => w.Contains("部品を持つ物体が glb に見つからないコンストレイント 1 個は、動かす物体が表示中のときに解きます（「Away（Rotation） Somewhere」）"));

        var wrong = Rotation("Wrong", "Hat", "Head");
        wrong["solveInLocalSpace"] = 1;
        Assert.Contains("solveInLocalSpace の型が違います", Assert.Throws<ConvertException>(() => Parse(wrong)).Message);
    }

    /// <summary>無効でも FX で有効にできるものは、最初は無効として入れる。読んだ並びごとに、入れた先のコンストレイントと source の番号を返す</summary>
    [Fact]
    public void KeepsConstraintsTheFxCanEnableAndTellsWhereEachWent()
    {
        var off = Rotation("Off", "Hat", "Head");
        off["enabled"] = false;
        var later = Rotation("Later", "Hat", "!Outside", "Head");
        later["enabled"] = false;
        later["canEnable"] = true;
        var avatar = new Avatar();
        avatar.Nodes.Add(new Node("Head"));
        avatar.Nodes.Add(new Node("Hat"));
        var warnings = new List<string>();
        var placed = UnityConstraints.Apply(Parse(off, later, Rotation("On", "Hat", "Head")), avatar, path => path == "Head" ? 0 : path == "Hat" ? 1 : -1, warnings);
        Assert.Equal(new[] { "Later", "On" }, avatar.Constraints.Constraints.Select(c => c.Name));
        Assert.Equal(new[] { 0 }, avatar.Gimmick.DisabledConstraints);
        Assert.Equal(new[] { -1, 0, 1 }, placed.Select(p => p.Constraint));
        Assert.Equal(new[] { -1 }, placed[0].Sources);
        Assert.Equal(new[] { -1, 0 }, placed[1].Sources);
        Assert.Contains(warnings, w => w.Contains("無効（FX でも有効にならない）か、表示されていないか、Is Active が偽のコンストレイント 1 個は入れませんでした（「Off（Rotation）」）"));
    }

    [Fact]
    public void CliWritesConstraintsJson()
    {
        var dir = Directory.CreateTempSubdirectory("keshin-cli-").FullName;
        var input = Path.Combine(dir, "avatar.glb");
        File.WriteAllBytes(input, TestGltf.HumanoidAvatar().Build());
        var map = Path.Combine(dir, "humanoid.json");
        File.WriteAllText(map, TestGltf.HumanoidMapJson());
        var constraints = Path.Combine(dir, "constraints-unity.json");
        File.WriteAllText(constraints, new JsonObject
        {
            ["format"] = "keshin-constraints-unity",
            ["version"] = 1,
            ["constraints"] = new JsonArray(Rotation("Arm", "Spine/LeftUpperArm", "Spine")),
        }.ToJsonString());

        var output = new StringWriter();
        var error = new StringWriter();
        Assert.True(Program.Run(new[] { input, "--humanoid", map, "--constraints", constraints }, output, error) == 0, error.ToString());
        Assert.Contains("コンストレイント 1", output.ToString());
        using var tar = new TarReader(new GZipStream(File.OpenRead(Path.Combine(dir, "avatar.keshin")), CompressionMode.Decompress));
        for (var e = tar.GetNextEntry(); e != null; e = tar.GetNextEntry())
        {
            if (e.Name != "constraints.json") continue;
            var c = JsonDocument.Parse(e.DataStream!).RootElement.GetProperty("constraints")[0];
            Assert.Equal("3-LeftUpperArm", c.GetProperty("node").GetString());
            Assert.Equal("rotation", c.GetProperty("type").GetString());
            return;
        }
        Assert.Fail("constraints.json がありません");
    }
}
