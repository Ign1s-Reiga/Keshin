using System.Collections.Generic;
using System.Globalization;
using System.Numerics;
using Keshin.Format.Model;

namespace Keshin.Format.Writing
{
    /// <summary>
    /// JSON に書く参照と値の形（設計書「共通の決まり」）。
    /// 名前付きの参照は `"&lt;番号&gt;-&lt;名前&gt;"`（番号は 10 進で先頭に 0 を付けない）。
    /// </summary>
    internal static class Refs
    {
        public static string Named(int index, string name) => index.ToString(CultureInfo.InvariantCulture) + "-" + name;

        public static string Node(Avatar a, int node)
        {
            if (node < 0 || node >= a.Nodes.Count) throw new KeshinWriteException($"ノードの番号 {node} が範囲外です（ノードは {a.Nodes.Count} 個）");
            return Named(node, a.Nodes[node].Name);
        }

        public static string Material(Avatar a, int material)
        {
            if (material < 0 || material >= a.Materials.Count) throw new KeshinWriteException($"マテリアルの番号 {material} が範囲外です（マテリアルは {a.Materials.Count} 個）");
            return Named(material, a.Materials[material].Name);
        }

        /// <summary>そのノードのメッシュのシェイプキー</summary>
        public static string Morph(Avatar a, int node, int morph)
        {
            Node(a, node);
            var mesh = a.Nodes[node].Mesh;
            if (mesh < 0 || mesh >= a.Meshes.Count) throw new KeshinWriteException($"ノード {node} 番にはメッシュがありません");
            var names = a.Meshes[mesh].MorphNames;
            if (morph < 0 || morph >= names.Count) throw new KeshinWriteException($"ノード {node} 番のメッシュのシェイプキーの番号 {morph} が範囲外です（シェイプキーは {names.Count} 個）");
            return Named(morph, names[morph]);
        }

        /// <summary>曲線のキー。傾きの無限大は null（次のキーまで値を保つ段差）にする</summary>
        public static List<object?> Keys(float[] keys)
        {
            var list = new List<object?>(keys.Length);
            for (var i = 0; i < keys.Length; i++)
            {
                var slope = i % 4 >= 2;
                if (slope && float.IsInfinity(keys[i])) list.Add(null);
                else list.Add(keys[i]);
            }
            return list;
        }

        public static List<object?> Vec(Vector3 v) => new List<object?> { v.X, v.Y, v.Z };

        /// <summary>単位クォータニオン (x, y, z, w) に直して書く</summary>
        public static List<object?> Quat(Quaternion q)
        {
            var n = Quaternion.Normalize(q);
            return new List<object?> { n.X, n.Y, n.Z, n.W };
        }

        public static List<object?> Ints(IEnumerable<int> values)
        {
            var list = new List<object?>();
            foreach (var v in values) list.Add(v);
            return list;
        }
    }
}
