namespace Keshin.Format.Tests;

public class KeshinFormatTest
{
    [Fact]
    public void VersionIsOne()
    {
        Assert.Equal("keshin", KeshinFormat.Name);
        Assert.Equal(1, KeshinFormat.Version);
    }
}
