#nullable enable
using System.Collections.Generic;
using UnityEditor;
using UnityEditor.Animations;
using UnityEngine;
using static Probe;
using PT = UnityEngine.AnimatorControllerParameterType;

public static partial class Scenarios
{
    // ------------------------------------------------------------ レイヤー（2 回目）

    /// <summary>prop を x 軸 [x]・z 軸 [z] 度（y は 0）に回し続けるクリップの曲線</summary>
    private static (int, char, float, float)[] Euler(int prop, float x0, float x1, float z0, float z1) =>
        new[] { (prop, 'X', x0, x1), (prop, 'Y', 0f, 0f), (prop, 'Z', z0, z1) };

    private static (int, char, float, float)[] Join(params (int, char, float, float)[][] parts)
    {
        var list = new List<(int, char, float, float)>();
        foreach (var p in parts) list.AddRange(p);
        return list.ToArray();
    }

    private static IEnumerable<Scenario> Layers2()
    {
        // 4. 何も入っていないマスク（Transform が 0 個）と、いちばん上のレイヤーのマスク
        foreach (var which in new[] { "empty", "base" })
        {
            var (c, sm) = New("mask_more");
            var clip = Curves($"mask_{which}", 1f, false, (0, 'v', 1f, 1f), (0, 'x', 1f, 1f), (1, 'x', 1f, 1f));
            if (which == "base")
            {
                var layers = c.layers;
                layers[0].avatarMask = Mask("mask_base", ("", true), ("P1", true));
                c.layers = layers;
                State(c.layers[0].stateMachine, "Set", clip);
            }
            else
            {
                State(sm, "Base", null);
                State(Layer(c, "Masked", 1f, AnimatorLayerBlendingMode.Override, Mask("mask_empty")), "Set", clip);
            }
            var s = S($"ly04_mask_{which}", c, 5);
            yield return s;
        }
        // 5. 加算の回転と拡縮。下は z 軸 90 度・拡縮 2、加算は x 軸 0→60 度（基準は最初のフレーム）・拡縮 1→1.5
        foreach (var weight in new[] { 1f, 0.5f })
        {
            var (c, sm) = New("additive_rotation");
            State(sm, "Base", Curves("rot_base", 1f, false, Join(Euler(0, 0f, 0f, 90f, 90f), new[] { (0, 'S', 2f, 2f) })));
            var add = Curves("rot_add", 1f, true, Join(Euler(0, 0f, 60f, 0f, 0f), new[] { (0, 'S', 1f, 1.5f) }));
            State(Layer(c, "Add", weight, AnimatorLayerBlendingMode.Additive, null), "Add", add);
            var s = S($"ly05_additive_rotation_w{weight}", c, 70);
            s.Props = 1;
            s.Transforms = true;
            yield return s;
        }
        // 6. 加算の基準が 0 でない回転（基準 x 軸 30 度、そこから 30→90 度）
        {
            var (c, sm) = New("additive_rotation_ref");
            State(sm, "Base", Curves("rot_base2", 1f, false, Euler(0, 0f, 0f, 90f, 90f)));
            State(Layer(c, "Add", 1f, AnimatorLayerBlendingMode.Additive, null), "Add", Curves("rot_add2", 1f, true, Euler(0, 30f, 90f, 0f, 0f)));
            var s = S("ly06_additive_rotation_offset", c, 70);
            s.Props = 1;
            s.Transforms = true;
            yield return s;
        }
        // 7. 加算のレイヤーの Write Defaults。状態 A は prop 0、状態 B は prop 1 を動かす。下のレイヤーは両方を 0.5
        foreach (var wd in new[] { false, true })
        {
            var (c, sm) = New("additive_wd", ("b", PT.Bool, 0f));
            State(sm, "Base", Curves("wd_base", 1f, false, (0, 'v', 0.5f, 0.5f), (1, 'v', 0.5f, 0.5f)));
            var sm2 = Layer(c, "Add", 1f, AnimatorLayerBlendingMode.Additive, null);
            var a = State(sm2, "A", Curves("wd_a", 1f, true, (0, 'v', 0.2f, 0.6f)), wd);
            var b = State(sm2, "B", Curves("wd_b", 1f, true, (1, 'v', 0.1f, 0.4f)), wd);
            sm2.defaultState = a;
            Fixed(a.AddTransition(b), 0.25f).AddCondition(AnimatorConditionMode.If, 0, "b");
            var s = S($"ly07_additive_wd_{(wd ? "on" : "off")}", c, 100);
            s.Defaults = new[] { 0.1f, 0.1f };
            yield return s.At(40, "b", 1);
        }
        // 8. 加算のレイヤーのブレンドツリー（子ごとに最初のフレームが基準か）
        {
            var (c, sm) = New("additive_tree", ("x", PT.Float, 0.5f));
            State(sm, "Base", Curves("tree_base", 1f, false, (0, 'v', 0.5f, 0.5f)));
            var sm2 = Layer(c, "Add", 1f, AnimatorLayerBlendingMode.Additive, null);
            var tree = new BlendTree { name = "tree", blendType = BlendTreeType.Simple1D, blendParameter = "x", useAutomaticThresholds = false };
            AssetDatabase.AddObjectToAsset(tree, c);
            tree.AddChild(Curves("tree_a", 1f, true, (0, 'v', 0.2f, 0.4f)), 0f);
            tree.AddChild(Curves("tree_b", 1f, true, (0, 'v', 0.6f, 1.2f)), 1f);
            State(sm2, "Tree", tree);
            yield return Phases(S("ly08_additive_tree", c), 60, new[] { "x" }, new[] { 0.5f }, new[] { 0f }, new[] { 1f });
        }
        // 9. 加算のレイヤーの表示とマテリアル
        {
            var (c, sm) = New("additive_switch");
            State(sm, "Base", MaterialClip("sw_base", 1f, 0, "A"));
            var sm2 = Layer(c, "Add", 1f, AnimatorLayerBlendingMode.Additive, null);
            var clip = Curves("sw_add", 1f, true, (1, 'a', 0f, 0f));
            var swap = MaterialClip("sw_mat", 1f, 0, "B");
            foreach (var binding in AnimationUtility.GetObjectReferenceCurveBindings(swap)) AnimationUtility.SetObjectReferenceCurve(clip, binding, AnimationUtility.GetObjectReferenceCurve(swap, binding));
            State(sm2, "Add", clip);
            var s = S("ly09_additive_switch", c, 10);
            s.Renderers = true;
            yield return s;
        }
        // 10. 重みの小さい上書きのレイヤーで、表示とマテリアルはどちらを採るか（重み 0.25・0.5・0.75）
        foreach (var weight in new[] { 0.25f, 0.5f, 0.75f })
        {
            var (c, sm) = New("override_switch");
            State(sm, "Base", null);
            var clip = Curves("ov_add", 1f, true, (1, 'a', 0f, 0f));
            var swap = MaterialClip("ov_mat", 1f, 0, "B");
            foreach (var binding in AnimationUtility.GetObjectReferenceCurveBindings(swap)) AnimationUtility.SetObjectReferenceCurve(clip, binding, AnimationUtility.GetObjectReferenceCurve(swap, binding));
            State(Layer(c, "Over", weight, AnimatorLayerBlendingMode.Override, null), "Over", clip);
            var s = S($"ly10_override_switch_w{weight}", c, 10);
            s.Renderers = true;
            yield return s;
        }
        // 11. 加算の基準のクリップが動かさない値（基準は prop 1 だけ。prop 0 の基準は何か）
        {
            var (c, sm) = New("additive_ref_missing");
            State(sm, "Base", Curves("refm_base", 1f, false, (0, 'v', 0.5f, 0.5f)));
            var clip = Curves("refm_add", 1f, true, (0, 'v', 0.2f, 1.2f), (1, 'v', 0.3f, 0.3f));
            var reference = Curves("refm_ref", 1f, false, (1, 'v', 0.7f, 0.7f));
            var settings = AnimationUtility.GetAnimationClipSettings(clip);
            settings.hasAdditiveReferencePose = true;
            settings.additiveReferencePoseClip = reference;
            settings.additiveReferencePoseTime = 0f;
            AnimationUtility.SetAnimationClipSettings(clip, settings);
            State(Layer(c, "Add", 1f, AnimatorLayerBlendingMode.Additive, null), "Add", clip);
            var s = S("ly11_additive_reference_missing", c, 40);
            s.Defaults = new[] { 0.1f, 0.05f };
            yield return s;
        }
    }
}
