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

        /** 書ける状態の名前 */
        val NAMES = listOf("idle", "walk", "run", "crouchIdle", "crouchWalk", "jump", "fall", "sit", "fly")

        /** 足の運びの時計で進める状態（1 周期は frames ÷ fps 秒） */
        val CYCLES = setOf("walk", "run", "crouchWalk")

        val EMPTY = AvatarMotions(30, emptyList())
    }
}

/** 状態 1 つぶんのモーション。i 番のフレームは i ÷ fps 秒 */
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
