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
    /** 最初は無効な音（sounds.json の sources の中の番号。Unity で AudioSource が無効で、FX のクリップで有効にできるもの） */
    val disabledSounds: IntArray = IntArray(0),
    /** 最初は粒を出さないパーティクル（particles.json の中の番号。Unity で Emission モジュールが無効で、FX のクリップで有効にできるもの） */
    val disabledParticleEmissions: IntArray = IntArray(0),
    /** 最初は粒を描かないパーティクル（particles.json の中の番号。Unity で ParticleSystemRenderer が無効で、FX のクリップで有効にできるもの） */
    val disabledParticleRenderers: IntArray = IntArray(0),
) {
    fun paramIndex(name: String): Int = parameters.indexOfFirst { it.name == name }

    companion object {
        val EMPTY = Gimmick(IntArray(0), emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
    }
}

/** [TRIGGER] は真偽値と同じだが、条件に使った遷移が起きると偽に戻る（Unity のトリガー）。FX レイヤーだけのパラメーター */
enum class ParamType { BOOL, INT, FLOAT, TRIGGER }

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
    /**
     * FX レイヤーでの型が [type]（表情のパラメーターの型）と違うときのその型。null なら同じ。
     * 遷移の条件・ブレンドツリー・再生位置・速さは、値を VRChat の決まりでこの型に変えて使う（小数から整数は四捨五入、0 以外は真）
     */
    val animatorType: ParamType? = null,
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

    /** 音の有効・無効（AudioSource の m_Enabled）。target は音の番号（sounds.json の sources）、値は 0 か 1 */
    SOUND_ENABLED,

    /** パーティクルが粒を出すか（EmissionModule.enabled）。target はパーティクルの番号（particles.json）、値は 0 か 1 */
    PARTICLE_EMISSION,

    /** パーティクルの粒を描くか（ParticleSystemRenderer の m_Enabled）。target はパーティクルの番号、値は 0 か 1 */
    PARTICLE_RENDERER,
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

class AnimClip(
    val name: String,
    val length: Float,
    val loop: Boolean,
    val tracks: List<Track>,
    /** 加算のレイヤーで差を取る基準（Unity の Additive Reference Pose）。null ならこのアニメーションの最初のフレーム */
    val additiveReference: AdditiveReference? = null,
)

/** 加算の基準: アニメーション [clip] の時刻 [time]（秒）の値。基準のアニメーションが動かさない値の基準は 0（Unity で確かめた） */
class AdditiveReference(val clip: Int, val time: Float)

enum class ConditionMode { IF, IF_NOT, GREATER, LESS, EQUALS, NOT_EQUAL }

class Condition(val param: Int, val mode: ConditionMode, val threshold: Float)

/** 条件付きの行き先。[destination] の -1 は出口（レイヤーの入口の遷移へ） */
class TransitionBranch(val destination: Int, val conditions: List<Condition>)

/** 切り替えの間に、どの状態の遷移が割り込めるか（Unity の Interruption Source） */
enum class InterruptionSource { NONE, SOURCE, DESTINATION, SOURCE_THEN_DESTINATION, DESTINATION_THEN_SOURCE }

class Transition(
    /** 行き先の状態。-1 は出口（レイヤーの入口の遷移を確かめ、どれも合わなければ最初の状態）。[branches] があれば、どれも合わないときの行き先 */
    val destination: Int,
    val conditions: List<Condition>,
    val hasExitTime: Boolean = false,
    /** 状態の長さに対する割合。1 以下なら毎周（正規化した時間が「整数 + この値」を越えるたび）、1 より大きければその時刻を越えたときだけ */
    val exitTime: Float = 1f,
    /** 切り替えにかける秒数。[durationRelative] なら状態の長さに対する割合 */
    val duration: Float = 0f,
    /** 行き先の状態を始める位置（正規化した時間、0..1） */
    val offset: Float = 0f,
    val interruption: InterruptionSource = InterruptionSource.NONE,
    /** 元の状態の遷移で割り込めるのは、元の状態の遷移の並びでこの遷移より前のものだけ */
    val orderedInterruption: Boolean = false,
    /** Any State の遷移で、いまの状態へも遷移する（Unity の Can Transition To Self） */
    val canTransitionToSelf: Boolean = false,
    /** 遷移が起きたときに順に確かめる行き先（サブステートマシンの入口・出口を開いたもの）。どれも合わなければ [destination] */
    val branches: List<TransitionBranch> = emptyList(),
    /**
     * [duration] を状態の長さに対する割合にする（Unity の Fixed Duration が OFF）。この遷移を起こしたときの状態（Any State の遷移でも、
     * そのときにいた状態）の正規化した時間で数えるので、その状態の長さや速さが変わると切り替えの速さも変わる（Unity で確かめた）
     */
    val durationRelative: Boolean = false,
)

/** 状態で流すもの: アニメーション 1 本か、ブレンドツリー（子にブレンドツリーを入れられる） */
sealed interface Motion {
    class Clip(val clip: Int) : Motion

    /**
     * パラメーターの値で [children] を混ぜる。[param] は混ぜるパラメーター（2 次元なら横。ダイレクトでは -1）、[paramY] は 2 次元の縦。
     * [normalized] はダイレクトで、重みの和が 1 を超えたら和で割る
     */
    class Blend(val type: BlendType, val param: Int, val paramY: Int, val normalized: Boolean, val children: List<BlendChild>) : Motion
}

/** ブレンドツリーの混ぜ方（Unity の BlendTreeType） */
enum class BlendType { SIMPLE_1D, SIMPLE_DIRECTIONAL_2D, FREEFORM_DIRECTIONAL_2D, FREEFORM_CARTESIAN_2D, DIRECT }

/**
 * ブレンドツリーの子。[threshold] は 1 次元のしきい値、[x]・[y] は 2 次元の点、[param] はダイレクトで重みにするパラメーター（ほかは -1）。
 * [timeScale] は状態の長さだけに効き（子の長さをこれで割る）、[cycleOffset] は正規化した時間に足す
 */
class BlendChild(
    val motion: Motion,
    val threshold: Float = 0f,
    val x: Float = 0f,
    val y: Float = 0f,
    val param: Int = -1,
    val timeScale: Float = 1f,
    val cycleOffset: Float = 0f,
) {
    companion object {
        const val MIN_TIME_SCALE = 0.001f
        const val MAX_TIME_SCALE = 1000f
        const val MAX_CYCLE_OFFSET = 1000f
    }
}

class AnimState(
    val name: String,
    val motion: Motion?,
    val speed: Float = 1f,
    val writeDefaults: Boolean = true,
    /** この値（0..1）で再生位置を決めるパラメーター。-1 なら時間で進む */
    val timeParam: Int = -1,
    val transitions: List<Transition> = emptyList(),
    /** 速さ（[speed]）に掛けるパラメーター（FX で小数）。-1 なら掛けない */
    val speedParam: Int = -1,
)

class AnimLayer(
    val name: String,
    val weight: Float,
    /** 状態がなければ -1 */
    val defaultState: Int,
    val states: List<AnimState>,
    val anyStateTransitions: List<Transition> = emptyList(),
    /** 入口の遷移（出口へ行ったあとに順に確かめる。どれも合わなければ [defaultState]）。始めたときには確かめない（Unity と同じ） */
    val entry: List<TransitionBranch> = emptyList(),
    /**
     * 加算のレイヤー。下のレイヤーの値に、アニメーションの基準からの差を重みの分だけ足す（マテリアルの差し替えのように混ぜられない値は置き換える。
     * 回転は再生しない）
     */
    val additive: Boolean = false,
    /** 位置・回転・拡縮の曲線を効かせるノード（Unity の Avatar Mask）。null なら全部。ほかの曲線には効かない */
    val mask: IntArray? = null,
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
