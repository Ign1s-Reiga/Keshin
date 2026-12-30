using System.Text;
using Keshin.Format.Model;
using Keshin.Format.Writing;

namespace Keshin.Format.Tests;

public class SoundsWriterTest
{
    [Fact]
    public void WritesOnlyTheValuesThatDifferFromTheDefaults()
    {
        var a = TestAvatars.TwoBone();
        a.Sounds.Clips.Add(new SoundClip("beep", TestAvatars.Tone()));
        a.Sounds.Sources.Add(new SoundSource("Plain", 0, 0));
        a.Sounds.Sources.Add(new SoundSource("Loud", 1, 0)
        {
            Volume = 0.25f, Pitch = 2f, Loop = true, PlayOnAwake = false, SpatialBlend = 0.5f, Rolloff = SoundRolloff.Linear, MinDistance = 0.5f, MaxDistance = 40f,
        });
        Assert.Equal(
            """{"sources":[{"name":"Plain","node":"0-root","clip":0},{"name":"Loud","node":"1-tip","clip":0,"volume":0.25,"pitch":2,"loop":true,"playOnAwake":false,"spatialBlend":0.5,"rolloff":"linear","minDistance":0.5,"maxDistance":40}],"clips":[{"name":"beep"}]}""",
            Encoding.UTF8.GetString(SoundsWriter.Write(a)));
    }

    [Fact]
    public void NamesTheClipFilesByNumber()
    {
        Assert.Equal("sounds/0.wav", SoundsWriter.ClipName(0));
        Assert.Equal("sounds/12.wav", SoundsWriter.ClipName(12));
        Assert.Equal(new[] { "logarithmic", "linear" }, Enum.GetValues<SoundRolloff>().Select(SoundsWriter.RolloffName));
    }
}
