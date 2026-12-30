#nullable enable
using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Text;
using UnityEditor;
using UnityEngine;

// パーティクルの動きを確かめる実験（tools/unity-probe/README.md）。ParticleSystem を作って Simulate で少しずつ進め、
// 生きている粒の数と、粒ごとの位置・速さ・残りの寿命・大きさ・色を JSON に書く。乱数の種は決めておく
public static class ParticleProbe
{
    private static string outDir = "";

    public static void Run()
    {
        var args = Environment.GetCommandLineArgs();
        var i = Array.IndexOf(args, "-probeOut");
        outDir = i >= 0 && i + 1 < args.Length ? args[i + 1] : Path.GetFullPath("ProbeResults");
        var j = Array.IndexOf(args, "-probeOnly");
        var only = j >= 0 && j + 1 < args.Length ? args[j + 1] : null;
        Directory.CreateDirectory(outDir);
        foreach (var (name, run) in Scenarios())
        {
            if (only != null && !name.StartsWith(only, StringComparison.Ordinal)) continue;
            try
            {
                File.WriteAllText(Path.Combine(outDir, name + ".json"), run());
            }
            catch (Exception e)
            {
                File.WriteAllText(Path.Combine(outDir, name + ".error.txt"), e.ToString());
            }
        }
        File.WriteAllText(Path.Combine(outDir, "done.txt"), "ok");
    }

    private static string F(float v) => v.ToString("R", CultureInfo.InvariantCulture);

    /// <summary>止めて空にし、乱数の種を決め、放出も形も切った ParticleSystem。<paramref name="setup"/> で設定を足す</summary>
    private static ParticleSystem Make(Action<ParticleSystem> setup, Transform? parent = null)
    {
        var go = new GameObject("ps");
        if (parent != null) go.transform.SetParent(parent, false);
        var ps = go.AddComponent<ParticleSystem>();
        ps.Stop(true, ParticleSystemStopBehavior.StopEmittingAndClear);
        ps.useAutoRandomSeed = false;
        ps.randomSeed = 12345;
        var main = ps.main;
        main.playOnAwake = false;
        main.duration = 5f;
        main.loop = true;
        main.startDelay = 0f;
        main.startLifetime = 100f;
        main.startSpeed = 0f;
        main.startSize = 1f;
        main.startColor = Color.white;
        main.gravityModifier = 0f;
        main.maxParticles = 1000;
        main.simulationSpace = ParticleSystemSimulationSpace.Local;
        main.scalingMode = ParticleSystemScalingMode.Local;
        var em = ps.emission;
        em.rateOverTime = 0f;
        em.rateOverDistance = 0f;
        em.SetBursts(new ParticleSystem.Burst[0]);
        var sh = ps.shape;
        sh.enabled = false;
        setup(ps);
        return ps;
    }

    /// <summary>
    /// <paramref name="frames"/> 回 <paramref name="dt"/> 秒ずつ進め、毎回の数と粒（最初の <paramref name="keep"/> 個）を書く。
    /// <paramref name="each"/> は進める前に呼ぶ（フレームの番号、1 から）
    /// </summary>
    private static string Record(ParticleSystem ps, float dt, int frames, int keep = 8, Action<int>? each = null)
    {
        var sb = new StringBuilder("{\"frames\":[\n");
        var buf = new ParticleSystem.Particle[ps.main.maxParticles];
        for (var f = 1; f <= frames; f++)
        {
            each?.Invoke(f);
            ps.Simulate(dt, true, f == 1, false);
            var n = ps.GetParticles(buf);
            sb.Append("{\"f\":").Append(f).Append(",\"time\":").Append(F(ps.time)).Append(",\"n\":").Append(n).Append(",\"p\":[");
            for (var k = 0; k < Math.Min(n, keep); k++)
            {
                var p = buf[k];
                var c = p.GetCurrentColor(ps);
                if (k > 0) sb.Append(',');
                sb.Append('[').Append(F(p.position.x)).Append(',').Append(F(p.position.y)).Append(',').Append(F(p.position.z)).Append(',')
                    .Append(F(p.velocity.x)).Append(',').Append(F(p.velocity.y)).Append(',').Append(F(p.velocity.z)).Append(',')
                    .Append(F(p.remainingLifetime)).Append(',').Append(F(p.startLifetime)).Append(',').Append(F(p.GetCurrentSize(ps))).Append(',')
                    .Append(c.r).Append(',').Append(c.g).Append(',').Append(c.b).Append(',').Append(c.a).Append(',').Append(F(p.startSize)).Append(']');
            }
            sb.Append("]}").Append(f < frames ? ",\n" : "\n");
        }
        sb.Append("]}");
        UnityEngine.Object.DestroyImmediate(ps.transform.root.gameObject);
        return sb.ToString();
    }

    /// <summary>
    /// 親の拡縮 2、自分の拡縮 <paramref name="own"/>、大きさ 1 の粒を 1 つ出し、カメラ（z = -10 から +z を見る）に向けた板を BakeMesh で作って、
    /// 板の頂点（変形を入れたものと入れないもの）を書く
    /// </summary>
    private static string Drawn(ParticleSystemScalingMode mode, ParticleSystemSimulationSpace space, Vector3 own)
    {
        var parent = new GameObject("parent").transform;
        parent.localScale = new Vector3(2f, 2f, 2f);
        var ps = Make(p =>
        {
            var m = p.main;
            m.scalingMode = mode;
            m.simulationSpace = space;
            var e = p.emission;
            e.SetBursts(new[] { new ParticleSystem.Burst(0f, 1) });
        }, parent);
        ps.transform.localScale = own;
        var camera = new GameObject("camera").AddComponent<Camera>();
        camera.transform.position = new Vector3(0f, 0f, -10f);
        ps.Simulate(0.1f, true, true, false);
        var r = ps.GetComponent<ParticleSystemRenderer>();
        var sb = new StringBuilder("{");
        foreach (var use in new[] { false, true })
        {
            var mesh = new Mesh();
            r.BakeMesh(mesh, camera, use);
            sb.Append(use ? ",\"transformed\":[" : "\"plain\":[");
            var v = mesh.vertices;
            for (var i = 0; i < v.Length; i++) sb.Append(i > 0 ? "," : "").Append('[').Append(F(v[i].x)).Append(',').Append(F(v[i].y)).Append(',').Append(F(v[i].z)).Append(']');
            sb.Append(']');
            UnityEngine.Object.DestroyImmediate(mesh);
        }
        sb.Append(",\"count\":").Append(ps.particleCount).Append('}');
        UnityEngine.Object.DestroyImmediate(camera.gameObject);
        UnityEngine.Object.DestroyImmediate(parent.gameObject);
        return sb.ToString();
    }

    private static AnimationCurve Linear(params float[] tv)
    {
        var keys = new Keyframe[tv.Length / 2];
        for (var i = 0; i < keys.Length; i++) keys[i] = new Keyframe(tv[i * 2], tv[i * 2 + 1]);
        var curve = new AnimationCurve(keys);
        for (var i = 0; i < keys.Length; i++)
        {
            AnimationUtility.SetKeyLeftTangentMode(curve, i, AnimationUtility.TangentMode.Linear);
            AnimationUtility.SetKeyRightTangentMode(curve, i, AnimationUtility.TangentMode.Linear);
        }
        return curve;
    }

    private static IEnumerable<(string, Func<string>)> Scenarios()
    {
        // ---------------------------------------------------------------- 放出の数
        yield return ("pa01_rate", () => Record(Make(ps => { var e = ps.emission; e.rateOverTime = 10f; }), 1f / 60f, 90, 0));
        yield return ("pa02_rate_coarse", () => Record(Make(ps => { var e = ps.emission; e.rateOverTime = 7f; }), 0.1f, 30, 0));
        yield return ("pa03_delay", () => Record(Make(ps => { var m = ps.main; m.startDelay = 0.25f; var e = ps.emission; e.rateOverTime = 10f; }), 1f / 60f, 60, 0));
        yield return ("pa04_bursts", () => Record(Make(ps =>
        {
            var m = ps.main;
            m.duration = 2f;
            var e = ps.emission;
            e.SetBursts(new[] { new ParticleSystem.Burst(0f, 2), new ParticleSystem.Burst(0.5f, 3, 3, 0.2f) });
        }), 1f / 60f, 300, 0));
        yield return ("pa05_once", () => Record(Make(ps =>
        {
            var m = ps.main;
            m.duration = 1f;
            m.loop = false;
            m.startLifetime = 0.5f;
            var e = ps.emission;
            e.rateOverTime = 10f;
        }), 1f / 60f, 120, 0));
        yield return ("pa09_max", () => Record(Make(ps => { var m = ps.main; m.maxParticles = 5; var e = ps.emission; e.rateOverTime = 100f; }), 1f / 60f, 30, 0));
        yield return ("pa15_speed", () => Record(Make(ps => { var m = ps.main; m.simulationSpeed = 2f; var e = ps.emission; e.rateOverTime = 10f; }), 1f / 60f, 60, 0));
        yield return ("pa16_emission_toggle", () =>
        {
            var ps = Make(p => { var e = p.emission; e.rateOverTime = 10f; });
            return Record(ps, 1f / 60f, 90, 0, f =>
            {
                var e = ps.emission;
                if (f == 31) e.enabled = false;
                if (f == 61) e.enabled = true;
            });
        });
        yield return ("pa18_loop_burst", () => Record(Make(ps =>
        {
            var m = ps.main;
            m.duration = 0.5f;
            m.startLifetime = 0.3f;
            var e = ps.emission;
            e.SetBursts(new[] { new ParticleSystem.Burst(0f, 4) });
        }), 1f / 60f, 90, 0));

        yield return ("pa19_rate_birth", () => Record(Make(ps => { var m = ps.main; m.startSpeed = 1f; var e = ps.emission; e.rateOverTime = 10f; }), 1f / 60f, 40, 4));
        yield return ("pa20_burst_birth", () => Record(Make(ps =>
        {
            var m = ps.main;
            m.startSpeed = 1f;
            var e = ps.emission;
            e.SetBursts(new[] { new ParticleSystem.Burst(0.25f, 1) });
        }), 1f / 60f, 30, 2));
        yield return ("pa20b_burst_birth_coarse", () => Record(Make(ps =>
        {
            var m = ps.main;
            m.startSpeed = 1f;
            var e = ps.emission;
            e.SetBursts(new[] { new ParticleSystem.Burst(0.25f, 1) });
        }), 0.1f, 6, 2));
        yield return ("pa21_emission_toggle_coarse", () =>
        {
            var ps = Make(p => { var e = p.emission; e.rateOverTime = 7f; });
            return Record(ps, 0.1f, 40, 0, f =>
            {
                var e = ps.emission;
                if (f == 6) e.enabled = false;
                if (f == 14) e.enabled = true;
            });
        });
        yield return ("pa22_loop_rate", () => Record(Make(ps => { var m = ps.main; m.duration = 0.5f; var e = ps.emission; e.rateOverTime = 7f; }), 1f / 60f, 180, 0));
        yield return ("pa22b_loop_rate_coarse", () => Record(Make(ps => { var m = ps.main; m.duration = 0.5f; var e = ps.emission; e.rateOverTime = 7f; }), 0.1f, 30, 0));
        yield return ("pa23_burst_loop_cycles", () => Record(Make(ps =>
        {
            var m = ps.main;
            m.duration = 1f;
            var e = ps.emission;
            e.SetBursts(new[] { new ParticleSystem.Burst(0.8f, 2, 4, 0.1f) });
        }), 1f / 60f, 150, 0));
        yield return ("pa24_burst_probability", () => Record(Make(ps =>
        {
            var e = ps.emission;
            var b = new ParticleSystem.Burst(0f, 100) { probability = 0.5f };
            e.SetBursts(new[] { b });
        }), 1f / 60f, 2, 0));
        yield return ("pa25_burst_count_range", () => Record(Make(ps =>
        {
            var e = ps.emission;
            e.SetBursts(new[] { new ParticleSystem.Burst(0f, 5, 10) });
        }), 1f / 60f, 2, 0));

        // ---------------------------------------------------------------- 動き
        yield return ("pa06_motion", () => Record(Make(ps =>
        {
            var m = ps.main;
            m.startSpeed = 3f;
            m.gravityModifier = 0.5f;
            m.startLifetime = 1.5f;
            var e = ps.emission;
            e.SetBursts(new[] { new ParticleSystem.Burst(0f, 1) });
        }), 1f / 60f, 100, 1));
        yield return ("pa06b_motion_coarse", () => Record(Make(ps =>
        {
            var m = ps.main;
            m.startSpeed = 3f;
            m.gravityModifier = 0.5f;
            m.startLifetime = 1.5f;
            var e = ps.emission;
            e.SetBursts(new[] { new ParticleSystem.Burst(0f, 1) });
        }), 0.1f, 20, 1));
        yield return ("pa07_size", () => Record(Make(ps =>
        {
            var m = ps.main;
            m.startSize = 2f;
            m.startLifetime = 1f;
            var e = ps.emission;
            e.SetBursts(new[] { new ParticleSystem.Burst(0f, 1) });
            var s = ps.sizeOverLifetime;
            s.enabled = true;
            s.size = new ParticleSystem.MinMaxCurve(1f, Linear(0f, 0.5f, 0.5f, 1f, 1f, 0f));
        }), 1f / 60f, 66, 1));
        yield return ("pa07b_size_smooth", () => Record(Make(ps =>
        {
            var m = ps.main;
            m.startSize = 2f;
            m.startLifetime = 1f;
            var e = ps.emission;
            e.SetBursts(new[] { new ParticleSystem.Burst(0f, 1) });
            var s = ps.sizeOverLifetime;
            s.enabled = true;
            s.size = new ParticleSystem.MinMaxCurve(1.5f, new AnimationCurve(new Keyframe(0f, 0f, 0f, 2f), new Keyframe(1f, 1f, 0f, 0f)));
        }), 1f / 60f, 66, 1));
        yield return ("pa08_color", () => Record(Make(ps =>
        {
            var m = ps.main;
            m.startLifetime = 1f;
            m.startColor = new Color(1f, 0.5f, 0.25f, 0.8f);
            var e = ps.emission;
            e.SetBursts(new[] { new ParticleSystem.Burst(0f, 1) });
            var c = ps.colorOverLifetime;
            c.enabled = true;
            var g = new Gradient();
            g.SetKeys(new[] { new GradientColorKey(Color.red, 0f), new GradientColorKey(new Color(0f, 1f, 0f), 0.4f), new GradientColorKey(Color.blue, 1f) },
                new[] { new GradientAlphaKey(1f, 0.2f), new GradientAlphaKey(0f, 1f) });
            c.color = new ParticleSystem.MinMaxGradient(g);
        }), 1f / 60f, 66, 1));
        yield return ("pa08b_color_fixed", () => Record(Make(ps =>
        {
            var m = ps.main;
            m.startLifetime = 1f;
            var e = ps.emission;
            e.SetBursts(new[] { new ParticleSystem.Burst(0f, 1) });
            var c = ps.colorOverLifetime;
            c.enabled = true;
            var g = new Gradient { mode = GradientMode.Fixed };
            g.SetKeys(new[] { new GradientColorKey(Color.red, 0.3f), new GradientColorKey(Color.blue, 0.7f) },
                new[] { new GradientAlphaKey(1f, 0f), new GradientAlphaKey(0.5f, 0.5f) });
            c.color = new ParticleSystem.MinMaxGradient(g);
        }), 1f / 60f, 66, 1));

        // ---------------------------------------------------------------- 空間と大きさ
        foreach (var world in new[] { false, true })
        {
            yield return (world ? "pa10_world" : "pa10b_local", () =>
            {
                var ps = Make(p =>
                {
                    var m = p.main;
                    m.startSpeed = 1f;
                    m.simulationSpace = world ? ParticleSystemSimulationSpace.World : ParticleSystemSimulationSpace.Local;
                    var e = p.emission;
                    e.SetBursts(new[] { new ParticleSystem.Burst(0f, 1) });
                });
                return Record(ps, 1f / 60f, 60, 1, f =>
                {
                    if (f != 31) return;
                    ps.transform.position = new Vector3(10f, 0f, 0f);
                    ps.transform.rotation = Quaternion.Euler(0f, 90f, 0f);
                });
            });
        }
        foreach (var mode in new[] { ParticleSystemScalingMode.Local, ParticleSystemScalingMode.Hierarchy, ParticleSystemScalingMode.Shape })
        {
            foreach (var space in new[] { ParticleSystemSimulationSpace.Local, ParticleSystemSimulationSpace.World })
            {
                yield return ($"pa11_scale_{mode}_{space}".ToLowerInvariant(), () =>
                {
                    var parent = new GameObject("parent").transform;
                    parent.localScale = new Vector3(2f, 2f, 2f);
                    var ps = Make(p =>
                    {
                        var m = p.main;
                        m.startSpeed = 1f;
                        m.scalingMode = mode;
                        m.simulationSpace = space;
                        m.gravityModifier = 1f;
                        var e = p.emission;
                        e.SetBursts(new[] { new ParticleSystem.Burst(0f, 1) });
                        var sh = p.shape;
                        sh.enabled = true;
                        sh.shapeType = ParticleSystemShapeType.Box;
                        sh.scale = new Vector3(0f, 0f, 0f);
                        sh.position = new Vector3(0f, 1f, 0f);
                    }, parent);
                    ps.transform.localScale = new Vector3(3f, 3f, 3f);
                    return Record(ps, 1f / 60f, 30, 1);
                });
            }
        }

        // 生まれた粒の年。粒が生まれる時刻をフレームの境目からずらしてある
        yield return ("pb18_loop_burst_ages", () => Record(Make(ps =>
        {
            var m = ps.main;
            m.duration = 0.47f;
            m.startLifetime = 0.3f;
            m.startSpeed = 1f;
            var e = ps.emission;
            e.SetBursts(new[] { new ParticleSystem.Burst(0f, 1) });
        }), 1f / 60f, 40, 2));
        yield return ("pb18b_burst_inside_frame", () => Record(Make(ps =>
        {
            var m = ps.main;
            m.startSpeed = 1f;
            m.gravityModifier = 1f;
            var e = ps.emission;
            e.SetBursts(new[] { new ParticleSystem.Burst(0.013f, 1) });
        }), 1f / 60f, 4, 2));
        yield return ("pb18c_burst_inside_frame_coarse", () => Record(Make(ps =>
        {
            var m = ps.main;
            m.startSpeed = 1f;
            m.gravityModifier = 1f;
            var e = ps.emission;
            e.SetBursts(new[] { new ParticleSystem.Burst(0.13f, 1) });
        }), 0.1f, 3, 2));
        yield return ("pb19_rate_birth", () => Record(Make(ps => { var m = ps.main; m.startSpeed = 1f; m.gravityModifier = 1f; var e = ps.emission; e.rateOverTime = 7f; }), 1f / 60f, 40, 4));
        yield return ("pb19b_rate_birth_coarse", () => Record(Make(ps => { var m = ps.main; m.startSpeed = 1f; m.gravityModifier = 1f; var e = ps.emission; e.rateOverTime = 7f; }), 0.1f, 8, 4));
        yield return ("pb19c_loop_rate_birth", () => Record(Make(ps => { var m = ps.main; m.duration = 0.47f; m.startSpeed = 1f; var e = ps.emission; e.rateOverTime = 7f; }), 1f / 60f, 40, 4));

        yield return ("pd01_activation_edit", () =>
        {
            // 編集モードで、物体を隠して出し直したときに粒の数と再生の時刻がどうなるか
            var ps = Make(p => { var e = p.emission; e.SetBursts(new[] { new ParticleSystem.Burst(0f, 5) }); e.rateOverTime = 10f; });
            ps.Simulate(0.5f, true, true, false);
            var sb = new StringBuilder("[");
            void Note(string what) => sb.Append(sb.Length > 1 ? "," : "").Append("{\"what\":\"").Append(what).Append("\",\"n\":").Append(ps.particleCount)
                .Append(",\"time\":").Append(F(ps.time)).Append(",\"playing\":").Append(ps.isPlaying ? "true" : "false").Append('}');
            Note("shown");
            ps.gameObject.SetActive(false);
            Note("hidden");
            ps.gameObject.SetActive(true);
            Note("reshown");
            ps.Simulate(0.1f, true, false, false);
            Note("reshown_simulated");
            UnityEngine.Object.DestroyImmediate(ps.gameObject);
            return sb.Append(']').ToString();
        });

        // 輪の切れ目の近くのバースト、輪ごとの開始の遅れ、ばらつき
        yield return ("pe01_burst_after_wrap", () => Record(Make(ps =>
        {
            var m = ps.main;
            m.duration = 0.47f;
            m.startLifetime = 0.3f;
            m.startSpeed = 1f;
            var e = ps.emission;
            e.SetBursts(new[] { new ParticleSystem.Burst(0.005f, 1) });
        }), 1f / 60f, 32, 2));
        yield return ("pe02_delay_loops", () => Record(Make(ps =>
        {
            var m = ps.main;
            m.duration = 0.3f;
            m.startDelay = 0.2f;
            m.startLifetime = 0.1f;
            var e = ps.emission;
            e.SetBursts(new[] { new ParticleSystem.Burst(0f, 1) });
        }), 1f / 60f, 70, 0));
        yield return ("pe03_count_range_many", () =>
        {
            var sb = new StringBuilder("[");
            for (var seed = 1; seed <= 400; seed++)
            {
                var ps = Make(p => { var e = p.emission; e.SetBursts(new[] { new ParticleSystem.Burst(0f, 5, 10) }); });
                ps.randomSeed = (uint)seed;
                ps.Simulate(1f / 60f, true, true, false);
                sb.Append(seed > 1 ? "," : "").Append(ps.particleCount);
                UnityEngine.Object.DestroyImmediate(ps.gameObject);
            }
            return sb.Append(']').ToString();
        });
        yield return ("pe04_probability_many", () =>
        {
            var sb = new StringBuilder("[");
            for (var seed = 1; seed <= 400; seed++)
            {
                var ps = Make(p =>
                {
                    var e = p.emission;
                    e.SetBursts(new[] { new ParticleSystem.Burst(0f, 3) { probability = 0.25f }, new ParticleSystem.Burst(0.5f, 1) { probability = 0.25f } });
                });
                ps.randomSeed = (uint)seed;
                ps.Simulate(1f / 60f, true, true, false);
                var first = ps.particleCount;
                for (var f = 0; f < 40; f++) ps.Simulate(1f / 60f, true, false, false);
                sb.Append(seed > 1 ? "," : "").Append('[').Append(first).Append(',').Append(ps.particleCount).Append(']');
                UnityEngine.Object.DestroyImmediate(ps.gameObject);
            }
            return sb.Append(']').ToString();
        });

        yield return ("pe05_moving_emitter", () =>
        {
            // 世界の空間で、1 フレームに x へ 1 m 動く物体から 1 秒に 70 個出す（1 フレームに 4 つに分けて進める）。生まれた場所が動いた道に並ぶか
            var ps = Make(p => { var m = p.main; m.simulationSpace = ParticleSystemSimulationSpace.World; var e = p.emission; e.rateOverTime = 70f; });
            return Record(ps, 0.1f, 4, 50, f => ps.transform.position = new Vector3(f, 0f, 0f));
        });
        yield return ("pe06_burst_before_wrap", () => Record(Make(ps =>
        {
            var m = ps.main;
            m.duration = 0.47f;
            m.startLifetime = 0.3f;
            m.startSpeed = 1f;
            var e = ps.emission;
            e.SetBursts(new[] { new ParticleSystem.Burst(0.468f, 1) });
        }), 1f / 60f, 30, 2));

        // 厚み（radiusThickness）が 0 と 1 のあいだのときの散らばり方
        ParticleSystem Thick(Action<ParticleSystem.ShapeModule> set) => Make(p =>
        {
            var m = p.main;
            m.startSpeed = 1f;
            m.maxParticles = 2000;
            var e = p.emission;
            e.SetBursts(new[] { new ParticleSystem.Burst(0f, 2000) });
            var sh = p.shape;
            sh.enabled = true;
            set(sh);
        });
        yield return ("pe07_sphere_thickness", () => Record(Thick(s => { s.shapeType = ParticleSystemShapeType.Sphere; s.radius = 2f; s.radiusThickness = 0.5f; }), 1e-4f, 1, 2000));
        yield return ("pe08_cone_thickness", () => Record(Thick(s => { s.shapeType = ParticleSystemShapeType.Cone; s.angle = 30f; s.radius = 1f; s.radiusThickness = 0.5f; }), 1e-4f, 1, 2000));
        yield return ("pe09_circle_thickness", () => Record(Thick(s => { s.shapeType = ParticleSystemShapeType.Circle; s.radius = 1.5f; s.radiusThickness = 0.5f; }), 1e-4f, 1, 2000));
        yield return ("pe10_hemisphere_thickness", () => Record(Thick(s => { s.shapeType = ParticleSystemShapeType.Hemisphere; s.radius = 2f; s.radiusThickness = 0.5f; }), 1e-4f, 1, 2000));

        // 縦横の違う拡縮で、生まれる場所と向き（親 (1, 2, 3)、自分 1。円錐を 45 度傾けて置く）
        foreach (var mode in new[] { ParticleSystemScalingMode.Hierarchy, ParticleSystemScalingMode.Local, ParticleSystemScalingMode.Shape })
        {
            foreach (var space in new[] { ParticleSystemSimulationSpace.Local, ParticleSystemSimulationSpace.World })
            {
                yield return ($"pe11_nonuniform_{mode}_{space}".ToLowerInvariant(), () =>
                {
                    var parent = new GameObject("parent").transform;
                    parent.localScale = new Vector3(1f, 2f, 3f);
                    var ps = Make(p =>
                    {
                        var m = p.main;
                        m.startSpeed = 1f;
                        m.scalingMode = mode;
                        m.simulationSpace = space;
                        m.gravityModifier = 1f;
                        var e = p.emission;
                        e.SetBursts(new[] { new ParticleSystem.Burst(0f, 50) });
                        var sh = p.shape;
                        sh.enabled = true;
                        sh.shapeType = ParticleSystemShapeType.Cone;
                        sh.angle = 30f;
                        sh.radius = 1f;
                        sh.position = new Vector3(0.5f, 1f, 0f);
                        sh.rotation = new Vector3(45f, 0f, 0f);
                    }, parent);
                    ps.transform.localScale = new Vector3(1f, 1f, 2f);
                    return Record(ps, 1e-4f, 2, 50);
                });
            }
        }

        // ---------------------------------------------------------------- 描いた大きさ（BakeMesh で板の大きさを測る）
        foreach (var mode in new[] { ParticleSystemScalingMode.Local, ParticleSystemScalingMode.Hierarchy, ParticleSystemScalingMode.Shape })
        {
            foreach (var space in new[] { ParticleSystemSimulationSpace.Local, ParticleSystemSimulationSpace.World })
            {
                yield return ($"pc26_drawn_{mode}_{space}".ToLowerInvariant(), () => Drawn(mode, space, new Vector3(3f, 3f, 3f)));
            }
        }
        yield return ("pc27_drawn_nonuniform", () => Drawn(ParticleSystemScalingMode.Hierarchy, ParticleSystemSimulationSpace.Local, new Vector3(1f, 2f, 3f)));
        yield return ("pc27b_drawn_nonuniform_local", () => Drawn(ParticleSystemScalingMode.Local, ParticleSystemSimulationSpace.Local, new Vector3(1f, 2f, 3f)));

        // ---------------------------------------------------------------- 形
        ParticleSystem Shape(Action<ParticleSystem.ShapeModule> set) => Make(p =>
        {
            var m = p.main;
            m.startSpeed = 1f;
            var e = p.emission;
            e.SetBursts(new[] { new ParticleSystem.Burst(0f, 400) });
            var sh = p.shape;
            sh.enabled = true;
            set(sh);
        });
        yield return ("pa12_cone", () => Record(Shape(s => { s.shapeType = ParticleSystemShapeType.Cone; s.angle = 30f; s.radius = 1f; }), 1e-4f, 1, 400));
        yield return ("pa12b_cone_point", () => Record(Shape(s => { s.shapeType = ParticleSystemShapeType.Cone; s.angle = 20f; s.radius = 0.0001f; }), 1e-4f, 1, 400));
        yield return ("pa12c_cone_volume", () => Record(Shape(s => { s.shapeType = ParticleSystemShapeType.ConeVolume; s.angle = 30f; s.radius = 1f; s.length = 2f; }), 1e-4f, 1, 400));
        yield return ("pa12d_sphere", () => Record(Shape(s => { s.shapeType = ParticleSystemShapeType.Sphere; s.radius = 2f; }), 1e-4f, 1, 400));
        yield return ("pa12e_hemisphere", () => Record(Shape(s => { s.shapeType = ParticleSystemShapeType.Hemisphere; s.radius = 2f; }), 1e-4f, 1, 400));
        yield return ("pa12f_box", () => Record(Shape(s => { s.shapeType = ParticleSystemShapeType.Box; s.scale = new Vector3(1f, 2f, 3f); }), 1e-4f, 1, 400));
        yield return ("pa12g_circle", () => Record(Shape(s => { s.shapeType = ParticleSystemShapeType.Circle; s.radius = 1.5f; }), 1e-4f, 1, 400));
        yield return ("pa12h_cone_moved", () => Record(Shape(s =>
        {
            s.shapeType = ParticleSystemShapeType.Cone;
            s.angle = 0f;
            s.radius = 0.0001f;
            s.position = new Vector3(0f, 1f, 0f);
            s.rotation = new Vector3(90f, 0f, 0f);
            s.scale = new Vector3(1f, 1f, 2f);
        }), 1e-4f, 1, 5));
        yield return ("pa12k_cone_scaled", () => Record(Shape(s =>
        {
            s.shapeType = ParticleSystemShapeType.Cone;
            s.angle = 30f;
            s.radius = 1f;
            s.rotation = new Vector3(0f, 0f, 45f);
            s.scale = new Vector3(2f, 1f, 0.5f);
        }), 1e-4f, 1, 400));
        yield return ("pa12i_sphere_shell", () => Record(Shape(s => { s.shapeType = ParticleSystemShapeType.Sphere; s.radius = 2f; s.radiusThickness = 0f; }), 1e-4f, 1, 50));
        yield return ("pa12j_box_shell", () => Record(Shape(s => { s.shapeType = ParticleSystemShapeType.Box; s.boxThickness = Vector3.zero; s.shapeType = ParticleSystemShapeType.BoxShell; s.scale = new Vector3(1f, 2f, 3f); }), 1e-4f, 1, 50));

        // ---------------------------------------------------------------- 範囲の乱数
        yield return ("pa13_ranges", () => Record(Make(ps =>
        {
            var m = ps.main;
            m.startLifetime = new ParticleSystem.MinMaxCurve(0.5f, 1.5f);
            m.startSpeed = new ParticleSystem.MinMaxCurve(1f, 2f);
            m.startSize = new ParticleSystem.MinMaxCurve(0.1f, 0.3f);
            m.startColor = new ParticleSystem.MinMaxGradient(new Color(1f, 0f, 0f, 1f), new Color(0f, 0f, 1f, 0.5f));
            var e = ps.emission;
            e.SetBursts(new[] { new ParticleSystem.Burst(0f, 200) });
        }), 1e-4f, 1, 200));
    }
}
