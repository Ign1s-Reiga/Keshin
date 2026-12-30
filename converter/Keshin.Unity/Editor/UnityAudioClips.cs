using System;
using System.IO;
using UnityEditor;
using UnityEngine;

namespace Keshin.Unity
{
    /// <summary>
    /// AudioClip のサンプルを読む。Unity は、読み込み方が Decompress On Load でないクリップの <see cref="AudioClip.GetData"/> に 0 を返すので、
    /// アセットのクリップは一時フォルダに写し、写したものの読み込み方を Decompress On Load・圧縮を PCM にして読み込み直してから読む（元のアセットは変えない）
    /// </summary>
    internal static class UnityAudioClips
    {
        private const string TempFolder = "Assets/KeshinAudioTemp";

        /// <summary>写したクリップで消す、機種ごとの設定の上書き</summary>
        private static readonly string[] Platforms = { "Standalone", "Android", "iOS", "WebGL" };

        /// <summary>チャンネルを交互に並べたサンプル（-1～1）。読めなければ null</summary>
        public static float[]? Samples(AudioClip clip)
        {
            var path = AssetDatabase.GetAssetPath(clip);
            if (string.IsNullOrEmpty(path)) return Read(clip);
            if (!(AssetImporter.GetAtPath(path) is AudioImporter)) return null;
            var created = !AssetDatabase.IsValidFolder(TempFolder);
            if (created) AssetDatabase.CreateFolder("Assets", TempFolder.Substring("Assets/".Length));
            var copy = $"{TempFolder}/{Guid.NewGuid():N}{Path.GetExtension(path)}";
            try
            {
                if (!AssetDatabase.CopyAsset(path, copy)) return null;
                var importer = (AudioImporter)AssetImporter.GetAtPath(copy);
                foreach (var p in Platforms)
                {
                    if (importer.ContainsSampleSettingsOverride(p)) importer.ClearSampleSettingOverride(p);
                }
                var settings = importer.defaultSampleSettings;
                settings.loadType = AudioClipLoadType.DecompressOnLoad;
                settings.compressionFormat = AudioCompressionFormat.PCM;
                importer.defaultSampleSettings = settings;
                importer.loadInBackground = false;
                importer.SaveAndReimport();
                var loaded = AssetDatabase.LoadAssetAtPath<AudioClip>(copy);
                return loaded != null ? Read(loaded) : null;
            }
            finally
            {
                AssetDatabase.DeleteAsset(copy);
                if (created) AssetDatabase.DeleteAsset(TempFolder);
            }
        }

        private static float[]? Read(AudioClip clip)
        {
            if (clip.loadState != AudioDataLoadState.Loaded) clip.LoadAudioData();
            if (clip.loadState != AudioDataLoadState.Loaded || clip.samples <= 0 || clip.channels <= 0) return null;
            var data = new float[clip.samples * clip.channels];
            return clip.GetData(data, 0) ? data : null;
        }

        /// <summary>
        /// 交互に並んだサンプルを、書き出すチャンネルに分ける。<paramref name="mono"/> ならすべてのチャンネルの平均の 1 チャンネル、
        /// そうでなければ 2 チャンネルまではそのまま（3 チャンネル以上は平均の 1 チャンネル）
        /// </summary>
        public static float[][] Split(float[] interleaved, int channels, bool mono)
        {
            var frames = interleaved.Length / channels;
            if (!mono && channels <= 2)
            {
                var result = new float[channels][];
                for (var c = 0; c < channels; c++)
                {
                    var ch = result[c] = new float[frames];
                    for (var i = 0; i < frames; i++) ch[i] = interleaved[i * channels + c];
                }
                return result;
            }
            var m = new float[frames];
            for (var i = 0; i < frames; i++)
            {
                var sum = 0f;
                for (var c = 0; c < channels; c++) sum += interleaved[i * channels + c];
                m[i] = sum / channels;
            }
            return new[] { m };
        }
    }
}
