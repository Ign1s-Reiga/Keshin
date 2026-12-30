using System.Numerics;
using System.Text;
using System.Text.Json;
using Keshin.Format.Model;
using Keshin.Format.Writing;

namespace Keshin.Format.Tests;

public class ConstraintsWriterTest
{
    /// <summary>その種類で使う欄は既定値でもすべて書き、ほかの種類の欄は書かない</summary>
    [Fact]
    public void WritesTheKeysOfEachKindInTheOrderOfTheSpec()
    {
        var a = TestAvatars.TwoBone();
        var look = new Constraint("Look", ConstraintType.LookAt, 1) { Roll = 15f, UpNode = 0 };
        look.Sources.Add(new ConstraintSource(0, 0.5f));
        a.Constraints.Constraints.Add(look);
        var follow = new Constraint("Follow", ConstraintType.Parent, 1) { Weight = 0.25f, RotationAxes = new[] { true, false, true } };
        follow.Sources.Add(new ConstraintSource(0, 1f) { Position = new Vector3(0, 0.5f, 0), Rotation = new Quaternion(0, 0, 0, 2) });
        a.Constraints.Constraints.Add(follow);

        Assert.Equal(
            """{"constraints":[{"name":"Look","type":"lookAt","node":"1-tip","weight":1,"sources":[{"node":"0-root","weight":0.5}],"rest":[0,0,0,1],"offset":[0,0,0,1],"roll":15,"upNode":"0-root"},{"name":"Follow","type":"parent","node":"1-tip","weight":0.25,"sources":[{"node":"0-root","weight":1,"position":[0,0.5,0],"rotation":[0,0,0,1]}],"positionAxes":[true,true,true],"rotationAxes":[true,false,true],"restPosition":[0,0,0],"restRotation":[0,0,0,1]}]}""",
            Encoding.UTF8.GetString(ConstraintsWriter.Write(a)));
    }

    [Fact]
    public void WritesTheOtherKinds()
    {
        var c = JsonDocument.Parse(ConstraintsWriter.Write(TestAvatars.Full())).RootElement.GetProperty("constraints");
        Assert.Equal(6, c.GetArrayLength());
        string[] Keys(JsonElement e) => e.EnumerateObject().Select(p => p.Name).ToArray();
        Assert.Equal(new[] { "name", "type", "node", "weight", "sources", "axes", "rest", "offset" }, Keys(c[0]));
        Assert.Equal("position", c[0].GetProperty("type").GetString());
        Assert.Equal(3, c[0].GetProperty("rest").GetArrayLength());
        Assert.Equal("rotation", c[1].GetProperty("type").GetString());
        Assert.Equal(4, c[1].GetProperty("rest").GetArrayLength());
        Assert.Equal("scale", c[2].GetProperty("type").GetString());
        Assert.Equal(new[] { 2f, 2f, 2f }, c[2].GetProperty("offset").EnumerateArray().Select(e => e.GetSingle()));
        Assert.Equal(new[] { "node", "weight" }, Keys(c[0].GetProperty("sources")[0]));
        Assert.Equal(new[] { "node", "weight", "position", "rotation" }, Keys(c[3].GetProperty("sources")[1]));
        Assert.Equal(
            new[] { "name", "type", "node", "weight", "sources", "axes", "rest", "offset", "aim", "up", "worldUp", "worldUpVector", "upNode" },
            Keys(c[4]));
        Assert.Equal("nodeRotation", c[4].GetProperty("worldUp").GetString());
        Assert.Equal("3-Chest", c[4].GetProperty("upNode").GetString());
        Assert.False(c[5].TryGetProperty("upNode", out _));
        Assert.Equal(30f, c[5].GetProperty("roll").GetSingle());
        Assert.Equal(new[] { "scene", "vector", "node", "nodeRotation", "none" }, Enum.GetValues<WorldUp>().Select(ConstraintsWriter.WorldUpName));
    }

    [Fact]
    public void AimWritesOnlyTheUpValuesItsWayUses()
    {
        var a = TestAvatars.TwoBone();
        var aim = new Constraint("Aim", ConstraintType.Aim, 1) { UpNode = 0 };
        aim.Sources.Add(new ConstraintSource(0, 1f));
        a.Constraints.Constraints.Add(aim);
        var o = JsonDocument.Parse(ConstraintsWriter.Write(a)).RootElement.GetProperty("constraints")[0];
        Assert.Equal("scene", o.GetProperty("worldUp").GetString());
        Assert.False(o.TryGetProperty("worldUpVector", out _));
        Assert.False(o.TryGetProperty("upNode", out _));
    }

    /// <summary>VRChat Constraints だけの欄は、既定値でなければ sources のあとに書く</summary>
    [Fact]
    public void WritesTheVrchatKeysOnlyWhenSet()
    {
        var a = TestAvatars.TwoBone();
        var plain = new Constraint("Plain", ConstraintType.Rotation, 1);
        plain.Sources.Add(new ConstraintSource(0, 1f));
        a.Constraints.Constraints.Add(plain);
        var local = new Constraint("Local", ConstraintType.Rotation, 1) { Owner = 0, LocalSpace = true, FreezeToWorld = true, Smoothing = 0.5f };
        a.Constraints.Constraints.Add(local);
        var same = new Constraint("Same", ConstraintType.Rotation, 1) { Owner = 1 };
        same.Sources.Add(new ConstraintSource(0, 1f));
        a.Constraints.Constraints.Add(same);
        var c = JsonDocument.Parse(ConstraintsWriter.Write(a)).RootElement.GetProperty("constraints");
        string[] Keys(JsonElement e) => e.EnumerateObject().Select(p => p.Name).ToArray();
        Assert.Equal(new[] { "name", "type", "node", "weight", "sources", "axes", "rest", "offset" }, Keys(c[0]));
        Assert.Equal(new[] { "name", "type", "node", "owner", "weight", "sources", "localSpace", "freezeToWorld", "smoothing", "axes", "rest", "offset" }, Keys(c[1]));
        Assert.Equal("0-root", c[1].GetProperty("owner").GetString());
        Assert.False(c[2].TryGetProperty("owner", out _));
        Assert.True(c[1].GetProperty("localSpace").GetBoolean());
        Assert.True(c[1].GetProperty("freezeToWorld").GetBoolean());
        Assert.Equal(0, c[1].GetProperty("sources").GetArrayLength());
        Assert.Equal(0.5f, c[1].GetProperty("smoothing").GetSingle());
    }

    /// <summary>VRM のコンストレイントは、vrmRoll と vrmAim だけが軸（axis）を書く</summary>
    [Fact]
    public void WritesVrmConstraints()
    {
        var a = TestAvatars.TwoBone();
        Constraint Vrm(string name, ConstraintType type, Vector3 axis)
        {
            var c = new Constraint(name, type, 1) { VrmAxis = axis, Weight = 0.5f };
            c.Sources.Add(new ConstraintSource(0, 1f));
            a.Constraints.Constraints.Add(c);
            return c;
        }
        Vrm("Roll", ConstraintType.VrmRoll, Vector3.UnitZ);
        Vrm("Aim", ConstraintType.VrmAim, -Vector3.UnitY);
        Vrm("Copy", ConstraintType.VrmRotation, Vector3.UnitX);
        Assert.Equal(
            """{"constraints":[{"name":"Roll","type":"vrmRoll","node":"1-tip","weight":0.5,"sources":[{"node":"0-root","weight":1}],"axis":"+z"},{"name":"Aim","type":"vrmAim","node":"1-tip","weight":0.5,"sources":[{"node":"0-root","weight":1}],"axis":"-y"},{"name":"Copy","type":"vrmRotation","node":"1-tip","weight":0.5,"sources":[{"node":"0-root","weight":1}]}]}""",
            Encoding.UTF8.GetString(ConstraintsWriter.Write(a)));
        Assert.DoesNotContain(KeshinValidator.Check(a, null), p => p.Contains("コンストレイント"));
    }
}
