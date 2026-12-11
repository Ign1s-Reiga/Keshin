using System.Collections.Generic;
using System.Numerics;

namespace Keshin.Format.Model
{
    /// <summary>
    /// アバター自身のモーション（設計書「motions.json」）。Unity でアバターに Humanoid のモーションを当て、
    /// 決まった間隔で Humanoid の骨のローカルの姿勢を取り出したもの。T ポーズを基準にした形へは Mod が読むときに直す。
    /// </summary>
    public sealed class MotionSet
    {
        public const int MinFps = 10;
        public const int MaxFps = 60;

        /// <summary>hips の位置の各成分の上限（m）</summary>
        public const float MaxHips = 1000f;

        /// <summary>motions.json に書ける状態の名前</summary>
        public static readonly IReadOnlyList<string> Names = new[] { "idle", "walk", "run", "crouchIdle", "crouchWalk", "jump", "fall", "sit", "fly" };

        public static bool IsName(string name)
        {
            foreach (var n in Names) if (n == name) return true;
            return false;
        }

        /// <summary>足の運びの時計で進める状態（1 周期は frames ÷ fps 秒）</summary>
        public static bool IsCycle(string name) => name == "walk" || name == "run" || name == "crouchWalk";

        /// <summary>1 秒あたりのフレームの数</summary>
        public int Fps { get; set; } = 30;

        public List<AvatarMotion> Motions { get; } = new List<AvatarMotion>();

        public bool IsEmpty => Motions.Count == 0;
    }

    /// <summary>状態 1 つぶんのモーション。i 番のフレームは i ÷ fps 秒</summary>
    public sealed class AvatarMotion
    {
        public AvatarMotion(string name, int frames)
        {
            Name = name;
            Frames = frames;
        }

        /// <summary>状態の名前（<see cref="MotionSet.Names"/>）</summary>
        public string Name { get; set; }

        public int Frames { get; set; }

        /// <summary>cycle でないものを繰り返すか。cycle のもの（<see cref="MotionSet.IsCycle"/>）では使わない</summary>
        public bool Loop { get; set; }

        /// <summary>骨ごとのローカルの回転。Frames 個、またはずっと同じなら 1 個。書かない骨は初期姿勢のまま</summary>
        public Dictionary<HumanBone, Quaternion[]> Rotations { get; } = new Dictionary<HumanBone, Quaternion[]>();

        /// <summary>hips の骨のノードのローカルの位置（m）。Frames 個か 1 個。null なら初期姿勢のまま</summary>
        public Vector3[]? Hips { get; set; }
    }
}
