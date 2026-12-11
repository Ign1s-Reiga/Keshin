using System;
using System.Collections.Generic;

namespace Keshin.Format.Model
{
    /// <summary>
    /// Humanoid の骨。名前は VRM 1.0 と同じ（manifest.json の humanoid のキー）。並びは Kotlin 側と同じにし、足すときは後ろに足す。
    /// 目・顎・指は 2026-12-12 に足した（どれも無くてよい）
    /// </summary>
    public enum HumanBone
    {
        Hips, Spine, Chest, UpperChest, Neck, Head,
        LeftShoulder, LeftUpperArm, LeftLowerArm, LeftHand,
        RightShoulder, RightUpperArm, RightLowerArm, RightHand,
        LeftUpperLeg, LeftLowerLeg, LeftFoot, LeftToes,
        RightUpperLeg, RightLowerLeg, RightFoot, RightToes,
        LeftEye, RightEye, Jaw,
        LeftThumbMetacarpal, LeftThumbProximal, LeftThumbDistal,
        LeftIndexProximal, LeftIndexIntermediate, LeftIndexDistal,
        LeftMiddleProximal, LeftMiddleIntermediate, LeftMiddleDistal,
        LeftRingProximal, LeftRingIntermediate, LeftRingDistal,
        LeftLittleProximal, LeftLittleIntermediate, LeftLittleDistal,
        RightThumbMetacarpal, RightThumbProximal, RightThumbDistal,
        RightIndexProximal, RightIndexIntermediate, RightIndexDistal,
        RightMiddleProximal, RightMiddleIntermediate, RightMiddleDistal,
        RightRingProximal, RightRingIntermediate, RightRingDistal,
        RightLittleProximal, RightLittleIntermediate, RightLittleDistal,
    }

    public static class HumanBones
    {
        /// <summary>manifest.json に必ず書く骨</summary>
        public static readonly IReadOnlyList<HumanBone> Required = new[]
        {
            HumanBone.Hips, HumanBone.Spine, HumanBone.Head,
            HumanBone.LeftUpperArm, HumanBone.LeftLowerArm, HumanBone.LeftHand,
            HumanBone.RightUpperArm, HumanBone.RightLowerArm, HumanBone.RightHand,
            HumanBone.LeftUpperLeg, HumanBone.LeftLowerLeg, HumanBone.LeftFoot,
            HumanBone.RightUpperLeg, HumanBone.RightLowerLeg, HumanBone.RightFoot,
        };

        /// <summary>`upperChest` のような JSON での名前</summary>
        public static string JsonName(this HumanBone bone)
        {
            var s = bone.ToString();
            return char.ToLowerInvariant(s[0]) + s.Substring(1);
        }

        /// <summary>JSON での名前から骨を引く。知らない名前なら false</summary>
        public static bool TryParse(string jsonName, out HumanBone bone)
        {
            foreach (HumanBone b in Enum.GetValues(typeof(HumanBone)))
            {
                if (b.JsonName() == jsonName)
                {
                    bone = b;
                    return true;
                }
            }
            bone = default;
            return false;
        }
    }
}
