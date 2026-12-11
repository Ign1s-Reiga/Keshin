package net.reiga7953.keshin

import net.reiga7953.keshin.anim.HumanoidRig
import net.reiga7953.keshin.anim.MotionInput
import net.reiga7953.keshin.anim.ProceduralAnimator
import net.reiga7953.keshin.humanoid.HumanBone
import net.reiga7953.keshin.math.Vec3
import net.reiga7953.keshin.menu.RadialMenu
import net.reiga7953.keshin.scale.HeightScale
import net.reiga7953.keshin.skin.Skinner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MiscLogicTest {

    @Test
    fun heightScaleClampsAndConverts() {
        assertEquals(1f, HeightScale.scaleFor(1.8f), 1e-6f)
        assertEquals(0.4f / 1.8f, HeightScale.scaleFor(0.1f), 1e-6f)
        assertEquals(5f / 1.8f, HeightScale.scaleFor(99f), 1e-6f)
        assertEquals(1f, HeightScale.scaleFor(Float.NaN), 1e-6f) // NaN は 1.8 m 扱い
        assertEquals(0.0, HeightScale.modifierValue(1.8f), 1e-9)
        assertEquals(1.8f / 1.6f, HeightScale.avatarRenderScale(1.6f), 1e-6f)
        // 目の高さの初期値は、全体を 1.8 m にするのと同じ拡大率になる
        val base = 1.406f
        val eye = HeightScale.defaultEyeHeight(base)
        assertEquals(HeightScale.avatarRenderScale(base), HeightScale.avatarRenderScaleForEye(eye), 1e-5f)
        // 目を 2 cm 上げると、描いた目（モデルの目 × 拡大率）が 1.62 m から 1.64 m になる
        val up = HeightScale.nudgeEyeHeight(eye, 0.02f, base)
        assertEquals(1.64f, eye * HeightScale.avatarRenderScaleForEye(up), 1e-5f)
        // 動かせるのは全体の高さの 0.3〜1.2 倍まで
        assertEquals(base * 0.3f, HeightScale.nudgeEyeHeight(eye, 100f, base), 1e-6f)
        assertEquals(base * 1.2f, HeightScale.nudgeEyeHeight(eye, -1.5f, base), 1e-6f)
    }

    @Test
    fun radialSectorsStartAtTopAndGoClockwise() {
        assertEquals(-1, RadialMenu.sectorAt(1.0, 1.0, 6)) // 中心付近
        assertEquals(0, RadialMenu.sectorAt(0.0, -100.0, 6)) // 真上
        assertEquals(1, RadialMenu.sectorAt(86.0, -50.0, 6)) // 右上
        assertEquals(3, RadialMenu.sectorAt(0.0, 100.0, 6)) // 真下
        assertEquals(5, RadialMenu.sectorAt(-86.0, -50.0, 6)) // 左上
        assertEquals(0, RadialMenu.sectorAt(-10.0, -100.0, 6)) // 真上の少し左も 0
    }

    @Test
    fun radialMenuIsToggledAndRunsOnClick() {
        var ran = ""
        val sub = RadialMenu.Page("avatars", listOf(RadialMenu.Item("a1", "x", "avatar", action = { ran = "a1" })))
        val menu = RadialMenu(
            RadialMenu.Page(
                "root",
                listOf(
                    RadialMenu.Item("avatars", "x", "avatar", page = { sub }),
                    RadialMenu.Item("close", "x", "close", action = { ran = "close" }),
                ),
            ),
        )
        menu.open()
        menu.moveCursor(0.0, 100.0) // 2 項目なら下が 1 番
        assertEquals(1, menu.selected)
        assertTrue(menu.click())
        assertEquals("close", ran)
        assertTrue(menu.isOpen, "クリックで実行しても開いたまま")

        menu.toggle()
        assertFalse(menu.isOpen)
        ran = ""
        menu.toggle()
        assertTrue(menu.isOpen)
        menu.moveCursor(0.0, -100.0)
        assertTrue(menu.click())
        assertEquals("avatars", menu.page.title)
        assertEquals(-1, menu.selected) // ページを移ったらカーソルは中心へ
        menu.moveCursor(0.0, -100.0)
        menu.toggle()
        assertEquals("", ran, "閉じるときは選んでいた項目を実行しない")
        assertFalse(menu.isOpen)

        menu.open()
        menu.moveCursor(0.0, -100.0)
        menu.click()
        assertTrue(menu.back())
        assertEquals("root", menu.page.title)
        assertFalse(menu.back(), "ルートではそれ以上戻らない")
    }

    @Test
    fun puppetsDriveValuesWhileActive() {
        var radial = 0f
        var toggled = false
        val menu = RadialMenu(
            RadialMenu.Page(
                "root",
                listOf(
                    RadialMenu.Item("r", "x", "radial", puppet = net.reiga7953.keshin.menu.Puppets.radial({ radial }, { radial = it })),
                    RadialMenu.Item("t", "x", "toggle", action = { toggled = !toggled }, active = { toggled }),
                ),
            ),
        )
        menu.open()
        menu.moveCursor(0.0, -100.0) // 上 → つまみ
        assertTrue(menu.click())
        assertEquals("r", menu.activePuppet?.id)
        menu.moveCursor(100.0, 100.0) // つまみの操作: 右（画面の下は y が正）→ 右下まで動かす
        assertEquals(0.375f, radial, 0.02f) // 真上から時計回りに 135 度
        assertEquals("38%", menu.activePuppet!!.puppet!!.label())
        menu.click() // 操作を終える
        assertEquals(null, menu.activePuppet)
        menu.moveCursor(0.0, 100.0) // 下 → トグル
        assertTrue(menu.click())
        assertTrue(toggled, "クリックでその場で切り替わる")
        menu.close()
        assertTrue(toggled, "閉じても二度は実行しない")
    }

    @Test
    fun animatorLowersTPoseArmsAndTurnsHead() {
        val avatar = TestAvatars.humanoid()
        val skinner = Skinner(avatar)
        val rig = HumanoidRig(avatar, skinner)
        val anim = ProceduralAnimator(skinner, rig)
        anim.apply(MotionInput(headYawDeg = 90f))
        skinner.update()

        fun pos(b: HumanBone) = skinner.globals[avatar.humanoid[b]].translation()
        val armDir = (pos(HumanBone.LEFT_LOWER_ARM) - pos(HumanBone.LEFT_UPPER_ARM)).normalized()
        assertTrue(armDir.y < -0.9f, "left arm should hang down, was $armDir")
        assertTrue(armDir.x > 0f, "left arm should stay on the left (+X) side, was $armDir")
        val rArm = (pos(HumanBone.RIGHT_LOWER_ARM) - pos(HumanBone.RIGHT_UPPER_ARM)).normalized()
        assertTrue(rArm.y < -0.9f && rArm.x < 0f, "right arm should hang down on -X, was $rArm")

        // 頭の向き: 前 (+Z) が左 (+X) へ。首と頭で半分ずつ回すので合計で 85 度（上限）
        val headRot = skinner.globals[avatar.humanoid[HumanBone.HEAD]]
        val forward = headRot.transformDir(Vec3(0f, 0f, 1f)).normalized()
        assertTrue(forward.x > 0.95f, "head should look to the avatar's left, was $forward")
    }

    @Test
    fun walkingSwingsLegsInOpposition() {
        val avatar = TestAvatars.humanoid()
        val skinner = Skinner(avatar)
        val anim = ProceduralAnimator(skinner, HumanoidRig(avatar, skinner))
        anim.apply(MotionInput(limbSwing = (Math.PI / 2 / 0.6662).toFloat(), limbSwingAmount = 1f))
        skinner.update()
        fun z(b: HumanBone) = skinner.globals[avatar.humanoid[b]].translation().z
        val l = z(HumanBone.LEFT_FOOT); val r = z(HumanBone.RIGHT_FOOT)
        assertTrue(l * r < 0f, "feet should be on opposite sides (left z=$l, right z=$r)")
    }

    @Test
    fun walkingBendsKneesAndElbowsAndBobsTheHips() {
        val avatar = TestAvatars.humanoid()
        val skinner = Skinner(avatar)
        val anim = ProceduralAnimator(skinner, HumanoidRig(avatar, skinner))
        fun pos(b: HumanBone) = skinner.globals[avatar.humanoid[b]].translation()
        fun bend(a: HumanBone, b: HumanBone, c: HumanBone): Double {
            val u = (pos(b) - pos(a)).normalized(); val v = (pos(c) - pos(b)).normalized()
            return Math.toDegrees(kotlin.math.acos(u.dot(v).coerceIn(-1f, 1f).toDouble()))
        }
        fun at(phase: Double) {
            anim.apply(MotionInput(limbSwing = (phase / 0.6662).toFloat(), limbSwingAmount = 1f))
            skinner.update()
        }
        // 位相 π: 左脚は前へ振り出している最中なので、左膝が大きく曲がる
        at(Math.PI)
        val leftKnee = bend(HumanBone.LEFT_UPPER_LEG, HumanBone.LEFT_LOWER_LEG, HumanBone.LEFT_FOOT)
        val rightKnee = bend(HumanBone.RIGHT_UPPER_LEG, HumanBone.RIGHT_LOWER_LEG, HumanBone.RIGHT_FOOT)
        assertTrue(leftKnee > 40.0 && rightKnee < 15.0, "left knee $leftKnee°, right knee $rightKnee°")
        val hipsTogether = pos(HumanBone.HIPS).y
        // 位相 π/2: 左腕が前にあり、左肘が曲がって手が前へ出る。脚が開いているので腰は低い
        at(Math.PI / 2)
        val elbow = bend(HumanBone.LEFT_UPPER_ARM, HumanBone.LEFT_LOWER_ARM, HumanBone.LEFT_HAND)
        assertTrue(elbow > 30.0, "left elbow $elbow°")
        assertTrue(pos(HumanBone.LEFT_HAND).z > pos(HumanBone.LEFT_LOWER_ARM).z, "the forearm should bend forward")
        assertTrue(pos(HumanBone.HIPS).y < hipsTogether - 0.01f, "hips should be lower when the legs are apart")
    }
}
