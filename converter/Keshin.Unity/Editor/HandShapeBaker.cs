using System;
using System.Collections.Generic;
using System.Linq;
using UnityEditor;
using UnityEditor.Animations;
using UnityEngine;
using K = Keshin.Format.Model;

namespace Keshin.Unity
{
    /// <summary>
    /// アバターの Gesture レイヤーから、ジェスチャーごとの手の形（motions.json の <c>hand.left.0</c>～<c>7</c>・<c>hand.right.0</c>～<c>7</c>）を焼く（設計書「ギミックの作り方」）。
    /// <list type="bullet">
    /// <item>レイヤーがどちらの手かは、マスクの指（LeftFingers・RightFingers）のどちらか一方だけが有効なことで決める。マスクが無いか両方とも有効なら、
    /// 遷移の条件に GestureLeft と GestureRight のどちらか一方だけが出ることで決める。決まらないレイヤーと重みが 0 のレイヤーは使わない</item>
    /// <item>ジェスチャー v の状態は、GestureX = v、GestureXWeight = v が 0 なら 0・ほかは 1（Mod が入れる値と同じ）、ほかのパラメーターは初期値で条件を満たす、
    /// どこからでもの遷移の行き先（並びの順で最初のもの）。無ければ既定の状態からの、終了時刻を待たない遷移の行き先。それも無く v = 0 なら既定の状態</item>
    /// <item>状態のクリップを、再生位置をパラメーターで決める状態はその値の位置（重みが 1 ならクリップの最後）、ほかは最初の姿勢で、その手の指の筋肉だけアバターに当て
    /// （クリップに曲線の無い指の筋肉は 0）、指の骨のローカルの回転を 1 フレームのモーションにする</item>
    /// <item>VRChat SDK の中のクリップ（proxy_ など）・Humanoid でないクリップ・ブレンドツリーは使わず、注意に出す。反転（Mirror）は使わない</item>
    /// <item>同じ手の同じジェスチャーを複数のレイヤーが動かすなら、下のレイヤー（後のもの）を使う（Unity と同じく下が勝つ）</item>
    /// </list>
    /// </summary>
    internal static class HandShapeBaker
    {
        private const string LeftParam = "GestureLeft";
        private const string RightParam = "GestureRight";
        private const int Gestures = 8;

        private readonly struct Pick
        {
            public Pick(AnimationClip clip, float time, string label)
            {
                Clip = clip;
                Time = time;
                Label = label;
            }

            public AnimationClip Clip { get; }
            public float Time { get; }
            public string Label { get; }
        }

        public static void Bake(GameObject avatar, AvatarReader reader, FxScan fx, List<string> warnings)
        {
            var controller = fx.Gesture;
            if (controller == null) return;
            var animator = avatar.GetComponent<Animator>();
            if (animator == null || animator.avatar == null || !animator.avatar.isHuman) return;

            var picks = new Dictionary<(bool Left, int Gesture), Pick>();
            var problems = new List<string>();
            foreach (var layer in controller.layers)
            {
                if (layer.defaultWeight <= 0f) continue;
                var side = Side(layer);
                if (side == null) continue;
                var left = side.Value;
                if (layer.stateMachine.stateMachines.Length > 0) problems.Add($"レイヤー「{layer.name}」のサブステートマシンの中は見ません");
                for (var g = 0; g < Gestures; g++)
                {
                    var values = Values(controller, left, g);
                    var state = StateFor(layer.stateMachine, values, g);
                    if (state == null) continue;
                    var label = $"{(left ? "左手" : "右手")} {g}（レイヤー「{layer.name}」の状態「{state.name}」）";
                    var clip = ClipOf(state, fx, label, problems);
                    if (clip == null) continue;
                    var time = state.timeParameterActive && values.TryGetValue(state.timeParameter, out var t) ? Mathf.Clamp01(t) * clip.length : 0f;
                    picks[(left, g)] = new Pick(clip, time, label);
                }
            }
            warnings.AddRange(problems.Distinct());
            if (picks.Count == 0) return;

            var humanoid = reader.Avatar.Humanoid;
            var fingers = new List<(K.HumanBone Bone, Transform Transform, bool Left)>();
            foreach (var kv in humanoid)
            {
                if (K.MotionSet.IsFingerOf(kv.Key, true)) fingers.Add((kv.Key, reader.Transforms[kv.Value], true));
                else if (K.MotionSet.IsFingerOf(kv.Key, false)) fingers.Add((kv.Key, reader.Transforms[kv.Value], false));
            }
            if (fingers.Count == 0)
            {
                warnings.Add("Humanoid の指の骨が無いので、手の形は入れません");
                return;
            }
            // 姿勢を当てると指のほかの骨もわずかに動きうるので、Humanoid の骨はすべて元に戻す
            var rest = humanoid.Values.Select(i => reader.Transforms[i]).Select(t => (t, t.localPosition, t.localRotation)).ToList();
            var muscleIndex = new Dictionary<string, int>();
            for (var i = 0; i < HumanTrait.MuscleCount; i++) muscleIndex[HumanTrait.MuscleName[i]] = i;
            var handler = new HumanPoseHandler(animator.avatar, avatar.transform);
            var motions = reader.Avatar.Motions;
            var counts = new int[2];
            try
            {
                foreach (var kv in picks.OrderBy(p => p.Key.Left ? 0 : 1).ThenBy(p => p.Key.Gesture))
                {
                    var (left, g) = kv.Key;
                    var pose = new HumanPose();
                    handler.GetHumanPose(ref pose);
                    var prefix = left ? "Left " : "Right ";
                    for (var i = 0; i < HumanTrait.MuscleCount; i++) if (IsFingerMuscle(HumanTrait.MuscleName[i], prefix)) pose.muscles[i] = 0f;
                    foreach (var b in AnimationUtility.GetCurveBindings(kv.Value.Clip))
                    {
                        if (b.type != typeof(Animator) || b.path.Length != 0) continue;
                        var name = MotionBaker.MuscleName(b.propertyName);
                        if (!IsFingerMuscle(name, prefix) || !muscleIndex.TryGetValue(name, out var i)) continue;
                        var curve = AnimationUtility.GetEditorCurve(kv.Value.Clip, b);
                        if (curve != null && curve.length > 0) pose.muscles[i] = curve.Evaluate(kv.Value.Time);
                    }
                    handler.SetHumanPose(ref pose);
                    var name2 = (left ? K.MotionSet.HandLeft : K.MotionSet.HandRight) + g;
                    var motion = new K.AvatarMotion(name2, 1);
                    foreach (var f in fingers)
                    {
                        if (f.Left == left) motion.Rotations[f.Bone] = new[] { UnitySpace.Rotation(f.Transform.localRotation) };
                    }
                    motions.Motions.RemoveAll(m => m.Name == name2);
                    motions.Motions.Add(motion);
                    counts[left ? 0 : 1]++;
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
            warnings.Add($"手の形: 左手 {counts[0]} 個・右手 {counts[1]} 個を Gesture レイヤーから入れました（指の骨 {fingers.Count} 本）");
        }

        /// <summary>その手の指の筋肉（Left Thumb 1 Stretched・Left Index Spread など）</summary>
        private static bool IsFingerMuscle(string muscle, string prefix)
        {
            if (!muscle.StartsWith(prefix, StringComparison.Ordinal)) return false;
            var rest = muscle.Substring(prefix.Length);
            return rest.StartsWith("Thumb ", StringComparison.Ordinal) || rest.StartsWith("Index ", StringComparison.Ordinal) || rest.StartsWith("Middle ", StringComparison.Ordinal)
                || rest.StartsWith("Ring ", StringComparison.Ordinal) || rest.StartsWith("Little ", StringComparison.Ordinal);
        }

        /// <summary>レイヤーが左手なら真、右手なら偽、決まらなければ null</summary>
        private static bool? Side(AnimatorControllerLayer layer)
        {
            var mask = layer.avatarMask;
            if (mask != null)
            {
                var l = mask.GetHumanoidBodyPartActive(AvatarMaskBodyPart.LeftFingers);
                var r = mask.GetHumanoidBodyPartActive(AvatarMaskBodyPart.RightFingers);
                if (l != r) return l;
                if (!l) return null;
            }
            var used = new HashSet<string>();
            void Add(IEnumerable<AnimatorTransitionBase> ts)
            {
                foreach (var t in ts) foreach (var c in t.conditions) used.Add(c.parameter);
            }
            Add(layer.stateMachine.anyStateTransitions);
            foreach (var s in layer.stateMachine.states) Add(s.state.transitions);
            var usesLeft = used.Contains(LeftParam);
            var usesRight = used.Contains(RightParam);
            if (usesLeft == usesRight) return null;
            return usesLeft;
        }

        /// <summary>ジェスチャー [gesture] を出しているときのパラメーターの値（ほかは初期値）</summary>
        private static Dictionary<string, float> Values(AnimatorController controller, bool left, int gesture)
        {
            var values = new Dictionary<string, float>(StringComparer.Ordinal);
            foreach (var p in controller.parameters)
            {
                if (values.ContainsKey(p.name)) continue;
                values[p.name] = p.type switch
                {
                    AnimatorControllerParameterType.Float => p.defaultFloat,
                    AnimatorControllerParameterType.Int => p.defaultInt,
                    AnimatorControllerParameterType.Bool => p.defaultBool ? 1f : 0f,
                    _ => 0f,
                };
            }
            values[left ? LeftParam : RightParam] = gesture;
            values[(left ? LeftParam : RightParam) + "Weight"] = gesture == 0 ? 0f : 1f;
            return values;
        }

        private static AnimatorState? StateFor(AnimatorStateMachine sm, Dictionary<string, float> values, int gesture)
        {
            foreach (var t in sm.anyStateTransitions)
            {
                if (t.destinationState != null && t.conditions.Length > 0 && Met(t.conditions, values)) return t.destinationState;
            }
            var start = sm.defaultState;
            if (start == null) return null;
            foreach (var t in start.transitions)
            {
                if (t.destinationState != null && !t.hasExitTime && t.conditions.Length > 0 && Met(t.conditions, values)) return t.destinationState;
            }
            return gesture == 0 ? start : null;
        }

        private static bool Met(AnimatorCondition[] conditions, Dictionary<string, float> values)
        {
            foreach (var c in conditions)
            {
                var v = values.TryGetValue(c.parameter, out var x) ? x : 0f;
                var ok = c.mode switch
                {
                    AnimatorConditionMode.If => v != 0f,
                    AnimatorConditionMode.IfNot => v == 0f,
                    AnimatorConditionMode.Greater => v > c.threshold,
                    AnimatorConditionMode.Less => v < c.threshold,
                    AnimatorConditionMode.Equals => Mathf.Abs(v - c.threshold) < 1e-4f,
                    AnimatorConditionMode.NotEqual => Mathf.Abs(v - c.threshold) >= 1e-4f,
                    _ => false,
                };
                if (!ok) return false;
            }
            return true;
        }

        /// <summary>状態のクリップ（差し替えた後のもの）。使えなければ null で、理由を [problems] に足す</summary>
        private static AnimationClip? ClipOf(AnimatorState state, FxScan fx, string label, List<string> problems)
        {
            switch (state.motion)
            {
                case null:
                    return null;
                case BlendTree _:
                    problems.Add($"手の形 {label} はブレンドツリーなので入れません");
                    return null;
                case AnimationClip original:
                    var clip = fx.Clip(original);
                    if (MotionSlots.IsSdk(clip))
                    {
                        problems.Add($"手の形 {label} は VRChat SDK のモーション（{clip.name}）なので入れません");
                        return null;
                    }
                    if (!clip.humanMotion)
                    {
                        problems.Add($"手の形 {label} のクリップ「{clip.name}」は Humanoid のモーションではないので入れません");
                        return null;
                    }
                    if (state.mirror || AnimationUtility.GetAnimationClipSettings(clip).mirror) problems.Add($"手の形 {label} の反転（Mirror）は使いません");
                    return clip;
                default:
                    return null;
            }
        }
    }
}
