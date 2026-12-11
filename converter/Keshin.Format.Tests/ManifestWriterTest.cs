using System.Text;
using Keshin.Format.Model;
using Keshin.Format.Writing;

namespace Keshin.Format.Tests;

public class ManifestWriterTest
{
    [Fact]
    public void WritesEveryKeyInTheOrderOfTheSpec()
    {
        var json = Encoding.UTF8.GetString(ManifestWriter.Write(TestAvatars.Full()));
        Assert.Equal(
            """{"format":"keshin","version":1,"name":"full","author":"","source":"test","licenseConfirmed":true,"baseHeight":1.5,"humanoid":{"hips":"1-Hips","spine":"2-Spine","chest":"3-Chest","neck":"4-Neck","head":"5-Head","leftUpperArm":"15-LeftUpperArm","leftLowerArm":"16-LeftLowerArm","leftHand":"17-LeftHand","rightUpperArm":"18-RightUpperArm","rightLowerArm":"19-RightLowerArm","rightHand":"20-RightHand","leftUpperLeg":"9-LeftUpperLeg","leftLowerLeg":"10-LeftLowerLeg","leftFoot":"11-LeftFoot","rightUpperLeg":"12-RightUpperLeg","rightLowerLeg":"13-RightLowerLeg","rightFoot":"14-RightFoot"}}""",
            json);
    }

    [Fact]
    public void NamedReferencesKeepDashesInTheName()
    {
        var a = TestAvatars.Full();
        a.Nodes[1].Name = "J-Hips-01";
        Assert.Contains("\"hips\":\"1-J-Hips-01\"", Encoding.UTF8.GetString(ManifestWriter.Write(a)));
    }

    [Fact]
    public void RejectsNodesOutOfRange()
    {
        var a = TestAvatars.Full();
        a.Humanoid[HumanBone.Hips] = 99;
        Assert.Contains("ノードの番号 99 が範囲外です", Assert.Throws<KeshinWriteException>(() => ManifestWriter.Write(a)).Message);
    }
}
