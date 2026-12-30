using System;
using System.Collections.Generic;
using Keshin.Format.Model;

namespace Keshin.Format.Writing
{
    /// <summary>
    /// gimmick.json を書く（設計書「gimmick.json」）。キーは仕様の表の順。
    /// 既定値と同じ値・空の配列・「なし」のキーは書かない（読む側は無いキーを既定値として読む）。
    /// </summary>
    public static class GimmickWriter
    {
        public const string FileName = "gimmick.json";

        public static byte[] Write(Avatar a) => JsonWriter.WriteUtf8(new Builder(a).Root());

        private sealed class Builder
        {
            private readonly Avatar a;
            private readonly Gimmick g;

            public Builder(Avatar avatar)
            {
                a = avatar;
                g = avatar.Gimmick;
            }

            public JsonObject Root()
            {
                var o = new JsonObject();
                AddNodes(o, "hidden", g.Hidden);
                AddNodes(o, "disabled", g.Disabled);
                if (g.DisabledSprings.Count > 0) o.Add("disabledSprings", Refs.Ints(g.DisabledSprings));
                if (g.DisabledConstraints.Count > 0) o.Add("disabledConstraints", Refs.Ints(g.DisabledConstraints));
                if (g.DisabledColliders.Count > 0) o.Add("disabledColliders", Refs.Ints(g.DisabledColliders));
                if (g.DisabledSounds.Count > 0) o.Add("disabledSounds", Refs.Ints(g.DisabledSounds));
                if (g.DisabledParticleEmissions.Count > 0) o.Add("disabledParticleEmissions", Refs.Ints(g.DisabledParticleEmissions));
                if (g.DisabledParticleRenderers.Count > 0) o.Add("disabledParticleRenderers", Refs.Ints(g.DisabledParticleRenderers));
                AddList(o, "parameters", g.Parameters, Parameter);
                AddList(o, "clips", g.Clips, Clip);
                AddList(o, "layers", g.Layers, Layer);
                AddList(o, "menus", g.Menus, Menu);
                AddList(o, "expressions", g.Expressions, Expression);
                if (g.Poses != null) o.Add("poses", PoseList(g.Poses));
                return o;
            }

            private void AddNodes(JsonObject o, string key, List<int> nodes)
            {
                if (nodes.Count == 0) return;
                var list = new List<object?>(nodes.Count);
                foreach (var node in nodes) list.Add(Refs.Node(a, node));
                o.Add(key, list);
            }

            private static void AddList<T>(JsonObject o, string key, List<T> items, Func<T, JsonObject> write)
            {
                if (items.Count == 0) return;
                var list = new List<object?>(items.Count);
                foreach (var item in items) list.Add(write(item));
                o.Add(key, list);
            }

            private JsonObject Parameter(AvatarParameter p)
            {
                var o = new JsonObject { { "name", p.Name }, { "type", TypeName(p.Type) } };
                if (p.Default != 0f) o.Add("default", p.Default);
                if (p.Saved) o.Add("saved", true);
                if (p.Synced) o.Add("synced", true);
                if (p.AnimatorType is ParamType animator) o.Add("animatorType", TypeName(animator));
                return o;
            }

            // ------------------------------------------------------------ アニメーション

            private JsonObject Clip(AnimClip c)
            {
                var o = new JsonObject { { "name", c.Name }, { "length", c.Length } };
                if (c.Loop) o.Add("loop", true);
                AddList(o, "tracks", c.Tracks, Track);
                if (c.AdditiveReference != null) o.Add("additiveReference", new JsonObject { { "clip", c.AdditiveReference.Clip }, { "time", c.AdditiveReference.Time } });
                return o;
            }

            private JsonObject Track(Track t)
            {
                var o = new JsonObject { { "kind", KindName(t.Kind) }, { "node", Refs.Node(a, t.Node) } };
                switch (t.Kind)
                {
                    case TrackKind.Morph:
                        o.Add("morph", Refs.Morph(a, t.Node, t.Morph));
                        break;
                    case TrackKind.Material:
                        o.Add("slot", t.Slot);
                        var materials = new List<object?>();
                        foreach (var m in t.Materials) materials.Add(Refs.Material(a, m));
                        o.Add("materials", materials);
                        break;
                    case TrackKind.Position:
                    case TrackKind.Rotation:
                    case TrackKind.Euler:
                    case TrackKind.Scale:
                        o.Add("component", t.Component);
                        break;
                    case TrackKind.SpringEnabled:
                    case TrackKind.SpringCollision:
                        o.Add("spring", t.Spring);
                        break;
                    case TrackKind.ColliderEnabled:
                        o.Add("collider", t.Collider);
                        break;
                    case TrackKind.SoundEnabled:
                        o.Add("sound", t.Sound);
                        break;
                    case TrackKind.ParticleEmission:
                    case TrackKind.ParticleRenderer:
                        o.Add("particle", t.Particle);
                        break;
                    case TrackKind.ConstraintEnabled:
                    case TrackKind.ConstraintWeight:
                        o.Add("constraint", t.Constraint);
                        break;
                    case TrackKind.ConstraintSourceWeight:
                        o.Add("constraint", t.Constraint);
                        o.Add("component", t.Component);
                        break;
                }
                o.Add("keys", Refs.Keys(t.Keys));
                return o;
            }

            // ------------------------------------------------------------ レイヤー

            private JsonObject Layer(AnimLayer l)
            {
                var o = new JsonObject { { "name", l.Name } };
                if (l.Weight != 1f) o.Add("weight", l.Weight);
                if (l.Blending == LayerBlending.Additive) o.Add("blending", "additive");
                if (l.Mask != null)
                {
                    var mask = new List<object?>(l.Mask.Count);
                    foreach (var node in l.Mask) mask.Add(Refs.Node(a, node));
                    o.Add("mask", mask);
                }
                // 状態のないレイヤーには書かない
                if (l.States.Count > 0 && l.DefaultState != 0) o.Add("defaultState", l.DefaultState);
                AddList(o, "entry", l.Entry, Branch);
                AddList(o, "states", l.States, State);
                AddList(o, "anyState", l.AnyState, t => Transition(t, true));
                return o;
            }

            private JsonObject State(AnimState s)
            {
                var o = new JsonObject { { "name", s.Name } };
                if (s.Speed != 1f) o.Add("speed", s.Speed);
                if (!s.WriteDefaults) o.Add("writeDefaults", false);
                if (s.TimeParameter >= 0) o.Add("timeParameter", s.TimeParameter);
                if (s.SpeedParameter >= 0) o.Add("speedParameter", s.SpeedParameter);
                if (s.Motion != null) o.Add("motion", Motion(s.Motion));
                AddList(o, "transitions", s.Transitions, t => Transition(t, false));
                return o;
            }

            private static JsonObject Motion(Motion m)
            {
                switch (m)
                {
                    case ClipMotion c:
                        return new JsonObject { { "type", "clip" }, { "clip", c.Clip } };
                    case BlendTreeMotion b:
                        var o = new JsonObject { { "type", BlendTypeName(b.Type) } };
                        var plane = BlendName(b.Type);
                        if (plane != null) o.Add("blend", plane);
                        if (b.Type != BlendType.Direct) o.Add("parameter", b.Parameter);
                        if (plane != null) o.Add("parameterY", b.ParameterY);
                        if (b.Type == BlendType.Direct && b.Normalized) o.Add("normalized", true);
                        var children = new List<object?>();
                        foreach (var child in b.Children) children.Add(Child(b.Type, child));
                        o.Add("children", children);
                        return o;
                    default:
                        throw new KeshinWriteException($"書けない種類の motion です: {m.GetType().Name}");
                }
            }

            /// <summary>子。アニメーション 1 本なら clip、ブレンドツリーなら motion に書く</summary>
            private static JsonObject Child(BlendType type, BlendChild child)
            {
                var o = new JsonObject();
                switch (type)
                {
                    case BlendType.Simple1D:
                        o.Add("threshold", child.Threshold);
                        break;
                    case BlendType.Direct:
                        o.Add("parameter", child.Parameter);
                        break;
                    default:
                        o.Add("position", new List<object?> { child.X, child.Y });
                        break;
                }
                if (child.Motion is ClipMotion c) o.Add("clip", c.Clip);
                else o.Add("motion", Motion(child.Motion));
                if (child.TimeScale != 1f) o.Add("timeScale", child.TimeScale);
                if (child.CycleOffset != 0f) o.Add("cycleOffset", child.CycleOffset);
                return o;
            }

            private static JsonObject Transition(Transition t, bool anyState)
            {
                var o = new JsonObject();
                if (t.Destination >= 0) o.Add("destination", t.Destination);
                if (t.HasExitTime) o.Add("hasExitTime", true);
                if (t.ExitTime != 1f) o.Add("exitTime", t.ExitTime);
                if (t.Duration != 0f) o.Add("duration", t.Duration);
                if (t.DurationRelative) o.Add("durationRelative", true);
                if (t.Offset != 0f) o.Add("offset", t.Offset);
                if (t.Interruption != InterruptionSource.None) o.Add("interruption", InterruptionName(t.Interruption));
                if (t.OrderedInterruption) o.Add("orderedInterruption", true);
                if (anyState && t.CanTransitionToSelf) o.Add("canTransitionToSelf", true);
                AddList(o, "conditions", t.Conditions, Condition);
                AddList(o, "branches", t.Branches, Branch);
                return o;
            }

            private static JsonObject Branch(TransitionBranch b)
            {
                var o = new JsonObject();
                if (b.Destination >= 0) o.Add("destination", b.Destination);
                AddList(o, "conditions", b.Conditions, Condition);
                return o;
            }

            private static JsonObject Condition(Condition c)
            {
                var o = new JsonObject { { "parameter", c.Parameter }, { "mode", ModeName(c.Mode) } };
                if (c.Threshold != 0f) o.Add("threshold", c.Threshold);
                return o;
            }

            // ------------------------------------------------------------ メニューと表情

            private JsonObject Menu(ExpressionMenu m)
            {
                var o = new JsonObject { { "name", m.Name } };
                AddList(o, "controls", m.Controls, Control);
                return o;
            }

            private static JsonObject Control(MenuControl c)
            {
                var o = new JsonObject { { "name", c.Name }, { "type", ControlName(c.Type) } };
                if (c.Parameter >= 0) o.Add("parameter", c.Parameter);
                if (c.Value != 1f) o.Add("value", c.Value);
                if (c.Icon >= 0) o.Add("icon", c.Icon);
                if (c.SubParameters.Count > 0) o.Add("subParameters", Refs.Ints(c.SubParameters));
                if (c.SubMenu >= 0) o.Add("subMenu", c.SubMenu);
                return o;
            }

            private static JsonObject Expression(Expression e)
            {
                var o = new JsonObject { { "name", e.Name } };
                if (e.Gesture != 0) o.Add("gesture", e.Gesture);
                if (e.Clip >= 0) o.Add("clip", e.Clip);
                return o;
            }

            private static JsonObject PoseList(Poses p)
            {
                var items = new List<object?>(p.Items.Count);
                foreach (var item in p.Items)
                {
                    var o = new JsonObject { { "value", item.Value }, { "motion", item.Motion } };
                    if (item.TimeParameter >= 0) o.Add("timeParameter", item.TimeParameter);
                    items.Add(o);
                }
                return new JsonObject { { "parameter", p.Parameter }, { "items", items } };
            }
        }

        // ------------------------------------------------------------ 種類の名前

        public static string TypeName(ParamType t) => t switch
        {
            ParamType.Bool => "bool",
            ParamType.Int => "int",
            ParamType.Float => "float",
            ParamType.Trigger => "trigger",
            _ => throw new ArgumentOutOfRangeException(nameof(t)),
        };

        /// <summary>motion の type。2 次元はどれも blend2d で、混ぜ方は <see cref="BlendName"/></summary>
        public static string BlendTypeName(BlendType t) => t switch
        {
            BlendType.Simple1D => "blend1d",
            BlendType.Direct => "direct",
            _ => "blend2d",
        };

        /// <summary>2 次元の混ぜ方（blend）。2 次元でなければ null</summary>
        public static string? BlendName(BlendType t) => t switch
        {
            BlendType.SimpleDirectional2D => "simpleDirectional",
            BlendType.FreeformDirectional2D => "freeformDirectional",
            BlendType.FreeformCartesian2D => "freeformCartesian",
            _ => null,
        };

        public static string InterruptionName(InterruptionSource s) => s switch
        {
            InterruptionSource.None => "none",
            InterruptionSource.Source => "source",
            InterruptionSource.Destination => "destination",
            InterruptionSource.SourceThenDestination => "sourceThenDestination",
            InterruptionSource.DestinationThenSource => "destinationThenSource",
            _ => throw new ArgumentOutOfRangeException(nameof(s)),
        };

        public static string KindName(TrackKind k) => k switch
        {
            TrackKind.Active => "active",
            TrackKind.RendererEnabled => "rendererEnabled",
            TrackKind.Morph => "morph",
            TrackKind.Material => "material",
            TrackKind.Position => "position",
            TrackKind.Rotation => "rotation",
            TrackKind.Euler => "euler",
            TrackKind.Scale => "scale",
            TrackKind.SpringEnabled => "springEnabled",
            TrackKind.ConstraintEnabled => "constraintEnabled",
            TrackKind.ConstraintWeight => "constraintWeight",
            TrackKind.ConstraintSourceWeight => "constraintSourceWeight",
            TrackKind.ColliderEnabled => "colliderEnabled",
            TrackKind.SoundEnabled => "soundEnabled",
            TrackKind.ParticleEmission => "particleEmission",
            TrackKind.ParticleRenderer => "particleRenderer",
            TrackKind.SpringCollision => "springCollision",
            _ => throw new ArgumentOutOfRangeException(nameof(k)),
        };

        public static string ModeName(ConditionMode m) => m switch
        {
            ConditionMode.If => "if",
            ConditionMode.IfNot => "ifNot",
            ConditionMode.Greater => "greater",
            ConditionMode.Less => "less",
            ConditionMode.Equal => "equals",
            ConditionMode.NotEqual => "notEqual",
            _ => throw new ArgumentOutOfRangeException(nameof(m)),
        };

        public static string ControlName(ControlType t) => t switch
        {
            ControlType.Button => "button",
            ControlType.Toggle => "toggle",
            ControlType.SubMenu => "subMenu",
            ControlType.TwoAxis => "twoAxis",
            ControlType.FourAxis => "fourAxis",
            ControlType.Radial => "radial",
            _ => throw new ArgumentOutOfRangeException(nameof(t)),
        };
    }
}
