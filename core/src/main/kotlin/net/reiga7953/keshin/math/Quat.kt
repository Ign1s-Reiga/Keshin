package net.reiga7953.keshin.math

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** 単位クォータニオン (x, y, z, w)。不変オブジェクト。 */
data class Quat(val x: Float, val y: Float, val z: Float, val w: Float) {

    operator fun times(o: Quat): Quat = Quat(
        w * o.x + x * o.w + y * o.z - z * o.y,
        w * o.y - x * o.z + y * o.w + z * o.x,
        w * o.z + x * o.y - y * o.x + z * o.w,
        w * o.w - x * o.x - y * o.y - z * o.z,
    )

    fun conjugate(): Quat = Quat(-x, -y, -z, w)

    fun normalized(): Quat {
        val len = sqrt(x * x + y * y + z * z + w * w)
        if (len < 1e-8f) return IDENTITY
        return Quat(x / len, y / len, z / len, w / len)
    }

    /** ベクトルを回転する。 */
    fun rotate(v: Vec3): Vec3 {
        // v' = v + 2w(q×v) + 2(q×(q×v))
        val qv = Vec3(x, y, z)
        val t = qv.cross(v) * 2f
        return v + t * w + qv.cross(t)
    }

    companion object {
        val IDENTITY = Quat(0f, 0f, 0f, 1f)

        fun axisAngle(axis: Vec3, radians: Float): Quat {
            val a = axis.normalized()
            val s = sin(radians / 2f)
            return Quat(a.x * s, a.y * s, a.z * s, cos(radians / 2f))
        }

        /** from 方向を to 方向へ向ける最短回転。 */
        fun fromTo(from: Vec3, to: Vec3): Quat {
            val f = from.normalized()
            val t = to.normalized()
            val d = f.dot(t)
            if (d > 0.999999f) return IDENTITY
            if (d < -0.999999f) {
                var axis = Vec3(1f, 0f, 0f).cross(f)
                if (axis.length() < 1e-6f) axis = Vec3(0f, 1f, 0f).cross(f)
                return axisAngle(axis, Math.PI.toFloat())
            }
            val c = f.cross(t)
            return Quat(c.x, c.y, c.z, 1f + d).normalized()
        }

        fun slerp(a: Quat, b: Quat, t: Float): Quat {
            var bx = b.x
            var by = b.y
            var bz = b.z
            var bw = b.w
            var dot = a.x * bx + a.y * by + a.z * bz + a.w * bw
            if (dot < 0f) {
                dot = -dot; bx = -bx; by = -by; bz = -bz; bw = -bw
            }
            if (dot > 0.9995f) {
                return Quat(
                    a.x + (bx - a.x) * t, a.y + (by - a.y) * t,
                    a.z + (bz - a.z) * t, a.w + (bw - a.w) * t,
                ).normalized()
            }
            val theta = acos(dot.coerceIn(-1f, 1f))
            val sinTheta = sin(theta)
            val wa = sin((1 - t) * theta) / sinTheta
            val wb = sin(t * theta) / sinTheta
            return Quat(a.x * wa + bx * wb, a.y * wa + by * wb, a.z * wa + bz * wb, a.w * wa + bw * wb)
        }

        fun approxEquals(a: Quat, b: Quat, eps: Float = 1e-4f): Boolean {
            // q と -q は同じ回転
            val same = abs(a.x - b.x) < eps && abs(a.y - b.y) < eps && abs(a.z - b.z) < eps && abs(a.w - b.w) < eps
            val neg = abs(a.x + b.x) < eps && abs(a.y + b.y) < eps && abs(a.z + b.z) < eps && abs(a.w + b.w) < eps
            return same || neg
        }
    }
}

data class Vec3(val x: Float, val y: Float, val z: Float) {
    operator fun plus(o: Vec3) = Vec3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Float) = Vec3(x * s, y * s, z * s)
    operator fun unaryMinus() = Vec3(-x, -y, -z)
    fun dot(o: Vec3) = x * o.x + y * o.y + z * o.z
    fun cross(o: Vec3) = Vec3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    fun length() = sqrt(dot(this))
    fun normalized(): Vec3 {
        val l = length()
        return if (l < 1e-8f) ZERO else Vec3(x / l, y / l, z / l)
    }

    companion object {
        val ZERO = Vec3(0f, 0f, 0f)
        val ONE = Vec3(1f, 1f, 1f)
        val UP = Vec3(0f, 1f, 0f)
    }
}

/** ボーンのローカル変形（平行移動・回転・拡縮）。 */
data class Transform(val t: Vec3 = Vec3.ZERO, val r: Quat = Quat.IDENTITY, val s: Vec3 = Vec3.ONE) {
    fun toMatrix(): Mat4 = Mat4.fromTRS(t, r, s)

    companion object {
        val IDENTITY = Transform()
    }
}
