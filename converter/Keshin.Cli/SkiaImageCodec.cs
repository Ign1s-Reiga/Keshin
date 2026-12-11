using System.Runtime.InteropServices;
using Keshin.Format.Images;
using SkiaSharp;

namespace Keshin.Cli;

/// <summary>SkiaSharp による画像の展開と書き出し</summary>
public sealed class SkiaImageCodec : IImageCodec
{
    public RgbaImage? Decode(byte[] bytes)
    {
        using var data = SKData.CreateCopy(bytes);
        using var codec = SKCodec.Create(data);
        if (codec == null) return null;
        var info = new SKImageInfo(codec.Info.Width, codec.Info.Height, SKColorType.Rgba8888, SKAlphaType.Unpremul);
        var pixels = new byte[info.BytesSize];
        var handle = GCHandle.Alloc(pixels, GCHandleType.Pinned);
        try
        {
            var result = codec.GetPixels(info, handle.AddrOfPinnedObject());
            if (result != SKCodecResult.Success && result != SKCodecResult.IncompleteInput) return null;
        }
        finally
        {
            handle.Free();
        }
        return new RgbaImage(info.Width, info.Height, pixels);
    }

    public byte[] EncodePng(RgbaImage image) =>
        Encode(image.Pixels, new SKImageInfo(image.Width, image.Height, SKColorType.Rgba8888, image.HasAlpha ? SKAlphaType.Unpremul : SKAlphaType.Opaque), SKEncodedImageFormat.Png, 100);

    public byte[] EncodeJpeg(RgbaImage image, int quality) =>
        Encode(image.Pixels, new SKImageInfo(image.Width, image.Height, SKColorType.Rgba8888, SKAlphaType.Opaque), SKEncodedImageFormat.Jpeg, quality);

    public byte[] EncodeGrayPng(byte[] gray, int width, int height) =>
        Encode(gray, new SKImageInfo(width, height, SKColorType.Gray8, SKAlphaType.Opaque), SKEncodedImageFormat.Png, 100);

    private static byte[] Encode(byte[] pixels, SKImageInfo info, SKEncodedImageFormat format, int quality)
    {
        using var image = SKImage.FromPixelCopy(info, pixels) ?? throw new ConvertException("画像を書き出せません（画素を読み込めません）");
        using var data = image.Encode(format, quality) ?? throw new ConvertException($"画像を {format} に書き出せません");
        return data.ToArray();
    }
}
