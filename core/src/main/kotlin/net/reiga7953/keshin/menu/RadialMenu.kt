package net.reiga7953.keshin.menu

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * ActionMenu の円形メニューの状態。描画とは切り離してある。
 *
 * - キーを押すと開き、もう一度押すと閉じる（VRChat のデスクトップ版と同じトグル式）
 * - マウスの移動量を足し合わせ、中心からの向きで項目を選ぶ（視点は動かさない）
 * - 決定はクリックだけ。実行してもメニューは開いたまま。閉じるときは何も実行しない
 * - 項目がページを持っていれば、実行の代わりにそのページへ入る。[back] で 1 つ前へ戻る
 * - つまみ（[Puppet]）を持つ項目をクリックすると、カーソルで値を動かす状態になる。もう一度クリックで戻る
 */
class RadialMenu(private val root: Page) {

    data class Item(
        val id: String,
        /** 翻訳キー */
        val label: String,
        /** アイコン名。`textures/gui/action_menu/icon_<icon>.png` */
        val icon: String,
        /** これがあれば選んだときにサブページへ入る */
        val page: (() -> Page)? = null,
        val action: (() -> Unit)? = null,
        /** オン・オフのある項目（トグル）の今の状態。描画で印を付ける */
        val active: (() -> Boolean)? = null,
        /** つまみ（円形・2 軸・4 軸）。クリックで操作を始める */
        val puppet: Puppet? = null,
    )

    /**
     * カーソルで値を動かす操作。x は右、y は上が正で、どちらも -1..1（円の内側）。
     */
    interface Puppet {
        fun update(x: Double, y: Double)

        /** 今の値の表示（「45%」など） */
        fun label(): String
    }

    class Page(val title: String, val items: List<Item>)

    private val stack = ArrayDeque<Page>()

    /** カーソル位置（中心からのずれ、画面座標。半径 [MAX_RADIUS] 以内）。描画でカーソルの点を置くのに使う。 */
    var cursorX = 0.0
        private set
    var cursorY = 0.0
        private set

    var isOpen = false
        private set

    val page: Page get() = stack.lastOrNull() ?: root

    /** 選択中の項目番号。中心付近なら -1。 */
    var selected = -1
        private set

    /** 操作中のつまみ。null ならふつうの選択 */
    var activePuppet: Item? = null
        private set

    fun open() {
        isOpen = true
        stack.clear()
        activePuppet = null
        resetCursor()
    }

    /** 閉じる。選んでいた項目は実行しない */
    fun close() {
        isOpen = false
        stack.clear()
        activePuppet = null
    }

    /** 開いていれば閉じ、閉じていれば開く */
    fun toggle() {
        if (isOpen) close() else open()
    }

    /**
     * マウスの移動量を加える。画面座標なので y は下向きが正。
     * カーソルは半径 [MAX_RADIUS] の円に収める。
     */
    fun moveCursor(dx: Double, dy: Double) {
        if (!isOpen) return
        cursorX += dx
        cursorY += dy
        val r = hypot(cursorX, cursorY)
        if (r > MAX_RADIUS) {
            cursorX *= MAX_RADIUS / r
            cursorY *= MAX_RADIUS / r
        }
        val puppet = activePuppet?.puppet
        if (puppet != null) {
            puppet.update(cursorX / MAX_RADIUS, -cursorY / MAX_RADIUS)
            return
        }
        val next = sectorAt(cursorX, cursorY, page.items.size)
        selected = next
    }

    /**
     * クリック。つまみの操作中なら終える。ページを持つ項目なら中へ入り、つまみなら操作を始め、
     * トグルやボタンならその場で実行する（メニューは開いたまま）。何かしたら true。
     */
    fun click(): Boolean {
        if (activePuppet != null) {
            activePuppet = null
            resetCursor()
            return true
        }
        val item = page.items.getOrNull(selected) ?: return false
        item.page?.let { sub ->
            stack.addLast(sub())
            resetCursor()
            return true
        }
        if (item.puppet != null) {
            activePuppet = item
            cursorX = 0.0; cursorY = 0.0
            return true
        }
        item.action?.invoke() ?: return false
        return true
    }

    /** つまみの操作中なら終え、そうでなければ 1 つ前のページへ戻る。ルートなら false。 */
    fun back(): Boolean {
        if (activePuppet != null) {
            activePuppet = null
            resetCursor()
            return true
        }
        if (stack.isEmpty()) return false
        stack.removeLast()
        resetCursor()
        return true
    }

    private fun resetCursor() {
        cursorX = 0.0; cursorY = 0.0; selected = -1
    }

    companion object {
        const val MAX_RADIUS = 120.0
        const val DEAD_ZONE = 24.0
        const val MAX_ITEMS = 12

        /**
         * 画面上の向きから区画番号を出す。真上が 0 番の中心で、時計回りに増える。
         * 中心から [DEAD_ZONE] 以内は -1。
         */
        fun sectorAt(x: Double, y: Double, count: Int): Int {
            if (count <= 0 || hypot(x, y) < DEAD_ZONE) return -1
            var angle = atan2(x, -y) // 真上 0、右 +π/2
            if (angle < 0) angle += 2 * PI
            val width = 2 * PI / count
            return (((angle + width / 2) / width).toInt()) % count
        }

        /** 区画 [index] の中心角（ラジアン、真上 0・時計回り）。描画用。 */
        fun sectorCenter(index: Int, count: Int): Double = 2 * PI / count * index
    }
}
