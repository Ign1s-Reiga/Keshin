using System;
using System.IO;
using System.Text;
using UniGLTF;
using UnityEditor;
using UnityEngine;

/// <summary>
/// アバターのプレハブを、Keshin の CLI に渡すファイルに書き出す。
/// <list type="bullet">
/// <item>avatar.glb（UniGLTF で X を反転して右手系にしたもの）</item>
/// <item>humanoid.json（Humanoid の骨の名前から、根からの道筋への対応表）</item>
/// <item>springs-unity.json（PhysBone とそのコライダー。<see cref="KeshinSpringsExport"/>）</item>
/// <item>constraints-unity.json（Unity のコンストレイント。<see cref="KeshinConstraintsExport"/>）</item>
/// </list>
/// Unity -batchmode -quit -executeMethod KeshinGlbExport.Export -keshinPrefab &lt;Assets/...prefab&gt; -keshinOut &lt;フォルダ&gt;
/// 揺れものとコンストレイントだけを書き直すときは KeshinGlbExport.ExportSprings。
/// UniGLTF（VRM の Unity パッケージ）が入ったプロジェクトに、このフォルダをそのまま置いて使う。
/// </summary>
public static class KeshinGlbExport
{
    public static void Export() => Run(true);

    public static void ExportSprings() => Run(false);

    private static void Run(bool everything)
    {
        var args = Environment.GetCommandLineArgs();
        string Arg(string name)
        {
            var i = Array.IndexOf(args, name);
            return i >= 0 && i + 1 < args.Length ? args[i + 1] : null;
        }
        var prefabPath = Arg("-keshinPrefab");
        var outDir = Arg("-keshinOut");
        if (prefabPath == null || outDir == null) throw new Exception("KESHIN: -keshinPrefab と -keshinOut を渡してください");
        var prefab = AssetDatabase.LoadAssetAtPath<GameObject>(prefabPath);
        if (prefab == null) throw new Exception("KESHIN: プレハブがありません: " + prefabPath);
        var go = (GameObject)PrefabUtility.InstantiatePrefab(prefab);
        try
        {
            Directory.CreateDirectory(outDir);
            var springs = Path.Combine(outDir, KeshinSpringsExport.FileName);
            var (springCount, colliderCount) = KeshinSpringsExport.Write(go, springs);
            Debug.Log($"KESHIN: 書き出しました {springs}（PhysBone {springCount} 個、コライダー {colliderCount} 個）");
            var constraints = Path.Combine(outDir, KeshinConstraintsExport.FileName);
            var (constraintCount, vrcCount) = KeshinConstraintsExport.Write(go, constraints);
            Debug.Log($"KESHIN: 書き出しました {constraints}（コンストレイント {constraintCount} 個）");
            if (vrcCount > 0) Debug.LogWarning($"KESHIN: VRChat Constraints {vrcCount} 個はまだ書き出しません");
            if (!everything) return;
            WriteHumanoid(go, Path.Combine(outDir, "humanoid.json"));
            WriteGlb(go, Path.Combine(outDir, "avatar.glb"));
        }
        finally
        {
            UnityEngine.Object.DestroyImmediate(go);
        }
    }

    /// <summary>
    /// Humanoid の骨の名前（VRM 1.0 と同じ）からノードへの対応。同じ名前の骨があるので、根からの道筋で書く。
    /// 親指だけは Unity と VRM で名前が 1 つずれる（Unity の Proximal・Intermediate・Distal が VRM の Metacarpal・Proximal・Distal）
    /// </summary>
    private static void WriteHumanoid(GameObject go, string path)
    {
        var animator = go.GetComponentInChildren<Animator>(true);
        var json = new StringBuilder("{");
        if (animator != null && animator.isHuman)
        {
            var first = true;
            foreach (HumanBodyBones bone in Enum.GetValues(typeof(HumanBodyBones)))
            {
                if (bone == HumanBodyBones.LastBone) continue;
                var t = animator.GetBoneTransform(bone);
                if (t == null) continue;
                var key = VrmName(bone);
                if (!first) json.Append(",\n");
                first = false;
                var bonePath = KeshinPaths.Of(t, go.transform) ?? t.name;
                json.Append("  \"").Append(key).Append("\": \"").Append(bonePath.Replace("\\", "\\\\").Replace("\"", "\\\"")).Append('"');
            }
        }
        else
        {
            Debug.LogWarning("KESHIN: Humanoid の Animator がありません");
        }
        json.Append("\n}\n");
        File.WriteAllText(path, json.ToString(), new UTF8Encoding(false));
    }

    /// <summary>Unity の Humanoid の骨の、VRM 1.0 での名前</summary>
    public static string VrmName(HumanBodyBones bone)
    {
        var key = bone.ToString();
        if (key.Contains("Thumb"))
        {
            key = key.Replace("ThumbProximal", "ThumbMetacarpal").Replace("ThumbIntermediate", "ThumbProximal");
        }
        return char.ToLowerInvariant(key[0]) + key.Substring(1);
    }

    /// <summary>Keshin はアバターが +Z を向く右手系なので、X を反転する</summary>
    private static void WriteGlb(GameObject go, string path)
    {
        var settings = new GltfExportSettings
        {
            InverseAxis = Axes.X,
            ExportVertexColor = true,
            ExportUvSecondary = true,
        };
        var data = new ExportingGltfData();
        using (var exporter = new gltfExporter(data, settings, textureSerializer: new EditorTextureSerializer()))
        {
            exporter.Prepare(go);
            exporter.Export();
        }
        File.WriteAllBytes(path, data.ToGlbBytes());
        Debug.Log("KESHIN: 書き出しました " + path);
    }
}
