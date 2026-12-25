package net.reiga7953.keshin.camera

import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PhotoRigTest {
    private val eps = 1e-4

    private fun subject(x: Double = 0.0, bodyYaw: Float = 0f, viewYaw: Float = bodyYaw, viewPitch: Float = 0f, scale: Float = 1f) =
        PhotoRig.Subject(x, 1.62 * scale, 0.0, bodyYaw, viewYaw, viewPitch, scale)

    private fun assertView(x: Double, y: Double, z: Double, yaw: Float, pitch: Float, v: PhotoRig.View) {
        assertEquals(x, v.x, eps, "x")
        assertEquals(y, v.y, eps, "y")
        assertEquals(z, v.z, eps, "z")
        assertEquals(0f, wrap(yaw - v.yaw), 1e-3f, "yaw ${v.yaw}")
        assertEquals(pitch, v.pitch, 1e-3f, "pitch")
    }

    private fun wrap(deg: Float): Float = ((deg % 360f) + 540f) % 360f - 180f

    @Test
    fun theSelfieCameraStandsInFrontOfTheBodyAndLooksBackAtTheChest() {
        val rig = PhotoRig()
        assertTrue(rig.aiming)
        val h = cos(Math.toRadians(5.0)) * 1.8
        val up = sin(Math.toRadians(5.0)) * 1.8
        // 目標は目から 0.4 m 下（1.22 m）。体は +Z を向いているので、カメラは +Z に 1.8 m、仰角 5°
        assertView(0.0, 1.22 + up, h, 180f, 5f, rig.view(subject()))
        // 体が西（yaw 90）を向くと、カメラも西へ回って東を向く
        assertView(-h, 1.22 + up, 0.0, -90f, 5f, rig.view(subject(bodyYaw = 90f)))
        // 大きさ 2 なら目標も距離も 2 倍
        assertView(0.0, (1.62 - 0.4) * 2 + up * 2, h * 2, 180f, 5f, rig.view(subject(scale = 2f)))
    }

    @Test
    fun rightDragOrbitsTheTargetWhenAiming() {
        val rig = PhotoRig()
        val s = subject()
        // 右へ 100 画素（30°）: 目標を向いたまま、カメラから見て左（西）へ回る
        rig.drag(100.0, 0.0, s)
        val h = cos(Math.toRadians(5.0)) * 1.8
        val v = rig.view(s)
        assertEquals(-sin(Math.toRadians(30.0)) * h, v.x, eps)
        assertEquals(cos(Math.toRadians(30.0)) * h, v.z, eps)
        assertEquals(0f, wrap(210f - v.yaw), 1e-3f)
        // 下へ 100 画素: 30° 上がる。仰角は 80° まで
        rig.drag(0.0, 100.0, s)
        assertEquals(35f, rig.view(s).pitch, 1e-3f)
        rig.drag(0.0, 1000.0, s)
        assertEquals(80f, rig.view(s).pitch, 1e-3f)
    }

    @Test
    fun theNormalCameraSitsInFrontOfTheEyesAndTurnsInPlace() {
        val rig = PhotoRig()
        rig.toggleMode()
        assertEquals(PhotoRig.Mode.NORMAL, rig.mode)
        assertFalse(rig.aiming)
        val s = subject(bodyYaw = 0f)
        assertView(0.0, 1.62, 0.35, 0f, 0f, rig.view(s))
        // 狙わないときの右ドラッグは、その場で向きを変える（右・下へ 1 画素 0.15°）
        rig.drag(100.0, -20.0, s)
        assertView(0.0, 1.62, 0.35, 15f, -3f, rig.view(s))
        // 追従にすると、同じ位置から目標を向く
        rig.follow = true
        assertTrue(rig.aiming)
        val v = rig.view(s)
        assertEquals(0.35, v.z, eps)
        assertEquals(0f, wrap(180f - v.yaw), 1e-3f)
        // モードを戻すと自撮りの最初の置き方になる
        rig.follow = false
        rig.toggleMode()
        assertEquals(0f, wrap(180f - rig.view(s).yaw), 1e-3f)
    }

    @Test
    fun aWorldCameraStaysWhereItWasAndFollowOnlyTurnsIt() {
        val rig = PhotoRig()
        rig.toggleMode() // 通常（狙わない）
        val s = subject()
        val before = rig.view(s)
        rig.toggleSpace(s)
        assertEquals(PhotoRig.Space.WORLD, rig.space)
        assertView(before.x, before.y, before.z, before.yaw, before.pitch, rig.view(s))
        // プレイヤーが 5 m 動いても、ワールドのカメラは動かない
        val moved = subject(x = 5.0, bodyYaw = 45f)
        assertView(before.x, before.y, before.z, before.yaw, before.pitch, rig.view(moved))
        // 追従にすると、位置はそのままで動いたプレイヤーの胸を向く
        rig.follow = true
        val v = rig.view(moved)
        assertEquals(before.x, v.x, eps)
        assertEquals(PhotoRig.lookAt(v, 5.0, 1.22, 0.0).yaw, v.yaw, 1e-3f)
        // ワールドでも、狙うときの右ドラッグは目標のまわりを回る（距離は変わらない）
        val r0 = dist(rig.view(moved), 5.0, 1.22, 0.0)
        rig.drag(150.0, 0.0, moved)
        assertEquals(r0, dist(rig.view(moved), 5.0, 1.22, 0.0), eps)
    }

    @Test
    fun switchingBackToLocalKeepsTheCameraAndThenFollowsTheBody() {
        val rig = PhotoRig()
        val s = subject()
        rig.toggleSpace(s)
        rig.drag(200.0, 50.0, s)
        val world = rig.view(s)
        rig.toggleSpace(s)
        assertEquals(PhotoRig.Space.LOCAL, rig.space)
        assertView(world.x, world.y, world.z, world.yaw, world.pitch, rig.view(s))
        // ローカルに戻したあとは、体が回るとカメラも同じだけ回る
        val turned = rig.view(subject(bodyYaw = 90f))
        assertEquals(dist(world, 0.0, 1.22, 0.0), dist(turned, 0.0, 1.22, 0.0), eps)
        assertEquals(0f, wrap(world.yaw + 90f - turned.yaw), 1e-3f)
    }

    @Test
    fun distanceZoomAndExposureStayInTheirRanges() {
        val rig = PhotoRig()
        val s = subject()
        rig.scaleDistance(0.5, s)
        assertEquals(0.9, dist(rig.view(s), 0.0, 1.22, 0.0), eps)
        rig.scaleDistance(100.0, s)
        assertEquals(8.0, dist(rig.view(s), 0.0, 1.22, 0.0), eps)
        rig.scaleDistance(0.0001, s)
        assertEquals(0.3, dist(rig.view(s), 0.0, 1.22, 0.0), eps)

        assertEquals(70f, rig.fov, 1e-6f)
        assertEquals(0.4, rig.zoomSlider, 1e-6)
        rig.zoom(1.0)
        assertEquals(63f, rig.fov, 1e-4f)
        rig.zoom(100.0)
        assertEquals(10f, rig.fov, 1e-6f)
        rig.zoomSlider = 0.0
        assertEquals(110f, rig.fov, 1e-6f)

        assertEquals(0.5, rig.exposureSlider, 1e-9)
        rig.exposureSlider = 1.0
        assertEquals(6, rig.exposureStep)
        assertEquals(4.0, rig.exposureMultiplier, 1e-9)
        rig.exposureStep = -99
        assertEquals(-6, rig.exposureStep)
        assertEquals(0.25, rig.exposureMultiplier, 1e-9)
        rig.exposureSlider = 0.55 // いちばん近い刻み（1/3 EV）
        assertEquals(1, rig.exposureStep)

        rig.flip = true
        rig.grid = false
        rig.reset()
        assertEquals(70f, rig.fov, 1e-6f)
        assertEquals(0, rig.exposureStep)
        assertFalse(rig.flip)
        assertFalse(rig.grid) // グリッドはリセットしない
    }

    private fun dist(v: PhotoRig.View, x: Double, y: Double, z: Double): Double {
        val dx = v.x - x
        val dy = v.y - y
        val dz = v.z - z
        return kotlin.math.sqrt(dx * dx + dy * dy + dz * dz)
    }
}
