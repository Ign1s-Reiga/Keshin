package net.reiga7953.keshin.model

import net.reiga7953.keshin.humanoid.HumanBone

/**
 * 体を動かす Humanoid のモーション 1 つ（設計書「モーション」）。角度は、T ポーズを基準にした親の骨に対する回転（度）。
 * ギミックのアニメーターの状態で流す [Motion] とは別のもの。
 *
 * - [cycle] のもの: キーの時刻は足の運びの 1 周期を 0〜1 とした位相。ずっと繰り返す
 * - そうでないもの: キーの時刻は秒。[loop] なら [length] 秒ごとに繰り返し、そうでなければ最後のキーで止まる
 *
 * キーの間は Catmull-Rom（キーの間隔がそろっていなくてもよい形）でなめらかにつなぐ。
 * 繰り返すものは、最後のキーと次の周期の最初のキーもつなぐ。キーが 1 つなら止まった姿勢。
 */
class BodyMotion(
    val name: String,
    val cycle: Boolean,
    /** cycle のもの: バニラの脚の振り 1 周期のあいだに進む周期の数 */
    val cadence: Float,
    /** cycle でないものの長さ（秒） */
    val length: Float,
    val loop: Boolean,
    val keys: FloatArray,
    /** [HumanBone] の番号ごとの角度（x, y, z をキーの数だけ並べる）。書かれていない骨は null（T ポーズのまま） */
    val bones: Array<FloatArray?>,
    /** 腰の位置のずれ（脚の長さ＝T ポーズでの股関節の高さを 1 とする。x, y, z をキーの数だけ並べる）。無ければ null */
    val hips: FloatArray?,
) {
    private val wraps = cycle || loop

    /** 1 周期の長さ。cycle のものは 1、そうでないものは秒 */
    val period: Float get() = if (cycle) 1f else length

    /** 骨 [bone] の、時刻 [time] での角度（度）を [out] に入れる。書かれていない骨なら false */
    fun sampleBone(bone: HumanBone, time: Float, out: FloatArray): Boolean {
        val v = bones[bone.ordinal] ?: return false
        sample(v, time, out)
        return true
    }

    /** 時刻 [time] での腰のずれを [out] に入れる。書かれていなければ false */
    fun sampleHips(time: Float, out: FloatArray): Boolean {
        val v = hips ?: return false
        sample(v, time, out)
        return true
    }

    private fun sample(v: FloatArray, time: Float, out: FloatArray) {
        val n = keys.size
        if (n == 1) {
            out[0] = v[0]; out[1] = v[1]; out[2] = v[2]
            return
        }
        val t: Float
        val i: Int
        if (wraps) {
            val p = period
            t = ((time % p) + p) % p
            // 最初のキーより前は、前の周期の最後のキーからの区間
            i = if (t < keys[0]) -1 else lastAtOrBefore(t)
        } else {
            t = time.coerceIn(keys[0], keys[n - 1])
            i = minOf(lastAtOrBefore(t), n - 2)
        }
        val t1 = keyTime(i)
        val h = keyTime(i + 1) - t1
        val s = if (h <= 0f) 0f else ((t - t1) / h).coerceIn(0f, 1f)
        val s2 = s * s
        val s3 = s2 * s
        val h00 = 2f * s3 - 3f * s2 + 1f
        val h10 = s3 - 2f * s2 + s
        val h01 = -2f * s3 + 3f * s2
        val h11 = s3 - s2
        for (c in 0 until 3) {
            out[c] = h00 * value(v, i, c) + h10 * h * tangent(v, i, c) + h01 * value(v, i + 1, c) + h11 * h * tangent(v, i + 1, c)
        }
    }

    /** 時刻が [t] 以下の最後のキー（最初のキー以上であること） */
    private fun lastAtOrBefore(t: Float): Int {
        var lo = 0
        var hi = keys.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (keys[mid] <= t) lo = mid else hi = mid - 1
        }
        return lo
    }

    /** 通し番号 [j] のキーの時刻。繰り返すものは前後の周期の番号も受け、繰り返さないものは端のキーで止める */
    private fun keyTime(j: Int): Float {
        val n = keys.size
        if (!wraps) return keys[j.coerceIn(0, n - 1)]
        return keys[Math.floorMod(j, n)] + Math.floorDiv(j, n) * period
    }

    private fun value(v: FloatArray, j: Int, c: Int): Float {
        val n = keys.size
        val k = if (wraps) Math.floorMod(j, n) else j.coerceIn(0, n - 1)
        return v[k * 3 + c]
    }

    /** キー [j] での傾き（時刻あたり）。両隣のキーから出す。繰り返さないものの端では片側だけから出る */
    private fun tangent(v: FloatArray, j: Int, c: Int): Float {
        val dt = keyTime(j + 1) - keyTime(j - 1)
        return if (dt <= 0f) 0f else (value(v, j + 1, c) - value(v, j - 1, c)) / dt
    }
}
