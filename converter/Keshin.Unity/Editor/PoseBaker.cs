using System;
using System.Collections.Generic;
using UnityEngine;
using K = Keshin.Format.Model;

namespace Keshin.Unity
{
    /// <summary>寝姿勢 1 つの焼き方（<see cref="GimmickBuilder"/> が Base レイヤーから選ぶ）</summary>
    internal sealed class PoseSource
    {
        public PoseSource(int value, AnimationClip clip, bool mirror, bool scrub, string label)
        {
            Value = value;
            Clip = clip;
            Mirror = mirror;
            Scrub = scrub;
            Label = label;
        }

        /// <summary>寝姿勢のパラメーターの値（1〜255）。モーションの名前は <c>pose.&lt;値&gt;</c></summary>
        public int Value { get; }

        /// <summary>差し替えた後のクリップ</summary>
        public AnimationClip Clip { get; }

        /// <summary>状態の反転（Mirror）</summary>
        public bool Mirror { get; }

        /// <summary>再生位置をパラメーターで決める状態か。真ならクリップ全体を <see cref="PoseBaker.ScrubFrames"/> フレームに焼く</summary>
        public bool Scrub { get; }

        public string Label { get; }
    }

    /// <summary>
    /// 寝姿勢（motions.json の <c>pose.1</c>〜<c>pose.255</c>）を焼く（設計書「ギミックの作り方」）。
    /// <list type="bullet">
    /// <item>状態のモーションと同じく、Unity 自身にクリップと状態の反転を流させて骨の姿勢を取り出す（<see cref="HumanoidSampler"/>）。
    /// 反転や、クリップの体の位置と向きの設定（Root Transform の Bake Into Pose など）が VRChat で流したときと同じになる</item>
    /// <item>再生位置をパラメーターで決める状態は、位置 0〜1 を <see cref="ScrubFrames"/> 等分して焼く。ほかは最初の姿勢を 1 フレーム</item>
    /// </list>
    /// </summary>
    internal static class PoseBaker
    {
        public const int ScrubFrames = 11;

        public static void Bake(GameObject avatar, AvatarReader reader, IReadOnlyList<PoseSource> sources, List<string> warnings)
        {
            var a = reader.Avatar;
            if (sources.Count == 0 || a.Gimmick.Poses == null) return;
            var sampler = HumanoidSampler.Create(avatar, reader);
            if (sampler == null)
            {
                warnings.Add("Humanoid の Animator か hips の骨が無いので、寝姿勢は入れません");
                a.Gimmick.Poses = null;
                return;
            }
            var baked = new HashSet<string>(StringComparer.Ordinal);
            try
            {
                foreach (var source in sources)
                {
                    var frames = source.Scrub ? ScrubFrames : 1;
                    var name = K.MotionSet.Pose + source.Value;
                    var motion = sampler.Bake(name, source.Clip, source.Mirror, frames, false, f => frames == 1 ? 0f : f / (float)(frames - 1));
                    a.Motions.Motions.RemoveAll(m => m.Name == name);
                    a.Motions.Motions.Add(motion);
                    baked.Add(name);
                }
            }
            catch (Exception e)
            {
                warnings.Add($"寝姿勢を焼けませんでした（寝姿勢は入れません）: {e.Message}");
            }
            finally
            {
                sampler.Dispose();
            }
            var poses = a.Gimmick.Poses;
            poses.Items.RemoveAll(i => !baked.Contains(i.Motion));
            if (poses.Items.Count == 0) a.Gimmick.Poses = null;
        }
    }
}
