using System;
using System.Collections.Generic;
using System.Numerics;
using Keshin.Format.Model;

namespace Keshin.Format.Writing
{
    /// <summary>
    /// motions.json を書く（設計書「motions.json」）。モーションは並べたとおり、骨は <see cref="HumanBone"/> の順に書く。
    /// 実数は小数 <see cref="Decimals"/> 桁に丸める（G9 ではファイルが大きくなるため）。回転は長さを 1 に直してから丸める。
    /// </summary>
    public static class MotionsWriter
    {
        public const string FileName = "motions.json";
        public const int Decimals = 5;

        public static byte[] Write(Avatar a)
        {
            var list = new List<object?>();
            foreach (var m in a.Motions.Motions)
            {
                var o = new JsonObject { { "name", m.Name }, { "frames", m.Frames } };
                if (m.Loop && !MotionSet.IsCycle(m.Name)) o.Add("loop", true);
                var bones = new JsonObject();
                foreach (HumanBone bone in Enum.GetValues(typeof(HumanBone)))
                {
                    if (!m.Rotations.TryGetValue(bone, out var rotations)) continue;
                    var keys = new List<object?>(rotations.Length);
                    foreach (var q in rotations) keys.Add(Quat(q));
                    bones.Add(bone.JsonName(), keys);
                }
                o.Add("bones", bones);
                if (m.Hips != null)
                {
                    var hips = new List<object?>(m.Hips.Length);
                    foreach (var v in m.Hips) hips.Add(new List<object?> { Fixed(v.X), Fixed(v.Y), Fixed(v.Z) });
                    o.Add("hips", hips);
                }
                list.Add(o);
            }
            return JsonWriter.WriteUtf8(new JsonObject { { "fps", a.Motions.Fps }, { "motions", list } });
        }

        private static JsonFixed Fixed(float v) => new JsonFixed(v, Decimals);

        private static List<object?> Quat(Quaternion q)
        {
            var n = Quaternion.Normalize(q);
            return new List<object?> { Fixed(n.X), Fixed(n.Y), Fixed(n.Z), Fixed(n.W) };
        }
    }
}
