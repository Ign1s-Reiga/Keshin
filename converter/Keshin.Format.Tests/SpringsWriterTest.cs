using System.Numerics;
using System.Text;
using System.Text.Json;
using Keshin.Format.Model;
using Keshin.Format.Writing;

namespace Keshin.Format.Tests;

public class SpringsWriterTest
{
    /// <summary>VRM のスプリングボーンは、回る関節の値をすべて書き、先としてだけ使う最後の関節はノードだけを書く</summary>
    [Fact]
    public void WritesVrmSpringBones()
    {
        var a = TestAvatars.TwoBone();
        a.Springs.VrmColliders.Add(new VrmCollider(0, VrmColliderShape.Sphere) { Offset = new Vector3(0, 0.125f, 0), Radius = 0.0625f });
        a.Springs.VrmColliders.Add(new VrmCollider(1, VrmColliderShape.Capsule) { Tail = new Vector3(0, 0.25f, 0), Radius = 0.125f });
        var hair = new VrmSpring("Hair") { Center = 0 };
        hair.Joints.Add(new VrmJoint(0) { HitRadius = 0.03125f });
        hair.Joints.Add(new VrmJoint(1) { Tail = new Vector3(0, 0.0625f, 0) });
        hair.Colliders.Add(0);
        a.Springs.VrmSprings.Add(hair);
        Assert.Equal(
            """{"vrmSprings":[{"name":"Hair","center":"0-root","joints":[{"node":"0-root","hitRadius":0.03125,"stiffness":1,"gravityPower":0,"gravityDir":[0,-1,0],"dragForce":0.5},{"node":"1-tip","hitRadius":0,"stiffness":1,"gravityPower":0,"gravityDir":[0,-1,0],"dragForce":0.5,"tail":[0,0.0625,0]}],"colliders":[0]}],"vrmColliders":[{"node":"0-root","shape":"sphere","offset":[0,0.125,0],"radius":0.0625},{"node":"1-tip","shape":"capsule","offset":[0,0,0],"tail":[0,0.25,0],"radius":0.125}]}""",
            Encoding.UTF8.GetString(SpringsWriter.Write(a)));
        hair.Joints[1].Tail = null;
        var last = JsonDocument.Parse(SpringsWriter.Write(a)).RootElement.GetProperty("vrmSprings")[0].GetProperty("joints")[1];
        Assert.Equal("""{"node":"1-tip"}""", last.GetRawText());
        Assert.False(a.Springs.IsEmpty);
    }

    /// <summary>PhysBone の値は既定値でもすべて書き、「なし」の欄だけ書かない</summary>
    [Fact]
    public void WritesEveryValueInTheOrderOfTheSpec()
    {
        var a = TestAvatars.TwoBone();
        a.Springs.Colliders.Add(new SpringCollider("Head", 1, ColliderShape.Sphere) { Radius = 0.0625f, Position = new Vector3(0, 0.125f, 0), Global = true });
        var hair = new Spring("Hair", PhysBoneVersion.V1_1, 0)
        {
            Endpoint = new Vector3(0, 0.5f, 0),
            Pull = 0.25f,
            SpringForce = 0.75f,
            Gravity = 0.125f,
            Radius = new SpringValue(0.03125f, new[] { 0f, 1f, 0f, 0f, 1f, 0.5f, 0f, 0f }),
            Limit = new SpringLimit(LimitType.Angle) { MaxAngle = 45f },
            Parameter = "Hair",
        };
        hair.Ignore.Add(1);
        hair.Colliders.Add(0);
        a.Springs.Springs.Add(hair);

        Assert.Equal(
            """{"springs":[{"name":"Hair","version":"1.1","root":"0-root","ignore":["1-tip"],"endpoint":[0,0.5,0],"multiChild":"ignore","integration":"simplified","pull":0.25,"spring":0.75,"momentum":0,"stiffness":0,"gravity":0.125,"gravityFalloff":0,"immobile":0,"immobileType":"allMotion","limit":{"type":"angle","maxAngle":45,"maxPitch":0,"maxYaw":0,"rotation":[0,0,0]},"radius":0.03125,"radiusCurve":[0,1,0,0,1,0.5,0,0],"allowCollision":"all","colliders":[0],"stretchMotion":0,"maxStretch":0,"maxSquish":0,"allowGrabbing":"all","allowPosing":"all","grabMovement":0,"snapToHand":false,"parameter":"Hair","isAnimated":false,"resetWhenDisabled":false}],"colliders":[{"name":"Head","node":"1-tip","shape":"sphere","radius":0.0625,"height":0,"position":[0,0.125,0],"rotation":[0,0,0,1],"insideBounds":false,"bonesAsSphere":false,"global":true}]}""",
            Encoding.UTF8.GetString(SpringsWriter.Write(a)));
    }

    [Fact]
    public void WritesTheOtherKindsAndANormalizedRotation()
    {
        var a = TestAvatars.TwoBone();
        a.Springs.Colliders.Add(new SpringCollider("Floor", 0, ColliderShape.Plane) { Rotation = new Quaternion(0, 0, 0, 2) });
        a.Springs.Colliders.Add(new SpringCollider("Arm", 1, ColliderShape.Capsule) { InsideBounds = true, BonesAsSphere = true });
        a.Springs.Springs.Add(new Spring("Tail", PhysBoneVersion.V1_0, 0)
        {
            MultiChild = MultiChild.Average,
            Integration = Integration.Advanced,
            ImmobileType = ImmobileType.World,
            Limit = new SpringLimit(LimitType.Polar) { MaxPitch = 10f, MaxYaw = new SpringValue(20f, new[] { 0f, 1f, 0f, 0f }) },
            AllowCollision = Permission.Others,
            AllowGrabbing = Permission.Self,
            AllowPosing = Permission.None,
            SnapToHand = true,
            IsAnimated = true,
            ResetWhenDisabled = true,
        });
        var root = JsonDocument.Parse(SpringsWriter.Write(a)).RootElement;
        var s = root.GetProperty("springs")[0];
        Assert.Equal("1.0", s.GetProperty("version").GetString());
        Assert.Equal("average", s.GetProperty("multiChild").GetString());
        Assert.Equal("advanced", s.GetProperty("integration").GetString());
        Assert.Equal("world", s.GetProperty("immobileType").GetString());
        Assert.Equal("polar", s.GetProperty("limit").GetProperty("type").GetString());
        Assert.Equal(4, s.GetProperty("limit").GetProperty("maxYawCurve").GetArrayLength());
        Assert.Equal("others", s.GetProperty("allowCollision").GetString());
        Assert.Equal("self", s.GetProperty("allowGrabbing").GetString());
        Assert.Equal("none", s.GetProperty("allowPosing").GetString());
        Assert.False(s.TryGetProperty("ignore", out _));
        Assert.False(s.TryGetProperty("endpoint", out _));
        Assert.False(s.TryGetProperty("colliders", out _));
        Assert.False(s.TryGetProperty("parameter", out _));
        var floor = root.GetProperty("colliders")[0];
        Assert.Equal("plane", floor.GetProperty("shape").GetString());
        Assert.Equal(new[] { 0f, 0f, 0f, 1f }, floor.GetProperty("rotation").EnumerateArray().Select(e => e.GetSingle()));
        Assert.Equal("capsule", root.GetProperty("colliders")[1].GetProperty("shape").GetString());
        Assert.Equal(new[] { "all", "self", "others", "none" }, Enum.GetValues<Permission>().Select(SpringsWriter.PermissionName));
    }

    /// <summary>部品を持つノードは、根元と違うときだけ根元の次に書く</summary>
    [Fact]
    public void WritesTheOwnerOnlyWhenItIsNotTheRoot()
    {
        var a = TestAvatars.TwoBone();
        a.Springs.Springs.Add(new Spring("A", PhysBoneVersion.V1_1, 0) { Owner = 1 });
        a.Springs.Springs.Add(new Spring("B", PhysBoneVersion.V1_1, 0) { Owner = 0 });
        a.Springs.Springs.Add(new Spring("C", PhysBoneVersion.V1_1, 0));
        var springs = JsonDocument.Parse(SpringsWriter.Write(a)).RootElement.GetProperty("springs");
        Assert.Equal(new[] { "name", "version", "root", "owner" }, springs[0].EnumerateObject().Take(4).Select(p => p.Name));
        Assert.Equal("1-tip", springs[0].GetProperty("owner").GetString());
        Assert.False(springs[1].TryGetProperty("owner", out _));
        Assert.False(springs[2].TryGetProperty("owner", out _));
    }

    /// <summary>手と指のコライダー。指は位置と回転を書かない。手と指だけでも springs.json を書く</summary>
    [Fact]
    public void WritesHandAndFingerColliders()
    {
        var a = TestAvatars.TwoBone();
        a.Springs.HandColliders.Add(new HandCollider("handL", 0) { Radius = 0.0625f, Height = 0.125f, Position = new Vector3(0, 0.25f, 0) });
        a.Springs.HandColliders.Add(new HandCollider("fingerIndexL", 1) { Radius = 0.03125f, Height = 0.0625f, Position = new Vector3(1, 2, 3) });
        Assert.False(a.Springs.IsEmpty);
        Assert.Equal(
            """{"handColliders":[{"name":"handL","node":"0-root","radius":0.0625,"height":0.125,"position":[0,0.25,0],"rotation":[0,0,0,1]},{"name":"fingerIndexL","node":"1-tip","radius":0.03125,"height":0.0625}]}""",
            Encoding.UTF8.GetString(SpringsWriter.Write(a)));
    }
}
