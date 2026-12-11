using System;
using System.Collections.Generic;

namespace Keshin.Format.Images
{
    /// <summary>テクスチャを 1 辺の上限とメモリの予算に収める大きさを決める（設計書「CLI の読み込み」の画像の行）</summary>
    public static class ImageBudget
    {
        /// <summary>
        /// まず縦横比を保って 1 辺を <paramref name="maxSide"/> 以下にし、それでも RGBA で展開したメモリの合計が
        /// <paramref name="maxMemoryBytes"/> を超えれば、メモリのいちばん大きい画像（同じなら番号の小さいもの）から縦横を半分にしていく
        /// </summary>
        public static (int Width, int Height)[] Fit(IReadOnlyList<(int Width, int Height)> sizes, int maxSide, long maxMemoryBytes)
        {
            var result = new (int Width, int Height)[sizes.Count];
            long total = 0;
            for (var i = 0; i < sizes.Count; i++)
            {
                result[i] = FitSide(sizes[i], maxSide);
                total += Memory(result[i]);
            }
            while (total > maxMemoryBytes)
            {
                var largest = -1;
                long most = 0;
                for (var i = 0; i < result.Length; i++)
                {
                    var m = Memory(result[i]);
                    if (m > most)
                    {
                        most = m;
                        largest = i;
                    }
                }
                if (largest < 0 || (result[largest].Width == 1 && result[largest].Height == 1)) break;
                var (w, h) = result[largest];
                result[largest] = (Math.Max(1, w / 2), Math.Max(1, h / 2));
                total += Memory(result[largest]) - most;
            }
            return result;
        }

        private static long Memory((int Width, int Height) s) => (long)s.Width * s.Height * 4;

        private static (int Width, int Height) FitSide((int Width, int Height) s, int maxSide)
        {
            var side = Math.Max(s.Width, s.Height);
            if (side <= maxSide) return s;
            var scale = (double)maxSide / side;
            return (Math.Max(1, (int)Math.Round(s.Width * scale)), Math.Max(1, (int)Math.Round(s.Height * scale)));
        }
    }
}
