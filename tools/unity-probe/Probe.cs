#nullable enable
using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Text;
using UnityEditor;
using UnityEditor.Animations;
using UnityEngine;

// Unity の Animator の動きを確かめるための実験（tools/unity-probe/README.md）。シーンにアバターの代わりの物体を作り、
// AnimatorController を組んで 1 フレームずつ進め、状態と値を JSON に書く。
public static class Probe
{
    private const string Dir = "Assets/ProbeOut";
    private static string outDir = "";

    public static void Run()
    {
        var args = Environment.GetCommandLineArgs();
        var i = Array.IndexOf(args, "-probeOut");
        outDir = i >= 0 && i + 1 < args.Length ? args[i + 1] : Path.GetFullPath("ProbeResults");
        var j = Array.IndexOf(args, "-probeOnly");
        var only = j >= 0 && j + 1 < args.Length ? args[j + 1] : null;
        Directory.CreateDirectory(outDir);
        if (AssetDatabase.IsValidFolder(Dir)) AssetDatabase.DeleteAsset(Dir);
        AssetDatabase.CreateFolder("Assets", "ProbeOut");
        materials.Clear();
        foreach (var s in Scenarios.All())
        {
            if (only != null && !s.Name.StartsWith(only, StringComparison.Ordinal)) continue;
            try
            {
                Execute(s);
            }
            catch (Exception e)
            {
                File.WriteAllText(Path.Combine(outDir, s.Name + ".error.txt"), e.ToString());
            }
        }
        File.WriteAllText(Path.Combine(outDir, "done.txt"), "ok");
    }

    // ------------------------------------------------------------ 組み立ての道具

    public sealed class Scenario
    {
        public string Name = "";
        public float Dt = 1f / 60f;
        public int Frames = 120;
        public int Props = 2;
        public AnimatorController Controller = null!;

        /// <summary>prop に MeshRenderer を付け、材質の 0 番を記録する</summary>
        public bool Renderers;

        /// <summary>prop の回転（クォータニオン、q）と拡縮の x（s）も記録する</summary>
        public bool Transforms;

        /// <summary>ProbeValues.v の最初の値（prop ごと。無ければ 0）</summary>
        public float[] Defaults = new float[0];
        public readonly List<(int Frame, string Param, float Value)> Events = new List<(int, string, float)>();

        /// <summary>このフレームの更新の前に値を入れる。トリガーは 1 で SetTrigger、0 で ResetTrigger</summary>
        public Scenario At(int frame, string param, float value)
        {
            Events.Add((frame, param, value));
            return this;
        }
    }

    private static int counter;

    public static AnimatorController NewController(string name)
    {
        var path = $"{Dir}/{name}-{counter++}.controller";
        return AnimatorController.CreateAnimatorControllerAtPath(path);
    }

    public static void Param(AnimatorController c, string name, AnimatorControllerParameterType type, float value = 0f)
    {
        c.AddParameter(name, type);
        var ps = c.parameters;
        var p = ps[ps.Length - 1];
        p.defaultBool = value != 0f;
        p.defaultFloat = value;
        p.defaultInt = Mathf.RoundToInt(value);
        c.parameters = ps;
    }

    public static AnimationClip Clip(string name, float length, bool loop, params (int Prop, float From, float To)[] curves) =>
        Curves(name, length, loop, curves.Select(c => (c.Prop, 'v', c.From, c.To)).ToArray());

    /// <summary>
    /// kind は 'v'（ProbeValues.v）・'x'（Transform の位置 x）・'a'（GameObject の表示）・'e'（ProbeValues の有効）・
    /// 'X'・'Y'・'Z'（Transform のオイラー角、度）・'S'（Transform の拡縮 x）
    /// </summary>
    public static AnimationClip Curves(string name, float length, bool loop, params (int Prop, char Kind, float From, float To)[] curves)
    {
        var clip = new AnimationClip { name = name };
        foreach (var (prop, kind, from, to) in curves)
        {
            var curve = length > 0f ? AnimationCurve.Linear(0f, from, length, to) : new AnimationCurve(new Keyframe(0f, from));
            var binding = kind switch
            {
                'x' => EditorCurveBinding.FloatCurve($"P{prop}", typeof(Transform), "m_LocalPosition.x"),
                'a' => EditorCurveBinding.FloatCurve($"P{prop}", typeof(GameObject), "m_IsActive"),
                'e' => EditorCurveBinding.FloatCurve($"P{prop}", typeof(ProbeValues), "m_Enabled"),
                'X' => EditorCurveBinding.FloatCurve($"P{prop}", typeof(Transform), "localEulerAnglesRaw.x"),
                'Y' => EditorCurveBinding.FloatCurve($"P{prop}", typeof(Transform), "localEulerAnglesRaw.y"),
                'Z' => EditorCurveBinding.FloatCurve($"P{prop}", typeof(Transform), "localEulerAnglesRaw.z"),
                'S' => EditorCurveBinding.FloatCurve($"P{prop}", typeof(Transform), "m_LocalScale.x"),
                _ => EditorCurveBinding.FloatCurve($"P{prop}", typeof(ProbeValues), "v"),
            };
            AnimationUtility.SetEditorCurve(clip, binding, curve);
        }
        var settings = AnimationUtility.GetAnimationClipSettings(clip);
        settings.loopTime = loop;
        AnimationUtility.SetAnimationClipSettings(clip, settings);
        AssetDatabase.CreateAsset(clip, $"{Dir}/{name}-{counter++}.anim");
        return clip;
    }

    private static readonly Dictionary<string, Material> materials = new Dictionary<string, Material>();

    /// <summary>名前 [name] の材質（記録では名前で見分ける）</summary>
    public static Material ProbeMaterial(string name)
    {
        if (materials.TryGetValue(name, out var m) && m != null) return m;
        var shader = Shader.Find("Unlit/Color") ?? Shader.Find("Hidden/InternalErrorShader");
        m = new Material(shader) { name = name };
        AssetDatabase.CreateAsset(m, $"{Dir}/{name}.mat");
        materials[name] = m;
        return m;
    }

    /// <summary>prop の MeshRenderer の材質 0 番を [material] にし続ける、長さ [length] 秒のクリップ</summary>
    public static AnimationClip MaterialClip(string name, float length, int prop, string material)
    {
        var clip = new AnimationClip { name = name };
        var binding = EditorCurveBinding.PPtrCurve($"P{prop}", typeof(MeshRenderer), "m_Materials.Array.data[0]");
        var m = ProbeMaterial(material);
        AnimationUtility.SetObjectReferenceCurve(clip, binding, new[] { new ObjectReferenceKeyframe { time = 0f, value = m }, new ObjectReferenceKeyframe { time = length, value = m } });
        var settings = AnimationUtility.GetAnimationClipSettings(clip);
        settings.loopTime = true;
        AnimationUtility.SetAnimationClipSettings(clip, settings);
        AssetDatabase.CreateAsset(clip, $"{Dir}/{name}-{counter++}.anim");
        return clip;
    }

    /// <summary>prop に値 v を出し続ける、長さ 1 秒のクリップ（状態の見分け用）</summary>
    public static AnimationClip Mark(float v, int prop = 0) => Clip($"mark{v}", 1f, false, (prop, v, v));

    public static AnimatorState State(AnimatorStateMachine sm, string name, Motion? motion, bool writeDefaults = true)
    {
        var s = sm.AddState(name);
        s.motion = motion;
        s.writeDefaultValues = writeDefaults;
        return s;
    }

    public static T Fixed<T>(T t, float duration, bool exitTime = false, float exitAt = 1f) where T : AnimatorStateTransition
    {
        t.hasFixedDuration = true;
        t.duration = duration;
        t.hasExitTime = exitTime;
        t.exitTime = exitAt;
        return t;
    }

    // ------------------------------------------------------------ 実行

    private static void Execute(Scenario s)
    {
        var root = new GameObject("Root");
        var props = new List<ProbeValues>();
        for (var k = 0; k < s.Props; k++)
        {
            var child = new GameObject($"P{k}");
            child.transform.SetParent(root.transform, false);
            var pv = child.AddComponent<ProbeValues>();
            pv.v = k < s.Defaults.Length ? s.Defaults[k] : 0f;
            if (s.Renderers) child.AddComponent<MeshRenderer>().sharedMaterial = ProbeMaterial("start");
            props.Add(pv);
        }
        var animator = root.AddComponent<Animator>();
        animator.cullingMode = AnimatorCullingMode.AlwaysAnimate;
        animator.runtimeAnimatorController = s.Controller;
        animator.Rebind();

        var names = new Dictionary<int, string>();
        void Collect(AnimatorStateMachine sm)
        {
            foreach (var cs in sm.states) names[cs.state.nameHash] = cs.state.name;
            foreach (var c in sm.stateMachines) Collect(c.stateMachine);
        }
        foreach (var l in s.Controller.layers) Collect(l.stateMachine);
        string Name(int hash) => names.TryGetValue(hash, out var n) ? n : hash == 0 ? "" : $"#{hash}";

        var parameters = s.Controller.parameters;
        var sb = new StringBuilder();
        sb.Append("{\"name\":").Append(Q(s.Name)).Append(",\"dt\":").Append(F(s.Dt));
        sb.Append(",\"params\":[").Append(string.Join(",", parameters.Select(p => Q(p.name)))).Append("]");
        sb.Append(",\"events\":[").Append(string.Join(",", s.Events.Select(e => $"[{e.Frame},{Q(e.Param)},{F(e.Value)}]"))).Append("]");
        sb.Append(",\"frames\":[");
        for (var f = 0; f <= s.Frames; f++)
        {
            foreach (var e in s.Events.Where(e => e.Frame == f))
            {
                var p = parameters.First(x => x.name == e.Param);
                switch (p.type)
                {
                    case AnimatorControllerParameterType.Trigger:
                        if (e.Value != 0f) animator.SetTrigger(e.Param);
                        else animator.ResetTrigger(e.Param);
                        break;
                    case AnimatorControllerParameterType.Bool:
                        animator.SetBool(e.Param, e.Value != 0f);
                        break;
                    case AnimatorControllerParameterType.Int:
                        animator.SetInteger(e.Param, Mathf.RoundToInt(e.Value));
                        break;
                    default:
                        animator.SetFloat(e.Param, e.Value);
                        break;
                }
            }
            // 0 番目のフレームは 0 秒の更新（最初の状態を出す）
            animator.Update(f == 0 ? 0f : s.Dt);
            if (f > 0) sb.Append(',');
            sb.Append("{\"f\":").Append(f);
            sb.Append(",\"v\":[").Append(string.Join(",", props.Select(p => F(p.v)))).Append("]");
            sb.Append(",\"x\":[").Append(string.Join(",", props.Select(p => F(p.transform.localPosition.x)))).Append("]");
            sb.Append(",\"a\":[").Append(string.Join(",", props.Select(p => p.gameObject.activeSelf ? "1" : "0"))).Append("]");
            sb.Append(",\"e\":[").Append(string.Join(",", props.Select(p => p.enabled ? "1" : "0"))).Append("]");
            if (s.Transforms)
            {
                sb.Append(",\"q\":[").Append(string.Join(",", props.Select(p => { var q = p.transform.localRotation; return $"[{F(q.x)},{F(q.y)},{F(q.z)},{F(q.w)}]"; }))).Append("]");
                sb.Append(",\"s\":[").Append(string.Join(",", props.Select(p => F(p.transform.localScale.x)))).Append("]");
            }
            if (s.Renderers) sb.Append(",\"m\":[").Append(string.Join(",", props.Select(p => Q(p.GetComponent<MeshRenderer>().sharedMaterial is Material m ? m.name : "")))).Append("]");
            sb.Append(",\"p\":[");
            for (var k = 0; k < parameters.Length; k++)
            {
                if (k > 0) sb.Append(',');
                var p = parameters[k];
                sb.Append(p.type switch
                {
                    AnimatorControllerParameterType.Float => F(animator.GetFloat(p.name)),
                    AnimatorControllerParameterType.Int => animator.GetInteger(p.name).ToString(CultureInfo.InvariantCulture),
                    _ => animator.GetBool(p.name) ? "1" : "0",
                });
            }
            sb.Append("],\"l\":[");
            for (var layer = 0; layer < animator.layerCount; layer++)
            {
                if (layer > 0) sb.Append(',');
                var cur = animator.GetCurrentAnimatorStateInfo(layer);
                sb.Append("{\"s\":").Append(Q(Name(cur.shortNameHash))).Append(",\"t\":").Append(F(cur.normalizedTime));
                if (animator.IsInTransition(layer))
                {
                    var next = animator.GetNextAnimatorStateInfo(layer);
                    var tr = animator.GetAnimatorTransitionInfo(layer);
                    sb.Append(",\"n\":").Append(Q(Name(next.shortNameHash))).Append(",\"nt\":").Append(F(next.normalizedTime)).Append(",\"x\":").Append(F(tr.normalizedTime));
                }
                sb.Append('}');
            }
            sb.Append("]}");
        }
        sb.Append("]}");
        File.WriteAllText(Path.Combine(outDir, s.Name + ".json"), sb.ToString());
        UnityEngine.Object.DestroyImmediate(root);
        Routes(s);
    }

    /// <summary>Unity アドオンが状態機械をどう開くか（Keshin.Unity.StateMachineRoutes）を、いちばん上のレイヤーについて書く</summary>
    private static void Routes(Scenario s)
    {
        var sm = s.Controller.layers[0].stateMachine;
        var drops = new List<string>();
        var m = new Keshin.Unity.StateMachineRoutes(sm, drops.Add);
        string C(IEnumerable<AnimatorCondition> list) => string.Join(" & ", list.Select(c => $"{c.parameter}:{c.mode}"));
        string R(Keshin.Unity.StateMachineRoutes.Route r) => (r.Destination < 0 ? "EXIT" : m.Names[r.Destination]) + (r.Conditions.Count > 0 ? " if " + C(r.Conditions) : "");
        string Show(List<Keshin.Unity.StateMachineRoutes.Route> list) => string.Join(" ; ", Keshin.Unity.StateMachineRoutes.UpToUnconditional(list).Select(R));
        var sb = new StringBuilder();
        sb.AppendLine("states: " + string.Join(", ", m.Names));
        sb.AppendLine("default: " + (sm.defaultState != null ? m.Names[m.States.IndexOf(sm.defaultState)] : "-"));
        sb.AppendLine("entry: " + Show(m.Enter(sm, withDefault: false)));
        for (var i = 0; i < m.States.Count; i++)
        {
            foreach (var t in Keshin.Unity.StateMachineRoutes.Active(m.States[i].transitions)) sb.AppendLine($"{m.Names[i]} [{C(t.conditions)}] -> {Show(m.Follow(t, m.Owners[i]))}");
        }
        foreach (var t in Keshin.Unity.StateMachineRoutes.Active(sm.anyStateTransitions)) sb.AppendLine($"ANY [{C(t.conditions)}] -> {Show(m.Follow(t, sm))}");
        sb.AppendLine($"subAny: {m.SubAnyStates}; drops: {string.Join(", ", drops)}");
        File.WriteAllText(Path.Combine(outDir, s.Name + ".routes.txt"), sb.ToString());
    }

    private static string F(float v) => float.IsNaN(v) || float.IsInfinity(v) ? "null" : v.ToString("R", CultureInfo.InvariantCulture);

    private static string Q(string s) => "\"" + s.Replace("\\", "\\\\").Replace("\"", "\\\"") + "\"";
}
