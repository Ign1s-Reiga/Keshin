using System;

namespace Keshin.Format.Images
{
    /// <summary>
    /// 画像の縮小。縮めた 1 画素が覆う元の画素を、覆う面積の割合で平均する。
    /// 透明度を掛けた色で平均するので、透明な画素の色がにじまない（Kotlin の TextureScale と同じやり方）
    /// </summary>
    public static class ImageResize
    {
        public static RgbaImage Downscale(RgbaImage src, int width, int height)
        {
            if (width > src.Width || height > src.Height) throw new ArgumentException("縮小だけができます");
            if (width == src.Width && height == src.Height) return src;
            var columns = Spans(src.Width, width);
            // 元の行ごとに、重なる縮めた行とその割合
            var rowTargets = new System.Collections.Generic.List<(int Target, float Weight)>[src.Height];
            for (var y = 0; y < src.Height; y++) rowTargets[y] = new System.Collections.Generic.List<(int, float)>(2);
            var rows = Spans(src.Height, height);
            for (var t = 0; t < height; t++)
            {
                foreach (var (source, weight) in rows[t]) rowTargets[source].Add((t, weight));
            }
            var row = new float[width * 4];
            var sum = new float[(long)width * height * 4];
            var p = src.Pixels;
            for (var y = 0; y < src.Height; y++)
            {
                // 横に縮めた 1 行（透明度を掛けた色と透明度）
                Array.Clear(row, 0, row.Length);
                var line = y * src.Width * 4;
                for (var x = 0; x < width; x++)
                {
                    foreach (var (source, weight) in columns[x])
                    {
                        var i = line + source * 4;
                        var a = p[i + 3] * weight;
                        row[x * 4] += p[i] * a;
                        row[x * 4 + 1] += p[i + 1] * a;
                        row[x * 4 + 2] += p[i + 2] * a;
                        row[x * 4 + 3] += a;
                    }
                }
                // この行が重なる縮めた行へ、重なる割合で足す
                foreach (var (target, weight) in rowTargets[y])
                {
                    var o = (long)target * width * 4;
                    for (var k = 0; k < row.Length; k++) sum[o + k] += row[k] * weight;
                }
            }
            var pixels = new byte[(long)width * height * 4];
            for (long i = 0; i < pixels.Length; i += 4)
            {
                var a = sum[i + 3];
                if (a > 0f)
                {
                    pixels[i] = ToByte(sum[i] / a);
                    pixels[i + 1] = ToByte(sum[i + 1] / a);
                    pixels[i + 2] = ToByte(sum[i + 2] / a);
                }
                pixels[i + 3] = ToByte(a);
            }
            return new RgbaImage(width, height, pixels);
        }

        private static byte ToByte(float v) => (byte)Math.Max(0, Math.Min(255, (int)Math.Round(v)));

        /// <summary>縮めた画素ごとに、覆う元の画素とその割合（合計 1）</summary>
        private static (int Source, float Weight)[][] Spans(int from, int to)
        {
            var scale = (double)from / to;
            var spans = new (int, float)[to][];
            for (var t = 0; t < to; t++)
            {
                var start = t * scale;
                var end = (t + 1) * scale;
                var first = (int)Math.Floor(start);
                var last = Math.Min(from - 1, (int)Math.Ceiling(end) - 1);
                var list = new (int, float)[last - first + 1];
                for (var s = first; s <= last; s++)
                {
                    var overlap = Math.Min(end, s + 1) - Math.Max(start, s);
                    list[s - first] = (s, (float)(overlap / scale));
                }
                spans[t] = list;
            }
            return spans;
        }
    }
}
