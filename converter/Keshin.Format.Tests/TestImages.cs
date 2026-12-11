using Keshin.Format.Writing;

namespace Keshin.Format.Tests;

/// <summary>
/// テスト用の小さな画像。見本のファイル（samples/）にも入るので、.NET の版で中身が変わらないように
/// 圧縮はせず、zlib の「圧縮なし」のブロックで書く。
/// </summary>
internal static class TestImages
{
    /// <summary>4×2 の JPEG（Pillow で作ったもの）</summary>
    public static readonly byte[] Jpeg4x2 = Convert.FromBase64String("/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAAYEBQYFBAYGBQYHBwYIChAKCgkJChQODwwQFxQYGBcUFhYaHSUfGhsjHBYWICwgIyYnKSopGR8tMC0oMCUoKSj/2wBDAQcHBwoIChMKChMoGhYaKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCgoKCj/wAARCAACAAQDASIAAhEBAxEB/8QAHwAAAQUBAQEBAQEAAAAAAAAAAAECAwQFBgcICQoL/8QAtRAAAgEDAwIEAwUFBAQAAAF9AQIDAAQRBRIhMUEGE1FhByJxFDKBkaEII0KxwRVS0fAkM2JyggkKFhcYGRolJicoKSo0NTY3ODk6Q0RFRkdISUpTVFVWV1hZWmNkZWZnaGlqc3R1dnd4eXqDhIWGh4iJipKTlJWWl5iZmqKjpKWmp6ipqrKztLW2t7i5usLDxMXGx8jJytLT1NXW19jZ2uHi4+Tl5ufo6erx8vP09fb3+Pn6/8QAHwEAAwEBAQEBAQEBAQAAAAAAAAECAwQFBgcICQoL/8QAtREAAgECBAQDBAcFBAQAAQJ3AAECAxEEBSExBhJBUQdhcRMiMoEIFEKRobHBCSMzUvAVYnLRChYkNOEl8RcYGRomJygpKjU2Nzg5OkNERUZHSElKU1RVVldYWVpjZGVmZ2hpanN0dXZ3eHl6goOEhYaHiImKkpOUlZaXmJmaoqOkpaanqKmqsrO0tba3uLm6wsPExcbHyMnK0tPU1dbX2Nna4uPk5ebn6Onq8vP09fb3+Pn6/9oADAMBAAIRAxEAPwCKiiivjz74/9k=");

    /// <summary>本物の PNG（8 bit）。<paramref name="colorType"/> は 0（グレースケール）・2（RGB）・6（RGBA）</summary>
    public static byte[] Png(int width, int height, int colorType = 6)
    {
        var channels = colorType switch
        {
            0 => 1,
            2 => 3,
            6 => 4,
            _ => throw new ArgumentOutOfRangeException(nameof(colorType)),
        };
        var raw = new MemoryStream();
        for (var y = 0; y < height; y++)
        {
            raw.WriteByte(0);
            for (var x = 0; x < width; x++)
            {
                for (var c = 0; c < channels; c++) raw.WriteByte((byte)(x * 40 + y * 20 + c * 60));
            }
        }
        var o = new MemoryStream();
        o.Write(new byte[] { 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A });
        var ihdr = new byte[13];
        BigEndian(ihdr, 0, width);
        BigEndian(ihdr, 4, height);
        ihdr[8] = 8;
        ihdr[9] = (byte)colorType;
        Chunk(o, "IHDR", ihdr);
        Chunk(o, "IDAT", ZlibStored(raw.ToArray()));
        Chunk(o, "IEND", Array.Empty<byte>());
        return o.ToArray();
    }

    /// <summary>見出し（SOF0）だけの JPEG。検査も読み込みも見出しから大きさを読むだけなので、これで足りる（Kotlin の TestKeshin と同じ）</summary>
    public static byte[] FakeJpeg(int width, int height) => new byte[]
    {
        0xFF, 0xD8,
        0xFF, 0xC0, 0, 17, 8, (byte)(height >> 8), (byte)height, (byte)(width >> 8), (byte)width,
        3, 1, 0x22, 0, 2, 0x11, 1, 3, 0x11, 1,
        0xFF, 0xD9,
    };

    /// <summary>zlib（RFC 1950）で、Deflate の「圧縮なし」のブロックだけを使って包む</summary>
    private static byte[] ZlibStored(byte[] data)
    {
        var o = new MemoryStream();
        o.WriteByte(0x78);
        o.WriteByte(0x01);
        var pos = 0;
        do
        {
            var len = Math.Min(65535, data.Length - pos);
            var last = pos + len >= data.Length;
            o.WriteByte((byte)(last ? 1 : 0));
            o.WriteByte((byte)len);
            o.WriteByte((byte)(len >> 8));
            o.WriteByte((byte)~len);
            o.WriteByte((byte)(~len >> 8));
            o.Write(data, pos, len);
            pos += len;
        }
        while (pos < data.Length);
        uint a = 1, b = 0;
        foreach (var x in data)
        {
            a = (a + x) % 65521;
            b = (b + a) % 65521;
        }
        var adler = new byte[4];
        BigEndian(adler, 0, (int)((b << 16) | a));
        o.Write(adler);
        return o.ToArray();
    }

    private static void Chunk(Stream o, string type, byte[] data)
    {
        var head = new byte[4];
        BigEndian(head, 0, data.Length);
        o.Write(head);
        var body = System.Text.Encoding.ASCII.GetBytes(type).Concat(data).ToArray();
        o.Write(body);
        var crc = new byte[4];
        BigEndian(crc, 0, (int)Crc32.Compute(body));
        o.Write(crc);
    }

    private static void BigEndian(byte[] b, int at, int v)
    {
        b[at] = (byte)(v >> 24);
        b[at + 1] = (byte)(v >> 16);
        b[at + 2] = (byte)(v >> 8);
        b[at + 3] = (byte)v;
    }
}
