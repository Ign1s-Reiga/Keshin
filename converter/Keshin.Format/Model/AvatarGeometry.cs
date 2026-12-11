using System;
using System.Collections.Generic;
using System.Numerics;

namespace Keshin.Format.Model
{
    /// <summary>初期姿勢でのアバターの形から出す値</summary>
    public static class AvatarGeometry
    {
        /// <summary>ノードのモデル空間の行列（System.Numerics の並び。親の行列を右から掛ける）</summary>
        public static Matrix4x4[] Worlds(Avatar avatar)
        {
            var n = avatar.Nodes.Count;
            var parents = new int[n];
            for (var i = 0; i < n; i++) parents[i] = -1;
            for (var i = 0; i < n; i++) foreach (var c in avatar.Nodes[i].Children) parents[c] = i;
            var worlds = new Matrix4x4[n];
            var done = new bool[n];
            Matrix4x4 Compute(int i)
            {
                if (done[i]) return worlds[i];
                var node = avatar.Nodes[i];
                var local = Matrix4x4.CreateScale(node.Scale) * Matrix4x4.CreateFromQuaternion(node.Rotation) * Matrix4x4.CreateTranslation(node.Translation);
                worlds[i] = parents[i] < 0 ? local : local * Compute(parents[i]);
                done[i] = true;
                return worlds[i];
            }
            for (var i = 0; i < n; i++) Compute(i);
            return worlds;
        }

        /// <summary>初期姿勢でのメッシュの高さ（頂点の Y の最大 − 最小）。スキンのあるメッシュは骨で動かした位置で測る。メッシュが無ければ 0</summary>
        public static float RestHeight(Avatar avatar)
        {
            var worlds = Worlds(avatar);
            float min = float.MaxValue, max = float.MinValue;
            for (var i = 0; i < avatar.Nodes.Count; i++)
            {
                var node = avatar.Nodes[i];
                if (node.Mesh < 0) continue;
                Matrix4x4[]? bones = null;
                if (node.Skin >= 0)
                {
                    var skin = avatar.Skins[node.Skin];
                    bones = new Matrix4x4[skin.Joints.Count];
                    for (var j = 0; j < bones.Length; j++) bones[j] = skin.InverseBindMatrices[j] * worlds[skin.Joints[j]];
                }
                foreach (var p in avatar.Meshes[node.Mesh].Primitives)
                {
                    for (var v = 0; v < p.Positions.Length; v++)
                    {
                        Vector3 w;
                        if (bones != null && p.Joints != null && p.Weights != null)
                        {
                            w = Vector3.Zero;
                            var total = 0f;
                            for (var k = 0; k < 4; k++)
                            {
                                var weight = p.Weights[v * 4 + k];
                                if (weight <= 0f) continue;
                                w += Vector3.Transform(p.Positions[v], bones[p.Joints[v * 4 + k]]) * weight;
                                total += weight;
                            }
                            w = total > 0f ? w / total : Vector3.Transform(p.Positions[v], worlds[i]);
                        }
                        else
                        {
                            w = Vector3.Transform(p.Positions[v], worlds[i]);
                        }
                        min = Math.Min(min, w.Y);
                        max = Math.Max(max, w.Y);
                    }
                }
            }
            return max > min ? max - min : 0f;
        }
    }
}
