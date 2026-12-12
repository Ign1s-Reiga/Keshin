package net.reiga7953.keshin.model

import net.reiga7953.keshin.humanoid.HumanBone

/**
 * アバター自身のモーション（`motions.json`、設計書「motions.json」）。Unity でアバターに当てて取り出した、Humanoid の骨のローカルの姿勢。
 * T ポーズを基準にした形へは、アバターの骨の補正が決まってから直す（anim の AvatarMotionTrack）。
 */
class AvatarMotions(
    /** 1 秒あたりのフレームの数 */
    val fps: Int,
    val motions: List<AvatarMotion>,
) {
    operator fun get(name: String): AvatarMotion? = motions.firstOrNull { it.name == name }

    companion object {
        const val MIN_FPS = 10
        const val MAX_FPS = 60

        /** 腰の位置の各成分の上限（m） */
        const val MAX_HIPS = 1000f

        /** 書ける状態の名前（手の形 `hand.*` と寝姿勢 `pose.*` は別に [isName] で受ける） */
        val NAMES = listOf("idle", "walk", "run", "crouchIdle", "crouchWalk", "jump", "fall", "sit", "fly")

        /** 足の運びの時計で進める状態（1 周期は frames ÷ fps 秒） */
        val CYCLES = setOf("walk", "run", "crouchWalk")

        /** ジェスチャーごとの手の形の名前の頭。後ろに 0〜7 を付ける */
        const val HAND_LEFT = "hand.left."
        const val HAND_RIGHT = "hand.right."

        /** 寝姿勢の名前の頭。後ろに 1〜255 を付ける */
        const val POSE = "pose."

        /** 状態の名前、`hand.left.0`〜`hand.left.7`、`hand.right.0`〜`hand.right.7`、`pose.1`〜`pose.255` */
        fun isName(name: String): Boolean = name in NAMES || handOf(name) != null || poseValue(name) > 0

        /** 手の形の名前なら（左手か, ジェスチャーの番号）。違えば null */
        fun handOf(name: String): Pair<Boolean, Int>? {
            val left = name.startsWith(HAND_LEFT)
            if (!left && !name.startsWith(HAND_RIGHT)) return null
            val g = number(name.substring(if (left) HAND_LEFT.length else HAND_RIGHT.length), 0..7)
            return if (g < 0) null else left to g
        }

        /** 寝姿勢の名前ならその値（1〜255）。違えば -1 */
        fun poseValue(name: String): Int = if (name.startsWith(POSE)) number(name.substring(POSE.length), 1..255) else -1

        /** 先頭に 0 の無い 10 進の整数で range の中なら値、違えば -1 */
        private fun number(s: String, range: IntRange): Int {
            if (s.isEmpty() || s.length > 3 || (s.length > 1 && s[0] == '0') || s.any { it !in '0'..'9' }) return -1
            val v = s.toInt()
            return if (v in range) v else -1
        }

        /** 手の形に書ける骨（その手の指の 15 本） */
        fun isFingerOf(bone: HumanBone, left: Boolean): Boolean =
            if (left) bone.ordinal in HumanBone.LEFT_THUMB_METACARPAL.ordinal..HumanBone.LEFT_LITTLE_DISTAL.ordinal
            else bone.ordinal in HumanBone.RIGHT_THUMB_METACARPAL.ordinal..HumanBone.RIGHT_LITTLE_DISTAL.ordinal

        val EMPTY = AvatarMotions(30, emptyList())
    }
}

/** モーション 1 つ（状態・手の形・寝姿勢）。i 番のフレームは i ÷ fps 秒 */
class AvatarMotion(
    val name: String,
    val frames: Int,
    /** cycle でないものを繰り返すか（cycle のものは偽） */
    val loop: Boolean,
    /** [HumanBone] の番号ごとのローカルの回転（x, y, z, w をフレームの数だけ、またはずっと同じなら 1 つ）。書かれていない骨は null（初期姿勢のまま） */
    val rotations: Array<FloatArray?>,
    /** hips の骨のノードのローカルの位置（x, y, z をフレームの数だけか 1 つ。m）。無ければ null（初期姿勢のまま） */
    val hips: FloatArray?,
) {
    val cycle: Boolean get() = name in AvatarMotions.CYCLES
}
