using System;
using System.Collections.Generic;
using System.Linq;
using UnityEditor;
using UnityEditor.Animations;
using UnityEngine;
using MotionSet = Keshin.Format.Model.MotionSet;

namespace Keshin.Unity
{
    /// <summary>
    /// アバター自身のモーションの枠（設計書「Unity アドオンの作り方」）。番号は Keshin.Format の <see cref="MotionSet.Names"/> の並びと同じ
    /// </summary>
    internal static class MotionSlots
    {
        public static readonly string[] Labels = { "待機", "歩き", "走り", "しゃがみ", "しゃがみ歩き", "跳ぶ", "落ちる", "座る", "飛行" };

        public const int Idle = 0, Walk = 1, Run = 2, CrouchIdle = 3, CrouchWalk = 4, Jump = 5, Fall = 6, Sit = 7, Fly = 8;

        public static int Count => MotionSet.Names.Count;

        public static string Key(int slot) => MotionSet.Names[slot];

        /// <summary>
        /// 使えるモーションか。Humanoid のモーションで、曲線があり、VRChat SDK の中のもの（Packages/com.vrchat. の下にあるものと、名前が proxy_ で始まるもの）でないこと。
        /// SDK のモーションは SDK の規約で VRChat の外では使えない
        /// </summary>
        public static bool Usable(AnimationClip? clip, out string why)
        {
            why = "";
            if (clip == null) return false;
            if (IsSdk(clip))
            {
                why = "VRChat SDK のモーションは VRChat の外では使えません";
                return false;
            }
            if (!clip.humanMotion)
            {
                why = "Humanoid のモーションではありません";
                return false;
            }
            if (AnimationUtility.GetCurveBindings(clip).Length == 0)
            {
                why = "曲線がありません";
                return false;
            }
            return true;
        }

        public static bool Usable(AnimationClip? clip) => Usable(clip, out _);

        /// <summary>VRChat SDK の中のモーション（Packages/com.vrchat. の下にあるものと、名前が proxy_ で始まるもの）</summary>
        public static bool IsSdk(AnimationClip clip) =>
            clip.name.StartsWith("proxy_", StringComparison.Ordinal) || (AssetDatabase.GetAssetPath(clip) ?? "").StartsWith("Packages/com.vrchat.", StringComparison.Ordinal);
    }

    /// <summary>
    /// Base レイヤー（アバターの記述子の Base と、Modular Avatar の Merge Animator で Base に入るもの）から、枠を埋めるモーションを選ぶ。
    /// 選んだものは画面で差し替えられる。
    /// <list type="bullet">
    /// <item>立っている状態（名前に Stand を含み、Crouch・Prone を含まないもの）の下にある 2 次元のブレンドツリー（名前に Crouch・Prone を含まないもの）から、
    /// 真ん中（速さ 0）のものを待機、前へいちばん近いものを歩き、いちばん遠いものを走りにする。前へ進むものが VRChat SDK のものだけでも、真ん中が使えれば待機にする</item>
    /// <item>しゃがみ（名前に Crouch を含む状態の下の、名前に Stand・Prone を含まない 2 次元のブレンドツリー）も同じように、待機をしゃがみ、前をしゃがみ歩きにする。
    /// VRChat の標準の形を写したアニメーターでは、ブレンドツリーの名前が「Blend Tree」のままのことがある</item>
    /// <item>跳ぶ（Hop・Jump）・落ちる（LongFall、なければ Fall）・座る（Sit）は、状態の名前で探し、ブレンドツリーなら最初に使えるモーション</item>
    /// <item>飛行は、名前に Hover か Fly を含み Stand を含む状態、なければ Hover か Fly を含む状態。飛行のほかの枠では、名前に Hover・Fly を含む状態とモーションは使わない</item>
    /// <item>2 次元のブレンドツリーがいくつもあるときは、前へ進むものがあるものを先にし、その中で名前に DT・Desktop を含むものを先に、VR を含むものを後にする</item>
    /// <item>1 次元のブレンドツリーは、高さの値（名前に Upright か Height を含むもの）で混ぜるなら値が 1 にいちばん近い子（立っている高さ）、ほかは最初の子を使う。2 次元なら真ん中にいちばん近い子</item>
    /// <item>合う状態はあったのに VRChat SDK のモーションしか無くて空になった枠には、そのことを <see cref="Found.From"/> に書く（同梱のモーションを使う）</item>
    /// </list>
    /// </summary>
    internal static class BaseLayerMotions
    {
        private const string DescriptorType = "VRC.SDK3.Avatars.Components.VRCAvatarDescriptor";
        private const string MergeAnimatorType = "nadena.dev.modular_avatar.core.ModularAvatarMergeAnimator";
        private const string SdkNote = "VRChat 標準のモーション（proxy_）なので、同梱のものを使います";

        /// <summary>2 次元のブレンドツリーで、待機と見なす子の位置の広さ（真ん中からの距離）</summary>
        private const float CenterRadius = 0.1f;

        public sealed class Found
        {
            public AnimationClip?[] Clips { get; } = new AnimationClip?[MotionSlots.Count];

            /// <summary>枠ごとに、どこから取ったか（空の枠なら、空になった理由。無ければ空の文字列か null）</summary>
            public string[] From { get; } = new string[MotionSlots.Count];

            public List<string> Notes { get; } = new List<string>();
        }

        public static Found Find(GameObject avatar)
        {
            var found = new Found();
            var controllers = Controllers(avatar, found.Notes);
            if (controllers.Count == 0)
            {
                found.Notes.Add("Base レイヤーに自分のアニメーターがありません（VRChat の標準のまま）。同梱のモーションを使います");
                return found;
            }
            return Choose(found, controllers);
        }

        /// <summary>指定したアニメーター（モーション集の Base 用のものなど）から選ぶ</summary>
        public static Found FromController(RuntimeAnimatorController c)
        {
            var found = new Found();
            var overrides = c as AnimatorOverrideController;
            if ((overrides != null ? overrides.runtimeAnimatorController : c) is AnimatorController controller)
            {
                found.Notes.Add($"指定したアニメーター: {controller.name}");
                return Choose(found, new List<(AnimatorController, AnimatorOverrideController?)> { (controller, overrides) });
            }
            found.Notes.Add($"{c.name} はアニメーターとして読めません");
            return found;
        }

        private static Found Choose(Found found, List<(AnimatorController, AnimatorOverrideController?)> controllers)
        {
            var states = new List<(string Name, Motion? Motion, AnimatorOverrideController? Overrides)>();
            foreach (var (controller, overrides) in controllers)
            {
                foreach (var layer in controller.layers) Collect(layer.stateMachine, states, overrides);
            }

            bool Standing(string s) => Ground(s) && !Has(s, "crouch") && !Has(s, "prone");
            Locomotion(found, states, s => Standing(s) && Has(s, "stand"), Standing, MotionSlots.Idle, MotionSlots.Walk, MotionSlots.Run);
            Locomotion(found, states, s => Ground(s) && Has(s, "crouch"), t => Ground(t) && !Has(t, "stand") && !Has(t, "prone"), MotionSlots.CrouchIdle, MotionSlots.CrouchWalk, -1);
            Single(found, states, MotionSlots.Jump, true, s => Ground(s) && (Has(s, "hop") || Has(s, "jump")));
            Single(found, states, MotionSlots.Fall, true, s => Ground(s) && Has(s, "longfall"), s => Ground(s) && Has(s, "fall"));
            Single(found, states, MotionSlots.Sit, true, s => Ground(s) && Has(s, "sit"));
            Single(found, states, MotionSlots.Fly, false, s => !Ground(s) && Has(s, "stand"), s => !Ground(s));
            return found;
        }

        private static bool Has(string name, string part) => name.IndexOf(part, StringComparison.OrdinalIgnoreCase) >= 0;

        /// <summary>飛んでいない状態（名前に Hover も Fly も含まない）</summary>
        private static bool Ground(string name) => !Has(name, "hover") && !Has(name, "fly");

        /// <summary>Base のアニメーター（上書きのアニメーターなら、その元と上書きの対応）</summary>
        private static List<(AnimatorController, AnimatorOverrideController?)> Controllers(GameObject avatar, List<string> notes)
        {
            var result = new List<(AnimatorController, AnimatorOverrideController?)>();
            void Add(RuntimeAnimatorController? c, string from)
            {
                var overrides = c as AnimatorOverrideController;
                var controller = (overrides != null ? overrides.runtimeAnimatorController : c) as AnimatorController;
                if (controller == null) return;
                result.Add((controller, overrides));
                notes.Add($"{from}: {controller.name}");
            }
            foreach (var c in avatar.GetComponentsInChildren<MonoBehaviour>(true))
            {
                if (c == null) continue;
                var type = c.GetType().FullName;
                if (type == DescriptorType)
                {
                    var so = new SerializedObject(c);
                    if (!(so.FindProperty("customizeAnimationLayers")?.boolValue ?? false)) continue;
                    var layers = so.FindProperty("baseAnimationLayers");
                    if (layers == null) continue;
                    for (var i = 0; i < layers.arraySize; i++)
                    {
                        var layer = layers.GetArrayElementAtIndex(i);
                        if (layer.FindPropertyRelative("type")?.intValue != 0 || (layer.FindPropertyRelative("isDefault")?.boolValue ?? true)) continue;
                        Add(layer.FindPropertyRelative("animatorController")?.objectReferenceValue as RuntimeAnimatorController, "アバターの Base レイヤー");
                    }
                }
                else if (type == MergeAnimatorType)
                {
                    var so = new SerializedObject(c);
                    if (so.FindProperty("layerType")?.intValue != 0) continue;
                    Add(so.FindProperty("animator")?.objectReferenceValue as RuntimeAnimatorController, $"Modular Avatar の Merge Animator（{c.gameObject.name}）");
                }
            }
            return result;
        }

        private static void Collect(AnimatorStateMachine sm, List<(string, Motion?, AnimatorOverrideController?)> states, AnimatorOverrideController? overrides)
        {
            foreach (var s in sm.states) states.Add((s.state.name, s.state.motion, overrides));
            foreach (var child in sm.stateMachines) Collect(child.stateMachine, states, overrides);
        }

        private static AnimationClip? Resolve(AnimationClip? clip, AnimatorOverrideController? overrides)
        {
            if (clip == null || overrides == null) return clip;
            var replaced = overrides[clip];
            return replaced != null ? replaced : clip;
        }

        /// <summary>下に VRChat SDK のモーションがあるか</summary>
        private static bool HasSdk(Motion? m, AnimatorOverrideController? overrides)
        {
            if (m is AnimationClip clip) return MotionSlots.IsSdk(Resolve(clip, overrides)!);
            return m is BlendTree tree && tree.children.Any(c => HasSdk(c.motion, overrides));
        }

        private static void Set(Found found, int slot, AnimationClip clip, string from)
        {
            found.Clips[slot] = clip;
            found.From[slot] = from;
        }

        /// <summary>空のままの枠に、VRChat SDK のモーションしか無かったことを書く</summary>
        private static void NoteSdk(Found found, int slot)
        {
            if (found.Clips[slot] == null && string.IsNullOrEmpty(found.From[slot])) found.From[slot] = SdkNote;
        }

        /// <summary>ブレンドツリーなら、<see cref="Ordered"/> の順に子を見て最初に使えるモーション。<paramref name="ground"/> なら名前に Hover・Fly を含むモーションは使わない</summary>
        private static AnimationClip? FirstClip(Motion? m, AnimatorOverrideController? overrides, bool ground = false)
        {
            if (m is AnimationClip clip)
            {
                var c = Resolve(clip, overrides);
                return MotionSlots.Usable(c) && !(ground && !Ground(c!.name)) ? c : null;
            }
            if (m is BlendTree tree)
            {
                foreach (var child in Ordered(tree))
                {
                    var c = FirstClip(child.motion, overrides, ground);
                    if (c != null) return c;
                }
            }
            return null;
        }

        /// <summary>子を見る順。高さで混ぜる 1 次元のものは値が 1 に近い順、ほかの 1 次元のものはそのまま、2 次元のものは真ん中に近い順</summary>
        private static IEnumerable<ChildMotion> Ordered(BlendTree tree)
        {
            if (tree.blendType == BlendTreeType.Simple1D)
            {
                return Has(tree.blendParameter, "upright") || Has(tree.blendParameter, "height") ? tree.children.OrderBy(c => Mathf.Abs(c.threshold - 1f)) : (IEnumerable<ChildMotion>)tree.children;
            }
            if (tree.blendType == BlendTreeType.Direct) return tree.children;
            return tree.children.OrderBy(c => c.position.sqrMagnitude);
        }

        private static bool IsDirectional(BlendTree t) =>
            t.blendType == BlendTreeType.SimpleDirectional2D || t.blendType == BlendTreeType.FreeformDirectional2D || t.blendType == BlendTreeType.FreeformCartesian2D;

        /// <summary>下にある 2 次元のブレンドツリー（向きと速さで混ぜるもの）をすべて集める</summary>
        private static void Directional(Motion? m, List<BlendTree> found)
        {
            if (!(m is BlendTree tree) || found.Contains(tree)) return;
            if (IsDirectional(tree)) found.Add(tree);
            foreach (var child in tree.children) Directional(child.motion, found);
        }

        private static int Preference(BlendTree t) => Has(t.name, "DT") || Has(t.name, "Desktop") ? 0 : Has(t.name, "VR") ? 2 : 1;

        /// <summary>前（+Y の向き）へ進む子。横へずれる向きは除く</summary>
        private static IEnumerable<ChildMotion> Ahead(BlendTree tree) => tree.children.Where(c => c.position.y > 0.05f && Mathf.Abs(c.position.x) <= 0.5f * c.position.y);

        /// <summary>真ん中（速さ 0）の子</summary>
        private static IEnumerable<ChildMotion> Center(BlendTree tree) => tree.children.Where(c => c.position.sqrMagnitude <= CenterRadius * CenterRadius);

        /// <summary>前（+Y の向き）へ進む子のモーションを、近い順に。横へずれる向きは除く</summary>
        private static List<AnimationClip> Forward(BlendTree tree, AnimatorOverrideController? overrides) => Ahead(tree)
            .OrderBy(c => c.position.y)
            .Select(c => FirstClip(c.motion, overrides))
            .Where(c => c != null)
            .Select(c => c!)
            .ToList();

        /// <summary>真ん中の子のうち、最初に使えるモーション（前へ進むものと同じなら使わない）</summary>
        private static AnimationClip? Still(BlendTree tree, AnimatorOverrideController? overrides, List<AnimationClip> forward) => Center(tree)
            .OrderBy(c => c.position.sqrMagnitude)
            .Select(c => FirstClip(c.motion, overrides))
            .FirstOrDefault(c => c != null && !forward.Contains(c!));

        private static void Locomotion(Found found, List<(string Name, Motion? Motion, AnimatorOverrideController? Overrides)> states, Func<string, bool> match, Func<string, bool> treeOk, int idle, int walk, int run)
        {
            var candidates = new List<(string State, BlendTree Tree, AnimationClip? Still, List<AnimationClip> Forward)>();
            var plain = new List<(string State, Motion? Motion, AnimatorOverrideController? Overrides)>();
            bool sdkStill = false, sdkForward = false;
            foreach (var (name, motion, overrides) in states.Where(s => match(s.Name)))
            {
                var trees = new List<BlendTree>();
                Directional(motion, trees);
                if (trees.Count == 0) plain.Add((name, motion, overrides));
                foreach (var t in trees)
                {
                    if (!treeOk(t.name)) continue;
                    var forward = Forward(t, overrides);
                    var still = Still(t, overrides, forward);
                    if (forward.Count > 0 || still != null) candidates.Add((name, t, still, forward));
                    sdkStill |= Center(t).Any(c => HasSdk(c.motion, overrides));
                    sdkForward |= Ahead(t).Any(c => HasSdk(c.motion, overrides));
                }
            }
            if (candidates.Count > 0)
            {
                var best = candidates.OrderBy(c => c.Forward.Count > 0 ? 0 : 1).ThenBy(c => Preference(c.Tree)).First();
                var from = $"状態「{best.State}」のブレンドツリー「{best.Tree.name}」";
                if (best.Still != null) Set(found, idle, best.Still, from);
                if (best.Forward.Count > 0)
                {
                    Set(found, walk, best.Forward[0], from);
                    if (run >= 0) Set(found, run, best.Forward[best.Forward.Count - 1], from);
                }
            }
            else
            {
                // ブレンドツリーの無い状態なら、その状態のモーションを待機にする
                foreach (var (name, motion, overrides) in plain)
                {
                    var only = FirstClip(motion, overrides);
                    if (only == null) continue;
                    Set(found, idle, only, $"状態「{name}」");
                    break;
                }
            }
            if (sdkStill) NoteSdk(found, idle);
            if (sdkForward)
            {
                NoteSdk(found, walk);
                if (run >= 0) NoteSdk(found, run);
            }
        }

        private static void Single(Found found, List<(string Name, Motion? Motion, AnimatorOverrideController? Overrides)> states, int slot, bool ground, params Func<string, bool>[] matches)
        {
            var sdk = false;
            foreach (var match in matches)
            {
                foreach (var (name, motion, overrides) in states.Where(s => match(s.Name)))
                {
                    var clip = FirstClip(motion, overrides, ground);
                    if (clip == null)
                    {
                        sdk |= HasSdk(motion, overrides);
                        continue;
                    }
                    Set(found, slot, clip, $"状態「{name}」");
                    return;
                }
            }
            if (sdk) NoteSdk(found, slot);
        }
    }
}
