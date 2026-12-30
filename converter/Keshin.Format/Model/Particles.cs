using System.Collections.Generic;
using System.Numerics;

namespace Keshin.Format.Model
{
    /// <summary>パーティクル（particles.json）。Unity の ParticleSystem のよく使う部分を写したもの</summary>
    public sealed class ParticleSet
    {
        public List<ParticleSystemDef> Systems { get; } = new List<ParticleSystemDef>();

        public bool IsEmpty => Systems.Count == 0;
    }

    /// <summary>粒の動きを計算する空間（Unity の simulationSpace）</summary>
    public enum ParticleSpace
    {
        /// <summary>粒は出す物体に付いて動く</summary>
        Local,

        /// <summary>粒は生まれた世界の場所から動く（出す物体が動いても置いていかれる）</summary>
        World,
    }

    /// <summary>出す物体の拡縮の効き方（Unity の scalingMode）</summary>
    public enum ParticleScaling
    {
        /// <summary>親を含めた拡縮（lossyScale）で、形・速さ・大きさを拡縮する</summary>
        Hierarchy,

        /// <summary>出す物体だけの拡縮（localScale）で、形・速さ・大きさを拡縮する</summary>
        Local,

        /// <summary>親を含めた拡縮は形（生まれる場所）にだけ効き、速さと大きさは拡縮しない</summary>
        Shape,
    }

    /// <summary>生まれる場所の形（Unity の shapeType のうち、扱うもの）</summary>
    public enum ParticleShapeType
    {
        /// <summary>円錐の底の円から、円錐の広がりの向きへ出す</summary>
        Cone,

        /// <summary>円錐の中（底から <see cref="ParticleShape.Length"/> まで）から、円錐の広がりの向きへ出す</summary>
        ConeVolume,

        /// <summary>球の中から、中心から外への向きへ出す</summary>
        Sphere,

        /// <summary>半球（z が 0 以上）の中から、中心から外への向きへ出す</summary>
        Hemisphere,

        /// <summary>箱（<see cref="ParticleShape.Scale"/> の大きさ）の中から +Z へ出す</summary>
        Box,

        /// <summary>箱の面から +Z へ出す</summary>
        BoxShell,

        /// <summary>XY 平面の円の中から、中心から外への向きへ出す</summary>
        Circle,
    }

    /// <summary>色の重ね方</summary>
    public enum ParticleBlend
    {
        /// <summary>透明度で混ぜる（SrcAlpha, OneMinusSrcAlpha）</summary>
        Alpha,

        /// <summary>足す（SrcAlpha, One）</summary>
        Additive,
    }

    /// <summary>グラデーションの色の決め方（Unity の GradientMode）</summary>
    public enum ParticleGradientMode
    {
        /// <summary>キーのあいだをまっすぐ混ぜる</summary>
        Blend,

        /// <summary>時刻以上で最初のキーの色（最後のキーより後は最後のキーの色）</summary>
        Fixed,
    }

    /// <summary>テクスチャの端の扱い</summary>
    public enum ParticleWrap
    {
        Repeat,
        Clamp,
    }

    /// <summary>最小と最大のあいだで粒ごとに一様に選ぶ値（同じなら決まった値）</summary>
    public readonly struct FloatRange
    {
        public FloatRange(float min, float max)
        {
            Min = min;
            Max = max;
        }

        public FloatRange(float value) : this(value, value)
        {
        }

        public float Min { get; }
        public float Max { get; }

        public bool Is(float value) => Min == value && Max == value;
    }

    /// <summary>
    /// 1 回にまとめて出す数（Unity の Burst）。輪の中の時刻 <see cref="Time"/> から <see cref="Interval"/> ごとに <see cref="Cycles"/> 回出す。
    /// 輪の長さより後になる回は出さない（Unity と同じ）
    /// </summary>
    public sealed class ParticleBurst
    {
        public ParticleBurst(float time, int minCount, int maxCount)
        {
            Time = time;
            MinCount = minCount;
            MaxCount = maxCount;
        }

        /// <summary>輪の中の時刻（秒）</summary>
        public float Time { get; set; }

        /// <summary>出す数は <see cref="MinCount"/> から <see cref="MaxCount"/> まで（両端を含む）の整数から一様に選ぶ</summary>
        public int MinCount { get; set; }

        public int MaxCount { get; set; }

        /// <summary>1 以上</summary>
        public int Cycles { get; set; } = 1;

        /// <summary>秒（0 より大きい）</summary>
        public float Interval { get; set; } = 0.01f;

        /// <summary>1 回ごとに出すかどうかを、この確率で決める（0～1）</summary>
        public float Probability { get; set; } = 1f;
    }

    /// <summary>
    /// 生まれる場所の形。形の空間で場所と向きを決め、<see cref="Position"/>・<see cref="Rotation"/>・<see cref="Scale"/> で出す物体の空間へ移す。
    /// 向きにも <see cref="Scale"/> を掛けてから長さを 1 にする（Unity で確かめた）
    /// </summary>
    public sealed class ParticleShape
    {
        public ParticleShape(ParticleShapeType type)
        {
            Type = type;
        }

        public ParticleShapeType Type { get; set; }

        /// <summary>m。円錐・球・半球・円</summary>
        public float Radius { get; set; } = 1f;

        /// <summary>
        /// 0 なら縁（面）だけ、1 なら中全体から出す（0～1）。円錐は面積の割合、球・半球・円は半径の割合（内側の半径が 半径 × (1 − 厚み)）
        /// </summary>
        public float RadiusThickness { get; set; } = 1f;

        /// <summary>円錐の広がりの角度（度、0～90）</summary>
        public float Angle { get; set; } = 25f;

        /// <summary>円錐の中から出すときの長さ（m）</summary>
        public float Length { get; set; } = 5f;

        public Vector3 Position { get; set; } = Vector3.Zero;
        public Quaternion Rotation { get; set; } = Quaternion.Identity;

        /// <summary>箱では箱の大きさ</summary>
        public Vector3 Scale { get; set; } = Vector3.One;
    }

    /// <summary>粒の一生のあいだの色（Unity の colorOverLifetime）。開始の色に掛ける</summary>
    public sealed class ParticleGradient
    {
        public ParticleGradientMode Mode { get; set; } = ParticleGradientMode.Blend;

        /// <summary>(時刻 0～1, 色)。色は Unity で見える値（ガンマ空間）の RGB</summary>
        public List<(float Time, Vector3 Color)> Colors { get; } = new List<(float, Vector3)>();

        /// <summary>(時刻 0～1, 透明度)</summary>
        public List<(float Time, float Alpha)> Alphas { get; } = new List<(float, float)>();
    }

    /// <summary>
    /// パーティクルを出すもの 1 つ（Unity の ParticleSystem と ParticleSystemRenderer）。ノードとその祖先が表示されたときに始めから再生し、
    /// 隠れると粒をすべて消して止める（Unity の Play On Awake と同じ。Play On Awake の切れたものは書き出さない）
    /// </summary>
    public sealed class ParticleSystemDef
    {
        public ParticleSystemDef(string name, int node)
        {
            Name = name;
            Node = node;
        }

        public string Name { get; set; }

        /// <summary>ParticleSystem を持つノード</summary>
        public int Node { get; set; }

        /// <summary>1 回の輪の長さ（秒、0 より大きい）</summary>
        public float Duration { get; set; } = 5f;

        public bool Loop { get; set; } = true;

        /// <summary>再生を始めてから出し始めるまで（秒）。輪ごとではなく最初の 1 回だけ</summary>
        public float StartDelay { get; set; }

        /// <summary>粒の一生（秒、0 より大きい）</summary>
        public FloatRange Lifetime { get; set; } = new FloatRange(5f);

        /// <summary>生まれたときの速さ（m/秒）</summary>
        public FloatRange Speed { get; set; } = new FloatRange(5f);

        /// <summary>粒の大きさ（m、0 以上）</summary>
        public FloatRange Size { get; set; } = new FloatRange(1f);

        /// <summary>開始の色。2 つのあいだを粒ごとに 1 つの乱数で混ぜる。色はガンマ空間の RGBA（0～1）</summary>
        public Vector4 ColorMin { get; set; } = Vector4.One;

        public Vector4 ColorMax { get; set; } = Vector4.One;

        /// <summary>重力の倍率（1 で 9.81 m/秒² 下へ）</summary>
        public float Gravity { get; set; }

        public ParticleSpace Space { get; set; } = ParticleSpace.Local;

        /// <summary>再生の速さの倍率（0 より大きい）</summary>
        public float SimulationSpeed { get; set; } = 1f;

        public ParticleScaling Scaling { get; set; } = ParticleScaling.Local;

        /// <summary>同時にある粒の数の上限。これを超えて生まれる粒は出さない</summary>
        public int MaxParticles { get; set; } = 1000;

        /// <summary>1 秒に出す数（0 以上）</summary>
        public float Rate { get; set; } = 10f;

        public List<ParticleBurst> Bursts { get; } = new List<ParticleBurst>();

        /// <summary>null なら出す物体の原点から +Z へ出す</summary>
        public ParticleShape? Shape { get; set; }

        /// <summary>null なら色は変えない</summary>
        public ParticleGradient? ColorOverLifetime { get; set; }

        /// <summary>
        /// 粒の一生のあいだの大きさの倍率（Unity の sizeOverLifetime。倍率を掛け込んだ曲線）。(時刻 0～1, 値, 入りの傾き, 出の傾き) の 4 つ組の並び。null なら変えない
        /// </summary>
        public float[]? SizeOverLifetime { get; set; }

        /// <summary>貼る画像（<see cref="Avatar.Images"/> の番号）。-1 なら白</summary>
        public int Image { get; set; } = -1;

        public ParticleWrap Wrap { get; set; } = ParticleWrap.Repeat;

        public ParticleBlend Blend { get; set; } = ParticleBlend.Alpha;

        /// <summary>粒の色と画像に掛ける色（ガンマ空間の RGBA。0 以上で、1 を超えてもよい）</summary>
        public Vector4 Tint { get; set; } = Vector4.One;
    }
}
