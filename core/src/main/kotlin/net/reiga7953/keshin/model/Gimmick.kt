package net.reiga7953.keshin.model

/*
 * ギミック（gimmick.json）。VRChat の表情メニューと FX レイヤーを再生するためのデータ。
 * 名前付きの参照は読み込みのときに番号へ直してあり、再生のたびに名前を引かない。
 */

class Gimmick(
    /** 最初は非表示にするノード（子孫も隠れる） */
    val hidden: IntArray,
    val parameters: List<AvatarParameter>,
    val clips: List<AnimClip>,
    /** 前から順に重ねる */
    val layers: List<AnimLayer>,
    /** 0 番がいちばん上 */
    val menus: List<ExpressionMenu>,
    val expressions: List<Expression>,
    /** 最初はメッシュを描かないノード（Unity で Renderer が無効なもの） */
    val disabled: IntArray = IntArray(0),
    /** 寝姿勢（ごろ寝など）。なければ null */
    val poses: Poses? = null,
    /** 最初は無効な揺れもの（springs.json の中の番号。Unity で PhysBone が無効なもの） */
    val disabledSprings: IntArray = IntArray(0),
    /** 最初は無効なコンストレイント（constraints.json の中の番号。Unity で部品が無効で、FX のクリップで有効にできるもの） */
    val disabledConstraints: IntArray = IntArray(0),
    /** 最初は無効なコライダー（springs.json の colliders の中の番号。Unity で部品が無効で、FX のクリップで有効にできるもの） */
    val disabledColliders: IntArray = IntArray(0),
) {
    fun paramIndex(name: String): Int = parameters.indexOfFirst { it.name == name }

    companion object {
        val EMPTY = Gimmick(IntArray(0), emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
    }
}

enum class ParamType { BOOL, INT, FLOAT }

/**
 * 寝姿勢。[parameter]（整数のパラメーター）がどれかの [PoseItem.value] のとき、その motions.json のモーションを体全体に当てる。
 * Mod はしゃがんでいる間だけ当てる（VRChat の伏せの代わり）
 */
class Poses(val parameter: Int, val items: List<PoseItem>) {
    /** その値の寝姿勢。なければ null */
    fun at(value: Int): PoseItem? = items.firstOrNull { it.value == value }
}

class PoseItem(
    /** 1〜255 */
    val value: Int,
    /** motions.json のモーションの名前（`pose.` で始まる） */
    val motion: String,
    /** この値（0..1）で再生位置を決めるパラメーター。-1 なら時間で進む */
    val timeParam: Int = -1,
)

class AvatarParameter(
    val name: String,
    val type: ParamType,
    val default: Float = 0f,
    /** アバターを替えても値を覚えておく */
    val saved: Boolean = false,
    /** ほかのプレイヤーへ同期する */
    val synced: Boolean = false,
)

/** 曲線が何を動かすか。[Track.target] の意味も決まる */
enum class TrackKind {
    /** ノードごと表示・非表示（子孫も）。target はノード、値は 0 か 1 */
    ACTIVE,

    /** ノードのメッシュだけ表示・非表示。target はノード、値は 0 か 1 */
    RENDERER_ENABLED,

    /** シェイプキー。target はシェイプキーの通し番号、値は 0..1 */
    MORPH,

    /** マテリアルの差し替え。target はプリミティブの通し番号、値はマテリアルの番号 */
    MATERIAL,

    /** ノードの位置（m）。component は x・y・z */
    POSITION,

    /** ノードの回転（クォータニオン）。component は x・y・z・w */
    ROTATION,

    /** ノードの回転（オイラー角・度、Unity の順序）。component は x・y・z */
    EULER,

    /** ノードの拡縮。component は x・y・z */
    SCALE,

    /** 揺れものの有効・無効。target は揺れものの番号（springs.json）、値は 0 か 1 */
    SPRING_ENABLED,

    /** コンストレイントの有効・無効（部品の m_Enabled）。target はコンストレイントの番号（constraints.json）、値は 0 か 1 */
    CONSTRAINT_ENABLED,

    /** コンストレイントの weight。target はコンストレイントの番号、値は 0〜1 */
    CONSTRAINT_WEIGHT,

    /** コンストレイントの source の重み。target はコンストレイントの番号、component は source の番号 */
    CONSTRAINT_SOURCE_WEIGHT,

    /** コライダーの有効・無効（部品の m_Enabled）。target はコライダーの番号（springs.json の colliders）、値は 0 か 1 */
    COLLIDER_ENABLED,

    /**
     * 揺れものの allowCollision（手と指・global のコライダーに当たるか）。target は揺れものの番号、
     * 値は [Permission] の番号（[SpringCollisionCode]: 0 が NONE、1 が ALL、2 が SELF、3 が OTHERS）
     */
    SPRING_COLLISION,
}

/** [TrackKind.SPRING_COLLISION] の値と [Permission] の対応（gimmick.json の値） */
object SpringCollisionCode {
    private val BY_CODE = arrayOf(Permission.NONE, Permission.ALL, Permission.SELF, Permission.OTHERS)

    /** 0～3 でなければ null */
    fun permission(code: Int): Permission? = BY_CODE.getOrNull(code)

    fun code(p: Permission): Int = BY_CODE.indexOf(p)
}

/**
 * 1 本の曲線。[keys] は (時刻, 値, 入りの傾き, 出の傾き) の 4 つ組の並び。
 * 傾きの無限大（ファイルでは null）は、次のキーまで値を保つ段差を表す。
 * [component] は成分を持たない種類では -1。
 */
class Track(val kind: TrackKind, val target: Int, val component: Int, val keys: FloatArray) {
    val keyCount: Int get() = keys.size / 4
}

class AnimClip(val name: String, val length: Float, val loop: Boolean, val tracks: List<Track>)

enum class ConditionMode { IF, IF_NOT, GREATER, LESS, EQUALS, NOT_EQUAL }

class Condition(val param: Int, val mode: ConditionMode, val threshold: Float)

class Transition(
    /** 行き先の状態。-1 は出口（最初の状態へ戻る） */
    val destination: Int,
    val conditions: List<Condition>,
    val hasExitTime: Boolean = false,
    /** 状態の長さに対する割合 */
    val exitTime: Float = 1f,
    /** 切り替えにかける秒数 */
    val duration: Float = 0f,
)

/** 状態で流すもの: アニメーション 1 本か、1 次元のブレンドツリー */
sealed interface Motion {
    class Clip(val clip: Int) : Motion

    /** param の値で children（しきい値, アニメーションの番号）を混ぜる */
    class Blend1D(val param: Int, val thresholds: FloatArray, val clips: IntArray) : Motion
}

class AnimState(
    val name: String,
    val motion: Motion?,
    val speed: Float = 1f,
    val writeDefaults: Boolean = true,
    /** この値（0..1）で再生位置を決めるパラメーター。-1 なら時間で進む */
    val timeParam: Int = -1,
    val transitions: List<Transition> = emptyList(),
)

class AnimLayer(
    val name: String,
    val weight: Float,
    /** 状態がなければ -1 */
    val defaultState: Int,
    val states: List<AnimState>,
    val anyStateTransitions: List<Transition> = emptyList(),
)

enum class ControlType { BUTTON, TOGGLE, SUBMENU, TWO_AXIS, FOUR_AXIS, RADIAL }

class MenuControl(
    val name: String,
    val type: ControlType,
    /** なければ -1 */
    val param: Int = -1,
    val value: Float = 1f,
    /** アイコンの番号。なければ -1 */
    val icon: Int = -1,
    /** つまみで動かすパラメーター */
    val subParams: IntArray = IntArray(0),
    /** サブメニューの番号。なければ -1 */
    val subMenu: Int = -1,
)

class ExpressionMenu(val name: String, val controls: List<MenuControl>)

/** 表情。[gesture] はハンドジェスチャーの番号（0 は結び付かない）。[clip] はなければ -1 */
class Expression(val name: String, val gesture: Int = 0, val clip: Int = -1)
