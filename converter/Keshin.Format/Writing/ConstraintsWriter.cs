using System;
using System.Collections.Generic;
using Keshin.Format.Model;

namespace Keshin.Format.Writing
{
    /// <summary>
    /// constraints.json を書く（設計書「constraints.json」）。キーは仕様の表の順。
    /// その種類で使う欄は既定値でもすべて書き、使わない欄は書かない。VRChat Constraints だけの欄（localSpace など）は既定値なら書かない。
    /// </summary>
    public static class ConstraintsWriter
    {
        public const string FileName = "constraints.json";

        public static byte[] Write(Avatar a)
        {
            var list = new List<object?>();
            foreach (var c in a.Constraints.Constraints) list.Add(Constraint(a, c));
            var o = new JsonObject();
            if (list.Count > 0) o.Add("constraints", list);
            return JsonWriter.WriteUtf8(o);
        }

        private static JsonObject Constraint(Avatar a, Constraint c)
        {
            var parent = c.Type == ConstraintType.Parent;
            var sources = new List<object?>();
            foreach (var s in c.Sources)
            {
                var so = new JsonObject { { "node", Refs.Node(a, s.Node) }, { "weight", s.Weight } };
                if (parent)
                {
                    so.Add("position", Refs.Vec(s.Position));
                    so.Add("rotation", Refs.Quat(s.Rotation));
                }
                sources.Add(so);
            }
            var o = new JsonObject
            {
                { "name", c.Name },
                { "type", TypeName(c.Type) },
                { "node", Refs.Node(a, c.Node) },
            };
            if (c.Owner >= 0 && c.Owner != c.Node) o.Add("owner", Refs.Node(a, c.Owner));
            o.Add("weight", c.Weight);
            o.Add("sources", sources);
            if (c.LocalSpace) o.Add("localSpace", true);
            if (c.FreezeToWorld) o.Add("freezeToWorld", true);
            if (c.Smoothing != 0f) o.Add("smoothing", c.Smoothing);
            switch (c.Type)
            {
                case ConstraintType.Position:
                    o.Add("axes", Axes(c.PositionAxes));
                    o.Add("rest", Refs.Vec(c.RestPosition));
                    o.Add("offset", Refs.Vec(c.PositionOffset));
                    break;
                case ConstraintType.Rotation:
                    o.Add("axes", Axes(c.RotationAxes));
                    o.Add("rest", Refs.Quat(c.RestRotation));
                    o.Add("offset", Refs.Quat(c.RotationOffset));
                    break;
                case ConstraintType.Scale:
                    o.Add("axes", Axes(c.ScaleAxes));
                    o.Add("rest", Refs.Vec(c.RestScale));
                    o.Add("offset", Refs.Vec(c.ScaleOffset));
                    break;
                case ConstraintType.Parent:
                    o.Add("positionAxes", Axes(c.PositionAxes));
                    o.Add("rotationAxes", Axes(c.RotationAxes));
                    o.Add("restPosition", Refs.Vec(c.RestPosition));
                    o.Add("restRotation", Refs.Quat(c.RestRotation));
                    break;
                case ConstraintType.Aim:
                    o.Add("axes", Axes(c.RotationAxes));
                    o.Add("rest", Refs.Quat(c.RestRotation));
                    o.Add("offset", Refs.Quat(c.RotationOffset));
                    o.Add("aim", Refs.Vec(c.AimAxis));
                    o.Add("up", Refs.Vec(c.UpAxis));
                    o.Add("worldUp", WorldUpName(c.WorldUp));
                    if (UsesVector(c.WorldUp)) o.Add("worldUpVector", Refs.Vec(c.WorldUpVector));
                    if (UsesNode(c.WorldUp)) o.Add("upNode", Refs.Node(a, c.UpNode));
                    break;
                case ConstraintType.LookAt:
                    o.Add("rest", Refs.Quat(c.RestRotation));
                    o.Add("offset", Refs.Quat(c.RotationOffset));
                    o.Add("roll", c.Roll);
                    if (c.UpNode >= 0) o.Add("upNode", Refs.Node(a, c.UpNode));
                    break;
                case ConstraintType.VrmRoll:
                case ConstraintType.VrmAim:
                    o.Add("axis", AxisName(c.VrmAxis) ?? throw new ArgumentOutOfRangeException(nameof(c), "VrmAxis"));
                    break;
                case ConstraintType.VrmRotation:
                    break;
                default:
                    throw new ArgumentOutOfRangeException(nameof(c));
            }
            return o;
        }

        private static List<object?> Axes(bool[] axes) => new List<object?> { axes[0], axes[1], axes[2] };

        /// <summary>VRM のコンストレイントの軸の名前（+x・-x・+y・-y・+z・-z）。軸でなければ null</summary>
        public static string? AxisName(System.Numerics.Vector3 v)
        {
            if (v == System.Numerics.Vector3.UnitX) return "+x";
            if (v == -System.Numerics.Vector3.UnitX) return "-x";
            if (v == System.Numerics.Vector3.UnitY) return "+y";
            if (v == -System.Numerics.Vector3.UnitY) return "-y";
            if (v == System.Numerics.Vector3.UnitZ) return "+z";
            if (v == -System.Numerics.Vector3.UnitZ) return "-z";
            return null;
        }

        /// <summary>aim で worldUpVector を使う決め方</summary>
        public static bool UsesVector(WorldUp w) => w == WorldUp.Vector || w == WorldUp.NodeRotation;

        /// <summary>aim で upNode が要る決め方</summary>
        public static bool UsesNode(WorldUp w) => w == WorldUp.Node || w == WorldUp.NodeRotation;

        public static string TypeName(ConstraintType t) => t switch
        {
            ConstraintType.Position => "position",
            ConstraintType.Rotation => "rotation",
            ConstraintType.Scale => "scale",
            ConstraintType.Parent => "parent",
            ConstraintType.Aim => "aim",
            ConstraintType.LookAt => "lookAt",
            ConstraintType.VrmRoll => "vrmRoll",
            ConstraintType.VrmAim => "vrmAim",
            ConstraintType.VrmRotation => "vrmRotation",
            _ => throw new ArgumentOutOfRangeException(nameof(t)),
        };

        public static string WorldUpName(WorldUp w) => w switch
        {
            WorldUp.Scene => "scene",
            WorldUp.Vector => "vector",
            WorldUp.Node => "node",
            WorldUp.NodeRotation => "nodeRotation",
            WorldUp.None => "none",
            _ => throw new ArgumentOutOfRangeException(nameof(w)),
        };
    }
}
