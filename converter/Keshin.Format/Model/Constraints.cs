using System.Collections.Generic;
using System.Numerics;

namespace Keshin.Format.Model
{
    /// <summary>
    /// コンストレイント（constraints.json）。Unity のコンストレイントの値を右手系に直して持つ。
    /// オイラー角はクォータニオンにしてある。計算の決まりは設計書「コンストレイントの計算」。
    /// </summary>
    public sealed class ConstraintSet
    {
        /// <summary>1 つが Unity のコンストレイントのコンポーネント 1 つに当たる</summary>
        public List<Constraint> Constraints { get; } = new List<Constraint>();

        /// <summary>何もなければ constraints.json を書かない</summary>
        public bool IsEmpty => Constraints.Count == 0;
    }

    public enum ConstraintType
    {
        Position,
        Rotation,
        Scale,
        Parent,
        Aim,
        LookAt,

        /// <summary>VRM のロール（VRMC_node_constraint の roll）。source の回転のうち、軸の周りのねじれだけを写す</summary>
        VrmRoll,

        /// <summary>VRM のエイム（aim）。自分の軸が source を向く、いちばん小さい回転</summary>
        VrmAim,

        /// <summary>VRM の回転（rotation）。source の初期姿勢からの回転を、自分の初期姿勢に掛ける</summary>
        VrmRotation,
    }

    /// <summary>aim の上の向きの決め方</summary>
    public enum WorldUp
    {
        /// <summary>世界の上</summary>
        Scene,

        /// <summary>WorldUpVector</summary>
        Vector,

        /// <summary>自分から UpNode への向き</summary>
        Node,

        /// <summary>UpNode の向き × WorldUpVector</summary>
        NodeRotation,

        /// <summary>上の向きを使わない</summary>
        None,
    }

    public sealed class ConstraintSource
    {
        public ConstraintSource(int node, float weight)
        {
            Node = node;
            Weight = weight;
        }

        public int Node { get; set; }

        /// <summary>重みは合計で割って使う。負や 1 より大きい値もある</summary>
        public float Weight { get; set; }

        /// <summary>parent だけ: source の局所空間での位置のずれ</summary>
        public Vector3 Position { get; set; } = Vector3.Zero;

        /// <summary>parent だけ: source の局所空間での回転のずれ</summary>
        public Quaternion Rotation { get; set; } = Quaternion.Identity;
    }

    /// <summary>
    /// コンストレイント 1 つ。種類ごとに使う欄が違う（使わない欄は書き出さない）。
    /// position は位置、rotation・aim・lookAt は回転、scale は拡大率、parent は位置と回転の欄を使う。
    /// </summary>
    public sealed class Constraint
    {
        public Constraint(string name, ConstraintType type, int node)
        {
            Name = name;
            Type = type;
            Node = node;
        }

        public string Name { get; set; }
        public ConstraintType Type { get; set; }

        /// <summary>動かすノード</summary>
        public int Node { get; set; }

        /// <summary>部品を持つノード。このノードとその祖先が表示中のときだけ解く。-1 なら <see cref="Node"/>（VRChat の Target Transform で別のノードを動かすときだけ使う）</summary>
        public int Owner { get; set; } = -1;

        /// <summary>0～1</summary>
        public float Weight { get; set; } = 1f;

        public List<ConstraintSource> Sources { get; } = new List<ConstraintSource>();

        /// <summary>動かす成分（x, y, z）。局所の位置の成分</summary>
        public bool[] PositionAxes { get; set; } = { true, true, true };

        /// <summary>動かす成分（x, y, z）。局所のオイラー角（Z→X→Y の順）の成分</summary>
        public bool[] RotationAxes { get; set; } = { true, true, true };

        /// <summary>動かす成分（x, y, z）。拡大率の成分</summary>
        public bool[] ScaleAxes { get; set; } = { true, true, true };

        /// <summary>source の重みの合計が 0 のときの局所の位置</summary>
        public Vector3 RestPosition { get; set; } = Vector3.Zero;

        /// <summary>source の重みの合計が 0 のときの局所の回転</summary>
        public Quaternion RestRotation { get; set; } = Quaternion.Identity;

        /// <summary>source の重みの合計が 0 のときの局所の拡大率</summary>
        public Vector3 RestScale { get; set; } = Vector3.One;

        /// <summary>position: 親の局所空間で足す位置</summary>
        public Vector3 PositionOffset { get; set; } = Vector3.Zero;

        /// <summary>rotation・aim・lookAt: 求めた向きに後ろから掛ける回転</summary>
        public Quaternion RotationOffset { get; set; } = Quaternion.Identity;

        /// <summary>scale: 成分ごとに掛ける倍率</summary>
        public Vector3 ScaleOffset { get; set; } = Vector3.One;

        /// <summary>aim: source へ向ける自分の局所の軸</summary>
        public Vector3 AimAxis { get; set; } = Vector3.UnitZ;

        /// <summary>aim: 上へ向ける自分の局所の軸</summary>
        public Vector3 UpAxis { get; set; } = Vector3.UnitY;

        public WorldUp WorldUp { get; set; } = WorldUp.Scene;

        /// <summary>aim の Vector と NodeRotation で使う向き</summary>
        public Vector3 WorldUpVector { get; set; } = Vector3.UnitY;

        /// <summary>aim の Node と NodeRotation では必須。lookAt はあれば自分からこのノードへの向きを上にする。なければ -1</summary>
        public int UpNode { get; set; } = -1;

        /// <summary>lookAt: UpNode がないときの、狙う軸（+Z）の周りの回転（度）</summary>
        public float Roll { get; set; }

        /// <summary>vrmRoll: ねじれを写す軸（+X・+Y・+Z のどれか）。vrmAim: source へ向ける軸（±X・±Y・±Z のどれか）。どちらも自分の局所の軸</summary>
        public Vector3 VrmAxis { get; set; } = Vector3.UnitX;

        /// <summary>VRChat の Solve In Local Space。source などの局所の値を使い、求めた値をそのまま局所の値にする。aim の WorldUp.None とは一緒にできない</summary>
        public bool LocalSpace { get; set; }

        /// <summary>VRChat の Freeze To World。初めて解いたときの世界の姿勢にとどめる（source・weight・rest は使わない。source は無くてもよい）</summary>
        public bool FreezeToWorld { get; set; }

        /// <summary>VRChat の Smoothing Factor（秒、0～3600）。0 ならなめらかにしない</summary>
        public float Smoothing { get; set; }
    }
}
