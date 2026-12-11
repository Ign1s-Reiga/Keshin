using System.Formats.Tar;
using System.IO.Compression;
using System.Text;
using Keshin.Format.Writing;

namespace Keshin.Format.Tests;

public class KeshinArchiveWriterTest
{
    private static readonly List<KeyValuePair<string, byte[]>> Entries = new()
    {
        new("manifest.json", Encoding.UTF8.GetBytes("{\"format\":\"keshin\"}")),
        new("model.glb", Enumerable.Range(0, 1300).Select(i => (byte)(i * 7)).ToArray()),
        new("textures/0.png", new byte[512]),
    };

    [Fact]
    public void Crc32MatchesTheStandardCheckValue()
    {
        Assert.Equal(0xCBF43926u, Crc32.Compute(Encoding.ASCII.GetBytes("123456789")));
    }

    [Fact]
    public void GzipHasTheFixedHeaderAndTrailer()
    {
        var file = KeshinArchiveWriter.Write(Entries);
        Assert.Equal(new byte[] { 0x1F, 0x8B, 0x08, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0xFF }, file.Take(10).ToArray());
        var tar = KeshinArchiveWriter.Tar(Entries);
        using var gz = new GZipStream(new MemoryStream(file), CompressionMode.Decompress);
        using var raw = new MemoryStream();
        gz.CopyTo(raw);
        Assert.Equal(tar, raw.ToArray());
        Assert.Equal(Crc32.Compute(tar), BitConverter.ToUInt32(file, file.Length - 8));
        Assert.Equal((uint)tar.Length, BitConverter.ToUInt32(file, file.Length - 4));
    }

    [Fact]
    public void TarFollowsTheSpec()
    {
        var tar = KeshinArchiveWriter.Tar(Entries);
        Assert.Equal(0, tar.Length % 512);
        Assert.All(tar.Skip(tar.Length - 1024), b => Assert.Equal(0, b));
        // .NET の tar の読み取りで、検査値・種類・名前・中身が読める
        using var reader = new TarReader(new MemoryStream(tar));
        foreach (var expected in Entries)
        {
            var entry = reader.GetNextEntry(copyData: true)!;
            Assert.Equal(TarEntryType.RegularFile, entry.EntryType);
            Assert.Equal(TarEntryFormat.Ustar, entry.Format);
            Assert.Equal(expected.Key, entry.Name);
            using var data = new MemoryStream();
            entry.DataStream?.CopyTo(data);
            Assert.Equal(expected.Value, data.ToArray());
        }
        Assert.Null(reader.GetNextEntry());
        // 見出しの欄は仕様の表のとおり
        var h = KeshinArchiveWriter.Header("model.glb", 1300);
        string Field(int at, int len) => Encoding.ASCII.GetString(h, at, len);
        Assert.Equal("0000644\0", Field(100, 8));
        Assert.Equal("00000002424\0", Field(124, 12));
        Assert.Equal("00000000000\0", Field(136, 12));
        Assert.Equal("0", Field(156, 1));
        Assert.Equal("ustar\0", Field(257, 6));
        Assert.Equal("00", Field(263, 2));
        Assert.Equal("\0 ", Field(154, 2));
        Assert.All(h.Skip(345).Take(155), b => Assert.Equal(0, b));
    }

    [Theory]
    [InlineData("Model.glb")]
    [InlineData("../a.json")]
    [InlineData("a//b.png")]
    [InlineData("textures/")]
    [InlineData("a b.json")]
    [InlineData("")]
    public void RejectsBadNames(string name)
    {
        Assert.Throws<KeshinWriteException>(() => KeshinArchiveWriter.Tar(new List<KeyValuePair<string, byte[]>> { new(name, new byte[1]) }));
    }

    [Fact]
    public void RejectsDuplicateNames()
    {
        var twice = new List<KeyValuePair<string, byte[]>> { new("a.json", new byte[1]), new("a.json", new byte[1]) };
        Assert.Throws<KeshinWriteException>(() => KeshinArchiveWriter.Tar(twice));
    }
}
