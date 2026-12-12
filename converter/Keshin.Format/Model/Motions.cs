using System;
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

        /// <summary>motions.json に書ける状態の名前（手の形 <c>hand.*</c> と寝姿勢 <c>pose.*</c> は別に <see cref="IsName"/> で受ける）</summary>
        public static readonly IReadOnlyList<string> Names = new[] { "idle", "walk", "run", "crouchIdle", "crouchWalk", "jump", "fall", "sit", "fly" };

        /// <summary>ジェスチャーごとの手の形の名前の頭。後ろに 0～7 を付ける</summary>
        public const string HandLeft = "hand.left.";

        public const string HandRight = "hand.right.";

        /// <summary>寝姿勢の名前の頭。後ろに 1～255 を付ける</summary>
        public const string Pose = "pose.";

        /// <summary>状態の名前、<c>hand.left.0</c>～<c>hand.left.7</c>、<c>hand.right.0</c>～<c>hand.right.7</c>、<c>pose.1</c>～<c>pose.255</c></summary>
        public static bool IsName(string name)
        {
            foreach (var n in Names) if (n == name) return true;
            return HandOf(name) != null || PoseValue(name) > 0;
        }

        /// <summary>手の形の名前なら (左手か, ジェスチャーの番号)。違えば null</summary>
        public static (bool Left, int Gesture)? HandOf(string name)
        {
            var left = name.StartsWith(HandLeft, StringComparison.Ordinal);
            if (!left && !name.StartsWith(HandRight, StringComparison.Ordinal)) return null;
            var g = Number(name.Substring(left ? HandLeft.Length : HandRight.Length), 0, 7);
            return g < 0 ? ((bool, int)?)null : (left, g);
        }

        /// <summary>寝姿勢の名前ならその値（1～255）。違えば -1</summary>
        public static int PoseValue(string name) => name.StartsWith(Pose, StringComparison.Ordinal) ? Number(name.Substring(Pose.Length), 1, 255) : -1;

        /// <summary>先頭に 0 の無い 10 進の整数で min～max なら値、違えば -1</summary>
        private static int Number(string s, int min, int max)
        {
            if (s.Length == 0 || s.Length > 3 || (s.Length > 1 && s[0] == '0')) return -1;
            var v = 0;
            foreach (var c in s)
            {
                if (c < '0' || c > '9') return -1;
                v = v * 10 + (c - '0');
            }
            return v >= min && v <= max ? v : -1;
        }

        /// <summary>手の形に書ける骨（その手の指の 15 本）</summary>
        public static bool IsFingerOf(HumanBone bone, bool left) =>
            left ? bone >= HumanBone.LeftThumbMetacarpal && bone <= HumanBone.LeftLittleDistal : bone >= HumanBone.RightThumbMetacarpal && bone <= HumanBone.RightLittleDistal;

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

        /// <summary>状態の名前・手の形・寝姿勢の名前（<see cref="MotionSet.IsName"/>）</summary>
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
