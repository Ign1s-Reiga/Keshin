using System;
using System.Collections.Generic;
using System.Linq;
using UnityEditor;
using UnityEditor.Animations;
using UnityEngine;
using UnityEngine.Animations;
using UnityEngine.Playables;
using K = Keshin.Format.Model;
using N = System.Numerics;
using Object = UnityEngine.Object;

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
    /// <item>Unity 自身に流させる。状態 1 つだけのアニメーターを作ってクリップと反転を入れ、AnimationMode でアバター（書き出し用の複製）に当てて、
    /// Humanoid の骨の姿勢を取り出す。反転や、クリップの体の位置と向きの設定（Root Transform の Bake Into Pose など）が VRChat で流したときと同じになる</item>
    /// <item>再生位置をパラメーターで決める状態は、位置 0〜1 を <see cref="ScrubFrames"/> 等分して焼く。ほかは最初の姿勢を 1 フレーム</item>
    /// <item>取り出すのは、アバターの根から見た Humanoid の骨の回転と、hips の骨の位置。Humanoid でないノードは初期姿勢にあるものとして、骨のローカルの回転と
    /// hips の骨のローカルの位置に直す（Mod ではほかのノードは初期姿勢なので、根から見た姿勢が同じになる）</item>
    /// <item>クリップの Humanoid でない曲線（物体の表示など）は使わない</item>
    /// </list>
    /// </summary>
    internal static class PoseBaker
    {
        public const int ScrubFrames = 11;
        private const string TimeParam = "keshinTime";

        public static void Bake(GameObject avatar, AvatarReader reader, IReadOnlyList<PoseSource> sources, List<string> warnings)
        {
            var a = reader.Avatar;
            var animator = avatar.GetComponent<Animator>();
            if (sources.Count == 0 || a.Gimmick.Poses == null) return;
            if (animator == null || animator.avatar == null || !animator.avatar.isHuman || !a.Humanoid.TryGetValue(K.HumanBone.Hips, out var hipsNode))
            {
                warnings.Add("Humanoid の Animator か hips の骨が無いので、寝姿勢は入れません");
                a.Gimmick.Poses = null;
                return;
            }
            var root = avatar.transform;
            var bones = a.Humanoid.Select(kv => (Bone: kv.Key, Transform: reader.Transforms[kv.Value])).ToList();
            var hips = reader.Transforms[hipsNode];
            var humanOf = bones.ToDictionary(b => b.Transform, b => b.Bone);
            // 当てる前の、すべてのノードのローカルの姿勢（Humanoid でないノードはこのまま使う）
            var rest = root.GetComponentsInChildren<Transform>(true).ToDictionary(t => t, t => (t.localPosition, t.localRotation, t.localScale));

            var applyRootMotion = animator.applyRootMotion;
            var started = !AnimationMode.InAnimationMode();
            if (started) AnimationMode.StartAnimationMode();
            var baked = new HashSet<string>(StringComparer.Ordinal);
            try
            {
                animator.applyRootMotion = false;
                foreach (var source in sources)
                {
                    var frames = source.Scrub ? ScrubFrames : 1;
                    var name = K.MotionSet.Pose + source.Value;
                    var motion = new K.AvatarMotion(name, frames) { Loop = false };
                    var rotations = bones.ToDictionary(b => b.Bone, _ => new N.Quaternion[frames]);
                    var hipsPositions = new N.Vector3[frames];
                    for (var f = 0; f < frames; f++)
                    {
                        Sample(animator, source, frames == 1 ? 0f : f / (float)(frames - 1));
                        // 根から見た Humanoid の骨の回転と位置
                        var sampled = bones.ToDictionary(b => b.Transform, b => (Rot: Quaternion.Inverse(root.rotation) * b.Transform.rotation, Pos: root.InverseTransformPoint(b.Transform.position)));
                        Quaternion ParentRot(Transform? p)
                        {
                            if (p == null || p == root) return Quaternion.identity;
                            return humanOf.ContainsKey(p) ? sampled[p].Rot : ParentRot(p.parent) * rest[p].localRotation;
                        }
                        Matrix4x4 ParentMatrix(Transform? p)
                        {
                            if (p == null || p == root) return Matrix4x4.identity;
                            var r = rest[p];
                            var rot = humanOf.ContainsKey(p) ? Quaternion.Inverse(ParentRot(p.parent)) * sampled[p].Rot : r.localRotation;
                            var pos = p == hips ? ParentMatrix(p.parent).inverse.MultiplyPoint3x4(sampled[p].Pos) : r.localPosition;
                            return ParentMatrix(p.parent) * Matrix4x4.TRS(pos, rot, r.localScale);
                        }
                        foreach (var (bone, t) in bones)
                        {
                            var local = Quaternion.Inverse(ParentRot(t.parent)) * sampled[t].Rot;
                            rotations[bone][f] = UnitySpace.Rotation(local);
                        }
                        hipsPositions[f] = UnitySpace.Position(ParentMatrix(hips.parent).inverse.MultiplyPoint3x4(sampled[hips].Pos));
                    }
                    foreach (var kv in rotations) motion.Rotations[kv.Key] = kv.Value;
                    motion.Hips = hipsPositions;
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
                if (started) AnimationMode.StopAnimationMode();
                animator.applyRootMotion = applyRootMotion;
                foreach (var kv in rest)
                {
                    if (kv.Key == null) continue;
                    kv.Key.localPosition = kv.Value.localPosition;
                    kv.Key.localRotation = kv.Value.localRotation;
                    kv.Key.localScale = kv.Value.localScale;
                }
            }
            var poses = a.Gimmick.Poses;
            poses.Items.RemoveAll(i => !baked.Contains(i.Motion));
            if (poses.Items.Count == 0) a.Gimmick.Poses = null;
        }

        /// <summary>状態 1 つだけのアニメーターで、<paramref name="clip"/> を再生位置 <paramref name="normalizedTime"/>（0〜1）で当てる</summary>
        private static void Sample(Animator animator, PoseSource source, float normalizedTime)
        {
            var controller = new AnimatorController();
            controller.AddParameter(TimeParam, AnimatorControllerParameterType.Float);
            var parameters = controller.parameters;
            parameters[0].defaultFloat = normalizedTime;
            controller.parameters = parameters;
            controller.AddLayer("pose");
            var state = controller.layers[0].stateMachine.AddState("pose");
            state.motion = source.Clip;
            state.mirror = source.Mirror;
            state.writeDefaultValues = true;
            if (source.Scrub)
            {
                state.timeParameterActive = true;
                state.timeParameter = TimeParam;
            }
            var graph = PlayableGraph.Create("keshin pose");
            try
            {
                graph.SetTimeUpdateMode(DirectorUpdateMode.Manual);
                var output = AnimationPlayableOutput.Create(graph, "pose", animator);
                output.SetSourcePlayable(AnimatorControllerPlayable.Create(graph, controller));
                AnimationMode.BeginSampling();
                AnimationMode.SamplePlayableGraph(graph, 0, 0f);
                AnimationMode.EndSampling();
            }
            finally
            {
                graph.Destroy();
                Object.DestroyImmediate(controller);
            }
        }
    }
}
