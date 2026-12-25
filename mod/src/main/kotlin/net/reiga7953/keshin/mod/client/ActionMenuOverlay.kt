package net.reiga7953.keshin.mod.client

import net.reiga7953.keshin.menu.RadialMenu
import net.reiga7953.keshin.mod.KeshinMod
import net.minecraft.client.DeltaTracker
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import kotlin.math.cos
import kotlin.math.sin

/**
 * ActionMenu の描画。リング（128px）を画面中央に置き、カーソルが指している区画にハイライトを回して重ねる。
 * ハイライトの幅は項目数で変わるので、項目数ぶんの sector_<n>.png（1〜12）を使い分ける。
 * オンになっているトグルには、アイコンの下に緑の印を付ける。
 * つまみの操作中は、カーソルの点と今の値を出す。
 * テクスチャは tools/textures/gen_textures.py で作ったもの。
 *
 * 26.1 で GuiGraphics は GuiGraphicsExtractor に名前が変わり、drawString は text になった。
 * blit / centeredText / pose() は残っている想定（26.2 要確認）。
 */
object ActionMenuOverlay {
    private const val SIZE = 128
    private const val ICON = 24
    private const val CURSOR_SIZE = 9
    private const val ON_SIZE = 6
    private const val WHITE = -0x1
    private const val GREEN = -0xb73a6a
    private val RING = KeshinMod.id("textures/gui/action_menu/ring.png")
    private val CURSOR = KeshinMod.id("textures/gui/action_menu/cursor.png")
    private val ON = KeshinMod.id("textures/gui/action_menu/on.png")
    private fun sector(count: Int) = KeshinMod.id("textures/gui/action_menu/sector_${count.coerceIn(1, RadialMenu.MAX_ITEMS)}.png")

    private fun icon(name: String): Identifier {
        // 絵を読み込んだテクスチャ（ステッカーのアイコンなど）
        if (name.startsWith(ActionMenuController.TEXTURE_ICON)) {
            Identifier.tryParse(name.removePrefix(ActionMenuController.TEXTURE_ICON))?.let { return it }
        }
        if (name.startsWith(ActionMenuController.AVATAR_ICON)) {
            val index = name.removePrefix(ActionMenuController.AVATAR_ICON).toIntOrNull() ?: -1
            ClientAvatarManager.self?.let { me -> AvatarTextures.icon(me, index)?.let { return it } }
            return KeshinMod.id("textures/gui/action_menu/icon_toggle.png")
        }
        return KeshinMod.id("textures/gui/action_menu/icon_$name.png")
    }

    fun render(g: GuiGraphicsExtractor, @Suppress("UNUSED_PARAMETER") delta: DeltaTracker) {
        val menu = ActionMenuController.menu
        if (!menu.isOpen) return
        val mc = Minecraft.getInstance()
        val cx = g.guiWidth() / 2
        val cy = g.guiHeight() / 2
        val items = menu.page.items
        val n = items.size

        g.blit(RenderPipelines.GUI_TEXTURED, RING, cx - SIZE / 2, cy - SIZE / 2, 0f, 0f, SIZE, SIZE, SIZE, SIZE)

        val puppet = menu.activePuppet
        // 選択中の区画（つまみの操作中はその項目の区画を出したままにする）
        val highlighted = if (puppet != null) items.indexOf(puppet) else menu.selected
        if (highlighted >= 0) {
            val angle = RadialMenu.sectorCenter(highlighted, n).toFloat()
            val pose = g.pose()
            pose.pushMatrix()
            pose.translate(cx.toFloat(), cy.toFloat())
            pose.rotate(angle)
            g.blit(RenderPipelines.GUI_TEXTURED, sector(n), -SIZE / 2, -SIZE / 2, 0f, 0f, SIZE, SIZE, SIZE, SIZE)
            pose.popMatrix()
        }

        // アイコン: リングの太さの真ん中（半径 ≈ 0.36 × SIZE）に並べる。オンのトグルには下に印
        val r = SIZE * 0.36
        items.forEachIndexed { i, item ->
            val a = RadialMenu.sectorCenter(i, n)
            val x = (cx + sin(a) * r).toInt() - ICON / 2
            val y = (cy - cos(a) * r).toInt() - ICON / 2
            g.blit(RenderPipelines.GUI_TEXTURED, icon(item.icon), x, y, 0f, 0f, ICON, ICON, ICON, ICON)
            if (item.active?.invoke() == true) {
                g.blit(RenderPipelines.GUI_TEXTURED, ON, x + ICON / 2 - ON_SIZE / 2, y + ICON + 1, 0f, 0f, ON_SIZE, ON_SIZE, ON_SIZE, ON_SIZE)
            }
        }

        // カーソルの点: メニューのカーソル（最大 MAX_RADIUS）をリングの外周（半径 SIZE/2）に縮めて置く
        val k = (SIZE / 2 - CURSOR_SIZE / 2) / RadialMenu.MAX_RADIUS
        val dotX = (cx + menu.cursorX * k).toInt() - CURSOR_SIZE / 2
        val dotY = (cy + menu.cursorY * k).toInt() - CURSOR_SIZE / 2
        g.blit(RenderPipelines.GUI_TEXTURED, CURSOR, dotX, dotY, 0f, 0f, CURSOR_SIZE, CURSOR_SIZE, CURSOR_SIZE, CURSOR_SIZE)

        // 中央にページ名（つまみの操作中は今の値）、下に選択中の項目名
        if (puppet != null) {
            g.centeredText(mc.font, Component.literal(puppet.puppet?.label() ?: ""), cx, cy - 4, GREEN)
            g.centeredText(mc.font, ActionMenuController.label(puppet), cx, cy + SIZE / 2 + 6, WHITE)
        } else {
            g.centeredText(mc.font, ActionMenuController.pageTitle(menu.page), cx, cy - 4, WHITE)
            items.getOrNull(menu.selected)?.let { g.centeredText(mc.font, ActionMenuController.label(it), cx, cy + SIZE / 2 + 6, WHITE) }
        }
    }
}
