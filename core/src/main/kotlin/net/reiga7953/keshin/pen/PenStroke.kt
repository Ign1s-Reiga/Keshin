package net.reiga7953.keshin.pen

import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * ペンの線 1 本。[owner] が描いた [id] 番の線で、色は [color]（RGB）、太さは [width]（m）。
 * 位置は最初の点 [x]〜[z] からのずれを、点ごとに x・y・z の順で持つ（ワールドの端でも細かく持てるよう、最初の点だけ倍精度にする）
 */
class PenStroke(val owner: UUID, val id: Int, val color: Int, val width: Float, val x: Double, val y: Double, val z: Double) {
    private var offsets = FloatArray(3 * 16)

    var count = 0
        private set

    /** 点を囲む箱（最初の点からのずれ） */
    var minX = 0f; private set
    var minY = 0f; private set
    var minZ = 0f; private set
    var maxX = 0f; private set
    var maxY = 0f; private set
    var maxZ = 0f; private set

    fun dx(i: Int): Float = offsets[i * 3]
    fun dy(i: Int): Float = offsets[i * 3 + 1]
    fun dz(i: Int): Float = offsets[i * 3 + 2]

    /** 点（ワールドの位置）を足す */
    fun add(px: Double, py: Double, pz: Double) = addOffset((px - x).toFloat(), (py - y).toFloat(), (pz - z).toFloat())

    /** 点（最初の点からのずれ）を足す */
    fun addOffset(ox: Float, oy: Float, oz: Float) {
        if (count * 3 + 3 > offsets.size) offsets = offsets.copyOf(offsets.size * 2)
        offsets[count * 3] = ox
        offsets[count * 3 + 1] = oy
        offsets[count * 3 + 2] = oz
        if (count == 0) {
            minX = ox; minY = oy; minZ = oz; maxX = ox; maxY = oy; maxZ = oz
        } else {
            minX = min(minX, ox); minY = min(minY, oy); minZ = min(minZ, oz)
            maxX = max(maxX, ox); maxY = max(maxY, oy); maxZ = max(maxZ, oz)
        }
        count++
    }

    /** [from] 番からあとの点のずれ（x・y・z の順） */
    fun offsetsFrom(from: Int): FloatArray = offsets.copyOfRange(from * 3, count * 3)

    /** ワールドの点 (px, py, pz) から、箱までの距離 */
    fun boxDistance(px: Double, py: Double, pz: Double): Double {
        val ox = (px - x - (px - x).coerceIn(minX.toDouble(), maxX.toDouble()))
        val oy = (py - y - (py - y).coerceIn(minY.toDouble(), maxY.toDouble()))
        val oz = (pz - z - (pz - z).coerceIn(minZ.toDouble(), maxZ.toDouble()))
        return sqrt(ox * ox + oy * oy + oz * oz)
    }

    /** ワールドの点 (px, py, pz) から線（点をつないだ折れ線）までの、いちばん近い距離 */
    fun distanceTo(px: Double, py: Double, pz: Double): Double {
        if (count == 0) return Double.POSITIVE_INFINITY
        val qx = px - x
        val qy = py - y
        val qz = pz - z
        var best = Double.POSITIVE_INFINITY
        if (count == 1) return sqrt(sq(qx - dx(0)) + sq(qy - dy(0)) + sq(qz - dz(0)))
        for (i in 0 until count - 1) {
            val ax = dx(i).toDouble(); val ay = dy(i).toDouble(); val az = dz(i).toDouble()
            val bx = dx(i + 1) - ax; val by = dy(i + 1) - ay; val bz = dz(i + 1) - az
            val len2 = bx * bx + by * by + bz * bz
            val t = if (len2 < 1e-12) 0.0 else (((qx - ax) * bx + (qy - ay) * by + (qz - az) * bz) / len2).coerceIn(0.0, 1.0)
            val d = sq(qx - ax - bx * t) + sq(qy - ay - by * t) + sq(qz - az - bz * t)
            if (d < best) best = d
        }
        return sqrt(best)
    }

    private fun sq(v: Double) = v * v
}
