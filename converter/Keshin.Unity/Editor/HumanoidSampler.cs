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
    /// <summary>
    /// Humanoid のクリップを Unity 自身に流させ、アバター（書き出し用の複製）の骨の姿勢を取り出す（状態のモーションと寝姿勢で使う）。
    /// <list type="bullet">
    /// <item>状態 1 つだけのアニメーターを作ってクリップと反転を入れ、再生位置をパラメーターで決めて、AnimationMode でアバターに当てる。Root Motion は切る（VRChat と同じ）。
    /// アバターの筋肉の範囲と、クリップの設定（Root Transform の Bake Into Pose・Based Upon、ループ、反転など）が、Unity が流すときと同じに効く</item>
    /// <item>取り出すのは、アバターの根から見た Humanoid の骨の回転と、hips の骨の位置。Humanoid でないノードは初期姿勢にあるものとして、骨のローカルの回転と
    /// hips の骨のローカルの位置に直す（Mod ではほかのノードは初期姿勢なので、根から見た姿勢が同じになる）</item>
    /// <item>体の重心の前後左右を決めて渡したときは、回転と高さは Unity のまま、重心の前後左右だけを <see cref="HumanPoseHandler"/> で置き直す</item>
    /// <item>クリップの Humanoid でない曲線（物体の表示など）は使わない</item>
    /// <item>使い終わったら <see cref="Dispose"/> で AnimationMode を止め、すべてのノードの姿勢と Root Motion の設定を戻す</item>
    /// </list>
    /// </summary>
    internal sealed class HumanoidSampler : IDisposable
    {
        private const string TimeParam = "keshinTime";

        private readonly Animator animator;
        private readonly Transform root;
        private readonly Transform hips;
        private readonly List<(K.HumanBone Bone, Transform Transform)> bones;
        private readonly Dictionary<Transform, K.HumanBone> humanOf;
        private readonly Dictionary<Transform, (Vector3 localPosition, Quaternion localRotation, Vector3 localScale)> rest;
        private readonly bool applyRootMotion;
        private readonly bool started;
        private HumanPoseHandler? handler;
        private HumanPose pose = new HumanPose { muscles = new float[HumanTrait.MuscleCount] };

        private HumanoidSampler(Animator animator, AvatarReader reader, Transform hips)
        {
            this.animator = animator;
            root = animator.transform;
            this.hips = hips;
            bones = reader.Avatar.Humanoid.Select(kv => (Bone: kv.Key, Transform: reader.Transforms[kv.Value])).ToList();
            humanOf = bones.ToDictionary(b => b.Transform, b => b.Bone);
            // 当てる前の、すべてのノードのローカルの姿勢（Humanoid でないノードはこのまま使う）
            rest = root.GetComponentsInChildren<Transform>(true).ToDictionary(t => t, t => (t.localPosition, t.localRotation, t.localScale));
            applyRootMotion = animator.applyRootMotion;
            started = !AnimationMode.InAnimationMode();
            if (started) AnimationMode.StartAnimationMode();
            animator.applyRootMotion = false;
        }

        /// <summary>アバターの根に Humanoid の Animator があり、hips の骨があれば作る。無ければ null</summary>
        public static HumanoidSampler? Create(GameObject avatar, AvatarReader reader)
        {
            var animator = avatar.GetComponent<Animator>();
            if (animator == null || animator.avatar == null || !animator.avatar.isHuman || !reader.Avatar.Humanoid.TryGetValue(K.HumanBone.Hips, out var hipsNode)) return null;
            return new HumanoidSampler(animator, reader, reader.Transforms[hipsNode]);
        }

        /// <summary>
        /// <paramref name="clip"/> を <paramref name="frames"/> フレームに焼く。フレーム f は再生位置 <paramref name="normalizedTime"/>(f)（0〜1）の姿勢。
        /// <paramref name="bodyXZ"/> があれば、フレーム f の体の重心の前後左右（<see cref="HumanPose.bodyPosition"/> の x と z。Unity の正規化した値）をそれにする
        /// </summary>
        public K.AvatarMotion Bake(string name, AnimationClip clip, bool mirror, int frames, bool loop, Func<int, float> normalizedTime, Func<int, Vector2>? bodyXZ = null)
        {
            var motion = new K.AvatarMotion(name, frames) { Loop = loop };
            var rotations = bones.ToDictionary(b => b.Bone, _ => new N.Quaternion[frames]);
            var hipsPositions = new N.Vector3[frames];
            for (var f = 0; f < frames; f++)
            {
                Sample(clip, mirror, normalizedTime(f));
                // 根から見た Humanoid の骨の回転と位置
                var sampled = bones.ToDictionary(b => b.Transform, b => (Rot: Quaternion.Inverse(root.rotation) * b.Transform.rotation, Pos: root.InverseTransformPoint(b.Transform.position)));
                if (bodyXZ != null)
                {
                    // 重心の前後左右だけを置き直し、動いた hips の位置を使う（回転は Unity が当てたもののまま）
                    var body = bodyXZ(f);
                    handler ??= new HumanPoseHandler(animator.avatar, root);
                    handler.GetHumanPose(ref pose);
                    pose.bodyPosition = new Vector3(body.x, pose.bodyPosition.y, body.y);
                    handler.SetHumanPose(ref pose);
                    sampled[hips] = (sampled[hips].Rot, root.InverseTransformPoint(hips.position));
                }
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
            return motion;
        }

        /// <summary>状態 1 つだけのアニメーターで、<paramref name="clip"/> を再生位置 <paramref name="normalizedTime"/>（0〜1）で当てる</summary>
        private void Sample(AnimationClip clip, bool mirror, float normalizedTime)
        {
            var controller = new AnimatorController();
            controller.AddParameter(TimeParam, AnimatorControllerParameterType.Float);
            var parameters = controller.parameters;
            parameters[0].defaultFloat = normalizedTime;
            controller.parameters = parameters;
            controller.AddLayer("sample");
            var state = controller.layers[0].stateMachine.AddState("sample");
            state.motion = clip;
            state.mirror = mirror;
            state.writeDefaultValues = true;
            state.timeParameterActive = true;
            state.timeParameter = TimeParam;
            var graph = PlayableGraph.Create("keshin sample");
            try
            {
                graph.SetTimeUpdateMode(DirectorUpdateMode.Manual);
                var output = AnimationPlayableOutput.Create(graph, "sample", animator);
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

        public void Dispose()
        {
            handler?.Dispose();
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
    }
}
