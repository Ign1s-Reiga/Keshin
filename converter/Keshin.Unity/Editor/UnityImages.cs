using System;
using System.Globalization;
using Keshin.Format.Images;
using UnityEngine;
using Object = UnityEngine.Object;

namespace Keshin.Unity
{
    /// <summary>
    /// 画像 1 枚のもと。メインテクスチャをそのまま使うか、アルファマスクを焼き込む（<see cref="Keshin.Format.Images.AlphaMask"/>）。
    /// 焼き込むときは、メインテクスチャが無ければ 1×1 の白、マスクが無ければ白（lilToon の既定）を使う
    /// </summary>
    internal sealed class TextureSource
    {
        public TextureSource(Texture? main, Texture? mask = null, AlphaMaskSettings? alphaMask = null)
        {
            if (main == null && alphaMask == null) throw new ArgumentException("メインテクスチャもアルファマスクもありません");
            Main = main;
            Mask = alphaMask != null ? mask : null;
            AlphaMask = alphaMask;
        }

        public Texture? Main { get; }
        public Texture? Mask { get; }
        public AlphaMaskSettings? AlphaMask { get; }

        public string Name => AlphaMask == null ? Main!.name : (Main != null ? Main.name : "白") + "（アルファマスクを焼き込み）";

        public int Width => Math.Max(Main != null ? Main.width : 1, Mask != null ? Mask.width : 1);

        public int Height => Math.Max(Main != null ? Main.height : 1, Mask != null ? Mask.height : 1);

        /// <summary>同じ画像になるものを 1 枚にまとめるための鍵</summary>
        public string Key
        {
            get
            {
                var main = Main != null ? Main.GetInstanceID().ToString(CultureInfo.InvariantCulture) : "-";
                if (AlphaMask == null) return main;
                var s = AlphaMask;
                var mask = Mask != null ? Mask.GetInstanceID().ToString(CultureInfo.InvariantCulture) : "-";
                string F(float v) => v.ToString("R", CultureInfo.InvariantCulture);
                // 置き換え（1）は元の透明度も _Color の a も使わない
                var colorAlpha = s.Mode == 1 ? "-" : F(s.ColorAlpha);
                return $"{main}|{mask}|{s.Mode}|{F(s.Scale)}|{F(s.Value)}|{colorAlpha}|{F(s.MaskScaleU)}|{F(s.MaskScaleV)}|{F(s.MaskOffsetU)}|{F(s.MaskOffsetV)}|{s.MaskSrgb}|{s.Clamp}";
            }
        }

        public RgbaImage Read()
        {
            if (AlphaMask == null) return UnityImages.Read(Main!);
            var main = Main != null ? UnityImages.Read(Main) : new RgbaImage(1, 1, new byte[] { 255, 255, 255, 255 });
            var mask = Mask != null ? UnityImages.Read(Mask) : null;
            return Keshin.Format.Images.AlphaMask.Bake(main, mask, AlphaMask);
        }
    }

    /// <summary>画像の展開と書き出しを Unity の機能でする（Keshin.Format の差し替え口）。グレースケールの PNG は Keshin.Format の <see cref="PngWriter"/> で書く</summary>
    internal sealed class UnityImageCodec : IImageCodec
    {
        public RgbaImage? Decode(byte[] bytes)
        {
            var t = new Texture2D(2, 2, TextureFormat.RGBA32, false);
            try
            {
                return t.LoadImage(bytes) ? UnityImages.FromPixels(t.GetPixels32(), t.width, t.height) : null;
            }
            finally
            {
                Object.DestroyImmediate(t);
            }
        }

        public byte[] EncodePng(RgbaImage image) => Encode(image, t => t.EncodeToPNG());

        public byte[] EncodeJpeg(RgbaImage image, int quality) => Encode(image, t => t.EncodeToJPG(quality));

        public byte[] EncodeGrayPng(byte[] gray, int width, int height) => PngWriter.Gray(gray, width, height);

        private static byte[] Encode(RgbaImage image, Func<Texture2D, byte[]> encode)
        {
            var t = new Texture2D(image.Width, image.Height, TextureFormat.RGBA32, false);
            try
            {
                t.SetPixels32(UnityImages.ToPixels(image));
                t.Apply(false);
                return encode(t);
            }
            finally
            {
                Object.DestroyImmediate(t);
            }
        }
    }

    internal static class UnityImages
    {
        /// <summary>
        /// テクスチャの画素を読む。圧縮されていても読めるように、同じ大きさの描画先へ写してから読む。
        /// 色のテクスチャ（sRGB）は sRGB の描画先へ写すので、値は変わらない
        /// </summary>
        public static RgbaImage Read(Texture texture)
        {
            var w = texture.width;
            var h = texture.height;
            var linear = !texture.isDataSRGB;
            var rt = RenderTexture.GetTemporary(w, h, 0, RenderTextureFormat.ARGB32, linear ? RenderTextureReadWrite.Linear : RenderTextureReadWrite.sRGB);
            var previous = RenderTexture.active;
            var copy = new Texture2D(w, h, TextureFormat.RGBA32, false, linear);
            try
            {
                Graphics.Blit(texture, rt);
                RenderTexture.active = rt;
                copy.ReadPixels(new Rect(0, 0, w, h), 0, 0);
                copy.Apply(false);
                return FromPixels(copy.GetPixels32(), w, h);
            }
            finally
            {
                RenderTexture.active = previous;
                RenderTexture.ReleaseTemporary(rt);
                Object.DestroyImmediate(copy);
            }
        }

        /// <summary>Unity の画素（下の行から）を、上の行からの RGBA にする</summary>
        public static RgbaImage FromPixels(Color32[] pixels, int width, int height)
        {
            var bytes = new byte[width * height * 4];
            for (var y = 0; y < height; y++)
            {
                var src = (height - 1 - y) * width;
                var dst = y * width * 4;
                for (var x = 0; x < width; x++)
                {
                    var c = pixels[src + x];
                    bytes[dst + x * 4] = c.r;
                    bytes[dst + x * 4 + 1] = c.g;
                    bytes[dst + x * 4 + 2] = c.b;
                    bytes[dst + x * 4 + 3] = c.a;
                }
            }
            return new RgbaImage(width, height, bytes);
        }

        public static Color32[] ToPixels(RgbaImage image)
        {
            var w = image.Width;
            var h = image.Height;
            var p = image.Pixels;
            var pixels = new Color32[w * h];
            for (var y = 0; y < h; y++)
            {
                var src = y * w * 4;
                var dst = (h - 1 - y) * w;
                for (var x = 0; x < w; x++) pixels[dst + x] = new Color32(p[src + x * 4], p[src + x * 4 + 1], p[src + x * 4 + 2], p[src + x * 4 + 3]);
            }
            return pixels;
        }
    }
}
