#nullable enable
using System.Collections.Generic;
using System.Linq;
using UnityEditor;
using UnityEditor.Animations;
using UnityEngine;
using static Probe;
using PT = UnityEngine.AnimatorControllerParameterType;

public static partial class Scenarios
{
    // ------------------------------------------------------------ ブレンドツリー（2 回目）

    /// <summary>prop [prop] を長さ [length] 秒で 0 から 1 へ上げる、繰り返すクリップ（子の再生位置を見る）</summary>
    private static AnimationClip Ramp(int prop, float length) => Clip($"ramp{prop}_{length}", length, true, (prop, 0f, 1f));

    private static void Normalized(BlendTree tree, bool normalized)
    {
        var so = new SerializedObject(tree);
        var prop = so.FindProperty("m_NormalizedBlendValues");
        if (prop == null) return;
        prop.boolValue = normalized;
        so.ApplyModifiedPropertiesWithoutUndo();
    }

    private static void DirectParameters(BlendTree tree, params string[] names)
    {
        var ch = tree.children;
        for (var k = 0; k < names.Length; k++) ch[k].directBlendParameter = names[k];
        tree.children = ch;
    }

    /// <summary>[frames] フレームごとに、値の組を順に入れる</summary>
    private static Scenario Phases(Scenario s, int frames, string[] names, params float[][] values)
    {
        for (var k = 0; k < values.Length; k++)
            for (var n = 0; n < names.Length; n++)
                s.At(k * frames + 1, names[n], values[k][n]);
        s.Frames = values.Length * frames;
        return s;
    }

    private static IEnumerable<Scenario> BlendTrees2()
    {
        // 12. ダイレクトの状態の長さ（重みの和が 1 でないとき・0 のとき）
        foreach (var normalized in new[] { false, true })
        {
            var (c, tree) = Tree("direct_lengths", BlendTreeType.Direct, ("p0", PT.Float, 0f), ("p1", PT.Float, 0f));
            tree.AddChild(Ramp(0, 1f));
            tree.AddChild(Ramp(1, 2f));
            DirectParameters(tree, "p0", "p1");
            Normalized(tree, normalized);
            var s = S($"bt12_direct_lengths_{(normalized ? "normalized" : "raw")}", c);
            yield return Phases(s, 60, new[] { "p0", "p1" }, new[] { 0.2f, 0.2f }, new[] { 1f, 1f }, new[] { 0f, 0f }, new[] { 2f, 0f }, new[] { 0.3f, 0f }, new[] { 0.5f, 1.5f });
        }
        // 13. 入れ子のブレンドツリーの長さ（ダイレクトの中の 1 次元）
        {
            var (c, tree) = Tree("nested_lengths", BlendTreeType.Direct, ("p0", PT.Float, 0f), ("p1", PT.Float, 0f), ("x", PT.Float, 0f));
            var inner = tree.CreateBlendTreeChild(0f);
            inner.blendType = BlendTreeType.Simple1D;
            inner.blendParameter = "x";
            inner.useAutomaticThresholds = false;
            inner.AddChild(Ramp(0, 1f), 0f);
            inner.AddChild(Ramp(1, 3f), 1f);
            tree.AddChild(Ramp(2, 2f));
            DirectParameters(tree, "p0", "p1");
            var s = S("bt13_nested_lengths", c);
            s.Props = 3;
            yield return Phases(s, 60, new[] { "p0", "p1", "x" }, new[] { 1f, 0f, 0f }, new[] { 1f, 0f, 1f }, new[] { 1f, 0f, 0.5f }, new[] { 0.5f, 0.5f, 1f }, new[] { 1f, 1f, 0.5f });
        }
        // 14. 2 次元の状態の長さ
        {
            var (c, tree) = Tree("lengths_2d", BlendTreeType.FreeformCartesian2D, ("x", PT.Float, 0f), ("y", PT.Float, 0f));
            tree.blendParameter = "x";
            tree.blendParameterY = "y";
            var points = new[] { new Vector2(0, 0), new Vector2(1, 0), new Vector2(0, 1), new Vector2(1, 1) };
            for (var k = 0; k < 4; k++) tree.AddChild(Ramp(k, k + 1f), points[k]);
            var s = S("bt14_lengths_2d", c);
            s.Props = 4;
            yield return Phases(s, 60, new[] { "x", "y" }, new[] { 0f, 0f }, new[] { 1f, 0f }, new[] { 0.5f, 0.5f }, new[] { 0.25f, 0.75f }, new[] { 2f, 2f });
        }
        // 15. 子の速さ（Time Scale）
        {
            var (c, tree) = Tree("timescale", BlendTreeType.Simple1D, ("x", PT.Float, 0f));
            tree.blendParameter = "x";
            tree.AddChild(Ramp(0, 1f), 0f);
            tree.AddChild(Ramp(1, 1f), 1f);
            var ch = tree.children;
            ch[1].timeScale = 2f;
            tree.children = ch;
            yield return Phases(S("bt15_timescale", c), 60, new[] { "x" }, new[] { 0f }, new[] { 1f }, new[] { 0.5f }, new[] { 0.25f });
        }
        // 16. 子の周期のずれ（Cycle Offset）
        {
            var (c, tree) = Tree("cycleoffset", BlendTreeType.Simple1D, ("x", PT.Float, 0f));
            tree.blendParameter = "x";
            tree.AddChild(Ramp(0, 1f), 0f);
            tree.AddChild(Ramp(1, 1f), 1f);
            var ch = tree.children;
            ch[1].cycleOffset = 0.25f;
            tree.children = ch;
            yield return Phases(S("bt16_cycleoffset", c), 60, new[] { "x" }, new[] { 1f }, new[] { 0.5f });
        }
        // 17. 空の子（モーションなし）・カーブのないクリップ・長さ 0 のクリップ
        foreach (var kind in new[] { "null", "nocurves", "zero" })
        {
            var (c, tree) = Tree("empty_child", BlendTreeType.Simple1D, ("x", PT.Float, 0f));
            tree.blendParameter = "x";
            Motion? first = kind switch
            {
                "nocurves" => Clip("nocurves", 0f, false),
                "zero" => Clip("zero", 0f, false, (0, 1f, 1f)),
                _ => Ramp(0, 1f),
            };
            tree.AddChild(first, 0f);
            tree.AddChild(Ramp(1, 2f), 1f);
            if (kind == "null")
            {
                var ch = tree.children;
                ch[0].motion = null;
                tree.children = ch;
            }
            var s = S($"bt17_empty_child_{kind}", c);
            s.Defaults = new[] { 0.5f, 0.5f };
            yield return Phases(s, 60, new[] { "x" }, new[] { 0f }, new[] { 0.5f }, new[] { 1f });
        }
        // 18. Write Defaults OFF のブレンドツリーで、子が動かさない値は何で埋めるか（1 次元・ダイレクト）
        foreach (var type in new[] { BlendTreeType.Simple1D, BlendTreeType.Direct })
        {
            foreach (var wd in new[] { false, true })
            {
                var (c, sm) = New("wd_tree", ("h", PT.Bool, 0f), ("x", PT.Float, 0.5f), ("p0", PT.Float, 0.5f), ("p1", PT.Float, 0f));
                var p = State(sm, "P", Clip("before", 1f, true, (0, 0.9f, 0.9f), (1, 0.9f, 0.9f), (2, 0.9f, 0.9f)), wd);
                sm.defaultState = p;
                c.CreateBlendTreeInController("T", out var tree, 0);
                var t = sm.states.Select(x => x.state).First(x => x.name == "T");
                t.writeDefaultValues = wd;
                tree.blendType = type;
                tree.blendParameter = "x";
                tree.useAutomaticThresholds = false;
                if (type == BlendTreeType.Simple1D)
                {
                    tree.AddChild(Clip("only0", 1f, true, (0, 1f, 1f)), 0f);
                    tree.AddChild(Clip("only1", 1f, true, (1, 1f, 1f)), 1f);
                }
                else
                {
                    tree.AddChild(Clip("only0", 1f, true, (0, 1f, 1f)));
                    tree.AddChild(Clip("only1", 1f, true, (1, 1f, 1f)));
                    DirectParameters(tree, "p0", "p1");
                }
                Fixed(p.AddTransition(t), 0f).AddCondition(AnimatorConditionMode.If, 0, "h");
                var s = S($"bt18_wd_{type}_{(wd ? "on" : "off")}", c, 100);
                s.Props = 3;
                s.Defaults = new[] { 0.2f, 0.2f, 0.2f };
                yield return s.At(20, "h", 1).At(50, "x", 0.25f).At(50, "p0", 0.25f).At(50, "p1", 0.5f).At(80, "p0", 0f).At(80, "p1", 0f);
            }
        }
        // 19. 1 次元の中のダイレクト（重みの和が 1 より小さい）の長さと、既定値の埋め方
        {
            var (c, tree) = Tree("nested_direct_in_1d", BlendTreeType.Simple1D, ("x", PT.Float, 0.5f), ("p0", PT.Float, 0.4f));
            tree.blendParameter = "x";
            var inner = tree.CreateBlendTreeChild(0f);
            inner.blendType = BlendTreeType.Direct;
            inner.AddChild(Ramp(0, 1f));
            DirectParameters(inner, "p0");
            tree.AddChild(Ramp(1, 3f), 1f);
            var s = S("bt19_nested_direct_in_1d", c);
            s.Props = 3;
            s.Defaults = new[] { 0.5f, 0.5f, 0.5f };
            yield return Phases(s, 60, new[] { "x", "p0" }, new[] { 0.5f, 0.4f }, new[] { 0f, 0.4f }, new[] { 0.25f, 0f });
        }
        // 20. 表示（m_IsActive）を混ぜたとき、どこで切り替わるか
        {
            var (c, tree) = Tree("active_blend", BlendTreeType.Simple1D, ("x", PT.Float, 0f));
            tree.blendParameter = "x";
            tree.AddChild(Curves("on", 1f, true, (0, 'a', 1f, 1f)), 0f);
            tree.AddChild(Curves("off", 1f, true, (0, 'a', 0f, 0f)), 1f);
            var s = Grid("bt20_active_blend", c, 1, "x", null, Line(0f, 1f, 0.0625f));
            yield return s;
        }
        // 21. 長さの変わるブレンドツリーからの、長さに比例する切り替え時間
        {
            var (c, tree) = Tree("relative_duration", BlendTreeType.Simple1D, ("x", PT.Float, 0f), ("h", PT.Bool, 0f));
            tree.blendParameter = "x";
            tree.AddChild(Clip("one", 1f, true, (0, 1f, 1f)), 0f);
            tree.AddChild(Clip("three", 3f, true, (0, 1f, 1f)), 1f);
            var sm = c.layers[0].stateMachine;
            var a = sm.states.Select(x => x.state).First(x => x.name == "BT");
            var b = State(sm, "B", Clip("bmark", 1f, true, (1, 1f, 1f)));
            var t = a.AddTransition(b);
            t.hasFixedDuration = false;
            t.duration = 0.5f;
            t.hasExitTime = false;
            t.AddCondition(AnimatorConditionMode.If, 0, "h");
            yield return S("bt21_relative_duration", c, 160).At(30, "h", 1).At(40, "x", 1);
        }
    }
}
