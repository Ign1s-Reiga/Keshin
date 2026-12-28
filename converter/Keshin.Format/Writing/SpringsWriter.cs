using System;
using System.Collections.Generic;
using Keshin.Format.Model;

namespace Keshin.Format.Writing
{
    /// <summary>
    /// springs.json を書く（設計書「springs.json」）。キーは仕様の表の順。
    /// 仕様の「変換ツールは PhysBone の値をすべて書く」に合わせ、数値・真偽・種類の欄は既定値でも書く。
    /// 「なし」を表す欄（ignore・endpoint・limit・colliders・parameter と曲線）だけ、無ければ書かない。
    /// VRM のスプリングボーンの関節は、回る関節の値をすべて書き、先としてだけ使う最後の関節はノードだけを書く
    /// </summary>
    public static class SpringsWriter
    {
        public const string FileName = "springs.json";

        public static byte[] Write(Avatar a)
        {
            var set = a.Springs;
            var o = new JsonObject();
            if (set.Springs.Count > 0)
            {
                var list = new List<object?>();
                foreach (var s in set.Springs) list.Add(Spring(a, s));
                o.Add("springs", list);
            }
            if (set.Colliders.Count > 0)
            {
                var list = new List<object?>();
                foreach (var c in set.Colliders) list.Add(Collider(a, c));
                o.Add("colliders", list);
            }
            if (set.HandColliders.Count > 0)
            {
                var list = new List<object?>();
                foreach (var c in set.HandColliders) list.Add(Hand(a, c));
                o.Add("handColliders", list);
            }
            if (set.VrmSprings.Count > 0)
            {
                var list = new List<object?>();
                foreach (var s in set.VrmSprings) list.Add(VrmSpring(a, s));
                o.Add("vrmSprings", list);
            }
            if (set.VrmColliders.Count > 0)
            {
                var list = new List<object?>();
                foreach (var c in set.VrmColliders) list.Add(VrmCollider(a, c));
                o.Add("vrmColliders", list);
            }
            return JsonWriter.WriteUtf8(o);
        }

        private static JsonObject Spring(Avatar a, Spring s)
        {
            var o = new JsonObject
            {
                { "name", s.Name },
                { "version", s.Version == PhysBoneVersion.V1_0 ? "1.0" : "1.1" },
                { "root", Refs.Node(a, s.Root) },
            };
            if (s.Owner >= 0 && s.Owner != s.Root) o.Add("owner", Refs.Node(a, s.Owner));
            if (s.Ignore.Count > 0)
            {
                var ignore = new List<object?>();
                foreach (var node in s.Ignore) ignore.Add(Refs.Node(a, node));
                o.Add("ignore", ignore);
            }
            if (s.Endpoint is { } endpoint) o.Add("endpoint", Refs.Vec(endpoint));
            o.Add("multiChild", MultiChildName(s.MultiChild));
            o.Add("integration", s.Integration == Integration.Simplified ? "simplified" : "advanced");
            Value(o, "pull", s.Pull);
            Value(o, "spring", s.SpringForce);
            Value(o, "momentum", s.Momentum);
            Value(o, "stiffness", s.Stiffness);
            Value(o, "gravity", s.Gravity);
            Value(o, "gravityFalloff", s.GravityFalloff);
            Value(o, "immobile", s.Immobile);
            o.Add("immobileType", s.ImmobileType == ImmobileType.AllMotion ? "allMotion" : "world");
            if (s.Limit != null) o.Add("limit", Limit(s.Limit));
            Value(o, "radius", s.Radius);
            o.Add("allowCollision", PermissionName(s.AllowCollision));
            if (s.Colliders.Count > 0) o.Add("colliders", Refs.Ints(s.Colliders));
            Value(o, "stretchMotion", s.StretchMotion);
            Value(o, "maxStretch", s.MaxStretch);
            Value(o, "maxSquish", s.MaxSquish);
            o.Add("allowGrabbing", PermissionName(s.AllowGrabbing));
            o.Add("allowPosing", PermissionName(s.AllowPosing));
            Value(o, "grabMovement", s.GrabMovement);
            o.Add("snapToHand", s.SnapToHand);
            if (s.Parameter != null) o.Add("parameter", s.Parameter);
            o.Add("isAnimated", s.IsAnimated);
            o.Add("resetWhenDisabled", s.ResetWhenDisabled);
            return o;
        }

        private static JsonObject Limit(SpringLimit l)
        {
            var o = new JsonObject { { "type", LimitName(l.Type) } };
            Value(o, "maxAngle", l.MaxAngle);
            Value(o, "maxPitch", l.MaxPitch);
            Value(o, "maxYaw", l.MaxYaw);
            o.Add("rotation", Refs.Vec(l.Rotation));
            return o;
        }

        private static JsonObject Collider(Avatar a, SpringCollider c) => new JsonObject
        {
            { "name", c.Name },
            { "node", Refs.Node(a, c.Node) },
            { "shape", ShapeName(c.Shape) },
            { "radius", c.Radius },
            { "height", c.Height },
            { "position", Refs.Vec(c.Position) },
            { "rotation", Refs.Quat(c.Rotation) },
            { "insideBounds", c.InsideBounds },
            { "bonesAsSphere", c.BonesAsSphere },
            { "global", c.Global },
        };

        /// <summary>指は位置と回転を使わないので書かない</summary>
        private static JsonObject Hand(Avatar a, HandCollider c)
        {
            var o = new JsonObject
            {
                { "name", c.Name },
                { "node", Refs.Node(a, c.Node) },
                { "radius", c.Radius },
                { "height", c.Height },
            };
            if (c.IsFinger) return o;
            o.Add("position", Refs.Vec(c.Position));
            o.Add("rotation", Refs.Quat(c.Rotation));
            return o;
        }

        private static JsonObject VrmSpring(Avatar a, VrmSpring s)
        {
            var o = new JsonObject { { "name", s.Name } };
            if (s.Center >= 0) o.Add("center", Refs.Node(a, s.Center));
            var joints = new List<object?>();
            for (var i = 0; i < s.Joints.Count; i++)
            {
                var j = s.Joints[i];
                var jo = new JsonObject { { "node", Refs.Node(a, j.Node) } };
                // 最後の関節は、仮の先が無ければ先としてだけ使うので値を書かない
                if (i < s.Joints.Count - 1 || j.Tail != null)
                {
                    jo.Add("hitRadius", j.HitRadius);
                    jo.Add("stiffness", j.Stiffness);
                    jo.Add("gravityPower", j.GravityPower);
                    jo.Add("gravityDir", Refs.Vec(j.GravityDir));
                    jo.Add("dragForce", j.DragForce);
                }
                if (j.Tail is { } tail) jo.Add("tail", Refs.Vec(tail));
                joints.Add(jo);
            }
            o.Add("joints", joints);
            if (s.Colliders.Count > 0) o.Add("colliders", Refs.Ints(s.Colliders));
            return o;
        }

        private static JsonObject VrmCollider(Avatar a, VrmCollider c)
        {
            var o = new JsonObject
            {
                { "node", Refs.Node(a, c.Node) },
                { "shape", c.Shape == VrmColliderShape.Sphere ? "sphere" : "capsule" },
                { "offset", Refs.Vec(c.Offset) },
            };
            if (c.Shape == VrmColliderShape.Capsule) o.Add("tail", Refs.Vec(c.Tail));
            o.Add("radius", c.Radius);
            return o;
        }

        /// <summary>数値の欄と、あれば鎖の位置ごとの倍率（`&lt;名前&gt;Curve`）</summary>
        private static void Value(JsonObject o, string key, SpringValue v)
        {
            o.Add(key, v.Value);
            if (v.Curve != null) o.Add(key + "Curve", Refs.Keys(v.Curve));
        }

        public static string MultiChildName(MultiChild m) => m switch
        {
            MultiChild.Ignore => "ignore",
            MultiChild.First => "first",
            MultiChild.Average => "average",
            _ => throw new ArgumentOutOfRangeException(nameof(m)),
        };

        public static string PermissionName(Permission p) => p switch
        {
            Permission.All => "all",
            Permission.Self => "self",
            Permission.Others => "others",
            Permission.None => "none",
            _ => throw new ArgumentOutOfRangeException(nameof(p)),
        };

        public static string LimitName(LimitType t) => t switch
        {
            LimitType.None => "none",
            LimitType.Angle => "angle",
            LimitType.Hinge => "hinge",
            LimitType.Polar => "polar",
            _ => throw new ArgumentOutOfRangeException(nameof(t)),
        };

        public static string ShapeName(ColliderShape s) => s switch
        {
            ColliderShape.Sphere => "sphere",
            ColliderShape.Capsule => "capsule",
            ColliderShape.Plane => "plane",
            _ => throw new ArgumentOutOfRangeException(nameof(s)),
        };
    }
}
