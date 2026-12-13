package net.reiga7953.keshin.shading

import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.ToonShadow
import kotlin.math.abs
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ToonShadingTest {
    private fun close(expected: Float, actual: Float, eps: Float = 1e-5f) = assertTrue(abs(expected - actual) <= eps, "期待 $expected、実際 $actual")

    private fun mult(s: ToonShadow, v: Float) = FloatArray(3).also { ToonShading.multiplier(s, v, it) }

    @Test
    fun tooningIsALinearRampAroundTheBorder() {
        // 境目 0.5・ぼかし 0.2 なら 0.4〜0.6 で 0 から 1 へ
        close(0f, ToonShading.tooning(0.35f, 0.5f, 0.2f))
        close(0.25f, ToonShading.tooning(0.45f, 0.5f, 0.2f))
        close(0.5f, ToonShading.tooning(0.5f, 0.5f, 0.2f))
        close(1f, ToonShading.tooning(0.65f, 0.5f, 0.2f))
        // 境目の色の幅は下の端だけを広げる（0.3〜0.6）
        close(0.5f, ToonShading.tooning(0.45f, 0.5f, 0.2f, 0.1f))
        // ぼかし 0 は段になる
        close(0f, ToonShading.tooning(0.29f, 0.3f, 0f))
        close(1f, ToonShading.tooning(0.31f, 0.3f, 0f))
    }

    @Test
    fun litSideKeepsTheColorAndShadowSideUsesTheShadeColor() {
        val s = ToonShadow(floatArrayOf(0.5f, 0.6f, 0.7f))
        mult(s, 1f).forEach { close(1f, it) }
        val dark = mult(s, 0f)
        close(0.5f, dark[0]); close(0.6f, dark[1]); close(0.7f, dark[2])
        // 境目（0.5）では影の色と 1 の真ん中
        val mid = mult(s, 0.5f)
        close(0.75f, mid[0]); close(0.8f, mid[1]); close(0.85f, mid[2])
    }

    @Test
    fun strengthWeakensTheShadow() {
        val s = ToonShadow(floatArrayOf(0.4f, 0.4f, 0.4f), strength = 0.5f)
        mult(s, 0f).forEach { close(0.7f, it) }
    }

    @Test
    fun selestiaBodyMatchesLilToon() {
        // SELESTIA の体（境目 0.2885・ぼかし 0.189、影の色は sRGB (1, .933, .933)、2 段目は境目 0・ぼかし 0）。境目は 0.194〜0.383
        val s = ToonShadow(
            floatArrayOf(1f, 0.854992688f, 0.854992688f), border = 0.2885f, blur = 0.189f,
            secondColor = floatArrayOf(1f, 0.734355867f, 0.748492122f, 1f), secondBorder = 0f, secondBlur = 0f,
        )
        val dark = mult(s, 0.1f)
        close(1f, dark[0]); close(0.854992688f, dark[1]); close(0.854992688f, dark[2])
        mult(s, 0.39f).forEach { close(1f, it) }
        // 真ん中（0.2885）では影の色と 1 の真ん中
        close((0.854992688f + 1f) / 2f, mult(s, 0.2885f)[1], 1e-4f)
    }

    @Test
    fun secondShadowCoversTheDarkestPart() {
        // 2 段目は境目 0.15・ぼかし 0.1（0.1〜0.2）。それより暗いところは 2 段目の色、明るいところは 1 段目の色
        val s = ToonShadow(floatArrayOf(0.8f, 0.8f, 0.8f), secondColor = floatArrayOf(0.2f, 0.3f, 0.4f, 1f))
        val deep = mult(s, 0f)
        close(0.2f, deep[0]); close(0.3f, deep[1]); close(0.4f, deep[2])
        mult(s, 0.3f).forEach { close(0.8f, it) }
        // 2 段目の強さ（A）が半分なら、1 段目と 2 段目の真ん中
        val half = mult(ToonShadow(floatArrayOf(0.8f, 0.8f, 0.8f), secondColor = floatArrayOf(0.2f, 0.2f, 0.2f, 0.5f)), 0f)
        half.forEach { close(0.5f, it) }
    }

    @Test
    fun borderColorBrightensTheShadowNearTheBorder() {
        // 境目では 1 段目が 0.5。境目の色 1 なら影の側の色を 0.5 だけ 1 へ寄せてから、さらに 0.5 だけ 1 へ寄せる
        val s = ToonShadow(floatArrayOf(0.2f, 0.2f, 0.2f), borderColor = floatArrayOf(1f, 0f, 0f))
        val m = mult(s, 0.5f)
        close(0.8f, m[0])
        close(0.6f, m[1])
    }

    @Test
    fun shadeColorBrighterThanTheColorIsCapped() {
        // 影の側は元の色より明るくしない（lilToon の min(indirectCol, directCol)）
        val s = ToonShadow(floatArrayOf(1f, 1f, 1f), secondColor = floatArrayOf(1f, 1f, 1f, 0f))
        mult(s, 0f).forEach { close(1f, it) }
    }

    @Test
    fun tableTurnsTheLinearColorIntoSrgbWithTheBaseColor() {
        val t = ToonTable(ToonShadow(floatArrayOf(0.25f, 0.25f, 0.25f)), floatArrayOf(1f, 0.5f, 1f, 0.5f))
        val lit = t.color(1f)
        assertEquals(128, lit ushr 24)
        assertEquals(255, (lit shr 16) and 0xFF)
        assertEquals((0.5.pow(1 / 2.2) * 255 + 0.5).toInt(), (lit shr 8) and 0xFF)
        val dark = t.color(0f)
        assertEquals((0.25.pow(1 / 2.2) * 255 + 0.5).toInt(), (dark shr 16) and 0xFF)
        assertEquals((0.125.pow(1 / 2.2) * 255 + 0.5).toInt(), (dark shr 8) and 0xFF)
    }

    @Test
    fun lightFollowsTheBodyYaw() {
        for (yaw in listOf(0f, 37f, 90f, -150f)) {
            val light = ToonLight.forBody(yaw, false)
            // 描くときはモデルを −yaw だけ回してワールドに置くので、ワールドの光の向きを +yaw だけ回した法線がいちばん明るい
            val n = Quat.axisAngle(Vec3.UP, Math.toRadians(yaw.toDouble()).toFloat()).rotate(ToonLight.WORLD_0)
            close(1f, light.amount(n.x, n.y, n.z))
            val back = Quat.axisAngle(Vec3.UP, Math.toRadians(-yaw.toDouble()).toFloat()).rotate(n)
            close(ToonLight.WORLD_0.x, back.x); close(ToonLight.WORLD_0.y, back.y); close(ToonLight.WORLD_0.z, back.z)
        }
        // 下向きの面は、ふつうの世界では暗く、ネザーでは下からの光で明るい
        val down = ToonLight.WORLD_0.y * -0.5f + 0.5f
        close(down, ToonLight.forBody(0f, false).amount(0f, -2f, 0f))
        close(-ToonLight.NETHER_1.y * 0.5f + 0.5f, ToonLight.forBody(0f, true).amount(0f, -1f, 0f))
    }
}
