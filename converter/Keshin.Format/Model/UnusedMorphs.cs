using System.Collections.Generic;
using System.Numerics;

namespace Keshin.Format.Model
{
    /// <summary>
    /// 表情にもギミックにも使わないシェイプキーを落とす。.keshin を読む側がシェイプキーの重みを変えるのはギミックのアニメーション（表情とまばたきもここに入る）だけなので、
    /// それ以外のシェイプキーは最初の重みのまま変わらない。
    /// 最初の重みが 0 でないものは、その形を頂点に焼き込んでから落とす。読む側と同じく、位置・法線・接線に差分 × 重みを足す
    /// （法線と接線は、読む側がスキンのあとで長さを 1 に直すので、ここでは直さない）。
    /// 体の形を変えるシェイプキーが数百あるアバターは、これで model.glb が大きく縮む
    /// </summary>
    public static class UnusedMorphs
    {
        /// <summary>落としたシェイプキーの数と、そのうち形を焼き込んだ数</summary>
        public readonly struct Result
        {
            public Result(int dropped, int baked)
            {
                Dropped = dropped;
                Baked = baked;
            }

            public int Dropped { get; }
            public int Baked { get; }
        }

        /// <summary>落として、落としたものがあれば <paramref name="warnings"/> に知らせを足す</summary>
        public static Result Drop(Avatar a, List<string> warnings)
        {
            var r = Drop(a);
            if (r.Dropped > 0) warnings.Add($"表情にもギミックにも使わないシェイプキー {r.Dropped} 個を入れませんでした" + (r.Baked > 0 ? $"（最初の重みが 0 でない {r.Baked} 個は、その形をメッシュに焼き込みました）" : ""));
            return r;
        }

        public static Result Drop(Avatar a)
        {
            var used = new HashSet<int>[a.Meshes.Count];
            for (var m = 0; m < used.Length; m++) used[m] = new HashSet<int>();
            foreach (var clip in a.Gimmick.Clips)
            {
                foreach (var t in clip.Tracks)
                {
                    if (MeshOf(a, t) is int m) used[m].Add(t.Morph);
                }
            }
            int dropped = 0, baked = 0;
            for (var m = 0; m < a.Meshes.Count; m++)
            {
                var mesh = a.Meshes[m];
                var count = mesh.MorphNames.Count;
                if (count == 0 || used[m].Count == count || !Consistent(mesh)) continue;
                var map = new int[count];
                var kept = 0;
                var bake = new List<(int Morph, float Weight)>();
                for (var k = 0; k < count; k++)
                {
                    if (used[m].Contains(k))
                    {
                        map[k] = kept++;
                        continue;
                    }
                    map[k] = -1;
                    var w = mesh.MorphWeights.Count == 0 ? 0f : mesh.MorphWeights[k];
                    if (w != 0f) bake.Add((k, w));
                }
                if (bake.Count > 0)
                {
                    foreach (var p in mesh.Primitives) Bake(p, bake);
                }
                // アニメーションの番号は、名前の数が変わる前に付け直す（範囲の確かめに今の数を使うため）
                foreach (var clip in a.Gimmick.Clips)
                {
                    foreach (var t in clip.Tracks)
                    {
                        if (MeshOf(a, t) == m) t.Morph = map[t.Morph];
                    }
                }
                Keep(mesh.MorphNames, map);
                if (mesh.MorphWeights.Count != 0) Keep(mesh.MorphWeights, map);
                foreach (var p in mesh.Primitives) Keep(p.Morphs, map);
                dropped += count - kept;
                baked += bake.Count;
            }
            return new Result(dropped, baked);
        }

        /// <summary>シェイプキーを動かすアニメーション <paramref name="t"/> のメッシュ。番号が範囲の外なら null（書き出しの検査が知らせる）</summary>
        private static int? MeshOf(Avatar a, Track t)
        {
            if (t.Kind != TrackKind.Morph || t.Node < 0 || t.Node >= a.Nodes.Count) return null;
            var m = a.Nodes[t.Node].Mesh;
            if (m < 0 || m >= a.Meshes.Count || t.Morph < 0 || t.Morph >= a.Meshes[m].MorphNames.Count) return null;
            return m;
        }

        /// <summary>数のそろわないメッシュは触らない（書き出しの検査が知らせる）</summary>
        private static bool Consistent(Mesh mesh)
        {
            var count = mesh.MorphNames.Count;
            if (mesh.MorphWeights.Count != 0 && mesh.MorphWeights.Count != count) return false;
            foreach (var p in mesh.Primitives)
            {
                if (p.Morphs.Count != count || p.Normals.Length != p.VertexCount || (p.Tangents != null && p.Tangents.Length != p.VertexCount)) return false;
                foreach (var t in p.Morphs)
                {
                    if (t.Positions.Length != p.VertexCount || (t.Normals != null && t.Normals.Length != p.VertexCount) || (t.Tangents != null && t.Tangents.Length != p.VertexCount)) return false;
                }
            }
            return true;
        }

        /// <summary>落とすシェイプキーの形を、重みの分だけ頂点に足す。配列はほかと共有しているかもしれないので、写してから足す</summary>
        private static void Bake(Primitive p, List<(int Morph, float Weight)> bake)
        {
            var positions = (Vector3[])p.Positions.Clone();
            var normals = (Vector3[])p.Normals.Clone();
            var tangents = p.Tangents != null ? (Vector4[])p.Tangents.Clone() : null;
            foreach (var (k, w) in bake)
            {
                var t = p.Morphs[k];
                for (var v = 0; v < positions.Length; v++) positions[v] += t.Positions[v] * w;
                if (t.Normals != null)
                {
                    for (var v = 0; v < normals.Length; v++) normals[v] += t.Normals[v] * w;
                }
                if (tangents != null && t.Tangents != null)
                {
                    for (var v = 0; v < tangents.Length; v++)
                    {
                        var d = t.Tangents[v] * w;
                        tangents[v] = new Vector4(tangents[v].X + d.X, tangents[v].Y + d.Y, tangents[v].Z + d.Z, tangents[v].W);
                    }
                }
            }
            p.Positions = positions;
            p.Normals = normals;
            p.Tangents = tangents;
        }

        private static void Keep<T>(List<T> list, int[] map)
        {
            var kept = new List<T>(list.Count);
            for (var k = 0; k < list.Count; k++)
            {
                if (map[k] >= 0) kept.Add(list[k]);
            }
            list.Clear();
            list.AddRange(kept);
        }
    }
}
