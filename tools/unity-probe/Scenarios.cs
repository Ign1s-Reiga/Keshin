#nullable enable
using System.Collections.Generic;
using UnityEditor.Animations;
using UnityEngine;
using static Probe;
using PT = UnityEngine.AnimatorControllerParameterType;

// 確かめたいことごとの組み立て。状態の見分けは prop 0 の値（Mark）で、A=1・B=2・C=3・D=4・E=5
public static partial class Scenarios
{
    public static IEnumerable<Scenario> All()
    {
        foreach (var s in StateMachines()) yield return s;
        foreach (var s in StateMachines2()) yield return s;
        foreach (var s in BlendTrees()) yield return s;
        foreach (var s in BlendTrees2()) yield return s;
        foreach (var s in Layers()) yield return s;
        foreach (var s in Layers2()) yield return s;
        foreach (var s in Discrete()) yield return s;
    }

    private static (AnimatorController C, AnimatorStateMachine Sm) New(string name, params (string Name, PT Type, float Value)[] ps)
    {
        var c = NewController(name);
        foreach (var p in ps) Param(c, p.Name, p.Type, p.Value);
        return (c, c.layers[0].stateMachine);
    }

    private static Scenario S(string name, AnimatorController c, int frames = 120) => new Scenario { Name = name, Controller = c, Frames = frames };

    private static IEnumerable<Scenario> StateMachines()
    {
        // 1. 条件のある入口の遷移は、最初から効くか
        {
            var (c, sm) = New("entry_start", ("a", PT.Bool, 1f));
            var a = State(sm, "A", Mark(1));
            var b = State(sm, "B", Mark(2));
            sm.defaultState = a;
            sm.AddEntryTransition(b).AddCondition(AnimatorConditionMode.If, 0, "a");
            yield return S("sm01_entry_start", c, 10);
        }
        // 2. 出口のあと入口へ戻り、入口の遷移を見直すか。出口の遷移の切り替え時間
        {
            var (c, sm) = New("exit_reenter", ("a", PT.Bool, 0f), ("b", PT.Bool, 0f), ("c", PT.Bool, 0f));
            var a = State(sm, "A", Mark(1));
            var b = State(sm, "B", Mark(2));
            sm.defaultState = a;
            sm.AddEntryTransition(b).AddCondition(AnimatorConditionMode.If, 0, "a");
            Fixed(a.AddExitTransition(), 0.5f).AddCondition(AnimatorConditionMode.If, 0, "b");
            Fixed(b.AddExitTransition(), 0f).AddCondition(AnimatorConditionMode.If, 0, "c");
            yield return S("sm02_exit_reenter", c, 120).At(10, "a", 1).At(20, "b", 1).At(21, "b", 0).At(70, "a", 0).At(80, "c", 1).At(81, "c", 0);
        }
        // 3. サブステートマシンへの遷移: 入口の遷移と既定の状態
        foreach (var aValue in new[] { 0f, 1f })
        {
            var (c, sm) = New("sub_entry", ("a", PT.Bool, aValue), ("b", PT.Bool, 0f));
            var a = State(sm, "A", Mark(1));
            sm.defaultState = a;
            var sub = sm.AddStateMachine("S");
            var s1 = State(sub, "S1", Mark(2));
            var s2 = State(sub, "S2", Mark(3));
            sub.defaultState = s2;
            sub.AddEntryTransition(s1).AddCondition(AnimatorConditionMode.If, 0, "a");
            Fixed(a.AddTransition(sub), 0.25f).AddCondition(AnimatorConditionMode.If, 0, "b");
            yield return S($"sm03_sub_entry_a{aValue}", c, 60).At(10, "b", 1);
        }
        // 4. 入れ子のサブステートマシンへ直接の遷移
        {
            var (c, sm) = New("sub_nested", ("b", PT.Bool, 0f));
            var a = State(sm, "A", Mark(1));
            var sub = sm.AddStateMachine("S");
            var inner = sub.AddStateMachine("T");
            var t1 = State(inner, "T1", Mark(2));
            inner.defaultState = t1;
            var s1 = State(sub, "S1", Mark(3));
            sub.defaultState = s1;
            sm.defaultState = a;
            Fixed(a.AddTransition(inner), 0f).AddCondition(AnimatorConditionMode.If, 0, "b");
            yield return S("sm04_sub_nested_direct", c, 30).At(10, "b", 1);
        }
        // 5. サブステートマシンの出口: 親の「サブステートマシンからの遷移」
        foreach (var variant in new[] { "uncond", "cond_false", "cond_true", "none", "to_exit" })
        {
            var (c, sm) = New("sub_exit_" + variant, ("b", PT.Bool, 0f), ("c", PT.Bool, 0f), ("d", PT.Bool, 0f), ("a", PT.Bool, 0f));
            var a = State(sm, "A", Mark(1));
            var bState = State(sm, "B", Mark(2));
            var cState = State(sm, "C", Mark(3));
            var eState = State(sm, "E", Mark(5));
            sm.defaultState = a;
            sm.AddEntryTransition(eState).AddCondition(AnimatorConditionMode.If, 0, "a");
            var sub = sm.AddStateMachine("S");
            var s1 = State(sub, "S1", Mark(4));
            sub.defaultState = s1;
            Fixed(a.AddTransition(sub), 0f).AddCondition(AnimatorConditionMode.If, 0, "b");
            Fixed(s1.AddExitTransition(), 0.25f).AddCondition(AnimatorConditionMode.If, 0, "c");
            switch (variant)
            {
                case "uncond":
                    sm.AddStateMachineTransition(sub, bState).AddCondition(AnimatorConditionMode.If, 0, "d");
                    sm.AddStateMachineTransition(sub, cState);
                    break;
                case "cond_false":
                    sm.AddStateMachineTransition(sub, bState).AddCondition(AnimatorConditionMode.If, 0, "d");
                    break;
                case "cond_true":
                    sm.AddStateMachineTransition(sub, bState).AddCondition(AnimatorConditionMode.If, 0, "d");
                    sm.AddStateMachineTransition(sub, cState);
                    break;
                case "to_exit":
                    sm.AddStateMachineExitTransition(sub);
                    break;
            }
            var scenario = S($"sm05_sub_exit_{variant}", c, 80).At(5, "a", variant == "none" || variant == "cond_false" || variant == "to_exit" ? 1 : 0).At(10, "b", 1).At(11, "b", 0).At(20, "c", 1).At(21, "c", 0);
            if (variant == "cond_true") scenario.At(15, "d", 1);
            yield return scenario;
        }
        // 6. サブステートマシンの Any State は、レイヤー全体で効くか。どちらが先か
        {
            var (c, sm) = New("any_sub", ("e", PT.Bool, 0f), ("f", PT.Bool, 0f));
            var a = State(sm, "A", Mark(1));
            var b = State(sm, "B", Mark(2));
            sm.defaultState = a;
            var sub = sm.AddStateMachine("S");
            var s1 = State(sub, "S1", Mark(3));
            var s2 = State(sub, "S2", Mark(4));
            sub.defaultState = s1;
            var subAny = Fixed(sub.AddAnyStateTransition(s2), 0f);
            subAny.AddCondition(AnimatorConditionMode.If, 0, "e");
            subAny.canTransitionToSelf = false;
            var topAny = Fixed(sm.AddAnyStateTransition(b), 0f);
            topAny.AddCondition(AnimatorConditionMode.If, 0, "f");
            topAny.canTransitionToSelf = false;
            yield return S("sm06_any_in_sub", c, 60).At(10, "e", 1).At(11, "e", 0).At(20, "f", 1).At(21, "f", 0).At(30, "e", 1).At(30, "f", 1);
        }
        // 7. トリガー: 使われると戻るか。使われないトリガーは残るか。条件が揃うのを待つか
        {
            var (c, sm) = New("trigger", ("t", PT.Trigger, 0f), ("g", PT.Bool, 0f), ("u", PT.Trigger, 0f));
            var a = State(sm, "A", Mark(1));
            var b = State(sm, "B", Mark(2));
            var cs = State(sm, "C", Mark(3));
            sm.defaultState = a;
            var ab = Fixed(a.AddTransition(b), 0f);
            ab.AddCondition(AnimatorConditionMode.If, 0, "t");
            ab.AddCondition(AnimatorConditionMode.If, 0, "g");
            Fixed(b.AddTransition(cs), 0.5f).AddCondition(AnimatorConditionMode.If, 0, "u");
            Fixed(cs.AddTransition(a), 0f).AddCondition(AnimatorConditionMode.If, 0, "u");
            yield return S("sm07_trigger", c, 120).At(10, "t", 1).At(20, "g", 1).At(40, "u", 1).At(50, "u", 1).At(90, "t", 1).At(95, "t", 0);
        }
        // 8. Any State のトリガーと、自分への遷移
        foreach (var self in new[] { false, true })
        {
            var (c, sm) = New("trigger_any", ("t", PT.Trigger, 0f), ("g", PT.Bool, 0f));
            var a = State(sm, "A", Clip("rampA", 1f, false, (0, 0f, 1f)));
            sm.defaultState = a;
            var any = Fixed(sm.AddAnyStateTransition(a), 0.25f);
            any.AddCondition(AnimatorConditionMode.If, 0, "t");
            any.canTransitionToSelf = self;
            var anyG = Fixed(sm.AddAnyStateTransition(a), 0.1f);
            anyG.AddCondition(AnimatorConditionMode.If, 0, "g");
            anyG.canTransitionToSelf = self;
            yield return S($"sm08_any_self_{self}", c, 120).At(10, "t", 1).At(60, "g", 1).At(100, "g", 0);
        }
        // 9. 遷移の割り込み
        foreach (var source in new[] { TransitionInterruptionSource.None, TransitionInterruptionSource.Source, TransitionInterruptionSource.Destination, TransitionInterruptionSource.SourceThenDestination, TransitionInterruptionSource.DestinationThenSource })
        {
            foreach (var ordered in new[] { false, true })
            {
                if (ordered && (source == TransitionInterruptionSource.None || source == TransitionInterruptionSource.Destination)) continue;
                var (c, sm) = New("interrupt", ("b", PT.Bool, 0f), ("c", PT.Bool, 0f), ("d", PT.Bool, 0f), ("e", PT.Bool, 0f), ("h", PT.Bool, 0f));
                var a = State(sm, "A", Mark(1));
                var b = State(sm, "B", Mark(2));
                var cs = State(sm, "C", Mark(3));
                var ds = State(sm, "D", Mark(4));
                var es = State(sm, "E", Mark(5));
                var hs = State(sm, "H", Mark(6));
                sm.defaultState = a;
                // A の遷移: [A→H (h), A→B (b), A→D (d)]。A→B が割り込まれうる遷移
                Fixed(a.AddTransition(hs), 0.5f).AddCondition(AnimatorConditionMode.If, 0, "h");
                var ab = Fixed(a.AddTransition(b), 1f);
                ab.AddCondition(AnimatorConditionMode.If, 0, "b");
                ab.interruptionSource = source;
                ab.orderedInterruption = ordered;
                Fixed(a.AddTransition(ds), 0.5f).AddCondition(AnimatorConditionMode.If, 0, "d");
                Fixed(b.AddTransition(cs), 0.5f).AddCondition(AnimatorConditionMode.If, 0, "c");
                var any = Fixed(sm.AddAnyStateTransition(es), 0.5f);
                any.AddCondition(AnimatorConditionMode.If, 0, "e");
                any.canTransitionToSelf = false;
                var tag = $"{source}_{(ordered ? "ordered" : "any")}";
                // 半分（0.5 秒）のところで、行き先の遷移・元の後ろの遷移・元の前の遷移・Any State を試す
                yield return S($"sm09_interrupt_{tag}_dest", c, 150).At(10, "b", 1).At(40, "c", 1);
                yield return S($"sm09_interrupt_{tag}_srclater", c, 150).At(10, "b", 1).At(40, "d", 1);
                yield return S($"sm09_interrupt_{tag}_srcearlier", c, 150).At(10, "b", 1).At(40, "h", 1);
                yield return S($"sm09_interrupt_{tag}_any", c, 150).At(10, "b", 1).At(40, "e", 1);
                yield return S($"sm09_interrupt_{tag}_both", c, 150).At(10, "b", 1).At(40, "c", 1).At(40, "d", 1);
            }
        }
        // 10. 終了時刻とループ
        foreach (var (exitAt, loop) in new[] { (0.5f, true), (1.5f, true), (0.5f, false), (0f, true) })
        {
            var (c, sm) = New("exit_time", ("h", PT.Bool, 0f));
            var a = State(sm, "A", Clip("rampLoop", 1f, loop, (1, 0f, 1f), (0, 1f, 1f)));
            var b = State(sm, "B", Mark(2));
            sm.defaultState = a;
            Fixed(a.AddTransition(b), 0f, true, exitAt).AddCondition(AnimatorConditionMode.If, 0, "h");
            yield return S($"sm10_exit_time_{exitAt}_{(loop ? "loop" : "once")}", c, 240).At(100, "h", 1);
        }
        // 11. 条件のない終了時刻だけの遷移
        {
            var (c, sm) = New("exit_only");
            var a = State(sm, "A", Clip("rampA2", 1f, true, (1, 0f, 1f), (0, 1f, 1f)));
            var b = State(sm, "B", Mark(2));
            sm.defaultState = a;
            Fixed(a.AddTransition(b), 0.25f, true, 0.75f);
            yield return S("sm11_exit_time_only", c, 120);
        }
        // 12. オフセットと、割合で決める切り替え時間
        {
            var (c, sm) = New("offset", ("b", PT.Bool, 0f));
            var a = State(sm, "A", Clip("long", 2f, false, (0, 1f, 1f)));
            var b = State(sm, "B", Clip("rampB", 1f, false, (0, 2f, 2f), (1, 0f, 1f)));
            sm.defaultState = a;
            var ab = a.AddTransition(b);
            ab.hasFixedDuration = false;
            ab.duration = 0.25f;
            ab.offset = 0.5f;
            ab.hasExitTime = false;
            ab.AddCondition(AnimatorConditionMode.If, 0, "b");
            yield return S("sm12_offset_relative_duration", c, 90).At(10, "b", 1);
        }
        // 13. 速さのパラメーター
        {
            var (c, sm) = New("speed", ("sp", PT.Float, 0.5f));
            var a = State(sm, "A", Clip("rampS", 1f, true, (1, 0f, 1f)));
            a.speed = 2f;
            a.speedParameterActive = true;
            a.speedParameter = "sp";
            sm.defaultState = a;
            yield return S("sm13_speed_parameter", c, 90).At(60, "sp", -1f);
        }
        // 14. 切り替えの間の値の混ぜ方（Write Defaults の違い）と、切り替え中に条件が戻ったとき
        {
            var (c, sm) = New("blend", ("b", PT.Bool, 0f));
            var a = State(sm, "A", Clip("mA", 1f, false, (0, 1f, 1f)));
            var b = State(sm, "B", Clip("mB", 1f, false, (1, 1f, 1f)), writeDefaults: false);
            sm.defaultState = a;
            Fixed(a.AddTransition(b), 0.5f).AddCondition(AnimatorConditionMode.If, 0, "b");
            Fixed(b.AddTransition(a), 0.5f).AddCondition(AnimatorConditionMode.IfNot, 0, "b");
            yield return S("sm14_blend_write_defaults", c, 90).At(10, "b", 1).At(25, "b", 0);
        }
        // 15. 入口の遷移のトリガーは使われると戻るか
        {
            var (c, sm) = New("entry_trigger", ("t", PT.Trigger, 0f), ("g", PT.Bool, 0f));
            var a = State(sm, "A", Mark(1));
            var b = State(sm, "B", Mark(2));
            sm.defaultState = a;
            sm.AddEntryTransition(b).AddCondition(AnimatorConditionMode.If, 0, "t");
            Fixed(a.AddExitTransition(), 0f).AddCondition(AnimatorConditionMode.If, 0, "g");
            Fixed(b.AddExitTransition(), 0f).AddCondition(AnimatorConditionMode.If, 0, "g");
            yield return S("sm15_entry_trigger", c, 40).At(5, "t", 1).At(10, "g", 1).At(11, "g", 0).At(20, "g", 1).At(21, "g", 0);
        }
    }
}
