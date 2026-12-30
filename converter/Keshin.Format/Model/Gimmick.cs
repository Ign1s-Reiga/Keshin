using System.Collections.Generic;
using System.Linq;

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

        /// <summary>最初は無効な音（<see cref="SoundSet.Sources"/> の中の位置。Unity で AudioSource が無効で、FX のクリップで有効にできるもの）</summary>
        public List<int> DisabledSounds { get; } = new List<int>();

        /// <summary>
        /// 最初は粒を出さないパーティクル（<see cref="ParticleSet.Systems"/> の中の位置。Unity で Emission モジュールが無効で、FX のクリップで有効にできるもの）
        /// </summary>
        public List<int> DisabledParticleEmissions { get; } = new List<int>();

        /// <summary>
        /// 最初は粒を描かないパーティクル（<see cref="ParticleSet.Systems"/> の中の位置。Unity で ParticleSystemRenderer が無効で、FX のクリップで有効にできるもの）
        /// </summary>
        public List<int> DisabledParticleRenderers { get; } = new List<int>();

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
            Hidden.Count == 0 && Disabled.Count == 0 && DisabledSprings.Count == 0 && DisabledConstraints.Count == 0 && DisabledColliders.Count == 0 && DisabledSounds.Count == 0
            && DisabledParticleEmissions.Count == 0 && DisabledParticleRenderers.Count == 0 && Parameters.Count == 0 && Clips.Count == 0 && Layers.Count == 0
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

        /// <summary>真偽値と同じだが、条件に使った遷移が起きると偽に戻る（Unity のトリガー）。FX レイヤーだけのパラメーター</summary>
        Trigger,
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

        /// <summary>
        /// FX レイヤーでの型が <see cref="Type"/>（表情のパラメーターの型）と違うときのその型。null なら同じ。
        /// 遷移の条件・ブレンドツリー・再生位置・速さは、値を VRChat の決まりでこの型に変えて使う（小数から整数は四捨五入、0 以外は真）
        /// </summary>
        public ParamType? AnimatorType { get; set; }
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

        /// <summary>加算のレイヤーで差を取る基準（Unity の Additive Reference Pose）。null ならこのアニメーションの最初のフレーム</summary>
        public AdditiveReference? AdditiveReference { get; set; }
    }

    /// <summary>
    /// 加算の基準: アニメーション <see cref="Clip"/> の時刻 <see cref="Time"/>（秒）の値。基準のアニメーションが動かさない値の基準は 0（Unity で確かめた）
    /// </summary>
    public sealed class AdditiveReference
    {
        public AdditiveReference(int clip, float time)
        {
            Clip = clip;
            Time = time;
        }

        public int Clip { get; set; }
        public float Time { get; set; }
    }

    /// <summary>レイヤーの重ね方（Unity の Blending）</summary>
    public enum LayerBlending
    {
        /// <summary>下のレイヤーの値を重みの分だけ置き換える</summary>
        Override,

        /// <summary>
        /// 下のレイヤーの値に、アニメーションの基準（<see cref="AnimClip.AdditiveReference"/>）からの差を重みの分だけ足す。
        /// マテリアルの差し替えのように混ぜられない値は置き換える。回転は再生しない
        /// </summary>
        Additive,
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

        /// <summary>音の有効・無効（AudioSource の m_Enabled）。<see cref="Track.Sound"/> の音を、そのノード（<see cref="SoundSource.Node"/>）で切り替える。値は 0 か 1</summary>
        SoundEnabled,

        /// <summary>
        /// パーティクルが粒を出すか（ParticleSystem の EmissionModule.enabled）。<see cref="Track.Particle"/> のパーティクルを、そのノード（<see cref="ParticleSystemDef.Node"/>）で切り替える。
        /// 値は 0 か 1。出さないあいだも、出ている粒は動き続ける
        /// </summary>
        ParticleEmission,

        /// <summary>
        /// パーティクルの粒を描くか（ParticleSystemRenderer の m_Enabled）。<see cref="Track.Particle"/> のパーティクルを、そのノードで切り替える。
        /// 値は 0 か 1。描かないあいだも粒は動き続ける
        /// </summary>
        ParticleRenderer,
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

        /// <summary>音の番号（<see cref="SoundSet.Sources"/> の中の位置）。<see cref="TrackKind.SoundEnabled"/> だけ。ほかは -1</summary>
        public int Sound { get; set; } = -1;

        /// <summary>パーティクルの番号（<see cref="ParticleSet.Systems"/> の中の位置）。<see cref="TrackKind.ParticleEmission"/>・<see cref="TrackKind.ParticleRenderer"/> だけ。ほかは -1</summary>
        public int Particle { get; set; } = -1;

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

        public LayerBlending Blending { get; set; } = LayerBlending.Override;

        /// <summary>
        /// 位置・回転・拡縮の曲線を効かせるノード（Unity の Avatar Mask で有効な Transform）。null なら全部。
        /// ほかの曲線（表示・シェイプキーなど）には効かない（Unity で確かめた）
        /// </summary>
        public List<int>? Mask { get; set; }

        /// <summary>最初の状態。状態がなければ使わない</summary>
        public int DefaultState { get; set; }

        /// <summary>
        /// 入口の遷移（出口へ行ったあとに順に確かめる。どれも合わなければ <see cref="DefaultState"/>）。
        /// サブステートマシンを開いたあとの行き先で、出口（-1）はない。アニメーションを始めたときには確かめない（Unity と同じ）
        /// </summary>
        public List<TransitionBranch> Entry { get; } = new List<TransitionBranch>();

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

        /// <summary>速さ（<see cref="Speed"/>）に掛けるパラメーター（小数）。-1 なら掛けない</summary>
        public int SpeedParameter { get; set; } = -1;

        /// <summary>流すもの。null なら何も流さない</summary>
        public Motion? Motion { get; set; }

        public List<Transition> Transitions { get; } = new List<Transition>();
    }

    /// <summary>状態で流すもの: <see cref="ClipMotion"/> か <see cref="BlendTreeMotion"/></summary>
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

    /// <summary>ブレンドツリーの混ぜ方（Unity の BlendTreeType）</summary>
    public enum BlendType
    {
        /// <summary>1 つのパラメーターの値で、しきい値の隣り合う 2 つの子を混ぜる</summary>
        Simple1D,

        /// <summary>2 つのパラメーターの点の向きで、向きの隣り合う 2 つの子と真ん中（0, 0）の子を混ぜる</summary>
        SimpleDirectional2D,

        /// <summary>2 つのパラメーターの点の向きと大きさで混ぜる</summary>
        FreeformDirectional2D,

        /// <summary>2 つのパラメーターの点の位置で混ぜる</summary>
        FreeformCartesian2D,

        /// <summary>子ごとのパラメーターの値を、そのまま重みにする</summary>
        Direct,
    }

    /// <summary>パラメーターの値で子を混ぜるブレンドツリー。子にブレンドツリーを入れられる</summary>
    public sealed class BlendTreeMotion : Motion
    {
        public BlendTreeMotion(BlendType type)
        {
            Type = type;
        }

        public BlendType Type { get; set; }

        /// <summary>混ぜるパラメーター（2 次元なら横）。ダイレクトでは使わない（-1）</summary>
        public int Parameter { get; set; } = -1;

        /// <summary>2 次元の縦のパラメーター。2 次元でなければ -1</summary>
        public int ParameterY { get; set; } = -1;

        /// <summary>ダイレクトで、重みの和が 1 を超えたら和で割る（Unity の Normalized Blend Values）</summary>
        public bool Normalized { get; set; }

        public List<BlendChild> Children { get; } = new List<BlendChild>();
    }

    public sealed class BlendChild
    {
        public const float MinTimeScale = 0.001f;
        public const float MaxTimeScale = 1000f;
        public const float MaxCycleOffset = 1000f;

        public BlendChild(Motion motion)
        {
            Motion = motion;
        }

        /// <summary>流すもの（アニメーションか、ブレンドツリー）</summary>
        public Motion Motion { get; set; }

        /// <summary>1 次元のしきい値</summary>
        public float Threshold { get; set; }

        /// <summary>2 次元の点</summary>
        public float X { get; set; }

        public float Y { get; set; }

        /// <summary>ダイレクトで重みにするパラメーター。ダイレクトでなければ -1</summary>
        public int Parameter { get; set; } = -1;

        /// <summary>速さ（<see cref="MinTimeScale"/>～<see cref="MaxTimeScale"/>）。状態の長さだけに効き、子の長さをこれで割る（子は状態と同じ割合で進む。Unity で確かめた）</summary>
        public float TimeScale { get; set; } = 1f;

        /// <summary>再生位置のずれ（正規化した時間に足す。±<see cref="MaxCycleOffset"/>）</summary>
        public float CycleOffset { get; set; }
    }

    public sealed class Transition
    {
        /// <summary>行き先の状態。-1 は出口（レイヤーの入口の遷移を確かめ、どれも合わなければ最初の状態）。<see cref="Branches"/> があれば、どれも合わないときの行き先</summary>
        public int Destination { get; set; } = -1;

        public bool HasExitTime { get; set; }

        /// <summary>
        /// 状態の長さに対する割合。1 以下なら毎周（正規化した時間が「整数 + この値」を越えるたび）、1 より大きければその時刻を越えたときだけ
        /// </summary>
        public float ExitTime { get; set; } = 1f;

        /// <summary>切り替えにかける秒数（0～60）。<see cref="DurationRelative"/> なら状態の長さに対する割合</summary>
        public float Duration { get; set; }

        /// <summary>
        /// <see cref="Duration"/> を状態の長さに対する割合にする（Unity の Fixed Duration が OFF）。この遷移を起こしたときの状態（Any State の遷移でも、
        /// そのときにいた状態）の正規化した時間で数えるので、その状態の長さや速さが変わると切り替えの速さも変わる（Unity で確かめた）
        /// </summary>
        public bool DurationRelative { get; set; }

        /// <summary>行き先の状態を始める位置（正規化した時間、0～1）</summary>
        public float Offset { get; set; }

        /// <summary>切り替えの間に、ほかの遷移が割り込めるか</summary>
        public InterruptionSource Interruption { get; set; } = InterruptionSource.None;

        /// <summary>元の状態の遷移で割り込めるのは、元の状態の遷移の並びでこの遷移より前のものだけ</summary>
        public bool OrderedInterruption { get; set; }

        /// <summary>Any State の遷移で、いまの状態へも遷移する（Unity の Can Transition To Self）</summary>
        public bool CanTransitionToSelf { get; set; }

        public List<Condition> Conditions { get; } = new List<Condition>();

        /// <summary>
        /// 遷移が起きたときに順に確かめる行き先（サブステートマシンの入口・出口の遷移を開いたもの）。最初に条件が合ったものへ行き、
        /// どれも合わなければ <see cref="Destination"/> へ行く
        /// </summary>
        public List<TransitionBranch> Branches { get; } = new List<TransitionBranch>();

        /// <summary>この遷移と行き先の条件</summary>
        public IEnumerable<Condition> AllConditions => Conditions.Concat(Branches.SelectMany(b => b.Conditions));
    }

    /// <summary>条件付きの行き先。-1 は出口（レイヤーの入口の遷移へ）</summary>
    public sealed class TransitionBranch
    {
        public TransitionBranch(int destination)
        {
            Destination = destination;
        }

        public int Destination { get; set; }
        public List<Condition> Conditions { get; } = new List<Condition>();
    }

    /// <summary>切り替えの間に、どの状態の遷移が割り込めるか（Unity の Interruption Source）</summary>
    public enum InterruptionSource
    {
        /// <summary>割り込めない（Any State も）</summary>
        None,

        /// <summary>元の状態の遷移</summary>
        Source,

        /// <summary>行き先の状態の遷移</summary>
        Destination,

        /// <summary>元の状態の遷移、次に行き先の状態の遷移</summary>
        SourceThenDestination,

        /// <summary>行き先の状態の遷移、次に元の状態の遷移</summary>
        DestinationThenSource,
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
