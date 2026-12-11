using System;
using System.Collections.Generic;
using UnityEditor;
using UnityEngine;
using K = Keshin.Format.Model;
using N = System.Numerics;

namespace Keshin.Unity
{
    /// <summary>
    /// Humanoid のモーションをアバター（書き出し用の複製）に当て、決まった間隔で骨のローカルの姿勢を取り出す（設計書「motions.json」）。
    /// <list type="bullet">
    /// <item>モーションの Humanoid の曲線（筋肉の値と、体の位置 RootT・向き RootQ）を読み、<see cref="HumanPoseHandler"/> でアバターに当てる。アバターの筋肉の範囲が効くので、VRChat で流したときと同じ形になる</item>
    /// <item>曲線の無い筋肉は 0（Unity がモーションを流すときと同じ）</item>
    /// <item>体が前後左右へ進む分は取り除く。繰り返すものは始めと終わりの差を直線で、そうでないものは始めの位置を引く</item>
    /// <item>モーションの設定のうち、ループ（Loop Time）だけを使う。反転（Mirror）などは使わない</item>
    /// </list>
    /// </summary>
    internal static class MotionBaker
    {
        public const int Fps = 30;

        public static void Bake(GameObject avatar, AvatarReader reader, AnimationClip?[] clips, List<string> warnings)
        {
            var set = reader.Avatar.Motions;
            set.Fps = Fps;
            var animator = avatar.GetComponent<Animator>();
            var humanoid = reader.Avatar.Humanoid;
            if (!humanoid.TryGetValue(K.HumanBone.Hips, out var hipsNode)) return;
            var hips = reader.Transforms[hipsNode];
            var bones = new List<(K.HumanBone Bone, Transform Transform)>();
            foreach (var kv in humanoid) bones.Add((kv.Key, reader.Transforms[kv.Value]));
            var rest = new List<(Transform, Vector3, Quaternion)>();
            foreach (var (_, t) in bones) rest.Add((t, t.localPosition, t.localRotation));

            var muscleIndex = new Dictionary<string, int>();
            for (var i = 0; i < HumanTrait.MuscleCount; i++) muscleIndex[HumanTrait.MuscleName[i]] = i;
            var handler = new HumanPoseHandler(animator.avatar, avatar.transform);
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
                    var motion = BakeOne(clip, MotionSlots.Key(slot), handler, muscleIndex, bones, hips, label, warnings);
                    set.Motions.Add(motion);
                }
            }
            finally
            {
                handler.Dispose();
                foreach (var (t, p, r) in rest)
                {
                    t.localPosition = p;
                    t.localRotation = r;
                }
            }
        }

        private static K.AvatarMotion BakeOne(AnimationClip clip, string key, HumanPoseHandler handler, Dictionary<string, int> muscleIndex,
            List<(K.HumanBone Bone, Transform Transform)> bones, Transform hips, string label, List<string> warnings)
        {
            var settings = AnimationUtility.GetAnimationClipSettings(clip);
            if (settings.mirror) warnings.Add($"モーション {label} の反転（Mirror）は使いません");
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

            // Humanoid の曲線（Animator の欄）
            var muscles = new AnimationCurve?[HumanTrait.MuscleCount];
            var rootT = new AnimationCurve?[3];
            var rootQ = new AnimationCurve?[4];
            foreach (var b in AnimationUtility.GetCurveBindings(clip))
            {
                if (b.type != typeof(Animator) || b.path.Length != 0) continue;
                var curve = AnimationUtility.GetEditorCurve(clip, b);
                var name = b.propertyName;
                if (name.StartsWith("RootT.", StringComparison.Ordinal)) rootT["xyz".IndexOf(name[6])] = curve;
                else if (name.StartsWith("RootQ.", StringComparison.Ordinal)) rootQ["xyzw".IndexOf(name[6])] = curve;
                else if (muscleIndex.TryGetValue(MuscleName(name), out var i)) muscles[i] = curve;
            }

            float Time(int f) => frames == 1 ? 0f : loop ? f * length / frames : Mathf.Min(f / (float)Fps, length);
            Vector3 Body(float t) => new Vector3(Eval(rootT[0], t, 0f), Eval(rootT[1], t, 1f), Eval(rootT[2], t, 0f));
            var start = Body(0f);
            var end = Body(length);

            var motion = new K.AvatarMotion(key, frames) { Loop = !cycle && loop };
            var rotations = new Dictionary<K.HumanBone, Quaternion[]>();
            foreach (var (bone, _) in bones) rotations[bone] = new Quaternion[frames];
            var hipsPositions = new N.Vector3[frames];
            var pose = new HumanPose { muscles = new float[HumanTrait.MuscleCount] };
            for (var f = 0; f < frames; f++)
            {
                var t = Time(f);
                for (var i = 0; i < muscles.Length; i++) pose.muscles[i] = Eval(muscles[i], t, 0f);
                var body = Body(t);
                // 体が進む分を取り除く（上下は残す）
                var drift = loop && length > 0f ? start + (end - start) * (t / length) : start;
                body.x -= drift.x;
                body.z -= drift.z;
                pose.bodyPosition = body;
                var q = new Quaternion(Eval(rootQ[0], t, 0f), Eval(rootQ[1], t, 0f), Eval(rootQ[2], t, 0f), Eval(rootQ[3], t, 1f));
                pose.bodyRotation = q.x == 0f && q.y == 0f && q.z == 0f && q.w == 0f ? Quaternion.identity : Normalize(q);
                handler.SetHumanPose(ref pose);
                foreach (var (bone, transform) in bones) rotations[bone][f] = transform.localRotation;
                hipsPositions[f] = UnitySpace.Position(hips.localPosition);
            }
            foreach (var kv in rotations)
            {
                var keys = new N.Quaternion[frames];
                for (var f = 0; f < frames; f++) keys[f] = UnitySpace.Rotation(kv.Value[f]);
                motion.Rotations[kv.Key] = keys;
            }
            motion.Hips = hipsPositions;
            return motion;
        }

        /// <summary>モーションの指の曲線の名前（LeftHand.Index.1 Stretched）を、HumanTrait の筋肉の名前（Left Index 1 Stretched）にする</summary>
        public static string MuscleName(string property)
        {
            if (property.StartsWith("LeftHand.", StringComparison.Ordinal)) return "Left " + property.Substring(9).Replace('.', ' ');
            if (property.StartsWith("RightHand.", StringComparison.Ordinal)) return "Right " + property.Substring(10).Replace('.', ' ');
            return property;
        }

        private static float Eval(AnimationCurve? c, float t, float fallback) => c != null && c.length > 0 ? c.Evaluate(t) : fallback;

        private static Quaternion Normalize(Quaternion q)
        {
            var l = Mathf.Sqrt(q.x * q.x + q.y * q.y + q.z * q.z + q.w * q.w);
            return new Quaternion(q.x / l, q.y / l, q.z / l, q.w / l);
        }
    }
}
