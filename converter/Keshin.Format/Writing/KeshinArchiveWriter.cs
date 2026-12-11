using System;
using System.Collections.Generic;
using System.IO;
using System.IO.Compression;
using System.Text;

namespace Keshin.Format.Writing
{
    /// <summary>
    /// `.keshin` の入れ物（gzip で圧縮した ustar の tar）を書く（設計書「入れ物（gzip と tar）」）。
    /// 見出しは仕様の表のとおりに固定し、同じ中身から同じ tar ができるようにする。
    /// ファイルの並びは呼ぶ側が仕様の順にそろえる。
    /// </summary>
    public static class KeshinArchiveWriter
    {
        private static readonly byte[] GzipHeader = { 0x1F, 0x8B, 0x08, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0xFF };

        public static byte[] Write(IReadOnlyList<KeyValuePair<string, byte[]>> entries, CompressionLevel level = CompressionLevel.Optimal) =>
            Gzip(Tar(entries), level);

        /// <summary>gzip のメンバー 1 つ。見出しと末尾は自分で書き、本体だけ Deflate で作る</summary>
        public static byte[] Gzip(byte[] raw, CompressionLevel level = CompressionLevel.Optimal)
        {
            using var output = new MemoryStream();
            output.Write(GzipHeader, 0, GzipHeader.Length);
            using (var deflate = new DeflateStream(output, level, leaveOpen: true))
            {
                deflate.Write(raw, 0, raw.Length);
            }
            WriteUInt32(output, Crc32.Compute(raw));
            WriteUInt32(output, (uint)raw.Length);
            return output.ToArray();
        }

        public static byte[] Tar(IReadOnlyList<KeyValuePair<string, byte[]>> entries)
        {
            var names = new HashSet<string>(StringComparer.Ordinal);
            using var output = new MemoryStream();
            foreach (var entry in entries)
            {
                CheckName(entry.Key);
                if (!names.Add(entry.Key)) throw new KeshinWriteException($"{entry.Key} が 2 回あります");
                output.Write(Header(entry.Key, entry.Value.Length));
                output.Write(entry.Value);
                var pad = (512 - entry.Value.Length % 512) % 512;
                output.Write(new byte[pad]);
            }
            output.Write(new byte[1024]);
            return output.ToArray();
        }

        /// <summary>ustar の見出し 512 バイト。検査値は欄を空白 8 つとして数えた和を、8 進 6 桁・NUL・空白で書く</summary>
        public static byte[] Header(string name, int size)
        {
            var h = new byte[512];
            Put(h, 0, name);
            Put(h, 100, "0000644\0");
            Put(h, 108, "0000000\0");
            Put(h, 116, "0000000\0");
            Put(h, 124, Convert.ToString(size, 8).PadLeft(11, '0') + "\0");
            Put(h, 136, "00000000000\0");
            h[156] = (byte)'0';
            Put(h, 257, "ustar\0");
            Put(h, 263, "00");
            Put(h, 329, "0000000\0");
            Put(h, 337, "0000000\0");
            for (var i = 148; i < 156; i++) h[i] = 0x20;
            var sum = 0;
            foreach (var b in h) sum += b;
            Put(h, 148, Convert.ToString(sum, 8).PadLeft(6, '0') + "\0 ");
            return h;
        }

        /// <summary>名前に使える文字（ASCII の小文字・数字・`.`・`_`・`-` と区切りの `/`）と形を確かめる</summary>
        public static void CheckName(string name)
        {
            if (name.Length == 0 || name.Length > 100) throw new KeshinWriteException($"tar の名前の長さが不正です: {name}");
            foreach (var c in name)
            {
                var ok = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '.' || c == '_' || c == '-' || c == '/';
                if (!ok) throw new KeshinWriteException($"tar の名前に使えない文字があります: {name}");
            }
            foreach (var segment in name.Split('/'))
            {
                if (segment.Length == 0 || segment == "." || segment == "..") throw new KeshinWriteException($"tar の名前の形が不正です: {name}");
            }
        }

        private static void Put(byte[] h, int at, string s)
        {
            var bytes = Encoding.ASCII.GetBytes(s);
            Array.Copy(bytes, 0, h, at, bytes.Length);
        }

        private static void WriteUInt32(Stream s, uint v)
        {
            s.WriteByte((byte)v);
            s.WriteByte((byte)(v >> 8));
            s.WriteByte((byte)(v >> 16));
            s.WriteByte((byte)(v >> 24));
        }
    }
}
