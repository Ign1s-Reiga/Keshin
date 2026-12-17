using System.Text.Json;

namespace Keshin.Cli;

/// <summary>
/// glTF の JSON を SharpGLTF を通さずに読む（VRM の拡張は SharpGLTF が読まないので、JSON から直接読む）。
/// glb（.glb・.vrm）は最初のかたまりの JSON を、それ以外はファイル全体を JSON として読む
/// </summary>
public static class GltfJson
{
    private const uint GlbMagic = 0x46546C67;
    private const uint JsonChunk = 0x4E4F534A;

    public static JsonDocument Read(string path)
    {
        byte[] bytes;
        try
        {
            bytes = File.ReadAllBytes(path);
        }
        catch (Exception e) when (e is IOException || e is UnauthorizedAccessException)
        {
            throw new ConvertException($"{path} を読めません: {e.Message}");
        }
        return Parse(bytes, path);
    }

    public static JsonDocument Parse(byte[] bytes, string what)
    {
        var start = 0;
        var length = bytes.Length;
        if (bytes.Length >= 12 && BitConverter.ToUInt32(bytes, 0) == GlbMagic)
        {
            if (bytes.Length < 20 || BitConverter.ToUInt32(bytes, 16) != JsonChunk) throw new ConvertException($"{what} の glb に JSON がありません");
            var chunk = BitConverter.ToUInt32(bytes, 12);
            if (chunk > bytes.Length - 20) throw new ConvertException($"{what} の glb の JSON の長さがファイルより長いです");
            start = 20;
            length = (int)chunk;
        }
        // UTF-8 の BOM は飛ばす
        if (length >= 3 && bytes[start] == 0xEF && bytes[start + 1] == 0xBB && bytes[start + 2] == 0xBF)
        {
            start += 3;
            length -= 3;
        }
        try
        {
            return JsonDocument.Parse(bytes.AsMemory(start, length));
        }
        catch (JsonException e)
        {
            throw new ConvertException($"{what} の glTF の JSON を読めません: {e.Message}");
        }
    }
}
