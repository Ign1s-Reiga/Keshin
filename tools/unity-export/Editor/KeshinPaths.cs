using System.Collections.Generic;
using UnityEngine;

/// <summary>
/// 書き出す JSON の骨の道筋。アバターの根からの名前を「/」でつなぐ（根そのものは空文字）。
/// 同じ名前の兄弟がいるときだけ、名前のあとに同じ名前の兄弟の中での順番（0 から）を「[番号]」で付ける。
/// 衣装を重ねたアバターには、同じ親の下に「Spine」が何個も並ぶことがあり、名前だけでは区別できないため。
/// CLI（GltfImporter）は glb の子の並びで同じ番号を数える。
/// </summary>
public static class KeshinPaths
{
    /// <summary>アバターの外にあれば null</summary>
    public static string Of(Transform t, Transform avatar)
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
