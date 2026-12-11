package net.reiga7953.keshin.math

/**
 * 4x4 行列。列優先（glTF と同じ並び）で 16 要素を持つ。
 * m[col * 4 + row]
 */
class Mat4(val m: FloatArray = FloatArray(16)) {
    init {
        require(m.size == 16) { "Mat4 needs 16 floats, got ${m.size}" }
    }

    operator fun get(row: Int, col: Int): Float = m[col * 4 + row]

    operator fun times(o: Mat4): Mat4 {
        val r = FloatArray(16)
        for (c in 0 until 4) {
            for (row in 0 until 4) {
                var s = 0f
                for (k in 0 until 4) s += this[row, k] * o[k, c]
                r[c * 4 + row] = s
            }
        }
        return Mat4(r)
    }

    fun transformPoint(x: Float, y: Float, z: Float, out: FloatArray, offset: Int = 0) {
        out[offset] = m[0] * x + m[4] * y + m[8] * z + m[12]
        out[offset + 1] = m[1] * x + m[5] * y + m[9] * z + m[13]
        out[offset + 2] = m[2] * x + m[6] * y + m[10] * z + m[14]
    }

    fun transformPoint(v: Vec3): Vec3 {
        val o = FloatArray(3)
        transformPoint(v.x, v.y, v.z, o)
        return Vec3(o[0], o[1], o[2])
    }

    fun transformDir(v: Vec3): Vec3 = Vec3(
        m[0] * v.x + m[4] * v.y + m[8] * v.z,
        m[1] * v.x + m[5] * v.y + m[9] * v.z,
        m[2] * v.x + m[6] * v.y + m[10] * v.z,
    )

    fun translation(): Vec3 = Vec3(m[12], m[13], m[14])

    /** 各軸の拡大率（列の長さ） */
    fun scale(): Vec3 = Vec3(
        kotlin.math.sqrt(m[0] * m[0] + m[1] * m[1] + m[2] * m[2]),
        kotlin.math.sqrt(m[4] * m[4] + m[5] * m[5] + m[6] * m[6]),
        kotlin.math.sqrt(m[8] * m[8] + m[9] * m[9] + m[10] * m[10]),
    )

    /** 拡大を除いた回転。ゆがみ（せん断）は無いものとして扱う */
    fun rotation(): Quat {
        val s = scale()
        if (s.x < 1e-12f || s.y < 1e-12f || s.z < 1e-12f) return Quat.IDENTITY
        val m00 = m[0] / s.x; val m10 = m[1] / s.x; val m20 = m[2] / s.x
        val m01 = m[4] / s.y; val m11 = m[5] / s.y; val m21 = m[6] / s.y
        val m02 = m[8] / s.z; val m12 = m[9] / s.z; val m22 = m[10] / s.z
        val trace = m00 + m11 + m22
        return when {
            trace > 0f -> {
                val k = kotlin.math.sqrt(trace + 1f) * 2f
                Quat((m21 - m12) / k, (m02 - m20) / k, (m10 - m01) / k, 0.25f * k)
            }
            m00 > m11 && m00 > m22 -> {
                val k = kotlin.math.sqrt(1f + m00 - m11 - m22) * 2f
                Quat(0.25f * k, (m01 + m10) / k, (m02 + m20) / k, (m21 - m12) / k)
            }
            m11 > m22 -> {
                val k = kotlin.math.sqrt(1f + m11 - m00 - m22) * 2f
                Quat((m01 + m10) / k, 0.25f * k, (m12 + m21) / k, (m02 - m20) / k)
            }
            else -> {
                val k = kotlin.math.sqrt(1f + m22 - m00 - m11) * 2f
                Quat((m02 + m20) / k, (m12 + m21) / k, 0.25f * k, (m10 - m01) / k)
            }
        }.normalized()
    }

    /** 一般の逆行列（余因子展開）。特異行列なら単位行列を返す。 */
    fun inverse(): Mat4 {
        val a = m
        val inv = FloatArray(16)
        inv[0] = a[5] * a[10] * a[15] - a[5] * a[11] * a[14] - a[9] * a[6] * a[15] + a[9] * a[7] * a[14] + a[13] * a[6] * a[11] - a[13] * a[7] * a[10]
        inv[4] = -a[4] * a[10] * a[15] + a[4] * a[11] * a[14] + a[8] * a[6] * a[15] - a[8] * a[7] * a[14] - a[12] * a[6] * a[11] + a[12] * a[7] * a[10]
        inv[8] = a[4] * a[9] * a[15] - a[4] * a[11] * a[13] - a[8] * a[5] * a[15] + a[8] * a[7] * a[13] + a[12] * a[5] * a[11] - a[12] * a[7] * a[9]
        inv[12] = -a[4] * a[9] * a[14] + a[4] * a[10] * a[13] + a[8] * a[5] * a[14] - a[8] * a[6] * a[13] - a[12] * a[5] * a[10] + a[12] * a[6] * a[9]
        inv[1] = -a[1] * a[10] * a[15] + a[1] * a[11] * a[14] + a[9] * a[2] * a[15] - a[9] * a[3] * a[14] - a[13] * a[2] * a[11] + a[13] * a[3] * a[10]
        inv[5] = a[0] * a[10] * a[15] - a[0] * a[11] * a[14] - a[8] * a[2] * a[15] + a[8] * a[3] * a[14] + a[12] * a[2] * a[11] - a[12] * a[3] * a[10]
        inv[9] = -a[0] * a[9] * a[15] + a[0] * a[11] * a[13] + a[8] * a[1] * a[15] - a[8] * a[3] * a[13] - a[12] * a[1] * a[11] + a[12] * a[3] * a[9]
        inv[13] = a[0] * a[9] * a[14] - a[0] * a[10] * a[13] - a[8] * a[1] * a[14] + a[8] * a[2] * a[13] + a[12] * a[1] * a[10] - a[12] * a[2] * a[9]
        inv[2] = a[1] * a[6] * a[15] - a[1] * a[7] * a[14] - a[5] * a[2] * a[15] + a[5] * a[3] * a[14] + a[13] * a[2] * a[7] - a[13] * a[3] * a[6]
        inv[6] = -a[0] * a[6] * a[15] + a[0] * a[7] * a[14] + a[4] * a[2] * a[15] - a[4] * a[3] * a[14] - a[12] * a[2] * a[7] + a[12] * a[3] * a[6]
        inv[10] = a[0] * a[5] * a[15] - a[0] * a[7] * a[13] - a[4] * a[1] * a[15] + a[4] * a[3] * a[13] + a[12] * a[1] * a[7] - a[12] * a[3] * a[5]
        inv[14] = -a[0] * a[5] * a[14] + a[0] * a[6] * a[13] + a[4] * a[1] * a[14] - a[4] * a[2] * a[13] - a[12] * a[1] * a[6] + a[12] * a[2] * a[5]
        inv[3] = -a[1] * a[6] * a[11] + a[1] * a[7] * a[10] + a[5] * a[2] * a[11] - a[5] * a[3] * a[10] - a[9] * a[2] * a[7] + a[9] * a[3] * a[6]
        inv[7] = a[0] * a[6] * a[11] - a[0] * a[7] * a[10] - a[4] * a[2] * a[11] + a[4] * a[3] * a[10] + a[8] * a[2] * a[7] - a[8] * a[3] * a[6]
        inv[11] = -a[0] * a[5] * a[11] + a[0] * a[7] * a[9] + a[4] * a[1] * a[11] - a[4] * a[3] * a[9] - a[8] * a[1] * a[7] + a[8] * a[3] * a[5]
        inv[15] = a[0] * a[5] * a[10] - a[0] * a[6] * a[9] - a[4] * a[1] * a[10] + a[4] * a[2] * a[9] + a[8] * a[1] * a[6] - a[8] * a[2] * a[5]
        val det = a[0] * inv[0] + a[1] * inv[4] + a[2] * inv[8] + a[3] * inv[12]
        if (kotlin.math.abs(det) < 1e-12f) return identity()
        val invDet = 1f / det
        for (i in 0 until 16) inv[i] *= invDet
        return Mat4(inv)
    }

    fun approxEquals(o: Mat4, eps: Float = 1e-4f): Boolean =
        m.indices.all { kotlin.math.abs(m[it] - o.m[it]) < eps }

    override fun toString(): String = (0 until 4).joinToString("\n") { r -> (0 until 4).joinToString(" ") { c -> "%.4f".format(this[r, c]) } }

    companion object {
        fun identity(): Mat4 = Mat4(floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f))

        fun fromTRS(t: Vec3, r: Quat, s: Vec3): Mat4 {
            val (x, y, z, w) = r
            val xx = x * x; val yy = y * y; val zz = z * z
            val xy = x * y; val xz = x * z; val yz = y * z
            val wx = w * x; val wy = w * y; val wz = w * z
            return Mat4(
                floatArrayOf(
                    (1 - 2 * (yy + zz)) * s.x, (2 * (xy + wz)) * s.x, (2 * (xz - wy)) * s.x, 0f,
                    (2 * (xy - wz)) * s.y, (1 - 2 * (xx + zz)) * s.y, (2 * (yz + wx)) * s.y, 0f,
                    (2 * (xz + wy)) * s.z, (2 * (yz - wx)) * s.z, (1 - 2 * (xx + yy)) * s.z, 0f,
                    t.x, t.y, t.z, 1f,
                ),
            )
        }
    }
}
