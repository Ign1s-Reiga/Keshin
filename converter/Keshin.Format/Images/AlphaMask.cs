using System;

namespace Keshin.Format.Images
{
    /// <summary>
    /// lilToon のアルファマスクの設定（設計書「lilToon の見た目に近づける」）。
    /// lilToon 2.4.1 の lil_common_frag.hlsl の OVERRIDE_ALPHAMASK と同じく、マスクの赤を「× <see cref="Scale"/> ＋ <see cref="Value"/>」で 0〜1 に収め、
    /// 透明度を置き換える（1）・掛ける（2）・足す（3）・引く（4）。透明度は、メインテクスチャの透明度に <see cref="ColorAlpha"/>（_Color の a）を掛けたもの
    /// </summary>
    public sealed class AlphaMaskSettings
    {
        public AlphaMaskSettings(int mode, float scale, float value, float colorAlpha)
        {
            if (mode < 1 || mode > 4) throw new ArgumentException($"アルファマスクの種類が不正です: {mode}");
            Mode = mode;
            Scale = scale;
            Value = value;
            ColorAlpha = colorAlpha;
        }

        /// <summary>1 置き換え、2 掛ける、3 足す、4 引く（_AlphaMaskMode）</summary>
        public int Mode { get; }

        /// <summary>_AlphaMaskScale</summary>
        public float Scale { get; }

        /// <summary>_AlphaMaskValue</summary>
        public float Value { get; }

        /// <summary>_Color の a。透明度に焼き込むので、マテリアルの基本の色の a は 1 にする</summary>
        public float ColorAlpha { get; }

        /// <summary>マスクの拡大（_AlphaMask_ST の xy）。マスクは、メインテクスチャの UV にこれを掛けて読む</summary>
        public float MaskScaleU { get; set; } = 1f;

        public float MaskScaleV { get; set; } = 1f;

        /// <summary>マスクのずらし（_AlphaMask_ST の zw）</summary>
        public float MaskOffsetU { get; set; }

        public float MaskOffsetV { get; set; }

        /// <summary>マスクが色のテクスチャ（sRGB）なら真。リニアの色空間のプロジェクトでは、シェーダーは sRGB を外した値を読む</summary>
        public bool MaskSrgb { get; set; }

        /// <summary>端で繰り返さない（メインテクスチャのサンプラーが Clamp）なら真。マスクもメインテクスチャのサンプラーで読む</summary>
        public bool Clamp { get; set; }
    }

    /// <summary>
    /// lilToon のアルファマスクを、メインテクスチャの透明度へ焼き込む。
    /// 大きさはメインテクスチャとマスクの大きいほう（メインテクスチャが 1×1 の白で、穴の形がマスクにだけある場合もある）。
    /// 大きさが変わるときは、どちらも画素の中心で双線形に読む（UV は Unity と同じく左下が原点）
    /// </summary>
    public static class AlphaMask
    {
        public static RgbaImage Bake(RgbaImage main, RgbaImage? mask, AlphaMaskSettings s)
        {
            var w = mask != null ? Math.Max(main.Width, mask.Width) : main.Width;
            var h = mask != null ? Math.Max(main.Height, mask.Height) : main.Height;
            var same = w == main.Width && h == main.Height;
            var red = mask != null ? Red(mask, s.MaskSrgb) : null;
            var output = new byte[w * h * 4];
            var color = new float[4];
            for (var y = 0; y < h; y++)
            {
                var v = 1f - (y + 0.5f) / h;
                for (var x = 0; x < w; x++)
                {
                    var u = (x + 0.5f) / w;
                    var o = (y * w + x) * 4;
                    if (same)
                    {
                        Buffer.BlockCopy(main.Pixels, o, output, o, 4);
                    }
                    else
                    {
                        Sample(main, u, v, s.Clamp, color);
                        for (var c = 0; c < 4; c++) output[o + c] = ToByte(color[c] / 255f);
                    }
                    var alpha = output[o + 3] / 255f * s.ColorAlpha;
                    var m = red != null ? Sample(red!, mask!.Width, mask.Height, u * s.MaskScaleU + s.MaskOffsetU, v * s.MaskScaleV + s.MaskOffsetV, s.Clamp) : 1f;
                    m = Clamp01(m * s.Scale + s.Value);
                    alpha = s.Mode switch
                    {
                        1 => m,
                        2 => alpha * m,
                        3 => alpha + m,
                        _ => alpha - m,
                    };
                    output[o + 3] = ToByte(alpha);
                }
            }
            return new RgbaImage(w, h, output);
        }

        /// <summary>赤だけを 0〜1 で取り出す。<paramref name="srgb"/> なら sRGB を外す（GPU が読むときと同じ）</summary>
        private static float[] Red(RgbaImage image, bool srgb)
        {
            var r = new float[image.Width * image.Height];
            for (var i = 0; i < r.Length; i++)
            {
                var c = image.Pixels[i * 4] / 255f;
                r[i] = srgb ? (c <= 0.04045f ? c / 12.92f : MathF.Pow((c + 0.055f) / 1.055f, 2.4f)) : c;
            }
            return r;
        }

        private static float Sample(float[] plane, int width, int height, float u, float v, bool clamp)
        {
            var px = u * width - 0.5f;
            var py = (1f - v) * height - 0.5f;
            var x0 = (int)MathF.Floor(px);
            var y0 = (int)MathF.Floor(py);
            var fx = px - x0;
            var fy = py - y0;
            float At(int x, int y) => plane[Index(y, height, clamp) * width + Index(x, width, clamp)];
            var top = At(x0, y0) + (At(x0 + 1, y0) - At(x0, y0)) * fx;
            var bottom = At(x0, y0 + 1) + (At(x0 + 1, y0 + 1) - At(x0, y0 + 1)) * fx;
            return top + (bottom - top) * fy;
        }

        private static void Sample(RgbaImage image, float u, float v, bool clamp, float[] output)
        {
            var px = u * image.Width - 0.5f;
            var py = (1f - v) * image.Height - 0.5f;
            var x0 = (int)MathF.Floor(px);
            var y0 = (int)MathF.Floor(py);
            var fx = px - x0;
            var fy = py - y0;
            var p = image.Pixels;
            int At(int x, int y) => (Index(y, image.Height, clamp) * image.Width + Index(x, image.Width, clamp)) * 4;
            int a = At(x0, y0), b = At(x0 + 1, y0), c = At(x0, y0 + 1), d = At(x0 + 1, y0 + 1);
            for (var i = 0; i < 4; i++)
            {
                var top = p[a + i] + (p[b + i] - p[a + i]) * fx;
                var bottom = p[c + i] + (p[d + i] - p[c + i]) * fx;
                output[i] = top + (bottom - top) * fy;
            }
        }

        private static int Index(int i, int size, bool clamp) => clamp ? Math.Min(Math.Max(i, 0), size - 1) : ((i % size) + size) % size;

        private static float Clamp01(float v) => v < 0f ? 0f : v > 1f ? 1f : v;

        private static byte ToByte(float v) => (byte)MathF.Round(Clamp01(v) * 255f);
    }
}
