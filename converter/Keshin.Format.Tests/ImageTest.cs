using Keshin.Cli;
using Keshin.Format.Images;
using Keshin.Format.Model;
using Keshin.Format.Writing;

namespace Keshin.Format.Tests;

public class ImageTest
{
    [Fact]
    public void BudgetFitsTheSideFirstAndThenHalvesTheLargest()
    {
        Assert.Equal(new[] { (2048, 2048), (2048, 1024), (512, 256) },
            ImageBudget.Fit(new[] { (4096, 4096), (8192, 4096), (512, 256) }, 2048, long.MaxValue));
        // 2048×2048 が 20 枚で 320 MB。半分にするたびに 12 MB 減るので、前から 6 枚を縮めて 248 MB
        var fitted = ImageBudget.Fit(Enumerable.Repeat((2048, 2048), 20).ToList(), 2048, 256L * 1024 * 1024);
        Assert.Equal(Enumerable.Repeat((1024, 1024), 6).Concat(Enumerable.Repeat((2048, 2048), 14)), fitted);
    }

    [Fact]
    public void DownscaleAveragesByAreaWithoutBleedingTransparentColors()
    {
        // 赤と青の不透明な画素と、透明な緑の画素 2 つ。透明な緑は色に混ざらない
        var image = new RgbaImage(2, 2, new byte[] { 255, 0, 0, 255, 0, 0, 255, 255, 0, 255, 0, 0, 0, 255, 0, 0 });
        Assert.Equal(new byte[] { 128, 0, 128, 128 }, ImageResize.Downscale(image, 1, 1).Pixels);
        // 3 画素を 2 画素に: 1.5 画素ずつ覆う
        var gray = new RgbaImage(3, 1, new byte[] { 0, 0, 0, 255, 90, 90, 90, 255, 180, 180, 180, 255 });
        Assert.Equal(new byte[] { 30, 30, 30, 255, 150, 150, 150, 255 }, ImageResize.Downscale(gray, 2, 1).Pixels);
    }

    private static Avatar WithImage(Image image)
    {
        var a = new Avatar();
        a.Images.Add(image);
        return a;
    }

    [Fact]
    public void KeepsImagesThatNeedNoChange()
    {
        var png = new Image(ImageFormat.Png, TestImages.Png(4, 4), 4, 4);
        var a = WithImage(png);
        ImageProcessing.Apply(a, new SkiaImageCodec(), false, KeshinLimits.Default, new List<string>());
        Assert.Same(png, a.Images[0]);
    }

    [Fact]
    public void ShrinksImagesOverTheLimitIntoPng()
    {
        var a = WithImage(new Image(ImageFormat.Png, TestImages.Png(4, 4), 4, 4));
        var warnings = new List<string>();
        ImageProcessing.Apply(a, new SkiaImageCodec(), false, new KeshinLimits { MaxTextureSize = 2 }, warnings);
        var image = a.Images[0];
        Assert.Equal(ImageFormat.Png, image.Format);
        Assert.Equal((2, 2), ImageInfo.PngSize(image.Bytes));
        Assert.Equal((2, 2), (image.Width, image.Height));
        Assert.Equal("テクスチャ 1 枚を縮めました（0 番 4×4→2×2。展開すると 0.0 MB から 0.0 MB）", warnings.Single());
        // 書き出したものは展開でき、縮めた画素と同じになる
        var decoded = new SkiaImageCodec().Decode(image.Bytes)!;
        var expected = ImageResize.Downscale(new SkiaImageCodec().Decode(TestImages.Png(4, 4))!, 2, 2);
        Assert.Equal(expected.Pixels, decoded.Pixels);
    }

    [Fact]
    public void JpegKeepsTheAlphaAsAGrayscalePng()
    {
        var a = WithImage(new Image(ImageFormat.Png, TestImages.Png(4, 4), 4, 4));
        ImageProcessing.Apply(a, new SkiaImageCodec(), true, KeshinLimits.Default, new List<string>());
        var image = a.Images[0];
        Assert.Equal(ImageFormat.Jpeg, image.Format);
        Assert.Equal((4, 4), ImageInfo.JpegSize(image.Bytes));
        Assert.NotNull(image.Alpha);
        Assert.Equal(0, ImageInfo.PngColorType(image.Alpha!));
        Assert.Equal((4, 4), ImageInfo.PngSize(image.Alpha!));
        var alpha = new SkiaImageCodec().Decode(image.Alpha!)!;
        var source = new SkiaImageCodec().Decode(TestImages.Png(4, 4))!;
        // 透明度の画像の明るさは元の透明度
        Assert.Equal(source.AlphaChannel(), Enumerable.Range(0, 16).Select(i => alpha.Pixels[i * 4]).ToArray());
    }

    [Fact]
    public void OpaqueImagesGetNoAlphaImage()
    {
        var a = WithImage(new Image(ImageFormat.Png, TestImages.Png(4, 4, 2), 4, 4));
        ImageProcessing.Apply(a, new SkiaImageCodec(), true, KeshinLimits.Default, new List<string>());
        Assert.Equal(ImageFormat.Jpeg, a.Images[0].Format);
        Assert.Null(a.Images[0].Alpha);
    }
}
