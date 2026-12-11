using Keshin.Format;

namespace Keshin.Cli;

/// <summary>glTF・VRM を `.keshin` に変換するコマンド</summary>
public static class Program
{
    public static int Main(string[] args)
    {
        Console.Error.WriteLine($"keshin（.keshin 形式の版 {KeshinFormat.Version}）");
        Console.Error.WriteLine("使い方: keshin <入力.glb|.gltf|.vrm> -o <出力.keshin>");
        Console.Error.WriteLine("変換はまだできません。");
        return 2;
    }
}
