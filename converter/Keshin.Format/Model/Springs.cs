using System.Collections.Generic;
using System.Numerics;

namespace Keshin.Format.Model
{
    /// <summary>
    /// 揺れもの（springs.json）。VRChat の PhysBone とそのコライダーの値を、換算せずにそのまま持つ。
    /// 向きと位置は右手系に直したもの。
    /// </summary>
    public sealed class SpringSet
    {
        /// <summary>1 つが PhysBone のコンポーネント 1 つに当たる</summary>
        public List<Spring> Springs { get; } = new List<Spring>();

        public List<SpringCollider> Colliders { get; } = new List<SpringCollider>();

        /// <summary>アバター記述子の手と指のコライダー（自分とほかのプレイヤーの揺れものに当たる）。名前ごとに 1 つまで</summary>
        public List<HandCollider> HandColliders { get; } = new List<HandCollider>();

        /// <summary>何もなければ springs.json を書かない</summary>
        public bool IsEmpty => Springs.Count == 0 && Colliders.Count == 0 && HandColliders.Count == 0;
    }

    /// <summary>数値の欄と、鎖の位置ごとの倍率の曲線（`&lt;名前&gt;Curve`）</summary>
    public sealed class SpringValue
    {
        public SpringValue(float value, float[]? curve = null)
        {
            Value = value;
            Curve = curve;
        }

        public float Value { get; set; }

        /// <summary>(位置 0～1, 値, 入りの傾き, 出の傾き) の 4 つ組の並び。なければ null</summary>
        public float[]? Curve { get; set; }

        public static implicit operator SpringValue(float value) => new SpringValue(value);
    }

    public enum PhysBoneVersion
    {
        V1_0,
        V1_1,
    }

    public enum MultiChild
    {
        Ignore,
        First,
        Average,
    }

    public enum Integration
    {
        Simplified,
        Advanced,
    }

    public enum ImmobileType
    {
        AllMotion,
        World,
    }

    public enum Permission
    {
        All,
        Self,
        Others,
        None,
    }

    public enum LimitType
    {
        None,
        Angle,
        Hinge,
        Polar,
    }

    /// <summary>曲がる範囲</summary>
    public sealed class SpringLimit
    {
        public SpringLimit(LimitType type)
        {
            Type = type;
        }

        public LimitType Type { get; set; }

        /// <summary>度。Angle と Hinge</summary>
        public SpringValue MaxAngle { get; set; } = 0f;

        /// <summary>度。Polar</summary>
        public SpringValue MaxPitch { get; set; } = 0f;

        /// <summary>度。Polar</summary>
        public SpringValue MaxYaw { get; set; } = 0f;

        /// <summary>範囲の向き（ピッチ・ヨー・ロール、度）</summary>
        public Vector3 Rotation { get; set; } = Vector3.Zero;
    }

    public sealed class Spring
    {
        public Spring(string name, PhysBoneVersion version, int root)
        {
            Name = name;
            Version = version;
            Root = root;
        }

        public string Name { get; set; }
        public PhysBoneVersion Version { get; set; }

        /// <summary>鎖の根元のノード</summary>
        public int Root { get; set; }

        /// <summary>PhysBone の部品を持つノード。-1 なら根元と同じ。この物体が隠れている間は動かさない</summary>
        public int Owner { get; set; } = -1;

        /// <summary>揺らさないノード（子孫も）</summary>
        public List<int> Ignore { get; } = new List<int>();

        /// <summary>末端に足す仮の骨の位置（末端の骨から見たずれ、m）。なければ null</summary>
        public Vector3? Endpoint { get; set; }

        public MultiChild MultiChild { get; set; } = MultiChild.Ignore;
        public Integration Integration { get; set; } = Integration.Simplified;
        public SpringValue Pull { get; set; } = 0f;
        public SpringValue SpringForce { get; set; } = 0f;
        public SpringValue Momentum { get; set; } = 0f;
        public SpringValue Stiffness { get; set; } = 0f;
        public SpringValue Gravity { get; set; } = 0f;
        public SpringValue GravityFalloff { get; set; } = 0f;
        public SpringValue Immobile { get; set; } = 0f;
        public ImmobileType ImmobileType { get; set; } = ImmobileType.AllMotion;

        /// <summary>なければ制限なし</summary>
        public SpringLimit? Limit { get; set; }

        public SpringValue Radius { get; set; } = 0f;

        /// <summary>手と指のコライダーと global のコライダーに当たるか（自分のものか、ほかのプレイヤーのものか）。<see cref="Colliders"/> にはいつも当たる</summary>
        public Permission AllowCollision { get; set; } = Permission.All;

        /// <summary>当たるコライダーの番号（<see cref="SpringSet.Colliders"/> の中の位置）</summary>
        public List<int> Colliders { get; } = new List<int>();

        public SpringValue StretchMotion { get; set; } = 0f;
        public SpringValue MaxStretch { get; set; } = 0f;
        public SpringValue MaxSquish { get; set; } = 0f;
        public Permission AllowGrabbing { get; set; } = Permission.All;
        public Permission AllowPosing { get; set; } = Permission.All;
        public SpringValue GrabMovement { get; set; } = 0f;
        public bool SnapToHand { get; set; }

        /// <summary>ギミック用のパラメーター名の頭。なければ null</summary>
        public string? Parameter { get; set; }

        public bool IsAnimated { get; set; }
        public bool ResetWhenDisabled { get; set; }
    }

    public enum ColliderShape
    {
        Sphere,
        Capsule,
        Plane,
    }

    public sealed class SpringCollider
    {
        public SpringCollider(string name, int node, ColliderShape shape)
        {
            Name = name;
            Node = node;
            Shape = shape;
        }

        public string Name { get; set; }

        /// <summary>付けるノード</summary>
        public int Node { get; set; }

        public ColliderShape Shape { get; set; }
        public float Radius { get; set; }

        /// <summary>カプセルの長さ（Y 方向、両端の丸みを含む、m）</summary>
        public float Height { get; set; }

        public Vector3 Position { get; set; } = Vector3.Zero;
        public Quaternion Rotation { get; set; } = Quaternion.Identity;
        public bool InsideBounds { get; set; }
        public bool BonesAsSphere { get; set; }

        /// <summary>ほかのプレイヤーの揺れものにも当たるか（Sphere と Capsule だけ。4 つまで）</summary>
        public bool Global { get; set; }
    }

    /// <summary>
    /// アバター記述子の手と指のコライダー。手は <see cref="Node"/> の骨に付いたカプセル（<see cref="Position"/>・<see cref="Rotation"/>、Y 方向に <see cref="Height"/>）。
    /// 指は、骨の親の位置から、骨から見て（読み込んだときの骨の局所の位置の向き）×（<see cref="Height"/> − その長さ）の位置までのカプセル（VRChat のクライアントと同じ作り方）。
    /// 半径と長さは骨の大きさを掛けた値で 3 m・6 m まで
    /// </summary>
    public sealed class HandCollider
    {
        /// <summary>使える名前（VRChat の記述子の欄の名前から collider_ を除いたもの）</summary>
        public static readonly string[] Names =
        {
            "handL", "handR", "fingerIndexL", "fingerIndexR", "fingerMiddleL", "fingerMiddleR", "fingerRingL", "fingerRingR", "fingerLittleL", "fingerLittleR",
        };

        public HandCollider(string name, int node)
        {
            Name = name;
            Node = node;
        }

        public string Name { get; set; }

        /// <summary>骨のノードの番号</summary>
        public int Node { get; set; }

        public float Radius { get; set; }

        /// <summary>手はカプセルの長さ（両端の丸みを含む）。指は骨の親から先までの長さ</summary>
        public float Height { get; set; }

        /// <summary>手だけ</summary>
        public Vector3 Position { get; set; } = Vector3.Zero;

        /// <summary>手だけ</summary>
        public Quaternion Rotation { get; set; } = Quaternion.Identity;

        public bool IsFinger => Name.StartsWith("finger", System.StringComparison.Ordinal);
    }
}
