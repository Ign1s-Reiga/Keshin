package net.reiga7953.keshin.stamp

/**
 * スタンプの出方（設計書「スタンプ」）。t は出してからの秒。
 * [POP] 秒で 0 から 1.15 倍まで膨らんで 1 倍に戻り、[DURATION] 秒かけて [RISE] だけゆっくり浮き上がり、最後の [FADE] 秒で消える
 */
object StampMotion {
    /** 出ている長さ（秒） */
    const val DURATION = 3.0f

    /** 膨らむ長さ（秒） */
    const val POP = 0.25f

    /** 消えていく長さ（秒） */
    const val FADE = 0.5f

    /** 浮き上がる高さ（m。体の大きさを掛ける） */
    const val RISE = 0.2f

    /** 膨らみきったときの大きさの倍率 */
    const val OVERSHOOT = 1.15f

    fun visible(t: Float): Boolean = t >= 0f && t < DURATION

    /** 大きさの倍率 */
    fun scale(t: Float): Float {
        val grow = POP * 0.6f
        return when {
            t <= 0f -> 0f
            t < grow -> OVERSHOOT * (t / grow)
            t < POP -> OVERSHOOT - (OVERSHOOT - 1f) * ((t - grow) / (POP - grow))
            else -> 1f
        }
    }

    /** 浮き上がった高さ（m、体の大きさを掛ける前）。はじめは速く、だんだん止まる */
    fun lift(t: Float): Float {
        val x = (t / DURATION).coerceIn(0f, 1f)
        return RISE * (1f - (1f - x) * (1f - x))
    }

    /** 不透明度 */
    fun alpha(t: Float): Float = when {
        t < DURATION - FADE -> 1f
        t >= DURATION -> 0f
        else -> (DURATION - t) / FADE
    }
}
