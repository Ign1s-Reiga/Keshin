#nullable enable
using System;
using System.Collections;
using System.Globalization;
using System.IO;
using System.Text;
using UnityEngine;

// ParticlePlayModeProbe がプレイモードで動かす。物体を出し入れしたり、描画を切ったりしたときの粒の数と再生の時刻を書く
public class ParticlePlayModeRunner : MonoBehaviour
{
    public string OutDir = "";
    public Action? Done;
    private readonly StringBuilder log = new StringBuilder("[\n");

    private static ParticleSystem Make(string name, bool playOnAwake, float rate, int burst)
    {
        var go = new GameObject(name);
        go.SetActive(false);
        var ps = go.AddComponent<ParticleSystem>();
        ps.Stop(true, ParticleSystemStopBehavior.StopEmittingAndClear);
        var m = ps.main;
        m.playOnAwake = playOnAwake;
        m.duration = 5f;
        m.loop = true;
        m.startLifetime = 100f;
        m.startSpeed = 0f;
        // カメラが無いので、見えていないときに止めない
        m.cullingMode = ParticleSystemCullingMode.AlwaysSimulate;
        var e = ps.emission;
        e.rateOverTime = rate;
        e.SetBursts(burst > 0 ? new[] { new ParticleSystem.Burst(0f, (short)burst) } : new ParticleSystem.Burst[0]);
        var sh = ps.shape;
        sh.enabled = false;
        return ps;
    }

    private void Note(string what, ParticleSystem ps)
    {
        Debug.Log($"[probe] {what} frame={Time.frameCount} n={ps.particleCount} time={ps.time} playing={ps.isPlaying}");
        log.Append("{\"what\":\"").Append(what).Append("\",\"frame\":").Append(Time.frameCount).Append(",\"n\":").Append(ps.particleCount)
            .Append(",\"time\":").Append(ps.time.ToString("R", CultureInfo.InvariantCulture)).Append(",\"playing\":").Append(ps.isPlaying ? "true" : "false")
            .Append(",\"emitting\":").Append(ps.isEmitting ? "true" : "false").Append("},\n");
    }

    private IEnumerator Start()
    {
        // バッチモードではフレームがとても短く、粒の時刻がほとんど進まないので、1 フレームを 1/60 秒にする
        Time.captureFramerate = 60;
        var started = Time.realtimeSinceStartup;
        Debug.Log($"[probe] started deltaTime={Time.deltaTime}");
        // A: 最初に 5 個出す。出す・隠す・出し直す
        var a = Make("a", true, 0f, 5);
        a.gameObject.SetActive(true);
        yield return null;
        yield return null;
        yield return null;
        Note("a_shown", a);
        a.gameObject.SetActive(false);
        Note("a_hidden_same_frame", a);
        yield return null;
        Note("a_hidden", a);
        yield return null;
        yield return null;
        a.gameObject.SetActive(true);
        Note("a_reshown_same_frame", a);
        yield return null;
        yield return null;
        Note("a_reshown", a);
        // B: 1 秒に 10 個。0.5 秒たったら隠して出し直す
        var b = Make("b", true, 10f, 0);
        b.gameObject.SetActive(true);
        for (var k = 0; k < 100000 && b.time < 0.5f && Time.realtimeSinceStartup - started < 20f; k++) yield return null;
        Note("b_before", b);
        b.gameObject.SetActive(false);
        yield return null;
        b.gameObject.SetActive(true);
        yield return null;
        Note("b_reshown", b);
        // C: 描画を切って戻す
        var c = Make("c", true, 0f, 5);
        c.gameObject.SetActive(true);
        yield return null;
        yield return null;
        var r = c.GetComponent<ParticleSystemRenderer>();
        r.enabled = false;
        yield return null;
        yield return null;
        Note("c_renderer_off", c);
        r.enabled = true;
        yield return null;
        Note("c_renderer_on", c);
        // D: Play On Awake を切ったもの
        var d = Make("d", false, 0f, 5);
        d.gameObject.SetActive(true);
        yield return null;
        yield return null;
        Note("d_no_play_on_awake", d);
        // E: 親を隠して出し直す
        var parent = new GameObject("parent");
        var e = Make("e", true, 0f, 5);
        e.transform.SetParent(parent.transform, false);
        e.gameObject.SetActive(true);
        yield return null;
        yield return null;
        Note("e_shown", e);
        parent.SetActive(false);
        yield return null;
        parent.SetActive(true);
        yield return null;
        yield return null;
        Note("e_parent_reshown", e);
        log.Append("{\"what\":\"end\",\"seconds\":").Append((Time.realtimeSinceStartup - started).ToString("R", CultureInfo.InvariantCulture)).Append("}\n]");
        File.WriteAllText(Path.Combine(OutDir, "pm01_activation.json"), log.ToString());
        File.WriteAllText(Path.Combine(OutDir, "done.txt"), "ok");
        Done?.Invoke();
    }
}
