using System;
using System.Collections.Generic;
using System.Numerics;
using Keshin.Format.Model;

namespace Keshin.Format.Writing
{
    /// <summary>
    /// particles.json を書く（設計書「particles.json」）。キーは仕様の表の順。既定値と同じ値は書かない（読む側は無いキーを既定値として読む）
    /// </summary>
    public static class ParticlesWriter
    {
        public const string FileName = "particles.json";

        public static byte[] Write(Avatar a)
        {
            var list = new List<object?>();
            foreach (var s in a.Particles.Systems) list.Add(SystemObject(a, s));
            return JsonWriter.WriteUtf8(new JsonObject { { "systems", list } });
        }

        private static JsonObject SystemObject(Avatar a, ParticleSystemDef s)
        {
            var o = new JsonObject { { "name", s.Name }, { "node", Refs.Node(a, s.Node) } };
            if (s.Duration != 5f) o.Add("duration", s.Duration);
            if (!s.Loop) o.Add("loop", false);
            if (s.StartDelay != 0f) o.Add("startDelay", s.StartDelay);
            Range(o, "lifetime", s.Lifetime, 5f);
            Range(o, "speed", s.Speed, 5f);
            Range(o, "size", s.Size, 1f);
            if (s.ColorMin != Vector4.One || s.ColorMax != Vector4.One) o.Add("color", new List<object?> { Color(s.ColorMin), Color(s.ColorMax) });
            if (s.Gravity != 0f) o.Add("gravity", s.Gravity);
            if (s.Space != ParticleSpace.Local) o.Add("simulationSpace", SpaceName(s.Space));
            if (s.SimulationSpeed != 1f) o.Add("simulationSpeed", s.SimulationSpeed);
            if (s.Scaling != ParticleScaling.Local) o.Add("scalingMode", ScalingName(s.Scaling));
            if (s.MaxParticles != 1000) o.Add("maxParticles", s.MaxParticles);
            if (s.Rate != 10f) o.Add("rate", s.Rate);
            if (s.Bursts.Count > 0)
            {
                var bursts = new List<object?>();
                foreach (var b in s.Bursts) bursts.Add(Burst(b));
                o.Add("bursts", bursts);
            }
            if (s.Shape != null) o.Add("shape", Shape(s.Shape));
            if (s.ColorOverLifetime != null) o.Add("colorOverLifetime", Gradient(s.ColorOverLifetime));
            if (s.SizeOverLifetime != null) o.Add("sizeOverLifetime", Refs.Keys(s.SizeOverLifetime));
            if (s.Image >= 0) o.Add("image", s.Image);
            if (s.Wrap != ParticleWrap.Repeat) o.Add("wrap", WrapName(s.Wrap));
            if (s.Blend != ParticleBlend.Alpha) o.Add("blend", BlendName(s.Blend));
            if (s.Tint != Vector4.One) o.Add("tint", Color(s.Tint));
            return o;
        }

        private static void Range(JsonObject o, string key, FloatRange r, float defaultValue)
        {
            if (!r.Is(defaultValue)) o.Add(key, new List<object?> { r.Min, r.Max });
        }

        private static List<object?> Color(Vector4 c) => new List<object?> { c.X, c.Y, c.Z, c.W };

        private static JsonObject Burst(ParticleBurst b)
        {
            var o = new JsonObject { { "time", b.Time }, { "count", new List<object?> { b.MinCount, b.MaxCount } } };
            if (b.Cycles != 1) o.Add("cycles", b.Cycles);
            if (b.Interval != 0.01f) o.Add("interval", b.Interval);
            if (b.Probability != 1f) o.Add("probability", b.Probability);
            return o;
        }

        private static JsonObject Shape(ParticleShape s)
        {
            var o = new JsonObject { { "type", ShapeName(s.Type) } };
            if (UsesRadius(s.Type))
            {
                if (s.Radius != 1f) o.Add("radius", s.Radius);
                if (s.RadiusThickness != 1f) o.Add("radiusThickness", s.RadiusThickness);
            }
            if (s.Type == ParticleShapeType.Cone || s.Type == ParticleShapeType.ConeVolume)
            {
                if (s.Angle != 25f) o.Add("angle", s.Angle);
            }
            if (s.Type == ParticleShapeType.ConeVolume && s.Length != 5f) o.Add("length", s.Length);
            if (s.Position != Vector3.Zero) o.Add("position", new List<object?> { s.Position.X, s.Position.Y, s.Position.Z });
            if (s.Rotation != Quaternion.Identity) o.Add("rotation", new List<object?> { s.Rotation.X, s.Rotation.Y, s.Rotation.Z, s.Rotation.W });
            if (s.Scale != Vector3.One) o.Add("scale", new List<object?> { s.Scale.X, s.Scale.Y, s.Scale.Z });
            return o;
        }

        /// <summary>半径と厚みを使う形か（箱は使わない）</summary>
        public static bool UsesRadius(ParticleShapeType t) => t != ParticleShapeType.Box && t != ParticleShapeType.BoxShell;

        private static JsonObject Gradient(ParticleGradient g)
        {
            var o = new JsonObject();
            if (g.Mode != ParticleGradientMode.Blend) o.Add("mode", "fixed");
            var colors = new List<object?>();
            foreach (var (t, c) in g.Colors) colors.Add(new List<object?> { t, c.X, c.Y, c.Z });
            o.Add("colors", colors);
            var alphas = new List<object?>();
            foreach (var (t, alpha) in g.Alphas) alphas.Add(new List<object?> { t, alpha });
            o.Add("alphas", alphas);
            return o;
        }

        public static string SpaceName(ParticleSpace s) => s == ParticleSpace.World ? "world" : "local";

        public static string ScalingName(ParticleScaling s) => s switch
        {
            ParticleScaling.Hierarchy => "hierarchy",
            ParticleScaling.Local => "local",
            ParticleScaling.Shape => "shape",
            _ => throw new ArgumentOutOfRangeException(nameof(s)),
        };

        public static string ShapeName(ParticleShapeType t) => t switch
        {
            ParticleShapeType.Cone => "cone",
            ParticleShapeType.ConeVolume => "coneVolume",
            ParticleShapeType.Sphere => "sphere",
            ParticleShapeType.Hemisphere => "hemisphere",
            ParticleShapeType.Box => "box",
            ParticleShapeType.BoxShell => "boxShell",
            ParticleShapeType.Circle => "circle",
            _ => throw new ArgumentOutOfRangeException(nameof(t)),
        };

        public static string BlendName(ParticleBlend b) => b == ParticleBlend.Additive ? "additive" : "alpha";

        public static string WrapName(ParticleWrap w) => w == ParticleWrap.Clamp ? "clamp" : "repeat";
    }
}
