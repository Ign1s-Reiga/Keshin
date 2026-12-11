using Keshin.Format.Model;

namespace Keshin.Format.Images
{
    /// <summary>展開した画像を `.keshin` の画像（PNG か、透明度の PNG を付けた JPEG）にする</summary>
    public static class ImageEncoder
    {
        public const int JpegQuality = 90;

        public static Image Encode(IImageCodec codec, RgbaImage image, ImageFormat format)
        {
            if (format == ImageFormat.Png) return new Image(ImageFormat.Png, codec.EncodePng(image), image.Width, image.Height);
            var alpha = image.HasAlpha ? codec.EncodeGrayPng(image.AlphaChannel(), image.Width, image.Height) : null;
            return new Image(ImageFormat.Jpeg, codec.EncodeJpeg(image, JpegQuality), image.Width, image.Height, alpha);
        }
    }
}
