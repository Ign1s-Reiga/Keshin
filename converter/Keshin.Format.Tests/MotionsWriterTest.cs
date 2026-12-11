using System.Numerics;
using System.Text;
using Keshin.Format.Model;
using Keshin.Format.Writing;

namespace Keshin.Format.Tests;

public class MotionsWriterTest
{
    [Fact]
    public void WritesMotionsAndBonesInOrderWithFiveDecimals()
    {
        var json = Encoding.UTF8.GetString(MotionsWriter.Write(TestAvatars.Full()));
        Assert.Equal(
            """{"fps":30,"motions":[{"name":"walk","frames":2,"bones":{"hips":[[0,0,0,1],[0,0.6,0,0.8]],"leftUpperLeg":[[0.6,0,0,0.8]]},"hips":[[0,0.9,0],[0,0.875,0.03125]]},{"name":"idle","frames":3,"loop":true,"bones":{}}]}""",
            json);
    }

    [Fact]
    public void NormalizesRotationsAndLeavesLoopOutOfCycles()
    {
        var a = TestAvatars.Full();
        a.Motions.Motions.Clear();
        var run = new AvatarMotion("run", 1) { Loop = true };
        run.Rotations[HumanBone.Spine] = new[] { new Quaternion(0, 0, 0, 2) };
        run.Rotations[HumanBone.Hips] = new[] { new Quaternion(0.1234567f, 0, 0, 0.9923f) };
        a.Motions.Motions.Add(run);
        Assert.Equal(
            """{"fps":30,"motions":[{"name":"run","frames":1,"bones":{"hips":[[0.12346,0,0,0.99235]],"spine":[[0,0,0,1]]}}]}""",
            Encoding.UTF8.GetString(MotionsWriter.Write(a)));
    }

    [Fact]
    public void TheCheckFindsBrokenMotions()
    {
        string[] Problems(Action<MotionSet> edit)
        {
            var a = TestAvatars.Full();
            edit(a.Motions);
            return KeshinValidator.Check(a).ToArray();
        }

        Assert.Equal(new[] { "モーションの fps 5 が 10〜60 の外です" }, Problems(s => s.Fps = 5));
        Assert.Equal(
            new[] { "モーション 0 番「swim」は状態の名前ではありません（idle・walk・run・crouchIdle・crouchWalk・jump・fall・sit・fly）" },
            Problems(s => s.Motions[0].Name = "swim"));
        Assert.Equal(new[] { "モーション 1 番「walk」と同じ名前のモーションがほかにもあります" }, Problems(s => s.Motions[1].Name = "walk"));
        Assert.Equal(new[] { "モーション 1 番「idle」のフレームの数 0 が 1 より少ないです" }, Problems(s => s.Motions[1].Frames = 0));
        Assert.Equal(
            new[] { "モーション 0 番「walk」の bones.hips の数 2 がフレームの数（3）でも 1 でもありません", "モーション 0 番「walk」の hips の数 2 がフレームの数（3）でも 1 でもありません" },
            Problems(s => s.Motions[0].Frames = 3));
        Assert.Equal(new[] { "モーション 0 番「walk」の bones.leftToes は Humanoid の対応に無い骨です" }, Problems(s => s.Motions[0].Rotations[HumanBone.LeftToes] = new[] { Quaternion.Identity }));
        Assert.Equal(new[] { "モーション 0 番「walk」の bones.hips の 1 番のフレームが正しいクォータニオンではありません" }, Problems(s => s.Motions[0].Rotations[HumanBone.Hips][1] = default));
        Assert.Equal(new[] { "モーション 0 番「walk」の hips の 0 番のフレームに実数でない値があります" }, Problems(s => s.Motions[0].Hips![0] = new Vector3(float.NaN, 0, 0)));
        Assert.Equal(new[] { "モーション 0 番「walk」の hips の 1 番のフレームが ±1000 m を超えています" }, Problems(s => s.Motions[0].Hips![1] = new Vector3(0, 2000, 0)));
        Assert.Equal(new[] { "モーション 1 番「idle」のフレームが多すぎます（601 個。600 個まで）" }, Problems(s => s.Motions[1].Frames = 601));
    }
}
