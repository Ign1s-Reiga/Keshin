using UnityEngine;
using N = System.Numerics;

namespace Keshin.Unity
{
    /// <summary>
    /// Unity（左手系）から Keshin（アバターが +Z を向く右手系）への直し方（設計書「共通の決まり」の「Unity から書き出すとき」）。
    /// X を反転する: 位置は x、回転は y と z の符号を反転し、三角形は頂点の並びを逆にする
    /// </summary>
    internal static class UnitySpace
    {
        public static N.Vector3 Position(Vector3 v) => new N.Vector3(-v.x, v.y, v.z);

        public static N.Vector3 Scale(Vector3 v) => new N.Vector3(v.x, v.y, v.z);

        public static N.Quaternion Rotation(Quaternion q) => new N.Quaternion(q.x, -q.y, -q.z, q.w);

        /// <summary>Unity の行列（列ベクトルに掛ける）を、X を反転して System.Numerics の並び（行ベクトルに掛ける）にする</summary>
        public static N.Matrix4x4 Matrix(Matrix4x4 m)
        {
            // 反転は S·M·S（S = diag(-1, 1, 1, 1)）。行か列のどちらか一方だけが x の要素の符号が変わる
            float E(int r, int c) => ((r == 0) ^ (c == 0) ? -1f : 1f) * m[r, c];
            return new N.Matrix4x4(
                E(0, 0), E(1, 0), E(2, 0), E(3, 0),
                E(0, 1), E(1, 1), E(2, 1), E(3, 1),
                E(0, 2), E(1, 2), E(2, 2), E(3, 2),
                E(0, 3), E(1, 3), E(2, 3), E(3, 3));
        }
    }
}
