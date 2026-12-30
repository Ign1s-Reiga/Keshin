#nullable enable
using System.Collections.Generic;
using UnityEditor.Animations;
using static Probe;
using PT = UnityEngine.AnimatorControllerParameterType;

public static partial class Scenarios
{
    // ------------------------------------------------------------ 表示・有効の切り替わりと、長さに比例する切り替え時間

    private static IEnumerable<Scenario> Discrete()
    {
        // 1. 切り替えの間に、表示（m_IsActive）と部品の有効（m_Enabled）がどこで変わるか。prop 2 は切り替えの進み
        {
            var (c, sm) = New("discrete_transition", ("h", PT.Bool, 0f));
            var a = State(sm, "A", Curves("offs", 1f, true, (0, 'a', 0f, 0f), (1, 'e', 0f, 0f), (2, 'v', 0f, 0f)));
            var b = State(sm, "B", Curves("ons", 1f, true, (0, 'a', 1f, 1f), (1, 'e', 1f, 1f), (2, 'v', 1f, 1f)));
            sm.defaultState = a;
            Fixed(a.AddTransition(b), 0.5f).AddCondition(AnimatorConditionMode.If, 0, "h");
            Fixed(b.AddTransition(a), 0.5f).AddCondition(AnimatorConditionMode.IfNot, 0, "h");
            var s = S("dc01_discrete_transition", c, 140);
            s.Props = 3;
            yield return s.At(10, "h", 1).At(70, "h", 0);
        }
        // 2. 1 次元のブレンドツリーで混ぜた部品の有効（m_Enabled）
        {
            var (c, tree) = Tree("enabled_blend", BlendTreeType.Simple1D, ("x", PT.Float, 0f));
            tree.blendParameter = "x";
            tree.AddChild(Curves("eon", 1f, true, (0, 'e', 1f, 1f)), 0f);
            tree.AddChild(Curves("eoff", 1f, true, (0, 'e', 0f, 0f)), 1f);
            yield return Grid("dc02_enabled_blend", c, 1, "x", null, Line(0f, 1f, 0.0625f));
        }
        // 3. 長さに比例する切り替え時間と状態の速さ（速さ 2、速さのパラメーター 2）
        foreach (var useParam in new[] { false, true })
        {
            var (c, sm) = New("relative_speed", ("h", PT.Bool, 0f), ("sp", PT.Float, 2f));
            var a = State(sm, "A", Clip("rs_a", 1f, true, (0, 1f, 1f)));
            var b = State(sm, "B", Clip("rs_b", 1f, true, (1, 1f, 1f)));
            sm.defaultState = a;
            if (useParam)
            {
                a.speedParameterActive = true;
                a.speedParameter = "sp";
            }
            else
            {
                a.speed = 2f;
            }
            var t = a.AddTransition(b);
            t.hasFixedDuration = false;
            t.duration = 0.5f;
            t.hasExitTime = false;
            t.AddCondition(AnimatorConditionMode.If, 0, "h");
            yield return S($"rd01_relative_speed_{(useParam ? "param" : "state")}", c, 80).At(10, "h", 1);
        }
        // 4. 材質の差し替え（参照の曲線）は、切り替えの間とブレンドツリーでどちらを採るか
        {
            var (c, sm) = New("material_transition", ("h", PT.Bool, 0f));
            var a = State(sm, "A", MaterialClip("mat_a", 1f, 0, "A"));
            var b = State(sm, "B", MaterialClip("mat_b", 1f, 0, "B"));
            sm.defaultState = a;
            Fixed(a.AddTransition(b), 0.5f).AddCondition(AnimatorConditionMode.If, 0, "h");
            Fixed(b.AddTransition(a), 0.5f).AddCondition(AnimatorConditionMode.IfNot, 0, "h");
            var s = S("dc03_material_transition", c, 140);
            s.Props = 1;
            s.Renderers = true;
            yield return s.At(10, "h", 1).At(70, "h", 0);
        }
        foreach (var three in new[] { false, true })
        {
            var (c, tree) = Tree("material_blend", BlendTreeType.Simple1D, ("x", PT.Float, 0f));
            tree.blendParameter = "x";
            tree.AddChild(MaterialClip("mat_a", 1f, 0, "A"), 0f);
            tree.AddChild(MaterialClip("mat_b", 1f, 0, "B"), 1f);
            if (three) tree.AddChild(MaterialClip("mat_c", 1f, 0, "C"), 2f);
            var s = Grid($"dc04_material_blend_{(three ? 3 : 2)}", c, 1, "x", null, Line(0f, three ? 2f : 1f, 0.0625f));
            s.Renderers = true;
            yield return s;
        }
        // 5. 子が材質を動かさないときの埋め方（材質は既定の「start」）
        {
            var (c, tree) = Tree("material_partial", BlendTreeType.Simple1D, ("x", PT.Float, 0f));
            tree.blendParameter = "x";
            tree.AddChild(MaterialClip("mat_a", 1f, 0, "A"), 0f);
            tree.AddChild(Clip("nomat", 1f, true, (0, 1f, 1f)), 1f);
            var s = Grid("dc05_material_partial", c, 1, "x", null, Line(0f, 1f, 0.0625f));
            s.Renderers = true;
            yield return s;
        }
        // 6. Any State の遷移の、長さに比例する切り替え時間（元は長さ 1・速さ 1、行き先は長さ 2・速さ 4）
        {
            var (c, sm) = New("relative_any", ("h", PT.Bool, 0f));
            var a = State(sm, "A", Clip("ra_a", 1f, true, (0, 1f, 1f)));
            var b = State(sm, "B", Clip("ra_b", 2f, true, (1, 1f, 1f)));
            b.speed = 4f;
            sm.defaultState = a;
            var t = sm.AddAnyStateTransition(b);
            t.hasFixedDuration = false;
            t.duration = 0.5f;
            t.hasExitTime = false;
            t.canTransitionToSelf = false;
            t.AddCondition(AnimatorConditionMode.If, 0, "h");
            yield return S("rd02_relative_any", c, 80).At(10, "h", 1);
        }
    }
}
