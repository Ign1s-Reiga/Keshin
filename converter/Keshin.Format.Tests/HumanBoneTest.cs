using Keshin.Format.Model;

namespace Keshin.Format.Tests;

public class HumanBoneTest
{
    [Fact]
    public void NumbersMatchTheModSide()
    {
        // 番号は Mod 側（Kotlin の HumanBone）と同じ並び
        Assert.Equal(55, Enum.GetValues<HumanBone>().Length);
        Assert.Equal(21, (int)HumanBone.RightToes);
        Assert.Equal(22, (int)HumanBone.LeftEye);
        Assert.Equal(24, (int)HumanBone.Jaw);
        Assert.Equal(25, (int)HumanBone.LeftThumbMetacarpal);
        Assert.Equal(40, (int)HumanBone.RightThumbMetacarpal);
        Assert.Equal(54, (int)HumanBone.RightLittleDistal);
    }

    [Fact]
    public void NamesFollowVrm()
    {
        Assert.Equal("leftThumbMetacarpal", HumanBone.LeftThumbMetacarpal.JsonName());
        Assert.True(HumanBones.TryParse("rightIndexIntermediate", out var b));
        Assert.Equal(HumanBone.RightIndexIntermediate, b);
        Assert.True(HumanBones.TryParse("jaw", out b));
        Assert.Equal(HumanBone.Jaw, b);
        Assert.False(HumanBones.TryParse("leftThumbIntermediate", out _));
    }
}
