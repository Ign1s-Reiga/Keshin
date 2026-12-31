using System.Text.Json;
using Keshin.Format.Import;

namespace Keshin.Cli;

/// <summary>
/// PhysBone・コライダー・コンストレイントを Unity の値のまま書いた springs-unity.json・constraints-unity.json（形は Unity アドオンの ComponentTrees が作る値の木と同じ）を読み、
/// 値の木にして Keshin.Format の <see cref="UnitySprings"/>・<see cref="UnityConstraints"/> に渡す
/// </summary>
public static class UnityJson
{
    public static UnitySprings.Source ReadSprings(string path) => ParseSprings(ReadFile(path, "揺れもの"), path);

    public static UnitySprings.Source ParseSprings(byte[] json, string what) => Import(() => UnitySprings.Parse(Tree(json, "揺れもの", what), what));

    public static UnityConstraints.Source ReadConstraints(string path) => ParseConstraints(ReadFile(path, "コンストレイント"), path);

    public static UnityConstraints.Source ParseConstraints(byte[] json, string what) => Import(() => UnityConstraints.Parse(Tree(json, "コンストレイント", what), what));

    private static T Import<T>(Func<T> read)
    {
        try
        {
            return read();
        }
        catch (ImportException e)
        {
            throw new ConvertException(e.Message);
        }
    }

    private static byte[] ReadFile(string path, string kind)
    {
        try
        {
            return File.ReadAllBytes(path);
        }
        catch (Exception e) when (e is IOException || e is UnauthorizedAccessException)
        {
            throw new ConvertException($"{kind}のファイル {path} を読めません: {e.Message}");
        }
    }

    /// <summary>JSON を値の木にする。いちばん外がオブジェクトでなければ空の辞書（format が無いことで止まる）</summary>
    private static IDictionary<string, object?> Tree(byte[] json, string kind, string what)
    {
        JsonDocument doc;
        try
        {
            doc = JsonDocument.Parse(json);
        }
        catch (JsonException e)
        {
            throw new ConvertException($"{kind}のファイル {what} を JSON として読めません: {e.Message}");
        }
        using (doc)
        {
            return Value(doc.RootElement) as IDictionary<string, object?> ?? new Dictionary<string, object?>();
        }
    }

    /// <summary>整数は long、それ以外の数は float（書き出しスクリプトは float を往復できる書き方で書く）</summary>
    private static object? Value(JsonElement e)
    {
        switch (e.ValueKind)
        {
            case JsonValueKind.Object:
                var o = new Dictionary<string, object?>();
                foreach (var p in e.EnumerateObject()) o[p.Name] = Value(p.Value);
                return o;
            case JsonValueKind.Array:
                var a = new List<object?>();
                foreach (var item in e.EnumerateArray()) a.Add(Value(item));
                return a;
            case JsonValueKind.String:
                return e.GetString();
            case JsonValueKind.Number:
                if (e.TryGetInt64(out var l)) return l;
                return e.GetSingle();
            case JsonValueKind.True:
                return true;
            case JsonValueKind.False:
                return false;
            default:
                return null;
        }
    }
}
