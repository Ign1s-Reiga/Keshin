using System.IO.Compression;
using Keshin.Format.Images;
using SkiaSharp;

namespace Keshin.Format.Tests;

public class PngWriterTest
{
    [Fact]
    public void WritesAGrayscalePngThatDecodesToTheSamePixels()
    {
        var gray = new byte[] { 0, 64, 128, 255, 10, 20 };
        var png = PngWriter.Gray(gray, 3, 2);
        // 見出しの色の種類は 0（グレースケール）、1 画素 8 ビット
        Assert.Equal(new byte[] { 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A }, png[..8]);
        Assert.Equal("IHDR", System.Text.Encoding.ASCII.GetString(png, 12, 4));
        Assert.Equal(8, png[24]);
        Assert.Equal(0, png[25]);
        using var bitmap = SKBitmap.Decode(png);
        Assert.Equal(3, bitmap.Width);
        Assert.Equal(2, bitmap.Height);
        for (var y = 0; y < 2; y++)
        {
            for (var x = 0; x < 3; x++) Assert.Equal(gray[y * 3 + x], bitmap.GetPixel(x, y).Red);
        }
    }

    [Fact]
    public void TheDataIsAValidZlibStream()
    {
        var png = PngWriter.Gray(new byte[100 * 50], 100, 50);
        var length = (png[33] << 24) | (png[34] << 16) | (png[35] << 8) | png[36];
        Assert.Equal("IDAT", System.Text.Encoding.ASCII.GetString(png, 37, 4));
        using var z = new ZLibStream(new MemoryStream(png, 41, length), CompressionMode.Decompress);
        using var raw = new MemoryStream();
        z.CopyTo(raw);
        Assert.Equal(101 * 50, raw.Length);
    }

    [Fact]
    public void RejectsAWrongSize()
    {
        Assert.Throws<KeshinWriteException>(() => PngWriter.Gray(new byte[5], 3, 2));
    }
}
