using Keshin.Format.Images;

namespace Keshin.Format.Tests;

public class AlphaMaskTest
{
    [Fact]
    public void MultiplyUsesTheMaskRedWithoutSrgb()
    {
        var main = new RgbaImage(2, 1, new byte[] { 10, 20, 30, 255, 40, 50, 60, 200 });
        var mask = new RgbaImage(2, 1, new byte[] { 255, 0, 0, 255, 128, 0, 0, 255 });
        // sRGB の 128 はリニアで 0.2159。200/255 × 0.2159 × 255 = 43.2
        var baked = AlphaMask.Bake(main, mask, new AlphaMaskSettings(2, 1f, 0f, 1f) { MaskSrgb = true });
        Assert.Equal(new byte[] { 10, 20, 30, 255, 40, 50, 60, 43 }, baked.Pixels);
    }

    [Fact]
    public void ReplaceWithoutMaskUsesScaleAndValueOnly()
    {
        // マスクが無いと lilToon は白（1）を読む。置き換えなので、元の透明度も _Color の a も使わない
        var main = new RgbaImage(1, 1, new byte[] { 1, 2, 3, 0 });
        Assert.Equal(new byte[] { 1, 2, 3, 191 }, AlphaMask.Bake(main, null, new AlphaMaskSettings(1, 0.5f, 0.25f, 0.1f)).Pixels);
    }

    [Fact]
    public void AddAndSubtractClampAfterTheColorAlpha()
    {
        var main = new RgbaImage(1, 1, new byte[] { 0, 0, 0, 128 });
        var mask = new RgbaImage(1, 1, new byte[] { 51, 0, 0, 255 });
        // 透明度は 128/255 × 0.5 = 0.251、マスクは 0.2
        Assert.Equal(115, AlphaMask.Bake(main, mask, new AlphaMaskSettings(3, 1f, 0f, 0.5f)).Pixels[3]);
        Assert.Equal(13, AlphaMask.Bake(main, mask, new AlphaMaskSettings(4, 1f, 0f, 0.5f)).Pixels[3]);
        Assert.Equal(255, AlphaMask.Bake(main, mask, new AlphaMaskSettings(3, 1f, 1f, 0.5f)).Pixels[3]);
        Assert.Equal(0, AlphaMask.Bake(main, mask, new AlphaMaskSettings(4, 1f, 1f, 0.5f)).Pixels[3]);
    }

    [Fact]
    public void GrowsToTheMaskWhenTheMainTextureIsSmaller()
    {
        // 1×1 の白に、穴の形を持つ 4×2 のマスク
        var main = new RgbaImage(1, 1, new byte[] { 255, 255, 255, 255 });
        var reds = new byte[] { 0, 85, 170, 255, 255, 170, 85, 0 };
        var mask = new RgbaImage(4, 2, reds.SelectMany(r => new byte[] { r, 0, 0, 255 }).ToArray());
        var baked = AlphaMask.Bake(main, mask, new AlphaMaskSettings(2, 1f, 0f, 1f));
        Assert.Equal(4, baked.Width);
        Assert.Equal(2, baked.Height);
        Assert.Equal(reds.SelectMany(r => new byte[] { 255, 255, 255, r }).ToArray(), baked.Pixels);
    }

    [Fact]
    public void MaskOffsetWrapsLikeTheMainSampler()
    {
        var main = new RgbaImage(2, 1, new byte[] { 0, 0, 0, 255, 0, 0, 0, 255 });
        var mask = new RgbaImage(2, 1, new byte[] { 0, 0, 0, 255, 255, 0, 0, 255 });
        Assert.Equal(new byte[] { 0, 255 }, Alphas(AlphaMask.Bake(main, mask, new AlphaMaskSettings(1, 1f, 0f, 1f))));
        // 半分ずらすと、繰り返しでは入れ替わり、端で止めると右の画素のまま
        Assert.Equal(new byte[] { 255, 0 }, Alphas(AlphaMask.Bake(main, mask, new AlphaMaskSettings(1, 1f, 0f, 1f) { MaskOffsetU = 0.5f })));
        Assert.Equal(new byte[] { 255, 255 }, Alphas(AlphaMask.Bake(main, mask, new AlphaMaskSettings(1, 1f, 0f, 1f) { MaskOffsetU = 0.5f, Clamp = true })));
    }

    [Fact]
    public void RejectsUnknownModes()
    {
        Assert.Throws<ArgumentException>(() => new AlphaMaskSettings(0, 1f, 0f, 1f));
        Assert.Throws<ArgumentException>(() => new AlphaMaskSettings(5, 1f, 0f, 1f));
    }

    private static byte[] Alphas(RgbaImage image) => Enumerable.Range(0, image.Width * image.Height).Select(i => image.Pixels[i * 4 + 3]).ToArray();
}
