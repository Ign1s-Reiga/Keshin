package net.reiga7953.keshin.shading

import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.ToonShadow
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * lilToon 2.4.1 の影（`lil_common_frag.hlsl` の `lilGetShading`）を頂点で出す（設計書「lilToon の影」）。
 * 光の当たり具合 v（`saturate(dot(L, N) × 0.5 + 0.5)`）から、元の色（テクスチャ × 基本の色）に掛ける色（線形 RGB）を出す。
 * 1 段目を強さで弱め、影の側の色は 1 段目の影の色と 2 段目の影の色を混ぜ、元の色より明るくせず、境目の色で光の側へ寄せてから、1 段目で光の側と混ぜる。
 * 画面上の幅で境目をなめらかにする分（fwidth と `_AAStrength`）、光の色、元の色の掛け具合（`_ShadowMainStrength`）、裏面を影にする設定は使わない
 */
object ToonShading {
    /** 段の付け方で、境目とぼかしの幅が 0 のときに割る数（lilToon も 0.0001 で止める） */
    private const val MIN_WIDTH = 1e-4f

    /** 光の当たり具合 [v] での、元の色に掛ける色（線形 RGB 0..1）を [out] に書く */
    fun multiplier(s: ToonShadow, v: Float, out: FloatArray) {
        val t1 = lerp(1f, tooning(v, s.border, s.blur), s.strength)
        val a2 = s.secondColor[3]
        val y = a2 - tooning(v, s.secondBorder, s.secondBlur) * a2
        val w = tooning(v, s.border, s.blur, s.borderRange)
        for (c in 0 until 3) {
            var shade = lerp(s.color[c], s.secondColor[c], y)
            shade = minOf(shade, 1f)
            shade = lerp(shade, 1f, w * s.borderColor[c])
            out[c] = lerp(shade, 1f, t1)
        }
    }

    /** lilToon の lilTooningScale（fwidth を 0 とする）。[range] は境目の色の幅（`_ShadowBorderRange`）で、下の端だけを広げる */
    fun tooning(v: Float, border: Float, blur: Float, range: Float = 0f): Float {
        val lo = (border - blur * 0.5f - range).coerceIn(0f, 1f)
        val hi = (border + blur * 0.5f).coerceIn(0f, 1f)
        return ((v - lo) / maxOf((hi - lo).coerceIn(0f, 1f), MIN_WIDTH)).coerceIn(0f, 1f)
    }

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
}

/**
 * マテリアル 1 つの影の表。光の当たり具合 0..1 を [SIZE] 等分し、頂点の色（ARGB。基本の色を掛け、sRGB にしたもの）を引けるようにする。
 * 線形の色を 1/2.2 乗して sRGB にする（Minecraft はテクスチャに頂点の色をそのまま掛けるので、掛ける色も sRGB にしておけば線形で掛けたのと同じになる）
 */
class ToonTable(shadow: ToonShadow, baseColor: FloatArray) {
    private val colors = IntArray(SIZE).also { out ->
        val m = FloatArray(3)
        val a = (baseColor[3].coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        for (i in 0 until SIZE) {
            ToonShading.multiplier(shadow, i / (SIZE - 1f), m)
            fun srgb(c: Int) = ((baseColor[c] * m[c]).coerceIn(0f, 1f).toDouble().pow(1.0 / 2.2) * 255.0 + 0.5).toInt()
            out[i] = (a shl 24) or (srgb(0) shl 16) or (srgb(1) shl 8) or srgb(2)
        }
    }

    /** 光の当たり具合 [v]（0..1）での頂点の色 */
    fun color(v: Float): Int = colors[(v * (SIZE - 1) + 0.5f).toInt().coerceIn(0, SIZE - 1)]

    companion object {
        const val SIZE = 256
    }
}

/**
 * 生き物に当たる 2 つの光（バニラの `Lighting`）を、アバターのモデル空間に置いたもの。向きの長さは問わない（ここでそろえる）。
 * 頂点ごとに、2 つの光の当たり具合のうち明るいほうを使う（バニラと同じ側が明るくなる）
 */
class ToonLight(light0: Vec3, light1: Vec3) {
    private val l0 = light0.normalized()
    private val l1 = light1.normalized()

    /** 法線（長さは問わない。0 なら真横から光が当たるとみなす）に対する当たり具合 0..1 */
    fun amount(nx: Float, ny: Float, nz: Float): Float {
        val len = sqrt(nx * nx + ny * ny + nz * nz)
        if (len < 1e-8f) return 0.5f
        val d = maxOf(l0.x * nx + l0.y * ny + l0.z * nz, l1.x * nx + l1.y * ny + l1.z * nz) / len
        return (d * 0.5f + 0.5f).coerceIn(0f, 1f)
    }

    companion object {
        /** ふつうの世界の 2 つの光（ワールドの向き。バニラの DIFFUSE_LIGHT_0・1） */
        val WORLD_0: Vec3 = Vec3(0.2f, 1f, -0.7f).normalized()
        val WORLD_1: Vec3 = Vec3(-0.2f, 1f, 0.7f).normalized()

        /** ネザーの 2 つ目の光（NETHER_DIFFUSE_LIGHT_1。1 つ目はふつうの世界と同じ） */
        val NETHER_1: Vec3 = Vec3(-0.2f, -1f, 0.7f).normalized()

        /**
         * 体の向き [bodyYawDeg]（Minecraft の yBodyRot。描くときにモデルを −bodyYaw だけ回す）のアバターの、モデル空間での光。
         * ネザーのような光の当て方の世界なら [nether]
         */
        fun forBody(bodyYawDeg: Float, nether: Boolean): ToonLight {
            val toModel = Quat.axisAngle(Vec3.UP, Math.toRadians(bodyYawDeg.toDouble()).toFloat())
            return ToonLight(toModel.rotate(WORLD_0), toModel.rotate(if (nether) NETHER_1 else WORLD_1))
        }
    }
}
