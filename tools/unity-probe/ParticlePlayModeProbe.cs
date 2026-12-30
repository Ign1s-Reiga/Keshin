#nullable enable
using System;
using System.IO;
using UnityEditor;

// パーティクルの、物体の出し入れのときの動きを、プレイモードで確かめる（tools/unity-probe/README.md）。
// Run でプレイモードに入り、入ったら ParticlePlayModeRunner に実際のフレームで試させる。終わったら Unity を閉じる
[InitializeOnLoad]
public static class ParticlePlayModeProbe
{
    private const string Key = "KeshinParticlePlayModeOut";

    static ParticlePlayModeProbe()
    {
        var dir = SessionState.GetString(Key, "");
        if (dir.Length == 0) return;
        // 止まったままにならないよう、プレイモードに入ってから 60 秒で閉じる
        var since = EditorApplication.timeSinceStartup;
        EditorApplication.update += () =>
        {
            if (EditorApplication.timeSinceStartup - since > 60) EditorApplication.Exit(1);
        };
        EditorApplication.playModeStateChanged += s =>
        {
            UnityEngine.Debug.Log($"[probe] play mode state {s}");
            if (s != PlayModeStateChange.EnteredPlayMode) return;
            SessionState.EraseString(Key);
            var runner = new UnityEngine.GameObject("runner").AddComponent<ParticlePlayModeRunner>();
            runner.OutDir = dir;
            runner.Done = () => EditorApplication.Exit(0);
        };
    }

    public static void Run()
    {
        var args = Environment.GetCommandLineArgs();
        var i = Array.IndexOf(args, "-probeOut");
        var outDir = i >= 0 && i + 1 < args.Length ? args[i + 1] : Path.GetFullPath("ProbeResults");
        Directory.CreateDirectory(outDir);
        SessionState.SetString(Key, outDir);
        UnityEngine.Debug.Log("[probe] entering play mode");
        var since = EditorApplication.timeSinceStartup;
        EditorApplication.update += () =>
        {
            if (EditorApplication.timeSinceStartup - since > 90) EditorApplication.Exit(2);
        };
        EditorApplication.EnterPlaymode();
    }
}
