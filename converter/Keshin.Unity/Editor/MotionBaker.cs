using System;
using System.Collections.Generic;
using UnityEditor;
using UnityEngine;
using K = Keshin.Format.Model;

namespace Keshin.Unity
{
    /// <summary>
    /// 状態のモーション（待機・歩きなど）を、決まった間隔で骨のローカルの姿勢に焼く（設計書「motions.json」）。
    /// <list type="bullet">
    /// <item>寝姿勢と同じく、Unity 自身にクリップを流させて骨の姿勢を取り出す（<see cref="HumanoidSampler"/>）。アバターの筋肉の範囲と、クリップの設定
    /// （Root Transform の Bake Into Pose・Based Upon、ループ、反転など）が、VRChat で流したときと同じに効く</item>
    /// <item>体が前後左右へ進む分も Unity の決まりのまま。Bake Into Pose ならクリップの位置のまま置き、そうでなければ体をアバターの真上に留める（Root Motion は切っている）</item>
    /// <item>繰り返すもの（ループするものと、歩き・走り・しゃがみ歩き）は 1 周を等分し、そうでないものは終わりまで 30 fps で焼く</item>
    /// </list>
    /// </summary>
    internal static class MotionBaker
    {
        public const int Fps = 30;

        public static void Bake(GameObject avatar, AvatarReader reader, AnimationClip?[] clips, List<string> warnings)
        {
            var set = reader.Avatar.Motions;
            set.Fps = Fps;
            var sampler = HumanoidSampler.Create(avatar, reader);
            if (sampler == null)
            {
                warnings.Add("Humanoid の Animator か hips の骨が無いので、アバター自身のモーションは入れません");
                return;
            }
            try
            {
                for (var slot = 0; slot < clips.Length; slot++)
                {
                    var clip = clips[slot];
                    if (clip == null) continue;
                    var label = $"{MotionSlots.Labels[slot]}（{clip.name}）";
                    if (!MotionSlots.Usable(clip, out var why))
                    {
                        warnings.Add($"モーション {label} は使いません: {why}");
                        continue;
                    }
                    set.Motions.Add(BakeOne(sampler, clip, MotionSlots.Key(slot), label, warnings));
                }
            }
            finally
            {
                sampler.Dispose();
            }
        }

        private static K.AvatarMotion BakeOne(HumanoidSampler sampler, AnimationClip clip, string key, string label, List<string> warnings)
        {
            var settings = AnimationUtility.GetAnimationClipSettings(clip);
            var cycle = K.MotionSet.IsCycle(key);
            var loop = cycle || settings.loopTime;
            var length = clip.length;
            int frames;
            if (length <= 1e-4f) frames = 1;
            else if (loop) frames = Math.Max(1, Mathf.RoundToInt(length * Fps));
            else frames = Mathf.RoundToInt(length * Fps) + 1;
            var max = Format.KeshinLimits.Default.MaxMotionFrames;
            if (frames > max)
            {
                warnings.Add($"モーション {label} は長すぎるので、最初の {max / (float)Fps:0.#} 秒だけを使います");
                frames = max;
                loop = cycle;
            }

            float Time(int f) => frames == 1 ? 0f : loop ? f * length / frames : Mathf.Min(f / (float)Fps, length);
            return sampler.Bake(key, clip, false, frames, !cycle && loop, f => length > 0f ? Time(f) / length : 0f);
        }

        /// <summary>モーションの指の曲線の名前（LeftHand.Index.1 Stretched）を、HumanTrait の筋肉の名前（Left Index 1 Stretched）にする</summary>
        public static string MuscleName(string property)
        {
            if (property.StartsWith("LeftHand.", StringComparison.Ordinal)) return "Left " + property.Substring(9).Replace('.', ' ');
            if (property.StartsWith("RightHand.", StringComparison.Ordinal)) return "Right " + property.Substring(10).Replace('.', ' ');
            return property;
        }
    }
}
