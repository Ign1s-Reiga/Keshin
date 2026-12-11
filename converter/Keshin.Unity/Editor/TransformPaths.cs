using System.Collections.Generic;
using UnityEngine;

namespace Keshin.Unity
{
    /// <summary>
    /// 骨の道筋。アバターの根からの名前を「/」でつなぐ（根そのものは空文字）。
    /// 同じ名前の兄弟がいるときだけ、名前のあとに同じ名前の兄弟の中での順番（0 から）を「[番号]」で付ける
    /// （tools/unity-export の KeshinPaths・CLI の GltfImporter と同じ決まり）
    /// </summary>
    internal static class TransformPaths
    {
        /// <summary>アバターの外にあれば null</summary>
        public static string? Of(Transform t, Transform avatar)
        {
            var parts = new List<string>();
            for (var p = t; p != avatar; p = p.parent)
            {
                if (p == null) return null;
                parts.Add(Segment(p));
            }
            parts.Reverse();
            return string.Join("/", parts);
        }

        /// <summary>アバターの外にあるときは「!」に続けて名前だけ（読む側は見つからないものとして扱う）</summary>
        public static string OrOutside(Transform t, Transform avatar) => Of(t, avatar) ?? "!" + t.name;

        private static string Segment(Transform t)
        {
            var parent = t.parent;
            if (parent == null) return t.name;
            var same = 0;
            var index = 0;
            for (var i = 0; i < parent.childCount; i++)
            {
                var c = parent.GetChild(i);
                if (c.name != t.name) continue;
                if (c == t) index = same;
                same++;
            }
            return same > 1 ? $"{t.name}[{index}]" : t.name;
        }
    }
}
