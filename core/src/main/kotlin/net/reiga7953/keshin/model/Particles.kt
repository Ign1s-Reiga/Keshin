package net.reiga7953.keshin.model

import net.reiga7953.keshin.math.Quat
import net.reiga7953.keshin.math.Vec3

/** パーティクル（particles.json）。Unity の ParticleSystem のよく使う部分を写したもの（設計書「particles.json」） */
class Particles(val systems: List<ParticleSystemDef>) {
    val isEmpty: Boolean get() = systems.isEmpty()

    /** どれかのパーティクルが貼る画像の番号 */
    val usedImages: Set<Int> get() = systems.mapNotNullTo(HashSet()) { s -> s.image.takeIf { it >= 0 } }

    companion object {
        val EMPTY = Particles(emptyList())
    }
}

/** 粒の動きを計算する空間（Unity の simulationSpace） */
enum class ParticleSpace {
    /** 粒は出す物体に付いて動く */
    LOCAL,

    /** 粒は生まれた世界の場所から動く */
    WORLD,
}

/** 出す物体の拡縮の効き方（Unity の scalingMode） */
enum class ParticleScaling {
    /** 親を含めた拡縮で、形・速さ・大きさを拡縮する */
    HIERARCHY,

    /** 出す物体だけの拡縮で、形・速さ・大きさを拡縮する */
    LOCAL,

    /** 親を含めた拡縮は形（生まれる場所と向き）にだけ効く */
    SHAPE,
}

enum class ParticleShapeType { CONE, CONE_VOLUME, SPHERE, HEMISPHERE, BOX, BOX_SHELL, CIRCLE }

enum class ParticleBlend {
    /** 透明度で混ぜる */
    ALPHA,

    /** 足す */
    ADDITIVE,
}

enum class ParticleGradientMode {
    /** キーのあいだをまっすぐ混ぜる */
    BLEND,

    /** 時刻以上で最初のキーの色 */
    FIXED,
}

/** 最小と最大のあいだで粒ごとに一様に選ぶ値 */
data class FloatRange(val min: Float, val max: Float) {
    constructor(value: Float) : this(value, value)

    /** [u] は 0～1 の乱数 */
    fun pick(u: Float): Float = min + (max - min) * u
}

/** ガンマ空間の RGBA */
data class Rgba(val r: Float, val g: Float, val b: Float, val a: Float) {
    companion object {
        val WHITE = Rgba(1f, 1f, 1f, 1f)
    }
}

/**
 * 1 回にまとめて出す数（Unity の Burst）。輪の中の時刻 [time] から [interval] ごとに [cycles] 回出す。輪の長さより後になる回は出さない。
 * 出す数は [minCount] から [maxCount] まで（両端を含む）の整数から一様に選び、1 回ごとに [probability] の確率で出す
 */
class ParticleBurst(
    val time: Float,
    val minCount: Int,
    val maxCount: Int,
    val cycles: Int = 1,
    val interval: Float = 0.01f,
    val probability: Float = 1f,
)

/**
 * 生まれる場所の形。形の空間で場所と向きを決め、[position]・[rotation]・[scale] で出す物体の空間へ移す（向きにも [scale] を掛けてから長さを 1 にする）。
 * 箱の大きさは [scale]
 */
class ParticleShape(
    val type: ParticleShapeType,
    val radius: Float = 1f,
    /** 円錐は面積の割合、球・半球・円は半径の割合 */
    val radiusThickness: Float = 1f,
    /** 度 */
    val angle: Float = 25f,
    val length: Float = 5f,
    val position: Vec3 = Vec3.ZERO,
    val rotation: Quat = Quat.IDENTITY,
    val scale: Vec3 = Vec3.ONE,
)

/** 粒の一生のあいだの色（開始の色に掛ける）。[colors] は (時刻, r, g, b)、[alphas] は (時刻, 透明度) の並び */
class ParticleGradient(val mode: ParticleGradientMode, val colors: FloatArray, val alphas: FloatArray)

/**
 * パーティクルを出すもの 1 つ（Unity の ParticleSystem と ParticleSystemRenderer）。[node] とその祖先が表示されたときに始めから再生し、
 * 隠れると粒をすべて消して止める（Unity の Play On Awake と同じ）
 */
class ParticleSystemDef(
    val name: String,
    val node: Int,
    val duration: Float = 5f,
    val loop: Boolean = true,
    val startDelay: Float = 0f,
    val lifetime: FloatRange = FloatRange(5f),
    val speed: FloatRange = FloatRange(5f),
    val size: FloatRange = FloatRange(1f),
    /** 開始の色。2 つのあいだを粒ごとに 1 つの乱数で混ぜる */
    val colorMin: Rgba = Rgba.WHITE,
    val colorMax: Rgba = Rgba.WHITE,
    /** 重力の倍率（1 で 9.81 m/秒² 下へ） */
    val gravity: Float = 0f,
    val space: ParticleSpace = ParticleSpace.LOCAL,
    val simulationSpeed: Float = 1f,
    val scaling: ParticleScaling = ParticleScaling.LOCAL,
    val maxParticles: Int = 1000,
    /** 1 秒に出す数 */
    val rate: Float = 10f,
    val bursts: List<ParticleBurst> = emptyList(),
    /** null なら出す物体の原点から +Z へ出す */
    val shape: ParticleShape? = null,
    val colorOverLifetime: ParticleGradient? = null,
    /** 大きさの倍率の曲線（(時刻 0～1, 値, 入りの傾き, 出の傾き) の並び）。null なら変えない */
    val sizeOverLifetime: FloatArray? = null,
    /** 貼る画像の番号。-1 なら白 */
    val image: Int = -1,
    /** テクスチャの端を伸ばすか（偽なら繰り返す） */
    val clamp: Boolean = false,
    val blend: ParticleBlend = ParticleBlend.ALPHA,
    /** 粒の色と画像に掛ける色（1 を超えてもよい） */
    val tint: Rgba = Rgba.WHITE,
)
