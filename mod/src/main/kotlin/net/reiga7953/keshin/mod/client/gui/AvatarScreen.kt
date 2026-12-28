package net.reiga7953.keshin.mod.client.gui

import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.components.ObjectSelectionList
import net.minecraft.client.gui.components.Tooltip
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.InventoryScreen
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.CommonComponents
import net.minecraft.network.chat.Component
import net.minecraft.util.Util
import net.reiga7953.keshin.mod.client.ActionMenuController
import net.reiga7953.keshin.mod.client.ClientAvatarManager
import net.reiga7953.keshin.mod.client.ClientNetwork
import net.reiga7953.keshin.mod.client.KeshinKeys
import net.reiga7953.keshin.mod.network.HeightRequestC2S
import net.reiga7953.keshin.scale.HeightScale
import net.reiga7953.keshin.store.LocalAvatarFolder
import java.util.Locale

/**
 * アバターを選ぶ画面（専用のキーで開く。同じキーか Esc で閉じる）。
 *
 * 左に avatars フォルダーの `.keshin` を 1 行 1 件で並べ、選ぶとそのアバターに着替える（いちばん上は元のスキン）。
 * 右に、着ているアバターの 3D プレビュー（ドラッグで回す）と詳しい情報、その下に見た目（変換シェーダーか Mod 独自か）・身長・目の高さの調整を出す。
 * ゲームは止めないので、プレビューのアバターも動き続ける。
 */
class AvatarScreen : Screen(Component.translatable("screen.keshin.avatars")) {
    private lateinit var list: AvatarList

    /** プレビューの向き（度。0 で正面）と、上下の傾き（−1〜1。20° まで） */
    private var previewYaw = 0f
    private var previewTilt = 0f
    private var draggingPreview = false

    // 右側の置き場所（init で決める）
    private var rightX = 0
    private var previewX0 = 0
    private var previewY0 = 0
    private var previewX1 = 0
    private var previewY1 = 0
    private var infoX = 0
    private var infoW = 0
    private var heightRowY = 0
    private var eyeRowY = 0
    private var shaderRowY = 0
    private var shaderStatusX = 0
    private var messageX0 = 0
    private var messageX1 = 0
    private var footerY = 0

    /** アバターを着ていないと押せないボタン（目の高さ） */
    private val eyeButtons = ArrayList<Button>()

    /** 見た目の切り替え。変換シェーダーの入ったアバターを着ているときだけ押せる */
    private lateinit var shaderButton: Button
    private val shaderTip = Tooltip.create(Component.translatable("screen.keshin.avatars.shader.tip"))
    private val shaderNoneTip = Tooltip.create(Component.translatable("screen.keshin.avatars.shader.none"))

    override fun init() {
        footerY = height - 26
        val bottom = footerY - 6
        val listW = (width * 0.36f).toInt().coerceIn(120, 260)
        list = AvatarList(minecraft, listW, bottom - TOP, TOP)
        list.setX(MARGIN)
        list.refresh()
        addRenderableWidget(list)

        rightX = MARGIN + listW + MARGIN
        val rightW = width - MARGIN - rightX
        eyeRowY = bottom - 20
        heightRowY = eyeRowY - 24
        shaderRowY = heightRowY - 24
        val areaBottom = shaderRowY - 6
        val previewW = (rightW * 0.38f).toInt().coerceAtMost(((areaBottom - TOP) * 0.8f).toInt())
        previewX0 = rightX
        previewY0 = TOP
        previewX1 = rightX + previewW
        previewY1 = areaBottom
        infoX = previewX1 + 8
        infoW = width - MARGIN - infoX

        val valueX = rightX + LABEL_W + 20
        shaderButton = addRenderableWidget(Button.builder(shaderLabel()) { toggleShader() }.bounds(valueX - 20, shaderRowY, VALUE_W + 40, 20).tooltip(shaderTip).build())
        shaderStatusX = valueX + VALUE_W + 24
        addRenderableWidget(Button.builder(Component.literal("-")) { stepHeight(-1) }.bounds(valueX - 20, heightRowY, 20, 20).build())
        addRenderableWidget(Button.builder(Component.literal("+")) { stepHeight(1) }.bounds(valueX + VALUE_W, heightRowY, 20, 20).build())
        val eyeTip = Tooltip.create(Component.translatable("screen.keshin.avatars.eye_step"))
        eyeButtons.clear()
        eyeButtons += addRenderableWidget(Button.builder(Component.literal("-")) { nudgeEye(-1) }.bounds(valueX - 20, eyeRowY, 20, 20).tooltip(eyeTip).build())
        eyeButtons += addRenderableWidget(Button.builder(Component.literal("+")) { nudgeEye(1) }.bounds(valueX + VALUE_W, eyeRowY, 20, 20).tooltip(eyeTip).build())
        eyeButtons += addRenderableWidget(
            Button.builder(Component.translatable("screen.keshin.avatars.reset")) { ClientAvatarManager.resetEyeHeight() }.bounds(valueX + VALUE_W + 24, eyeRowY, 44, 20).build(),
        )
        updateButtons()

        addRenderableWidget(Button.builder(Component.translatable("screen.keshin.avatars.open_folder")) { Util.getPlatform().openPath(ClientAvatarManager.folder.dir) }.bounds(MARGIN, footerY, 96, 20).build())
        addRenderableWidget(Button.builder(Component.translatable("screen.keshin.avatars.refresh")) { list.refresh() }.bounds(MARGIN + 100, footerY, 80, 20).build())
        addRenderableWidget(Button.builder(CommonComponents.GUI_DONE) { onClose() }.bounds(width - MARGIN - 80, footerY, 80, 20).build())
        messageX0 = MARGIN + 184
        messageX1 = width - MARGIN - 84
    }

    override fun tick() {
        updateButtons()
    }

    private fun updateButtons() {
        val wearing = ClientAvatarManager.self != null
        for (b in eyeButtons) b.active = wearing
        val me = ClientAvatarManager.self
        shaderButton.active = me?.converted != null
        shaderButton.message = shaderLabel()
        shaderButton.setTooltip(if (me != null && me.converted == null) shaderNoneTip else shaderTip)
    }

    /** 見た目を切り替える。保存して、ほかの人にも送る */
    private fun toggleShader() {
        val me = ClientAvatarManager.self ?: return
        ClientAvatarManager.setUseConverted(!me.useConverted)
        updateButtons()
    }

    private fun shaderLabel(): Component {
        val me = ClientAvatarManager.self ?: return Component.literal("-")
        val converted = me.converted != null && me.useConverted
        return Component.translatable(if (converted) "screen.keshin.avatars.shader.converted" else "screen.keshin.avatars.shader.mod")
    }

    override fun isPauseScreen(): Boolean = false

    override fun keyPressed(event: KeyEvent): Boolean {
        if (KeshinKeys.AVATAR_SCREEN.matches(event)) {
            onClose()
            return true
        }
        return super.keyPressed(event)
    }

    override fun extractRenderState(g: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, partialTick: Float) {
        super.extractRenderState(g, mouseX, mouseY, partialTick)
        g.centeredText(font, title, width / 2, 8, WHITE)

        // 3D プレビュー。体の向き 180° で正面を向く
        g.fill(previewX0, previewY0, previewX1, previewY1, PANEL)
        minecraft.player?.let { player ->
            val size = ((previewY1 - previewY0) / 2.3f).toInt().coerceAtLeast(8)
            InventoryScreen.renderEntityInInventoryFollowsAngle(g, previewX0, previewY0, previewX1, previewY1, size, 0.0625f, previewYaw / 20f, previewTilt, player)
        }

        var y = TOP + 2
        for ((text, color) in infoLines()) {
            if (y + 9 > previewY1) break
            g.text(font, font.plainSubstrByWidth(text, infoW), infoX, y, color)
            y += 11
        }

        val valueCenter = rightX + LABEL_W + 20 + VALUE_W / 2
        g.text(font, Component.translatable("screen.keshin.avatars.shader"), rightX, shaderRowY + 6, WHITE)
        ClientAvatarManager.self?.let { me ->
            // 変換シェーダーを選んでいて、パイプラインとテクスチャがまだそろっていない（そろうまでは Mod 独自で描いている）
            if (me.wantsConverted && me.converted?.isReady == false) g.text(font, Component.translatable("screen.keshin.avatars.shader.preparing"), shaderStatusX, shaderRowY + 6, YELLOW)
        }
        g.text(font, Component.translatable("screen.keshin.avatars.height"), rightX, heightRowY + 6, WHITE)
        val heightText = minecraft.player?.let { meters(it.scale * HeightScale.VANILLA_HEIGHT_M, 2) } ?: "-"
        g.centeredText(font, heightText, valueCenter, heightRowY + 6, WHITE)
        g.text(font, Component.translatable("screen.keshin.avatars.eye_height"), rightX, eyeRowY + 6, WHITE)
        val eyeText = ClientAvatarManager.self?.let { meters(it.eyeHeight, 3) } ?: "-"
        g.centeredText(font, eyeText, valueCenter, eyeRowY + 6, if (ClientAvatarManager.self != null) WHITE else GRAY)

        val message = ClientAvatarManager.lastMessage
        if (message != null && System.currentTimeMillis() - ClientAvatarManager.lastMessageAt < MESSAGE_MS && messageX1 - messageX0 > 20) {
            val text = font.plainSubstrByWidth(message.string, messageX1 - messageX0)
            g.centeredText(font, text, (messageX0 + messageX1) / 2, footerY + 6, YELLOW)
        }
    }

    /** 着ているアバターの情報。読み込み中なら、その名前を先に出す */
    private fun infoLines(): List<Pair<String, Int>> {
        val out = ArrayList<Pair<String, Int>>()
        ClientAvatarManager.loadingEntry?.let { out += tr("screen.keshin.avatars.loading_name", it.displayName) to YELLOW }
        val me = ClientAvatarManager.self
        if (me == null) {
            out += tr("screen.keshin.avatars.none") to GRAY
            return out
        }
        val a = me.avatar
        out += a.meta.name to WHITE
        if (a.meta.author.isNotBlank()) out += tr("screen.keshin.avatars.author", a.meta.author) to GRAY
        out += tr("screen.keshin.avatars.base_height", meters(a.meta.baseHeight, 2)) to GRAY
        out += tr("screen.keshin.avatars.polygons", count(a.triangleCount)) to GRAY
        out += tr("screen.keshin.avatars.vertices", count(a.vertexCount)) to GRAY
        out += tr("screen.keshin.avatars.materials", a.materials.size, a.images.size) to GRAY
        out += tr("screen.keshin.avatars.springs", a.springs.springs.size + a.springs.vrmSprings.size, a.springs.colliders.size + a.springs.vrmColliders.size) to GRAY
        out += tr("screen.keshin.avatars.constraints", a.constraints.list.size) to GRAY
        out += tr("screen.keshin.avatars.motions", a.motions.motions.size) to GRAY
        out += tr("screen.keshin.avatars.params", a.gimmick.parameters.size) to GRAY
        ClientAvatarManager.selectedEntry?.let { out += tr("screen.keshin.avatars.file", megabytes(it.sizeBytes)) to GRAY }
        out += if (a.meta.licenseConfirmed) tr("screen.keshin.avatars.license_yes") to GREEN else tr("screen.keshin.avatars.license_no") to YELLOW
        return out
    }

    /** 身長を選択肢の 1 つ上か下へ。今の身長は scale 属性から出す */
    private fun stepHeight(dir: Int) {
        val player = minecraft.player ?: return
        val now = player.scale * HeightScale.VANILLA_HEIGHT_M
        val presets = ActionMenuController.HEIGHTS
        val next = if (dir > 0) presets.firstOrNull { it > now + 0.01f } else presets.lastOrNull { it < now - 0.01f }
        if (next != null) ClientNetwork.sendToServer(HeightRequestC2S(next))
    }

    /** 目の高さを 0.5 cm（Shift を押していれば 2 cm）上げ下げする */
    private fun nudgeEye(dir: Int) {
        val step = if (minecraft.hasShiftDown()) 0.02f else 0.005f
        ClientAvatarManager.nudgeEyeHeight(dir * step)
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        if (event.button() == 0 && event.x() >= previewX0 && event.x() < previewX1 && event.y() >= previewY0 && event.y() < previewY1) {
            draggingPreview = true
            return true
        }
        return super.mouseClicked(event, doubleClick)
    }

    override fun mouseDragged(event: MouseButtonEvent, dragX: Double, dragY: Double): Boolean {
        if (draggingPreview) {
            previewYaw += dragX.toFloat() * 2f
            previewTilt = (previewTilt - dragY.toFloat() * 0.02f).coerceIn(-1f, 1f)
            return true
        }
        return super.mouseDragged(event, dragX, dragY)
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        if (draggingPreview) {
            draggingPreview = false
            return true
        }
        return super.mouseReleased(event)
    }

    /** 行を選んだとき。着ているものをもう一度選んでも読み直さない */
    private fun choose(entry: LocalAvatarFolder.Entry?) {
        val wearing = ClientAvatarManager.self != null
        if (entry == null) {
            if (wearing || ClientAvatarManager.loadingEntry != null) ClientAvatarManager.select(null)
            return
        }
        if (wearing && ClientAvatarManager.selectedEntry?.path == entry.path) return
        if (ClientAvatarManager.loadingEntry?.path == entry.path) return
        ClientAvatarManager.select(entry)
    }

    private inner class AvatarList(mc: Minecraft, w: Int, h: Int, y: Int) : ObjectSelectionList<Row>(mc, w, h, y, ROW_H) {
        override fun getRowWidth(): Int = width - 14

        /** フォルダーを読み直す。着ている行（元のスキンなら先頭）を選んだ状態にする */
        fun refresh() {
            clearEntries()
            addEntry(Row(null))
            for (e in runCatching { ClientAvatarManager.folder.list() }.getOrDefault(emptyList())) addEntry(Row(e))
            val worn = if (ClientAvatarManager.self == null) null else ClientAvatarManager.selectedEntry?.path
            selected = children().firstOrNull { it.entry?.path == worn }
        }
    }

    private inner class Row(val entry: LocalAvatarFolder.Entry?) : ObjectSelectionList.Entry<Row>() {
        private val name: String = entry?.displayName ?: tr("menu.keshin.vanilla_skin")
        private val detail: String = if (entry == null) tr("screen.keshin.avatars.vanilla_note") else tr("screen.keshin.avatars.size", megabytes(entry.sizeBytes))

        override fun getNarration(): Component = Component.literal(name)

        override fun extractContent(g: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, hovered: Boolean, partialTick: Float) {
            val x = contentX + 2
            val y = contentY + 1
            val w = contentWidth - 4
            val loadingEntry = ClientAvatarManager.loadingEntry
            val loading = entry != null && loadingEntry?.path == entry.path
            val worn = if (entry == null) ClientAvatarManager.self == null && loadingEntry == null else ClientAvatarManager.self != null && ClientAvatarManager.selectedEntry?.path == entry.path
            val status = when {
                loading -> tr("screen.keshin.avatars.loading")
                worn -> tr("screen.keshin.avatars.worn")
                else -> null
            }
            val statusW = status?.let { font.width(it) + 4 } ?: 0
            g.text(font, font.plainSubstrByWidth(name, w - statusW), x, y, WHITE)
            if (status != null) g.text(font, status, x + w - font.width(status), y, if (loading) YELLOW else GREEN)
            g.text(font, font.plainSubstrByWidth(detail, w), x, y + 10, GRAY)
        }

        override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
            list.selected = this
            choose(entry)
            return true
        }
    }

    companion object {
        private const val MARGIN = 8
        private const val TOP = 22
        private const val ROW_H = 24
        private const val LABEL_W = 56
        private const val VALUE_W = 56
        private const val MESSAGE_MS = 6000L
        private const val WHITE = 0xFFFFFFFF.toInt()
        private const val GRAY = 0xFFA0A0A0.toInt()
        private const val YELLOW = 0xFFFFD866.toInt()
        private const val GREEN = 0xFF7CDA7C.toInt()
        private const val PANEL = 0x60000000

        /** 専用のキーが押されたら開く（ClientTickEvent.Post から呼ぶ）。ActionMenu を開いていれば閉じる */
        fun openOnKey() {
            val mc = Minecraft.getInstance()
            while (KeshinKeys.AVATAR_SCREEN.consumeClick()) {
                // 26.2 では開いている画面を Gui が持つ
                if (mc.gui.screen() != null || mc.player == null) continue
                if (ActionMenuController.menu.isOpen) ActionMenuController.menu.close()
                mc.gui.setScreen(AvatarScreen())
            }
        }

        private fun tr(key: String, vararg args: Any): String = Component.translatable(key, *args).string

        private fun meters(v: Float, digits: Int): String = String.format(Locale.ROOT, "%.${digits}f m", v)

        private fun count(n: Int): String = String.format(Locale.ROOT, "%,d", n)

        private fun megabytes(bytes: Long): String = String.format(Locale.ROOT, "%.1f", bytes / (1024.0 * 1024.0))
    }
}
