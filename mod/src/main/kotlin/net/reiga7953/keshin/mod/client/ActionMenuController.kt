package net.reiga7953.keshin.mod.client

import net.reiga7953.keshin.anim.BodyEmote
import net.reiga7953.keshin.avatar.AvatarDriver
import net.reiga7953.keshin.menu.Puppets
import net.reiga7953.keshin.mod.KeshinMod
import net.reiga7953.keshin.mod.client.camera.PhotoCamera
import net.reiga7953.keshin.mod.client.mirror.FaceMirror
import net.reiga7953.keshin.mod.client.mirror.MirrorPass
import net.reiga7953.keshin.mod.client.mirror.PersonalMirror
import net.reiga7953.keshin.menu.RadialMenu
import net.reiga7953.keshin.model.ControlType
import net.reiga7953.keshin.model.MenuControl
import net.reiga7953.keshin.mod.network.HeightRequestC2S
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component
import net.neoforged.bus.api.IEventBus
import net.neoforged.fml.ModList
import net.neoforged.fml.loading.FMLEnvironment
import net.neoforged.neoforge.client.gui.ConfigurationScreen
import net.neoforged.neoforge.client.event.CalculatePlayerTurnEvent
import net.neoforged.neoforge.client.event.InputEvent
import net.neoforged.neoforge.common.ModConfigSpec

/**
 * R キーで円形メニューを開閉する（VRChat のデスクトップ版と同じトグル式）。
 *
 * - 画面（Screen）は開かないので、WASD での移動はそのまま効く
 * - 開いている間はマウスで視点を回さず、移動量をメニューのカーソルに使う
 * - 左クリック: 決定（サブページへ入る / 項目を実行する / つまみの操作を始める・終える）。実行しても開いたまま
 * - 右クリック: つまみの操作を終える / 1 つ前のページへ戻る。ルートなら閉じる
 * - もう一度 R を押すと閉じる。閉じるときは何も実行しない
 */
object ActionMenuController {

    /** 項目の表示名が "#" で始まるときは翻訳せずそのまま出す（アバター名など）。 */
    private const val LITERAL = "#"

    /** アイコン名が "avatar:" で始まるときは、自分のアバターに入っているアイコン（番号） */
    const val AVATAR_ICON = "avatar:"

    /** アイコン名が "tex:" で始まるときは、その名前のテクスチャ（ステッカーの絵を縮めたものなど） */
    const val TEXTURE_ICON = "tex:"

    /** 選べる身長（m）。ActionMenu とアバター選択画面で使う */
    val HEIGHTS = listOf(0.8f, 1.2f, 1.45f, 1.6f, 1.8f, 2.5f, 4.0f)

    /** ボタン（押している間だけ値が入る）を戻すまでの tick 数 */
    private const val BUTTON_TICKS = 10

    // ルートの「閉じる」項目がこの menu を参照するので、型を書いておく（型推論が循環しないように）
    val menu: RadialMenu = RadialMenu(rootPage())

    private var lastX = 0.0
    private var lastY = 0.0

    /** ボタンで入れた値を戻す予定: パラメーター番号 → 残り tick */
    private val buttonTimers = HashMap<Int, Int>()

    private fun rootPage() = RadialMenu.Page(
        "menu.keshin.root",
        listOfNotNull(
            RadialMenu.Item("height", "menu.keshin.height", "height", page = ::heightPage),
            RadialMenu.Item("expression", "menu.keshin.expression", "face", page = ::expressionPage),
            RadialMenu.Item("emote", "menu.keshin.emote", "emote", page = ::emotePage),
            RadialMenu.Item("stamp", "menu.keshin.stamp", "stamp", page = ::stampPage),
            RadialMenu.Item("sticker", "menu.keshin.sticker", "gimmick", page = ::stickerPage),
            RadialMenu.Item("gimmick", "menu.keshin.gimmick", "gimmick", page = { gimmickPage(0) }),
            RadialMenu.Item("mirror", "menu.keshin.mirror", "mirror", page = ::mirrorPage),
            RadialMenu.Item("npc", "menu.keshin.npc", "avatar", page = ::npcPage).takeIf { showTestNpc() },
            RadialMenu.Item("camera", "menu.keshin.camera", "camera", action = { menu.close(); PhotoCamera.open() }),
            RadialMenu.Item("settings", "menu.keshin.settings", "settings", page = ::settingsPage),
            RadialMenu.Item("close", "menu.keshin.close", "close", action = { menu.close() }),
        ),
    )

    /** 試し用の NPC を出すか。開発の環境（runClient）ではいつも出し、配った Mod ではクライアント設定で選んだときだけ出す */
    private fun showTestNpc(): Boolean = !FMLEnvironment.isProduction() || KeshinClientConfig.testNpc()

    /** 試し用の NPC（[TestNpc]）。avatars フォルダのアバターを選ぶと、それを着せて自分の前に出す */
    private fun npcPage(): RadialMenu.Page {
        val entries = ClientAvatarManager.folder.list().take(RadialMenu.MAX_ITEMS - 1)
        val items = entries.map { e -> RadialMenu.Item("npc:${e.displayName}", LITERAL + e.displayName, "avatar", action = { TestNpc.spawn(e) }) } +
            RadialMenu.Item("npc:remove", "menu.keshin.npc_remove", "close", action = { TestNpc.remove() })
        return RadialMenu.Page("menu.keshin.npc", items)
    }

    private fun heightPage() = RadialMenu.Page(
        "menu.keshin.height",
        HEIGHTS.map { h -> RadialMenu.Item("height:$h", "$LITERAL${h} m", "height", action = { ClientNetwork.sendToServer(HeightRequestC2S(h)) }) } +
            RadialMenu.Item("eye_height", "menu.keshin.eye_height", "face", page = ::eyeHeightPage),
    )

    /** 目の高さ。描いたときの目をカメラの高さに合わせる。押してもメニューは閉じないので続けて動かせる */
    private fun eyeHeightPage(): RadialMenu.Page {
        if (ClientAvatarManager.self == null) return messagePage("menu.keshin.eye_height", "message.keshin.no_avatar")
        return RadialMenu.Page(
            "menu.keshin.eye_height",
            listOf(
                RadialMenu.Item("eye:up2", "menu.keshin.eye_up_2cm", "height", action = { ClientAvatarManager.nudgeEyeHeight(0.02f) }),
                RadialMenu.Item("eye:up05", "menu.keshin.eye_up_05cm", "height", action = { ClientAvatarManager.nudgeEyeHeight(0.005f) }),
                RadialMenu.Item("eye:down05", "menu.keshin.eye_down_05cm", "height", action = { ClientAvatarManager.nudgeEyeHeight(-0.005f) }),
                RadialMenu.Item("eye:down2", "menu.keshin.eye_down_2cm", "height", action = { ClientAvatarManager.nudgeEyeHeight(-0.02f) }),
                RadialMenu.Item("eye:reset", "menu.keshin.eye_reset", "close", action = { ClientAvatarManager.resetEyeHeight() }),
            ),
        )
    }

    /**
     * 顔の表情。アバターに表情の一覧（ハンドジェスチャーの表情や設定ファイルの表情）があればそれを、
     * なくても FX レイヤーが GestureLeft を見ているなら、ジェスチャー 7 種をそのまま出す。
     */
    private fun expressionPage(): RadialMenu.Page {
        val me = ClientAvatarManager.self ?: return messagePage("menu.keshin.expression", "message.keshin.no_avatar")
        val gimmick = me.avatar.gimmick
        val items = ArrayList<RadialMenu.Item>()
        if (gimmick.expressions.isNotEmpty()) {
            gimmick.expressions.take(RadialMenu.MAX_ITEMS - 1).forEachIndexed { i, e ->
                items += RadialMenu.Item(
                    "expr:$i", LITERAL + e.name, "face",
                    action = { ClientAvatarManager.setExpression(if (me.driver.expression == i) -1 else i) },
                    active = { me.driver.expression == i },
                )
            }
            items += RadialMenu.Item("expr:reset", "menu.keshin.reset_expression", "close", action = { ClientAvatarManager.setExpression(-1) })
        } else if (gimmick.paramIndex(AvatarDriver.GESTURE_LEFT) >= 0) {
            for (g in 1..7) {
                items += RadialMenu.Item(
                    "gesture:$g", AvatarDriver.GESTURE_KEYS[g], "face",
                    action = { ClientAvatarManager.setGesture(if (me.driver.gesture == g) 0 else g) },
                    active = { me.driver.gesture == g },
                )
            }
            items += RadialMenu.Item("gesture:0", "menu.keshin.reset_expression", "close", action = { ClientAvatarManager.setGesture(0) })
        } else {
            return messagePage("menu.keshin.expression", "message.keshin.no_expression")
        }
        return RadialMenu.Page("menu.keshin.expression", items)
    }

    /** 体のエモート。どのアバターでも使える */
    private fun emotePage(): RadialMenu.Page {
        val items = BodyEmote.entries.map { e ->
            RadialMenu.Item("emote:${e.id}", e.labelKey, e.icon, action = { ClientAvatarManager.playEmote(e) })
        } + RadialMenu.Item("emote:stop", "menu.keshin.stop_emote", "close", action = { ClientAvatarManager.playEmote(null) })
        return RadialMenu.Page("menu.keshin.emote", items)
    }

    /** ミラー（参考動画の「ツール」のパーソナルミラー・フェイスミラーと、「表示設定」の「鏡を目の前に呼ぶ」、鏡に空と地形も映すか）。メニューは開いたまま */
    private fun mirrorPage() = RadialMenu.Page(
        "menu.keshin.mirror",
        listOf(
            RadialMenu.Item("mirror:personal", "menu.keshin.personal_mirror", "mirror", action = { PersonalMirror.toggle() }, active = { PersonalMirror.enabled }),
            RadialMenu.Item("mirror:face", "menu.keshin.face_mirror", "face", action = { FaceMirror.toggle() }, active = { FaceMirror.enabled }),
            RadialMenu.Item("mirror:summon", "menu.keshin.mirror_summon", "mirror", action = { PersonalMirror.summon() }),
            RadialMenu.Item("mirror:hq", "menu.keshin.mirror_hq", "settings", action = { MirrorPass.toggleQuality() }, active = { MirrorPass.enabled() }),
        ),
    )

    /** スタンプ（参考動画と同じ 8 種類）。選ぶと頭の上に出し、近くの人にも配る。メニューは開いたまま */
    private fun stampPage(): RadialMenu.Page =
        RadialMenu.Page("menu.keshin.stamp", Stamps.KINDS.mapIndexed { i, kind -> RadialMenu.Item("stamp:$kind", "stamp.keshin.$kind", "stamp_$kind", action = { Stamps.send(i) }) })

    /** ステッカー（keshin/stickers/ の絵を名前順に 11 個まで）と「すべて消す」。選ぶと照準の先に置く。メニューは開いたまま */
    private fun stickerPage(): RadialMenu.Page {
        if (!Stickers.rules.enabled) return messagePage("menu.keshin.sticker", "message.keshin.sticker.unavailable")
        val list = Stickers.list()
        if (list.isEmpty()) return messagePage("menu.keshin.sticker", "message.keshin.sticker.empty")
        val items = list.map { s -> RadialMenu.Item("sticker:${s.name}", LITERAL + s.name, s.icon?.let { TEXTURE_ICON + it } ?: "gimmick", action = { Stickers.place(s) }) } +
            RadialMenu.Item("sticker:clear", "menu.keshin.sticker_clear", "close", action = { Stickers.clearMine() })
        return RadialMenu.Page("menu.keshin.sticker", items)
    }

    /** アバターの表情メニュー（ギミック）を、そのままの並びで出す */
    private fun gimmickPage(index: Int): RadialMenu.Page {
        val me = ClientAvatarManager.self ?: return messagePage("menu.keshin.gimmick", "message.keshin.no_avatar")
        val menu = me.avatar.gimmick.menus.getOrNull(index) ?: return messagePage("menu.keshin.gimmick", "message.keshin.no_gimmick")
        val items = menu.controls.take(RadialMenu.MAX_ITEMS).mapIndexed { i, c -> controlItem("$index:$i", c) }
        if (items.isEmpty()) return messagePage("menu.keshin.gimmick", "message.keshin.no_gimmick")
        return RadialMenu.Page(if (index == 0) "menu.keshin.gimmick" else LITERAL + menu.name, items)
    }

    private fun controlItem(id: String, c: MenuControl): RadialMenu.Item {
        val icon = if (c.icon >= 0) "$AVATAR_ICON${c.icon}" else when (c.type) {
            ControlType.BUTTON -> "button"
            ControlType.TOGGLE -> "toggle"
            ControlType.SUBMENU -> "submenu"
            ControlType.RADIAL -> "radial"
            ControlType.TWO_AXIS, ControlType.FOUR_AXIS -> "axis"
        }
        val label = LITERAL + c.name.ifEmpty { "…" }
        val sub = c.subParams
        fun set(i: Int) = { v: Float -> if (i >= 0) ClientAvatarManager.setParam(i, v) }
        return when (c.type) {
            ControlType.TOGGLE -> RadialMenu.Item(
                id, label, icon,
                action = { if (c.param >= 0) ClientAvatarManager.setParam(c.param, if (ClientAvatarManager.param(c.param) == c.value) 0f else c.value) },
                active = { c.param >= 0 && ClientAvatarManager.param(c.param) == c.value },
            )
            ControlType.BUTTON -> RadialMenu.Item(
                id, label, icon,
                action = {
                    if (c.param >= 0) {
                        ClientAvatarManager.setParam(c.param, c.value)
                        buttonTimers[c.param] = BUTTON_TICKS
                    }
                },
            )
            ControlType.SUBMENU -> RadialMenu.Item(id, label, icon, page = { gimmickPage(c.subMenu) })
            ControlType.RADIAL -> RadialMenu.Item(
                id, label, icon,
                puppet = Puppets.radial({ ClientAvatarManager.param(sub.getOrElse(0) { -1 }) }, set(sub.getOrElse(0) { -1 })),
            )
            ControlType.TWO_AXIS -> RadialMenu.Item(id, label, icon, puppet = Puppets.twoAxis(set(sub.getOrElse(0) { -1 }), set(sub.getOrElse(1) { -1 })))
            ControlType.FOUR_AXIS -> RadialMenu.Item(
                id, label, icon,
                puppet = Puppets.fourAxis(set(sub.getOrElse(0) { -1 }), set(sub.getOrElse(1) { -1 }), set(sub.getOrElse(2) { -1 }), set(sub.getOrElse(3) { -1 })),
            )
        }.let { item ->
            // 表情メニューのつまみは、パラメーターを持っていれば開いている間それを 1 にする（VRChat と同じ）
            if (item.puppet != null && c.param >= 0) {
                val inner = item.puppet!!
                item.copy(puppet = object : RadialMenu.Puppet {
                    override fun update(x: Double, y: Double) {
                        ClientAvatarManager.setParam(c.param, c.value)
                        inner.update(x, y)
                    }

                    override fun label() = inner.label()
                })
            } else item
        }
    }

    private fun messagePage(title: String, message: String) =
        RadialMenu.Page(title, listOf(RadialMenu.Item("message", message, "close")))

    /**
     * 設定。クライアント設定（[KeshinClientConfig]）のうち切り替えるとすぐ効くもの（画面の FXAA・ほかの人の変換シェーダー・鏡に空と地形も映す）を切り替え、設定のファイルにも書く。
     * 「すべての設定」は NeoForge の設定画面（Mod 一覧の「設定」と同じ）を開く。P2P やテクスチャの上限のように、つなぎ直しや読み直しで効くものはそこで変える。メニューは開いたまま
     */
    private fun settingsPage() = RadialMenu.Page(
        "menu.keshin.settings",
        listOf(
            RadialMenu.Item(
                "settings:fxaa", "menu.keshin.setting_fxaa", "settings",
                action = { toggle(KeshinClientConfig.FXAA, KeshinClientConfig.fxaa(), "message.keshin.setting_fxaa") }, active = { KeshinClientConfig.fxaa() },
            ),
            RadialMenu.Item(
                "settings:converted", "menu.keshin.setting_converted", "settings",
                action = { toggle(KeshinClientConfig.CONVERTED_FOR_OTHERS, KeshinClientConfig.convertedForOthers(), "message.keshin.setting_converted") },
                active = { KeshinClientConfig.convertedForOthers() },
            ),
            RadialMenu.Item("settings:mirror_hq", "menu.keshin.mirror_hq", "mirror", action = { MirrorPass.toggleQuality() }, active = { MirrorPass.enabled() }),
            RadialMenu.Item("settings:all", "menu.keshin.setting_all", "settings", action = { menu.close(); openSettingsScreen() }),
        ),
    )

    /** 設定 [value]（今は [current]）を切り替えて設定のファイルに書き、[message] に "_on" か "_off" を付けた知らせを出す */
    private fun toggle(value: ModConfigSpec.BooleanValue, current: Boolean, message: String) {
        val on = !current
        runCatching {
            value.set(on)
            value.save()
        }.onFailure { e -> KeshinMod.LOGGER.warn("設定を書けませんでした: {}", e.toString()) }
        ClientAvatarManager.toast(message + if (on) "_on" else "_off")
    }

    /** NeoForge の設定画面を開く。閉じると、戻り先の [BackToGame] がすぐ閉じてゲームに戻る */
    private fun openSettingsScreen() {
        val container = ModList.get().getModContainerById(KeshinMod.MOD_ID).orElse(null) ?: return
        Minecraft.getInstance().gui.setScreen(ConfigurationScreen(container, BackToGame()))
    }

    /**
     * 設定画面の戻り先。開かれたらすぐ画面を閉じてゲームに戻る（設定画面の戻り先は null にできないため）。
     * Gui.setScreen は added → マウスを放す → init の順に呼ぶので、added で閉じると、そのあとでマウスが放されたままゲームに戻る。init で閉じれば、マウスを放したあとで掴み直す
     */
    private class BackToGame : Screen(Component.empty()) {
        override fun init() {
            Minecraft.getInstance().gui.setScreen(null)
        }
    }

    fun label(item: RadialMenu.Item): Component =
        if (item.label.startsWith(LITERAL)) Component.literal(item.label.removePrefix(LITERAL)) else Component.translatable(item.label)

    fun pageTitle(page: RadialMenu.Page): Component =
        if (page.title.startsWith(LITERAL)) Component.literal(page.title.removePrefix(LITERAL)) else Component.translatable(page.title)

    fun tick() {
        // ボタンで入れた値を戻す
        if (buttonTimers.isNotEmpty()) {
            val it = buttonTimers.entries.iterator()
            while (it.hasNext()) {
                val e = it.next()
                e.setValue(e.value - 1)
                if (e.value <= 0) {
                    ClientAvatarManager.setParam(e.key, 0f)
                    it.remove()
                }
            }
        }

        val mc = Minecraft.getInstance()
        // 26.2 で、開いている画面は Minecraft から Gui へ移ったので gui.screen() で取る
        if (mc.player == null || mc.gui.screen() != null) {
            if (menu.isOpen) menu.close()
            // 画面を開いている間に押された分は捨てる（閉じたあとに勝手に開かないように）
            while (KeshinKeys.ACTION_MENU.consumeClick()) continue
            return
        }
        // VRChat 風カメラを開いている間は開かない（マウスをカメラの操作に使うため）
        if (PhotoCamera.active) {
            while (KeshinKeys.ACTION_MENU.consumeClick()) continue
            return
        }
        while (KeshinKeys.ACTION_MENU.consumeClick()) {
            menu.toggle()
            if (menu.isOpen) { lastX = mc.mouseHandler.xpos(); lastY = mc.mouseHandler.ypos() }
        }
        if (menu.isOpen) {
            val x = mc.mouseHandler.xpos(); val y = mc.mouseHandler.ypos()
            menu.moveCursor(x - lastX, y - lastY)
            lastX = x; lastY = y
        }
    }

    fun registerInputEvents(bus: IEventBus) {
        // メニューを開いている間は視点を回さない。回転量の係数は (感度 × 0.6 + 0.2)³ × 8 なので、感度を -1/3 にするとほぼ 0 になる（float の丸めで 1e-24 ほど残るが、視点は動かない）
        bus.addListener(CalculatePlayerTurnEvent::class.java) { e ->
            if (menu.isOpen) e.mouseSensitivity = -1.0 / 3.0
        }
        // メニューを開いている間のクリックはメニューの操作にし、攻撃や使用をさせない
        bus.addListener(InputEvent.InteractionKeyMappingTriggered::class.java) { e ->
            if (!menu.isOpen) return@addListener
            if (e.isAttack || e.isUseItem) {
                if (e.isAttack) menu.click() else if (!menu.back()) menu.close()
                e.setSwingHand(false)
                e.isCanceled = true
            }
        }
    }
}
