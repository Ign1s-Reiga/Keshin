package net.reiga7953.keshin.pen

/** ペンと消しゴムの決まり（設計書「追加アイテムとレシピ」）。長さはどれも m で、使う人の体の大きさを掛ける */
object PenRules {
    /** 目から線を描く点までの距離 */
    const val DISTANCE = 1.5

    /** 線の太さ */
    const val WIDTH = 0.015f

    /** 消しゴムが消す範囲の半径 */
    const val ERASER_RADIUS = 0.1

    /** 点を打つ間隔の下限 */
    const val MIN_STEP = 0.01

    /** 消しゴムの点を送る間隔の下限 */
    const val ERASER_STEP = 0.03

    /** 染めていないペンの色（RGB） */
    const val DEFAULT_COLOR = 0xFF60B0

    /** 1 本の線の点の数の上限。超えたら、続きを新しい線にする */
    const val MAX_POINTS_PER_STROKE = 2048

    /** 1 回に送る点の数の上限（クライアント → サーバー） */
    const val MAX_POINTS_PER_PACKET = 128

    /** 1 回に送る消しゴムの点の数の上限 */
    const val MAX_ERASER_POINTS_PER_PACKET = 32

    /** クライアントが 1 tick に打つ点の数の上限 */
    const val CLIENT_POINTS_PER_TICK = 32

    /** サーバーが 1 人から受ける点の速さ（1 tick あたり）と、まとめて受けられる数 */
    const val SERVER_POINTS_PER_TICK = 40
    const val SERVER_POINTS_BURST = 400

    /** 1 つのディメンションの点の数の上限 */
    const val MAX_POINTS_PER_DIMENSION = 200_000

    /** サーバーが受ける点の、目からの距離の上限 */
    fun reach(scale: Double): Double = 4.0 + 3.0 * DISTANCE * scale
}
