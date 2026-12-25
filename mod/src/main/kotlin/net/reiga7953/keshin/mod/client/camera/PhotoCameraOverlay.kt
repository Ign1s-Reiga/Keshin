package net.reiga7953.keshin.mod.client.camera

import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.network.chat.Component
import net.reiga7953.keshin.camera.PhotoRig
import kotlin.math.roundToInt

/**
 * VRChat 風カメラの画面（GUI の層）と、クリックの当たり（設計書「VRChat 風カメラ」）。参考動画（17〜30 秒）の配置と色を、画素で測って写したもの。
 * - 上の真ん中に操作の案内、左上に ×（閉じる）・#（グリッド）・⇄（左右反転）、右に E（露出）と Z（ズーム）の縦のつまみ、下にボタンの列
 * - グリッドは端から [MARGIN] 内側の枠と、その 3 等分の線
 * - タイマーの数字は真ん中の少し上に大きく、撮ったときは画面を白く光らせる
 * 写真は GUI を描く前に撮るので、この画面は写らない
 */
object PhotoCameraOverlay {
    sealed interface Hit

    enum class Control : Hit { CLOSE, GRID, FLIP, SHOOT, TIMER, MODE, SPACE, FOLLOW, RESET }

    enum class Slider : Hit { EXPOSURE, ZOOM }

    private class Box(val x0: Int, val y0: Int, val x1: Int, val y1: Int) {
        fun contains(x: Double, y: Double) = x >= x0 && x < x1 && y >= y0 && y < y1
    }

    private val ICONS = listOf(Control.CLOSE, Control.GRID, Control.FLIP)
    private val BUTTONS = listOf(Control.SHOOT, Control.TIMER, Control.MODE, Control.SPACE, Control.FOLLOW, Control.RESET)

    /** グリッドの枠の、画面の端からの距離 */
    private const val MARGIN = 12

    private const val HINT_Y = 4
    private const val HINT_H = 13
    private const val HINT_PAD = 6

    private const val ICON = 24
    private const val ICON_GAP = 3
    private const val ICON_X = 18
    private const val ICON_Y = 29

    private const val BUTTON_H = 19
    private const val BUTTON_GAP = 4
    private const val BUTTON_PAD = 7
    private const val BUTTON_BOTTOM = 11

    private const val SLIDER_W = 9
    private const val SLIDER_TOP = 0.377
    private const val SLIDER_HEIGHT = 0.25
    private const val ZOOM_RIGHT = 18
    private const val EXPOSURE_RIGHT = 40
    private const val HANDLE_W = 13
    private const val HANDLE_H = 4

    /** タイマーの数字の、画面の真ん中からの高さ（画面の高さに対する割合）と大きさ */
    private const val COUNTDOWN_RISE = 0.08
    private const val COUNTDOWN_SCALE = 3f

    private const val BACK = 0xBF0E1514.toInt()
    private const val ACTIVE = 0xFF165F46.toInt()
    private const val ACCENT = 0xFF2FC385.toInt()
    private const val TEXT = 0xFFE8EAEC.toInt()
    private const val HINT_TEXT = 0xFFD0D4D8.toInt()
    private const val GRID_LINE = 0x4DFFFFFF
    private const val TRACK = 0xBF20242A.toInt()
    private const val HANDLE = 0xFFDADBDB.toInt()
    private const val COUNTDOWN = 0xFF35F1AC.toInt()
    private const val OUTLINE = 0xFF000000.toInt()

    private fun tr(key: String, vararg args: Any): Component = Component.translatable(key, *args)

    private fun glyph(c: Control): String = when (c) {
        Control.CLOSE -> "\u00D7"
        Control.GRID -> "#"
        Control.FLIP -> "\u21C4"
        else -> ""
    }

    private fun tooltip(c: Control): Component = when (c) {
        Control.CLOSE -> tr("camera.keshin.close")
        Control.GRID -> tr("camera.keshin.grid")
        Control.FLIP -> tr("camera.keshin.flip")
        else -> Component.empty()
    }

    /** ボタンの字（今の状態のものと、ほかの状態のもの。幅はいちばん広いものに合わせ、押しても並びがずれないようにする） */
    private fun labels(c: Control): List<Component> {
        val rig = PhotoCamera.rig
        return when (c) {
            Control.SHOOT -> listOf(tr("camera.keshin.shoot"))
            Control.TIMER -> {
                val counting = tr("camera.keshin.timer_left", PhotoCamera.timerSeconds().coerceAtLeast(1))
                if (PhotoCamera.timerTicks >= 0) listOf(counting, tr("camera.keshin.timer")) else listOf(tr("camera.keshin.timer"), counting)
            }
            Control.MODE -> {
                val selfie = tr("camera.keshin.mode.selfie")
                val normal = tr("camera.keshin.mode.normal")
                if (rig.mode == PhotoRig.Mode.SELFIE) listOf(selfie, normal) else listOf(normal, selfie)
            }
            Control.SPACE -> {
                val local = tr("camera.keshin.space.local")
                val world = tr("camera.keshin.space.world")
                if (rig.space == PhotoRig.Space.LOCAL) listOf(local, world) else listOf(world, local)
            }
            Control.FOLLOW -> {
                val on = tr("camera.keshin.follow.on")
                val off = tr("camera.keshin.follow.off")
                if (rig.follow) listOf(on, off) else listOf(off, on)
            }
            Control.RESET -> listOf(tr("camera.keshin.reset"))
            else -> listOf(Component.empty())
        }
    }

    private fun active(c: Control): Boolean = when (c) {
        Control.GRID -> PhotoCamera.rig.grid
        Control.FLIP -> PhotoCamera.rig.flip
        Control.TIMER -> PhotoCamera.timerTicks >= 0
        Control.FOLLOW -> PhotoCamera.rig.follow
        else -> false
    }

    private fun sliderTrack(s: Slider, w: Int, h: Int): Box {
        val top = (h * SLIDER_TOP).roundToInt()
        val bottom = top + (h * SLIDER_HEIGHT).roundToInt()
        val x1 = w - if (s == Slider.ZOOM) ZOOM_RIGHT else EXPOSURE_RIGHT
        return Box(x1 - SLIDER_W, top, x1, bottom)
    }

    private fun layout(w: Int, h: Int, font: Font): Map<Hit, Box> {
        val out = LinkedHashMap<Hit, Box>()
        ICONS.forEachIndexed { i, c ->
            val y0 = ICON_Y + i * (ICON + ICON_GAP)
            out[c] = Box(ICON_X, y0, ICON_X + ICON, y0 + ICON)
        }
        val widths = BUTTONS.map { c -> labels(c).maxOf { font.width(it) } + BUTTON_PAD * 2 }
        var x = (w - (widths.sum() + BUTTON_GAP * (BUTTONS.size - 1))) / 2
        val y0 = h - BUTTON_BOTTOM - BUTTON_H
        BUTTONS.forEachIndexed { i, c ->
            out[c] = Box(x, y0, x + widths[i], y0 + BUTTON_H)
            x += widths[i] + BUTTON_GAP
        }
        for (s in Slider.entries) {
            val t = sliderTrack(s, w, h)
            out[s] = Box(t.x0 - 3, t.y0 - HANDLE_H, t.x1 + 3, t.y1 + HANDLE_H)
        }
        return out
    }

    /** GUI の座標 (x, y) にあるボタンかつまみ。何もなければ null */
    fun hit(x: Double, y: Double): Hit? {
        val mc = Minecraft.getInstance()
        val window = mc.window
        return layout(window.guiScaledWidth, window.guiScaledHeight, mc.font).entries.firstOrNull { it.value.contains(x, y) }?.key
    }

    /** つまみの GUI の高さ [y] での値（0 が下、1 が上） */
    fun sliderValue(s: Slider, y: Double): Double {
        val window = Minecraft.getInstance().window
        val t = sliderTrack(s, window.guiScaledWidth, window.guiScaledHeight)
        return ((t.y1 - y) / (t.y1 - t.y0)).coerceIn(0.0, 1.0)
    }

    fun render(g: GuiGraphicsExtractor) {
        if (!PhotoCamera.showsUi()) return
        val mc = Minecraft.getInstance()
        val font = mc.font
        val w = g.guiWidth()
        val h = g.guiHeight()
        val rig = PhotoCamera.rig
        val mx = mc.mouseHandler.getScaledXPos(mc.window)
        val my = mc.mouseHandler.getScaledYPos(mc.window)
        val boxes = layout(w, h, font)
        val hovered = boxes.entries.firstOrNull { it.value.contains(mx, my) }?.key

        if (rig.grid) grid(g, w, h)

        // 操作の案内
        val hint = tr("camera.keshin.hint")
        val hw = font.width(hint) + HINT_PAD * 2
        val hx = (w - hw) / 2
        g.fill(hx, HINT_Y, hx + hw, HINT_Y + HINT_H, BACK)
        g.centeredText(font, hint, w / 2, HINT_Y + 3, HINT_TEXT)

        for (c in ICONS) {
            val b = boxes.getValue(c)
            panel(g, b, active(c), hovered == c)
            g.centeredText(font, glyph(c), (b.x0 + b.x1) / 2, (b.y0 + b.y1) / 2 - 4, TEXT)
        }
        for (c in BUTTONS) {
            val b = boxes.getValue(c)
            panel(g, b, active(c), hovered == c)
            g.centeredText(font, labels(c).first(), (b.x0 + b.x1) / 2, b.y0 + (BUTTON_H - 8) / 2 + 1, TEXT)
        }
        slider(g, font, sliderTrack(Slider.EXPOSURE, w, h), rig.exposureSlider, "E")
        slider(g, font, sliderTrack(Slider.ZOOM, w, h), rig.zoomSlider, "Z")

        // 説明: 左上の四角は右に名前、つまみは左に今の値
        when (hovered) {
            Control.CLOSE, Control.GRID, Control.FLIP -> {
                val c = hovered as Control
                val b = boxes.getValue(c)
                label(g, font, tooltip(c), b.x1 + 4, (b.y0 + b.y1) / 2 - 6, leftAligned = true)
            }
            Slider.EXPOSURE -> {
                val t = sliderTrack(Slider.EXPOSURE, w, h)
                label(g, font, tr("camera.keshin.exposure_value", "%+.1f".format(rig.exposureEv)), t.x0 - 6, (t.y0 + t.y1) / 2 - 6, leftAligned = false)
            }
            Slider.ZOOM -> {
                val t = sliderTrack(Slider.ZOOM, w, h)
                label(g, font, tr("camera.keshin.zoom_value", rig.fov.roundToInt()), t.x0 - 6, (t.y0 + t.y1) / 2 - 6, leftAligned = false)
            }
            else -> {}
        }

        countdown(g, font, w, h)

        val flash = PhotoCamera.flash()
        if (flash > 0f) g.fill(0, 0, w, h, ((flash * 0.6f * 255).roundToInt() shl 24) or 0xFFFFFF)
    }

    private fun grid(g: GuiGraphicsExtractor, w: Int, h: Int) {
        val x0 = MARGIN
        val y0 = MARGIN
        val x1 = w - MARGIN
        val y1 = h - MARGIN
        g.fill(x0, y0, x1, y0 + 1, GRID_LINE)
        g.fill(x0, y1 - 1, x1, y1, GRID_LINE)
        g.fill(x0, y0 + 1, x0 + 1, y1 - 1, GRID_LINE)
        g.fill(x1 - 1, y0 + 1, x1, y1 - 1, GRID_LINE)
        for (i in 1..2) {
            val x = x0 + (x1 - x0) * i / 3
            val y = y0 + (y1 - y0) * i / 3
            g.fill(x, y0 + 1, x + 1, y1 - 1, GRID_LINE)
            g.fill(x0 + 1, y, x1 - 1, y + 1, GRID_LINE)
        }
    }

    /** ボタンと四角の地。オンのものは緑の地に上下の線、乗っているものは上下の線 */
    private fun panel(g: GuiGraphicsExtractor, b: Box, on: Boolean, hover: Boolean) {
        g.fill(b.x0, b.y0, b.x1, b.y1, if (on) ACTIVE else BACK)
        if (on || hover) {
            g.fill(b.x0, b.y0, b.x1, b.y0 + 1, ACCENT)
            g.fill(b.x0, b.y1 - 1, b.x1, b.y1, ACCENT)
        }
    }

    private fun slider(g: GuiGraphicsExtractor, font: Font, t: Box, value: Double, name: String) {
        g.fill(t.x0, t.y0, t.x1, t.y1, TRACK)
        val y = (t.y1 - (t.y1 - t.y0) * value).roundToInt()
        g.fill(t.x0 + 2, y, t.x1 - 2, t.y1, ACCENT)
        val cx = (t.x0 + t.x1) / 2
        g.fill(cx - HANDLE_W / 2, y - HANDLE_H / 2, cx - HANDLE_W / 2 + HANDLE_W, y - HANDLE_H / 2 + HANDLE_H, HANDLE)
        g.centeredText(font, name, cx + 1, t.y1 + 4, HINT_TEXT)
    }

    private fun label(g: GuiGraphicsExtractor, font: Font, text: Component, x: Int, y: Int, leftAligned: Boolean) {
        val tw = font.width(text)
        val x0 = if (leftAligned) x else x - tw - HINT_PAD * 2
        g.fill(x0, y, x0 + tw + HINT_PAD * 2, y + 12, BACK)
        g.text(font, text, x0 + HINT_PAD, y + 2, TEXT, false)
    }

    private fun countdown(g: GuiGraphicsExtractor, font: Font, w: Int, h: Int) {
        val seconds = PhotoCamera.timerSeconds()
        if (seconds <= 0) return
        val text = seconds.toString()
        val pose = g.pose()
        pose.pushMatrix()
        pose.translate(w / 2f, h / 2f - (h * COUNTDOWN_RISE).toFloat())
        pose.scale(COUNTDOWN_SCALE, COUNTDOWN_SCALE)
        val x = -font.width(text) / 2
        val y = -4
        for ((ox, oy) in listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1)) g.text(font, text, x + ox, y + oy, OUTLINE, false)
        g.text(font, text, x, y, COUNTDOWN, false)
        pose.popMatrix()
    }
}
