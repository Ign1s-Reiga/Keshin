using System.Collections.Generic;

namespace Keshin.Format.Model
{
    /// <summary>
    /// ギミック（gimmick.json）。VRChat の表情メニューと FX レイヤーを再生するためのデータ。
    /// ノード・シェイプキー・マテリアルは番号で持ち、書き出すときに名前付きの参照 `"&lt;番号&gt;-&lt;名前&gt;"` にする。
    /// </summary>
    public sealed class Gimmick
    {
        /// <summary>最初は非表示にするノード（子孫も隠れる）</summary>
        public List<int> Hidden { get; } = new List<int>();

        /// <summary>最初はメッシュを描かないノード（Unity で Renderer が無効なもの）。メッシュのあるノードだけ</summary>
        public List<int> Disabled { get; } = new List<int>();

        /// <summary>最初は無効な揺れもの（<see cref="SpringSet.Springs"/> の中の位置。Unity で PhysBone が無効なもの）</summary>
        public List<int> DisabledSprings { get; } = new List<int>();

        /// <summary>最初は無効なコンストレイント（<see cref="ConstraintSet.Constraints"/> の中の位置。Unity で部品が無効で、FX のクリップで有効にできるもの）</summary>
        public List<int> DisabledConstraints { get; } = new List<int>();

        /// <summary>最初は無効なコライダー（<see cref="SpringSet.Colliders"/> の中の位置。Unity で部品が無効で、FX のクリップで有効にできるもの）</summary>
        public List<int> DisabledColliders { get; } = new List<int>();

        public List<AvatarParameter> Parameters { get; } = new List<AvatarParameter>();
        public List<AnimClip> Clips { get; } = new List<AnimClip>();

        /// <summary>前から順に重ねる</summary>
        public List<AnimLayer> Layers { get; } = new List<AnimLayer>();

        /// <summary>0 番がいちばん上</summary>
        public List<ExpressionMenu> Menus { get; } = new List<ExpressionMenu>();

        public List<Expression> Expressions { get; } = new List<Expression>();

        /// <summary>寝姿勢（ごろ寝など）。なければ null</summary>
        public Poses? Poses { get; set; }

        /// <summary>何もなければ gimmick.json を書かない</summary>
        public bool IsEmpty =>
            Hidden.Count == 0 && Disabled.Count == 0 && DisabledSprings.Count == 0 && DisabledConstraints.Count == 0 && DisabledColliders.Count == 0 && Parameters.Count == 0 && Clips.Count == 0 && Layers.Count == 0
            && Menus.Count == 0 && Expressions.Count == 0 && Poses == null;
    }

    /// <summary>
    /// 寝姿勢。<see cref="Parameter"/>（整数のパラメーター）がどれかの <see cref="PoseItem.Value"/> のとき、
    /// その motions.json のモーションを体全体に当てる（Mod はしゃがんでいる間だけ当てる）
    /// </summary>
    public sealed class Poses
    {
        public Poses(int parameter)
        {
            Parameter = parameter;
        }

        public int Parameter { get; set; }

        /// <summary>1～255 個。値は重ならない</summary>
        public List<PoseItem> Items { get; } = new List<PoseItem>();
    }

    public sealed class PoseItem
    {
        public PoseItem(int value, string motion)
        {
            Value = value;
            Motion = motion;
        }

        /// <summary>1～255</summary>
        public int Value { get; set; }

        /// <summary>motions.json のモーションの名前（<c>pose.</c> で始まる）</summary>
        public string Motion { get; set; }

        /// <summary>この値（0～1）で再生位置を決めるパラメーター。-1 なら時間で進む</summary>
        public int TimeParameter { get; set; } = -1;
    }

    public enum ParamType
    {
        Bool,
        Int,
        Float,
    }

    public sealed class AvatarParameter
    {
        public AvatarParameter(string name, ParamType type)
        {
            Name = name;
            Type = type;
        }

        public string Name { get; set; }
        public ParamType Type { get; set; }

        /// <summary>bool は 0 か 1、int は 0～255 の整数、float は -1～1</summary>
        public float Default { get; set; }

        /// <summary>アバターを替えても値を覚えておく</summary>
        public bool Saved { get; set; }

        /// <summary>ほかのプレイヤーへ同期する</summary>
        public bool Synced { get; set; }
    }

    public sealed class AnimClip
    {
        public AnimClip(string name, float length)
        {
            Name = name;
            Length = length;
        }

        public string Name { get; set; }

        /// <summary>秒（0～3600）</summary>
        public float Length { get; set; }

        public bool Loop { get; set; }
        public List<Track> Tracks { get; } = new List<Track>();
    }

    /// <summary>曲線が何を動かすか</summary>
    public enum TrackKind
    {
        /// <summary>ノードごと表示・非表示（子孫も）。値は 0 か 1</summary>
        Active,

        /// <summary>ノードのメッシュだけ表示・非表示。値は 0 か 1</summary>
        RendererEnabled,

        /// <summary>シェイプキー。値は 0～1</summary>
        Morph,

        /// <summary>マテリアルの差し替え。値は <see cref="Track.Materials"/> の中の位置</summary>
        Material,

        /// <summary>ノードの位置（m）。成分は x・y・z</summary>
        Position,

        /// <summary>ノードの回転（クォータニオン）。成分は x・y・z・w</summary>
        Rotation,

        /// <summary>ノードの回転（オイラー角・度、Unity の順序）。成分は x・y・z</summary>
        Euler,

        /// <summary>ノードの拡縮。成分は x・y・z</summary>
        Scale,

        /// <summary>揺れものの有効・無効。<see cref="Track.Spring"/> の揺れものを、そのノード（揺れものの <see cref="Spring.Owner"/>）で切り替える。値は 0 か 1</summary>
        SpringEnabled,

        /// <summary>
        /// コンストレイントの有効・無効（部品の m_Enabled）。<see cref="Track.Constraint"/> のコンストレイントを、
        /// そのノード（コンストレイントの部品を持つノード）で切り替える。値は 0 か 1
        /// </summary>
        ConstraintEnabled,

        /// <summary>コンストレイントの weight（Unity の Weight、VRChat の Global Weight）。値は 0～1</summary>
        ConstraintWeight,

        /// <summary>コンストレイントの source の重み。<see cref="Track.Component"/> は source の番号（constraints.json の sources の中の位置）</summary>
        ConstraintSourceWeight,

        /// <summary>
        /// コライダーの有効・無効（部品の m_Enabled）。<see cref="Track.Collider"/> のコライダーを、そのノード（コライダーを付けるノード、<see cref="SpringCollider.Node"/>）で切り替える。値は 0 か 1
        /// </summary>
        ColliderEnabled,

        /// <summary>
        /// 揺れものの allowCollision（手と指・global のコライダーに当たるか）。<see cref="Track.Spring"/> の揺れものを、そのノード（揺れものの <see cref="Spring.Owner"/>）で切り替える。
        /// 値は 0 が none、1 が all、2 が self、3 が others（Unity の False・True と、Other を相手の絞り込みで決めたもの）
        /// </summary>
        SpringCollision,
    }

    /// <summary>
    /// 1 本の曲線。<see cref="Keys"/> は (時刻, 値, 入りの傾き, 出の傾き) の 4 つ組の並び。
    /// 傾きの無限大は、次のキーまで値を保つ段差を表す（ファイルには null で書く）。
    /// </summary>
    public sealed class Track
    {
        public Track(TrackKind kind, int node, float[] keys)
        {
            Kind = kind;
            Node = node;
            Keys = keys;
        }

        public TrackKind Kind { get; set; }

        /// <summary>対象のノードの番号</summary>
        public int Node { get; set; }

        /// <summary>シェイプキーの番号（そのノードのメッシュの中の位置）。<see cref="TrackKind.Morph"/> だけ。ほかは -1</summary>
        public int Morph { get; set; } = -1;

        /// <summary>マテリアル枠（プリミティブ）の番号。<see cref="TrackKind.Material"/> だけ。ほかは -1</summary>
        public int Slot { get; set; } = -1;

        /// <summary>差し替えに使うマテリアルの番号。<see cref="TrackKind.Material"/> だけ</summary>
        public List<int> Materials { get; } = new List<int>();

        /// <summary>成分。位置・オイラー角・拡縮は 0～2、回転は 0～3。ほかは -1</summary>
        public int Component { get; set; } = -1;

        /// <summary>揺れものの番号（<see cref="SpringSet.Springs"/> の中の位置）。<see cref="TrackKind.SpringEnabled"/>・<see cref="TrackKind.SpringCollision"/> だけ。ほかは -1</summary>
        public int Spring { get; set; } = -1;

        /// <summary>コンストレイントの番号（<see cref="ConstraintSet.Constraints"/> の中の位置）。コンストレイントの種類だけ。ほかは -1</summary>
        public int Constraint { get; set; } = -1;

        /// <summary>コライダーの番号（<see cref="SpringSet.Colliders"/> の中の位置）。<see cref="TrackKind.ColliderEnabled"/> だけ。ほかは -1</summary>
        public int Collider { get; set; } = -1;

        public float[] Keys { get; set; }
    }

    public sealed class AnimLayer
    {
        public AnimLayer(string name)
        {
            Name = name;
        }

        public string Name { get; set; }

        /// <summary>0～1</summary>
        public float Weight { get; set; } = 1f;

        /// <summary>最初の状態。状態がなければ使わない</summary>
        public int DefaultState { get; set; }

        public List<AnimState> States { get; } = new List<AnimState>();

        /// <summary>どの状態からでも起きる遷移</summary>
        public List<Transition> AnyState { get; } = new List<Transition>();
    }

    public sealed class AnimState
    {
        public AnimState(string name)
        {
            Name = name;
        }

        public string Name { get; set; }
        public float Speed { get; set; } = 1f;
        public bool WriteDefaults { get; set; } = true;

        /// <summary>この値（0～1）で再生位置を決めるパラメーター。-1 なら時間で進む</summary>
        public int TimeParameter { get; set; } = -1;

        /// <summary>流すもの。null なら何も流さない</summary>
        public Motion? Motion { get; set; }

        public List<Transition> Transitions { get; } = new List<Transition>();
    }

    /// <summary>状態で流すもの: <see cref="ClipMotion"/> か <see cref="Blend1DMotion"/></summary>
    public abstract class Motion
    {
    }

    public sealed class ClipMotion : Motion
    {
        public ClipMotion(int clip)
        {
            Clip = clip;
        }

        public int Clip { get; set; }
    }

    /// <summary>パラメーターの値で子を混ぜる 1 次元のブレンドツリー</summary>
    public sealed class Blend1DMotion : Motion
    {
        public Blend1DMotion(int parameter)
        {
            Parameter = parameter;
        }

        public int Parameter { get; set; }
        public List<BlendChild> Children { get; } = new List<BlendChild>();
    }

    public sealed class BlendChild
    {
        public BlendChild(float threshold, int clip)
        {
            Threshold = threshold;
            Clip = clip;
        }

        public float Threshold { get; set; }
        public int Clip { get; set; }
    }

    public sealed class Transition
    {
        /// <summary>行き先の状態。-1 は出口（最初の状態へ戻る）</summary>
        public int Destination { get; set; } = -1;

        public bool HasExitTime { get; set; }

        /// <summary>状態の長さに対する割合</summary>
        public float ExitTime { get; set; } = 1f;

        /// <summary>切り替えにかける秒数（0～60）</summary>
        public float Duration { get; set; }

        public List<Condition> Conditions { get; } = new List<Condition>();
    }

    public enum ConditionMode
    {
        If,
        IfNot,
        Greater,
        Less,
        Equal,
        NotEqual,
    }

    public sealed class Condition
    {
        public Condition(int parameter, ConditionMode mode, float threshold = 0f)
        {
            Parameter = parameter;
            Mode = mode;
            Threshold = threshold;
        }

        public int Parameter { get; set; }
        public ConditionMode Mode { get; set; }
        public float Threshold { get; set; }
    }

    public sealed class ExpressionMenu
    {
        public ExpressionMenu(string name)
        {
            Name = name;
        }

        public string Name { get; set; }
        public List<MenuControl> Controls { get; } = new List<MenuControl>();
    }

    public enum ControlType
    {
        Button,
        Toggle,
        SubMenu,
        TwoAxis,
        FourAxis,
        Radial,
    }

    public sealed class MenuControl
    {
        public MenuControl(string name, ControlType type)
        {
            Name = name;
            Type = type;
        }

        public string Name { get; set; }
        public ControlType Type { get; set; }

        /// <summary>動かすパラメーター。なければ -1</summary>
        public int Parameter { get; set; } = -1;

        /// <summary>入れる値</summary>
        public float Value { get; set; } = 1f;

        /// <summary>アイコンの番号（<see cref="Avatar.Icons"/> の中の位置）。なければ -1</summary>
        public int Icon { get; set; } = -1;

        /// <summary>つまみで動かすパラメーター（4 つまで）</summary>
        public List<int> SubParameters { get; } = new List<int>();

        /// <summary>サブメニューの番号。なければ -1</summary>
        public int SubMenu { get; set; } = -1;
    }

    /// <summary>表情。<see cref="Gesture"/> はハンドジェスチャーの番号（0 は結び付かない）</summary>
    public sealed class Expression
    {
        public Expression(string name)
        {
            Name = name;
        }

        public string Name { get; set; }

        /// <summary>0～7</summary>
        public int Gesture { get; set; }

        /// <summary>アニメーションの番号。なければ -1</summary>
        public int Clip { get; set; } = -1;
    }
}
