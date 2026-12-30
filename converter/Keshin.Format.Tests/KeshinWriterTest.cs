using System.Formats.Tar;
using System.IO.Compression;
using Keshin.Format.Model;
using Keshin.Format.Writing;

namespace Keshin.Format.Tests;

public class KeshinWriterTest
{
    [Fact]
    public void PutsTheFilesInTheOrderOfTheTable()
    {
        var names = KeshinWriter.Entries(TestAvatars.Full()).Select(e => e.Key);
        Assert.Equal(
            new[] { "manifest.json", "model.glb", "gimmick.json", "springs.json", "constraints.json", "motions.json", "textures/0.png", "textures/1.jpg", "textures/1.alpha.png", "icons/0.png" },
            names);
    }

    [Fact]
    public void PutsTheSoundsAfterTheIcons()
    {
        var a = TestAvatars.Full();
        a.Sounds.Clips.Add(new SoundClip("a", TestAvatars.Tone()));
        a.Sounds.Clips.Add(new SoundClip("b", TestAvatars.Tone()));
        a.Sounds.Sources.Add(new SoundSource("A", 5, 0));
        a.Sounds.Sources.Add(new SoundSource("B", 6, 1));
        var entries = KeshinWriter.Entries(a);
        Assert.Equal(new[] { "icons/0.png", "sounds.json", "sounds/0.wav", "sounds/1.wav" }, entries.Skip(entries.Count - 4).Select(e => e.Key));
        Assert.Equal(TestAvatars.Tone(), entries[^1].Value);
        var swapped = entries.ToList();
        (swapped[^1], swapped[^2]) = (swapped[^2], swapped[^1]);
        Assert.Contains("sounds/0.wav の並びが決まりと違います（sounds/1.wav の後ろに置けません）", Assert.Throws<KeshinWriteException>(() => KeshinWriter.CheckOrder(swapped)).Message);
        Assert.Contains("sounds/01.wav は .keshin に入れられないファイルです",
            Assert.Throws<KeshinWriteException>(() => KeshinWriter.CheckOrder(entries.Append(new KeyValuePair<string, byte[]>("sounds/01.wav", Array.Empty<byte>())).ToList())).Message);
    }

    [Fact]
    public void PutsTheParticlesLast()
    {
        var a = TestAvatars.Full();
        a.Sounds.Clips.Add(new SoundClip("a", TestAvatars.Tone()));
        a.Sounds.Sources.Add(new SoundSource("A", 5, 0));
        a.Particles.Systems.Add(new ParticleSystemDef("Dust", 5));
        var entries = KeshinWriter.Entries(a);
        Assert.Equal(new[] { "sounds.json", "sounds/0.wav", "particles.json" }, entries.Skip(entries.Count - 3).Select(e => e.Key));
        var swapped = entries.ToList();
        (swapped[^1], swapped[^2]) = (swapped[^2], swapped[^1]);
        Assert.Contains("sounds/0.wav の並びが決まりと違います（particles.json の後ろに置けません）", Assert.Throws<KeshinWriteException>(() => KeshinWriter.CheckOrder(swapped)).Message);
    }

    [Fact]
    public void WritesTheEntriesIntoATarGz()
    {
        var a = TestAvatars.Full();
        var entries = KeshinWriter.Entries(a);
        var file = KeshinWriter.Write(a);
        using var tar = new TarReader(new GZipStream(new MemoryStream(file), CompressionMode.Decompress));
        foreach (var expected in entries)
        {
            var entry = tar.GetNextEntry();
            Assert.NotNull(entry);
            Assert.Equal(expected.Key, entry!.Name);
            using var data = new MemoryStream();
            entry.DataStream?.CopyTo(data);
            Assert.Equal(expected.Value, data.ToArray());
        }
        Assert.Null(tar.GetNextEntry());
    }

    [Fact]
    public void TheSameAvatarGivesTheSameTar()
    {
        var first = KeshinArchiveWriter.Tar(KeshinWriter.Entries(TestAvatars.Full()));
        var second = KeshinArchiveWriter.Tar(KeshinWriter.Entries(TestAvatars.Full()));
        Assert.Equal(first, second);
    }

    [Fact]
    public void LeavesOutAnEmptyGimmickSpringsConstraintsAndMotions()
    {
        var a = TestAvatars.Full();
        var g = a.Gimmick;
        g.Hidden.Clear();
        g.Parameters.Clear();
        g.Clips.Clear();
        g.Layers.Clear();
        g.Menus.Clear();
        g.Expressions.Clear();
        a.Springs.Springs.Clear();
        a.Springs.Colliders.Clear();
        a.Constraints.Constraints.Clear();
        a.Motions.Motions.Clear();
        var names = KeshinWriter.Entries(a).Select(e => e.Key).ToList();
        Assert.DoesNotContain("gimmick.json", names);
        Assert.DoesNotContain("springs.json", names);
        Assert.DoesNotContain("constraints.json", names);
        Assert.DoesNotContain("motions.json", names);
    }

    [Fact]
    public void StopsBeforeWritingWhenTheCheckFails()
    {
        var message = Assert.Throws<KeshinWriteException>(() => KeshinWriter.Write(TestAvatars.TwoBone())).Message;
        Assert.Contains("Humanoid の必須の骨 hips がありません", message);
    }

    [Fact]
    public void OverLimitsAreCollectedInsteadOfStopping()
    {
        var limits = new KeshinLimits { MaxTriangles = 1, MaxManifestBytes = 16, MaxFileBytes = 64 };
        var over = new List<string>();
        var file = KeshinWriter.Write(TestAvatars.Full(), limits, overLimits: over);
        Assert.NotEmpty(file);
        Assert.Contains(over, o => o.StartsWith("ポリゴンが多すぎます（2 枚。1 枚まで）"));
        Assert.Contains(over, o => o.StartsWith("manifest.json が大きすぎます"));
        Assert.Contains(over, o => o.StartsWith("ファイルが大きすぎます"));
        // 決まりに合わないものは、上限超えを許しても止める
        var broken = TestAvatars.Full();
        broken.Nodes[6].Name = "";
        var message = Assert.Throws<KeshinWriteException>(() => KeshinWriter.Write(broken, limits, overLimits: new List<string>())).Message;
        Assert.Contains("ノード 6 番の名前が空です", message);
        Assert.DoesNotContain("ポリゴン", message);
        // 上限超えと問題は分けて返す
        var (problems, overLimits) = KeshinValidator.Inspect(broken, limits);
        Assert.Equal(new[] { "ノード 6 番の名前が空です" }, problems);
        Assert.Contains(overLimits, o => o.StartsWith("ポリゴンが多すぎます"));
    }

    [Fact]
    public void ChecksTheSizeOfEachFileAndOfTheWhole()
    {
        string Fails(KeshinLimits limits) => Assert.Throws<KeshinWriteException>(() => KeshinWriter.Write(TestAvatars.Full(), limits)).Message;
        Assert.StartsWith("manifest.json が大きすぎます（", Fails(new KeshinLimits { MaxManifestBytes = 16 }));
        Assert.StartsWith("gimmick.json が大きすぎます（", Fails(new KeshinLimits { MaxGimmickBytes = 16 }));
        Assert.StartsWith("springs.json が大きすぎます（", Fails(new KeshinLimits { MaxSpringsBytes = 16 }));
        Assert.StartsWith("constraints.json が大きすぎます（", Fails(new KeshinLimits { MaxConstraintsBytes = 16 }));
        Assert.StartsWith("motions.json が大きすぎます（", Fails(new KeshinLimits { MaxMotionsBytes = 16 }));
        Assert.StartsWith("model.glb が大きすぎます（", Fails(new KeshinLimits { MaxModelBytes = 16 }));
        Assert.StartsWith("展開した大きさが上限を超えています（", Fails(new KeshinLimits { MaxExtractedBytes = 1024 }));
        Assert.StartsWith("ファイルが大きすぎます（", Fails(new KeshinLimits { MaxFileBytes = 64 }));
    }

    [Fact]
    public void CheckOrderRejectsNamesOutsideTheTableAndWrongOrder()
    {
        string Fails(params string[] names) => Assert.Throws<KeshinWriteException>(() =>
            KeshinWriter.CheckOrder(names.Select(n => new KeyValuePair<string, byte[]>(n, Array.Empty<byte>())).ToList())).Message;
        Assert.Equal("textures/01.png は .keshin に入れられないファイルです", Fails("manifest.json", "textures/01.png"));
        Assert.Equal("notes.txt は .keshin に入れられないファイルです", Fails("manifest.json", "notes.txt"));
        Assert.Equal("icons/0.jpg は .keshin に入れられないファイルです", Fails("manifest.json", "icons/0.jpg"));
        Assert.Equal("先頭のファイルが manifest.json ではありません（model.glb）", Fails("model.glb", "manifest.json"));
        Assert.Equal("textures/0.jpg の並びが決まりと違います（textures/0.alpha.png の後ろに置けません）",
            Fails("manifest.json", "model.glb", "textures/0.alpha.png", "textures/0.jpg"));
        Assert.Equal("textures/0.jpg の並びが決まりと違います（textures/0.png の後ろに置けません）",
            Fails("manifest.json", "model.glb", "textures/0.png", "textures/0.jpg"));
        Assert.Equal("icons/0.png の並びが決まりと違います（icons/1.png の後ろに置けません）",
            Fails("manifest.json", "model.glb", "icons/1.png", "icons/0.png"));
        Assert.Equal("motions.json の並びが決まりと違います（textures/0.png の後ろに置けません）",
            Fails("manifest.json", "model.glb", "textures/0.png", "motions.json"));
    }
}
