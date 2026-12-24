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

public class SpringsImportTest
{
    /// <summary>Unity の書き出しスクリプトが書く形の PhysBone。値は既定のもの</summary>
    private static JsonObject PhysBone(string name, string root, bool enabled = true, bool active = true) => new()
    {
        ["name"] = name,
        ["enabled"] = enabled,
        ["active"] = active,
        ["version"] = 1,
        ["integrationType"] = 1,
        ["root"] = root,
        ["ignore"] = new JsonArray(),
        ["ignoreOtherPhysBones"] = true,
        ["endpointPosition"] = TestGltf.Numbers(0, 0, 0),
        ["multiChildType"] = 0,
        ["pull"] = 0.2f,
        ["spring"] = 0.7f,
        ["stiffness"] = 0.3f,
        ["gravity"] = 0.1f,
        ["gravityFalloff"] = 1f,
        ["immobile"] = 0.5f,
        ["radius"] = 0.02f,
        ["maxAngleX"] = 40f,
        ["maxAngleZ"] = 20f,
        ["maxStretch"] = 0f,
        ["maxSquish"] = 0f,
        ["stretchMotion"] = 0f,
        ["immobileType"] = 1,
        ["limitType"] = 0,
        ["limitRotation"] = TestGltf.Numbers(0, 0, 0),
        ["allowCollision"] = 1,
        ["collisionFilter"] = new JsonObject { ["allowSelf"] = true, ["allowOthers"] = true },
        ["colliders"] = new JsonArray(),
        ["allowGrabbing"] = 1,
        ["grabFilter"] = new JsonObject { ["allowSelf"] = true, ["allowOthers"] = true },
        ["allowPosing"] = 0,
        ["poseFilter"] = new JsonObject { ["allowSelf"] = true, ["allowOthers"] = true },
        ["snapToHand"] = false,
        ["grabMovement"] = 0.5f,
        ["isAnimated"] = false,
        ["resetWhenDisabled"] = false,
        ["parameter"] = "",
    };

    private static JsonObject Collider(string name, string node, int shape = 0, bool enabled = true) => new()
    {
        ["name"] = name,
        ["enabled"] = enabled,
        ["active"] = true,
        ["node"] = node,
        ["shapeType"] = shape,
        ["radius"] = 0.1f,
        ["height"] = 0.4f,
        ["position"] = TestGltf.Numbers(1, 2, 3),
        ["rotation"] = TestGltf.Numbers(0.1f, 0.2f, 0.3f, 0.9f),
        ["insideBounds"] = false,
        ["bonesAsSpheres"] = true,
        ["globalCollision"] = 0,
    };

    /// <summary>記述子の手と指のコライダー（Unity の値）</summary>
    private static JsonObject Hand(string name, string node, int state = 0) => new()
    {
        ["name"] = name,
        ["state"] = state,
        ["node"] = node,
        ["radius"] = 0.05f,
        ["height"] = 0.15f,
        ["position"] = TestGltf.Numbers(1, 2, 3),
        ["rotation"] = TestGltf.Numbers(0.1f, 0.2f, 0.3f, 0.9f),
    };

    private static UnitySprings.Source Parse(JsonArray springs, JsonArray? colliders = null, JsonArray? hands = null)
    {
        var o = new JsonObject
        {
            ["format"] = "keshin-springs-unity",
            ["version"] = 1,
            ["springs"] = springs,
            ["colliders"] = colliders ?? new JsonArray(),
        };
        if (hands != null) o["handColliders"] = hands;
        return UnityJson.ParseSprings(Encoding.UTF8.GetBytes(o.ToJsonString()), "test");
    }

    private static void Close(Vector3 expected, Vector3 actual) =>
        Assert.True(Vector3.Distance(expected, actual) < 1e-5f, $"{expected} != {actual}");

    [Fact]
    public void TurnsUnityValuesIntoKeshinOnes()
    {
        var p = PhysBone("Hair", "Head/Hair");
        p["endpointPosition"] = TestGltf.Numbers(1, 2, 3);
        p["limitType"] = 3;
        p["limitRotation"] = TestGltf.Numbers(10, 20, 30);
        p["parameter"] = "Hair";
        p["allowPosing"] = 2;
        p["poseFilter"] = new JsonObject { ["allowSelf"] = false, ["allowOthers"] = true };
        p["allowCollision"] = 2;
        p["collisionFilter"] = new JsonObject { ["allowSelf"] = true, ["allowOthers"] = false };
        p["pullCurve"] = new JsonArray(0f, 0.5f, null, 1f, 1f, 1f, 1f, 1f, 2f, 3f, 0f, 0f);
        var s = Parse(new JsonArray(p), new JsonArray(Collider("Head", "Head"))).Springs[0].Spring;

        Assert.Equal(PhysBoneVersion.V1_1, s.Version);
        Assert.Equal(Integration.Advanced, s.Integration);
        Assert.Equal(ImmobileType.World, s.ImmobileType);
        Close(new Vector3(-1, 2, 3), s.Endpoint!.Value);
        Assert.Equal(0.7f, s.SpringForce.Value);
        Assert.Equal(0.7f, s.Momentum.Value);
        Assert.Equal(LimitType.Polar, s.Limit!.Type);
        Assert.Equal(40f, s.Limit.MaxAngle.Value);
        Assert.Equal(40f, s.Limit.MaxPitch.Value);
        Assert.Equal(20f, s.Limit.MaxYaw.Value);
        Close(new Vector3(10, -20, -30), s.Limit.Rotation);
        Assert.Equal("Hair", s.Parameter);
        Assert.Equal(Permission.All, s.AllowGrabbing);
        Assert.Equal(Permission.Others, s.AllowPosing);
        Assert.Equal(Permission.Self, s.AllowCollision);
        // 段差の傾き（null）は無限大、位置が 0～1 の外のキーは落とす
        Assert.Equal(new[] { 0f, 0.5f, float.PositiveInfinity, 1f, 1f, 1f, 1f, 1f }, s.Pull.Curve);
    }

    [Fact]
    public void MirrorsColliders()
    {
        var c = Parse(new JsonArray(), new JsonArray(Collider("Head", "Head", shape: 1))).Colliders[0].Collider;
        Assert.Equal(ColliderShape.Capsule, c.Shape);
        Close(new Vector3(-1, 2, 3), c.Position);
        Assert.Equal(new Quaternion(0.1f, -0.2f, -0.3f, 0.9f), c.Rotation);
        Assert.True(c.BonesAsSphere);
        Assert.False(c.Global);
    }

    [Fact]
    public void KeepsOnlyWorkingPhysBonesAndTheCollidersTheyUse()
    {
        var hair = PhysBone("Hair", "Spine/Head");
        hair["ignore"] = new JsonArray("Spine/Head/Ribbon", "Spine/Head");
        hair["colliders"] = TestGltf.Ints(2, 1, 3);
        var global = Collider("Hand", "LeftHand");
        global["globalCollision"] = 1;
        var source = Parse(
            new JsonArray(hair, PhysBone("Off", "Spine", enabled: false), PhysBone("Hidden", "Spine", active: false), PhysBone("Lost", "Tail")),
            new JsonArray(Collider("Unused", "Spine"), Collider("Disabled", "Head", enabled: false), Collider("Head", "Head"), Collider("Nowhere", "Wing"), global));
        var avatar = new Avatar();
        var nodes = new[] { "Hips", "Spine", "Head", "LeftHand" };
        foreach (var n in nodes) avatar.Nodes.Add(new Node(n));
        var warnings = new List<string>();
        UnitySprings.Apply(source, avatar, path => Array.IndexOf(nodes, path.Split('/').Last()), warnings);

        var s = Assert.Single(avatar.Springs.Springs);
        Assert.Equal("Hair", s.Name);
        Assert.Equal(2, s.Root);
        Assert.Equal(new[] { 2 }, s.Ignore);
        Assert.Equal(new[] { "Head", "Hand" }, avatar.Springs.Colliders.Select(c => c.Name));
        Assert.Equal(new[] { 0 }, s.Colliders);
        Assert.Equal(2, avatar.Springs.Colliders[0].Node);
        Assert.Equal(3, avatar.Springs.Colliders[1].Node);
        Assert.Contains(warnings, w => w.Contains("ignore のうち、glb に見つからない骨 1 個"));
        Assert.Contains(warnings, w => w.Contains("無効か、表示されていない PhysBone 2 個は入れませんでした（「Off」、「Hidden」）"));
        Assert.Contains(warnings, w => w.Contains("根元の骨が glb に見つからない PhysBone 1 個は入れませんでした（「Lost（Tail）」）"));
        Assert.Contains(warnings, w => w.Contains("コライダーへの参照 2 個を外しました"));
    }

    /// <summary>手と指のコライダーは鏡に映して入れる。無効なもの・骨の無いもの・同じ名前の 2 つ目は入れず、glb に無い骨は警告する。指は位置と回転を使わない</summary>
    [Fact]
    public void KeepsHandAndFingerColliders()
    {
        var source = Parse(new JsonArray(), hands: new JsonArray(
            Hand("handL", "Spine/LeftHand"), Hand("handR", "Wing"), Hand("fingerIndexL", "Spine/LeftHand", state: 2), Hand("fingerIndexR", "", state: 1),
            Hand("fingerMiddleL", "Spine/LeftHand", state: 1), Hand("handL", "Spine")));
        var avatar = new Avatar();
        var nodes = new[] { "Hips", "Spine", "LeftHand" };
        foreach (var n in nodes) avatar.Nodes.Add(new Node(n));
        var warnings = new List<string>();
        UnitySprings.Apply(source, avatar, path => Array.IndexOf(nodes, path.Split('/').Last()), warnings);

        Assert.Equal(new[] { "handL", "fingerMiddleL" }, avatar.Springs.HandColliders.Select(h => h.Name));
        var hand = avatar.Springs.HandColliders[0];
        Assert.Equal(2, hand.Node);
        Assert.Equal(0.05f, hand.Radius);
        Assert.Equal(0.15f, hand.Height);
        Close(new Vector3(-1, 2, 3), hand.Position);
        Assert.Equal(new Quaternion(0.1f, -0.2f, -0.3f, 0.9f), hand.Rotation);
        var finger = avatar.Springs.HandColliders[1];
        Assert.Equal(Vector3.Zero, finger.Position);
        Assert.Equal(Quaternion.Identity, finger.Rotation);
        Assert.Contains(warnings, w => w.Contains("骨が glb に見つからない手と指のコライダー 1 個は入れませんでした（「handR（Wing）」）"));
        Assert.Contains("のどれでもありません", Assert.Throws<ConvertException>(() => Parse(new JsonArray(), hands: new JsonArray(Hand("footL", "Spine")))).Message);
    }

    [Fact]
    public void RejectsFilesFromSomewhereElse()
    {
        var e = Assert.Throws<ConvertException>(() => UnityJson.ParseSprings(Encoding.UTF8.GetBytes("{\"springs\": []}"), "x.json"));
        Assert.Contains("format が keshin-springs-unity", e.Message);
        var broken = PhysBone("Hair", "Head");
        broken.Remove("pull");
        Assert.Contains("pull がありません", Assert.Throws<ConvertException>(() => Parse(new JsonArray(broken))).Message);
    }

    /// <summary>FX で有効にできる無効な PhysBone は、最初は無効として入れる。部品を持つ物体は根元と違うときだけ覚える</summary>
    [Fact]
    public void KeepsPhysBonesThatFxCanEnableAndTheirOwners()
    {
        var later = PhysBone("Later", "Spine/Head", enabled: false);
        later["canEnable"] = true;
        later["owner"] = "Spine";
        var hiddenLater = PhysBone("HiddenLater", "Spine", enabled: false, active: false);
        hiddenLater["canEnable"] = true;
        var onRoot = PhysBone("OnRoot", "Spine");
        onRoot["owner"] = "Spine";
        var lostOwner = PhysBone("LostOwner", "Spine");
        lostOwner["owner"] = "Wing";
        var source = Parse(new JsonArray(PhysBone("Off", "Spine", enabled: false), later, hiddenLater, onRoot, lostOwner));
        var avatar = new Avatar();
        var nodes = new[] { "Hips", "Spine", "Head" };
        foreach (var n in nodes) avatar.Nodes.Add(new Node(n));
        var warnings = new List<string>();
        var map = UnitySprings.Apply(source, avatar, path => Array.IndexOf(nodes, path.Split('/').Last()), warnings);

        Assert.Equal(new[] { -1, 0, -1, 1, 2 }, map);
        Assert.Equal(new[] { "Later", "OnRoot", "LostOwner" }, avatar.Springs.Springs.Select(s => s.Name));
        Assert.Equal(new[] { 1, -1, -1 }, avatar.Springs.Springs.Select(s => s.Owner));
        Assert.Equal(new[] { 0 }, avatar.Gimmick.DisabledSprings);
        Assert.Contains(warnings, w => w.Contains("無効か、表示されていない PhysBone 2 個は入れませんでした（「Off」、「HiddenLater」）"));
        Assert.Contains(warnings, w => w.Contains("FX のクリップで有効にする PhysBone 1 個は、最初は無効として入れました（「Later」）"));
        Assert.Contains(warnings, w => w.Contains("部品を持つ物体が glb に見つからない PhysBone 1 個は、根元が部品を持つものとしました（「LostOwner（Wing）」）"));
    }

    /// <summary>FX で有効にできる無効なコライダーは、最初は無効として入れ、読んだ並びの番号から入れた番号を返す</summary>
    [Fact]
    public void KeepsCollidersThatFxCanEnable()
    {
        var later = Collider("Later", "Head", enabled: false);
        later["canEnable"] = true;
        var hair = PhysBone("Hair", "Spine/Head");
        hair["colliders"] = TestGltf.Ints(0, 1, 2);
        var source = Parse(new JsonArray(hair), new JsonArray(Collider("Off", "Spine", enabled: false), later, Collider("Head", "Head")));
        Assert.True(source.Colliders[1].CanEnable);
        Assert.False(source.Colliders[2].CanEnable);
        var avatar = new Avatar();
        var nodes = new[] { "Hips", "Spine", "Head" };
        foreach (var n in nodes) avatar.Nodes.Add(new Node(n));
        var warnings = new List<string>();
        UnitySprings.Apply(source, avatar, path => Array.IndexOf(nodes, path.Split('/').Last()), warnings, out var colliders);

        Assert.Equal(new[] { -1, 0, 1 }, colliders);
        Assert.Equal(new[] { "Later", "Head" }, avatar.Springs.Colliders.Select(c => c.Name));
        Assert.Equal(new[] { 0, 1 }, avatar.Springs.Springs[0].Colliders);
        Assert.Equal(new[] { 0 }, avatar.Gimmick.DisabledColliders);
        Assert.Contains(warnings, w => w.Contains("FX のクリップで有効にするコライダー 1 個は、最初は無効として入れました（「Later」）"));
        Assert.Contains(warnings, w => w.Contains("コライダーへの参照 1 個を外しました"));
    }

    [Fact]
    public void CliWritesSpringsJson()
    {
        var dir = Directory.CreateTempSubdirectory("keshin-cli-").FullName;
        var input = Path.Combine(dir, "avatar.glb");
        File.WriteAllBytes(input, TestGltf.HumanoidAvatar().Build());
        var map = Path.Combine(dir, "humanoid.json");
        File.WriteAllText(map, TestGltf.HumanoidMapJson());
        var springs = Path.Combine(dir, "springs-unity.json");
        File.WriteAllText(springs, new JsonObject
        {
            ["format"] = "keshin-springs-unity",
            ["version"] = 1,
            ["springs"] = new JsonArray(PhysBone("Arm", "Spine/LeftUpperArm")),
            ["colliders"] = new JsonArray(),
        }.ToJsonString());

        var output = new StringWriter();
        var error = new StringWriter();
        Assert.True(Program.Run(new[] { input, "--humanoid", map, "--springs", springs }, output, error) == 0, error.ToString());
        Assert.Contains("揺れもの 1、コライダー 0", output.ToString());
        using var tar = new TarReader(new GZipStream(File.OpenRead(Path.Combine(dir, "avatar.keshin")), CompressionMode.Decompress));
        for (var e = tar.GetNextEntry(); e != null; e = tar.GetNextEntry())
        {
            if (e.Name != "springs.json") continue;
            var spring = JsonDocument.Parse(e.DataStream!).RootElement.GetProperty("springs")[0];
            Assert.Equal("3-LeftUpperArm", spring.GetProperty("root").GetString());
            Assert.Equal("1.1", spring.GetProperty("version").GetString());
            return;
        }
        Assert.Fail("springs.json がありません");
    }
}
