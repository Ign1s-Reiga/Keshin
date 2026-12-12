package net.reiga7953.keshin.anim

import net.reiga7953.keshin.TestAvatars
import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.model.Avatar
import net.reiga7953.keshin.skin.Skinner
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class HeadFrameTest {
    private val x = Vec3(1f, 0f, 0f)
    private val y = Vec3(0f, 1f, 0f)
    private val deg60 = (PI / 3).toFloat()

    private fun assertNear(expected: Vec3, actual: Vec3) {
        assertTrue((expected - actual).length() < 1e-4f, "$expected / $actual")
    }

    /** 頭の骨だけを、T ポーズからモデル空間で [head] だけ回した姿勢の顔（目の高さ 1.5 m） */
    private fun frame(avatar: Avatar, head: Quat): HeadFrame {
        val skinner = Skinner(avatar)
        val rig = HumanoidRig(avatar, skinner)
        val world = Array(HumanBone.entries.size) { Quat.IDENTITY }
        world[HumanBone.HEAD.ordinal] = head
        rig.poseNormalized(world)
        skinner.update()
        return assertNotNull(HeadFrame.of(avatar, skinner, rig, 1.5f))
    }

    /** 頭が回っていなければ、顔は頭の骨（高さ 1.43）の真上の目の高さで、前と上はモデルの +Z と +Y */
    @Test
    fun restsAtEyeHeightFacingForward() {
        val f = frame(TestAvatars.humanoid(), Quat.IDENTITY)
        assertNear(Vec3(0f, 1.5f, 0f), f.face)
        assertNear(Vec3(0f, 0f, 1f), f.forward)
        assertNear(y, f.up)
    }

    /** 頭を下へ 60° 向けると、前と上もその分回り、顔は頭の骨のまわりで前へ出る */
    @Test
    fun followsTheHeadPitch() {
        val f = frame(TestAvatars.humanoid(), Quat.axisAngle(x, deg60))
        assertNear(Vec3(0f, -sin(deg60), cos(deg60)), f.forward)
        assertNear(Vec3(0f, cos(deg60), sin(deg60)), f.up)
        assertNear(Vec3(0f, 1.43f + 0.07f * cos(deg60), 0.07f * sin(deg60)), f.face)
    }

    /** A ポーズで骨の軸がばらばらなアバターでも、T ポーズからの回り方で向きが決まる（左へ 30° 振り向く） */
    @Test
    fun usesTheTurnFromTheTPoseWhateverTheBoneAxes() {
        val turn = (PI / 6).toFloat()
        val f = frame(TestAvatars.aPoseHumanoid(), Quat.axisAngle(y, turn))
        assertNear(Vec3(sin(turn), 0f, cos(turn)), f.forward)
        assertNear(y, f.up)
        assertNear(Vec3(0f, 1.5f, 0f), f.face)
    }

    /** 目の骨があれば、顔は両目の中点（頭から (0, 0.06, 0.07)）。頭を下へ 60° 向けると、その点も頭のまわりで回る */
    @Test
    fun putsTheFaceBetweenTheEyes() {
        val f = frame(TestAvatars.humanoid(eyes = true), Quat.axisAngle(x, deg60))
        assertNear(Vec3(0f, 1.43f + 0.06f * cos(deg60) - 0.07f * sin(deg60), 0.06f * sin(deg60) + 0.07f * cos(deg60)), f.face)
    }
}
