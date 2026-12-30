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
    // ------------------------------------------------------------ 状態機械（2 回目）

    private static IEnumerable<Scenario> StateMachines2()
    {
        // 16. サブステートマシンの Any State は、その中にいるときだけ効くか（入れ子の中でも効くか）
        foreach (var nested in new[] { false, true })
        {
            var (c, sm) = New("any_sub_inside", ("b", PT.Bool, 0f), ("e", PT.Bool, 0f));
            var a = State(sm, "A", Mark(1));
            sm.defaultState = a;
            var sub = sm.AddStateMachine("S");
            var s1 = State(sub, "S1", Mark(2));
            var s2 = State(sub, "S2", Mark(3));
            sub.defaultState = s1;
            var inner = sub.AddStateMachine("T");
            var t1 = State(inner, "T1", Mark(4));
            inner.defaultState = t1;
            var any = Fixed(sub.AddAnyStateTransition(s2), 0f);
            any.AddCondition(AnimatorConditionMode.If, 0, "e");
            any.canTransitionToSelf = false;
            if (nested) Fixed(a.AddTransition(t1), 0f).AddCondition(AnimatorConditionMode.If, 0, "b");
            else Fixed(a.AddTransition(sub), 0f).AddCondition(AnimatorConditionMode.If, 0, "b");
            yield return S($"sm16_any_sub_inside_{(nested ? "nested" : "direct")}", c, 40).At(10, "b", 1).At(20, "e", 1);
        }
        // 17. 切り替えの間の Any State の「自分」は、行き先か元か
        foreach (var which in new[] { "dest", "src" })
        {
            var (c, sm) = New("any_self_transition", ("b", PT.Bool, 0f), ("e", PT.Bool, 0f));
            var a = State(sm, "A", Mark(1));
            var b = State(sm, "B", Mark(2));
            sm.defaultState = a;
            var ab = Fixed(a.AddTransition(b), 1f);
            ab.AddCondition(AnimatorConditionMode.If, 0, "b");
            ab.interruptionSource = TransitionInterruptionSource.Destination;
            var any = Fixed(sm.AddAnyStateTransition(which == "dest" ? b : a), 0.5f);
            any.AddCondition(AnimatorConditionMode.If, 0, "e");
            any.canTransitionToSelf = false;
            yield return S($"sm17_any_self_during_transition_{which}", c, 100).At(10, "b", 1).At(40, "e", 1);
        }
        // 18. 終了時刻 0 の、条件のない遷移（入ってすぐか、1 周してからか）
        {
            var (c, sm) = New("exit_zero");
            var a = State(sm, "A", Mark(1));
            var b = State(sm, "B", Mark(2));
            var cs = State(sm, "C", Mark(3));
            sm.defaultState = a;
            Fixed(a.AddTransition(b), 0f, true, 0f);
            Fixed(b.AddTransition(cs), 0f, true, 0f);
            yield return S("sm18_exit_time_zero", c, 150);
        }
        // 19. 何も流さない状態と、長さ 0 のクリップの状態の時間
        {
            var (c, sm) = New("empty_time");
            var a = State(sm, "A", null);
            var b = State(sm, "B", Curves("zero", 0f, false, (0, 'v', 2f, 2f)));
            var cs = State(sm, "C", Mark(3));
            sm.defaultState = a;
            Fixed(a.AddTransition(b), 0f, true, 1f);
            Fixed(b.AddTransition(cs), 0f, true, 3f);
            yield return S("sm19_empty_and_zero_length", c, 200);
        }
        // 20. 割り込みの割り込み
        {
            var (c, sm) = New("chain", ("b", PT.Bool, 0f), ("c", PT.Bool, 0f), ("d", PT.Bool, 0f));
            var a = State(sm, "A", Mark(1));
            var b = State(sm, "B", Mark(2));
            var cs = State(sm, "C", Mark(3));
            var ds = State(sm, "D", Mark(4));
            sm.defaultState = a;
            var ab = Fixed(a.AddTransition(b), 1f);
            ab.AddCondition(AnimatorConditionMode.If, 0, "b");
            ab.interruptionSource = TransitionInterruptionSource.Destination;
            var bc = Fixed(b.AddTransition(cs), 1f);
            bc.AddCondition(AnimatorConditionMode.If, 0, "c");
            bc.interruptionSource = TransitionInterruptionSource.Destination;
            Fixed(cs.AddTransition(ds), 0.5f).AddCondition(AnimatorConditionMode.If, 0, "d");
            yield return S("sm20_interrupt_chain", c, 150).At(10, "b", 1).At(40, "c", 1).At(60, "d", 1);
        }
        // 21. レイヤーの最初の状態がサブステートマシンの中にあるとき
        {
            var (c, sm) = New("default_in_sub");
            var a = State(sm, "A", Mark(1));
            var sub = sm.AddStateMachine("S");
            var s1 = State(sub, "S1", Mark(2));
            sub.defaultState = s1;
            sm.defaultState = s1;
            yield return S("sm21_default_in_sub", c, 5);
        }
        // 22. Any State からサブステートマシンへ
        foreach (var aValue in new[] { 0f, 1f })
        {
            var (c, sm) = New("any_to_sub", ("a", PT.Bool, aValue), ("e", PT.Bool, 0f));
            var x = State(sm, "A", Mark(1));
            sm.defaultState = x;
            var sub = sm.AddStateMachine("S");
            var s1 = State(sub, "S1", Mark(2));
            var s2 = State(sub, "S2", Mark(3));
            sub.defaultState = s2;
            sub.AddEntryTransition(s1).AddCondition(AnimatorConditionMode.If, 0, "a");
            var any = Fixed(sm.AddAnyStateTransition(sub), 0f);
            any.AddCondition(AnimatorConditionMode.If, 0, "e");
            any.canTransitionToSelf = false;
            yield return S($"sm22_any_to_sub_a{aValue}", c, 30).At(10, "e", 1).At(11, "e", 0);
        }
        // 23. 2 つのトリガーを見る遷移と、使われなかった遷移のトリガー
        {
            var (c, sm) = New("two_triggers", ("t", PT.Trigger, 0f), ("u", PT.Trigger, 0f), ("w", PT.Trigger, 0f));
            var a = State(sm, "A", Mark(1));
            var b = State(sm, "B", Mark(2));
            sm.defaultState = a;
            var ab = Fixed(a.AddTransition(b), 0f);
            ab.AddCondition(AnimatorConditionMode.If, 0, "t");
            ab.AddCondition(AnimatorConditionMode.If, 0, "u");
            Fixed(a.AddTransition(b), 0f).AddCondition(AnimatorConditionMode.If, 0, "w");
            yield return S("sm23_two_triggers", c, 30).At(5, "t", 1).At(10, "w", 1).At(10, "u", 1);
        }
        // 24. 終了時刻ちょうど 1 は毎周か 1 回だけか
        foreach (var loop in new[] { true, false })
        {
            var (c, sm) = New("exit_one", ("h", PT.Bool, 0f));
            var a = State(sm, "A", Clip("rampOne", 1f, loop, (1, 0f, 1f), (0, 1f, 1f)));
            var b = State(sm, "B", Mark(2));
            sm.defaultState = a;
            Fixed(a.AddTransition(b), 0f, true, 1f).AddCondition(AnimatorConditionMode.If, 0, "h");
            yield return S($"sm24_exit_time_one_{(loop ? "loop" : "once")}", c, 200).At(100, "h", 1);
        }
    }

    // ------------------------------------------------------------ ブレンドツリー

    /// <summary>子 k が prop k を 1 にする（長さ 1 秒）。最後の prop はすべての子が 1 にする</summary>
    private static AnimationClip[] Children(int n)
    {
        var clips = new AnimationClip[n];
        for (var k = 0; k < n; k++) clips[k] = Clip($"child{k}", 1f, true, (k, 1f, 1f), (n, 1f, 1f));
        return clips;
    }

    private static (AnimatorController C, BlendTree Tree) Tree(string name, BlendTreeType type, params (string Name, PT Type, float Value)[] ps)
    {
        var (c, _) = New(name, ps);
        c.CreateBlendTreeInController("BT", out var tree, 0);
        tree.blendType = type;
        tree.useAutomaticThresholds = false;
        return (c, tree);
    }

    private static Scenario Grid(string name, AnimatorController c, int props, string x, string? y, IEnumerable<(float X, float Y)> points)
    {
        var s = S(name, c, 0);
        s.Props = props;
        var f = 1;
        foreach (var (px, py) in points)
        {
            s.At(f, x, px);
            if (y != null) s.At(f, y, py);
            f++;
        }
        s.Frames = f - 1;
        return s;
    }

    private static IEnumerable<(float, float)> Square(float lo, float hi, float step)
    {
        for (var y = lo; y <= hi + 1e-4f; y += step)
            for (var x = lo; x <= hi + 1e-4f; x += step)
                yield return (x, y);
    }

    private static IEnumerable<(float, float)> Line(float lo, float hi, float step)
    {
        for (var x = lo; x <= hi + 1e-4f; x += step) yield return (x, 0f);
    }

    private static IEnumerable<Scenario> BlendTrees()
    {
        // 1 次元（確かめ直し）
        {
            var (c, tree) = Tree("bt1d", BlendTreeType.Simple1D, ("x", PT.Float, 0f));
            tree.blendParameter = "x";
            var clips = Children(4);
            tree.AddChild(clips[0], -1f);
            tree.AddChild(clips[1], 0f);
            tree.AddChild(clips[2], 0.5f);
            tree.AddChild(clips[3], 1f);
            yield return Grid("bt01_1d", c, 5, "x", null, Line(-1.5f, 1.5f, 0.125f));
        }
        // 2 次元: 単純な方向（中心あり・なし）、自由な方向、自由な直交
        var layouts = new (string Name, BlendTreeType Type, Vector2[] Points)[]
        {
            ("bt02_simple_directional_center", BlendTreeType.SimpleDirectional2D, new[] { new Vector2(0, 0), new Vector2(0, 1), new Vector2(1, 0), new Vector2(0, -1), new Vector2(-1, 0) }),
            ("bt03_simple_directional_nocenter", BlendTreeType.SimpleDirectional2D, new[] { new Vector2(0, 1), new Vector2(1, 0), new Vector2(0, -1), new Vector2(-1, 0) }),
            ("bt04_simple_directional_uneven", BlendTreeType.SimpleDirectional2D, new[] { new Vector2(0, 0), new Vector2(0, 1), new Vector2(0.8f, 0.6f), new Vector2(-0.5f, -0.5f) }),
            ("bt05_freeform_directional", BlendTreeType.FreeformDirectional2D, new[] { new Vector2(0, 0), new Vector2(0, 1), new Vector2(0, 2), new Vector2(1, 0), new Vector2(-0.7f, -0.7f), new Vector2(0.5f, 0.5f) }),
            ("bt06_freeform_cartesian", BlendTreeType.FreeformCartesian2D, new[] { new Vector2(0, 0), new Vector2(1, 0), new Vector2(0, 1), new Vector2(1, 1), new Vector2(-1, 0.5f) }),
            ("bt07_freeform_directional_nocenter", BlendTreeType.FreeformDirectional2D, new[] { new Vector2(0, 1), new Vector2(1, 0), new Vector2(0, -1), new Vector2(-1, 0), new Vector2(0.5f, 0.5f) }),
        };
        foreach (var (name, type, points) in layouts)
        {
            var (c, tree) = Tree(name, type, ("x", PT.Float, 0f), ("y", PT.Float, 0f));
            tree.blendParameter = "x";
            tree.blendParameterY = "y";
            var clips = Children(points.Length);
            for (var k = 0; k < points.Length; k++) tree.AddChild(clips[k], points[k]);
            yield return Grid(name, c, points.Length + 1, "x", "y", Square(-1.5f, 1.5f, 0.25f).Concat(Square(-2.25f, 2.25f, 0.75f)));
        }
        // ダイレクト（混ぜた値を割るか割らないか）と、子が動かさない値の既定値の扱い
        foreach (var normalized in new[] { false, true })
        {
            foreach (var defaults in new[] { 0f, 0.5f })
            {
                var (c, tree) = Tree("direct", BlendTreeType.Direct, ("p0", PT.Float, 0f), ("p1", PT.Float, 0f), ("p2", PT.Float, 0f));
                var clips = Children(3);
                for (var k = 0; k < 3; k++) tree.AddChild(clips[k]);
                var ch = tree.children;
                for (var k = 0; k < 3; k++) ch[k].directBlendParameter = $"p{k}";
                tree.children = ch;
                var so = new SerializedObject(tree);
                var prop = so.FindProperty("m_NormalizedBlendValues");
                if (prop != null)
                {
                    prop.boolValue = normalized;
                    so.ApplyModifiedPropertiesWithoutUndo();
                }
                var s = S($"bt08_direct_{(normalized ? "normalized" : "raw")}_default{defaults}", c, 0);
                s.Props = 5;
                s.Defaults = new[] { defaults, defaults, defaults, defaults, defaults };
                var values = new[] { (0f, 0f, 0f), (1f, 0f, 0f), (0.5f, 0.5f, 0f), (1f, 1f, 1f), (0.2f, 0f, 0f), (0.25f, 0.5f, 0.75f), (2f, 0f, 0f), (-0.5f, 1f, 0f), (1f, 1f, 0f) };
                var f = 1;
                foreach (var (a, b, d) in values)
                {
                    s.At(f, "p0", a).At(f, "p1", b).At(f, "p2", d);
                    f++;
                }
                s.Frames = f - 1;
                yield return s;
            }
        }
        // 1 次元の子と既定値（子が動かさない値）
        {
            var (c, tree) = Tree("bt1d_defaults", BlendTreeType.Simple1D, ("x", PT.Float, 0f));
            tree.blendParameter = "x";
            var clips = Children(2);
            tree.AddChild(clips[0], 0f);
            tree.AddChild(clips[1], 1f);
            var s = Grid("bt09_1d_defaults", c, 3, "x", null, Line(0f, 1f, 0.25f));
            s.Defaults = new[] { 0.5f, 0.5f, 0.5f };
            yield return s;
        }
        // 入れ子: ダイレクトの中の 1 次元、1 次元の中のダイレクト
        {
            var (c, tree) = Tree("nested", BlendTreeType.Direct, ("p0", PT.Float, 0f), ("p1", PT.Float, 0f), ("x", PT.Float, 0f));
            var clips = Children(3);
            var inner = tree.CreateBlendTreeChild(0f);
            inner.blendType = BlendTreeType.Simple1D;
            inner.blendParameter = "x";
            inner.useAutomaticThresholds = false;
            inner.AddChild(clips[0], 0f);
            inner.AddChild(clips[1], 1f);
            tree.AddChild(clips[2]);
            var ch = tree.children;
            ch[0].directBlendParameter = "p0";
            ch[1].directBlendParameter = "p1";
            tree.children = ch;
            var s = S("bt10_nested_direct_1d", c, 0);
            s.Props = 4;
            var values = new[] { (1f, 0f, 0f), (1f, 0f, 0.5f), (1f, 0f, 1f), (0.5f, 1f, 0.25f), (0f, 1f, 0.5f), (1f, 1f, 1f) };
            var f = 1;
            foreach (var (a, b, x) in values)
            {
                s.At(f, "p0", a).At(f, "p1", b).At(f, "x", x);
                f++;
            }
            s.Frames = f - 1;
            yield return s;
        }
        // 長さの違う子の進み方（1 次元・ダイレクト）
        foreach (var type in new[] { BlendTreeType.Simple1D, BlendTreeType.Direct })
        {
            var (c, tree) = Tree("lengths", type, ("x", PT.Float, 0.5f), ("p0", PT.Float, 0.5f), ("p1", PT.Float, 0.5f));
            tree.blendParameter = "x";
            var one = Clip("len1", 1f, true, (0, 0f, 1f));
            var two = Clip("len2", 2f, true, (1, 0f, 1f));
            if (type == BlendTreeType.Simple1D)
            {
                tree.AddChild(one, 0f);
                tree.AddChild(two, 1f);
            }
            else
            {
                tree.AddChild(one);
                tree.AddChild(two);
                var ch = tree.children;
                ch[0].directBlendParameter = "p0";
                ch[1].directBlendParameter = "p1";
                tree.children = ch;
            }
            var s = S($"bt11_lengths_{type}", c, 200);
            s.At(100, "x", 0.25f).At(100, "p0", 0.25f).At(100, "p1", 0.75f);
            yield return s;
        }
    }

    // ------------------------------------------------------------ レイヤー

    private static AnimatorStateMachine Layer(AnimatorController c, string name, float weight, AnimatorLayerBlendingMode mode, AvatarMask? mask)
    {
        c.AddLayer(name);
        var layers = c.layers;
        var i = layers.Length - 1;
        layers[i].defaultWeight = weight;
        layers[i].blendingMode = mode;
        layers[i].avatarMask = mask;
        c.layers = layers;
        return c.layers[i].stateMachine;
    }

    private static AvatarMask Mask(string name, params (string Path, bool Active)[] transforms)
    {
        var mask = new AvatarMask();
        mask.transformCount = transforms.Length;
        for (var k = 0; k < transforms.Length; k++)
        {
            mask.SetTransformPath(k, transforms[k].Path);
            mask.SetTransformActive(k, transforms[k].Active);
        }
        AssetDatabase.CreateAsset(mask, $"Assets/ProbeOut/{name}.mask");
        return mask;
    }

    private static IEnumerable<Scenario> Layers()
    {
        // マスク: P0 を外したマスクで、P0 と P1 の値・位置・表示を動かす
        foreach (var listed in new[] { true, false })
        {
            var (c, sm) = New("mask");
            State(sm, "Base", null);
            var mask = listed ? Mask($"mask_listed", ("", true), ("P0", false), ("P1", true)) : Mask($"mask_partial", ("", true), ("P1", true));
            var sm2 = Layer(c, "Masked", 1f, AnimatorLayerBlendingMode.Override, mask);
            State(sm2, "Set", Curves("maskclip", 1f, false, (0, 'v', 1f, 1f), (0, 'x', 1f, 1f), (0, 'a', 0f, 0f), (1, 'v', 1f, 1f), (1, 'x', 1f, 1f), (1, 'a', 0f, 0f), (2, 'v', 1f, 1f)));
            var s = S($"ly01_mask_{(listed ? "listed" : "unlisted")}", c, 5);
            s.Props = 3;
            yield return s;
        }
        // 加算: 下のレイヤーの値に、クリップの最初のフレームとの差を足す
        foreach (var weight in new[] { 1f, 0.5f })
        {
            var (c, sm) = New("additive");
            State(sm, "Base", Curves("base", 1f, false, (0, 'v', 0.5f, 0.5f), (0, 'x', 0.5f, 0.5f)));
            var sm2 = Layer(c, "Add", weight, AnimatorLayerBlendingMode.Additive, null);
            State(sm2, "Add", Curves("addclip", 1f, true, (0, 'v', 0.2f, 1.2f), (0, 'x', 0.2f, 1.2f), (1, 'v', 0.3f, 0.3f), (1, 'x', 0.3f, 0.7f), (2, 'a', 0f, 0f)));
            var s = S($"ly02_additive_w{weight}", c, 70);
            s.Props = 3;
            s.Defaults = new[] { 0f, 0.1f, 0f };
            yield return s;
        }
        // 加算の基準を別のクリップにする
        {
            var (c, sm) = New("additive_ref");
            State(sm, "Base", Curves("base2", 1f, false, (0, 'v', 0.5f, 0.5f)));
            var sm2 = Layer(c, "Add", 1f, AnimatorLayerBlendingMode.Additive, null);
            var clip = Curves("addclip2", 1f, true, (0, 'v', 0.2f, 1.2f));
            var reference = Curves("refclip", 1f, false, (0, 'v', 0.7f, 0.7f));
            var settings = AnimationUtility.GetAnimationClipSettings(clip);
            settings.hasAdditiveReferencePose = true;
            settings.additiveReferencePoseClip = reference;
            settings.additiveReferencePoseTime = 0f;
            AnimationUtility.SetAnimationClipSettings(clip, settings);
            State(sm2, "Add", clip);
            yield return S("ly03_additive_reference", c, 70);
        }
    }
}
