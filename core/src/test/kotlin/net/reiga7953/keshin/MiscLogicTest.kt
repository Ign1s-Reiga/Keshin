package net.reiga7953.keshin

import net.reiga7953.keshin.menu.RadialMenu
import net.reiga7953.keshin.scale.HeightScale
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
}
