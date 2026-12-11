using System;

namespace Keshin.Format.Images
{
    /// <summary>展開した画像。<see cref="Pixels"/> は透明度を掛けていない RGBA を左上から 1 行ずつ並べたもの</summary>
    public sealed class RgbaImage
    {
        public RgbaImage(int width, int height, byte[] pixels)
        {
            if (width < 1 || height < 1) throw new ArgumentException($"画像の大きさが不正です: {width}×{height}");
            if (pixels.Length != (long)width * height * 4) throw new ArgumentException("画素の数が大きさと合いません");
            Width = width;
            Height = height;
            Pixels = pixels;
        }

        public int Width { get; }
        public int Height { get; }
        public byte[] Pixels { get; }

        /// <summary>不透明でない画素があるか</summary>
        public bool HasAlpha
        {
            get
            {
                for (var i = 3; i < Pixels.Length; i += 4)
                {
                    if (Pixels[i] != 255) return true;
                }
                return false;
            }
        }

        /// <summary>透明度だけを 1 画素 1 バイトで取り出す（JPEG に付ける透明度の画像用）</summary>
        public byte[] AlphaChannel()
        {
            var a = new byte[Width * Height];
            for (var i = 0; i < a.Length; i++) a[i] = Pixels[i * 4 + 3];
            return a;
        }
    }
}
