package net.reiga7953.keshin.gimmick

import net.reiga7953.keshin.math.Quat
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** Unity と同じエルミート補間で曲線を評価する。 */
object Curves {

    /** keys は (時刻, 値, 入り傾き, 出傾き) の並び。 */
    fun evaluate(keys: FloatArray, time: Float): Float {
        val n = keys.size / 4
        if (n == 0) return 0f
        if (n == 1 || time <= keys[0]) return keys[1]
        val last = (n - 1) * 4
        if (time >= keys[last]) return keys[last + 1]
        // 二分探索で time を含む区間を探す
        var lo = 0
        var hi = n - 1
        while (hi - lo > 1) {
            val mid = (lo + hi) ushr 1
            if (keys[mid * 4] <= time) lo = mid else hi = mid
        }
        val t0 = keys[lo * 4]; val v0 = keys[lo * 4 + 1]; val out0 = keys[lo * 4 + 3]
        val t1 = keys[hi * 4]; val v1 = keys[hi * 4 + 1]; val in1 = keys[hi * 4 + 2]
        val dt = t1 - t0
        if (dt <= 0f) return v1
        if (out0.isInfinite() || in1.isInfinite()) return v0 // 段差
        val s = (time - t0) / dt
        val s2 = s * s
        val s3 = s2 * s
        val h00 = 2 * s3 - 3 * s2 + 1
        val h10 = s3 - 2 * s2 + s
        val h01 = -2 * s3 + 3 * s2
        val h11 = s3 - s2
        return h00 * v0 + h10 * out0 * dt + h01 * v1 + h11 * in1 * dt
    }
}

/**
 * Unity のオイラー角とクォータニオンの変換。回転の順序は Unity と同じ（Z → X → Y）。
 *
 * `.keshin` のオイラー角の曲線は、書き出すときに右手系へ直してある（y と z の符号を反転）。
 * 右手系に直した値に同じ順序の式を使えば、右手系の回転になるので、ここでは向きの変換をしない。
 */
object UnitySpace {
    private const val DEG = (Math.PI / 180.0).toFloat()

    /** Unity のオイラー角（度）。回転の順序は Z → X → Y。 */
    fun eulerToQuat(xDeg: Float, yDeg: Float, zDeg: Float): Quat {
        val qx = Quat(sin(xDeg * DEG / 2), 0f, 0f, cos(xDeg * DEG / 2))
        val qy = Quat(0f, sin(yDeg * DEG / 2), 0f, cos(yDeg * DEG / 2))
        val qz = Quat(0f, 0f, sin(zDeg * DEG / 2), cos(zDeg * DEG / 2))
        return (qy * qx * qz).normalized()
    }

    fun quatToEuler(q: Quat): FloatArray {
        val (x, y, z, w) = q
        val m12 = 2 * (y * z - w * x)
        val m10 = 2 * (x * y + w * z)
        val m11 = 1 - 2 * (x * x + z * z)
        val m02 = 2 * (x * z + w * y)
        val m22 = 1 - 2 * (x * x + y * y)
        val a = asin((-m12).coerceIn(-1f, 1f))
        val b = atan2(m02, m22)
        val c = atan2(m10, m11)
        return floatArrayOf(a / DEG, b / DEG, c / DEG)
    }
}
