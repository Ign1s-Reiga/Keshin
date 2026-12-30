using System.Collections.Generic;
using Keshin.Format.Model;

namespace Keshin.Format.Writing
{
    /// <summary>
    /// sounds.json を書く（設計書「sounds.json」）。キーは仕様の表の順。既定値と同じ値は書かない（読む側は無いキーを既定値として読む）。
    /// 音のファイルは <see cref="ClipName"/> の名前で別に入れる
    /// </summary>
    public static class SoundsWriter
    {
        public const string FileName = "sounds.json";

        /// <summary>番号 i の音のファイルの名前</summary>
        public static string ClipName(int i) => $"sounds/{i}.wav";

        public static byte[] Write(Avatar a)
        {
            var set = a.Sounds;
            var o = new JsonObject();
            if (set.Sources.Count > 0)
            {
                var list = new List<object?>();
                foreach (var s in set.Sources) list.Add(Source(a, s));
                o.Add("sources", list);
            }
            if (set.Clips.Count > 0)
            {
                var list = new List<object?>();
                foreach (var c in set.Clips) list.Add(new JsonObject { { "name", c.Name } });
                o.Add("clips", list);
            }
            return JsonWriter.WriteUtf8(o);
        }

        private static JsonObject Source(Avatar a, SoundSource s)
        {
            var o = new JsonObject { { "name", s.Name }, { "node", Refs.Node(a, s.Node) }, { "clip", s.Clip } };
            if (s.Volume != 1f) o.Add("volume", s.Volume);
            if (s.Pitch != 1f) o.Add("pitch", s.Pitch);
            if (s.Loop) o.Add("loop", true);
            if (!s.PlayOnAwake) o.Add("playOnAwake", false);
            if (s.SpatialBlend != 0f) o.Add("spatialBlend", s.SpatialBlend);
            if (s.Rolloff != SoundRolloff.Logarithmic) o.Add("rolloff", RolloffName(s.Rolloff));
            if (s.MinDistance != 1f) o.Add("minDistance", s.MinDistance);
            if (s.MaxDistance != 500f) o.Add("maxDistance", s.MaxDistance);
            return o;
        }

        public static string RolloffName(SoundRolloff r) => r == SoundRolloff.Linear ? "linear" : "logarithmic";
    }
}
