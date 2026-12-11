using System;
using Keshin.Format.Model;

namespace Keshin.Format.Writing
{
    /// <summary>
    /// manifest.json を書く（設計書「manifest.json」）。キーは仕様の表の順で、どのキーも書く。
    /// Humanoid の骨は VRM 1.0 の並び（<see cref="HumanBone"/> の順）で、対応のある骨だけを書く。
    /// </summary>
    public static class ManifestWriter
    {
        public const string FileName = "manifest.json";

        public static byte[] Write(Avatar a)
        {
            var humanoid = new JsonObject();
            foreach (HumanBone bone in Enum.GetValues(typeof(HumanBone)))
            {
                if (a.Humanoid.TryGetValue(bone, out var node)) humanoid.Add(bone.JsonName(), Refs.Node(a, node));
            }
            var o = new JsonObject
            {
                { "format", KeshinFormat.Name },
                { "version", KeshinFormat.Version },
                { "name", a.Meta.Name },
                { "author", a.Meta.Author },
                { "source", a.Meta.Source },
                { "licenseConfirmed", a.Meta.LicenseConfirmed },
                { "baseHeight", a.Meta.BaseHeight },
                { "humanoid", humanoid },
            };
            return JsonWriter.WriteUtf8(o);
        }
    }
}
