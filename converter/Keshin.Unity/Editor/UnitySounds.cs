using System;
using System.Collections.Generic;
using System.Linq;
using Keshin.Format;
using Keshin.Format.Audio;
using UnityEngine;
using K = Keshin.Format.Model;

namespace Keshin.Unity
{
    /// <summary>
    /// AudioSource を音（sounds.json と sounds/）にする（設計書「sounds.json」）。
    /// <list type="bullet">
    /// <item>入れるのは、音（AudioClip）があり、Play On Awake で、ミュートしておらず、物体が表示中か FX で出せて、部品が有効か FX で有効にできるもの。
    /// 最初は無効な部品は gimmick.json の disabledSounds に入れる</item>
    /// <item>音の大きさ・ピッチ・ループ・spatialBlend・距離による小さくなり方（Logarithmic・Linear）・最小距離・最大距離を写す。
    /// Custom の小さくなり方は Logarithmic にし、ピッチは 0.5～2 に収める（Minecraft が鳴らせる範囲）</item>
    /// <item>音は IMA ADPCM の WAV にする。場所から聞こえる音（spatialBlend が 0 より大きい）は 1 チャンネルにまとめ（Minecraft は 1 チャンネルの音にしか場所を付けない）、
    /// そうでない音は 2 チャンネルまでそのまま（3 チャンネル以上はまとめて 1 チャンネル）。周波数はクリップのまま（8000～96000 Hz の外のものは入れない）</item>
    /// <item>同じクリップでチャンネルの数も同じなら、音のファイルは 1 つにする</item>
    /// <item>VRChat の VRC Spatial Audio Source の設定（Gain・Far・Near など）は使わず、AudioSource の設定だけを写す</item>
    /// </list>
    /// 返すのは、入れた AudioSource から音の番号（GimmickBuilder が AudioSource の有効の曲線を音の曲線にするのに使う）
    /// </summary>
    internal static class UnitySounds
    {
        public static Dictionary<Behaviour, int> Apply(GameObject clone, AvatarReader reader, Func<GameObject, bool>? canShow, Func<Behaviour, bool>? canEnable, List<string> warnings)
        {
            var a = reader.Avatar;
            var soundOf = new Dictionary<Behaviour, int>();
            var clips = new Dictionary<(AudioClip Clip, bool Mono), int>();
            var unreadable = new HashSet<AudioClip>();
            var skipped = new Dictionary<string, List<string>>();
            void Skip(string why, string name)
            {
                if (!skipped.TryGetValue(why, out var list)) skipped[why] = list = new List<string>();
                list.Add(name);
            }
            var custom = new List<string>();
            var pitched = new List<string>();
            foreach (var s in clone.GetComponentsInChildren<AudioSource>(true))
            {
                var name = s.gameObject.name;
                if (s.clip == null)
                {
                    Skip("音のクリップが無い", name);
                    continue;
                }
                if (!s.playOnAwake)
                {
                    Skip("Play On Awake が切れている（アニメーターから鳴らす音は鳴らしません）", name);
                    continue;
                }
                if (s.mute)
                {
                    Skip("ミュートしている", name);
                    continue;
                }
                if (!s.gameObject.activeInHierarchy && (canShow == null || !canShow(s.gameObject)))
                {
                    Skip("隠れていて FX のクリップで出せない", name);
                    continue;
                }
                if (!s.enabled && (canEnable == null || !canEnable(s)))
                {
                    Skip("無効で FX のクリップで有効にできない", name);
                    continue;
                }
                if (!reader.NodeOf.TryGetValue(s.transform, out var node))
                {
                    Skip("EditorOnly の中にある", name);
                    continue;
                }
                if (s.pitch <= 0f)
                {
                    Skip("ピッチが 0 以下（逆に鳴らす）", name);
                    continue;
                }
                var rate = s.clip.frequency;
                if (rate < ImaAdpcm.MinSampleRate || rate > ImaAdpcm.MaxSampleRate)
                {
                    Skip($"周波数が {ImaAdpcm.MinSampleRate}～{ImaAdpcm.MaxSampleRate} Hz の外", name);
                    continue;
                }
                var spatial = Mathf.Clamp01(s.spatialBlend);
                var mono = spatial > 0f || s.clip.channels > 2;
                if (!clips.TryGetValue((s.clip, mono), out var clip))
                {
                    if (unreadable.Contains(s.clip))
                    {
                        Skip("音のデータを読めない", name);
                        continue;
                    }
                    var samples = UnityAudioClips.Samples(s.clip);
                    if (samples == null || s.clip.channels <= 0 || samples.Length < s.clip.channels)
                    {
                        unreadable.Add(s.clip);
                        Skip("音のデータを読めない", name);
                        continue;
                    }
                    clip = a.Sounds.Clips.Count;
                    a.Sounds.Clips.Add(new K.SoundClip(Truncate(s.clip.name), ImaAdpcm.Encode(UnityAudioClips.Split(samples, s.clip.channels, mono), rate)));
                    clips[(s.clip, mono)] = clip;
                }
                if (s.rolloffMode == AudioRolloffMode.Custom) custom.Add(name);
                var pitch = Mathf.Clamp(s.pitch, 0.5f, 2f);
                if (pitch != s.pitch) pitched.Add(name);
                var min = Mathf.Max(0f, s.minDistance);
                var index = a.Sounds.Sources.Count;
                a.Sounds.Sources.Add(new K.SoundSource(Truncate(name), node, clip)
                {
                    Volume = Mathf.Clamp01(s.volume),
                    Pitch = pitch,
                    Loop = s.loop,
                    PlayOnAwake = true,
                    SpatialBlend = spatial,
                    Rolloff = s.rolloffMode == AudioRolloffMode.Linear ? K.SoundRolloff.Linear : K.SoundRolloff.Logarithmic,
                    MinDistance = min,
                    MaxDistance = Mathf.Max(min, s.maxDistance),
                });
                if (!s.enabled) a.Gimmick.DisabledSounds.Add(index);
                soundOf[s] = index;
            }
            if (a.Sounds.Sources.Count > 0)
            {
                var seconds = a.Sounds.Clips.Sum(c => ImaAdpcm.Info(c.Wav)!.Seconds);
                var bytes = a.Sounds.Clips.Sum(c => (long)c.Wav.Length);
                warnings.Add($"音: AudioSource {a.Sounds.Sources.Count} 個、音のファイル {a.Sounds.Clips.Count} 個（{seconds:0.#} 秒・{bytes / 1024.0:0} KB）を入れました");
            }
            if (custom.Count > 0) warnings.Add($"距離による小さくなり方が Custom の AudioSource {custom.Count} 個は、Logarithmic にしました（{Names(custom)}）");
            if (pitched.Count > 0) warnings.Add($"ピッチを 0.5～2 に収めた AudioSource {pitched.Count} 個（{Names(pitched)}）");
            foreach (var kv in skipped) warnings.Add($"入れなかった AudioSource {kv.Value.Count} 個: {kv.Key}（{Names(kv.Value)}）");
            return soundOf;
        }

        private static string Names(List<string> names) => string.Join("、", names.Take(5)) + (names.Count > 5 ? " など" : "");

        /// <summary>名前を .keshin の名前の上限のバイト数までにする</summary>
        private static string Truncate(string s)
        {
            while (System.Text.Encoding.UTF8.GetByteCount(s) > KeshinLimits.Default.MaxStringBytes) s = s.Substring(0, s.Length - 1);
            return s;
        }
    }
}
