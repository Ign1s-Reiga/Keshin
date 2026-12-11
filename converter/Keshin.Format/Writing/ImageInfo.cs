namespace Keshin.Format.Writing
{
    /// <summary>画像の見出しから大きさを読む。読む側（Kotlin の PngInfo・JpegInfo）と同じ読み方にする</summary>
    public static class ImageInfo
    {
        private static readonly byte[] PngSignature = { 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A };

        /// <summary>PNG の IHDR の幅と高さ。PNG でなければ null</summary>
        public static (int Width, int Height)? PngSize(byte[] png)
        {
            if (png.Length < 24) return null;
            for (var i = 0; i < 8; i++) if (png[i] != PngSignature[i]) return null;
            if (png[12] != (byte)'I' || png[13] != (byte)'H' || png[14] != (byte)'D' || png[15] != (byte)'R') return null;
            return (BigEndian(png, 16), BigEndian(png, 20));
        }

        /// <summary>IHDR の色の種類（0 はグレースケール、2 は RGB、3 はパレット、4 はグレースケールと透明度、6 は RGBA）</summary>
        public static int? PngColorType(byte[] png)
        {
            if (PngSize(png) == null || png.Length < 26) return null;
            return png[25];
        }

        /// <summary>JPEG の SOF の幅と高さ。JPEG でなければ null</summary>
        public static (int Width, int Height)? JpegSize(byte[] b)
        {
            if (b.Length < 4 || b[0] != 0xFF || b[1] != 0xD8) return null;
            var i = 2;
            while (i + 4 <= b.Length)
            {
                if (b[i] != 0xFF) return null;
                int marker = b[i + 1];
                if (marker == 0xFF)
                {
                    i++;
                    continue;
                }
                if (marker == 0xD8 || (marker >= 0xD0 && marker <= 0xD7) || marker == 0x01)
                {
                    i += 2;
                    continue;
                }
                if (marker == 0xD9 || marker == 0xDA) return null;
                var len = (b[i + 2] << 8) | b[i + 3];
                if (len < 2) return null;
                var isSof = marker >= 0xC0 && marker <= 0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC;
                if (isSof)
                {
                    if (i + 9 > b.Length) return null;
                    var h = (b[i + 5] << 8) | b[i + 6];
                    var w = (b[i + 7] << 8) | b[i + 8];
                    return w > 0 && h > 0 ? (w, h) : ((int, int)?)null;
                }
                i += 2 + len;
            }
            return null;
        }

        private static int BigEndian(byte[] b, int at) => (b[at] << 24) | (b[at + 1] << 16) | (b[at + 2] << 8) | b[at + 3];
    }
}
