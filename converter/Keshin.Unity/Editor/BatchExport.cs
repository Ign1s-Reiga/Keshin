using System;
using System.Collections.Generic;
using System.IO;
using UnityEditor;
using UnityEngine;

namespace Keshin.Unity
{
    /// <summary>
    /// バッチモードの入口。
    /// Unity -batchmode -quit -projectPath &lt;プロジェクト&gt; -executeMethod Keshin.Unity.BatchExport.Run
    ///   -keshinPrefab &lt;Assets/...prefab&gt; -keshinOut &lt;出力.keshin&gt;
    ///   [-keshinName 名前] [-keshinAuthor 作者] [-keshinLicenseConfirmed] [-keshinHeight 1.5] [-keshinPng] [-keshinOverLimits]
    ///   [-keshinTextureMiB 256] [-keshinNoGimmick] [-keshinNoShaders]
    ///   [-keshinAutoMotions] [-keshinMotionsFrom Assets/...controller] [-keshinMotion walk=Assets/...anim]...
    /// -keshinAutoMotions で Base レイヤーから、-keshinMotionsFrom で指定したアニメーターから枠を埋め、
    /// -keshinMotion で枠ごとに差し替える（状態の名前は motions.json と同じ。パスを空にすると枠を空ける）。
    /// 画素を読むのに描画を使うので、-nographics は付けない
    /// </summary>
    public static class BatchExport
    {
        public static void Run()
        {
            try
            {
                Export(Environment.GetCommandLineArgs());
            }
            catch (Exception e)
            {
                Debug.LogError("KESHIN: 書き出せませんでした: " + e.Message + "\n" + e.StackTrace);
                EditorApplication.Exit(1);
            }
        }

        private static void Export(string[] args)
        {
            string? Arg(string name)
            {
                var i = Array.IndexOf(args, name);
                return i >= 0 && i + 1 < args.Length ? args[i + 1] : null;
            }
            bool Flag(string name) => Array.IndexOf(args, name) >= 0;

            var prefabPath = Arg("-keshinPrefab") ?? throw new ExportException("-keshinPrefab がありません");
            var output = Arg("-keshinOut") ?? throw new ExportException("-keshinOut がありません");
            var prefab = AssetDatabase.LoadAssetAtPath<GameObject>(prefabPath) ?? throw new ExportException($"プレハブ {prefabPath} が見つかりません");
            var settings = new ExportSettings
            {
                Name = Arg("-keshinName") ?? prefab.name,
                Author = Arg("-keshinAuthor") ?? "",
                LicenseConfirmed = Flag("-keshinLicenseConfirmed"),
                Png = Flag("-keshinPng"),
                AllowOverLimits = Flag("-keshinOverLimits"),
                Gimmick = !Flag("-keshinNoGimmick"),
                ConvertShaders = !Flag("-keshinNoShaders"),
            };
            if (Arg("-keshinHeight") is string h) settings.Height = float.Parse(h, System.Globalization.CultureInfo.InvariantCulture);
            if (Arg("-keshinTextureMiB") is string mib) settings.TextureMemoryMiB = int.Parse(mib, System.Globalization.CultureInfo.InvariantCulture);

            BaseLayerMotions.Found? found = null;
            if (Arg("-keshinMotionsFrom") is string from)
            {
                found = BaseLayerMotions.FromController(AssetDatabase.LoadAssetAtPath<RuntimeAnimatorController>(from) ?? throw new ExportException($"アニメーター {from} が見つかりません"));
            }
            else if (Flag("-keshinAutoMotions"))
            {
                found = BaseLayerMotions.Find(prefab);
            }
            if (found != null)
            {
                foreach (var note in found.Notes) Debug.Log("KESHIN: Base: " + note);
                for (var i = 0; i < MotionSlots.Count; i++)
                {
                    settings.Motions[i] = found.Clips[i];
                    if (found.Clips[i] != null) Debug.Log($"KESHIN: モーション {MotionSlots.Key(i)} = {found.Clips[i]!.name}（{found.From[i]}）");
                    else if (!string.IsNullOrEmpty(found.From[i])) Debug.Log($"KESHIN: モーション {MotionSlots.Key(i)} は空（{found.From[i]}）");
                }
            }
            for (var i = 0; i < args.Length - 1; i++)
            {
                if (args[i] != "-keshinMotion") continue;
                var pair = args[i + 1].Split(new[] { '=' }, 2);
                var slot = -1;
                for (var s = 0; s < MotionSlots.Count; s++) if (MotionSlots.Key(s) == pair[0]) slot = s;
                if (slot < 0 || pair.Length != 2) throw new ExportException($"-keshinMotion {args[i + 1]} は 状態=モーションのパス にします");
                settings.Motions[slot] = pair[1].Length == 0 ? null : AssetDatabase.LoadAssetAtPath<AnimationClip>(pair[1]) ?? throw new ExportException($"モーション {pair[1]} が見つかりません");
                Debug.Log($"KESHIN: モーション {pair[0]} = {pair[1]}");
            }

            var instance = (GameObject)PrefabUtility.InstantiatePrefab(prefab);
            try
            {
                var result = KeshinExporter.Export(instance, settings);
                File.WriteAllBytes(output, result.File);
                Debug.Log($"KESHIN: 書き出しました {output}（{result.File.Length} バイト、ポリゴン {result.Triangles}、頂点 {result.Vertices}、" +
                          $"ノード {result.Avatar.Nodes.Count}、マテリアル {result.Avatar.Materials.Count}（変換シェーダー {result.Avatar.Shaders.Materials.Count}）、テクスチャ {result.Avatar.Images.Count}、" +
                          $"揺れもの {result.Avatar.Springs.Springs.Count}、コンストレイント {result.Avatar.Constraints.Constraints.Count}、モーション {result.Avatar.Motions.Motions.Count}、" +
                          $"アイコン {result.Avatar.Icons.Count}、パラメーター {result.Avatar.Gimmick.Parameters.Count}、レイヤー {result.Avatar.Gimmick.Layers.Count}）");
                foreach (var w in result.Warnings) Debug.LogWarning("KESHIN: 注意: " + w);
                foreach (var o in result.OverLimits) Debug.LogWarning("KESHIN: 上限超え: " + o);
            }
            finally
            {
                UnityEngine.Object.DestroyImmediate(instance);
            }
        }
    }
}
