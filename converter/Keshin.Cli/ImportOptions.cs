using System.Text.Json;
using Keshin.Format.Import;

namespace Keshin.Cli;

/// <summary>読み込みで使う、ファイルの外から渡す情報</summary>
public sealed class ImportOptions
{
    /// <summary>表示名。null なら VRM の名前、それも無ければ <see cref="FallbackName"/></summary>
    public string? Name { get; set; }

    /// <summary>表示名が決まらないときの名前（入力のファイル名）</summary>
    public string FallbackName { get; set; } = "";

    /// <summary>作者。null なら VRM の作者、それも無ければ空</summary>
    public string? Author { get; set; }

    /// <summary>元アバターの利用規約を確認したと申告したか</summary>
    public bool LicenseConfirmed { get; set; }

    /// <summary>基準身長（m）。null なら初期姿勢でのメッシュの高さ</summary>
    public float? Height { get; set; }

    /// <summary>Humanoid の骨の名前（`hips` など）からノードの名前への対応。並びはファイルのとおり。null なら VRM の骨の対応を使う</summary>
    public List<KeyValuePair<string, string>>? Humanoid { get; set; }

    /// <summary>Unity の書き出しスクリプトが書いた揺れもの（springs-unity.json）。null なら揺れものを入れない</summary>
    public UnitySprings.Source? Springs { get; set; }

    /// <summary>Unity の書き出しスクリプトが書いたコンストレイント（constraints-unity.json）。null ならコンストレイントを入れない</summary>
    public UnityConstraints.Source? Constraints { get; set; }

    /// <summary>対応表の JSON（`{"hips": "ノードの名前", ...}`）を読む</summary>
    public static List<KeyValuePair<string, string>> ReadHumanoidMap(string path)
    {
        JsonDocument doc;
        try
        {
            doc = JsonDocument.Parse(File.ReadAllBytes(path));
        }
        catch (Exception e) when (e is IOException || e is UnauthorizedAccessException || e is JsonException)
        {
            throw new ConvertException($"Humanoid の対応表 {path} を読めません: {e.Message}");
        }
        using (doc)
        {
            if (doc.RootElement.ValueKind != JsonValueKind.Object) throw new ConvertException($"Humanoid の対応表 {path} はオブジェクト（{{\"hips\": \"ノードの名前\", ...}}）にします");
            var map = new List<KeyValuePair<string, string>>();
            var seen = new HashSet<string>(StringComparer.Ordinal);
            foreach (var p in doc.RootElement.EnumerateObject())
            {
                if (!seen.Add(p.Name)) throw new ConvertException($"Humanoid の対応表に {p.Name} が 2 回あります");
                if (p.Value.ValueKind != JsonValueKind.String) throw new ConvertException($"Humanoid の対応表の {p.Name} の値はノードの名前（文字列）にします");
                map.Add(new KeyValuePair<string, string>(p.Name, p.Value.GetString()!));
            }
            return map;
        }
    }
}
