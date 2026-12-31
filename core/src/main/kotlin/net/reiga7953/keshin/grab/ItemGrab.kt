package net.reiga7953.keshin.grab

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * 落ちているアイテムを掴んで動かす・投げる・拾うときの決まり（設計書「物理アイテム掴み」）。
 * 長さは m（ブロック）、速さは 1 tick に進む m
 */
object ItemGrab {
    /** 掴める距離（カメラから。揺れものと同じ） */
    const val REACH = 10.0

    /** 画面の真ん中から伸ばした線が当たったことにする、アイテムの箱の外への広がり（アイテムは小さいので少し当てやすくする） */
    const val PICK_MARGIN = 0.1

    /** カメラから掴んだアイテムまでの奥行きの範囲と、ホイール 1 目盛りで変える量 */
    const val MIN_DEPTH = 0.75
    const val MAX_DEPTH = 10.0
    const val WHEEL_STEP = 0.5

    /** 目標へ寄せる速さ（1 tick に、残りの距離のこの割合だけ進む）と、寄せる速さ・投げる速さの上限 */
    const val PULL_GAIN = 0.5
    const val MAX_SPEED = 1.5

    /** 投げる速さを求めるのに使う、離す前の目標の数（1 tick に 1 つ）。求めた速さがこれより遅ければ投げずにその場で落とす */
    const val THROW_SAMPLES = 3
    const val MIN_THROW_SPEED = 0.05

    /** 投げたアイテムを拾えるようになるまでの tick（バニラで Q を押して捨てたときと同じ） */
    const val THROW_PICKUP_DELAY = 40

    /** 掴んでいる人の目からアイテムがこれより離れたら離す。掴み始めるときも、これより遠いアイテムは断る */
    const val MAX_HOLD_DISTANCE = 16.0

    /** サーバーが受ける目標の、目からの距離の上限（三人称のカメラの離れ方と、奥行きの上限を足したもの） */
    const val MAX_TARGET_DISTANCE = 14.0

    /** 右クリックで拾おうとしてから、これだけ経ってもまだ残っていれば（持ち物がいっぱいなど）あきらめて離す */
    const val PULL_GIVE_UP_TICKS = 40

    /**
     * 線（起点 [ox] [oy] [oz]、向き [dx] [dy] [dz] は長さ 1）が箱に入るまでの距離。[maxDistance] までに当たらなければ null。
     * 起点が箱の中にあれば 0
     */
    fun rayBox(
        ox: Double, oy: Double, oz: Double, dx: Double, dy: Double, dz: Double,
        minX: Double, minY: Double, minZ: Double, maxX: Double, maxY: Double, maxZ: Double, maxDistance: Double,
    ): Double? {
        var near = 0.0
        var far = maxDistance
        val o = doubleArrayOf(ox, oy, oz)
        val d = doubleArrayOf(dx, dy, dz)
        val lo = doubleArrayOf(minX, minY, minZ)
        val hi = doubleArrayOf(maxX, maxY, maxZ)
        for (i in 0 until 3) {
            if (d[i] == 0.0) {
                // この軸に平行な線は、起点がこの軸の幅の中になければ当たらない
                if (o[i] < lo[i] || o[i] > hi[i]) return null
                continue
            }
            var t0 = (lo[i] - o[i]) / d[i]
            var t1 = (hi[i] - o[i]) / d[i]
            if (t0 > t1) t0 = t1.also { t1 = t0 }
            near = max(near, t0)
            far = min(far, t1)
            if (near > far) return null
        }
        return near
    }

    /** 今の位置から目標へ寄せる、この tick の速さを [out] に入れる。長さは [MAX_SPEED] まで */
    fun pull(px: Double, py: Double, pz: Double, tx: Double, ty: Double, tz: Double, out: DoubleArray) {
        out[0] = (tx - px) * PULL_GAIN
        out[1] = (ty - py) * PULL_GAIN
        out[2] = (tz - pz) * PULL_GAIN
        cap(out, MAX_SPEED)
    }

    /** 投げる速さ。長さを [MAX_SPEED] までに縮め、[MIN_THROW_SPEED] より遅ければ 0 にして [out] に入れる。投げるなら true */
    fun throwVelocity(vx: Double, vy: Double, vz: Double, out: DoubleArray): Boolean {
        out[0] = if (vx.isFinite()) vx else 0.0
        out[1] = if (vy.isFinite()) vy else 0.0
        out[2] = if (vz.isFinite()) vz else 0.0
        cap(out, MAX_SPEED)
        if (length(out) >= MIN_THROW_SPEED) return true
        out.fill(0.0)
        return false
    }

    /** ホイールを [notches] 目盛り回したあとの奥行き（上へ回すと遠ざける。タッチパッドでは目盛りの途中の値も来る） */
    fun depthAfterWheel(depth: Double, notches: Double): Double = (depth + notches * WHEEL_STEP).coerceIn(MIN_DEPTH, MAX_DEPTH)

    /** 目標を、目から [MAX_TARGET_DISTANCE] 以内に縮めて [out] に入れる */
    fun clampTarget(ex: Double, ey: Double, ez: Double, tx: Double, ty: Double, tz: Double, out: DoubleArray) {
        out[0] = tx - ex
        out[1] = ty - ey
        out[2] = tz - ez
        cap(out, MAX_TARGET_DISTANCE)
        out[0] += ex
        out[1] += ey
        out[2] += ez
    }

    private fun length(v: DoubleArray): Double = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])

    private fun cap(v: DoubleArray, limit: Double) {
        val l = length(v)
        if (l <= limit) return
        val s = limit / l
        v[0] *= s
        v[1] *= s
        v[2] *= s
    }

    /** 掴んでいる目標の位置を tick ごとに覚えておき、離したときの投げる速さを求める */
    class ThrowTracker {
        private val points = Array(THROW_SAMPLES) { DoubleArray(3) }
        private var count = 0
        private var next = 0

        fun clear() {
            count = 0
            next = 0
        }

        fun add(x: Double, y: Double, z: Double) {
            val p = points[next]
            p[0] = x
            p[1] = y
            p[2] = z
            next = (next + 1) % THROW_SAMPLES
            count = min(count + 1, THROW_SAMPLES)
        }

        /**
         * 覚えている中でいちばん古い位置から新しい位置までの、1 tick あたりの動きを [out] に入れる（[throwVelocity] と同じく縮めて、遅ければ 0）。
         * 投げるなら true
         */
        fun velocity(out: DoubleArray): Boolean {
            if (count < 2) {
                out.fill(0.0)
                return false
            }
            val newest = points[(next - 1 + THROW_SAMPLES) % THROW_SAMPLES]
            val oldest = points[(next - count + THROW_SAMPLES) % THROW_SAMPLES]
            val ticks = (count - 1).toDouble()
            return throwVelocity((newest[0] - oldest[0]) / ticks, (newest[1] - oldest[1]) / ticks, (newest[2] - oldest[2]) / ticks, out)
        }
    }
}
