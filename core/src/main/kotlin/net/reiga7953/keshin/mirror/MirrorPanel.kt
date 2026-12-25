package net.reiga7953.keshin.mirror

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 縦に立てた長方形の板（パーソナルミラー。設計書「パーソナルミラー」）。中心 ([x], [y], [z])、表の向き ([nx], 0, [nz])（水平の単位ベクトル）、
 * 幅 [width] と高さ [height]（m）。世界の座標は大きくなるので倍精度で持つ。
 * 向きは水平だけにする（いつも縦に立つ）。映り込みの仮のカメラは上を +y に取るので、傾けないほうが絵が素直になる
 */
data class MirrorPanel(val x: Double, val y: Double, val z: Double, val nx: Double, val nz: Double, val width: Double, val height: Double) {

    /** 表から見た右（表を見ている人の右）。表の向きを上から見て時計回りに 90 度回した向き。南を向いた板なら東 */
    val rightX: Double get() = nz
    val rightZ: Double get() = -nx

    /** 四隅。表から見て左下・右下・右上・左上の順（表から見て反時計回り。壁ミラーと同じ順）。x, y, z の順に 12 個 */
    fun corners(): DoubleArray {
        val rx = rightX * width / 2
        val rz = rightZ * width / 2
        val hh = height / 2
        return doubleArrayOf(
            x - rx, y - hh, z - rz,
            x + rx, y - hh, z + rz,
            x + rx, y + hh, z + rz,
            x - rx, y + hh, z - rz,
        )
    }

    /** 点が表の側にどれだけ離れているか（m）。裏の側なら負 */
    fun front(px: Double, pz: Double): Double = (px - x) * nx + (pz - z) * nz

    /**
     * 光線（始点 o、向き d。d は単位ベクトル）が板に当たるまでの距離。[maxDistance] より遠いか、当たらなければ NaN。
     * 表からでも裏からでも当たる（裏から持ち直せるように）
     */
    fun hit(ox: Double, oy: Double, oz: Double, dx: Double, dy: Double, dz: Double, maxDistance: Double): Double {
        val denom = dx * nx + dz * nz
        if (abs(denom) < 1e-9) return Double.NaN
        val t = ((x - ox) * nx + (z - oz) * nz) / denom
        if (t < 0 || t > maxDistance) return Double.NaN
        val px = ox + dx * t - x
        val py = oy + dy * t - y
        val pz = oz + dz * t - z
        val u = px * rightX + pz * rightZ
        if (abs(u) > width / 2 || abs(py) > height / 2) return Double.NaN
        return t
    }

    /** 中心だけを動かす */
    fun movedTo(x: Double, y: Double, z: Double): MirrorPanel = copy(x = x, y = y, z = z)

    /** 表を、上から見て点 ([px], [pz]) のほうへ向ける。点が真上か真下に近くて決まらなければ今の向きのまま */
    fun facing(px: Double, pz: Double): MirrorPanel {
        val dx = px - x
        val dz = pz - z
        val length = sqrt(dx * dx + dz * dz)
        if (length < 1e-4) return this
        return copy(nx = dx / length, nz = dz / length)
    }

    companion object {
        /**
         * 目の前に呼ぶ。目 ([ex], [ey], [ez]) から水平の向き [yawDegrees]（Minecraft の向き。0 が南 +z、90 が西 −x）へ [distance] 進んだところに、
         * 目のほうを向けて置く。中心の高さは目から [drop] 下（全身が映るように）
         */
        fun inFront(ex: Double, ey: Double, ez: Double, yawDegrees: Double, distance: Double, drop: Double, width: Double, height: Double): MirrorPanel {
            val yaw = Math.toRadians(yawDegrees)
            val fx = -sin(yaw)
            val fz = cos(yaw)
            return MirrorPanel(ex + fx * distance, ey - drop, ez + fz * distance, -fx, -fz, width, height)
        }
    }
}
