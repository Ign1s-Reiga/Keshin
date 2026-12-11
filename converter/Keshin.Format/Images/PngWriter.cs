using System.IO;
using System.IO.Compression;
using Keshin.Format.Writing;

namespace Keshin.Format.Images
{
    /// <summary>
    /// 外部のライブラリを使わずに書く PNG。JPEG の透明度に使う、1 画素 1 バイトのグレースケール（色の種類 0）だけを書く。
    /// Unity の EncodeToPNG はグレースケールの PNG を書かないので、Unity アドオンはこれを使う
    /// </summary>
    public static class PngWriter
    {
        private static readonly byte[] Signature = { 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A };

        /// <summary>上の行から順に並べた <paramref name="gray"/>（幅 × 高さ バイト）を PNG にする</summary>
        public static byte[] Gray(byte[] gray, int width, int height)
        {
            if (width <= 0 || height <= 0 || gray.Length != width * height) throw new KeshinWriteException($"グレースケールの画像の大きさ {width}×{height} と画素の数 {gray.Length} が合いません");
            var raw = new byte[(width + 1) * height];
            for (var y = 0; y < height; y++)
            {
                // 行ごとのフィルターは 0（そのまま）
                System.Array.Copy(gray, y * width, raw, y * (width + 1) + 1, width);
            }
            using var png = new MemoryStream();
            png.Write(Signature, 0, Signature.Length);
            var header = new byte[13];
            BigEndian(header, 0, (uint)width);
            BigEndian(header, 4, (uint)height);
            header[8] = 8; // 1 画素 8 ビット
            header[9] = 0; // グレースケール
            Chunk(png, "IHDR", header);
            Chunk(png, "IDAT", Zlib(raw));
            Chunk(png, "IEND", new byte[0]);
            return png.ToArray();
        }

        /// <summary>zlib の枠（RFC 1950）に包んだ deflate</summary>
        private static byte[] Zlib(byte[] data)
        {
            using var output = new MemoryStream();
            output.WriteByte(0x78);
            output.WriteByte(0x9C);
            using (var deflate = new DeflateStream(output, CompressionLevel.Optimal, true)) deflate.Write(data, 0, data.Length);
            uint a = 1, b = 0;
            foreach (var d in data)
            {
                a = (a + d) % 65521;
                b = (b + a) % 65521;
            }
            var adler = new byte[4];
            BigEndian(adler, 0, (b << 16) | a);
            output.Write(adler, 0, 4);
            return output.ToArray();
        }

        private static void Chunk(Stream s, string type, byte[] data)
        {
            var head = new byte[8];
            BigEndian(head, 0, (uint)data.Length);
            for (var i = 0; i < 4; i++) head[4 + i] = (byte)type[i];
            s.Write(head, 0, 8);
            s.Write(data, 0, data.Length);
            var crcInput = new byte[4 + data.Length];
            System.Array.Copy(head, 4, crcInput, 0, 4);
            System.Array.Copy(data, 0, crcInput, 4, data.Length);
            var crc = new byte[4];
            BigEndian(crc, 0, Crc32.Compute(crcInput));
            s.Write(crc, 0, 4);
        }

        private static void BigEndian(byte[] b, int at, uint v)
        {
            b[at] = (byte)(v >> 24);
            b[at + 1] = (byte)(v >> 16);
            b[at + 2] = (byte)(v >> 8);
            b[at + 3] = (byte)v;
        }
    }
}
