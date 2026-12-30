using System;
using System.Collections.Generic;
using System.Linq;
using Keshin.Format;
using UnityEngine;
using UnityEngine.Rendering;
using K = Keshin.Format.Model;
using N = System.Numerics;

namespace Keshin.Unity
{
    /// <summary>
    /// ParticleSystem をパーティクル（particles.json）にする（設計書「particles.json」）。
    /// <list type="bullet">
    /// <item>入れるのは、Play On Awake で、物体が表示中か FX で出せて、ParticleSystemRenderer が有効か FX で有効にでき、Emission が有効か FX で有効にできるもの。
    /// 最初は無効な Emission と ParticleSystemRenderer は gimmick.json の disabledParticleEmissions・disabledParticleRenderers に入れる</item>
    /// <item>写すのは、メイン（長さ・ループ・開始の遅れ・一生・速さ・大きさ・色・重力・空間・再生の速さ・拡縮の効き方・数の上限）、Emission（1 秒あたりの数とバースト）、
    /// Shape（円錐・円錐の中・球・半球・箱・箱の面・円と、その位置・回転・拡縮）、Color over Lifetime、Size over Lifetime、Renderer のマテリアルの画像・混ぜ方・色</item>
    /// <item>値は決まった値か 2 つの値のあいだの乱数のものを写し、曲線のものは始めの値にする。ほかのモジュール（Noise・Collision・Sub Emitters・Texture Sheet Animation・Trails など）は写さない</item>
    /// <item>マテリアルの色は、古いパーティクルのシェーダー（_TintColor）は Unity と同じく 2 倍にし、Standard のパーティクルのシェーダーは _Color をそのまま使う。
    /// 足すか透明度で混ぜるかは、_DstBlend（One なら足す）か、無ければシェーダーの名前（Additive を含めば足す）で決める</item>
    /// </list>
    /// 返すのは、入れた ParticleSystem からパーティクルの番号（GimmickBuilder が Emission と ParticleSystemRenderer の有効の曲線をパーティクルの曲線にするのに使う）
    /// </summary>
    internal static class UnityParticles
    {
        public static Dictionary<ParticleSystem, int> Apply(GameObject clone, AvatarReader reader, FxScan? fx, List<string> warnings)
        {
            var a = reader.Avatar;
            var particleOf = new Dictionary<ParticleSystem, int>();
            var skipped = new Dictionary<string, List<string>>();
            var notes = new Dictionary<string, List<string>>();
            void Skip(string why, string name) => Add(skipped, why, name);
            void Note(string what, string name) => Add(notes, what, name);
            foreach (var ps in clone.GetComponentsInChildren<ParticleSystem>(true))
            {
                var name = ps.gameObject.name;
                var main = ps.main;
                var emission = ps.emission;
                var renderer = ps.GetComponent<ParticleSystemRenderer>();
                if (!main.playOnAwake)
                {
                    Skip("Play On Awake が切れている（アニメーターやスクリプトから再生するものは出しません）", name);
                    continue;
                }
                if (!ps.gameObject.activeInHierarchy && (fx == null || !fx.CanShow(ps.gameObject)))
                {
                    Skip("隠れていて FX のクリップで出せない", name);
                    continue;
                }
                if (renderer == null || (!renderer.enabled && (fx == null || !fx.CanEnableRenderer(renderer))))
                {
                    Skip("描画（ParticleSystemRenderer）が無いか、無効で FX のクリップで有効にできない", name);
                    continue;
                }
                if (!emission.enabled && (fx == null || !fx.CanEmit(ps)))
                {
                    Skip("Emission が無効で FX のクリップで有効にできない", name);
                    continue;
                }
                if (!reader.NodeOf.TryGetValue(ps.transform, out var node))
                {
                    Skip("EditorOnly の中にある", name);
                    continue;
                }
                var def = new K.ParticleSystemDef(Truncate(name), node)
                {
                    Duration = Mathf.Max(main.duration, 0.05f),
                    Loop = main.loop,
                    StartDelay = Mathf.Max(0f, Range(main.startDelay, "開始の遅れ", name, Note).Max),
                    Lifetime = Positive(Range(main.startLifetime, "一生", name, Note)),
                    Speed = Range(main.startSpeed, "速さ", name, Note),
                    Size = NonNegative(Range(main.startSize, "大きさ", name, Note)),
                    Gravity = Range(main.gravityModifier, "重力", name, Note).Max,
                    Space = main.simulationSpace == ParticleSystemSimulationSpace.World ? K.ParticleSpace.World : K.ParticleSpace.Local,
                    SimulationSpeed = Mathf.Max(main.simulationSpeed, 0.0001f),
                    Scaling = main.scalingMode switch
                    {
                        ParticleSystemScalingMode.Hierarchy => K.ParticleScaling.Hierarchy,
                        ParticleSystemScalingMode.Shape => K.ParticleScaling.Shape,
                        _ => K.ParticleScaling.Local,
                    },
                    MaxParticles = Mathf.Clamp(main.maxParticles, 0, KeshinLimits.Default.MaxParticlesPerSystem),
                    Rate = Mathf.Max(0f, Range(emission.rateOverTime, "1 秒あたりの数", name, Note).Max),
                };
                if (main.simulationSpace == ParticleSystemSimulationSpace.Custom) Note("Simulation Space が Custom（Local にしました）", name);
                if (main.startSize3D) Note("大きさを軸ごとに決めている（x だけを使いました）", name);
                if (main.startRotation3D || main.startRotation.mode != ParticleSystemCurveMode.Constant || main.startRotation.constant != 0f) Note("開始の回転（写しません）", name);
                if (main.prewarm) Note("Prewarm（写しません）", name);
                (def.ColorMin, def.ColorMax) = StartColor(main.startColor, name, Note);
                if (emission.rateOverDistance.mode != ParticleSystemCurveMode.Constant || emission.rateOverDistance.constant > 0f) Note("動いた距離あたりの数（写しません）", name);
                for (var i = 0; i < emission.burstCount && i < KeshinLimits.Default.MaxParticleBursts; i++)
                {
                    var b = emission.GetBurst(i);
                    var count = Range(b.count, "バーストの数", name, Note);
                    var interval = Mathf.Max(b.repeatInterval, 0.0001f);
                    // 回数 0 は無限（輪の長さまで）
                    var cycles = b.cycleCount > 0 ? b.cycleCount : Mathf.Max(1, Mathf.FloorToInt((def.Duration - b.time) / interval) + 1);
                    def.Bursts.Add(new K.ParticleBurst(Mathf.Max(0f, b.time), Mathf.Clamp(Mathf.RoundToInt(count.Min), 0, 32767), Mathf.Clamp(Mathf.RoundToInt(count.Max), 0, 32767))
                    {
                        Cycles = Mathf.Clamp(cycles, 1, 100_000),
                        Interval = interval,
                        Probability = Mathf.Clamp01(b.probability),
                    });
                }
                if (ps.shape.enabled) def.Shape = Shape(ps.shape, name, Note);
                if (ps.colorOverLifetime.enabled) def.ColorOverLifetime = Gradient(ps.colorOverLifetime.color, name, Note);
                if (ps.sizeOverLifetime.enabled) def.SizeOverLifetime = SizeCurve(ps.sizeOverLifetime, name, Note);
                foreach (var module in Unsupported(ps)) Note($"{module}（写しません）", name);
                Render(def, renderer, reader, name, Note);
                var index = a.Particles.Systems.Count;
                a.Particles.Systems.Add(def);
                if (!emission.enabled) a.Gimmick.DisabledParticleEmissions.Add(index);
                if (!renderer.enabled) a.Gimmick.DisabledParticleRenderers.Add(index);
                particleOf[ps] = index;
                if (a.Particles.Systems.Count >= KeshinLimits.Default.MaxParticleSystems) break;
            }
            if (a.Particles.Systems.Count > 0) warnings.Add($"パーティクル: ParticleSystem {a.Particles.Systems.Count} 個を入れました");
            foreach (var kv in notes) warnings.Add($"パーティクルの {kv.Key}: {kv.Value.Count} 個（{Names(kv.Value)}）");
            foreach (var kv in skipped) warnings.Add($"入れなかった ParticleSystem {kv.Value.Count} 個: {kv.Key}（{Names(kv.Value)}）");
            return particleOf;
        }

        private static void Add(Dictionary<string, List<string>> map, string key, string name)
        {
            if (!map.TryGetValue(key, out var list)) map[key] = list = new List<string>();
            if (!list.Contains(name)) list.Add(name);
        }

        /// <summary>決まった値か 2 つの値。曲線は始めの値（倍率を掛けたもの）にする</summary>
        private static K.FloatRange Range(ParticleSystem.MinMaxCurve c, string what, string name, Action<string, string> note)
        {
            switch (c.mode)
            {
                case ParticleSystemCurveMode.Constant:
                    return new K.FloatRange(c.constant);
                case ParticleSystemCurveMode.TwoConstants:
                    return new K.FloatRange(Mathf.Min(c.constantMin, c.constantMax), Mathf.Max(c.constantMin, c.constantMax));
                case ParticleSystemCurveMode.Curve:
                    note($"{what}が曲線（始めの値にしました）", name);
                    return new K.FloatRange(c.curve.Evaluate(0f) * c.curveMultiplier);
                default:
                    note($"{what}が 2 つの曲線（始めの値のあいだにしました）", name);
                    var x = c.curveMin.Evaluate(0f) * c.curveMultiplier;
                    var y = c.curveMax.Evaluate(0f) * c.curveMultiplier;
                    return new K.FloatRange(Mathf.Min(x, y), Mathf.Max(x, y));
            }
        }

        private static K.FloatRange Positive(K.FloatRange r) => new K.FloatRange(Mathf.Max(r.Min, 0.0001f), Mathf.Max(r.Max, 0.0001f));

        private static K.FloatRange NonNegative(K.FloatRange r) => new K.FloatRange(Mathf.Max(r.Min, 0f), Mathf.Max(r.Max, 0f));

        private static N.Vector4 Rgba(Color c) => new N.Vector4(Mathf.Clamp01(c.r), Mathf.Clamp01(c.g), Mathf.Clamp01(c.b), Mathf.Clamp01(c.a));

        private static (N.Vector4, N.Vector4) StartColor(ParticleSystem.MinMaxGradient g, string name, Action<string, string> note)
        {
            switch (g.mode)
            {
                case ParticleSystemGradientMode.Color:
                    return (Rgba(g.color), Rgba(g.color));
                case ParticleSystemGradientMode.TwoColors:
                    return (Rgba(g.colorMin), Rgba(g.colorMax));
                case ParticleSystemGradientMode.Gradient:
                    note("開始の色がグラデーション（始めの色にしました）", name);
                    return (Rgba(g.gradient.Evaluate(0f)), Rgba(g.gradient.Evaluate(0f)));
                case ParticleSystemGradientMode.TwoGradients:
                    note("開始の色が 2 つのグラデーション（始めの色のあいだにしました）", name);
                    return (Rgba(g.gradientMin.Evaluate(0f)), Rgba(g.gradientMax.Evaluate(0f)));
                default:
                    note("開始の色が Random Color（グラデーションの始めの色にしました）", name);
                    return (Rgba(g.gradient.Evaluate(0f)), Rgba(g.gradient.Evaluate(0f)));
            }
        }

        private static K.ParticleShape? Shape(ParticleSystem.ShapeModule s, string name, Action<string, string> note)
        {
            K.ParticleShapeType type;
            var thickness = s.radiusThickness;
            switch (s.shapeType)
            {
                case ParticleSystemShapeType.Cone:
                    type = K.ParticleShapeType.Cone;
                    break;
#pragma warning disable 618
                case ParticleSystemShapeType.ConeShell:
                    type = K.ParticleShapeType.Cone;
                    thickness = 0f;
                    break;
                case ParticleSystemShapeType.ConeVolumeShell:
                    type = K.ParticleShapeType.ConeVolume;
                    thickness = 0f;
                    break;
                case ParticleSystemShapeType.SphereShell:
                    type = K.ParticleShapeType.Sphere;
                    thickness = 0f;
                    break;
                case ParticleSystemShapeType.HemisphereShell:
                    type = K.ParticleShapeType.Hemisphere;
                    thickness = 0f;
                    break;
                case ParticleSystemShapeType.CircleEdge:
                    type = K.ParticleShapeType.Circle;
                    thickness = 0f;
                    break;
#pragma warning restore 618
                case ParticleSystemShapeType.ConeVolume:
                    type = K.ParticleShapeType.ConeVolume;
                    break;
                case ParticleSystemShapeType.Sphere:
                    type = K.ParticleShapeType.Sphere;
                    break;
                case ParticleSystemShapeType.Hemisphere:
                    type = K.ParticleShapeType.Hemisphere;
                    break;
                case ParticleSystemShapeType.Box:
                    type = K.ParticleShapeType.Box;
                    break;
                case ParticleSystemShapeType.BoxShell:
                    type = K.ParticleShapeType.BoxShell;
                    if (s.boxThickness != Vector3.zero) note("箱の面の厚み（面だけから出します）", name);
                    break;
                case ParticleSystemShapeType.Circle:
                    type = K.ParticleShapeType.Circle;
                    break;
                default:
                    note($"形 {s.shapeType}（出す物体の中心から出します）", name);
                    return null;
            }
            if (type != K.ParticleShapeType.Box && type != K.ParticleShapeType.BoxShell && s.arc < 360f) note("形の Arc（一周から出します）", name);
            if (s.randomDirectionAmount != 0f || s.sphericalDirectionAmount != 0f || s.randomPositionAmount != 0f) note("形の向きや場所の乱数（写しません）", name);
            if (s.alignToDirection) note("形の Align To Direction（写しません）", name);
            var r = UnitySpace.Rotation(Quaternion.Euler(s.rotation));
            return new K.ParticleShape(type)
            {
                Radius = Mathf.Max(0f, s.radius),
                RadiusThickness = Mathf.Clamp01(thickness),
                Angle = Mathf.Clamp(s.angle, 0f, 90f),
                Length = Mathf.Max(0f, s.length),
                Position = UnitySpace.Position(s.position),
                Rotation = N.Quaternion.Normalize(r),
                Scale = UnitySpace.Scale(s.scale),
            };
        }

        private static K.ParticleGradient? Gradient(ParticleSystem.MinMaxGradient c, string name, Action<string, string> note)
        {
            Gradient g;
            switch (c.mode)
            {
                case ParticleSystemGradientMode.Gradient:
                    g = c.gradient;
                    break;
                case ParticleSystemGradientMode.TwoGradients:
                    note("一生のあいだの色が 2 つのグラデーション（大きいほうを使いました）", name);
                    g = c.gradientMax;
                    break;
                case ParticleSystemGradientMode.Color:
                case ParticleSystemGradientMode.TwoColors:
                    var color = c.mode == ParticleSystemGradientMode.Color ? c.color : c.colorMax;
                    if (c.mode == ParticleSystemGradientMode.TwoColors) note("一生のあいだの色が 2 つの色（大きいほうを使いました）", name);
                    var fixedColor = new K.ParticleGradient();
                    fixedColor.Colors.Add((0f, new N.Vector3(Mathf.Clamp01(color.r), Mathf.Clamp01(color.g), Mathf.Clamp01(color.b))));
                    fixedColor.Alphas.Add((0f, Mathf.Clamp01(color.a)));
                    return fixedColor;
                default:
                    note("一生のあいだの色が Random Color（写しません）", name);
                    return null;
            }
            if (g == null) return null;
            var out_ = new K.ParticleGradient { Mode = g.mode == GradientMode.Fixed ? K.ParticleGradientMode.Fixed : K.ParticleGradientMode.Blend };
            if (g.mode != GradientMode.Blend && g.mode != GradientMode.Fixed) note($"グラデーションの {g.mode}（Blend にしました）", name);
            // キーの時刻は Unity が 16 ビットで持つ値のまま（並びは時刻の順）
            foreach (var k in g.colorKeys.OrderBy(k => k.time).Take(KeshinLimits.Default.MaxGradientKeys)) out_.Colors.Add((Mathf.Clamp01(k.time), new N.Vector3(Mathf.Clamp01(k.color.r), Mathf.Clamp01(k.color.g), Mathf.Clamp01(k.color.b))));
            foreach (var k in g.alphaKeys.OrderBy(k => k.time).Take(KeshinLimits.Default.MaxGradientKeys)) out_.Alphas.Add((Mathf.Clamp01(k.time), Mathf.Clamp01(k.alpha)));
            if (out_.Colors.Count == 0) out_.Colors.Add((0f, N.Vector3.One));
            if (out_.Alphas.Count == 0) out_.Alphas.Add((0f, 1f));
            return out_;
        }

        private static float[]? SizeCurve(ParticleSystem.SizeOverLifetimeModule m, string name, Action<string, string> note)
        {
            if (m.separateAxes) note("大きさの変わり方を軸ごとに決めている（x だけを使いました）", name);
            var c = m.size;
            AnimationCurve curve;
            switch (c.mode)
            {
                case ParticleSystemCurveMode.Constant:
                    return new[] { 0f, c.constant, 0f, 0f };
                case ParticleSystemCurveMode.TwoConstants:
                    note("大きさの変わり方が 2 つの値（大きいほうを使いました）", name);
                    return new[] { 0f, Mathf.Max(c.constantMin, c.constantMax), 0f, 0f };
                case ParticleSystemCurveMode.Curve:
                    curve = c.curve;
                    break;
                default:
                    note("大きさの変わり方が 2 つの曲線（大きいほうを使いました）", name);
                    curve = c.curveMax;
                    break;
            }
            if (curve == null || curve.length == 0) return null;
            var k = c.curveMultiplier;
            var keys = curve.keys.Where(x => x.time >= 0f && x.time <= 1f).OrderBy(x => x.time).ToList();
            if (keys.Count == 0) return new[] { 0f, curve.Evaluate(0f) * k, 0f, 0f };
            if (keys.Any(x => x.weightedMode != WeightedMode.None)) note("大きさの曲線の重み付きの傾き（重みを使わずに描きます）", name);
            var outKeys = new List<float>();
            var last = float.NegativeInfinity;
            foreach (var x in keys)
            {
                if (!(x.time > last)) continue;
                last = x.time;
                outKeys.Add(x.time);
                outKeys.Add(x.value * k);
                outKeys.Add(float.IsInfinity(x.inTangent) ? float.PositiveInfinity : x.inTangent * k);
                outKeys.Add(float.IsInfinity(x.outTangent) ? float.PositiveInfinity : x.outTangent * k);
            }
            return outKeys.ToArray();
        }

        /// <summary>有効で、写さないモジュールの名前</summary>
        private static IEnumerable<string> Unsupported(ParticleSystem ps)
        {
            if (ps.velocityOverLifetime.enabled) yield return "Velocity over Lifetime";
            if (ps.limitVelocityOverLifetime.enabled) yield return "Limit Velocity over Lifetime";
            if (ps.inheritVelocity.enabled) yield return "Inherit Velocity";
            if (ps.lifetimeByEmitterSpeed.enabled) yield return "Lifetime by Emitter Speed";
            if (ps.forceOverLifetime.enabled) yield return "Force over Lifetime";
            if (ps.colorBySpeed.enabled) yield return "Color by Speed";
            if (ps.sizeBySpeed.enabled) yield return "Size by Speed";
            if (ps.rotationOverLifetime.enabled) yield return "Rotation over Lifetime";
            if (ps.rotationBySpeed.enabled) yield return "Rotation by Speed";
            if (ps.externalForces.enabled) yield return "External Forces";
            if (ps.noise.enabled) yield return "Noise";
            if (ps.collision.enabled) yield return "Collision";
            if (ps.trigger.enabled) yield return "Triggers";
            if (ps.subEmitters.enabled) yield return "Sub Emitters";
            if (ps.textureSheetAnimation.enabled) yield return "Texture Sheet Animation";
            if (ps.lights.enabled) yield return "Lights";
            if (ps.trails.enabled) yield return "Trails";
            if (ps.customData.enabled) yield return "Custom Data";
        }

        /// <summary>描き方（画像・混ぜ方・色）。マテリアルの値を読む</summary>
        private static void Render(K.ParticleSystemDef def, ParticleSystemRenderer r, AvatarReader reader, string name, Action<string, string> note)
        {
            if (r.renderMode != ParticleSystemRenderMode.Billboard) note($"描き方が {r.renderMode}（カメラに向けた板で描きます）", name);
            else if (r.alignment != ParticleSystemRenderSpace.View) note($"板の向きが {r.alignment}（カメラに向けます）", name);
            var m = r.sharedMaterial;
            if (m == null)
            {
                note("マテリアルが無い（白で描きます）", name);
                return;
            }
            var shader = m.shader != null ? m.shader.name : "";
            var texture = m.HasProperty("_MainTex") ? m.GetTexture("_MainTex") : m.mainTexture;
            if (texture != null)
            {
                def.Image = reader.ImageOf(new TextureSource(texture));
                if (texture.wrapMode == TextureWrapMode.Clamp) def.Wrap = K.ParticleWrap.Clamp;
            }
            if (m.HasProperty("_DstBlend"))
            {
                var dst = (BlendMode)Mathf.RoundToInt(m.GetFloat("_DstBlend"));
                def.Blend = dst == BlendMode.One ? K.ParticleBlend.Additive : K.ParticleBlend.Alpha;
                if (dst != BlendMode.One && dst != BlendMode.OneMinusSrcAlpha) note($"混ぜ方（_DstBlend が {dst}。透明度で混ぜます）", name);
            }
            else
            {
                def.Blend = shader.IndexOf("Additive", StringComparison.OrdinalIgnoreCase) >= 0 ? K.ParticleBlend.Additive : K.ParticleBlend.Alpha;
                if (shader.IndexOf("Multiply", StringComparison.OrdinalIgnoreCase) >= 0 || shader.IndexOf("Premultiply", StringComparison.OrdinalIgnoreCase) >= 0)
                {
                    note($"シェーダー {shader} の混ぜ方（透明度で混ぜます）", name);
                }
            }
            if (m.HasProperty("_TintColor"))
            {
                // 古いパーティクルのシェーダーは 2 × 頂点の色 × _TintColor × 画像。リニアのプロジェクトでは、リニアの空間で 2 倍したものをガンマに戻す
                var t = m.GetColor("_TintColor");
                var linear = QualitySettings.activeColorSpace == ColorSpace.Linear;
                float Twice(float v) => linear ? Mathf.LinearToGammaSpace(2f * Mathf.GammaToLinearSpace(v)) : 2f * v;
                def.Tint = new N.Vector4(Mathf.Clamp(Twice(t.r), 0f, 16f), Mathf.Clamp(Twice(t.g), 0f, 16f), Mathf.Clamp(Twice(t.b), 0f, 16f), Mathf.Clamp(2f * t.a, 0f, 16f));
                if (shader.IndexOf("Particles/", StringComparison.Ordinal) < 0) note($"シェーダー {shader} の色（古いパーティクルのシェーダーと同じく _TintColor を 2 倍にしました）", name);
            }
            else if (m.HasProperty("_Color"))
            {
                var c = m.GetColor("_Color");
                def.Tint = new N.Vector4(Mathf.Clamp(c.r, 0f, 16f), Mathf.Clamp(c.g, 0f, 16f), Mathf.Clamp(c.b, 0f, 16f), Mathf.Clamp(c.a, 0f, 16f));
                if (!shader.StartsWith("Particles/", StringComparison.Ordinal)) note($"シェーダー {shader} の色（_Color を掛けました）", name);
            }
        }

        private static string Names(List<string> names) => string.Join("、", names.Take(5)) + (names.Count > 5 ? " など" : "");

        /// <summary>名前を .keshin の名前の上限のバイト数までにする</summary>
        private static string Truncate(string s)
        {
            while (System.Text.Encoding.UTF8.GetByteCount(s) > KeshinLimits.Default.MaxStringBytes) s = s.Substring(0, s.Length - 1);
            return s;
        }
    }
}
