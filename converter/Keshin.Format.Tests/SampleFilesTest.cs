using System.IO.Compression;
using Keshin.Format.Model;
using Keshin.Format.Writing;

namespace Keshin.Format.Tests;

/// <summary>
/// 見本のファイル（リポジトリの samples/）。Kotlin の SampleFilesTest がこれを読み、両側がそろっていることを確かめる。
/// 見本はここで作る。環境変数 KESHIN_WRITE_SAMPLES=1 を付けて走らせると書き直し、
/// 付けなければ、今の書き出しと見本を展開した tar で比べる（Deflate の結果は版で変わりうるので比べない）。
/// </summary>
public class SampleFilesTest
{
    public static TheoryData<string> Names => new() { "minimal", "full" };

    private static Avatar Build(string name) => name switch
    {
        "minimal" => TestAvatars.Minimal(),
        "full" => TestAvatars.Sample(),
        _ => throw new ArgumentException(name),
    };

    [Theory]
    [MemberData(nameof(Names))]
    public void SampleFileIsUpToDate(string name)
    {
        var path = Path.Combine(RepositoryRoot(), "samples", name + ".keshin");
        var avatar = Build(name);
        if (Environment.GetEnvironmentVariable("KESHIN_WRITE_SAMPLES") == "1")
        {
            Directory.CreateDirectory(Path.GetDirectoryName(path)!);
            File.WriteAllBytes(path, KeshinWriter.Write(avatar));
        }
        Assert.True(File.Exists(path), $"{path} がありません。KESHIN_WRITE_SAMPLES=1 を付けて走らせると作ります");
        var expected = KeshinArchiveWriter.Tar(KeshinWriter.Entries(avatar));
        Assert.Equal(expected, Gunzip(File.ReadAllBytes(path)));
    }

    private static byte[] Gunzip(byte[] file)
    {
        using var gz = new GZipStream(new MemoryStream(file), CompressionMode.Decompress);
        using var raw = new MemoryStream();
        gz.CopyTo(raw);
        return raw.ToArray();
    }

    /// <summary>settings.gradle.kts のあるフォルダ</summary>
    private static string RepositoryRoot()
    {
        for (var dir = new DirectoryInfo(AppContext.BaseDirectory); dir != null; dir = dir.Parent)
        {
            if (File.Exists(Path.Combine(dir.FullName, "settings.gradle.kts"))) return dir.FullName;
        }
        throw new InvalidOperationException("リポジトリのフォルダが見つかりません");
    }
}
