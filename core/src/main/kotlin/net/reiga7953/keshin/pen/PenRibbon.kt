package net.reiga7953.keshin.pen

import kotlin.math.sqrt

/**
 * 線を、カメラのほうを向いた帯の四角形にする。四角形は 1 つに 4 頂点で、頂点ごとに x・y・z（カメラからの位置）と
 * v（帯の幅の向きのテクスチャの位置。片側が 0、反対側が 1）の 4 つを持つ。頂点はカメラから見て反時計回り。
 * 点が 1 つだけの線は、カメラのほうを向いた正方形にする
 */
object PenRibbon {
    const val FLOATS_PER_VERTEX = 4

    /** 頂点を詰めていく入れ物 */
    class Buffer {
        var data = FloatArray(256)
            private set
        var size = 0
            private set

        val vertices: Int get() = size / FLOATS_PER_VERTEX

        fun clear() {
            size = 0
        }

        fun put(x: Double, y: Double, z: Double, v: Float) {
            if (size + FLOATS_PER_VERTEX > data.size) data = data.copyOf(data.size * 2)
            data[size++] = x.toFloat(); data[size++] = y.toFloat(); data[size++] = z.toFloat(); data[size++] = v
        }
    }

    /** [stroke] の帯を [out] に足す。カメラの位置は ([cx], [cy], [cz]) */
    fun build(stroke: PenStroke, cx: Double, cy: Double, cz: Double, out: Buffer) {
        val n = stroke.count
        if (n == 0) return
        val hw = stroke.width / 2.0
        val bx = stroke.x - cx
        val by = stroke.y - cy
        val bz = stroke.z - cz
        fun px(i: Int) = bx + stroke.dx(i)
        fun py(i: Int) = by + stroke.dy(i)
        fun pz(i: Int) = bz + stroke.dz(i)
        if (n == 1) return dot(px(0), py(0), pz(0), hw, out)
        // 点ごとの横の向き（前後の点を結ぶ向きと、カメラへの向きに直角）
        val side = DoubleArray(n * 3)
        var sx = 0.0; var sy = 0.0; var sz = 0.0
        var have = false
        for (i in 0 until n) {
            val a = maxOf(i - 1, 0)
            val b = minOf(i + 1, n - 1)
            val tx = px(b) - px(a); val ty = py(b) - py(a); val tz = pz(b) - pz(a)
            // 横 = 向き × カメラへの向き（カメラへの向きは −点）
            val ox = py(i) * tz - pz(i) * ty
            val oy = pz(i) * tx - px(i) * tz
            val oz = px(i) * ty - py(i) * tx
            val len = sqrt(ox * ox + oy * oy + oz * oz)
            if (len > 1e-12) {
                sx = ox / len * hw; sy = oy / len * hw; sz = oz / len * hw
                have = true
            }
            side[i * 3] = sx; side[i * 3 + 1] = sy; side[i * 3 + 2] = sz
        }
        // 初めのほうの横の向きが決まらなかった点は、決まった最初の向きにそろえる
        if (!have) return dot(px(0), py(0), pz(0), hw, out)
        val first = (0 until n).first { side[it * 3] != 0.0 || side[it * 3 + 1] != 0.0 || side[it * 3 + 2] != 0.0 }
        for (i in 0 until first) for (k in 0..2) side[i * 3 + k] = side[first * 3 + k]
        for (i in 0 until n - 1) {
            val j = i + 1
            out.put(px(i) - side[i * 3], py(i) - side[i * 3 + 1], pz(i) - side[i * 3 + 2], 0f)
            out.put(px(i) + side[i * 3], py(i) + side[i * 3 + 1], pz(i) + side[i * 3 + 2], 1f)
            out.put(px(j) + side[j * 3], py(j) + side[j * 3 + 1], pz(j) + side[j * 3 + 2], 1f)
            out.put(px(j) - side[j * 3], py(j) - side[j * 3 + 1], pz(j) - side[j * 3 + 2], 0f)
        }
    }

    /** カメラのほうを向いた、1 辺 2 × [hw] の正方形 */
    private fun dot(x: Double, y: Double, z: Double, hw: Double, out: Buffer) {
        val d = sqrt(x * x + y * y + z * z)
        if (d < 1e-9) return
        // カメラへの向き f = −点。横 r = 上 × f、上 u = f × r
        val fx = -x / d; val fy = -y / d; val fz = -z / d
        var rx = fz; var ry = 0.0; var rz = -fx
        var rl = sqrt(rx * rx + rz * rz)
        if (rl < 1e-9) {
            rx = 1.0; rz = 0.0; rl = 1.0
        }
        rx /= rl; rz /= rl
        val ux = fy * rz - fz * ry; val uy = fz * rx - fx * rz; val uz = fx * ry - fy * rx
        fun corner(a: Double, b: Double, v: Float) = out.put(x + (rx * a + ux * b) * hw, y + (ry * a + uy * b) * hw, z + (rz * a + uz * b) * hw, v)
        corner(-1.0, -1.0, 0f)
        corner(1.0, -1.0, 0f)
        corner(1.0, 1.0, 1f)
        corner(-1.0, 1.0, 1f)
    }
}
