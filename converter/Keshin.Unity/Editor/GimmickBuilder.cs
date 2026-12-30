using System;
using System.Collections.Generic;
using System.Globalization;
using System.Linq;
using Keshin.Format;
using Keshin.Format.Images;
using Keshin.Format.Import;
using UnityEditor;
using UnityEditor.Animations;
using UnityEngine;
using K = Keshin.Format.Model;
using Object = UnityEngine.Object;

namespace Keshin.Unity
{
    /// <summary>
    /// FX レイヤー・表情メニュー・パラメーターを gimmick.json の形（<see cref="K.Gimmick"/>）にする（設計書「ギミックの作り方」）。
    /// メッシュと揺れものを読んだ後に呼ぶ（曲線をノード・シェイプキー・マテリアル枠・揺れものの番号に直すため）。
    /// <list type="bullet">
    /// <item>写す曲線: 物体の表示、描画の有効、シェイプキー、マテリアルの差し替え、位置・回転・オイラー角・拡縮、PhysBone の有効と allowCollision、
    /// PhysBone のコライダーの有効、コンストレイント（Unity と VRChat Constraints）の有効・重み・source の重み。ほかは捨てて種類ごとの数を注意に出す</item>
    /// <item>取り出したクリップで名前が戻っていない部品の欄（<c>script_0x&lt;16 進&gt;_…</c>）は、部品のシリアライズされた欄の道筋の CRC32 と照らし合わせて 1 つだけ合えばその欄とする</item>
    /// <item>状態と遷移は Unity の値をそのまま写す。サブステートマシンの中の状態は 1 列に並べ、入口・出口は行き先の分かれに開く（<see cref="Layer"/>）。
    /// 正規化した切り替え時間は、割合のまま書く（Mod が遷移を起こしたときの状態の時間で数える）</item>
    /// <item>何も動かさないレイヤー、どのレイヤーにも使われないパラメーターを動かすメニュー項目、空になったサブメニューは消す</item>
    /// <item>寝姿勢（<see cref="K.Poses"/>）: Base レイヤーの遷移のうち、整数の表情のパラメーターが値 N（1〜255）に等しいことを条件にし、
    /// クリップ 1 本の状態へ行くものを集める。行き先が値ごとに分かれていれば、いちばん多くの遷移が行く状態を使う。
    /// 値のいちばん多いパラメーターを寝姿勢のパラメーターにし、その状態の焼き方を <see cref="PoseSource"/> にして返す（焼くのは <see cref="PoseBaker"/>）。
    /// 寝姿勢のパラメーターと再生位置のパラメーターは、レイヤーが使わなくてもメニューとともに残す</item>
    /// </list>
    /// </summary>
    internal sealed class GimmickBuilder
    {
        private const float Inf = float.PositiveInfinity;

        private readonly FxScan fx;
        private readonly AvatarReader reader;
        private readonly IReadOnlyDictionary<Behaviour, int> springOf;
        private readonly IReadOnlyDictionary<Behaviour, int> colliderOf;
        private readonly IReadOnlyDictionary<Behaviour, UnityConstraints.Placed> constraintOf;
        private readonly IReadOnlyDictionary<Behaviour, int> soundOf;
        private readonly IReadOnlyDictionary<ParticleSystem, int> particleOf;
        private readonly List<string> warnings;
        private readonly K.Gimmick g = new K.Gimmick();
        private readonly Dictionary<string, int> paramIndex = new Dictionary<string, int>(StringComparer.Ordinal);
        private readonly Dictionary<AnimationClip, int> clipIndex = new Dictionary<AnimationClip, int>();
        private readonly Dictionary<Object, int> menuIndex = new Dictionary<Object, int>();
        private readonly List<Texture2D> iconTextures = new List<Texture2D>();

        /// <summary>表情のパラメーター（メニューから動かせるもの）の名前</summary>
        private readonly HashSet<string> expressionParams = new HashSet<string>(StringComparer.Ordinal);

        private readonly List<PoseSource> poseSources = new List<PoseSource>();

        /// <summary>写さなかったもの（理由 → 数）</summary>
        private readonly SortedDictionary<string, int> dropped = new SortedDictionary<string, int>(StringComparer.Ordinal);

        private readonly Dictionary<string, int> droppedCurves = new Dictionary<string, int>(StringComparer.Ordinal);
        private readonly Dictionary<int, Dictionary<uint, int>> morphByCrc = new Dictionary<int, Dictionary<uint, int>>();
        private readonly Dictionary<Behaviour, Dictionary<uint, string?>> propertyByCrc = new Dictionary<Behaviour, Dictionary<uint, string?>>();
        private int missingPaths;
        private int morphsByCrc;
        private int propertiesByCrc;
        private int springTracks;
        private int collisionTracks;
        private int colliderTracks;
        private int constraintTracks;
        private int soundTracks;
        private int particleTracks;
        private int overlappingCurves;

        private GimmickBuilder(FxScan fx, AvatarReader reader, IReadOnlyDictionary<Behaviour, int> springOf, IReadOnlyDictionary<Behaviour, int> colliderOf, IReadOnlyDictionary<Behaviour, UnityConstraints.Placed> constraintOf,
            IReadOnlyDictionary<Behaviour, int> soundOf, IReadOnlyDictionary<ParticleSystem, int> particleOf, List<string> warnings)
        {
            this.fx = fx;
            this.reader = reader;
            this.springOf = springOf;
            this.colliderOf = colliderOf;
            this.constraintOf = constraintOf;
            this.soundOf = soundOf;
            this.particleOf = particleOf;
            this.warnings = warnings;
        }

        /// <summary>
        /// ギミックを作って <see cref="AvatarReader.Avatar"/> に入れる。アイコンも足す。
        /// <paramref name="springOf"/> は PhysBone の部品から、入れた揺れものの番号。
        /// <paramref name="colliderOf"/> は PhysBone のコライダーの部品から、入れたコライダーの番号。
        /// <paramref name="constraintOf"/> はコンストレイントの部品から、入れた先（<see cref="UnityConstraints.Apply"/> が返したもの）。
        /// <paramref name="particleOf"/> は ParticleSystem から、入れたパーティクルの番号（<see cref="UnityParticles.Apply"/> が返したもの）。返すのは焼く寝姿勢
        /// </summary>
        public static IReadOnlyList<PoseSource> Build(FxScan fx, AvatarReader reader, IReadOnlyDictionary<Behaviour, int> springOf, IReadOnlyDictionary<Behaviour, int> colliderOf,
            IReadOnlyDictionary<Behaviour, UnityConstraints.Placed> constraintOf, IReadOnlyDictionary<Behaviour, int> soundOf, IReadOnlyDictionary<ParticleSystem, int> particleOf, List<string> warnings)
        {
            var b = new GimmickBuilder(fx, reader, springOf, colliderOf, constraintOf, soundOf, particleOf, warnings);
            b.Run();
            return b.poseSources;
        }

        private void Run()
        {
            var a = reader.Avatar;
            for (var i = 0; i < reader.Transforms.Count; i++) if (!reader.Transforms[i].gameObject.activeSelf) g.Hidden.Add(i);
            foreach (var r in reader.GimmickRenderers) if (!r.enabled) g.Disabled.Add(reader.NodeOf[r.transform]);
            g.Disabled.Sort();

            Parameters();
            if (fx.Fx != null)
            {
                var layers = fx.Fx.layers;
                for (var i = 0; i < layers.Length; i++) Layer(layers[i], i);
            }
            if (fx.Menu != null) MenuIndex(fx.Menu);
            Poses();

            var before = (Layers: g.Layers.Count, Controls: g.Menus.Sum(m => m.Controls.Count));
            Prune();
            Icons();
            a.Gimmick.Hidden.AddRange(g.Hidden);
            a.Gimmick.Disabled.AddRange(g.Disabled);
            a.Gimmick.Parameters.AddRange(g.Parameters);
            a.Gimmick.Clips.AddRange(g.Clips);
            a.Gimmick.Layers.AddRange(g.Layers);
            a.Gimmick.Menus.AddRange(g.Menus);
            a.Gimmick.Poses = g.Poses;
            Report(before.Layers - g.Layers.Count, before.Controls - g.Menus.Sum(m => m.Controls.Count));
        }

        private void Drop(string what, int n = 1)
        {
            dropped.TryGetValue(what, out var v);
            dropped[what] = v + n;
        }

        // ------------------------------------------------------------ パラメーター

        /// <summary>表情のパラメーター（初期値・保存・同期）と、FX の中だけで使うもの（同期しない。初期値はアニメーターの値）</summary>
        private void Parameters()
        {
            if (fx.Parameters != null)
            {
                var list = new SerializedObject(fx.Parameters).FindProperty("parameters");
                for (var i = 0; list != null && i < list.arraySize; i++)
                {
                    var p = list.GetArrayElementAtIndex(i);
                    var name = p.FindPropertyRelative("name")?.stringValue ?? "";
                    if (name.Length == 0) continue;
                    if (paramIndex.ContainsKey(name))
                    {
                        Drop($"同じ名前の表情のパラメーター（「{name}」など。最初のものを使う）");
                        continue;
                    }
                    var type = (p.FindPropertyRelative("valueType")?.intValue ?? 0) switch
                    {
                        0 => K.ParamType.Int,
                        1 => K.ParamType.Float,
                        _ => K.ParamType.Bool,
                    };
                    var synced = p.FindPropertyRelative("networkSynced");
                    expressionParams.Add(name);
                    Add(new K.AvatarParameter(name, type)
                    {
                        Default = Clamp(type, p.FindPropertyRelative("defaultValue")?.floatValue ?? 0f),
                        Saved = p.FindPropertyRelative("saved")?.boolValue ?? false,
                        Synced = synced == null || synced.boolValue,
                    });
                }
            }
            if (fx.Fx == null) return;
            foreach (var p in fx.Fx.parameters)
            {
                var (type, value) = p.type switch
                {
                    AnimatorControllerParameterType.Float => (K.ParamType.Float, p.defaultFloat),
                    AnimatorControllerParameterType.Int => (K.ParamType.Int, (float)p.defaultInt),
                    AnimatorControllerParameterType.Trigger => (K.ParamType.Trigger, 0f),
                    _ => (K.ParamType.Bool, p.defaultBool ? 1f : 0f),
                };
                if (paramIndex.TryGetValue(p.name, out var known))
                {
                    // 表情のパラメーターと FX で型が違えば、VRChat が FX の型へ変えて渡す
                    var expression = g.Parameters[known];
                    if (type == K.ParamType.Trigger) Drop("表情のパラメーターと同じ名前の、FX のトリガー（表情のパラメーターの型で扱う）");
                    else if (type != expression.Type && expression.Type != K.ParamType.Trigger) expression.AnimatorType = type;
                    continue;
                }
                Add(new K.AvatarParameter(p.name, type) { Default = Clamp(type, value) });
            }
        }

        private void Add(K.AvatarParameter p)
        {
            paramIndex[p.Name] = g.Parameters.Count;
            g.Parameters.Add(p);
        }

        private static float Clamp(K.ParamType type, float v) => type switch
        {
            K.ParamType.Bool or K.ParamType.Trigger => v != 0f ? 1f : 0f,
            K.ParamType.Int => Mathf.Clamp(Mathf.Round(v), 0f, 255f),
            _ => Mathf.Clamp(v, -1f, 1f),
        };

        private int Param(string name) => paramIndex.TryGetValue(name, out var i) ? i : -1;

        // ------------------------------------------------------------ 寝姿勢

        private void Poses()
        {
            var controller = fx.Base;
            if (controller == null) return;
            // パラメーターの名前 → 値 → 行き先の状態 → 遷移の数
            var votes = new Dictionary<string, SortedDictionary<int, Dictionary<AnimatorState, int>>>(StringComparer.Ordinal);
            void Scan(AnimatorStateMachine sm)
            {
                foreach (var t in sm.anyStateTransitions.Concat(sm.states.SelectMany(s => s.state.transitions)))
                {
                    if (t == null || t.mute || t.destinationState == null || !(t.destinationState.motion is AnimationClip)) continue;
                    foreach (var c in t.conditions)
                    {
                        if (c.mode != AnimatorConditionMode.Equals || !expressionParams.Contains(c.parameter)) continue;
                        var p = Param(c.parameter);
                        var v = Mathf.RoundToInt(c.threshold);
                        if (p < 0 || g.Parameters[p].Type != K.ParamType.Int || v < 1 || v > 255 || Mathf.Abs(c.threshold - v) > 1e-4f) continue;
                        if (!votes.TryGetValue(c.parameter, out var byValue)) votes[c.parameter] = byValue = new SortedDictionary<int, Dictionary<AnimatorState, int>>();
                        if (!byValue.TryGetValue(v, out var states)) byValue[v] = states = new Dictionary<AnimatorState, int>();
                        states.TryGetValue(t.destinationState, out var n);
                        states[t.destinationState] = n + 1;
                    }
                }
                foreach (var child in sm.stateMachines) Scan(child.stateMachine);
            }
            foreach (var layer in controller.layers) if (layer.stateMachine != null) Scan(layer.stateMachine);
            if (votes.Count == 0) return;

            var (param, values) = votes.OrderByDescending(kv => kv.Value.Count).First();
            var poses = new K.Poses(Param(param));
            foreach (var kv in values)
            {
                var state = kv.Value.OrderByDescending(s => s.Value).First().Key;
                var clip = fx.Clip((AnimationClip)state.motion);
                var label = $"寝姿勢 {kv.Key}（状態「{state.name}」・クリップ「{clip.name}」）";
                if (!MotionSlots.Usable(clip, out var why))
                {
                    warnings.Add($"{label}は使いません: {why}");
                    continue;
                }
                var time = -1;
                if (state.timeParameterActive)
                {
                    time = Param(state.timeParameter);
                    if (time < 0 || g.Parameters[time].Type != K.ParamType.Float) warnings.Add($"{label}の再生位置のパラメーター「{state.timeParameter}」が無いので、最初の姿勢にします");
                }
                var scrub = time >= 0 && g.Parameters[time].Type == K.ParamType.Float;
                poses.Items.Add(new K.PoseItem(kv.Key, K.MotionSet.Pose + kv.Key) { TimeParameter = scrub ? time : -1 });
                poseSources.Add(new PoseSource(kv.Key, clip, state.mirror, scrub, label));
            }
            if (poses.Items.Count == 0) return;
            g.Poses = poses;
            var mirrored = poseSources.Count(s => s.Mirror);
            var scrubbed = poseSources.Count(s => s.Scrub);
            warnings.Add($"寝姿勢: パラメーター「{param}」の値 {string.Join("・", poses.Items.Select(i => i.Value))} を Base レイヤーから入れます（反転 {mirrored} 個、再生位置をパラメーターで決めるもの {scrubbed} 個）");
        }

        // ------------------------------------------------------------ レイヤー

        /// <summary>
        /// レイヤー 1 つ。サブステートマシンの中の状態も 1 列に並べ、サブステートマシンへの遷移とサブステートマシンの出口は、
        /// 遷移が起きたときに順に確かめる行き先（<see cref="K.Transition.Branches"/>）に開く（<see cref="StateMachineRoutes"/>）。
        /// いちばん上の出口は、Mod が再生中にレイヤーの入口の遷移（<see cref="K.AnimLayer.Entry"/>）を確かめる。始めたときは入口の遷移を見ない
        /// </summary>
        private void Layer(AnimatorControllerLayer layer, int index)
        {
            if (layer.syncedLayerIndex >= 0)
            {
                Drop("同期レイヤー（syncedLayerIndex）");
                return;
            }
            var sm = layer.stateMachine;
            if (sm == null) return;
            var additive = layer.blendingMode == AnimatorLayerBlendingMode.Additive;
            var m = new StateMachineRoutes(sm, why => Drop(why));
            if (m.SubAnyStates > 0) Drop("サブステートマシンの Any State の遷移（Unity でも使われない）", m.SubAnyStates);
            // Unity は最初のレイヤーの重みを常に 1 として扱う
            var k = new K.AnimLayer(layer.name)
            {
                Weight = index == 0 ? 1f : Mathf.Clamp01(layer.defaultWeight),
                DefaultState = Math.Max(0, m.States.IndexOf(sm.defaultState)),
                Blending = additive ? K.LayerBlending.Additive : K.LayerBlending.Override,
                Mask = Mask(layer.avatarMask),
            };
            foreach (var r in StateMachineRoutes.UpToUnconditional(m.Enter(sm, withDefault: false)))
            {
                var branch = new K.TransitionBranch(r.Destination);
                if (r.Destination >= 0 && Conditions(r.Conditions, branch.Conditions)) k.Entry.Add(branch);
                else Drop("無いパラメーターを見る入口の遷移");
            }
            for (var i = 0; i < m.States.Count; i++)
            {
                var s = m.States[i];
                if (s.behaviours.Any(b => b != null && b.GetType().Name.Contains("ParameterDriver"))) Drop("パラメーター駆動（VRCAvatarParameterDriver）");
                var state = new K.AnimState(Truncate(m.Names[i]))
                {
                    Speed = s.speed,
                    WriteDefaults = s.writeDefaultValues,
                    TimeParameter = s.timeParameterActive ? Param(s.timeParameter) : -1,
                    SpeedParameter = SpeedParameter(s),
                    Motion = Motion(s.motion),
                };
                foreach (var t in StateMachineRoutes.Active(s.transitions))
                {
                    var kt = Transition(m, t, m.Owners[i], false);
                    if (kt != null) state.Transitions.Add(kt);
                }
                k.States.Add(state);
            }
            foreach (var t in StateMachineRoutes.Active(sm.anyStateTransitions))
            {
                var kt = Transition(m, t, sm, true);
                if (kt != null) k.AnyState.Add(kt);
            }
            if (additive && k.States.Any(s => Clips(s.Motion).Any(c => g.Clips[c.Clip].Tracks.Any(t => t.Kind == K.TrackKind.Rotation || t.Kind == K.TrackKind.Euler)))) Drop("加算のレイヤーの回転（再生しない）");
            if (k.States.Count > 0) g.Layers.Add(k);
        }

        /// <summary>
        /// Avatar Mask の有効な Transform のノード（位置・回転・拡縮の曲線だけに効く）。Transform が 1 つも無いマスクは何も止めない（Unity で確かめた）ので null。
        /// アバターのノードにならない道筋（アバターのいちばん上など）は捨てる
        /// </summary>
        private List<int>? Mask(AvatarMask? mask)
        {
            if (mask == null || mask.transformCount == 0) return null;
            var nodes = new List<int>();
            for (var t = 0; t < mask.transformCount; t++)
            {
                if (!mask.GetTransformActive(t)) continue;
                var node = reader.Find(mask.GetTransformPath(t));
                if (node >= 0 && !nodes.Contains(node)) nodes.Add(node);
            }
            return nodes;
        }

        /// <summary>
        /// Unity の遷移 1 本。行き先が開いて複数になれば、最後の条件のないものを <see cref="K.Transition.Destination"/> に、ほかを順に分かれにする。
        /// 正規化した切り替え時間は割合のまま書く（<see cref="K.Transition.DurationRelative"/>）
        /// </summary>
        private K.Transition? Transition(StateMachineRoutes m, AnimatorStateTransition t, AnimatorStateMachine owner, bool anyState)
        {
            var routes = StateMachineRoutes.UpToUnconditional(m.Follow(t, owner));
            if (routes.Count == 0 || routes[routes.Count - 1].Conditions.Count > 0)
            {
                Drop("行き先の無い遷移");
                return null;
            }
            var fallback = routes[routes.Count - 1].Destination;
            var k = new K.Transition
            {
                Destination = fallback,
                HasExitTime = t.hasExitTime,
                ExitTime = t.exitTime,
                Duration = Mathf.Clamp(t.duration, 0f, 60f),
                DurationRelative = !t.hasFixedDuration,
                Offset = Mathf.Clamp01(t.offset),
                Interruption = Interruption(t.interruptionSource),
                OrderedInterruption = t.orderedInterruption,
                CanTransitionToSelf = anyState && t.canTransitionToSelf,
            };
            if (!Conditions(t.conditions, k.Conditions))
            {
                Drop("無いパラメーターを見る遷移");
                return null;
            }
            foreach (var r in routes.Take(routes.Count - 1))
            {
                var branch = new K.TransitionBranch(r.Destination);
                if (Conditions(r.Conditions, branch.Conditions)) k.Branches.Add(branch);
                else Drop("無いパラメーターを見る、サブステートマシンの入口・出口の遷移");
            }
            return k;
        }

        /// <summary>条件を写す。無いパラメーターを見る条件があれば false</summary>
        private bool Conditions(IEnumerable<AnimatorCondition> source, List<K.Condition> into)
        {
            foreach (var c in source)
            {
                var p = Param(c.parameter);
                if (p < 0) return false;
                into.Add(new K.Condition(p, Mode(c.mode), c.threshold));
            }
            return true;
        }

        private static K.InterruptionSource Interruption(TransitionInterruptionSource s) => s switch
        {
            TransitionInterruptionSource.Source => K.InterruptionSource.Source,
            TransitionInterruptionSource.Destination => K.InterruptionSource.Destination,
            TransitionInterruptionSource.SourceThenDestination => K.InterruptionSource.SourceThenDestination,
            TransitionInterruptionSource.DestinationThenSource => K.InterruptionSource.DestinationThenSource,
            _ => K.InterruptionSource.None,
        };

        /// <summary>速さに掛けるパラメーター（FX で小数のもの）。無ければ -1</summary>
        private int SpeedParameter(AnimatorState s)
        {
            if (!s.speedParameterActive) return -1;
            var p = Param(s.speedParameter);
            if (p >= 0 && (g.Parameters[p].AnimatorType ?? g.Parameters[p].Type) == K.ParamType.Float) return p;
            Drop("無いか小数でない、速さのパラメーター（決まった速さで流す）");
            return -1;
        }

        private static K.ConditionMode Mode(AnimatorConditionMode m) => m switch
        {
            AnimatorConditionMode.If => K.ConditionMode.If,
            AnimatorConditionMode.IfNot => K.ConditionMode.IfNot,
            AnimatorConditionMode.Greater => K.ConditionMode.Greater,
            AnimatorConditionMode.Less => K.ConditionMode.Less,
            AnimatorConditionMode.Equals => K.ConditionMode.Equal,
            _ => K.ConditionMode.NotEqual,
        };

        /// <summary>
        /// 状態で流すもの。ブレンドツリーは子へたどる（1 次元・2 次元・ダイレクト、入れ子も）。モーションの無い子は Unity でも無いものとして混ぜるので書かない。
        /// 上限（子の数・入れ子の深さ・状態 1 つの中の数）を超えた分は捨てる
        /// </summary>
        private K.Motion? Motion(UnityEngine.Motion? m)
        {
            var count = 0;
            return Motion(m, 0, ref count);
        }

        private K.Motion? Motion(UnityEngine.Motion? m, int depth, ref int count)
        {
            if (m == null) return null;
            if (count >= KeshinLimits.Default.MaxBlendMotions)
            {
                Drop("状態 1 つに多すぎるアニメーションとブレンドツリー");
                return null;
            }
            switch (m)
            {
                case AnimationClip c:
                    count++;
                    return new K.ClipMotion(ClipIndex(c));
                case BlendTree b:
                    if (depth >= KeshinLimits.Default.MaxBlendDepth)
                    {
                        Drop("入れ子が深すぎるブレンドツリー");
                        return null;
                    }
                    var type = BlendType(b.blendType);
                    if (type == null)
                    {
                        Drop("混ぜ方の分からないブレンドツリー");
                        return null;
                    }
                    var k = new K.BlendTreeMotion(type.Value);
                    var plane = type != K.BlendType.Simple1D && type != K.BlendType.Direct;
                    if (type != K.BlendType.Direct)
                    {
                        k.Parameter = Param(b.blendParameter);
                        if (plane) k.ParameterY = Param(b.blendParameterY);
                        if (k.Parameter < 0 || (plane && k.ParameterY < 0))
                        {
                            Drop("無いパラメーターで混ぜるブレンドツリー");
                            return null;
                        }
                    }
                    else
                    {
                        k.Normalized = new SerializedObject(b).FindProperty("m_NormalizedBlendValues")?.boolValue ?? false;
                    }
                    count++;
                    foreach (var child in b.children)
                    {
                        if (child.motion == null) continue;
                        if (k.Children.Count >= KeshinLimits.Default.MaxBlendChildren)
                        {
                            Drop("子の多すぎるブレンドツリーの子");
                            break;
                        }
                        var parameter = -1;
                        if (type == K.BlendType.Direct)
                        {
                            parameter = Param(child.directBlendParameter);
                            if (parameter < 0)
                            {
                                // Unity でも重みが付かない
                                Drop("無いパラメーターを重みにする、ダイレクトのブレンドツリーの子");
                                continue;
                            }
                        }
                        var motion = Motion(child.motion, depth + 1, ref count);
                        if (motion == null) continue;
                        var timeScale = child.timeScale;
                        if (!(timeScale >= K.BlendChild.MinTimeScale && timeScale <= K.BlendChild.MaxTimeScale))
                        {
                            Drop("0 以下か大きすぎる、ブレンドツリーの子の速さ（1 として扱う）");
                            timeScale = 1f;
                        }
                        k.Children.Add(new K.BlendChild(motion)
                        {
                            Threshold = child.threshold,
                            X = child.position.x,
                            Y = child.position.y,
                            Parameter = parameter,
                            TimeScale = timeScale,
                            CycleOffset = Mathf.Clamp(child.cycleOffset, -K.BlendChild.MaxCycleOffset, K.BlendChild.MaxCycleOffset),
                        });
                    }
                    return k.Children.Count > 0 ? k : null;
                default:
                    Drop("アニメーションでもブレンドツリーでもない motion");
                    return null;
            }
        }

        private static K.BlendType? BlendType(BlendTreeType t) => t switch
        {
            BlendTreeType.Simple1D => K.BlendType.Simple1D,
            BlendTreeType.SimpleDirectional2D => K.BlendType.SimpleDirectional2D,
            BlendTreeType.FreeformDirectional2D => K.BlendType.FreeformDirectional2D,
            BlendTreeType.FreeformCartesian2D => K.BlendType.FreeformCartesian2D,
            BlendTreeType.Direct => K.BlendType.Direct,
            _ => null,
        };

        /// <summary>motion の中のアニメーションの番号（ブレンドツリーは子へたどる）</summary>
        private static IEnumerable<K.ClipMotion> Clips(K.Motion? m)
        {
            switch (m)
            {
                case K.ClipMotion c:
                    yield return c;
                    break;
                case K.BlendTreeMotion b:
                    foreach (var child in b.Children)
                        foreach (var c in Clips(child.Motion))
                            yield return c;
                    break;
            }
        }

        /// <summary>motion の中のブレンドツリー（入れ子も）</summary>
        private static IEnumerable<K.BlendTreeMotion> Trees(K.Motion? m)
        {
            if (!(m is K.BlendTreeMotion b)) yield break;
            yield return b;
            foreach (var child in b.Children)
                foreach (var t in Trees(child.Motion))
                    yield return t;
        }

        // ------------------------------------------------------------ アニメーション

        private int ClipIndex(AnimationClip source)
        {
            if (clipIndex.TryGetValue(source, out var i)) return i;
            var clip = fx.Clip(source);
            var k = new K.AnimClip(Truncate(clip.name), Mathf.Clamp(clip.length, 0f, 3600f)) { Loop = clip.isLooping };
            if (!MotionSlots.IsSdk(clip))
            {
                foreach (var b in AnimationUtility.GetCurveBindings(clip)) Curve(k, clip, b, AnimationUtility.GetEditorCurve(clip, b));
                foreach (var b in AnimationUtility.GetObjectReferenceCurveBindings(clip)) Swap(k, b, AnimationUtility.GetObjectReferenceCurve(clip, b));
            }
            i = g.Clips.Count;
            clipIndex[source] = i;
            g.Clips.Add(k);
            // 加算の基準（加算のレイヤーでだけ使う）。番号を決めてからたどるので、基準どうしが指し合っても止まる
            var settings = AnimationUtility.GetAnimationClipSettings(clip);
            if (settings.hasAdditiveReferencePose && settings.additiveReferencePoseClip != null)
                k.AdditiveReference = new K.AdditiveReference(ClipIndex(settings.additiveReferencePoseClip), Mathf.Clamp(settings.additiveReferencePoseTime, 0f, 3600f));
            return i;
        }

        /// <summary>写さない曲線の種類の名前（型と性質の頭）</summary>
        private static string Kind(Type type, string prop)
        {
            var head = prop.StartsWith("blendShape.", StringComparison.Ordinal) ? "blendShape"
                : prop.StartsWith("material.", StringComparison.Ordinal) ? "material"
                : prop.StartsWith("m_Materials", StringComparison.Ordinal) ? "m_Materials"
                : prop.Split('.')[0];
            return $"{type.Name}.{head}";
        }

        private void DropCurve(EditorCurveBinding b) => DropCurve(b.type, b.propertyName);

        private void DropCurve(Type type, string prop) => DropKind(Kind(type, prop));

        private void DropKind(string kind)
        {
            droppedCurves.TryGetValue(kind, out var v);
            droppedCurves[kind] = v + 1;
        }

        /// <summary>道筋の物体のノードの番号。根・見つからないもの・入れなかったものは -1</summary>
        private int Node(EditorCurveBinding b, out Transform? t)
        {
            t = fx.Resolve(b.path);
            if (t == null)
            {
                if (b.path.Length > 0) missingPaths++;
                return -1;
            }
            return reader.NodeOf.TryGetValue(t, out var node) ? node : -1;
        }

        /// <summary><paramref name="source"/> は曲線を持つ Unity のクリップ（差し替えた後のもの）</summary>
        private void Curve(K.AnimClip clip, AnimationClip source, EditorCurveBinding b, AnimationCurve? curve)
        {
            if (curve == null || curve.length == 0) return;
            var prop = b.propertyName;
            if (b.type == typeof(Animator))
            {
                DropCurve(b);
                return;
            }
            var node = Node(b, out var t);
            if (t != null && (b.type == typeof(ParticleSystem) || b.type == typeof(ParticleSystemRenderer)) && ParticleCurve(clip, t, b.type, prop, curve)) return;
            // 部品（描画以外）の曲線は、指す部品と、名前が戻っていなければ戻した欄の名前で見る
            Behaviour? target = null;
            if (t != null && b.type != typeof(GameObject) && b.type != typeof(Transform) && !typeof(Renderer).IsAssignableFrom(b.type))
            {
                target = fx.ComponentTarget(source, b);
                prop = PropertyName(target, prop);
            }
            if (target != null && (ConstraintCurve(clip, target, prop, curve) || SpringCurve(clip, target, prop, curve) || SoundCurve(clip, target, prop, curve))) return;
            if (node < 0)
            {
                if (t != null) DropCurve(target != null ? target.GetType() : b.type, prop);
                return;
            }
            if (b.type == typeof(GameObject) && prop == "m_IsActive")
            {
                Add(clip, new K.Track(K.TrackKind.Active, node, Steps(curve)));
                return;
            }
            if (b.type == typeof(Transform))
            {
                var dot = prop.LastIndexOf('.');
                var c = dot >= 0 && prop.Length == dot + 2 ? "xyzw".IndexOf(prop[dot + 1]) : -1;
                var head = dot >= 0 ? prop.Substring(0, dot) : prop;
                (K.TrackKind Kind, bool Flip)? map = head switch
                {
                    "m_LocalPosition" when c is >= 0 and <= 2 => (K.TrackKind.Position, c == 0),
                    "m_LocalRotation" when c >= 0 => (K.TrackKind.Rotation, c == 1 || c == 2),
                    "localEulerAnglesRaw" or "localEulerAngles" or "localEulerAnglesBaked" when c is >= 0 and <= 2 => (K.TrackKind.Euler, c == 1 || c == 2),
                    "m_LocalScale" when c is >= 0 and <= 2 => (K.TrackKind.Scale, false),
                    _ => null,
                };
                if (map == null)
                {
                    DropCurve(b);
                    return;
                }
                Add(clip, new K.Track(map.Value.Kind, node, Keys(curve, map.Value.Flip ? -1f : 1f)) { Component = c });
                return;
            }
            if (prop == "m_Enabled" && !typeof(Renderer).IsAssignableFrom(b.type))
            {
                // 部品の有効。入れた PhysBone・コライダー・コンストレイントは上で写したので、ここに来るのはほかの部品。種類ごとに数えて捨てる
                var kind = target != null ? $"{target.GetType().Name}.m_Enabled" : $"{b.type.Name}.m_Enabled（部品が決まらない）";
                DropKind(kind);
                return;
            }
            var renderer = typeof(Renderer).IsAssignableFrom(b.type) ? t!.GetComponent(b.type) as Renderer : null;
            if (renderer == null || !reader.PrimitiveOfSubmesh.ContainsKey(renderer))
            {
                DropCurve(target != null ? target.GetType() : b.type, prop);
                return;
            }
            if (prop == "m_Enabled")
            {
                Add(clip, new K.Track(K.TrackKind.RendererEnabled, node, Steps(curve)));
                return;
            }
            if (prop.StartsWith("blendShape.", StringComparison.Ordinal))
            {
                var morph = Morph(reader.Avatar.Nodes[node].Mesh, prop.Substring("blendShape.".Length));
                if (morph < 0)
                {
                    Drop("無いシェイプキーの曲線");
                    return;
                }
                var weight = reader.MorphFrameWeights[renderer][morph];
                var track = new K.Track(K.TrackKind.Morph, node, Keys(curve, 1f / (weight > 0f ? weight : 100f))) { Morph = morph };
                for (var i = 1; i < track.Keys.Length; i += 4) track.Keys[i] = Mathf.Clamp01(track.Keys[i]);
                Add(clip, track);
                return;
            }
            DropCurve(b);
        }

        /// <summary>
        /// トラックを入れる。キーの時刻が増えていく順でなければ入れずに偽を返す（取り出したアバターのクリップには、同じ時刻にキーが 2〜3 個並ぶ曲線がある。
        /// gimmick.json は同じ時刻のキーを書けず、そのとき Unity がどの値を使うかも確かめていないので、そういう曲線は捨てる）
        /// </summary>
        private bool Add(K.AnimClip clip, K.Track track)
        {
            var keys = track.Keys;
            for (var i = 4; i < keys.Length; i += 4)
            {
                if (keys[i] > keys[i - 4]) continue;
                overlappingCurves++;
                return false;
            }
            clip.Tracks.Add(track);
            return true;
        }

        /// <summary>
        /// コンストレイントの部品の曲線なら、コンストレイントの有効・重み・source の重みのトラックにして（写せないものは種類ごとに数えて捨てて）真を返す。
        /// トラックのノードは部品を持つノード（<see cref="K.Constraint.Owner"/>）
        /// <list type="bullet">
        /// <item>Unity のコンストレイント: <c>m_Enabled</c>・<c>m_Weight</c>・<c>m_Sources.Array.data[N].weight</c></item>
        /// <item>VRChat Constraints: <c>m_Enabled</c>・<c>GlobalWeight</c>・<c>Sources.sourceN.Weight</c>（N は 0〜15）・<c>Sources.overflowList.Array.data[K].Weight</c>（16 + K 番目の source）</item>
        /// <item>重みはキーの値を 0〜1 に収める（VRChat も Unity も 0〜1 の範囲で使う）。source の重みはそのまま</item>
        /// <item>入れなかったコンストレイントと外した source の曲線は捨てる。Is Active（<c>m_Active</c>・<c>IsActive</c>）などほかの欄も捨てる</item>
        /// </list>
        /// </summary>
        private bool ConstraintCurve(K.AnimClip clip, Behaviour target, string prop, AnimationCurve curve)
        {
            if (!constraintOf.TryGetValue(target, out var placed)) return false;
            var unity = target is UnityEngine.Animations.IConstraint;
            var sourceIndex = -1;
            K.TrackKind kind;
            if (prop == "m_Enabled") kind = K.TrackKind.ConstraintEnabled;
            else if (prop == (unity ? "m_Weight" : "GlobalWeight")) kind = K.TrackKind.ConstraintWeight;
            else if ((sourceIndex = SourceIndex(prop, unity)) >= 0) kind = K.TrackKind.ConstraintSourceWeight;
            else
            {
                DropConstraintCurve(target, prop.Split('.')[0]);
                return true;
            }
            if (placed.Constraint < 0)
            {
                DropConstraintCurve(target, "（入れなかったコンストレイント）");
                return true;
            }
            var component = -1;
            if (kind == K.TrackKind.ConstraintSourceWeight)
            {
                component = sourceIndex < placed.Sources.Length ? placed.Sources[sourceIndex] : -1;
                if (component < 0)
                {
                    DropConstraintCurve(target, "（外した source の重み）");
                    return true;
                }
            }
            var c = reader.Avatar.Constraints.Constraints[placed.Constraint];
            float[] keys;
            if (kind == K.TrackKind.ConstraintEnabled) keys = Steps(curve);
            else
            {
                keys = Keys(curve, 1f);
                if (kind == K.TrackKind.ConstraintWeight) for (var i = 1; i < keys.Length; i += 4) keys[i] = Mathf.Clamp01(keys[i]);
            }
            if (Add(clip, new K.Track(kind, c.Owner >= 0 ? c.Owner : c.Node, keys) { Constraint = placed.Constraint, Component = component })) constraintTracks++;
            return true;
        }

        /// <summary>
        /// 入れた PhysBone の有効（<c>m_Enabled</c>）と allowCollision、入れたコライダーの有効（<c>m_Enabled</c>）の曲線なら、トラックにして（写せないものは種類ごとに数えて捨てて）真を返す。
        /// 揺れもののトラックのノードは部品を持つノード（<see cref="K.Spring.Owner"/>、無ければ根元）、コライダーのトラックのノードはコライダーを付けるノード（<see cref="K.SpringCollider.Node"/>）
        /// <list type="bullet">
        /// <item>有効は、キーの値が 0.5 以上なら有効の段差にする（PhysBone の有効と同じ）</item>
        /// <item>allowCollision は、どのキーの値も 0（False）・1（True）・2（Other）のどれかで、値の違うキーの間が段差（出の傾きが無限大）のときだけ写す。
        /// Other は PhysBone の collisionFilter で、自分とほかの人のどちらに当たるかを決める（springs.json と同じ）。
        /// 途中の値を通る曲線や、ほかの値は、Unity がその値をどう使うか確かめていないので捨てる</item>
        /// </list>
        /// </summary>
        private bool SpringCurve(K.AnimClip clip, Behaviour target, string prop, AnimationCurve curve)
        {
            if (springOf.TryGetValue(target, out var spring))
            {
                var s = reader.Avatar.Springs.Springs[spring];
                var owner = s.Owner >= 0 ? s.Owner : s.Root;
                if (prop == "m_Enabled")
                {
                    if (Add(clip, new K.Track(K.TrackKind.SpringEnabled, owner, Steps(curve)) { Spring = spring })) springTracks++;
                    return true;
                }
                if (prop != "allowCollision") return false;
                var keys = CollisionKeys(target, curve);
                if (keys == null)
                {
                    DropKind($"{target.GetType().Name}.allowCollision（0・1・2 の段差でない曲線）");
                    return true;
                }
                if (Add(clip, new K.Track(K.TrackKind.SpringCollision, owner, keys) { Spring = spring })) collisionTracks++;
                return true;
            }
            if (prop == "m_Enabled" && colliderOf.TryGetValue(target, out var collider))
            {
                var c = reader.Avatar.Springs.Colliders[collider];
                if (Add(clip, new K.Track(K.TrackKind.ColliderEnabled, c.Node, Steps(curve)) { Collider = collider })) colliderTracks++;
                return true;
            }
            return false;
        }

        /// <summary>
        /// 入れた AudioSource（<see cref="UnitySounds"/>）の曲線なら、有効（<c>m_Enabled</c>）は音の有効・無効のトラックにし、
        /// ほかの欄（音の大きさ・ピッチなど）は種類ごとに数えて捨てて、真を返す。入れなかった AudioSource の曲線は偽を返す（ほかの部品と同じく捨てる）。
        /// トラックのノードは AudioSource を持つノード（<see cref="K.SoundSource.Node"/>）。有効は、キーの値が 0.5 以上なら有効の段差にする（PhysBone の有効と同じ）
        /// </summary>
        /// <summary>
        /// 入れた ParticleSystem（<see cref="UnityParticles"/>）の曲線なら、Emission の有効（<c>EmissionModule.enabled</c>）はパーティクルが粒を出すかのトラックに、
        /// ParticleSystemRenderer の有効（<c>m_Enabled</c>）は粒を描くかのトラックにし、ほかの欄は種類ごとに数えて捨てて、真を返す。入れなかったものの曲線は偽を返す。
        /// トラックのノードは ParticleSystem を持つノード。有効は、キーの値が 0.5 以上なら有効の段差にする
        /// </summary>
        private bool ParticleCurve(K.AnimClip clip, Transform t, Type type, string prop, AnimationCurve curve)
        {
            var ps = t.GetComponent<ParticleSystem>();
            if (ps == null || !particleOf.TryGetValue(ps, out var particle)) return false;
            var emission = type == typeof(ParticleSystem);
            if (emission ? prop != "EmissionModule.enabled" : prop != "m_Enabled")
            {
                DropKind($"{type.Name}.{prop}");
                return true;
            }
            var kind = emission ? K.TrackKind.ParticleEmission : K.TrackKind.ParticleRenderer;
            if (Add(clip, new K.Track(kind, reader.Avatar.Particles.Systems[particle].Node, Steps(curve)) { Particle = particle })) particleTracks++;
            return true;
        }

        private bool SoundCurve(K.AnimClip clip, Behaviour target, string prop, AnimationCurve curve)
        {
            if (!soundOf.TryGetValue(target, out var sound)) return false;
            if (prop != "m_Enabled")
            {
                DropKind($"AudioSource.{prop}");
                return true;
            }
            if (Add(clip, new K.Track(K.TrackKind.SoundEnabled, reader.Avatar.Sounds.Sources[sound].Node, Steps(curve)) { Sound = sound })) soundTracks++;
            return true;
        }

        /// <summary>
        /// allowCollision の曲線を、gimmick.json の値（0 が none、1 が all、2 が self、3 が others）の段差のキーにする。
        /// 0・1・2 でない値のキーがあるか、値の違うキーの間が段差でなければ null
        /// </summary>
        private static float[]? CollisionKeys(Behaviour physBone, AnimationCurve curve)
        {
            var filter = new SerializedObject(physBone).FindProperty("collisionFilter");
            var self = filter?.FindPropertyRelative("allowSelf")?.boolValue ?? true;
            var others = filter?.FindPropertyRelative("allowOthers")?.boolValue ?? true;
            var other = self && others ? 1f : self ? 2f : others ? 3f : 0f;
            var keys = curve.keys;
            var out_ = new float[keys.Length * 4];
            for (var i = 0; i < keys.Length; i++)
            {
                var v = keys[i].value;
                if (v != 0f && v != 1f && v != 2f) return null;
                if (i + 1 < keys.Length && keys[i + 1].value != v && !float.IsPositiveInfinity(keys[i].outTangent)) return null;
                out_[i * 4] = keys[i].time;
                out_[i * 4 + 1] = v == 0f ? 0f : v == 1f ? 1f : other;
                out_[i * 4 + 2] = Inf;
                out_[i * 4 + 3] = Inf;
            }
            return out_;
        }

        /// <summary>
        /// 部品の欄の名前。取り出したクリップで名前が戻っていない <c>script_0x&lt;16 進 1～8 桁&gt;_&lt;文字&gt;</c> の形なら、部品のシリアライズされた欄の道筋のうち
        /// CRC32 が 16 進の値と同じものが 1 つだけあればその道筋にする。部品が決まらないか、合うものが無いか 2 つ以上あればそのまま
        /// </summary>
        private string PropertyName(Behaviour? target, string prop)
        {
            if (target == null || !TryScriptHash(prop, out var crc)) return prop;
            if (!propertyByCrc.TryGetValue(target, out var names))
            {
                names = new Dictionary<uint, string?>();
                var it = new SerializedObject(target).GetIterator();
                while (it.Next(true))
                {
                    var c = FxScan.Crc32(it.propertyPath);
                    names[c] = names.ContainsKey(c) ? null : it.propertyPath;
                }
                propertyByCrc[target] = names;
            }
            if (!names.TryGetValue(crc, out var name) || name == null) return prop;
            propertiesByCrc++;
            return name;
        }

        /// <summary><c>script_0x&lt;16 進 1～8 桁&gt;_&lt;文字&gt;</c> の 16 進の値</summary>
        internal static bool TryScriptHash(string prop, out uint crc)
        {
            const string head = "script_0x";
            crc = 0;
            if (!prop.StartsWith(head, StringComparison.Ordinal)) return false;
            var end = prop.IndexOf('_', head.Length);
            if (end <= head.Length || end > head.Length + 8) return false;
            return uint.TryParse(prop.Substring(head.Length, end - head.Length), NumberStyles.HexNumber, CultureInfo.InvariantCulture, out crc);
        }

        /// <summary>source の重みの欄の名前なら、その source の番号。違えば -1</summary>
        private static int SourceIndex(string prop, bool unity)
        {
            if (unity) return Index(prop, "m_Sources.Array.data[", "].weight");
            var flat = Index(prop, "Sources.source", ".Weight");
            if (flat >= 0) return flat < 16 ? flat : -1;
            var overflow = Index(prop, "Sources.overflowList.Array.data[", "].Weight");
            return overflow >= 0 ? 16 + overflow : -1;
        }

        /// <summary><paramref name="head"/> と <paramref name="tail"/> に挟まれた 0 以上の整数。形が違えば -1</summary>
        private static int Index(string prop, string head, string tail)
        {
            if (!prop.StartsWith(head, StringComparison.Ordinal) || !prop.EndsWith(tail, StringComparison.Ordinal) || prop.Length <= head.Length + tail.Length) return -1;
            return int.TryParse(prop.Substring(head.Length, prop.Length - head.Length - tail.Length), NumberStyles.None, CultureInfo.InvariantCulture, out var n) ? n : -1;
        }

        private void DropConstraintCurve(Behaviour target, string what)
        {
            var kind = $"{target.GetType().Name}.{what}";
            droppedCurves.TryGetValue(kind, out var n);
            droppedCurves[kind] = n + 1;
        }

        /// <summary>メッシュのシェイプキーの番号。名前で無ければ <c>path_0x&lt;名前の CRC32&gt;_…</c> として 1 つだけ合うものを探す。無ければ -1</summary>
        private int Morph(int mesh, string name)
        {
            var names = reader.Avatar.Meshes[mesh].MorphNames;
            var i = names.IndexOf(name);
            if (i >= 0 || !FxScan.TryHash(name, out var crc)) return i;
            if (!morphByCrc.TryGetValue(mesh, out var map))
            {
                map = new Dictionary<uint, int>();
                for (var m = 0; m < names.Count; m++)
                {
                    var c = FxScan.Crc32(names[m]);
                    map[c] = map.ContainsKey(c) ? -1 : m;
                }
                morphByCrc[mesh] = map;
            }
            if (!map.TryGetValue(crc, out i) || i < 0) return -1;
            morphsByCrc++;
            return i;
        }

        /// <summary>マテリアルの差し替え（m_Materials.Array.data[サブメッシュ]）</summary>
        private void Swap(K.AnimClip clip, EditorCurveBinding b, ObjectReferenceKeyframe[]? keys)
        {
            if (keys == null || keys.Length == 0) return;
            var node = Node(b, out var t);
            if (node < 0)
            {
                if (t != null) DropCurve(b);
                return;
            }
            var renderer = typeof(Renderer).IsAssignableFrom(b.type) ? t!.GetComponent(b.type) as Renderer : null;
            const string head = "m_Materials.Array.data[";
            var prop = b.propertyName;
            if (renderer == null || !reader.PrimitiveOfSubmesh.TryGetValue(renderer, out var primitives) || !prop.StartsWith(head, StringComparison.Ordinal) || !prop.EndsWith("]", StringComparison.Ordinal)
                || !int.TryParse(prop.Substring(head.Length, prop.Length - head.Length - 1), NumberStyles.None, CultureInfo.InvariantCulture, out var sub) || sub >= primitives.Length || primitives[sub] < 0)
            {
                DropCurve(b);
                return;
            }
            var track = new K.Track(K.TrackKind.Material, node, new float[keys.Length * 4]) { Slot = primitives[sub] };
            for (var i = 0; i < keys.Length; i++)
            {
                if (!(keys[i].value is Material m))
                {
                    Drop("マテリアルでない（空の）差し替え");
                    return;
                }
                var index = reader.MaterialIndex(m);
                var pos = track.Materials.IndexOf(index);
                if (pos < 0)
                {
                    pos = track.Materials.Count;
                    track.Materials.Add(index);
                }
                track.Keys[i * 4] = keys[i].time;
                track.Keys[i * 4 + 1] = pos;
                track.Keys[i * 4 + 2] = Inf;
                track.Keys[i * 4 + 3] = Inf;
            }
            clip.Tracks.Add(track);
        }

        /// <summary>曲線のキー。値と傾きに <paramref name="scale"/> を掛ける（左手系から右手系へ直すときは -1）</summary>
        private static float[] Keys(AnimationCurve curve, float scale)
        {
            var keys = curve.keys;
            var out_ = new float[keys.Length * 4];
            for (var i = 0; i < keys.Length; i++)
            {
                out_[i * 4] = keys[i].time;
                out_[i * 4 + 1] = keys[i].value * scale;
                out_[i * 4 + 2] = keys[i].inTangent * scale;
                out_[i * 4 + 3] = keys[i].outTangent * scale;
            }
            return out_;
        }

        /// <summary>表示・有効の曲線。値は 0 か 1 にして、キーの間は段差にする</summary>
        private static float[] Steps(AnimationCurve curve)
        {
            var keys = curve.keys;
            var out_ = new float[keys.Length * 4];
            for (var i = 0; i < keys.Length; i++)
            {
                out_[i * 4] = keys[i].time;
                out_[i * 4 + 1] = keys[i].value >= 0.5f ? 1f : 0f;
                out_[i * 4 + 2] = Inf;
                out_[i * 4 + 3] = Inf;
            }
            return out_;
        }

        private static string Truncate(string s)
        {
            if (System.Text.Encoding.UTF8.GetByteCount(s) <= KeshinLimits.Default.MaxStringBytes) return s;
            while (System.Text.Encoding.UTF8.GetByteCount(s) > KeshinLimits.Default.MaxStringBytes) s = s.Substring(0, s.Length - 1);
            return s;
        }

        // ------------------------------------------------------------ メニュー

        private int MenuIndex(Object menu)
        {
            if (menuIndex.TryGetValue(menu, out var i)) return i;
            i = g.Menus.Count;
            menuIndex[menu] = i;
            var k = new K.ExpressionMenu(Truncate(menu.name));
            g.Menus.Add(k);
            var controls = new SerializedObject(menu).FindProperty("controls");
            for (var c = 0; controls != null && c < controls.arraySize; c++)
            {
                if (k.Controls.Count >= KeshinLimits.Default.MaxMenuControls)
                {
                    Drop("多すぎるメニュー項目");
                    break;
                }
                var p = controls.GetArrayElementAtIndex(c);
                var type = (p.FindPropertyRelative("type")?.intValue ?? 0) switch
                {
                    101 => K.ControlType.Button,
                    102 => K.ControlType.Toggle,
                    103 => K.ControlType.SubMenu,
                    201 => K.ControlType.TwoAxis,
                    202 => K.ControlType.FourAxis,
                    203 => K.ControlType.Radial,
                    _ => (K.ControlType?)null,
                };
                if (type == null)
                {
                    Drop("知らない種類のメニュー項目");
                    continue;
                }
                var control = new K.MenuControl(Truncate(p.FindPropertyRelative("name")?.stringValue ?? ""), type.Value)
                {
                    Parameter = Param(p.FindPropertyRelative("parameter")?.FindPropertyRelative("name")?.stringValue ?? ""),
                    Value = p.FindPropertyRelative("value")?.floatValue ?? 1f,
                };
                if (p.FindPropertyRelative("icon")?.objectReferenceValue is Texture2D icon)
                {
                    control.Icon = iconTextures.IndexOf(icon);
                    if (control.Icon < 0)
                    {
                        control.Icon = iconTextures.Count;
                        iconTextures.Add(icon);
                    }
                }
                var subs = p.FindPropertyRelative("subParameters");
                for (var s = 0; subs != null && s < subs.arraySize && control.SubParameters.Count < KeshinLimits.Default.MaxSubParameters; s++)
                {
                    var name = subs.GetArrayElementAtIndex(s).FindPropertyRelative("name")?.stringValue ?? "";
                    var index = Param(name);
                    if (index >= 0) control.SubParameters.Add(index);
                }
                if (type == K.ControlType.SubMenu && p.FindPropertyRelative("subMenu")?.objectReferenceValue is Object sub) control.SubMenu = MenuIndex(sub);
                k.Controls.Add(control);
            }
            return i;
        }

        // ------------------------------------------------------------ 使わないものを消す

        private void Prune()
        {
            // 1. 何も動かさないレイヤー
            bool Moves(K.Motion? m) => m switch
            {
                K.ClipMotion c => g.Clips[c.Clip].Tracks.Count > 0,
                K.BlendTreeMotion b => Clips(b).Any(c => g.Clips[c.Clip].Tracks.Count > 0),
                _ => false,
            };
            g.Layers.RemoveAll(l => !l.States.Any(s => Moves(s.Motion)));

            // 2. レイヤーと寝姿勢が使うパラメーター
            var used = new HashSet<int>();
            if (g.Poses != null)
            {
                used.Add(g.Poses.Parameter);
                foreach (var item in g.Poses.Items) if (item.TimeParameter >= 0) used.Add(item.TimeParameter);
            }
            foreach (var l in g.Layers)
            {
                MapParameters(l, p =>
                {
                    if (p >= 0) used.Add(p);
                    return p;
                });
            }

            // 3. メニュー: 使われないパラメーターだけを動かす項目と、空になったサブメニューを消す
            var keep = new bool[g.Menus.Count];
            var visiting = new HashSet<int>();
            bool PruneMenu(int m)
            {
                if (!visiting.Add(m)) return keep[m];
                g.Menus[m].Controls.RemoveAll(c => c.Type switch
                {
                    K.ControlType.Button or K.ControlType.Toggle => c.Parameter < 0 || !used.Contains(c.Parameter),
                    K.ControlType.SubMenu => c.SubMenu < 0 || !PruneMenu(c.SubMenu),
                    _ => !(c.Parameter >= 0 && used.Contains(c.Parameter)) && !c.SubParameters.Any(used.Contains),
                });
                keep[m] = g.Menus[m].Controls.Count > 0;
                return keep[m];
            }
            if (g.Menus.Count > 0) PruneMenu(0);
            var menuMap = Compact(g.Menus, i => keep[i]);
            foreach (var m in g.Menus) foreach (var c in m.Controls) if (c.SubMenu >= 0) c.SubMenu = menuMap[c.SubMenu];

            // 4. パラメーター: レイヤーとメニューが使うものだけ
            foreach (var m in g.Menus)
            {
                foreach (var c in m.Controls)
                {
                    if (c.Parameter >= 0) used.Add(c.Parameter);
                    foreach (var s in c.SubParameters) used.Add(s);
                }
            }
            var paramMap = Compact(g.Parameters, used.Contains);
            int P(int i) => i < 0 ? -1 : paramMap[i];
            foreach (var l in g.Layers) MapParameters(l, P);
            foreach (var m in g.Menus)
            {
                foreach (var c in m.Controls)
                {
                    c.Parameter = P(c.Parameter);
                    for (var s = 0; s < c.SubParameters.Count; s++) c.SubParameters[s] = P(c.SubParameters[s]);
                }
            }
            if (g.Poses != null)
            {
                g.Poses.Parameter = P(g.Poses.Parameter);
                foreach (var item in g.Poses.Items) item.TimeParameter = P(item.TimeParameter);
            }

            // 5. アニメーション: 残ったレイヤーが使うものだけ
            var clips = new HashSet<int>();
            foreach (var l in g.Layers)
            {
                foreach (var s in l.States)
                {
                    foreach (var c in Clips(s.Motion)) clips.Add(c.Clip);
                }
            }
            // 加算の基準にするアニメーションも残す
            var pending = new Stack<int>(clips);
            while (pending.Count > 0)
            {
                var r = g.Clips[pending.Pop()].AdditiveReference;
                if (r != null && clips.Add(r.Clip)) pending.Push(r.Clip);
            }
            var clipMap = Compact(g.Clips, clips.Contains);
            foreach (var c in g.Clips) if (c.AdditiveReference != null) c.AdditiveReference.Clip = clipMap[c.AdditiveReference.Clip];
            foreach (var l in g.Layers)
            {
                foreach (var s in l.States)
                {
                    foreach (var c in Clips(s.Motion)) c.Clip = clipMap[c.Clip];
                }
            }
        }

        /// <summary>レイヤーの中でパラメーターを指すところ（条件・再生位置・速さ・ブレンドツリー）を、map の番号に付け替える。-1 はそのまま渡す</summary>
        private static void MapParameters(K.AnimLayer l, Func<int, int> map)
        {
            void Conditions(List<K.Condition> list)
            {
                foreach (var c in list) c.Parameter = map(c.Parameter);
            }
            void Transition(K.Transition t)
            {
                Conditions(t.Conditions);
                foreach (var b in t.Branches) Conditions(b.Conditions);
            }
            foreach (var e in l.Entry) Conditions(e.Conditions);
            foreach (var t in l.AnyState) Transition(t);
            foreach (var s in l.States)
            {
                s.TimeParameter = map(s.TimeParameter);
                s.SpeedParameter = map(s.SpeedParameter);
                foreach (var b in Trees(s.Motion))
                {
                    b.Parameter = map(b.Parameter);
                    b.ParameterY = map(b.ParameterY);
                    foreach (var child in b.Children) child.Parameter = map(child.Parameter);
                }
                foreach (var t in s.Transitions) Transition(t);
            }
        }

        /// <summary>残すものだけを前へ詰め、元の番号から新しい番号（消したものは -1）を返す</summary>
        private static int[] Compact<T>(List<T> list, Func<int, bool> keep)
        {
            var map = new int[list.Count];
            var kept = new List<T>();
            for (var i = 0; i < list.Count; i++)
            {
                map[i] = keep(i) ? kept.Count : -1;
                if (map[i] >= 0) kept.Add(list[i]);
            }
            list.Clear();
            list.AddRange(kept);
            return map;
        }

        /// <summary>残ったメニュー項目のアイコンだけを、1 辺 256 px までの PNG にして入れる</summary>
        private void Icons()
        {
            var codec = new UnityImageCodec();
            var max = KeshinLimits.Default.MaxIconSize;
            var map = new Dictionary<int, int>();
            foreach (var m in g.Menus)
            {
                foreach (var c in m.Controls)
                {
                    if (c.Icon < 0) continue;
                    if (!map.TryGetValue(c.Icon, out var index))
                    {
                        if (reader.Avatar.Icons.Count >= KeshinLimits.Default.MaxIcons)
                        {
                            Drop("多すぎるアイコン");
                            c.Icon = -1;
                            continue;
                        }
                        var image = UnityImages.Read(iconTextures[c.Icon]);
                        var scale = Mathf.Min(1f, (float)max / Mathf.Max(image.Width, image.Height));
                        if (scale < 1f) image = ImageResize.Downscale(image, Mathf.Max(1, Mathf.RoundToInt(image.Width * scale)), Mathf.Max(1, Mathf.RoundToInt(image.Height * scale)));
                        index = reader.Avatar.Icons.Count;
                        reader.Avatar.Icons.Add(ImageEncoder.Encode(codec, image, K.ImageFormat.Png));
                        map[c.Icon] = index;
                    }
                    c.Icon = index;
                }
            }
        }

        // ------------------------------------------------------------ 注意

        private void Report(int removedLayers, int removedControls)
        {
            warnings.Add($"ギミック: パラメーター {g.Parameters.Count} 個・アニメーション {g.Clips.Count} 個・レイヤー {g.Layers.Count} 個・メニュー {g.Menus.Count} 枚・アイコン {reader.Avatar.Icons.Count} 枚、FX で出すメッシュ {reader.GimmickRenderers.Count} 個");
            if (fx.ResolvedByCrc > 0) warnings.Add($"名前が戻っていない道筋（path_0x…）{fx.ResolvedByCrc} 個を、階層の道筋の CRC32 で戻しました");
            if (morphsByCrc > 0) warnings.Add($"名前が戻っていないシェイプキー（blendShape.path_0x…）の曲線 {morphsByCrc} 本を、シェイプキーの名前の CRC32 で戻しました");
            if (springTracks > 0) warnings.Add($"PhysBone の有効・無効の曲線 {springTracks} 本を、揺れものの有効・無効にしました");
            if (propertiesByCrc > 0) warnings.Add($"名前が戻っていない部品の欄（script_0x…）の曲線 {propertiesByCrc} 本を、部品の欄の道筋の CRC32 で戻しました");
            if (collisionTracks > 0) warnings.Add($"PhysBone の allowCollision の曲線 {collisionTracks} 本を写しました");
            if (colliderTracks > 0) warnings.Add($"PhysBone のコライダーの有効・無効の曲線 {colliderTracks} 本を写しました");
            if (constraintTracks > 0) warnings.Add($"コンストレイントの有効・重み・source の重みの曲線 {constraintTracks} 本を写しました");
            if (soundTracks > 0) warnings.Add($"AudioSource の有効・無効の曲線 {soundTracks} 本を、音の有効・無効にしました");
            if (particleTracks > 0) warnings.Add($"ParticleSystem の Emission と描画の有効・無効の曲線 {particleTracks} 本を、パーティクルの曲線にしました");
            if (overlappingCurves > 0) warnings.Add($"同じ時刻にキーが並ぶ曲線 {overlappingCurves} 本は捨てました（そのときに Unity が使う値を確かめていないため）");
            if (missingPaths > 0) warnings.Add($"FX のクリップの曲線 {missingPaths} 本は、指す物体がアバターに無いので捨てました（VRChat でも何も起きません）");
            if (droppedCurves.Count > 0)
            {
                var top = droppedCurves.OrderByDescending(kv => kv.Value).Select(kv => $"{kv.Key} {kv.Value}");
                warnings.Add($"FX のクリップで写せない種類の曲線 {droppedCurves.Values.Sum()} 本を捨てました（{string.Join("、", top.Take(6))}{(droppedCurves.Count > 6 ? " など" : "")}）");
            }
            if (removedLayers > 0 || removedControls > 0) warnings.Add($"何も動かさないレイヤー {removedLayers} 個と、それで何も起きなくなったメニュー項目 {removedControls} 個を消しました");
            foreach (var kv in dropped) warnings.Add($"ギミックで写さないもの: {kv.Key} {kv.Value} 個");
        }
    }
}
